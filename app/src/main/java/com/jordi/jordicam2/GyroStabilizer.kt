package com.jordi.jordicam2

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Stabilizer gyro (software EIS) yang tidak bergantung pada HAL kamera.
 *
 * Cara kerja:
 *  1. Gyroscope diintegrasikan menjadi orientasi kamera q(t) (jalur asli, bergoyang).
 *  2. Penghalus orde-2 (alfa-beta) membuat jalur halus s(t): getaran diredam, tapi gerakan yang disengaja (pan) tidak tertinggal.
 *  3. Untuk tiap frame video, matriks warp = K * (q^-1 * s) * K^-1 memutar gambar dari jalur asli ke jalur halus.
 *  4. Kunci Horizon: sudut gulung jalur halus terhadap cakrawala (dari sensor gravitasi, diestimasi lambat) dihapus
 *     sampai batas yang dipilih (±45° atau 360°).
 *  5. Gambar diperbesar (zoom) sedikit untuk menyembunyikan tepi; selisih q dan s dibatasi supaya tidak melewati margin itu.
 *
 * Penggunaan di renderer OpenGL (lihat juga penjelasan di bawah kelas):
 *   val stab = GyroStabilizer(context)
 *   stab.configure(hfovDeg = 65.0, outW = 1080, outH = 1920, front = false, cameraTimestampsAreRealtime = true)
 *   stab.mode = GyroStabilizer.Mode.SMOOTH          // otomatis menyalakan / mematikan sensor
 *   // pada setiap frame (thread GL), setelah surfaceTexture.updateTexImage():
 *   val ok = stab.matrixFor(surfaceTexture.timestamp, mat)   // mat = FloatArray(9), kolom-demi-kolom (siap untuk GLSL mat3)
 */
class GyroStabilizer(context: Context) : SensorEventListener {

    enum class Mode(val label: String, val tau: Double, val rollLimitDeg: Double?, val margin: Double) {
        OFF("Mati", 0.0, null, 1.0),
        SMOOTH("Halus (Gyro)", 0.30, null, 1.10),
        SUPER("Super", 0.80, null, 1.20),
        HORIZON_45("Kunci Horizon ±45°", 0.30, 45.0, 1.0),
        HORIZON_360("Kunci Horizon 360°", 0.30, 360.0, 1.0)
    }

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyro: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accel: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var thread: HandlerThread? = null

    /** true kalau perangkat punya gyroscope. */
    val available: Boolean get() = gyro != null

    @Volatile var mode: Mode = Mode.OFF
        set(value) {
            if (field == value) return
            field = value
            if (value == Mode.OFF) stop() else start()
        }

    // ---- parameter kamera ----
    private var tanHalfHfov = tan(Math.toRadians(65.0) / 2.0)
    private var fx = 1.0 / tanHalfHfov
    private var fy = fx * 9.0 / 16.0
    private var aspectWH = 9.0 / 16.0
    private var front = false
    private var tsRealtime = true

    fun configure(hfovDeg: Double, outW: Int, outH: Int, front: Boolean, cameraTimestampsAreRealtime: Boolean) {
        synchronized(lock) {
            tanHalfHfov = tan(Math.toRadians(hfovDeg) / 2.0)
            fx = 1.0 / tanHalfHfov
            aspectWH = outW.toDouble() / outH.toDouble()
            fy = fx * aspectWH
            this.front = front
            tsRealtime = cameraTimestampsAreRealtime
        }
    }

    /** Pembesaran gambar yang dipakai mode saat ini (juga harus dipakai renderer, sudah termasuk di matriks). */
    fun zoom(m: Mode = mode): Double {
        if (m == Mode.OFF) return 1.0
        val lim = m.rollLimitDeg ?: return m.margin
        // margin untuk memutar gambar + sisa margin (x1,25) supaya getaran tetap bisa diredam
        return min(2.6, requiredZoom(lim, aspectWH) * 1.25)
    }

    /** Selisih sudut terbesar antara jalur asli dan jalur halus yang masih aman (tanpa tepi kosong). */
    private fun maxDeviation(m: Mode): Double {
        val z = zoom(m)
        val lim = m.rollLimitDeg
        // sisa margin dalam NDC: tanpa kunci horizon = 1 - 1/z; dengan kunci horizon, sebagian margin sudah terpakai untuk memutar gambar
        val spare = if (lim == null) 1.0 - 1.0 / z else (1.0 / requiredZoom(lim, aspectWH)) - 1.0 / z
        return atan(max(0.0, spare) * tanHalfHfov)
    }

    // ---- riwayat jalur (ring buffer) ----
    private val lock = Any()
    private val n = 4096
    private val ts = LongArray(n)
    private val qb = DoubleArray(n * 4)
    private val sb = DoubleArray(n * 4)
    private val eb = DoubleArray(n * 3)
    private var head = 0
    private var count = 0

    private var q = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
    private var s = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
    private val v = DoubleArray(3)                 // kecepatan sudut jalur halus (kerangka s)
    private val ew = DoubleArray(3)                // arah 'atas' dunia di kerangka dunia (estimasi lambat)
    private var haveEw = false
    private val upNow = doubleArrayOf(0.0, -1.0, 0.0)   // arah 'atas' terukur di kerangka tampilan
    private var haveUp = false
    private var lastT = 0L
    private val tmp3 = DoubleArray(3)

    // ------------------------------------------------------------------ sensor

    fun start() {
        if (gyro == null || thread != null) return
        val t = HandlerThread("gyro-stab").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        reset()
        sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_FASTEST, h)
        val g = gravity ?: accel
        if (g != null) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME, h)
    }

    fun stop() {
        sm.unregisterListener(this)
        thread?.quitSafely()
        thread = null
    }

    fun reset() {
        synchronized(lock) {
            q = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
            s = q.copyOf()
            v.fill(0.0)
            haveEw = false
            haveUp = false
            lastT = 0L
            head = 0
            count = 0
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                if (e.sensor.type == Sensor.TYPE_ACCELEROMETER && gravity != null) return
                val x = e.values[0].toDouble(); val y = e.values[1].toDouble(); val z = e.values[2].toDouble()
                val nn = sqrt(x * x + y * y + z * z)
                if (nn < 1e-3) return
                synchronized(lock) {
                    toDisplay(x / nn, y / nn, z / nn, upNow)
                    haveUp = true
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                synchronized(lock) {
                    toDisplay(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(), tmp3)
                    processGyro(e.timestamp, tmp3[0], tmp3[1], tmp3[2])
                }
            }
        }
    }

    /** Sumbu perangkat -> kerangka tampilan (x kanan, y bawah, z ke depan), gambar tegak. */
    private fun toDisplay(x: Double, y: Double, z: Double, out: DoubleArray) {
        if (!front) { out[0] = x; out[1] = -y; out[2] = -z }      // kamera belakang: menghadap -Z
        else { out[0] = -x; out[1] = -y; out[2] = z }             // kamera depan: menghadap +Z
    }

    private fun processGyro(t: Long, wx: Double, wy: Double, wz: Double) {
        val m = mode
        if (lastT != 0L) {
            val dt = (t - lastT) * 1e-9
            if (dt > 0.0 && dt < 0.2) {
                // 1) orientasi asli
                q = qnorm(qmul(q, qexp(wx * dt, wy * dt, wz * dt)))
                // 2) jalur halus: penghalus alfa-beta
                if (m.tau > 0.0) {
                    val al = 1.0 - exp(-dt / m.tau)
                    val be = al * al / (2.0 - al)
                    val sp = qnorm(qmul(s, qexp(v[0] * dt, v[1] * dt, v[2] * dt)))
                    val er = qlog(qmul(qconj(sp), q))
                    s = qnorm(qmul(sp, qexp(al * er[0], al * er[1], al * er[2])))
                    for (i in 0 until 3) v[i] += be * er[i] / dt
                } else {
                    s = q.copyOf()
                }
                // 3) batasi selisih q^-1 s agar tidak melewati margin pemotongan
                val d = qmul(qconj(q), s)
                val ang = 2.0 * acos(min(1.0, abs(d[0])))
                val amax = maxDeviation(m)
                if (ang > amax && ang > 1e-9) s = qnorm(qslerp(q, s, amax / ang))
                // 4) arah 'atas' dunia di kerangka dunia (perlahan, supaya getaran tangan terbuang rata)
                if (haveUp) {
                    val r = q2m(q)
                    val mx = r[0] * upNow[0] + r[1] * upNow[1] + r[2] * upNow[2]
                    val my = r[3] * upNow[0] + r[4] * upNow[1] + r[5] * upNow[2]
                    val mz = r[6] * upNow[0] + r[7] * upNow[1] + r[8] * upNow[2]
                    if (!haveEw) {
                        ew[0] = mx; ew[1] = my; ew[2] = mz; haveEw = true
                    } else {
                        val a = 1.0 - exp(-dt / UP_TAU)
                        ew[0] += (mx - ew[0]) * a; ew[1] += (my - ew[1]) * a; ew[2] += (mz - ew[2]) * a
                        val nn = sqrt(ew[0] * ew[0] + ew[1] * ew[1] + ew[2] * ew[2])
                        if (nn > 1e-9) { ew[0] /= nn; ew[1] /= nn; ew[2] /= nn }
                    }
                }
            }
        } else if (haveUp && !haveEw) {
            ew[0] = upNow[0]; ew[1] = upNow[1]; ew[2] = upNow[2]; haveEw = true   // q awal = identitas
        }
        lastT = t
        // simpan
        val i = head
        ts[i] = t
        System.arraycopy(q, 0, qb, i * 4, 4)
        System.arraycopy(s, 0, sb, i * 4, 4)
        System.arraycopy(ew, 0, eb, i * 3, 3)
        head = (head + 1) % n
        if (count < n) count++
    }

    // ------------------------------------------------------------------ matriks per frame

    /**
     * Matriks 3x3 (kolom-demi-kolom, siap untuk GLSL mat3) yang mengubah koordinat NDC keluaran (x,y di -1..1, y ke bawah)
     * menjadi koordinat NDC di gambar sumber. Pembesaran (zoom) sudah termasuk.
     * @param frameTimestampNs SENSOR_TIMESTAMP frame (atau SurfaceTexture.getTimestamp())
     * @return false jika belum ada data gyro (pakai matriks identitas)
     */
    fun matrixFor(frameTimestampNs: Long, out: FloatArray): Boolean {
        val m = mode
        identity(out)
        if (m == Mode.OFF || out.size < 9) return false
        val tq = DoubleArray(4); val tsq = DoubleArray(4); val te = DoubleArray(3)
        val rollLim = m.rollLimitDeg
        synchronized(lock) {
            if (count < 2) return false
            val t = frameTimestampNs + timeOffsetNs()
            // cari pasangan sampel yang mengapit t (pencarian biner pada indeks logis)
            val first = (head - count + n) % n
            var lo = 0
            var hi = count - 1
            if (t >= ts[(first + hi) % n]) lo = hi - 1
            else if (t <= ts[first]) lo = 0
            else {
                while (hi - lo > 1) {
                    val mid = (lo + hi) ushr 1
                    if (ts[(first + mid) % n] <= t) lo = mid else hi = mid
                }
            }
            val i0 = (first + lo) % n
            val i1 = (first + lo + 1) % n
            val t0 = ts[i0]; val t1 = ts[i1]
            val f = if (t1 == t0) 0.0 else min(1.0, max(0.0, (t - t0).toDouble() / (t1 - t0).toDouble()))
            qslerpInto(qb, i0 * 4, i1 * 4, f, tq)
            qslerpInto(sb, i0 * 4, i1 * 4, f, tsq)
            for (k in 0 until 3) te[k] = eb[i0 * 3 + k] * (1 - f) + eb[i1 * 3 + k] * f
            if (!haveEw) { /* tanpa sensor gravitasi: kunci horizon tidak aktif */ }
            val haveHorizon = haveEw
            // A = q^-1 * s
            val a = mmul(q2m(qconj(tq)), q2m(tsq))
            var aa = a
            if (rollLim != null && haveHorizon) {
                val rs = q2m(tsq)
                // 'atas' dunia di kerangka kamera virtual: R_s^T * ew
                val ux = rs[0] * te[0] + rs[3] * te[1] + rs[6] * te[2]
                val uy = rs[1] * te[0] + rs[4] * te[1] + rs[7] * te[2]
                val phi = atan2(ux, -uy)
                val lim = if (rollLim >= 360.0) Math.PI else Math.toRadians(rollLim)
                val th = max(-lim, min(lim, phi))
                aa = mmul(a, rotZ(th))
            }
            // H = K * A * K^-1 * diag(1/zoom, 1/zoom, 1)
            val z = zoom(m)
            val kd = doubleArrayOf(fx, fy, 1.0)
            val h = DoubleArray(9)
            for (r in 0 until 3) for (c in 0 until 3) {
                var value = kd[r] * aa[r * 3 + c] / kd[c]
                if (c < 2) value /= z
                h[r * 3 + c] = value
            }
            // baris-demi-baris -> kolom-demi-kolom
            for (r in 0 until 3) for (c in 0 until 3) out[c * 3 + r] = h[r * 3 + c].toFloat()
        }
        return true
    }

    private fun timeOffsetNs(): Long =
        if (tsRealtime) 0L
        else SystemClock.elapsedRealtimeNanos() - SystemClock.uptimeMillis() * 1_000_000L   // kamera memakai CLOCK_MONOTONIC

    private fun identity(o: FloatArray) {
        for (i in 0 until min(9, o.size)) o[i] = 0f
        if (o.size >= 9) { o[0] = 1f; o[4] = 1f; o[8] = 1f }
    }

    // ------------------------------------------------------------------ aljabar kuaternion / matriks

    private fun qmul(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
        a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0]
    )

    private fun qconj(a: DoubleArray) = doubleArrayOf(a[0], -a[1], -a[2], -a[3])

    private fun qnorm(a: DoubleArray): DoubleArray {
        val nn = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2] + a[3] * a[3])
        return if (nn < 1e-12) doubleArrayOf(1.0, 0.0, 0.0, 0.0) else doubleArrayOf(a[0] / nn, a[1] / nn, a[2] / nn, a[3] / nn)
    }

    /** Rotasi vektor (rad) -> kuaternion. */
    private fun qexp(x: Double, y: Double, z: Double): DoubleArray {
        val ang = sqrt(x * x + y * y + z * z)
        if (ang < 1e-12) return doubleArrayOf(1.0, x / 2, y / 2, z / 2)
        val sn = sin(ang / 2) / ang
        return doubleArrayOf(cos(ang / 2), x * sn, y * sn, z * sn)
    }

    /** Kuaternion -> vektor rotasi (rad). */
    private fun qlog(a0: DoubleArray): DoubleArray {
        val a = if (a0[0] < 0) doubleArrayOf(-a0[0], -a0[1], -a0[2], -a0[3]) else a0
        val nn = sqrt(a[1] * a[1] + a[2] * a[2] + a[3] * a[3])
        if (nn < 1e-12) return doubleArrayOf(a[1] * 2, a[2] * 2, a[3] * 2)
        val k = 2.0 * atan2(nn, a[0]) / nn
        return doubleArrayOf(a[1] * k, a[2] * k, a[3] * k)
    }

    private fun qslerp(a: DoubleArray, b0: DoubleArray, t: Double): DoubleArray {
        val out = DoubleArray(4)
        slerp(a[0], a[1], a[2], a[3], b0[0], b0[1], b0[2], b0[3], t, out)
        return out
    }

    private fun qslerpInto(buf: DoubleArray, ia: Int, ib: Int, t: Double, out: DoubleArray) {
        slerp(buf[ia], buf[ia + 1], buf[ia + 2], buf[ia + 3], buf[ib], buf[ib + 1], buf[ib + 2], buf[ib + 3], t, out)
    }

    private fun slerp(aw: Double, ax: Double, ay: Double, az: Double, bw0: Double, bx0: Double, by0: Double, bz0: Double, t: Double, out: DoubleArray) {
        var bw = bw0; var bx = bx0; var by = by0; var bz = bz0
        var d = aw * bw + ax * bx + ay * by + az * bz
        if (d < 0) { bw = -bw; bx = -bx; by = -by; bz = -bz; d = -d }
        val ka: Double
        val kb: Double
        if (d > 0.9995) { ka = 1 - t; kb = t }
        else {
            val th = acos(d)
            val sn = sin(th)
            ka = sin((1 - t) * th) / sn
            kb = sin(t * th) / sn
        }
        val w = ka * aw + kb * bw; val x = ka * ax + kb * bx; val y = ka * ay + kb * by; val z = ka * az + kb * bz
        val nn = sqrt(w * w + x * x + y * y + z * z)
        out[0] = w / nn; out[1] = x / nn; out[2] = y / nn; out[3] = z / nn
    }

    /** Matriks rotasi 3x3 (baris-demi-baris) dari kuaternion. */
    private fun q2m(a: DoubleArray): DoubleArray {
        val w = a[0]; val x = a[1]; val y = a[2]; val z = a[3]
        return doubleArrayOf(
            1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
            2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
            2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)
        )
    }

    private fun mmul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val o = DoubleArray(9)
        for (r in 0 until 3) for (c in 0 until 3) o[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        return o
    }

    private fun rotZ(a: Double): DoubleArray {
        val c = cos(a); val sn = sin(a)
        return doubleArrayOf(c, -sn, 0.0, sn, c, 0.0, 0.0, 0.0, 1.0)
    }

    companion object {
        private const val UP_TAU = 1.0

        /**
         * Pembesaran minimum agar gambar yang diputar sebesar rollDeg tidak menampakkan tepi kosong.
         * aspectWH = lebar / tinggi keluaran. Untuk 360° dipakai kasus terburuk (sudut atan(rasio)).
         */
        fun requiredZoom(rollLimitDeg: Double, aspectWH: Double): Double {
            val ar = max(aspectWH, 1.0 / aspectWH)
            val worst = atan(ar)
            val th = if (rollLimitDeg >= 180.0) worst else min(Math.toRadians(min(rollLimitDeg, 90.0)), worst)
            return cos(th) + ar * sin(th)
        }
    }
}

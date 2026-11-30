package com.jordi.jordicam2

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.SystemClock
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Perekam "Live Photo": video + audio di-encode terus-menerus ke ring buffer (6 detik terakhir).
 * Saat shutter ditekan, [buildClip] mengambil ~1,5 detik sebelum dan sesudah shutter lalu
 * menyimpannya ke MP4. Hasilnya digabung dengan foto menjadi satu berkas Motion Photo.
 */
class LiveRecorder(
    private val w: Int,
    private val h: Int,
    private val withAudio: Boolean,
    private val realtimeClock: Boolean
) {
    class Frame(val data: ByteArray, val ptsUs: Long, val key: Boolean)

    private val lock = Any()
    private val video = ArrayDeque<Frame>()
    private val audio = ArrayDeque<Frame>()
    @Volatile private var videoFormat: MediaFormat? = null
    @Volatile private var audioFormat: MediaFormat? = null
    @Volatile private var running = false
    private var vCodec: MediaCodec? = null
    private var aCodec: MediaCodec? = null
    private var audioRec: AudioRecord? = null
    private var vThread: Thread? = null
    private var aThread: Thread? = null
    private val keepUs = 6_000_000L

    lateinit var surface: Surface
        private set

    fun start() {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val vc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = vc.createInputSurface()
        vc.start()
        vCodec = vc
        running = true
        vThread = thread(name = "live-video") { drainVideo(vc) }
        if (withAudio) {
            try { startAudio() } catch (_: Exception) { /* tanpa audio */ }
        }
    }

    fun stop() {
        running = false
        try { vThread?.join(300) } catch (_: Exception) {}
        try { aThread?.join(300) } catch (_: Exception) {}
        try { audioRec?.stop(); audioRec?.release() } catch (_: Exception) {}
        try { vCodec?.stop(); vCodec?.release() } catch (_: Exception) {}
        try { aCodec?.stop(); aCodec?.release() } catch (_: Exception) {}
        try { surface.release() } catch (_: Exception) {}
        audioRec = null; vCodec = null; aCodec = null
    }

    private fun nowUs() = SystemClock.elapsedRealtimeNanos() / 1000

    private fun trim(q: ArrayDeque<Frame>) {
        val newest = q.last().ptsUs
        while (q.size > 1 && newest - q.first().ptsUs > keepUs) q.removeFirst()
    }

    private fun drainVideo(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var offset = Long.MIN_VALUE
        try {
            while (running) {
                val idx = c.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    videoFormat = c.outputFormat
                } else if (idx >= 0) {
                    val buf = c.getOutputBuffer(idx)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (buf != null && info.size > 0 && !isConfig) {
                        if (offset == Long.MIN_VALUE) {
                            offset = if (realtimeClock) 0L else nowUs() - info.presentationTimeUs
                        }
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buf.get(data)
                        val key = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        synchronized(lock) {
                            video.addLast(Frame(data, info.presentationTimeUs + offset, key))
                            trim(video)
                        }
                    }
                    c.releaseOutputBuffer(idx, false)
                }
            }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        val rate = 44100
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return }
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val ac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        ac.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        ac.start()
        audioRec = rec
        aCodec = ac
        rec.startRecording()
        aThread = thread(name = "live-audio") { audioLoop(rec, ac, rate) }
    }

    private fun audioLoop(rec: AudioRecord, ac: MediaCodec, rate: Int) {
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(4096)
        val startUs = nowUs()
        var samples = 0L
        try {
            while (running) {
                val n = rec.read(pcm, 0, pcm.size)
                if (n <= 0) continue
                val inIdx = ac.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val ib = ac.getInputBuffer(inIdx) ?: continue
                    ib.clear()
                    ib.put(pcm, 0, n)
                    ac.queueInputBuffer(inIdx, 0, n, startUs + samples * 1_000_000L / rate, 0)
                    samples += (n / 2).toLong()
                }
                while (true) {
                    val o = ac.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { audioFormat = ac.outputFormat; continue }
                    if (o < 0) break
                    val b = ac.getOutputBuffer(o)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (b != null && info.size > 0 && !isConfig) {
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        b.get(data)
                        synchronized(lock) {
                            audio.addLast(Frame(data, info.presentationTimeUs, true))
                            trim(audio)
                        }
                    }
                    ac.releaseOutputBuffer(o, false)
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Gabungkan potongan ~[preUs] sebelum shutter sampai sekarang ke [out] (MP4).
     * Mengembalikan posisi foto utama di dalam klip (mikrodetik), atau null kalau gagal.
     */
    fun buildClip(shutterUs: Long, preUs: Long, orientation: Int, out: File): Long? {
        val v: List<Frame>
        val a: List<Frame>
        synchronized(lock) { v = video.toList(); a = audio.toList() }
        val vf = videoFormat ?: return null
        if (v.isEmpty()) return null
        val target = shutterUs - preUs
        var start = v.indexOfLast { it.key && it.ptsUs <= target }
        if (start < 0) start = v.indexOfFirst { it.key }
        if (start < 0) return null
        val startPts = v[start].ptsUs

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            muxer.setOrientationHint(orientation)
            val vt = muxer.addTrack(vf)
            val af = audioFormat
            val useAudio = af != null && a.isNotEmpty()
            val at = if (useAudio) muxer.addTrack(af!!) else -1
            muxer.start()
            val info = MediaCodec.BufferInfo()
            for (i in start until v.size) {
                val f = v[i]
                info.set(0, f.data.size, f.ptsUs - startPts, if (f.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(vt, ByteBuffer.wrap(f.data), info)
            }
            if (useAudio) {
                for (f in a) {
                    if (f.ptsUs < startPts) continue
                    info.set(0, f.data.size, f.ptsUs - startPts, 0)
                    muxer.writeSampleData(at, ByteBuffer.wrap(f.data), info)
                }
            }
            muxer.stop()
        } finally {
            try { muxer.release() } catch (_: Exception) {}
        }
        return (shutterUs - startPts).coerceAtLeast(0L)
    }
}

/** Menggabungkan JPEG + MP4 menjadi satu berkas "Motion Photo" (format Google, dibaca Google Foto dll.). */
object MotionPhoto {
    fun build(jpeg: ByteArray, video: ByteArray, presentationUs: Long): ByteArray {
        val xmp = xmp(video.size, presentationUs).toByteArray(Charsets.UTF_8)
        val ns = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        val segLen = 2 + ns.size + xmp.size
        if (segLen > 65535 || jpeg.size < 4) return jpeg

        // sisipkan setelah SOI dan segmen APPn di awal (EXIF tetap di depan)
        var pos = 2
        while (pos + 4 <= jpeg.size && (jpeg[pos].toInt() and 0xFF) == 0xFF) {
            val marker = jpeg[pos + 1].toInt() and 0xFF
            if (marker < 0xE0 || marker > 0xEF) break
            val len = ((jpeg[pos + 2].toInt() and 0xFF) shl 8) or (jpeg[pos + 3].toInt() and 0xFF)
            pos += 2 + len
        }
        if (pos > jpeg.size) pos = 2

        val out = ByteArrayOutputStream(jpeg.size + video.size + segLen + 4)
        out.write(jpeg, 0, pos)
        out.write(0xFF); out.write(0xE1)
        out.write(segLen shr 8); out.write(segLen and 0xFF)
        out.write(ns); out.write(xmp)
        out.write(jpeg, pos, jpeg.size - pos)
        out.write(video)
        return out.toByteArray()
    }

    private fun xmp(videoSize: Int, presentationUs: Long): String = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="JordiCam">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
    xmlns:Container="http://ns.google.com/photos/1.0/container/"
    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
    GCamera:MotionPhoto="1"
    GCamera:MotionPhotoVersion="1"
    GCamera:MotionPhotoPresentationTimestampUs="$presentationUs"
    GCamera:MicroVideo="1"
    GCamera:MicroVideoVersion="1"
    GCamera:MicroVideoOffset="$videoSize"
    GCamera:MicroVideoPresentationTimestampUs="$presentationUs">
   <Container:Directory>
    <rdf:Seq>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/>
     </rdf:li>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoSize" Item:Padding="0"/>
     </rdf:li>
    </rdf:Seq>
   </Container:Directory>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""
}

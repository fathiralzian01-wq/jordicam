package com.jordi.jordicam2

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.view.TextureView
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoStable
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.TextStyle

private val Yellow = Color(0xFFFFD60A)
private val RecRed = Color(0xFFFF3B30)
/** Warna area di luar preview (atas/bawah saat rasio 4:3 / 1:1). Makin besar angkanya makin terang. */
private val BackdropGray = Color(0xFF4A4A50)

/** Ukuran huruf tombol mode (FOTO / VIDEO / POTRET / CINEMATIC). Ubah angka ini kalau mau lebih besar/kecil. */
private val ModeFont = 15.sp
private val ModeHPad = 13.dp
private val ModeVPad = 12.dp

private fun liquidEnterTop(): EnterTransition =
    fadeIn(tween(180)) +
        scaleIn(spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow), initialScale = 0.78f, transformOrigin = TransformOrigin(0.5f, 0f)) +
        slideInVertically(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow)) { -it / 3 }

private fun liquidEnterBottom(): EnterTransition =
    fadeIn(tween(180)) +
        scaleIn(spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow), initialScale = 0.82f, transformOrigin = TransformOrigin(0.5f, 1f)) +
        slideInVertically(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow)) { it / 3 }

private fun liquidExitBottom(): ExitTransition =
    fadeOut(tween(140)) +
        scaleOut(tween(200), targetScale = 0.9f, transformOrigin = TransformOrigin(0.5f, 1f)) +
        slideOutVertically(tween(220)) { it / 3 }

private fun liquidExitTop(): ExitTransition =
    fadeOut(tween(140)) +
        scaleOut(tween(200), targetScale = 0.88f, transformOrigin = TransformOrigin(0.5f, 0f)) +
        slideOutVertically(tween(220)) { -it / 3 }

/** Skala + crop supaya preview mengisi view tanpa gepeng (dan mirror untuk kamera depan). */
private fun applyTransform(tv: TextureView, pw: Int, ph: Int, front: Boolean) {
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (vw == 0f || vh == 0f || pw == 0 || ph == 0) return
    val contentAspect = ph.toFloat() / pw.toFloat()
    val viewAspect = vw / vh
    var sx = 1f
    var sy = 1f
    if (viewAspect > contentAspect) sy = viewAspect / contentAspect else sx = contentAspect / viewAspect
    val m = Matrix()
    m.setScale(sx, sy, vw / 2f, vh / 2f) // kamera depan tidak di-mirror
    tv.setTransform(m)
}

// Shader AGSL (Android 13+): blur latar secara langsung di preview. Area elips di sekitar subjek tetap tajam.
private const val DEPTH_AGSL = """
uniform shader image;
uniform float2 center;
uniform float2 radius;
uniform float blur;

half4 main(float2 coord) {
    float2 d = (coord - center) / radius;
    float t = clamp((length(d) - 0.93) / 0.57, 0.0, 1.0);
    float r = blur * t;
    if (r < 0.75) { return image.eval(coord); }
    float4 sum = float4(0.0);
    for (int i = 0; i < 32; i++) {
        float fi = float(i);
        float rr = sqrt((fi + 0.5) / 32.0) * r;
        float a = fi * 2.39996323;
        sum += float4(image.eval(coord + float2(cos(a), sin(a)) * rr));
    }
    return half4(sum / 32.0);
}
"""

// Versi AI: topeng orang dari ML Kit dipakai sebagai pengatur kekuatan blur per piksel.
private const val DEPTH_MASK_AGSL = """
uniform shader image;
uniform shader mask;
uniform float2 maskScale;
uniform float blur;

half4 main(float2 coord) {
    float t = float(mask.eval(coord * maskScale).a);
    float r = blur * t;
    if (r < 0.75) { return image.eval(coord); }
    float4 sum = float4(0.0);
    for (int i = 0; i < 32; i++) {
        float fi = float(i);
        float rr = sqrt((fi + 0.5) / 32.0) * r;
        float a = fi * 2.39996323;
        sum += float4(image.eval(coord + float2(cos(a), sin(a)) * rr));
    }
    return half4(sum / 32.0);
}
"""

private fun depthEffect(tv: TextureView, e: CameraEngine, mask: Bitmap?): RenderEffect? {
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (vw == 0f || vh == 0f || e.previewW == 0) return null
    return try {
        val blurPx = e.depthBlur * 0.06f * vw
        val shader: RuntimeShader
        if (mask != null) {
            shader = RuntimeShader(DEPTH_MASK_AGSL)
            shader.setInputShader("mask", BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            shader.setFloatUniform("maskScale", mask.width / vw, mask.height / vh)
            shader.setFloatUniform("blur", blurPx)
        } else {
            // belum ada orang terdeteksi: elips di sekitar titik yang dipilih
            val contentAspect = e.previewH.toFloat() / e.previewW.toFloat()
            val viewAspect = vw / vh
            var sx = 1f
            var sy = 1f
            if (viewAspect > contentAspect) sy = viewAspect / contentAspect else sx = contentAspect / viewAspect
            val cx = (e.subjectU * vw - vw / 2f) * sx + vw / 2f
            val cy = (e.subjectV * vh - vh / 2f) * sy + vh / 2f
            val rx = vw * (0.15f + 0.35f * e.depthArea) * sx
            shader = RuntimeShader(DEPTH_AGSL)
            shader.setFloatUniform("center", cx, cy)
            shader.setFloatUniform("radius", rx, rx * 1.25f)
            shader.setFloatUniform("blur", blurPx)
        }
        RenderEffect.createRuntimeShaderEffect(shader, "image")
    } catch (t: Throwable) { null }
}

/** Efek preview: blur latar (Android 13+) digabung dengan filter iPhone (Android 12+, hanya mode foto). */
/** Topeng bokeh dari satu objek terpilih: alpha 255 = latar (diburamkan), 0 = objek (tajam). */
private fun pickMaskBitmap(box: TrackBox): Bitmap? {
    val m = box.mask ?: return null
    val w = box.mw
    val h = box.mh
    if (w <= 0 || h <= 0 || m.size < w * h) return null
    return try {
        val px = IntArray(w * h)
        for (i in px.indices) {
            val a = ((1f - m[i]) * 255f).roundToInt().coerceIn(0, 255)
            px[i] = (a shl 16) or (a shl 8) or a
        }
        Bokeh.boxBlur(px, w, h, 2)                       // haluskan tepi
        for (i in px.indices) px[i] = (px[i] and 0xFF) shl 24
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createScaledBitmap(bmp, 512, (512f * h / w).roundToInt().coerceAtLeast(1), true)
        if (big !== bmp) bmp.recycle()
        big
    } catch (_: Throwable) {
        null
    }
}

private fun syncDepth(tv: TextureView, e: CameraEngine, mask: Bitmap?) {
    if (Build.VERSION.SDK_INT < 31) return
    try {
        val colorFx = if (e.filter != FilterFx.NONE && e.mode == CamMode.PHOTO)
            RenderEffect.createColorFilterEffect(e.filter.colorFilter()) else null
        val on = Build.VERSION.SDK_INT >= 33 && e.depth && (e.mode == CamMode.PHOTO || e.vkind == VideoKind.CINEMATIC)
        val depthFx = if (on) depthEffect(tv, e, mask) else null
        val fx = when {
            colorFx != null && depthFx != null -> RenderEffect.createChainEffect(colorFx, depthFx)
            colorFx != null -> colorFx
            else -> depthFx
        }
        tv.setRenderEffect(fx)
    } catch (t: Throwable) {
        tv.setRenderEffect(null)
    }
}

@Composable
fun CameraScreen(engine: CameraEngine) {
    CompositionLocalProvider(LocalGlass provides GlassStyle(engine.glassLiquid, engine.glassDark)) {
        CameraScreenContent(engine)
    }
}

@Composable
private fun CameraScreenContent(engine: CameraEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shutterFlash = remember { Animatable(0f) }
    var showPanel by remember { mutableStateOf(false) }
    var showEv by remember { mutableStateOf(false) }
    var showDepth by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var showDial by remember { mutableStateOf(false) }
    var showPro by remember { mutableStateOf(false) }
    var showAperture by remember { mutableStateOf(false) }
    var showWmDialog by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    var filterThumb by remember { mutableStateOf<Bitmap?>(null) }
    var histoBins by remember { mutableStateOf<FloatArray?>(null) }
    var countdown by remember { mutableStateOf(0) }
    val zoomJob = remember { arrayOfNulls<Job>(1) }
    val focusJob = remember { arrayOfNulls<Job>(1) }
    val lastTapMs = remember { longArrayOf(0L) }
    val trackTarget = remember { mutableStateOf<Offset?>(null) }
    val trackMaskMs = remember { longArrayOf(0L) }   // kapan topeng objek (dari pelacakan) terakhir diperbarui
    var focusPos by remember { mutableStateOf<Offset?>(null) }
    val focusScale = remember { Animatable(1.5f) }
    var previewMask by remember { mutableStateOf<Bitmap?>(null) }
    val textureHolder = remember { arrayOfNulls<TextureView>(1) }
    val video = engine.mode == CamMode.VIDEO
    val fullVideo = video && engine.vratioEff == VideoRatio.R169
    // tinggi panel yang menempel di atas tombol rana (zoom ikut naik supaya tidak tertimpa)
    val dockH = when {
        showFilter && !video -> 150.dp
        showDepth && !video -> 200.dp
        showPro && engine.pro && !video -> 230.dp
        showQuality && video && !engine.recording -> 190.dp
        showEv && !engine.recording && !showAperture -> 112.dp
        else -> 0.dp
    }
    val dockLift by animateDpAsState(dockH, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow), label = "dockLift")

    fun closeOverlays() { showPanel = false; showEv = false; showQuality = false; showDial = false; showPro = false; showFilter = false }

    fun shoot() {
        engine.takePhoto()
        scope.launch { shutterFlash.snapTo(0.7f); shutterFlash.animateTo(0f, tween(220)) }
    }

    // Zoom halus: semua input (pinch / tombol) hanya mengubah TARGET. Nilai zoom sebenarnya
    // mengejar target dengan peredam di ruang logaritmik, jadi gerakannya tidak patah-patah.
    var zoomTarget by remember { mutableStateOf(1f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            last = now
            val cur = engine.zoom
            val tgt = zoomTarget.coerceIn(engine.zoomMin, engine.zoomMax)
            if (abs(tgt - cur) > 0.002f) {
                val a = 1f - exp(-dt / 0.14f)
                engine.changeZoom(cur * (tgt / cur).toDouble().pow(a.toDouble()).toFloat())
            }
        }
    }
    LaunchedEffect(engine.front) { zoomTarget = 1f }
    // di mode video, slider eksposur langsung muncul di bawah (ketuk preview untuk menyembunyikan)
    LaunchedEffect(video) { showEv = video; showQuality = false }
    // bar aperture hanya ada di mode Sinematik
    LaunchedEffect(video, engine.vkind) { if (!(video && engine.vkind == VideoKind.CINEMATIC)) showAperture = false }
    // histogram langsung: ambil gambar kecil dari preview beberapa kali per detik
    LaunchedEffect(engine.histo) {
        if (!engine.histo) { histoBins = null; return@LaunchedEffect }
        while (true) {
            val tv = textureHolder[0]
            if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                val bw = 96
                val bh = (bw * tv.height / tv.width.toFloat()).roundToInt().coerceAtLeast(1)
                val frame = tv.getBitmap(bw, bh)
                if (frame != null) { histoBins = histogramOf(frame); frame.recycle() }
            }
            delay(300)
        }
    }
    // miniatur filter: ambil satu gambar kecil dari preview saat panel filter dibuka
    LaunchedEffect(showFilter) {
        if (showFilter) {
            val tv = textureHolder[0]
            if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                filterThumb = try { tv.getBitmap(120, (120 * tv.height / tv.width.toFloat()).roundToInt().coerceAtLeast(1)) } catch (_: Throwable) { null }
            }
        }
    }
    // dial zoom menutup sendiri setelah 2,8 detik tanpa disentuh
    LaunchedEffect(showDial, zoomTarget) { if (showDial) { delay(2800); showDial = false } }

    // AI di preview: ~10x per detik, ambil gambar kecil dari kamera lalu cari orangnya
    LaunchedEffect(engine.depth, engine.mode, engine.vkind) {
        if (!engine.depth || !(engine.mode == CamMode.PHOTO || engine.vkind == VideoKind.CINEMATIC) || Build.VERSION.SDK_INT < 33) {
            previewMask = null
            return@LaunchedEffect
        }
        val seg = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).build()
        )
        try {
            while (true) {
                val tv = textureHolder[0]
                // topeng dari objek yang dipilih (pelacakan) lebih diutamakan daripada deteksi orang
                val trackFresh = SystemClock.elapsedRealtime() - trackMaskMs[0] < 1500L
                if (!trackFresh && tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                    val bw = 256
                    val bh = (bw * tv.height / tv.width.toFloat()).roundToInt().coerceAtLeast(1)
                    val frame = tv.getBitmap(bw, bh)
                    if (frame != null) {
                        val done = CompletableDeferred<SegmentationMask?>()
                        seg.process(InputImage.fromBitmap(frame, 0))
                            .addOnSuccessListener { done.complete(it) }
                            .addOnFailureListener { done.complete(null) }
                        val m = done.await()
                        val raw = m?.let { Bokeh.maskToBitmap(it) }
                        previewMask = raw?.let { r ->
                            val big = Bitmap.createScaledBitmap(r, 512, (512f * r.height / r.width).roundToInt().coerceAtLeast(1), true)
                            if (big !== r) r.recycle()
                            big
                        }
                        frame.recycle()
                    }
                }
                delay(80)
            }
        } finally {
            seg.close()
            previewMask = null
        }
    }

    // setelah ganti mode / rasio, ukuran tampilan baru stabil beberapa saat kemudian (animasi layout):
    // hitung ulang skala preview beberapa kali supaya gambar tidak gepeng / penyok
    LaunchedEffect(engine.mode, engine.vkind, engine.aspect169, engine.vratio, engine.previewW, engine.previewH, engine.front) {
        for (d in longArrayOf(120L, 230L, 450L, 700L)) {
            delay(d)
            textureHolder[0]?.let { applyTransform(it, engine.previewW, engine.previewH, engine.front) }
        }
    }

    // fokus mengikuti objek: cari objek di titik yang diketuk, lalu gerakkan area fokus mengikuti seluruh bentuknya
    LaunchedEffect(engine.trackOn) {
        if (!engine.trackOn) return@LaunchedEffect
        val tracker = FocusTracker()
        var lost = 0
        var sent: TrackBox? = null
        try {
            while (engine.trackOn) {
                val tv = textureHolder[0]
                val t = trackTarget.value
                if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0 && t != null) {
                    val bw = 192
                    val bh = (bw * tv.height / tv.width.toFloat()).roundToInt().coerceAtLeast(1)
                    val frame = tv.getBitmap(bw, bh)
                    if (frame != null) {
                        val box = try { tracker.find(frame, t.x, t.y) } catch (_: Exception) { null }
                        frame.recycle()
                        if (box != null) {
                            lost = 0
                            trackTarget.value = Offset(box.cx, box.cy)
                            focusPos = Offset(box.cx * tv.width, box.cy * tv.height)   // kotak fokus ikut objek
                            if (engine.depth && box.mask != null) {
                                // bokeh: hanya objek yang dipilih yang tajam (bentuk utuh), sama dengan hasil foto
                                pickMaskBitmap(box)?.let { previewMask = it; trackMaskMs[0] = SystemClock.elapsedRealtime() }
                                val cA = engine.previewH.toFloat() / engine.previewW.toFloat()
                                val vA = tv.width.toFloat() / tv.height
                                var ssx = 1f
                                var ssy = 1f
                                if (vA > cA) ssy = vA / cA else ssx = cA / vA
                                engine.setSubject(
                                    ((box.cx - 0.5f) / ssx + 0.5f).coerceIn(0f, 1f),
                                    ((box.cy - 0.5f) / ssy + 0.5f).coerceIn(0f, 1f)
                                )
                            }
                            val prev = sent
                            val moved = prev == null ||
                                abs(box.left - prev.left) > 0.03f || abs(box.top - prev.top) > 0.03f ||
                                abs(box.right - prev.right) > 0.03f || abs(box.bottom - prev.bottom) > 0.03f
                            if (moved) {
                                sent = box
                                // koordinat layar -> koordinat gambar (membalik crop preview)
                                val contentAspect = engine.previewH.toFloat() / engine.previewW.toFloat()
                                val viewAspect = tv.width.toFloat() / tv.height
                                var sx = 1f
                                var sy = 1f
                                if (viewAspect > contentAspect) sy = viewAspect / contentAspect else sx = contentAspect / viewAspect
                                // sedikit diperbesar + ukuran minimum supaya seluruh objek masuk area fokus
                                var bl = box.left; var bt = box.top; var br = box.right; var bb = box.bottom
                                val ex = (br - bl) * 0.08f
                                val ey = (bb - bt) * 0.08f
                                bl -= ex; br += ex; bt -= ey; bb += ey
                                if (br - bl < 0.14f) { val c = (bl + br) / 2f; bl = c - 0.07f; br = c + 0.07f }
                                if (bb - bt < 0.14f) { val c = (bt + bb) / 2f; bt = c - 0.07f; bb = c + 0.07f }
                                engine.trackFocus(
                                    ((bl - 0.5f) / sx + 0.5f).coerceIn(0f, 1f), ((bt - 0.5f) / sy + 0.5f).coerceIn(0f, 1f),
                                    ((br - 0.5f) / sx + 0.5f).coerceIn(0f, 1f), ((bb - 0.5f) / sy + 0.5f).coerceIn(0f, 1f)
                                )
                            }
                        } else if (++lost > 8) {
                            engine.stopTracking()
                            break
                        }
                    }
                }
                delay(250)
            }
        } finally {
            tracker.close()
            if (!engine.focusLocked && !engine.trackOn) focusPos = null
        }
    }

    // setelah pindah video <-> foto (atau ganti rasio): tunggu animasi layout selesai, lalu konfigurasi ulang stream sekali
    val settleFirst = remember { booleanArrayOf(true) }
    LaunchedEffect(video, engine.aspect169) {
        if (settleFirst[0]) { settleFirst[0] = false; return@LaunchedEffect }
        delay(520)
        engine.settleSession()
    }

    // tombol preset: animasi lambat di awal dan akhir, durasi mengikuti jarak zoom
    fun zoomTo(target: Float) {
        zoomJob[0]?.cancel()
        val from = zoomTarget
        val t = target.coerceIn(engine.zoomMin, engine.zoomMax)
        if (abs(from - t) < 0.01f) return
        val octaves = abs(ln(t / from)) / ln(2f)
        val dur = (600 + 450 * octaves).toInt().coerceAtMost(1600)
        zoomJob[0] = scope.launch {
            Animatable(0f).animateTo(1f, tween(dur, easing = CubicBezierEasing(0.45f, 0f, 0.2f, 1f))) {
                zoomTarget = from * (t / from).toDouble().pow(value.toDouble()).toFloat()
            }
            zoomTarget = t
        }
    }

    Box(Modifier.fillMaxSize().background(lerp(BackdropGray, Color.Black, engine.backdropDark.coerceIn(0f, 1f)))) {

        // ---------- Preview ----------
        val targetRatio = if (video) engine.vratioEff.rh.toFloat() / engine.vratioEff.rw
            else if (engine.aspect169) 9f / 16f else 3f / 4f
        val ratioAnim by animateFloatAsState(targetRatio, tween(320, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)), label = "previewRatio")
        val previewMod = if (fullVideo) Modifier.fillMaxSize()
        else Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 56.dp)
            .fillMaxWidth()
            .aspectRatio(ratioAnim)

        Box(previewMod) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                    textureHolder[0] = this
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = engine.setTexture(st)
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                // TextureView bisa mengubah ukuran buffer default mengikuti ukuran tampilan saat layout berubah
                                // (misalnya video <-> foto); kembalikan ke ukuran preview yang dipilih supaya tidak gepeng
                                if (engine.previewW > 0 && engine.previewH > 0) {
                                    try { st.setDefaultBufferSize(engine.previewW, engine.previewH) } catch (_: Exception) {}
                                }
                            }
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                engine.setTexture(null); return true
                            }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                            applyTransform(v as TextureView, engine.previewW, engine.previewH, engine.front)
                            syncDepth(v, engine, previewMask)
                        }
                    }
                },
                update = { applyTransform(it, engine.previewW, engine.previewH, engine.front); syncDepth(it, engine, previewMask) },
                modifier = Modifier.fillMaxSize()
            )

            // lapisan sentuhan: pinch = zoom, tap = fokus, tekan lama = info debug
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, z, _ ->
                            zoomJob[0]?.cancel()
                            // pinch diredam (z^0.8) supaya tidak terlalu sensitif
                            zoomTarget = (zoomTarget * z.toDouble().pow(0.8).toFloat())
                                .coerceIn(engine.zoomMin, engine.zoomMax)
                        }
                    }
                    .pointerInput(Unit) {
                        // posisi sentuhan -> posisi pada gambar (membalik crop/skala preview)
                        fun touchFocus(pos: Offset, lock: Boolean) {
                            val vw = size.width.toFloat()
                            val vh = size.height.toFloat()
                            val contentAspect = engine.previewH.toFloat() / engine.previewW.toFloat()
                            val viewAspect = vw / vh
                            var sx = 1f
                            var sy = 1f
                            if (viewAspect > contentAspect) sy = viewAspect / contentAspect else sx = contentAspect / viewAspect
                            val u = (((pos.x - vw / 2f) / sx + vw / 2f) / vw).coerceIn(0f, 1f)
                            val v = (((pos.y - vh / 2f) / sy + vh / 2f) / vh).coerceIn(0f, 1f)
                            if (engine.depth) engine.setSubject(u, v)
                            if (engine.canFocus) engine.focusAt(u, v, lock, !lock)
                            trackTarget.value = if (lock) null else Offset(pos.x / vw, pos.y / vh)
                            focusPos = pos
                            focusJob[0]?.cancel()
                            focusJob[0] = scope.launch {
                                focusScale.snapTo(1.5f)
                                focusScale.animateTo(1f, tween(220))
                                if (!lock) {
                                    delay(1000)
                                    if (!engine.trackOn) focusPos = null
                                }
                            }
                        }
                        detectTapGestures(
                            // tekan lama = kunci fokus + exposure; tekan lama lagi = lepas kunci
                            onLongPress = { pos ->
                                if (engine.focusLocked) {
                                    engine.unlockFocus()
                                    focusJob[0]?.cancel()
                                    focusPos = null
                                } else if (engine.canFocus || engine.depth) {
                                    touchFocus(pos, true)
                                }
                            },
                            onTap = { pos ->
                                // ketuk dua kali cepat = tampilkan/sembunyikan info debug
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastTapMs[0] < 300L) engine.debugOn = !engine.debugOn
                                lastTapMs[0] = now
                                if (showPanel || showQuality || showEv || showDial || showPro || showFilter) {
                                    closeOverlays()
                                } else if (engine.canFocus || engine.depth) {
                                    touchFocus(pos, false)
                                }
                            }
                        )
                    }
            )

            if (engine.grid) GridOverlay()
            if (engine.fibo > 0) FibonacciOverlay(engine.fibo)
            if (engine.level) LevelOverlay(Modifier.align(Alignment.Center))

            // kotak fokus
            focusPos?.takeIf { !showDial }?.let { p ->
                val half = with(LocalDensity.current) { 36.dp.toPx() }
                Box(
                    Modifier.offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                        .size(72.dp)
                        .graphicsLayer { scaleX = focusScale.value; scaleY = focusScale.value }
                        .border(1.6.dp, Yellow, RoundedCornerShape(6.dp))
                )
            }

        }

        // kilatan saat jepret
        if (shutterFlash.value > 0f) {
            Box(Modifier.fillMaxSize().alpha(shutterFlash.value).background(Color.White))
        }

        // hitung mundur timer
        if (countdown > 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(countdown.toString(), color = Yellow, fontSize = 110.sp, fontWeight = FontWeight.Light)
            }
        }

        // ---------- Bar atas ----------
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally)
        ) {
            if (video && engine.recording) {
                RecordingPill(engine)
            } else {
                if (!video) {
                    Text(
                        if (engine.heic) "HEIF" else "JPEG",
                        color = if (engine.heic) Yellow else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.bounceClick { if (engine.heicOk) engine.toggleFormat() }
                    )
                    Text(
                        "FX", color = if (engine.filter != FilterFx.NONE) Yellow else Color.White,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.bounceClick { showFilter = !showFilter; showDepth = false; showEv = false; showPro = false }
                    )
                }
                if (engine.hasFlash) {
                    TopGlyph(engine.flash != FlashMode.OFF, { engine.cycleFlash() }) { t -> FlashIcon(t, engine.flash, 24.dp) }
                }
                if (video) RatioChip(
                    if (video) engine.vratio.label else if (engine.aspect169) "16:9" else "4:3",
                    if (video) engine.vratio != VideoRatio.R169 else engine.aspect169
                ) { if (video) engine.cycleRatio() else engine.toggleAspect() }
                if (video) {
                    Box(
                        Modifier.bounceClick { showQuality = !showQuality }.liquidGlass(RoundedCornerShape(50))
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            when (engine.vkind) {
                                VideoKind.CINEMATIC -> "CINEMATIC · ${engine.res.label}"
                                VideoKind.SLOMO -> "SLO-MO · ${engine.slomoFps}"
                                VideoKind.TIMELAPSE -> "TIME-LAPSE · ${engine.lapseSpeed}×"
                                else -> "${engine.res.label} · ${engine.fps}"
                            },
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    TopGlyph(engine.live, { engine.toggleLive() }) { t -> LiveIcon(t, engine.live, 24.dp) }
                    if (engine.nightOk) TopIcon(Icons.Rounded.Bedtime, engine.night) { engine.toggleNight() }
                    if (engine.timer > 0) TopGlyph(true, { engine.cycleTimer() }) { t -> TimerIcon(t, 24.dp) }
                    if (engine.ev != 0) TopGlyph(true, { showEv = !showEv; showDepth = false }) { t -> ExposureIcon(t, 24.dp) }
                }
            }
        }

        if (engine.histo) {
            HistogramOverlay(
                histoBins,
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 62.dp, start = 12.dp)
            )
        }

        if (video && engine.vkind == VideoKind.CINEMATIC && engine.depth && !engine.recording) {
            Text(
                "ƒ " + String.format(Locale.US, "%.1f", 16f - 14.6f * engine.depthBlur),
                color = Color.White, fontSize = 13.sp, fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 18.dp, start = 24.dp)
            )
        }

        if (engine.focusLocked) {
            Text(
                "AE/AF TERKUNCI",
                color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .padding(top = 100.dp).background(Yellow, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        if (engine.cineBusy) {
            Text(
                "Memproses bokeh… " + (if (engine.cineProgress >= 0) engine.cineProgress.toString() + "%" else "") + "  (jangan tutup app)",
                color = Yellow, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .padding(top = 64.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }

        if (engine.debugOn) {
            Text(
                engine.debugInfo, color = Yellow, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()
                    .padding(top = 60.dp, start = 8.dp).background(Color.Black.copy(alpha = 0.55f)).padding(4.dp)
            )
        }

        // dial zoom: di luar kotak preview supaya piringannya selalu memanjang sampai tepi bawah layar
        // (foto 4:3, foto 16:9, dan video), dengan posisi dan tampilan yang sama
        if (showDial) {
            // saat merekam, rentang zoom dibatasi seperti di changeZoom (kamera tidak boleh ditukar)
            val dialLo = if (engine.recording && engine.zoom >= 0.995f) maxOf(engine.zoomMin, 1f) else engine.zoomMin
            val dialHi = if (engine.recording && engine.zoom < 0.995f) minOf(engine.zoomMax, 0.995f) else engine.zoomMax
            ZoomDial(
                zoom = zoomTarget,
                zoomMin = dialLo,
                zoomMax = dialHi,
                onZoom = { zoomJob[0]?.cancel(); zoomTarget = it },
                fillBelow = 248.dp + dockLift,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 0.dp)
            )
        }

        // area hitam di belakang baris bawah (galeri / mode / flip) saat rasio 16:9
        // (disembunyikan selama dial zoom tampil, supaya piringan dial tidak terpotong)
        AnimatedVisibility(
            visible = ((fullVideo && !engine.recording) || (!video && engine.aspect169)) && !showDial,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(250)), exit = fadeOut(tween(250))
        ) {
            Box(Modifier.fillMaxWidth().background(Color.Black).navigationBarsPadding().height(84.dp))
        }

        // ---------- Kontrol bawah ----------
        AnimatedVisibility(
            visible = !showPanel && !showWmDialog,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(), exit = fadeOut()
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // ---------- Panel yang menempel di atas tombol rana ----------
                AnimatedVisibility(visible = showFilter && !video, enter = liquidEnterBottom(), exit = liquidExitBottom()) {
                    Column { FilterPanel(engine, filterThumb) { showFilter = false }; Spacer(Modifier.height(14.dp)) }
                }
                AnimatedVisibility(visible = showDepth && !video, enter = liquidEnterBottom(), exit = liquidExitBottom()) {
                    Column { DepthPanel(engine) { showDepth = false }; Spacer(Modifier.height(14.dp)) }
                }
                AnimatedVisibility(visible = showPro && engine.pro && !video, enter = liquidEnterBottom(), exit = liquidExitBottom()) {
                    Column { ProPanel(engine) { showPro = false }; Spacer(Modifier.height(14.dp)) }
                }
                AnimatedVisibility(visible = showQuality && video && !engine.recording, enter = liquidEnterBottom(), exit = liquidExitBottom()) {
                    Column { QualityPanel(engine); Spacer(Modifier.height(14.dp)) }
                }
                AnimatedVisibility(
                    visible = showEv && engine.evMax > engine.evMin && !engine.recording && !showAperture,
                    enter = liquidEnterBottom(), exit = liquidExitBottom()
                ) {
                    Column {
                        EvPanel(engine, video) { showQuality = !showQuality }
                        Spacer(Modifier.height(14.dp))
                    }
                }

                // ---------- Zoom: tepat di atas tombol rana, pil aktif selalu di tengah ----------
                Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                    if (!showDial) ZoomBar(engine, onPreset = { zoomTo(it) }, onLongPress = { showDial = true })
                }
                Spacer(Modifier.height(34.dp))   // jarak zoom ke tombol rana (dinaikkan sedikit dari 22dp)

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // saat merekam, tombol samping hilang: hanya zoom, waktu (atas) dan tombol stop
                    if (!engine.recording) {
                        GlassCircle(46.dp, onClick = {
                            if (video) {
                                if (engine.vkind == VideoKind.CINEMATIC) {
                                    if (showAperture) showAperture = false
                                    else { engine.depth = true; showAperture = true; showQuality = false }
                                } else {
                                    Toast.makeText(context, "Bokeh hanya untuk foto dan mode Sinematik", Toast.LENGTH_SHORT).show()
                                }
                            } else if (!showDepth) {
                                engine.depth = true; showDepth = true; showEv = false
                            } else {
                                showDepth = false
                            }
                        }) {
                            Text(
                                "ƒ", color = if (engine.depth) Yellow else Color.White, fontSize = 21.sp,
                                fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif
                            )
                        }
                    } else Spacer(Modifier.size(46.dp))

                    Shutter(engine) {
                        when {
                            video -> engine.toggleRecord()
                            countdown > 0 -> {}
                            engine.timer > 0 -> scope.launch {
                                for (i in engine.timer downTo 1) { countdown = i; delay(1000) }
                                countdown = 0
                                shoot()
                            }
                            else -> shoot()
                        }
                    }

                    if (!engine.recording) {
                        GlassCircle(46.dp, onClick = { showPanel = true; showEv = false; showQuality = false }) {
                            Canvas(Modifier.size(19.dp)) {
                                val gap = size.width / 3f
                                for (r in 0..2) for (c in 0..2) {
                                    drawCircle(
                                        Color.White, radius = 2.2.dp.toPx(),
                                        center = Offset(gap * (c + 0.5f), gap * (r + 0.5f))
                                    )
                                }
                            }
                        }
                    } else Spacer(Modifier.size(46.dp))
                }
                Spacer(Modifier.height(36.dp))

                // baris paling bawah: tinggi tetap supaya tombol rana tidak turun saat merekam
                Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
                    if (!engine.recording) {
                        if (showAperture && video && engine.vkind == VideoKind.CINEMATIC) {
                            ApertureBar(engine) { showAperture = false }
                        } else {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GalleryThumb(engine) {
                                    val uri = engine.lastUri ?: return@GalleryThumb
                                    try {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW).setDataAndType(uri, engine.lastMime)
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    } catch (_: Exception) {}
                                }
                                ModeCapsule(
                                    engine,
                                    onPortrait = { already -> showDepth = if (already) !showDepth else true; showEv = false; showPro = false; showFilter = false },
                                    onPro = { on -> showPro = on; if (on) { showDepth = false; showEv = false; showQuality = false; showFilter = false } },
                                    onUnsupported = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
                                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                                )
                                val flipRot by animateFloatAsState(if (engine.front) 180f else 0f, tween(450), label = "flipRot")
                                Box(Modifier.bounceClick { engine.flip() }.size(46.dp).liquidGlass(CircleShape), contentAlignment = Alignment.Center) {
                                    Box(Modifier.graphicsLayer { rotationZ = flipRot }) { FlipIcon(Color.White, 28.dp) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---------- Panel pengaturan 3x3 ----------
        AnimatedVisibility(
            visible = showPanel,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(200)) +
                slideInVertically(spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessLow)) { it / 2 } +
                scaleIn(spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessLow), initialScale = 0.86f, transformOrigin = TransformOrigin(0.5f, 1f)),
            exit = fadeOut(tween(160)) + scaleOut(tween(220), targetScale = 0.92f, transformOrigin = TransformOrigin(0.5f, 1f)) +
                slideOutVertically(tween(240)) { it / 2 }
        ) {
            SettingsPanel(
                engine = engine,
                video = video,
                onClose = { showPanel = false },
                onExposure = { showPanel = false; showEv = true; showDepth = false },
                onDepth = { engine.depth = !engine.depth; showPanel = false; showDepth = engine.depth; showEv = false },
                onPro = { engine.togglePro(); showPanel = false; showPro = engine.pro; showDepth = false; showEv = false },
                onFilter = { showPanel = false; showFilter = true; showDepth = false; showEv = false; showPro = false },
                onWatermarkEdit = { showPanel = false; showWmDialog = true }
            )
        }

        AnimatedVisibility(
            visible = showWmDialog,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(200)) + slideInVertically(spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(220)) { it / 2 }
        ) {
            WatermarkPanel(engine) { showWmDialog = false }
        }
    }
}

// =====================================================================================
//  Komponen
// =====================================================================================

@Composable
private fun TopIcon(icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(if (active) Yellow else Color.White, label = "topIcon")
    Icon(
        icon, null, tint = tint,
        modifier = Modifier.bounceClick(onClick = onClick).size(22.dp)
    )
}

@Composable
private fun TopGlyph(active: Boolean, onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    val tint by animateColorAsState(if (active) Yellow else Color.White, label = "topGlyph")
    Box(Modifier.bounceClick(onClick = onClick).size(32.dp), contentAlignment = Alignment.Center) { content(tint) }
}

/** Chip rasio di bar atas: ketuk untuk ganti rasio (foto: 4:3/16:9, video: 16:9/4:3/1:1). */
@Composable
private fun RatioChip(label: String, active: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(if (active) Yellow else Color.White, label = "ratioChip")
    Box(
        Modifier.bounceClick(onClick = onClick)
            .border(1.2.dp, tint, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun GlassCircle(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.bounceClick(onClick = onClick).size(size).liquidGlass(CircleShape),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun Chip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.bounceClick(enabled = enabled, onClick = onClick)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.3f)
        )
    }
}

@Composable
private fun RecordingPill(engine: CameraEngine) {
    var secs by remember { mutableStateOf(0L) }
    LaunchedEffect(engine.recStartMs) {
        while (true) {
            secs = (SystemClock.elapsedRealtime() - engine.recStartMs) / 1000
            delay(250)
        }
    }
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(RecRed).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Text(
            String.format(Locale.US, "%02d.%02d.%02d", secs / 3600, (secs / 60) % 60, secs % 60),
            color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace
        )
    }
}

private fun zoomLabel(z: Float): String =
    if (abs(z - z.roundToInt()) < 0.05f) "${z.roundToInt()}×" else String.format(Locale.US, "%.1f×", z)

private val ZoomShadow = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.55f), blurRadius = 6f))

/**
 * Zoom ala iOS: tanpa kapsul. Hanya pil aktif yang punya lingkaran gelap + angka kuning,
 * dan pil aktif selalu tepat di tengah layar (di atas tombol rana); yang lain di kiri/kanannya.
 */
@Composable
private fun ZoomBar(engine: CameraEngine, onPreset: (Float) -> Unit, onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    val low = engine.zoomMin.takeIf { it < 0.95f && abs(it - 0.5f) > 0.02f }
    val ctx = LocalContext.current
    // 0,5 selalu tampil di kamera belakang; kalau ponsel tidak mengizinkan ultra-wide, tombolnya redup
    val presets = (listOfNotNull(low) + listOf(0.5f, 1f, 2f, 3f, 5f))
        .filter { (it >= engine.zoomMin - 0.01f || (it == 0.5f && !engine.front)) && it <= engine.zoomMax + 0.01f }
    if (presets.size < 2) return
    val activeIdx = presets.indexOfLast { it <= engine.zoom + 0.02f && it >= engine.zoomMin - 0.01f }.coerceAtLeast(0)

    @Composable
    fun Item(p: Float, active: Boolean) {
        val size by animateDpAsState(
            if (active) 40.dp else 30.dp,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "zs"
        )
        val bg by animateColorAsState(if (active) Color.Black.copy(alpha = 0.55f) else Color.Transparent, label = "zb")
        val fg by animateColorAsState(if (active) Yellow else Color.White, label = "zf")
        val ok = p >= engine.zoomMin - 0.01f
        Box(
            Modifier.alpha(if (ok) 1f else 0.4f)
                .bounceClick(onLongClick = { onLongPress() }, onClick = {
                    if (active) onLongPress()
                    else if (ok) onPreset(p)
                    else Toast.makeText(ctx, "Ponsel ini tidak mengizinkan aplikasi membuka kamera ultra-wide (0,5×)", Toast.LENGTH_SHORT).show()
                })
                .size(size).clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                when {
                    active -> zoomLabel(engine.zoom)
                    p < 1f -> ".${(p * 10).roundToInt()}"
                    else -> p.roundToInt().toString()
                },
                color = fg, fontSize = if (active) 14.sp else 13.sp, fontWeight = FontWeight.Bold, style = ZoomShadow
            )
        }
    }

    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
        ) { presets.take(activeIdx).forEach { Item(it, false) } }
        Spacer(Modifier.width(6.dp))
        Item(presets[activeIdx], true)
        Spacer(Modifier.width(6.dp))
        Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start)
        ) { presets.drop(activeIdx + 1).forEach { Item(it, false) } }
    }
}

@Composable
private fun ModeItem(label: String, sel: Boolean, onPlaced: (LayoutCoordinates) -> Unit, onClick: () -> Unit) {
    val fg by animateColorAsState(if (sel) Yellow else Color.White, label = "modeFg")
    Box(
        Modifier.onGloballyPositioned(onPlaced).bounceClick(onClick = onClick)
            .widthIn(min = 66.dp).padding(horizontal = ModeHPad, vertical = ModeVPad),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = ModeFont, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
    }
}

/**
 * Bar mode ala iOS: kapsul lebar tetap, mode terpilih selalu di tengah, mode di kiri/kanannya
 * terpotong di tepi kapsul (tidak tampil penuh). Urutan: LAPSE · SLO-MO · SINEMATIK · VIDEO · FOTO · POTRET · PRO.
 */
@Composable
private fun ModeCapsule(
    engine: CameraEngine, onPortrait: (Boolean) -> Unit, onPro: (Boolean) -> Unit, onUnsupported: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val inVideo = engine.mode == CamMode.VIDEO
    val l = LocalGlass.current.liquid
    val labels = remember { listOf("LAPSE", "SLO-MO", "SINEMATIK", "VIDEO", "FOTO", "POTRET", "PRO") }
    val sel = when {
        inVideo -> when (engine.vkind) {
            VideoKind.CINEMATIC -> "SINEMATIK"
            VideoKind.SLOMO -> "SLO-MO"
            VideoKind.TIMELAPSE -> "LAPSE"
            else -> "VIDEO"
        }
        engine.pro && engine.proOk -> "PRO"
        engine.depth -> "POTRET"
        else -> "FOTO"
    }
    val xs = remember { mutableStateMapOf<String, Float>() }
    val ws = remember { mutableStateMapOf<String, Float>() }
    val hs = remember { mutableStateMapOf<String, Float>() }
    var boxW by remember { mutableStateOf(0f) }
    fun report(key: String, c: LayoutCoordinates) {
        val x = c.positionInParent().x
        val w = c.size.width.toFloat()
        val h = c.size.height.toFloat()
        if (xs[key] != x) xs[key] = x
        if (ws[key] != w) ws[key] = w
        if (hs[key] != h) hs[key] = h
    }
    fun pick(label: String) {
        if (engine.recording) return
        fun leavePro() { if (engine.pro) engine.togglePro(); onPro(false) }
        when (label) {
            "LAPSE" -> { engine.depth = false; leavePro(); engine.selectKind(VideoKind.TIMELAPSE) }
            "SLO-MO" -> {
                engine.depth = false; leavePro()
                if (!engine.selectKind(VideoKind.SLOMO)) onUnsupported("Slo-mo tidak didukung kamera ini")
            }
            "SINEMATIK" -> { leavePro(); engine.selectVideo(true) }
            "VIDEO" -> { engine.depth = false; leavePro(); engine.selectKind(VideoKind.NORMAL) }
            "FOTO" -> { engine.depth = false; leavePro(); engine.changeMode(CamMode.PHOTO) }
            "POTRET" -> {
                val already = !inVideo && engine.depth && !engine.pro
                leavePro()
                if (!already) {
                    if (engine.heic) engine.toggleFormat()
                    engine.depth = true
                    engine.changeMode(CamMode.PHOTO)
                }
                onPortrait(already)
            }
            else -> { // PRO
                if (!engine.proOk) { onUnsupported("Mode Pro tidak didukung kamera ini"); return }
                engine.depth = false
                if (engine.hdr) engine.toggleHdr()
                engine.changeMode(CamMode.PHOTO)
                if (!engine.pro) engine.togglePro()
                onPro(true)
            }
        }
    }
    val spec = spring<Float>(dampingRatio = 0.80f - 0.32f * l, stiffness = 300f)
    val selX = xs[sel] ?: 0f
    val selW = ws[sel] ?: 0f
    val shift by animateFloatAsState(
        if (boxW > 0f && selW > 0f) boxW / 2f - (selX + selW / 2f) else 0f, spec, label = "modeShift"
    )
    val lensX by animateFloatAsState(selX, spec, label = "lensX")
    val lensW by animateFloatAsState(selW, spec, label = "lensW")
    val lensH = hs[sel] ?: 0f
    val dens = LocalDensity.current

    Box(
        modifier.liquidGlass(RoundedCornerShape(50)).padding(4.dp)
            .clip(RoundedCornerShape(50))
            .onSizeChanged { if (boxW != it.width.toFloat()) boxW = it.width.toFloat() }
            .pointerInput(sel) {
                var acc = 0f
                detectHorizontalDragGestures(onDragEnd = { acc = 0f }) { _, d ->
                    acc += d
                    val i = labels.indexOf(sel)
                    if (acc < -40f) { labels.getOrNull(i + 1)?.let { pick(it) }; acc = 0f }
                    else if (acc > 40f) { labels.getOrNull(i - 1)?.let { pick(it) }; acc = 0f }
                }
            }
    ) {
        Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(shift.roundToInt(), 0) }) {
            if (lensW > 1f && lensH > 1f) {
                Box(
                    Modifier.align(Alignment.CenterStart)
                        .offset { IntOffset(lensX.roundToInt(), 0) }
                        .size(with(dens) { lensW.toDp() }, with(dens) { lensH.toDp() })
                        .liquidGlass(RoundedCornerShape(50), 2.4f, false)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                labels.forEach { lb -> ModeItem(lb, sel == lb, { report(lb, it) }) { pick(lb) } }
            }
        }
    }
}

/** Bar aperture/bokeh di bawah (seperti iOS): [X]  ƒ2.0 + skala garis  [reset]. Kiri = ƒ kecil = blur kuat. */
@Composable
private fun ApertureBar(engine: CameraEngine, onClose: () -> Unit) {
    val f = 16f - 14.6f * engine.depthBlur
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(52.dp)
            .liquidGlass(RoundedCornerShape(50)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.bounceClick(onClick = onClose).size(40.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column(
            Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Text("ƒ" + String.format(Locale.US, "%.1f", f), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            ApertureTicks(1f - engine.depthBlur) { engine.depthBlur = 1f - it }
        }
        Box(Modifier.bounceClick { engine.depthBlur = 0.7f }.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun ApertureTicks(pos: Float, onPos: (Float) -> Unit) {
    Canvas(
        Modifier.fillMaxWidth().height(26.dp)
            .pointerInput(Unit) { detectTapGestures { onPos((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    onPos((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        val n = 24
        val cy = size.height / 2f
        val tick = 4.dp.toPx()
        for (i in 0..n) {
            val x = size.width * i / n
            drawLine(
                Color.White.copy(alpha = 0.45f), Offset(x, cy - tick), Offset(x, cy + tick), strokeWidth = 1.2.dp.toPx()
            )
        }
        // titik bawaan (ƒ standar)
        drawCircle(Color.White.copy(alpha = 0.6f), radius = 1.8.dp.toPx(), center = Offset(size.width * 0.3f, cy - tick - 4.dp.toPx()))
        // garis kuning = nilai sekarang
        val x = size.width * pos.coerceIn(0f, 1f)
        drawLine(Yellow, Offset(x, cy - 9.dp.toPx()), Offset(x, cy + 9.dp.toPx()), strokeWidth = 2.dp.toPx())
    }
}

@Composable
private fun Shutter(engine: CameraEngine, onClick: () -> Unit) {
    val video = engine.mode == CamMode.VIDEO
    var tapped by remember { mutableStateOf(false) }
    LaunchedEffect(tapped) { if (tapped) { delay(120); tapped = false } }
    val inner by animateDpAsState(
        if (engine.recording) 30.dp else if (tapped) 50.dp else 62.dp,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "inner"
    )
    val corner by animateDpAsState(if (engine.recording) 8.dp else 31.dp, label = "corner")
    Box(
        Modifier.bounceClick(onClick = { tapped = true; onClick() }).size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(inner).clip(RoundedCornerShape(corner))
                .background(if (video) RecRed else Color.White)
        )
    }
}

@Composable
private fun GalleryThumb(engine: CameraEngine, onClick: () -> Unit) {
    Box(
        Modifier.bounceClick(onClick = onClick).size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center
    ) {
        val t = engine.thumb
        if (t != null) {
            Image(t.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

// ---------------------------------- Panel 3x3 ----------------------------------

/** Muncul membesar dengan jeda berurutan (efek pop seperti iOS). */
@Composable
private fun PopIn(index: Int, content: @Composable () -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index * 28L + 60L)
        a.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
    }
    Box(Modifier.graphicsLayer {
        val v = a.value
        val sc = 0.55f + 0.45f * v
        scaleX = sc; scaleY = sc
        alpha = v.coerceIn(0f, 1f)
    }) { content() }
}

@Composable
private fun SettingsPanel(
    engine: CameraEngine,
    video: Boolean,
    onClose: () -> Unit,
    onExposure: () -> Unit,
    onDepth: () -> Unit,
    onPro: () -> Unit,
    onFilter: () -> Unit,
    onWatermarkEdit: () -> Unit
) {
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.66f).dp
    val tiles: List<@Composable () -> Unit> = listOf(
        {
            Tile("FLASH", engine.flash != FlashMode.OFF, engine.hasFlash, { engine.cycleFlash() }) { tint ->
                FlashIcon(tint, engine.flash, 28.dp)
            }
        },
        {
            Tile("DEPTH", engine.depth, !video && !engine.heic, onDepth) { tint ->
                DepthIcon(tint, 28.dp)
            }
        },
        {
            Tile("LIVE", engine.live, !video, { engine.toggleLive() }) { tint ->
                LiveIcon(tint, engine.live, 28.dp)
            }
        },
        {
            Tile("TIMER", engine.timer > 0, true, { engine.cycleTimer() }) { tint ->
                if (engine.timer > 0) Text("${engine.timer}s", color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                else TimerIcon(tint, 28.dp)
            }
        },
        {
            Tile("EXPOSURE", engine.ev != 0, engine.evMax > engine.evMin, onExposure) { tint ->
                ExposureIcon(tint, 28.dp)
            }
        },
        {
            Tile("FILTER", engine.filter != FilterFx.NONE, !video, onFilter) { tint ->
                StylesIcon(tint, 28.dp)
            }
        },
        {
            Tile(
                "ASPECT", if (video) engine.vratio != VideoRatio.R169 else engine.aspect169, true,
                { if (video) engine.cycleRatio() else engine.toggleAspect() }
            ) { tint ->
                Text(
                    if (video) engine.vratio.label else if (engine.aspect169) "16:9" else "4:3",
                    color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
            }
        },
        {
            Tile("NIGHT MODE", engine.night, engine.nightOk && !video && !engine.pro, { engine.toggleNight() }) { tint ->
                Icon(Icons.Rounded.Bedtime, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        },
        {
            Tile("GRID", engine.grid, true, { engine.grid = !engine.grid }) { tint ->
                GridIcon(tint, 28.dp)
            }
        },
        {
            // ketuk berulang: spiral Fibonacci (golden spiral) 4 arah putar, lalu mati
            Tile("FIBONACCI", engine.fibo > 0, true, { engine.fibo = (engine.fibo + 1) % 5 }) { tint ->
                FiboIcon(tint, 28.dp)
            }
        },
        {
            Tile("LEVEL", engine.level, true, { engine.level = !engine.level }) { tint ->
                LevelIcon(tint, 28.dp)
            }
        },
        {
            Tile("FORMAT", engine.heic, engine.heicOk && !video, { engine.toggleFormat() }) { tint ->
                Text(
                    if (engine.heic) "HEIC" else "JPEG", color = tint, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
            }
        },
        {
            Tile("HISTO", engine.histo, true, { engine.histo = !engine.histo }) { tint ->
                Icon(Icons.Rounded.BarChart, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        },
        {
            Tile(
                "MARK", engine.watermark, !video,
                onWatermarkEdit,
                onLongClick = { engine.watermark = !engine.watermark }
            ) { tint ->
                Icon(Icons.Rounded.BrandingWatermark, null, tint = tint, modifier = Modifier.size(26.dp))
            }
        },
        {
            Tile("HDR", engine.hdr, !video && !engine.heic && !engine.pro, { engine.toggleHdr() }) { tint ->
                HdrBadge(tint, 26.dp)
            }
        },
        {
            Tile("STABIL", engine.stab, true, { engine.toggleStab() }) { tint ->
                Icon(Icons.Rounded.VideoStable, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        },
        {
            Tile("PRO", engine.pro, engine.proOk && !video && !engine.hdr, onPro) { tint ->
                Icon(Icons.Rounded.Tune, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
    )

    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp)
            .liquidGlass(RoundedCornerShape(40.dp), 1.6f)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // gagang: ketuk atau seret ke bawah untuk menutup
        Box(
            Modifier.fillMaxWidth().height(26.dp)
                .pointerInput(Unit) {
                    var acc = 0f
                    detectVerticalDragGestures(onDragEnd = { acc = 0f }) { _, d ->
                        acc += d
                        if (acc > 50f) { acc = 0f; onClose() }
                    }
                }
                .clickable { onClose() },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.width(44.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.55f)))
        }
        Column(
            Modifier.heightIn(max = maxH).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            tiles.chunked(3).forEachIndexed { r, rowTiles ->
                Row(
                    Modifier.fillMaxWidth().padding(top = if (r == 0) 6.dp else 18.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    rowTiles.forEachIndexed { c, t -> PopIn(r * 3 + c) { t() } }
                    repeat(3 - rowTiles.size) { Spacer(Modifier.width(84.dp)) }
                }
            }
            Spacer(Modifier.height(16.dp))
            LookSlider("Liquid glass", engine.glassLiquid, { engine.glassLiquid = it }) { engine.saveLook() }
            LookSlider("Kegelapan kaca (hitam)", engine.glassDark, { engine.glassDark = it }) { engine.saveLook() }
            LookSlider("Latar rasio (abu → hitam)", engine.backdropDark, { engine.backdropDark = it }) { engine.saveLook() }
            Spacer(Modifier.height(8.dp))
            SmallChip("✎  Watermark: " + (if (engine.watermark) engine.wmStyle.label else "Off"), false, true, onWatermarkEdit)
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun LookSlider(title: String, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("${(value * 100).roundToInt()}%", color = Yellow, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value, onValueChange = onChange, onValueChangeFinished = onDone,
            colors = SliderDefaults.colors(
                thumbColor = Yellow, activeTrackColor = Yellow, inactiveTrackColor = Color.White.copy(alpha = 0.3f)
            )
        )
    }
}

/** Efek tekan "liquid": tombol melebar-memipih saat ditekan lalu memantul kenyal. Kekenyalan ikut pengaturan liquid glass. */
private fun Modifier.bounceClick(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val l = LocalGlass.current.liquid
    val sp = spring<Float>(dampingRatio = 0.72f - 0.34f * l, stiffness = 1500f - 800f * l)
    val sx by animateFloatAsState(if (pressed) 0.90f + 0.12f * l else 1f, sp, label = "bx")
    val sy by animateFloatAsState(if (pressed) 0.88f else 1f, sp, label = "by")
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    this
        .graphicsLayer { scaleX = sx; scaleY = sy }
        .pointerInput(enabled, onLongClick != null) {
            detectTapGestures(
                onPress = {
                    if (enabled) {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    }
                },
                onTap = { if (enabled) click() },
                onLongPress = if (onLongClick != null) {
                    { _: Offset -> if (enabled) longClick?.invoke() }
                } else null
            )
        }
}

/** Satu tombol bulat + label. Kuning kalau pengaturannya bukan default. */
@Composable
private fun Tile(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable (Color) -> Unit
) {
    val tint by animateColorAsState(if (active) Yellow else Color.White, label = "tile")
    Column(
        Modifier.bounceClick(enabled = enabled, onLongClick = onLongClick, onClick = onClick)
            .width(84.dp).alpha(if (enabled) 1f else 0.35f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(64.dp).liquidGlass(CircleShape),
            contentAlignment = Alignment.Center
        ) { content(tint) }
        Spacer(Modifier.height(8.dp))
        Text(label, color = tint.copy(alpha = if (active) 1f else 0.85f), fontSize = 10.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
    }
}

@Composable
private fun SmallChip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.bounceClick(enabled = enabled, onClick = onClick)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.3f)
        )
    }
}

private fun shutterLabel(ns: Long): String =
    if (ns >= 400_000_000L) String.format(Locale.US, "%.1fs", ns / 1e9)
    else "1/" + (1e9 / ns).roundToInt()

@Composable
private fun ProPanel(engine: CameraEngine, onClose: () -> Unit) {
    val ys = SliderDefaults.colors(
        thumbColor = Yellow, activeTrackColor = Yellow, inactiveTrackColor = Color.White.copy(alpha = 0.3f)
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).liquidGlass(RoundedCornerShape(30.dp), 1.4f).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("PRO manual", color = Yellow, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallChip("Matikan", false, true) { engine.togglePro(); onClose() }
                SmallChip("Selesai", false, true, onClose)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("ISO ${engine.proIso}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(78.dp))
            val lo = ln(engine.isoMin.toFloat())
            val hi = ln(engine.isoMax.toFloat()).coerceAtLeast(lo + 0.01f)
            Slider(
                value = ln(engine.proIso.toFloat()).coerceIn(lo, hi),
                onValueChange = { engine.updateProIso(exp(it).roundToInt()) },
                valueRange = lo..hi, modifier = Modifier.weight(1f), colors = ys
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(shutterLabel(engine.proShutterNs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(78.dp))
            val lo = ln(engine.expMinNs.toFloat())
            val hi = ln(engine.expMaxNs.toFloat()).coerceAtLeast(lo + 0.01f)
            Slider(
                value = ln(engine.proShutterNs.toFloat()).coerceIn(lo, hi),
                onValueChange = { engine.updateProShutter(exp(it).toLong()) },
                valueRange = lo..hi, modifier = Modifier.weight(1f), colors = ys
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(78.dp)) {
                SmallChip(if (engine.proMf) "MF" else "AF", engine.proMf, engine.minFocusDist > 0f) { engine.updateProMf(!engine.proMf) }
            }
            Slider(
                value = engine.proFocus.coerceIn(0f, engine.minFocusDist.coerceAtLeast(0.01f)),
                onValueChange = { engine.updateProFocus(it) },
                valueRange = 0f..engine.minFocusDist.coerceAtLeast(0.01f),
                enabled = engine.proMf, modifier = Modifier.weight(1f), colors = ys
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WB_LABELS.forEachIndexed { i, label ->
                SmallChip(label, i == engine.proWb, WB_MODES[i] in engine.wbAvail) { engine.updateProWb(i) }
            }
        }
        Text(
            "Kiri = fokus jauh, kanan = dekat. Shutter lambat butuh ponsel yang diam.",
            color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp
        )
    }
}

// ---------------------------------- Panel bawah ----------------------------------

/** Panel kaca di atas tombol rana: nilai (kuning) di kiri, chip di kanan, lalu slider. */
@Composable
private fun DockPanel(
    value: String,
    valueActive: Boolean,
    chips: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .liquidGlass(RoundedCornerShape(30.dp), 1.4f)
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(value, color = if (valueActive) Yellow else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { chips() }
        }
        content()
    }
}

@Composable
private fun DockChip(text: String, active: Boolean = false, onClick: () -> Unit = {}) {
    Box(
        Modifier.bounceClick(onClick = onClick).liquidGlass(RoundedCornerShape(50), 0.8f)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (active) Yellow else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DockSlider(
    value: Float,
    onChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Slider(
        value = value, onValueChange = onChange, valueRange = range, enabled = enabled, modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = Color.White, activeTrackColor = Yellow, inactiveTrackColor = Color.White.copy(alpha = 0.35f)
        ),
        thumb = { Box(Modifier.size(width = 30.dp, height = 22.dp).clip(RoundedCornerShape(50)).background(Color.White)) }
    )
}

private fun qualityLabel(e: CameraEngine): String = when (e.vkind) {
    VideoKind.CINEMATIC -> "CINEMATIC · ${e.res.label}"
    VideoKind.SLOMO -> "SLO-MO · ${e.slomoFps}"
    VideoKind.TIMELAPSE -> "LAPSE · ${e.lapseSpeed}×"
    else -> "${e.res.label} · ${e.fps}"
}

@Composable
private fun EvPanel(engine: CameraEngine, video: Boolean, onQuality: () -> Unit) {
    DockPanel(
        value = String.format(Locale.US, "%+.1f", engine.ev * engine.evStep),
        valueActive = engine.ev != 0,
        chips = {
            if (engine.ev != 0) DockChip("RESET") { engine.changeEv(0) }
            if (video && !engine.recording) DockChip(qualityLabel(engine), false, onQuality)
        }
    ) {
        DockSlider(
            value = engine.ev.toFloat(),
            onChange = { engine.changeEv(it.roundToInt()) },
            range = engine.evMin.toFloat()..engine.evMax.toFloat().coerceAtLeast(engine.evMin + 1f)
        )
    }
}

@Composable
private fun DepthPanel(engine: CameraEngine, onClose: () -> Unit) {
    DockPanel(
        value = "ƒ/" + String.format(Locale.US, "%.1f", 16f - 14.6f * engine.depthBlur),
        valueActive = engine.depth,
        chips = {
            DockChip("AI •", engine.depth)
            DockChip("DEPTH", engine.depth) { engine.depth = !engine.depth }
            DockChip("OK", false, onClose)
        }
    ) {
        DockSlider(value = engine.depthBlur, onChange = { engine.depthBlur = it })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Area", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
            DockSlider(value = engine.depthArea, onChange = { engine.depthArea = it }, modifier = Modifier.weight(1f))
        }
        Text(
            "Ketuk objek di layar untuk memilih yang tetap tajam.",
            color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp
        )
    }
}

@Composable
private fun QualityPanel(engine: CameraEngine) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .liquidGlass(RoundedCornerShape(30.dp), 1.4f).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("NORMAL", engine.vkind == VideoKind.NORMAL, true) { engine.changeKind(VideoKind.NORMAL) }
            Chip("SLO-MO", engine.vkind == VideoKind.SLOMO, engine.slomoOptions.isNotEmpty()) { engine.changeKind(VideoKind.SLOMO) }
            Chip("LAPSE", engine.vkind == VideoKind.TIMELAPSE, true) { engine.changeKind(VideoKind.TIMELAPSE) }
        }
        if (engine.vkind == VideoKind.SLOMO) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                engine.slomoOptions.forEach { f ->
                    Chip("$f fps", f == engine.slomoFps, true) { engine.changeSlomo(f) }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Res.values().forEach { r ->
                    Chip(r.label, r == engine.res, engine.caps.any { it.first == r }) { engine.changeRes(r) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoRatio.values().forEach { vr ->
                    Chip(vr.label, vr == engine.vratio, engine.ratioAvailable(vr)) { engine.changeRatio(vr) }
                }
            }
            if (engine.vkind == VideoKind.TIMELAPSE) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2, 4, 10, 30, 60).forEach { sp ->
                        Chip("${sp}×", sp == engine.lapseSpeed, true) { engine.changeLapse(sp) }
                    }
                }
            } else if (engine.vkind == VideoKind.NORMAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60).forEach { f ->
                        Chip("$f fps", f == engine.fps, (engine.res to f) in engine.caps) { engine.changeFps(f) }
                    }
                }
            }
        }
    }
}


/** Panel filter ala iPhone: baris miniatur yang bisa digeser, filter terpilih diberi bingkai putih. */
@Composable
private fun FilterPanel(engine: CameraEngine, thumb: Bitmap?, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).liquidGlass(RoundedCornerShape(28.dp)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.bounceClick(onClick = onClose).size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
            Text(
                "FILTER", Modifier.weight(1f), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.size(32.dp))
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterFx.values().forEach { fx ->
                val sel = engine.filter == fx
                Column(Modifier.bounceClick { engine.filter = fx }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(58.dp).clip(RoundedCornerShape(10.dp))
                            .background(Color.DarkGray)
                            .border(if (sel) 2.dp else 0.dp, if (sel) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
                    ) {
                        if (thumb != null) {
                            Image(
                                thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                colorFilter = ColorFilter.colorMatrix(ComposeColorMatrix(fx.matrix().array))
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        fx.label, color = if (sel) Yellow else Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, modifier = Modifier.widthIn(max = 66.dp)
                    )
                }
            }
        }
    }
}

/** Panel watermark: On/Off, gaya (Glass / Frame / Polaroid), teks Auto atau Custom, tinggi/lebar/kebulatan. */
@Composable
private fun WatermarkPanel(engine: CameraEngine, onClose: () -> Unit) {
    var text by remember { mutableStateOf(engine.watermarkName) }
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp)
            .liquidGlass(RoundedCornerShape(36.dp), 1.6f).padding(16.dp)
            .heightIn(max = maxH).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.bounceClick(onClick = onClose).size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
            Text(
                "WATERMARK", Modifier.weight(1f), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.size(40.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(if (engine.watermark) "On" else "Off", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Box(Modifier.bounceClick { engine.watermark = true }.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.BrandingWatermark, null, tint = if (engine.watermark) Yellow else Color.White, modifier = Modifier.size(32.dp))
            }
            Box(Modifier.bounceClick { engine.watermark = false }.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, null, tint = if (!engine.watermark) Yellow else Color.White, modifier = Modifier.size(32.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WmStyle.values().forEach { st ->
                SmallChip(st.label, engine.wmStyle == st, true) { engine.wmStyle = st; engine.watermark = true; engine.saveWm() }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallChip("Auto", !engine.wmCustom, true) { engine.wmCustom = false; engine.saveWm() }
            SmallChip("Custom", engine.wmCustom, true) { engine.wmCustom = true; engine.saveWm() }
        }
        if (engine.wmCustom) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(40) }, singleLine = true,
                    placeholder = { Text("Teks watermark") }, modifier = Modifier.weight(1f)
                )
                SmallChip("Save", false, true) { engine.updateWatermarkName(text); engine.watermark = true }
            }
        }
        Spacer(Modifier.height(10.dp))
        LookSlider("HEIGHT", engine.wmHeight, { engine.wmHeight = it }) { engine.saveWm() }
        if (engine.wmStyle == WmStyle.GLASS) {
            LookSlider("WIDTH", engine.wmWidth, { engine.wmWidth = it }) { engine.saveWm() }
            LookSlider("ROUNDNESS", engine.wmRound, { engine.wmRound = it }) { engine.saveWm() }
        } else {
            Text(
                "Width and roundness apply to the Glass style only", color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        SmallChip("RESET", false, true) { engine.resetWm() }
        Spacer(Modifier.height(4.dp))
    }
}


// ---------------------------------------------------------------------------------------------
//  Fibonacci / golden spiral
// ---------------------------------------------------------------------------------------------

private const val PHI_INV = 0.618034f

/** Panduan komposisi spiral Fibonacci. mode 1..4 = empat arah putar spiral. */
@Composable
private fun FibonacciOverlay(mode: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        drawFibonacci(
            mode, strokeW = 2.dp.toPx(), lineW = 1.dp.toPx(),
            main = Color.White.copy(alpha = 0.9f), faint = Color.White.copy(alpha = 0.35f)
        )
    }
}

@Composable
private fun FiboIcon(tint: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        drawFibonacci(4, strokeW = 1.8.dp.toPx(), lineW = 1.dp.toPx(), main = tint, faint = tint.copy(alpha = 0.4f), squares = 4)
    }
}

/**
 * Gambar spiral emas di dalam persegi panjang rasio emas (φ : 1) yang diregangkan memenuhi area.
 * Persegi dipotong berturut-turut (sisi 1, 0,618, 0,382, ...) dan di tiap persegi ditarik seperempat lingkaran.
 */
private fun DrawScope.drawFibonacci(
    mode: Int, strokeW: Float, lineW: Float, main: Color, faint: Color, squares: Int = 9
) {
    val w = size.width
    val h = size.height
    val phi = 1f / PHI_INV
    val rot = intArrayOf(1, 2, 3, 0)[(mode - 1).coerceIn(0, 3)]   // jumlah putaran 90 derajat (searah jarum jam)
    fun map(x: Float, y: Float): Offset {
        var nx = x / phi
        var ny = y
        repeat(rot) { val t = nx; nx = 1f - ny; ny = t }
        return Offset(nx * w, ny * h)
    }

    var px = 0f; var py = 1f           // titik masuk persegi
    var dx = 0f; var dy = -1f          // arah jalan (layar: sumbu y ke bawah)
    var s = 1f
    val spiral = Path()
    var first = true
    for (k in 0 until squares) {
        val rx = -dy                   // sisi kanan dari arah jalan
        val ry = dx
        val cx = px + rx * s           // pusat lingkaran
        val cy = py + ry * s
        val ex = px + (dx + rx) * s    // titik keluar (sudut berseberangan)
        val ey = py + (dy + ry) * s

        // garis batas persegi
        val a = map(minOf(px, ex), minOf(py, ey))
        val b = map(maxOf(px, ex), maxOf(py, ey))
        drawRect(
            faint, topLeft = Offset(minOf(a.x, b.x), minOf(a.y, b.y)),
            size = androidx.compose.ui.geometry.Size(abs(a.x - b.x), abs(a.y - b.y)), style = Stroke(lineW)
        )

        // seperempat lingkaran searah jarum jam
        val a0 = atan2(py - cy, px - cx)
        for (i in 0..16) {
            val ang = a0 + (PI.toFloat() / 2f) * i / 16f
            val pt = map(cx + cos(ang) * s, cy + sin(ang) * s)
            if (first) { spiral.moveTo(pt.x, pt.y); first = false } else spiral.lineTo(pt.x, pt.y)
        }
        px = ex; py = ey; dx = rx; dy = ry; s *= PHI_INV
    }
    drawPath(spiral, main, style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

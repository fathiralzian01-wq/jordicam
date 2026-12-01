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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private val Yellow = Color(0xFFFFD60A)
private val RecRed = Color(0xFFFF3B30)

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

private fun syncDepth(tv: TextureView, e: CameraEngine, mask: Bitmap?) {
    if (Build.VERSION.SDK_INT < 33) return
    val on = e.depth && e.mode == CamMode.PHOTO
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (!on || vw == 0f || vh == 0f || e.previewW == 0) { tv.setRenderEffect(null); return }
    try {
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
        tv.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "image"))
    } catch (t: Throwable) {
        tv.setRenderEffect(null)
    }
}

@Composable
fun CameraScreen(engine: CameraEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shutterFlash = remember { Animatable(0f) }
    var showPanel by remember { mutableStateOf(false) }
    var showEv by remember { mutableStateOf(false) }
    var showDepth by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var showDial by remember { mutableStateOf(false) }
    var showPro by remember { mutableStateOf(false) }
    var histoBins by remember { mutableStateOf<FloatArray?>(null) }
    var countdown by remember { mutableStateOf(0) }
    val zoomJob = remember { arrayOfNulls<Job>(1) }
    val focusJob = remember { arrayOfNulls<Job>(1) }
    var focusPos by remember { mutableStateOf<Offset?>(null) }
    val focusScale = remember { Animatable(1.5f) }
    var previewMask by remember { mutableStateOf<Bitmap?>(null) }
    val textureHolder = remember { arrayOfNulls<TextureView>(1) }
    val video = engine.mode == CamMode.VIDEO

    fun closeOverlays() { showPanel = false; showEv = false; showQuality = false; showDial = false; showPro = false }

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
    // dial zoom menutup sendiri setelah 2,8 detik tanpa disentuh
    LaunchedEffect(showDial, zoomTarget) { if (showDial) { delay(2800); showDial = false } }

    // AI di preview: ~10x per detik, ambil gambar kecil dari kamera lalu cari orangnya
    LaunchedEffect(engine.depth, engine.mode) {
        if (!engine.depth || engine.mode != CamMode.PHOTO || Build.VERSION.SDK_INT < 33) {
            previewMask = null
            return@LaunchedEffect
        }
        val seg = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).build()
        )
        try {
            while (true) {
                val tv = textureHolder[0]
                if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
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

    Box(Modifier.fillMaxSize().background(Color.Black)) {

        // ---------- Preview ----------
        val previewMod = if (video) Modifier.fillMaxSize()
        else Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 56.dp)
            .fillMaxWidth()
            .aspectRatio(if (engine.aspect169) 9f / 16f else 3f / 4f)

        Box(previewMod) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                    textureHolder[0] = this
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = engine.setTexture(st)
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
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
                        detectTapGestures(
                            onLongPress = { engine.debugOn = !engine.debugOn },
                            onTap = { pos ->
                                if (showPanel || showQuality || showEv || showDial || showPro) {
                                    closeOverlays()
                                } else if (engine.canFocus || engine.depth) {
                                    // posisi sentuhan -> posisi pada gambar (membalik crop/skala preview)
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
                                    if (engine.canFocus) engine.focusAt(u, v)
                                    focusPos = pos
                                    focusJob[0]?.cancel()
                                    focusJob[0] = scope.launch {
                                        focusScale.snapTo(1.5f)
                                        focusScale.animateTo(1f, tween(220))
                                        delay(1000)
                                        focusPos = null
                                    }
                                }
                            }
                        )
                    }
            )

            if (engine.grid) GridOverlay()
            if (engine.level) LevelOverlay(Modifier.align(Alignment.Center))

            // kotak fokus
            focusPos?.let { p ->
                val half = with(LocalDensity.current) { 36.dp.toPx() }
                Box(
                    Modifier.offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                        .size(72.dp)
                        .graphicsLayer { scaleX = focusScale.value; scaleY = focusScale.value }
                        .border(1.6.dp, Yellow, RoundedCornerShape(6.dp))
                )
            }

            if (showDial) {
                ZoomDial(
                    zoom = zoomTarget,
                    zoomMin = engine.zoomMin,
                    zoomMax = engine.zoomMax,
                    onZoom = { zoomJob[0]?.cancel(); zoomTarget = it },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (video) 236.dp else 0.dp)
                )
            } else {
                ZoomBar(
                    engine = engine,
                    onPreset = { zoomTo(it) },
                    onLongPress = { showDial = true },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (video) 250.dp else 14.dp)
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
            horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally)
        ) {
            if (video && engine.recording) {
                RecordingPill(engine)
            } else {
                if (engine.hasFlash) {
                    val icon = when (engine.flash) {
                        FlashMode.OFF -> Icons.Rounded.FlashOff
                        FlashMode.AUTO -> Icons.Rounded.FlashAuto
                        FlashMode.ON -> Icons.Rounded.FlashOn
                    }
                    TopIcon(icon, engine.flash != FlashMode.OFF) { engine.cycleFlash() }
                }
                if (video) {
                    Box(
                        Modifier.glass(RoundedCornerShape(50)).clickable { showQuality = !showQuality }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            when (engine.vkind) {
                                VideoKind.SLOMO -> "SLO-MO · ${engine.slomoFps}"
                                VideoKind.TIMELAPSE -> "TIME-LAPSE · ${engine.lapseSpeed}×"
                                else -> "${engine.res.label} · ${engine.fps}"
                            },
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    TopIcon(if (engine.live) Icons.Rounded.MotionPhotosOn else Icons.Rounded.MotionPhotosOff, engine.live) { engine.toggleLive() }
                    if (engine.nightOk) TopIcon(Icons.Rounded.Bedtime, engine.night) { engine.toggleNight() }
                    if (engine.timer > 0) TopIcon(Icons.Rounded.Timer, true) { engine.cycleTimer() }
                    if (engine.ev != 0) TopIcon(Icons.Rounded.Exposure, true) { showEv = !showEv; showDepth = false }
                }
            }
        }

        if (engine.histo) {
            HistogramOverlay(
                histoBins,
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 62.dp, start = 12.dp)
            )
        }

        if (engine.debugOn) {
            Text(
                engine.debugInfo, color = Yellow, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()
                    .padding(top = 60.dp, start = 8.dp).background(Color.Black.copy(alpha = 0.55f)).padding(4.dp)
            )
        }

        // ---------- Panel blur latar ----------
        AnimatedVisibility(
            visible = showDepth && !showPanel && !video,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp, start = 16.dp, end = 16.dp),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 }
        ) {
            DepthPanel(engine) { showDepth = false }
        }

        // ---------- Panel Pro manual ----------
        AnimatedVisibility(
            visible = showPro && engine.pro && !showPanel && !video,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp, start = 16.dp, end = 16.dp),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 }
        ) {
            ProPanel(engine) { showPro = false }
        }

        // ---------- Slider exposure ----------
        AnimatedVisibility(
            visible = showEv && !showPanel,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp, start = 24.dp, end = 24.dp),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 }
        ) {
            Row(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Slider(
                    value = engine.ev.toFloat(),
                    onValueChange = { engine.changeEv(it.roundToInt()) },
                    valueRange = engine.evMin.toFloat()..engine.evMax.toFloat().coerceAtLeast(engine.evMin + 1f),
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = Yellow, activeTrackColor = Yellow, inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                    )
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    String.format(Locale.US, "%+.1f", engine.ev * engine.evStep),
                    color = if (engine.ev != 0) Yellow else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
            }
        }

        // ---------- Panel resolusi & fps (video) ----------
        AnimatedVisibility(
            visible = showQuality && video && !engine.recording,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 }
        ) {
            Column(
                Modifier.glass(RoundedCornerShape(26.dp), 1.3f).padding(14.dp),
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
                    if (engine.vkind == VideoKind.TIMELAPSE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(2, 4, 10, 30, 60).forEach { sp ->
                                Chip("${sp}×", sp == engine.lapseSpeed, true) { engine.changeLapse(sp) }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30, 60).forEach { f ->
                                Chip("$f fps", f == engine.fps, (engine.res to f) in engine.caps) { engine.changeFps(f) }
                            }
                        }
                    }
                }
            }
        }

        // ---------- Kontrol bawah ----------
        AnimatedVisibility(
            visible = !showPanel,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(), exit = fadeOut()
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    GlassCircle(52.dp, onClick = {
                        if (video) {
                            Toast.makeText(context, "Blur latar hanya untuk foto", Toast.LENGTH_SHORT).show()
                        } else if (!showDepth) {
                            engine.depth = true; showDepth = true; showEv = false
                        } else {
                            showDepth = false
                        }
                    }) {
                        Text(
                            "ƒ", color = if (engine.depth) Yellow else Color.White, fontSize = 22.sp,
                            fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif
                        )
                    }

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

                    GlassCircle(52.dp, onClick = { showPanel = true; showEv = false; showQuality = false }) {
                        Canvas(Modifier.size(20.dp)) {
                            val gap = size.width / 3f
                            for (r in 0..2) for (c in 0..2) {
                                drawCircle(
                                    Color.White, radius = 2.3.dp.toPx(),
                                    center = Offset(gap * (c + 0.5f), gap * (r + 0.5f))
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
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
                    ModeCapsule(engine, onPortrait = { showDepth = true; showEv = false })
                    GlassCircle(52.dp, onClick = { engine.flip() }) {
                        Icon(Icons.Rounded.Cameraswitch, null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                }
            }
        }

        // ---------- Panel pengaturan 3x3 ----------
        AnimatedVisibility(
            visible = showPanel,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            SettingsPanel(
                engine = engine,
                video = video,
                onClose = { showPanel = false },
                onExposure = { showPanel = false; showEv = true; showDepth = false },
                onDepth = { engine.depth = !engine.depth; showPanel = false; showDepth = engine.depth; showEv = false },
                onPro = { engine.togglePro(); showPanel = false; showPro = engine.pro; showDepth = false; showEv = false }
            )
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
        modifier = Modifier.size(24.dp).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick
        )
    )
}

@Composable
private fun GlassCircle(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).glass(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun Chip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled, onClick = onClick)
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
    Box(Modifier.clip(RoundedCornerShape(50)).background(RecRed).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(String.format(Locale.US, "%02d:%02d", secs / 60, secs % 60), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

private fun zoomLabel(z: Float): String =
    if (abs(z - z.roundToInt()) < 0.05f) "${z.roundToInt()}×" else String.format(Locale.US, "%.1f×", z)

/** Pil zoom: pil aktif membesar, berubah jadi nilai zoom saat ini, dan kuning (seperti iOS). */
@Composable
private fun ZoomBar(engine: CameraEngine, onPreset: (Float) -> Unit, onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    val presets = listOf(0.5f, 1f, 2f, 5f).filter { it >= engine.zoomMin - 0.01f && it <= engine.zoomMax + 0.01f }
    if (presets.size < 2) return
    val activeIdx = presets.indexOfLast { it <= engine.zoom + 0.02f }.coerceAtLeast(0)
    Row(
        modifier.glass(RoundedCornerShape(50), 0.9f).padding(4.dp).animateContentSize(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEachIndexed { i, p ->
            val active = i == activeIdx
            val size by animateDpAsState(
                if (active) 46.dp else 34.dp,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "zs"
            )
            val bg by animateColorAsState(if (active) Color.Black.copy(alpha = 0.5f) else Color.Transparent, label = "zb")
            val fg by animateColorAsState(if (active) Yellow else Color.White, label = "zf")
            Box(
                Modifier.size(size).clip(CircleShape).background(bg).pointerInput(p) {
                    detectTapGestures(onTap = { onPreset(p) }, onLongPress = { onLongPress() })
                },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        active -> zoomLabel(engine.zoom)
                        p < 1f -> ".${(p * 10).roundToInt()}"
                        else -> p.roundToInt().toString()
                    },
                    color = fg, fontSize = if (active) 14.sp else 12.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ModeCapsule(engine: CameraEngine, onPortrait: () -> Unit) {
    Row(
        Modifier.glass(RoundedCornerShape(50), 0.9f).padding(4.dp).pointerInput(Unit) {
            var acc = 0f
            detectHorizontalDragGestures(onDragEnd = { acc = 0f }) { _, d ->
                acc += d
                if (acc < -40f) { engine.changeMode(CamMode.PHOTO); acc = 0f }
                else if (acc > 40f) { engine.changeMode(CamMode.VIDEO); acc = 0f }
            }
        }
    ) {
        listOf("VIDEO", "PHOTO", "PORTRAIT").forEach { label ->
            val sel = when (label) {
                "VIDEO" -> engine.mode == CamMode.VIDEO
                "PHOTO" -> engine.mode == CamMode.PHOTO && !engine.depth
                else -> engine.mode == CamMode.PHOTO && engine.depth
            }
            val bg by animateColorAsState(if (sel) Color.White.copy(alpha = 0.22f) else Color.Transparent, label = "mode")
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(bg)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        when (label) {
                            "VIDEO" -> engine.changeMode(CamMode.VIDEO)
                            "PHOTO" -> { engine.depth = false; engine.changeMode(CamMode.PHOTO) }
                            else -> {
                                if (engine.heic) engine.toggleFormat()
                                engine.depth = true
                                engine.changeMode(CamMode.PHOTO)
                                onPortrait()
                            }
                        }
                    }
                    .padding(horizontal = 9.dp, vertical = 11.dp)
            ) {
                Text(
                    label, color = if (sel) Color.White else Color.White.copy(alpha = 0.65f),
                    fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp
                )
            }
        }
    }
}

@Composable
private fun Shutter(engine: CameraEngine, onClick: () -> Unit) {
    val video = engine.mode == CamMode.VIDEO
    val inner by animateDpAsState(if (engine.recording) 30.dp else 62.dp, label = "inner")
    val corner by animateDpAsState(if (engine.recording) 8.dp else 31.dp, label = "corner")
    Box(
        Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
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
        Modifier.size(52.dp).glass(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val t = engine.thumb
        if (t != null) {
            Image(t.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
    }
}

// ---------------------------------- Panel 3x3 ----------------------------------

@Composable
private fun SettingsPanel(
    engine: CameraEngine,
    video: Boolean,
    onClose: () -> Unit,
    onExposure: () -> Unit,
    onDepth: () -> Unit,
    onPro: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)
            .glass(RoundedCornerShape(40.dp), 1.6f)
            .pointerInput(Unit) {
                var acc = 0f
                detectVerticalDragGestures(onDragEnd = { acc = 0f }) { _, d ->
                    acc += d
                    if (acc > 60f) { acc = 0f; onClose() }
                }
            }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.width(44.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.55f))
                .clickable { onClose() }
        )
        Spacer(Modifier.height(16.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tile("FLASH", engine.flash != FlashMode.OFF, engine.hasFlash, { engine.cycleFlash() }) { tint ->
                Icon(
                    when (engine.flash) {
                        FlashMode.OFF -> Icons.Rounded.FlashOff
                        FlashMode.AUTO -> Icons.Rounded.FlashAuto
                        FlashMode.ON -> Icons.Rounded.FlashOn
                    }, null, tint = tint, modifier = Modifier.size(28.dp)
                )
            }
            Tile("LIVE", engine.live, !video, { engine.toggleLive() }) { tint ->
                Icon(
                    if (engine.live) Icons.Rounded.MotionPhotosOn else Icons.Rounded.MotionPhotosOff,
                    null, tint = tint, modifier = Modifier.size(28.dp)
                )
            }
            Tile("ASPECT", engine.aspect169, !video, { engine.toggleAspect() }) { tint ->
                Text(if (engine.aspect169) "16:9" else "4:3", color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Tile("TIMER", engine.timer > 0, true, { engine.cycleTimer() }) { tint ->
                if (engine.timer > 0) Text("${engine.timer}s", color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                else Icon(Icons.Rounded.TimerOff, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tile("EXPOSURE", engine.ev != 0, engine.evMax > engine.evMin, onExposure) { tint ->
                Icon(Icons.Rounded.Exposure, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("STYLES", engine.styleIdx != 0, engine.effects.size > 1, { engine.cycleStyle() }) { tint ->
                Icon(Icons.Rounded.Palette, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("DEPTH", engine.depth, !video && !engine.heic, onDepth) { tint ->
                Icon(Icons.Rounded.BlurOn, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("NIGHT", engine.night, engine.nightOk && !video && !engine.pro, { engine.toggleNight() }) { tint ->
                Icon(Icons.Rounded.Bedtime, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tile("FORMAT", engine.heic, engine.heicOk && !video, { engine.toggleFormat() }) { tint ->
                Text(
                    if (engine.heic) "HEIC" else "JPEG", color = tint, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
            }
            Tile("GRID", engine.grid, true, { engine.grid = !engine.grid }) { tint ->
                Icon(Icons.Rounded.GridOn, null, tint = tint, modifier = Modifier.size(26.dp))
            }
            Tile("LEVEL", engine.level, true, { engine.level = !engine.level }) { tint ->
                Icon(Icons.Rounded.Straighten, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("HISTO", engine.histo, true, { engine.histo = !engine.histo }) { tint ->
                Icon(Icons.Rounded.BarChart, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tile("MARK", engine.watermark, !video, { engine.watermark = !engine.watermark }) { tint ->
                Icon(Icons.Rounded.BrandingWatermark, null, tint = tint, modifier = Modifier.size(26.dp))
            }
            Tile("HDR", engine.hdr, !video && !engine.heic && !engine.pro, { engine.toggleHdr() }) { tint ->
                Icon(Icons.Rounded.HdrOn, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("STABIL", engine.stab, true, { engine.toggleStab() }) { tint ->
                Icon(Icons.Rounded.VideoStable, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Tile("PRO", engine.pro, engine.proOk && !video && !engine.hdr, onPro) { tint ->
                Icon(Icons.Rounded.Tune, null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** Satu tombol bulat + label. Kuning kalau pengaturannya bukan default. */
@Composable
private fun Tile(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable (Color) -> Unit
) {
    val tint by animateColorAsState(if (active) Yellow else Color.White, label = "tile")
    Column(
        Modifier.width(76.dp).alpha(if (enabled) 1f else 0.35f).clickable(
            enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(54.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.38f))
                .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center
        ) { content(tint) }
        Spacer(Modifier.height(7.dp))
        Text(label, color = tint.copy(alpha = if (active) 1f else 0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
    }
}


@Composable
private fun SmallChip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled, onClick = onClick)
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
        Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), 1.5f).padding(horizontal = 16.dp, vertical = 12.dp),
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

@Composable
private fun DepthPanel(engine: CameraEngine, onClose: () -> Unit) {
    val yellowSlider = SliderDefaults.colors(
        thumbColor = Yellow, activeTrackColor = Yellow, inactiveTrackColor = Color.White.copy(alpha = 0.3f)
    )
    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), 1.5f).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Blur latar belakang", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (engine.depth) "ON" else "OFF", engine.depth, true) { engine.depth = !engine.depth }
                Chip("Selesai", false, true, onClose)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "ƒ" + String.format(Locale.US, "%.1f", 16f - 14.6f * engine.depthBlur),
                color = if (engine.depth) Yellow else Color.White, fontSize = 14.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.width(60.dp)
            )
            Slider(
                value = engine.depthBlur, onValueChange = { engine.depthBlur = it },
                modifier = Modifier.weight(1f), colors = yellowSlider
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Area", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(60.dp))
            Slider(
                value = engine.depthArea, onValueChange = { engine.depthArea = it },
                modifier = Modifier.weight(1f), colors = yellowSlider
            )
        }
        Text(
            "Ketuk objek di layar untuk memilih yang tetap tajam. Wajah dikenali otomatis.",
            color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp
        )
    }
}

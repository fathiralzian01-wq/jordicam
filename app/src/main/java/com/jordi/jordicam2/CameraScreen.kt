package com.jordi.jordicam2

import android.content.Intent
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val Yellow = Color(0xFFFFD60A)
private val RecRed = Color(0xFFFF3B30)

/** Skala + crop supaya preview mengisi view tanpa gepeng (dan mirror untuk kamera depan). */
private fun applyTransform(tv: TextureView, pw: Int, ph: Int, front: Boolean) {
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (vw == 0f || vh == 0f || pw == 0 || ph == 0) return
    val contentAspect = ph.toFloat() / pw.toFloat() // layar portrait: lebar/tinggi
    val viewAspect = vw / vh
    var sx = 1f
    var sy = 1f
    if (viewAspect > contentAspect) sy = viewAspect / contentAspect else sx = contentAspect / viewAspect
    val m = Matrix()
    m.setScale(if (front) -sx else sx, sy, vw / 2f, vh / 2f)
    tv.setTransform(m)
}

@Composable
fun CameraScreen(engine: CameraEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shutterFlash = remember { Animatable(0f) }
    var showQuality by remember { mutableStateOf(false) }
    val video = engine.mode == CamMode.VIDEO

    Box(Modifier.fillMaxSize().background(Color.Black)) {

        // ---------- Preview ----------
        val previewMod = if (video) Modifier.fillMaxSize()
        else Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 64.dp)
            .fillMaxWidth()
            .aspectRatio(3f / 4f)

        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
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
                    }
                }
            },
            update = { applyTransform(it, engine.previewW, engine.previewH, engine.front) },
            modifier = previewMod.pointerInput(Unit) {
                detectTransformGestures { _, _, z, _ -> engine.changeZoom(engine.zoom * z) }
            }
        )

        // kilatan saat jepret
        if (shutterFlash.value > 0f) {
            Box(Modifier.fillMaxSize().alpha(shutterFlash.value).background(Color.White))
        }

        // ---------- Bar atas ----------
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (engine.hasFlash) {
                val icon = when (engine.flash) {
                    FlashMode.OFF -> Icons.Rounded.FlashOff
                    FlashMode.AUTO -> Icons.Rounded.FlashAuto
                    FlashMode.ON -> Icons.Rounded.FlashOn
                }
                GlassButton(icon, tint = if (engine.flash == FlashMode.OFF) Color.White else Yellow) { engine.cycleFlash() }
            } else Spacer(Modifier.size(44.dp))

            when {
                engine.recording -> RecordingPill(engine)
                video -> Box(
                    Modifier.glass(RoundedCornerShape(50)).clickable { showQuality = !showQuality }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("${engine.res.label} · ${engine.fps}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                else -> Spacer(Modifier.size(44.dp))
            }

            Spacer(Modifier.size(44.dp))
        }

        // ---------- Panel resolusi & fps ----------
        AnimatedVisibility(
            visible = showQuality && video && !engine.recording,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp),
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f)
        ) {
            Column(
                Modifier.glass(RoundedCornerShape(26.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Res.values().forEach { r ->
                        Chip(r.label, r == engine.res, engine.caps.any { it.first == r }) { engine.changeRes(r) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60).forEach { f ->
                        Chip("$f fps", f == engine.fps, (engine.res to f) in engine.caps) { engine.changeFps(f) }
                    }
                }
            }
        }

        // ---------- Kontrol bawah ----------
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ZoomBar(engine)
            Spacer(Modifier.height(14.dp))
            ModeSelector(engine)
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp),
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
                Shutter(engine) {
                    scope.launch { shutterFlash.snapTo(0.7f); shutterFlash.animateTo(0f, tween(220)) }
                }
                GlassButton(Icons.Rounded.Cameraswitch, size = 52.dp) { engine.flip() }
            }
        }
    }
}

@Composable
private fun GlassButton(icon: ImageVector, size: androidx.compose.ui.unit.Dp = 44.dp, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier.size(size).glass(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f)) }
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
        Text(String.format("%02d:%02d", secs / 60, secs % 60), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ZoomBar(engine: CameraEngine) {
    val presets = listOf(0.5f, 1f, 2f, 5f).filter { it >= engine.zoomMin - 0.01f && it <= engine.zoomMax + 0.01f }
    if (presets.size < 2) return
    Row(
        Modifier.glass(RoundedCornerShape(50)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        presets.forEach { p ->
            val sel = abs(engine.zoom - p) < 0.05f
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(if (sel) Color.Black.copy(alpha = 0.45f) else Color.Transparent)
                    .clickable { engine.changeZoom(p) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (p % 1f == 0f) "${p.toInt()}×" else "$p×",
                    color = if (sel) Yellow else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ModeSelector(engine: CameraEngine) {
    Row(
        Modifier.pointerInput(Unit) {
            var acc = 0f
            detectHorizontalDragGestures(onDragEnd = { acc = 0f }) { _, d ->
                acc += d
                if (acc < -50f) { engine.changeMode(CamMode.PHOTO); acc = 0f }
                else if (acc > 50f) { engine.changeMode(CamMode.VIDEO); acc = 0f }
            }
        },
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        listOf(CamMode.VIDEO to "VIDEO", CamMode.PHOTO to "FOTO").forEach { (m, label) ->
            Text(
                label,
                color = if (engine.mode == m) Yellow else Color.White.copy(alpha = 0.7f),
                fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) { engine.changeMode(m) }.padding(8.dp)
            )
        }
    }
}

@Composable
private fun Shutter(engine: CameraEngine, onPhotoShot: () -> Unit) {
    val video = engine.mode == CamMode.VIDEO
    val inner by animateDpAsState(if (engine.recording) 30.dp else 62.dp, label = "inner")
    val corner by animateDpAsState(if (engine.recording) 8.dp else 31.dp, label = "corner")
    Box(
        Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (video) engine.toggleRecord() else { engine.takePhoto(); onPhotoShot() }
            },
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
        Modifier.size(52.dp).glass(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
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

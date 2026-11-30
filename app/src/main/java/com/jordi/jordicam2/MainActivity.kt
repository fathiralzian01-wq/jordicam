package com.jordi.jordicam2

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private lateinit var engine: CameraEngine

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT)
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = CameraEngine(applicationContext)

        setContent {
            var granted by remember { mutableStateOf(hasCamera()) }
            val perms = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                granted = result[Manifest.permission.CAMERA] == true || hasCamera()
                if (granted) engine.resume()
            }
            LaunchedEffect(Unit) { if (!granted) launcher.launch(perms) }

            if (granted) {
                CameraScreen(engine)
            } else {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    Button(onClick = { launcher.launch(perms) }) { Text("Izinkan akses kamera") }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        engine.resume()
    }

    override fun onPause() {
        engine.pause()
        super.onPause()
    }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }
}

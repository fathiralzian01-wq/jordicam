# JordiCam2

Kamera Android (Kotlin + Jetpack Compose + Camera2) dengan UI ala kamera iPhone dan efek liquid glass.

## Fitur
- Video 1080p / 2K / 4K, masing-masing 30 dan 60 fps (hanya yang didukung perangkat yang bisa dipilih)
- Foto 4:3 resolusi maksimum, flash off/auto/on (torch saat video)
- Zoom preset 0.5× / 1× / 2× / 5× (sesuai kemampuan perangkat) + pinch-to-zoom
- Mode VIDEO | FOTO (tap atau geser), kamera depan/belakang
- Hasil tersimpan ke galeri: Pictures/JordiCam dan Movies/JordiCam

## Cara build
1. Buka folder ini di Android Studio (Ladybug atau lebih baru), tunggu Gradle sync.
2. Colok HP (USB debugging aktif) lalu klik Run.
3. APK: Build > Build APK(s) -> app/build/outputs/apk/debug/app-debug.apk

applicationId = com.jordi.jordicam2 (beda dengan JordiCam lama, jadi bisa terpasang berdampingan).

## File penting
- CameraEngine.kt : logika kamera, deteksi resolusi/fps, rekam, simpan
- CameraScreen.kt : UI dan tata letak
- Glass.kt        : modifier efek liquid glass

## Build tanpa Android Studio (GitHub Actions)
1. Buat repo baru di GitHub, upload seluruh isi folder ini (termasuk folder .github).
2. Buka tab Actions > "Build APK" > tunggu selesai (sekitar 5-10 menit).
3. Buka run yang berhasil, unduh artifact "JordiCam2-debug-apk" (isinya app-debug.apk).

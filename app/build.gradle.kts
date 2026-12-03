plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.jordi.jordicam2"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jordi.jordicam2"
        minSdk = 30
        targetSdk = 35
        // naik otomatis di setiap build GitHub supaya APK baru dianggap update (bukan versi yang sama / lebih lama)
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0"
    }

    // Kunci tanda tangan TETAP: tanpa ini setiap build di GitHub memakai kunci acak baru,
    // sehingga Android menolak APK baru ("bentrok dengan paket yang sudah ada").
    // Berkas app/debug.keystore harus ikut di-commit ke repo.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    // Segmentasi objek umum (bukan cuma orang)
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
}

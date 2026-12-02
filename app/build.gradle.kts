plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.nevaglass.cam"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nevaglass.cam"
        minSdk = 29
        targetSdk = 35
        versionCode = 10
        versionName = "0.9.1"
    }

    // Kunci tanda tangan tetap: APK dari build mana pun bisa dipasang sebagai update di atas yang lama.
    // Nilai bisa ditimpa lewat variabel lingkungan bila kunci dipindah ke GitHub Secrets.
    signingConfigs {
        create("nevacam") {
            storeFile = file(System.getenv("NEVACAM_KEYSTORE") ?: "nevacam.jks")
            storePassword = System.getenv("NEVACAM_STORE_PASSWORD") ?: "d9472782edb9f6d82031e573"
            keyAlias = "nevacam"
            keyPassword = System.getenv("NEVACAM_KEY_PASSWORD") ?: "d9472782edb9f6d82031e573"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("nevacam") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("nevacam")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    val media3 = "1.5.1"
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-transformer:$media3")

    implementation("com.google.guava:guava:33.3.1-android")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.heifwriter:heifwriter:1.0.0")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")

    testImplementation("junit:junit:4.13.2")
}

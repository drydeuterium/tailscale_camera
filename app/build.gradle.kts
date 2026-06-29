plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.tailscalecamera"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.tailscalecamera"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
}

dependencies {
    val cameraXVersion = "1.6.1"

    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
}

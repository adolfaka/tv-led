// Video Lab: a test stand, never released. It plays one clip in different ways (SurfaceView, TextureView, a secure
// SurfaceView) so tools/videolab.py can measure on a TV which of them the capture can read and which it freezes.
plugins {
    id("com.android.application")
}

android {
    namespace = "io.tvled.videolab"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.tvled.videolab"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        warningsAsErrors = true
        abortOnError = true
    }
}

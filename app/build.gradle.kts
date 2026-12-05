import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.tvled"
    compileSdk = 35

    // Release builds are signed with the key in keystore.properties (never committed, see
    // keystore.example.properties); without that file they fall back to the debug key.
    val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    defaultConfig {
        applicationId = "io.tvled"
        minSdk = 26
        targetSdk = 35
        // A release passes its tag's version: ./gradlew assembleRelease -PappVersion=1.2.3.
        // versionCode grows with it (1.2.3 → 10203), so Android takes each release as an update.
        val version = (findProperty("appVersion") as String?)?.removePrefix("v") ?: "1.0.0"
        val (major, minor, patch) = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(version)
            ?.destructured?.toList()?.map(String::toInt)
            ?: error("appVersion must look like 1.2.3, not $version")
        versionCode = major * 10_000 + minor * 100 + patch
        versionName = version
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint {
        // CI runs lintDebug: an error or a warning fails it. What's switched off and why: app/lint.xml.
        warningsAsErrors = true
        abortOnError = true
    }
    packaging {
        resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("dev.mobile:dadb:2.0.0") {
        exclude(group = "org.graalvm.buildtools")
        exclude(group = "org.junit.platform")
        exclude(group = "org.junit.jupiter")
    }
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in unit tests: the real one, to test the JSON of Yandex and GitHub.
    testImplementation("org.json:json:20240303")
}

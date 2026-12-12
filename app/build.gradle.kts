import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipInputStream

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
        // -Pdemo: made-up lights in Yandex and on Matter, to try every screen without touching real ones
        // (settings of their own; no requests to Yandex, no Matter SDK). Never released.
        buildConfigField("boolean", "DEMO", (findProperty("demo") != null).toString())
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // CI runs lintDebug: an error or a warning fails it. What's switched off and why: app/lint.xml.
        warningsAsErrors = true
        abortOnError = true
    }
    packaging {
        resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1")
        // The Matter SDK's library is big: compressed in the APK, unpacked on install.
        jniLibs.useLegacyPackaging = true
    }
    // The Matter SDK (see fetchMatter below): its jars and its native library for 32- and 64-bit ARM.
    sourceSets["main"].jniLibs.directories += "matter/jni"
}

/**
 * Downloads the Matter SDK's prebuilt Android controller (made by tools/build_matter.sh and attached to the
 * GitHub release matterTag) into app/matter, once, and checks its SHA-256. With -PmatterLocal the build takes
 * whatever tools/build_matter.sh put in app/matter instead.
 */
abstract class FetchMatter : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val dir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val out = dir.get().asFile
        val stamp = out.resolve(".sha256")
        if (stamp.isFile && stamp.readText().trim() == sha256.get()) return
        logger.lifecycle("Matter SDK: downloading ${url.get()}")
        val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(got == sha256.get()) { "Matter SDK: SHA-256 is $got, expected ${sha256.get()}" }
        out.deleteRecursively()
        out.mkdirs()
        ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { e ->
                val f = out.resolve(e.name).canonicalFile
                check(f.path.startsWith(out.canonicalPath)) { "Matter SDK: bad path ${e.name}" }
                if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); f.writeBytes(zip.readBytes()) }
            }
        }
        stamp.writeText(sha256.get())
    }
}

val matterTag = "matter-1.6.1.0-2"
val fetchMatter = tasks.register<FetchMatter>("fetchMatter") {
    url = "https://github.com/adolfaka/tv-led/releases/download/$matterTag/tvled-matter-1.6.1.0-2.zip"
    sha256 = "c732f9d0fe19bdc9eea2e3ccf2349bcb038b6f8e703c6b8cb55eada03a5958df"
    dir = layout.projectDirectory.dir("matter")
    val local = providers.gradleProperty("matterLocal").isPresent
    onlyIf { !local }
}
tasks.named("preBuild") { dependsOn(fetchMatter) }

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
    implementation(fileTree("matter") { include("*.jar") })
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in unit tests: the real one, to test the JSON of Yandex and GitHub.
    testImplementation("org.json:json:20260814")
}

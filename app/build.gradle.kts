import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Single source of the version: version.properties in the repository root.
val versionFile = Properties().apply {
    rootProject.file("version.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val appVersionName = (findProperty("versionName") as String?) ?: versionFile.getProperty("versionName", "0.1.0")
val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: appVersionName.split(".")
    .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    .let { (it.getOrElse(0) { 0 } * 10000) + (it.getOrElse(1) { 0 } * 100) + it.getOrElse(2) { 0 } }
    .coerceAtLeast(1)

android {
    namespace = "app.pliko"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.pliko"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "GITHUB_REPO", "\"Novicek000/Pliko\"")
        // Cloud API keys come from GitHub secrets (or can be entered in Settings → Cloud keys).
        fun secret(name: String) = "\"" + (System.getenv(name) ?: "").replace("\"", "") + "\""
        buildConfigField("String", "DROPBOX_APP_KEY", secret("PLIKO_DROPBOX_APP_KEY"))
        buildConfigField("String", "GOOGLE_CLIENT_ID", secret("PLIKO_GOOGLE_CLIENT_ID"))
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", secret("PLIKO_GOOGLE_CLIENT_SECRET"))
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", secret("PLIKO_ONEDRIVE_CLIENT_ID"))
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // FFmpeg (ci/build-ffmpeg.sh) is built for these; 32-bit x86 phones do not exist in practice.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    // Two APKs per release: "phone" (phones and tablets) and "tv" (Android TV / Google TV, remote control).
    // The TV app has its own id (app.pliko.tv) so both can be installed and each updates from its own asset.
    flavorDimensions += "device"
    productFlavors {
        create("phone") {
            dimension = "device"
            isDefault = true
            buildConfigField("boolean", "TV", "false")
        }
        create("tv") {
            dimension = "device"
            applicationIdSuffix = ".tv"
            buildConfigField("boolean", "TV", "true")
        }
    }

    // ci/build-ffmpeg.sh puts the FFmpeg tool here as lib/<abi>/libffmpeg.so (not in git).
    sourceSets["main"].jniLibs.srcDir("ffmpeg-bin")

    signingConfigs {
        val ks = System.getenv("PLIKO_KEYSTORE_FILE")
        if (ks != null && file(ks).exists()) {
            create("release") {
                storeFile = file(ks)
                storePassword = System.getenv("PLIKO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLIKO_KEY_ALIAS")
                keyPassword = System.getenv("PLIKO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    // LAME MP3 encoder (app/src/main/cpp) for "Konwertuj" → MP3.
    ndkVersion = "27.3.13750724"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
    packaging {
        // Unpack native libs on install: FFmpeg is a program and can only run from nativeLibraryDir.
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.md",
                "META-INF/versions/**", "OSGI-INF/**", "META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties",
                "module-info.class", "META-INF/maven/**", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA",
            )
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.androidx.work)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.fragment)
    // "Konwertuj": video → MP4, images → HEIC
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)
    // Built-in players (2.4): video, music with a media notification
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.androidx.heifwriter)
    // "Konwertuj": PDF → Word (text of the pages)
    implementation(libs.pdfbox.android) { exclude(group = "org.bouncycastle") } // BouncyCastle comes in newer from the archive libs
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

// docs/changelog/*.md → assets/changelog/ for the "What's new" screen shown after an update.
abstract class ChangelogAssetsTask : DefaultTask() {
    @get:InputDirectory
    abstract val source: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = output.get().asFile.resolve("changelog")
        out.deleteRecursively()
        out.mkdirs()
        source.get().asFile.listFiles { f -> f.name.endsWith(".md") }?.forEach { it.copyTo(out.resolve(it.name), overwrite = true) }
    }
}

val changelogAssets = tasks.register<ChangelogAssetsTask>("changelogAssets") {
    source.set(rootProject.layout.projectDirectory.dir("docs/changelog"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(changelogAssets, ChangelogAssetsTask::output)
    }
}

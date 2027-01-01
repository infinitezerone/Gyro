import java.util.Properties

plugins {
    id("gyro.android.application")
    id("gyro.android.hilt")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.baselineprofile)
}

// Must match the ABIs :core:engine compiles the Rust engine for, see gyro.nativeAbis.
val nativeAbis: List<String> = providers.gradleProperty("gyro.nativeAbis")
    .map { abis -> abis.split(",").map(String::trim).filter(String::isNotEmpty) }
    .get()

fun detectBundledMpvVersion(libDir: File, abis: List<String>): String {
    val regex = Regex("""mpv v(\d+\.\d+\.\d+)""")
    val candidateAbis = (abis + listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")).distinct()
    val libFile = candidateAbis
        .map { abi -> File(libDir, "$abi/libmpv.so") }
        .firstOrNull { it.isFile }
        ?: return ""
    // Scan ASCII bytes in fixed chunks to extract "mpv vX.Y.Z" without reading the whole .so into memory.
    val buffer = ByteArray(256 * 1024)
    val window = StringBuilder(256 * 1024 + 64)
    libFile.inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            for (i in 0 until read) {
                val b = buffer[i].toInt() and 0xFF
                window.append(if (b in 0x20..0x7E) b.toChar() else ' ')
            }
            regex.find(window)?.groupValues?.getOrNull(1)?.let { return it }
            if (window.length > 64) {
                window.delete(0, window.length - 64)
            }
        }
    }
    return ""
}

val bundledMpvVersion: String = detectBundledMpvVersion(file("src/main/jniLibs"), nativeAbis)

// Version metadata lives in its own file so release bumps do not retrigger R8 smoke or diagram sync.
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val appVersionCode: Int = versionProps.getProperty("versionCode").toInt()
val appVersionName: String = versionProps.getProperty("versionName")

android {
    namespace = "dev.gyro.player"

    buildFeatures {
        buildConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    defaultConfig {
        applicationId = "dev.gyro.player"
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "MPV_VERSION", "\"$bundledMpvVersion\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("boolean", "AI_SUBTITLES_ENABLED", "false")
        }
        create("ai") {
            dimension = "edition"
            buildConfigField("boolean", "AI_SUBTITLES_ENABLED", "true")
        }
    }

    packaging {
        jniLibs {
            pickFirsts += listOf(
                "**/libmpv.so",
                "**/libavcodec.so",
                "**/libavdevice.so",
                "**/libavfilter.so",
                "**/libavformat.so",
                "**/libavutil.so",
                "**/libswresample.so",
                "**/libswscale.so",
                "**/libplayer.so",
                "**/libc++_shared.so"
            )
        }
    }

    // Release signing. Real credentials come from the environment (CI or a distribution build);
    // without them the debug key signs the release APK, so a locally built release stays
    // installable and R8/shrinking can be exercised on device instead of only compiled.
    val releaseKeystorePath = providers.environmentVariable("GYRO_KEYSTORE_PATH").orNull
    signingConfigs {
        create("release") {
            if (releaseKeystorePath == null) {
                initWith(getByName("debug"))
            } else {
                storeFile = file(releaseKeystorePath)
                storePassword = providers.environmentVariable("GYRO_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("GYRO_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("GYRO_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        // Give the debug build its own suffix so it can coexist with the installed release build (same applicationId, different signature)
        // without overwriting each other; release data is neither uninstalled nor rewritten.
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    splits {
        abi {
            // Per-ABI APKs for direct distribution (roughly halves each download). No
            // universal APK: it doubles the download for the rare unknown-architecture
            // device. ABI list stays coupled to the nativeAbis cargo builds for, so a
            // split can never advertise a missing .so.
            isEnable = true
            reset()
            include(*nativeAbis.toTypedArray())
            isUniversalApk = false
        }
    }
}

baselineProfile {
    automaticGenerationDuringBuild = false
    dexLayoutOptimization = true
}

// AGP only auto-creates a missing debug.keystore during validateSigningDebug; without this edge,
// running `assembleRelease` on a clean environment (e.g. R8 smoke CI) fails before R8 even runs.
if (providers.environmentVariable("GYRO_KEYSTORE_PATH").orNull == null) {
    tasks.matching { it.name.startsWith("validateSigning") && it.name.endsWith("Release") }.configureEach {
        val flavorPrefix = name
            .removeSuffix("NonMinifiedRelease")
            .removeSuffix("BenchmarkRelease")
            .removeSuffix("Release")
        dependsOn("${flavorPrefix}Debug")
    }
}

/**
 * libmpv is loaded with dlopen, and its .so files are not committed (see .gitignore). Without this
 * check a fresh clone fails deep in the linker; the message below says what to actually run.
 */
val mpvLibFile = layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libmpv.so").asFile
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    val libFile = mpvLibFile
    doFirst {
        if (!libFile.exists()) {
            throw GradleException(
                "mpv native libraries are missing from src/main/jniLibs. " +
                    "Run scripts/fetch_mpv_libs.sh once before building."
            )
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:domain"))
    implementation(project(":core:playback"))
    implementation(project(":core:aisubtitle"))
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    "aiImplementation"(project(":core:ai-runtime"))

    testImplementation(project(":core:engine"))
    testImplementation(project(":core:database"))
}

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

// True when this Gradle run builds an App Bundle (bundleRelease / bundleDebug): the Kokoro voice then ships in its
// asset pack only. Any other run (assembleRelease, tests, …) packs it into the APK itself, as before.
val buildingBundle = gradle.startParameter.taskNames.any { it.substringAfterLast(':').startsWith("bundle") }

android {
    namespace = "dev.arc.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.arc.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    // Release signing comes from keystore.properties in the project root (git-ignored, never committed):
    //   storeFile=/absolute/path/to/arc-release.jks
    //   storePassword=…
    //   keyAlias=arc
    //   keyPassword=…
    // Without that file the release build falls back to the debug key (see below), so a fresh checkout still builds.
    val keystoreFile = rootProject.file("keystore.properties")
    val releaseSigning = if (keystoreFile.exists()) {
        val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    } else {
        null
    }

    buildTypes {
        debug {
            // A debuggable build gets its own package (dev.arc.launcher.debug), so it installs next to the release
            // build instead of replacing it (and can never inherit the release build's data or Keystore keys).
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The real release key when keystore.properties exists. FALLBACK ONLY: without it, the APK is signed
            // with this machine's debug key, which is fine for personal sideloading but must never be distributed
            // (anyone with a debug key could ship an "update" over it). Switching keys later means users reinstall.
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            // Vosk's native wake-word library ships ~9 MB per ABI; real phones only need the ARM ones.
            // Debug keeps every ABI so x86 emulators still run.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }
    // ABI splits apply to APKs only. An App Bundle (bundleRelease) contains every ABI in abiFilters and Play
    // serves each phone only its own ABI, so splits are switched off while building a bundle.
    // One APK per ARM ABI next to the universal one: a phone only installs the ~9 MB of native code it runs
    // (app-arm64-v8a-release.apk / app-armeabi-v7a-release.apk); the universal APK stays for emulators and sharing.
    splits {
        abi {
            // Off for App Bundle runs: AGP refuses to build an AAB with APK splits on (issuetracker 402800800).
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }
    // Store .so files uncompressed and page-aligned: they're mapped straight from the APK, not extracted.
    packaging { jniLibs { useLegacyPackaging = false } }
    // Kokoro model files are read straight from the APK by sherpa-onnx; compressing them only slows loading.
    androidResources { noCompress += listOf("onnx", "bin") }
    // The Kokoro voice (~166 MB) lives in the :kokoro_pack install-time asset pack, so the App Bundle's base module
    // stays under Play's 200 MB download limit. Play installs the pack with the app and its files appear in
    // context.assets, so the code is unchanged. Asset packs only exist in App Bundles: every other build (APK
    // assemble, unit tests, sideloading) gets the same folder as plain app assets instead.
    assetPacks += listOf(":kokoro_pack")
    if (!buildingBundle) sourceSets["main"].assets.srcDir(rootProject.file("kokoro_pack/src/main/assets"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
            }
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The universal APK keeps the path tools and docs already use (app-release.apk / app-debug.apk); the per-ABI
// files carry their ABI in the name (app-arm64-v8a-release.apk, app-armeabi-v7a-release.apk).
android.applicationVariants.all {
    outputs.all {
        val out = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
        if (out.filters.none { it.filterType == "ABI" }) out.outputFileName = "app-${buildType.name}.apk"
    }
}

dependencies {
    // QR codes for sharing custom themes (encode only; core has no Android deps).
    implementation("com.google.zxing:core:3.5.3")
    // Offline "Hey Muse" wake word (Apache-2.0); the model is downloaded once with the user's consent.
    implementation("com.alphacephei:vosk-android:0.3.75")
    // Natural offline voice: Kokoro-82M run by sherpa-onnx 2.0.3 (Apache-2.0; its espeak-ng phonemizer is GPL-3.0).
    // Vendored AAR from github.com/k2-fsa/sherpa-onnx/releases; the model lives in src/main/assets/kokoro.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.3.aar"))
    val bom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.16.0")

    // JVM tests: plain JUnit, Robolectric (Android framework on the JVM), Compose UI tests and Roborazzi screenshots.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit-ktx:1.2.1")
    testImplementation(bom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.81.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.81.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.81.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("app.cash.turbine:turbine:1.2.1")

    // Camera "explain what I'm looking at" (data/vision): free, offline Google ML Kit, Play-services ("thin")
    // variants, so the models are downloaded by Google Play services on demand instead of bloating the APK.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    implementation("com.google.android.gms:play-services-mlkit-image-labeling:16.0.8")
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")

    // Built-in Kiwix ZIM reader (data/zim, written from the openZIM spec; no GPL libkiwix/libzim code). XZ for Java
    // (0BSD) decodes the LZMA2 clusters of older packs; zstd clusters use our own RFC 8878 decoder (aircompressor needs
    // sun.misc.Unsafe.copyMemory(Object,…), which Android lacks). Test-only: aircompressor (Apache-2.0) writes zstd
    // clusters for the ZIM fixtures.
    implementation("org.tukaani:xz:1.12")
    testImplementation("io.airlift:aircompressor:2.0.3")
}

// Unit tests run on JDK 21 so Robolectric can emulate SDK 36; the app itself still targets Java 17.
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
}

roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

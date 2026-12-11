// The Android app: Jetpack Compose UI over the pure-Kotlin :quenderin-core brain.
// Debug builds can use MockInferenceEngine without a native checkout. Native builds
// automatically enable CMake/NDK for the selected checkout; production 0.4.0 builds
// use the verified Prism + Muse source described in android/INTEGRATION.md.
//
// NOTE: requires the Android SDK + AGP (Android Studio / Gradle) to build — it is NOT
// compiled by the headless kotlinc check that proves :quenderin-core.
import java.util.Properties
import java.security.MessageDigest
import groovy.json.JsonSlurper

plugins {
    id("com.android.application") version "8.13.2"
    kotlin("android") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

// Release signing credentials come from GITIGNORED android/keystore.properties — never git.
// Absent (CI, contributors, debug builds) → release builds unsigned but STILL build. See docs/RELEASE.md.
//   keystore.properties:  storeFile=/abs/path/upload.jks  storePassword=…  keyAlias=…  keyPassword=…
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}
val hasReleaseSigning = keystoreProperties.containsKey("storeFile")

// Auto-detect a llama.cpp checkout at android/jni/llama.cpp (git submodule or symlink).
// Present  → the JNI bridge is compiled and LlamaEngine does real on-device inference.
// Absent   → the app builds clean and runs on MockInferenceEngine.
// This mirrors iOS Package.swift's xcframework auto-detection — same "clean by default,
// real when the native checkout is present" contract. Add it with:
//   git submodule add https://github.com/ggml-org/llama.cpp android/jni/llama.cpp
val runtimeName = providers.gradleProperty("quenderin.runtime").orElse("standard").get()
require(runtimeName in listOf("standard", "prism")) { "quenderin.runtime must be standard or prism" }
val llamaSource = providers.gradleProperty("quenderin.llamaDir").orNull?.let { file(it) }
    ?: file("../jni/llama.cpp")
val nativeLlama = llamaSource.resolve("include/llama.h").isFile
val nativeRemoteCrypto = providers.gradleProperty("quenderin.remoteCryptoDir").isPresent
val diffusionLibDir = providers.gradleProperty("quenderin.diffusionLibDir").orNull?.let { file(it) }
if (diffusionLibDir != null) {
    val stamp = JsonSlurper().parse(diffusionLibDir.resolve("quenderin-diffusion-runtime.json")) as Map<*, *>
    val lock = JsonSlurper().parse(rootProject.file("../shared/diffusion-runtime.json")) as Map<*, *>
    require(stamp["revision"] == lock["revision"] && stamp["abiVersion"].toString() == "2" &&
        stamp["submodules"] == lock["submodules"] && stamp["androidStl"] == "c++_static") { "Image runtime identity differs" }
    val hashes = stamp["files"] as Map<*, *>
    for (name in listOf("libquenderin_diffusion.so", "libquenderin_diffusion_jni.so")) {
        val lib = diffusionLibDir.resolve("arm64-v8a/$name")
        require(lib.isFile) { "Image runtime component is missing: $name" }
        val digest = MessageDigest.getInstance("SHA-256")
        lib.inputStream().use { input -> val bytes = ByteArray(1048576); while (true) {
            val count = input.read(bytes); if (count < 0) break; digest.update(bytes, 0, count)
        } }
        require(digest.digest().joinToString("") { "%02x".format(it) } == hashes[name]) { "Image runtime component checksum differs: $name" }
    }
}
val speechLibDir = providers.gradleProperty("quenderin.speechLibDir").orNull?.let { file(it) }
if (speechLibDir != null) {
    val verifier = rootProject.file("../scripts/verify_speech_android_package.py")
    providers.exec {
        commandLine("python3", "-B", verifier.absolutePath, "--libraries", speechLibDir.absolutePath)
    }.result.get().assertNormalExitValue()
}
require(runtimeName != "prism" || nativeLlama) {
    "Prepare the pinned Prism checkout and pass -Pquenderin.llamaDir=/absolute/path"
}

android {
    namespace = "ai.quenderin.app"
    compileSdk = 36

    // Vulkan stays opt-in (`-Pquenderin.vulkan=true`): the vendored llama.cpp Vulkan backend
    // requires SPIRV-Headers at configure time, which the NDK does not ship. CPU-variant backends
    // (DOTPROD/I8MM) are ON by default in jni/CMakeLists.txt — that is the 0.2.1 engine cut.
    // GpuOffloadPlanner still gates offload per-SoC (Adreno only) when Vulkan IS compiled in.
    val enableVulkan = project.findProperty("quenderin.vulkan")?.toString() == "true"

    defaultConfig {
        applicationId = "ai.quenderin.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 9
        versionName = "0.6.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        if (nativeRemoteCrypto || speechLibDir != null) ndk { abiFilters += listOf("arm64-v8a") }
        
        buildConfigField("boolean", "QUENDERIN_VULKAN", if (enableVulkan) "true" else "false")
        // Compile-time mirror of "will this APK load libquenderin_llama.so?" — UI/Settings read it.
        buildConfigField("boolean", "QUENDERIN_HAS_NATIVE_LLAMA", if (nativeLlama) "true" else "false")

        if (nativeLlama) {
            ndk { abiFilters += listOf("arm64-v8a") }   // add "x86_64" for x86 emulators
            externalNativeBuild {
                cmake {
                    // Always pass the flag: jni/CMakeLists defaults the option to ON, so
                    // omitting it on -Pquenderin.vulkan=false silently built Vulkan anyway.
                    arguments += "-DQUENDERIN_VULKAN=${if (enableVulkan) "ON" else "OFF"}"
                    arguments += "-DLLAMA_DIR=${llamaSource.absolutePath}"
                    arguments += "-DQUENDERIN_PRISM_RUNTIME=${if (runtimeName == "prism") "ON" else "OFF"}"
                }
            }
        }
    }

    if (nativeLlama) {
        ndkVersion = "26.3.11579264"
        externalNativeBuild {
            cmake {
                path = file("../jni/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required for CPU-variant dispatch: ggml_backend_load_all_from_path filesystem-scans
            // nativeLibraryDir, which sees nothing when variant .so files exist only as APK entries
            // (bug journal 2026-07-02: 0 devices until useLegacyPackaging=true).
            useLegacyPackaging = true
            // The image builder strips and seals these bytes before packaging.
            keepDebugSymbols += setOf("**/libquenderin_diffusion.so", "**/libquenderin_diffusion_jni.so",
                "**/libquenderin_remote_crypto.so", "**/libjnidispatch.so",
                "**/libquenderin_speech.so", "**/libquenderin_speech_jni.so")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Sign only when credentials are present; otherwise produce an unsigned release that still
            // builds (so CI / contributors are never blocked on a keystore they don't have).
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            // R8 shrinking is OFF by default: it's an APK-size optimization, not required to ship, and it
            // can't be verified headlessly here. Flip to `true` and run `:app:bundleRelease` on a machine
            // with the SDK to test — proguard-rules.pro ALREADY carries the JNI keeps R8 needs (the C++
            // resolves cancelRequested / onToken / the native methods by name, so they must not be renamed).
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].kotlin.srcDir("src/main/kotlin")
    if (diffusionLibDir != null) sourceSets["main"].jniLibs.srcDir(diffusionLibDir)
    if (speechLibDir != null) sourceSets["main"].jniLibs.srcDir(speechLibDir)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Release artifacts without native llama silently ship demo-mode chat. Fail closed unless
// explicitly allowed (CI debug builds use assembleDebug and stay mock-friendly).
// Escape hatch: ./gradlew :app:bundleRelease -Pquenderin.allowMockRelease=true
gradle.taskGraph.whenReady {
    val releaseTasks = allTasks.filter {
        it.path.endsWith(":app:assembleRelease") || it.path.endsWith(":app:bundleRelease")
    }
    if (releaseTasks.isNotEmpty() && runtimeName == "prism" && diffusionLibDir == null) {
        throw GradleException("This release requires the verified isolated image runtime; prepare it with scripts/build_android_diffusion.sh and pass -Pquenderin.diffusionLibDir.")
    }
    if (releaseTasks.isNotEmpty() && runtimeName == "prism" && speechLibDir == null) {
        throw GradleException("This release requires the verified on-device speech runtime; prepare it with scripts/build_android_speech.sh and pass -Pquenderin.speechLibDir.")
    }
    if (releaseTasks.isNotEmpty() && runtimeName == "prism" && !nativeRemoteCrypto) {
        throw GradleException("This release requires the verified Noise/JNA SDK; prepare it with native/remote-crypto/tools/native_sdk.py and pass -Pquenderin.remoteCryptoDir.")
    }
    if (releaseTasks.isNotEmpty() && !nativeLlama) {
        val allow = project.findProperty("quenderin.allowMockRelease")?.toString() == "true"
        if (!allow) {
            throw GradleException(
                "Release requires android/jni/llama.cpp (real on-device engine). " +
                    "Clone per android/INTEGRATION.md, or pass -Pquenderin.allowMockRelease=true " +
                    "for an intentional demo APK. assembleDebug stays mock-friendly without it."
            )
        }
        logger.warn("WARNING: release build with mock engine (quenderin.allowMockRelease=true)")
    }
}

dependencies {
    implementation(project(":quenderin-core"))
    if (nativeRemoteCrypto) implementation(project(":remote-crypto"))

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // Explicit no-auth/no-cookie Step 5 gateway transport.
    // Background, resumable model downloads (ModelDownloadWorker + WorkManagerModelDownloader).
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.core:core-ktx:1.13.1") // NotificationCompat for the download notification
    implementation("androidx.documentfile:documentfile:1.1.0") // SAF workspace fs.* (DocWorkspace.kt)
    debugImplementation("androidx.compose.ui:ui-tooling")
    // Same Compose BOM as production; hosted synthetic journeys never load model weights.
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

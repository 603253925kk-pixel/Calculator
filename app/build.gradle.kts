plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cjy.gallery"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cjy.gallery"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Native whisper.cpp (16 KB aligned via CMake link options)
    ndkVersion = "27.0.12077973"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        externalNativeBuild {
            cmake {
                arguments += "-DWHISPER_DIR=${layout.buildDirectory.get().asFile.absolutePath}/whisper-src/whisper.cpp-1.9.6"
                cppFlags += "-O3"
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
}

dependencies {
    // Latest stable Compose BOM (2026.12.00) -> Material3 1.5.0 (Material 3 Expressive)
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")

    // Media3 ExoPlayer (+ HLS for m3u8)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")

    // SAF document access
    implementation("androidx.documentfile:documentfile:1.0.1")

    // ML Kit on-device translate + language ID (offline after model download)
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")

    // tar.bz2 extraction for SenseVoice model package
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Coil image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Cloud: HTTP + encrypted token storage + Google authorization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

// ---- Native dependency downloads (whisper.cpp source + sherpa-onnx .so) ----
val whisperSrcDir = layout.buildDirectory.dir("whisper-src")
val jniLibsDir = layout.projectDirectory.dir("src/main/jniLibs")

val downloadWhisper by tasks.registering(Exec::class) {
    val out = whisperSrcDir.get().asFile
    outputs.dir(out)
    doFirst { out.mkdirs() }
    commandLine(
        "bash", "-c",
        "cd ${out.absolutePath} && " +
            "if [ ! -d whisper.cpp-1.9.6 ]; then " +
            "curl -sL -o whisper.tar.gz https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz && " +
            "tar xzf whisper.tar.gz; fi"
    )
}

val downloadSherpa by tasks.registering(Exec::class) {
    val out = jniLibsDir.asFile
    outputs.dir(out)
    doFirst { out.mkdirs() }
    commandLine(
        "bash", "-c",
        "if [ ! -f ${out.absolutePath}/arm64-v8a/libsherpa-onnx-jni.so ]; then " +
            "curl -sL -o /tmp/sherpa.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-v2.0.4-android.tar.bz2 && " +
            "tar xjf /tmp/sherpa.tar.bz2 -C ${out.absolutePath} --strip-components=1; fi"
    )
}

tasks.named("preBuild") {
    dependsOn(downloadWhisper, downloadSherpa)
}

// Verify 16 KB alignment of all native libs; report via CI annotations.
val verify16k by tasks.registering {
    dependsOn("mergeDebugNativeLibs")
    doLast {
        val merged = layout.buildDirectory.dir(
            "intermediates/merged_native_libs/debug/out/lib"
        ).get().asFile
        if (merged.exists()) {
            merged.walkTopDown().filter { it.extension == "so" }.forEach { so ->
                val proc = ProcessBuilder("readelf", "-lW", so.absolutePath)
                    .redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText()
                proc.waitFor()
                val aligns = out.lines().filter { it.trimStart().startsWith("LOAD") }
                    .mapNotNull { it.trim().split(Regex("\\s+")).lastOrNull() }
                val ok = aligns.all { it == "0x4000" || it == "0x10000" }
                println(
                    "::notice::16KB-CHECK ${so.parentFile.name}/${so.name} " +
                        "aligns=${aligns.distinct()} ok=$ok"
                )
            }
        }
    }
}
tasks.named("assembleDebug") { dependsOn(verify16k) }

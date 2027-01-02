plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    kotlin("plugin.compose"); kotlin("plugin.serialization")
    id("org.jetbrains.compose")
}
// The trackers' public client ids (and Discord's application id), from a file of one's own that git leaves out. Without it, trackers are off.
val tesseractVersion: String by project
val leptonicaVersion: String by project
val javacppVersion: String by project
val trackerIds = tasks.register("trackerIds") {
    val from = rootProject.file("trackers.local.json"); val to = layout.buildDirectory.dir("generated/trackers")
    inputs.files(from).optional(); outputs.dir(to)
    doLast {
        val text = if (from.exists()) from.readText() else "{}"
        fun of(k: String) = Regex("\"$k\"\\s*:\\s*\"([A-Za-z0-9_-]*)\"").find(text)?.groupValues?.get(1).orEmpty()
        to.get().asFile.apply { mkdirs() }.resolve("TrackerIds.kt").writeText("package com.streamlah\n\ninternal object TrackerIds {\n" + listOf("trakt", "simkl", "anilist", "mal", "tmdb", "discord").joinToString("") { "    const val $it = \"${of(it)}\"\n" } + "}\n")
    }
}
kotlin {
    androidLibrary {
        namespace = "com.streamlah.shared"; compileSdk = 37; minSdk = 23
        androidResources { enable = true }
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { t ->
        t.compilations.getByName("main").cinterops.create("engine") { definitionFile.set(rootProject.file("iosApp/engine.def")); includeDirs(rootProject.file("iosApp")) }
        t.compilations.getByName("main").cinterops.create("mpv") { definitionFile.set(rootProject.file("iosApp/mpv.def")); includeDirs(rootProject.file("iosApp/native/mpv/Libmpv.xcframework/ios-arm64/Libmpv.framework/Headers")) }
        // llama.cpp's server (tools/llama.sh ios), translating on the iPhone (IosLlama); paths beside the .def are iosApp's.
        t.compilations.getByName("main").cinterops.create("llama") { definitionFile.set(rootProject.file("iosApp/llama.def")); includeDirs(rootProject.file("tools/llama")); extraOpts("-libraryPath", rootProject.file("iosApp/native/llama/" + (if (t.name == "iosArm64") "ios-arm64" else "ios-arm64-simulator")).path) }
        t.binaries.framework { baseName = "Shared"; isStatic = true; binaryOption("bundleId", "com.streamlah.shared") }
    }
    // -PtestPlayer: the simulator's tests carry the player (iosApp/native/mpv), for those that play (TenBitTest).
    if (project.hasProperty("testPlayer")) iosSimulatorArm64().binaries.getTest("DEBUG").linkerOpts(buildList {
        rootProject.file("iosApp/native/mpv").listFiles()!!.filter { it.name.endsWith(".xcframework") }.sortedBy { it.name }.forEach { f ->
            val n = f.name.removeSuffix(".xcframework"); val s = f.resolve("ios-arm64_x86_64-simulator")
            // shaderc as an object of its own (tools/iphone-shaderc.sh ios-arm64_x86_64-simulator says why).
            val own = rootProject.file("iosApp/native/mpv-local/ios-arm64_x86_64-simulator/$n.o")
            // With the filters of Music's effects (tools/apple-avfilter.sh ios).
            val more = rootProject.file(".deps/avfilter/ios-arm64_x86_64-simulator/libavfilter.a")
            if (n == "Libavfilter" && more.exists()) add(more.path) else if (own.exists()) add(own.path) else if (s.resolve("lib$n.a").exists()) add(s.resolve("lib$n.a").path) else addAll(listOf("-F", s.path, "-framework", n))
        }
        listOf("AVFoundation", "AudioToolbox", "CoreAudio", "CoreVideo", "CoreMedia", "VideoToolbox", "Metal", "OpenGLES", "IOSurface", "QuartzCore", "Security").forEach { addAll(listOf("-framework", it)) }
        addAll(listOf("-lc++", "-lz", "-lbz2", "-lexpat", "-liconv", "-lresolv", "-lxml2"))
    })
    sourceSets {
        // What Android and the desktop share: both run on Java.
        val javaMain by creating { dependsOn(commonMain.get()) }
        // What plays with mpv: the desktop and the iPhone always, Android where the person chose it (its pack downloaded).
        val mpvMain by creating { dependsOn(commonMain.get()) }
        javaMain.dependsOn(mpvMain)
        // What draws with Skia: the desktop and the iPhone.
        val skikoMain by creating { dependsOn(mpvMain) }
        androidMain.get().dependsOn(mpvMain)
        jvmMain.get().dependsOn(skikoMain)
        androidMain.get().dependsOn(javaMain); jvmMain.get().dependsOn(javaMain)
        val iosMain by creating { dependsOn(skikoMain) }
        val iosArm64Main by getting { dependsOn(iosMain) }; val iosSimulatorArm64Main by getting { dependsOn(iosMain) }
        val iosTest by creating { dependsOn(commonTest.get()) }; val iosSimulatorArm64Test by getting { dependsOn(iosTest) }
        // The files the video cache is kept in (VideoFiles).
        skikoMain.dependencies { implementation("com.squareup.okio:okio:3.16.4") }
        javaMain.dependencies {
            implementation("com.squareup.okhttp3:okhttp:5.3.2")
            implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
            implementation("org.jsoup:jsoup:1.21.2")
            // Shared folders (SMB) on a NAS: Apache-2.0, with Bouncy Castle (MIT) for its sign-in.
            implementation("com.hierynomus:smbj:0.14.0")
            // Its Bouncy Castle, reached directly too: friends' keys (Curves.kt). The version smbj brings.
            implementation("org.bouncycastle:bcprov-jdk18on:1.79")
        }
        commonMain.get().kotlin.srcDir(trackerIds)
        commonMain.dependencies {
            api(compose.runtime); api(compose.foundation); api(compose.ui); api(compose.components.resources)
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
            api("io.coil-kt.coil3:coil-compose:3.6.3")
            implementation("io.github.dokar3:quickjs-kt:1.1.0")
            // Aidoku's sources (WebAssembly): Chasm, Apache-2.0 or MIT.
            implementation("io.github.charlietap.chasm:chasm:2.5.0")
            implementation("io.coil-kt.coil3:coil-network-core:3.6.3")
            // Pictures drawn as SVG (a website's icon often is one): Coil's own (Apache-2.0), drawn by Skia's or Android's own SVG.
            implementation("io.coil-kt.coil3:coil-svg:3.6.3")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation("com.google.zxing:core:3.5.3"); implementation(compose.desktop.currentOs); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0"); @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class) implementation(compose.uiTest) }
        androidMain.dependencies {
            implementation(project(":engine-android")); implementation(project(":engine-manga"))
            // Manga pages that move (AVIF sequences, GIFs, animated WebP), played as they move: Coil's own (Apache-2.0).
            implementation("io.coil-kt.coil3:coil-gif:3.6.3")
            implementation("androidx.activity:activity-compose:1.13.0")
            // A phone's own fingerprint or face prompt, and keys it alone gives back (Biometric.kt): Apache-2.0, as the app's.
            implementation("androidx.biometric:biometric:1.1.0")
            // The update's baseline profile put in this Android's own form, for the installer (UpdateResult.kt): Apache-2.0, as the app's.
            implementation("androidx.profileinstaller:profileinstaller:1.4.1")
            // The proxy set in the app, for its browser too (Apache-2.0).
            implementation("androidx.webkit:webkit:1.14.0")
            implementation("androidx.media3:media3-exoplayer:1.11.1")
            implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
            implementation("androidx.media3:media3-exoplayer-dash:1.11.1")
            implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
            implementation("androidx.media3:media3-ui:1.11.1")
            // The player's video effects (VideoEffects.kt), drawn on the graphics chip as frames come.
            implementation("androidx.media3:media3-effect:1.11.1")
            // Pictures of other moments, for the line of time (ExoThumbs.kt): Apache-2.0, as the rest of Media3.
            implementation("androidx.media3:media3-inspector-frame:1.11.1")
            // Music's media session: notification, lock screen, headphones (Apache-2.0).
            implementation("androidx.media3:media3-session:1.11.1")
            implementation("androidx.media3:media3-extractor:1.11.1")
            // FFmpeg decoders (GPL-3.0), for what the video chip refuses.
            implementation("io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.19.0")
            implementation("com.squareup.okhttp3:okhttp:5.3.2")
            // Words read off manga pages, to translate them: Google's ML Kit, its models inside the app (free to use, not open source).
            implementation("com.google.mlkit:text-recognition:16.0.1")
            implementation("com.google.mlkit:text-recognition-korean:16.0.1")
            implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
            implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
        }
        iosMain.dependencies { implementation("com.squareup.okio:okio:3.16.4"); implementation("org.jetbrains.compose.ui:ui-backhandler:1.12.2"); implementation("com.fleeksoft.ksoup:ksoup:0.2.6") }
        jvmMain.dependencies { /* Windows' own voices kept as MP3 (Save as audio): LAME in Java, LGPL-2.1. */ implementation("de.sciss:jump3r:1.0.5"); implementation("com.squareup.okhttp3:okhttp:5.3.2"); implementation("net.java.dev.jna:jna:5.19.1"); implementation("org.jmdns:jmdns:3.6.5"); implementation("org.bytedeco:tesseract:$tesseractVersion") }
        // Tesseract's parts for this Mac in the tests only (TesseractTest), as Windows and Linux carry theirs.
        jvmTest.dependencies { for (a in listOf("tesseract:$tesseractVersion", "leptonica:$leptonicaVersion", "javacpp:$javacppVersion")) implementation("org.bytedeco:$a:macosx-arm64") }
    }
}
compose.resources { packageOfResClass = "com.streamlah.res"; publicResClass = true }

// Tests build the real desktop platform: they must not tell this computer's Discord what they "play".
tasks.withType<Test>().configureEach { systemProperty("streamlah.discord", "off"); systemProperty("streamlah.controls", "off") }

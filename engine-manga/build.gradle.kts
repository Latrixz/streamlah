// Runs Tachiyomi (Mihon) manga extensions. Their API (eu.kanade.tachiyomi.*) is Mihon's, Apache-2.0: see NOTICE.
//
// The extensions are made for Android 8 and later: they leave Java 8's default methods to the libraries' interfaces.
// The app is made for Android 6, so its own copy of those libraries has them moved out (desugared), and an extension
// meets an "abstract method". So the host and the libraries only extensions use (kotlinx.serialization above all) are
// made again for Android 8 into a DEX of their own (mangaRuntime), which the app carries and loads beside itself on
// Android 8 and later (MangaRuntime). What both share (Kotlin, coroutines, OkHttp, jsoup) is the app's, but for Kotlin's
// conversions to Java's time (kotlinTime).
import java.util.zip.ZipFile

/** IReader's extensions' API, the version they are built against now (IReaderorg/IReader-extensions, gradle/libs.versions.toml). */
val IREADER = "1.5.3"

plugins { id("com.android.library"); kotlin("plugin.serialization") }
android {
    namespace = "com.streamlah.manga"
    compileSdk = 37
    // Its instrumented tests (-PhostTests) for Android 8 and later, as the host itself is: dexed for Android 6, Kotatsu's
    // stand-in of D8's GeneratedSerializer$-CC (src/main/kotlin/kotlinx) meets the one D8 makes, and the test APK isn't made.
    defaultConfig { minSdk = if (project.hasProperty("hostTests")) 26 else 23; consumerProguardFiles("consumer-rules.pro"); testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/mangaRuntime").get().asFile)
}
kotlin { compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    // Tsuki's (Kotatsu's plugins' host API, src/main/kotlin/tsuki) as it is built.
    freeCompilerArgs.addAll("-Xannotation-default-target=param-property", "-opt-in=kotlin.contracts.ExperimentalContracts", "-opt-in=tsuki.InternalParsersApi")
} }

val rhino: Configuration by configurations.creating
/**
 * IReader's extensions' API (io.github.ireaderorg:source-api, Apache-2.0), its Android build: only its own classes (ireader.*).
 * It carries a copy of Mihon's API of its own (eu.kanade.tachiyomi.*), which is this host's already and must stay one.
 */
val ireaderAar: Configuration by configurations.creating { isTransitive = false }
dependencies { ireaderAar("io.github.ireaderorg:source-api-android:$IREADER@aar") }
val ireaderApi by tasks.registering(Jar::class) {
    archiveFileName.set("ireader-source-api-$IREADER.jar"); destinationDirectory.set(layout.buildDirectory.dir("ireader"))
    from({ zipTree(zipTree(ireaderAar.singleFile).matching { include("classes.jar") }.singleFile) }) { include("ireader/**") }
}
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // The boot class (MangaRuntime) hands it the CloudStream engine's bot checks and DNS.
    implementation(project(":engine-android"))
    // What extensions call by name: the versions Mihon gives them, or later. Those of these groups go into the runtime DEX.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // The app's OkHttp, kept: Ktor's client for IReader's extensions (below) would lift it to the one it was built with.
    implementation("com.squareup.okhttp3:okhttp") { version { strictly("5.3.2") } }
    implementation("com.squareup.okio:okio") { version { strictly("3.18.1") } }
    implementation("com.squareup.okhttp3:okhttp-brotli:5.3.2")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.3.2")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.3.2")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("uy.kohesive.injekt:injekt-core:1.16.1")
    implementation("io.reactivex:rxjava:1.3.8")
    // Aniyomi's HttpServer, which some anime extensions serve their videos through.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // Tsuki's (Kotatsu's plugins): AndroidX's collections are the app's, as its preferences are.
    implementation("androidx.collection:collection:1.6.0")
    // The app's, shared: Android's own settings screens.
    implementation("androidx.preference:preference-ktx:1.2.1")
    // IReader's extensions (IReader.kt): its API (above), and the libraries it and they call: Ktor's client (on the host's OkHttp),
    // Ksoup (HTML), Kermit (its log), kotlinx-datetime. The versions its API is built against, or later.
    implementation(files(ireaderApi))
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    // Typed answers read with Gson, as IReader's own client reads them.
    implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
    implementation("io.ktor:ktor-serialization-gson:3.6.2")
    implementation("com.fleeksoft.ksoup:ksoup:0.2.6")
    implementation("co.touchlab:kermit:2.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
    // QuickJS's stand-in (app.cash.quickjs) runs in Rhino, which is the app's: the CloudStream library's.
    compileOnly("org.mozilla:rhino:1.8.1"); rhino("org.mozilla:rhino:1.8.1") { isTransitive = false }
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
/** Groups whose classes the runtime DEX carries; Kotlin itself and AndroidX stay the app's. */
val ownGroups = setOf("org.jetbrains.kotlinx", "io.ktor", "com.google.code.gson", "com.fleeksoft.ksoup", "com.fleeksoft.io", "com.fleeksoft.charset", "co.touchlab", "com.squareup.okhttp3", "com.squareup.okio", "com.squareup.zstd", "org.jsoup", "io.reactivex", "uy.kohesive.injekt", "org.brotli", "org.nanohttpd",
    // Ktor's own log asks for SLF4J's LoggerFactory (no provider: it logs nothing); the app has none, and without it Ktor's
    // first request threw on a thread of its own and closed the app as it started (Discord, Du5ht).
    "org.slf4j")
val mangaDex = files(provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
        componentFilter { it is ModuleComponentIdentifier && it.group in ownGroups }
    }.files
})

/**
 * Kotlin's own conversions to Java's time (toJavaInstant, toJavaDuration), as Kotlin made them. The app's copy is
 * desugared, so its toJavaInstant gives j$.time.Instant, and an extension asking for one that gives java.time.Instant
 * failed with "No static method toJavaInstant… in class InstantConversionsJDK8Kt" (Atsumaru): the runtime carries these
 * classes as they are, and MangaRuntime gives an extension them before the app's.
 */
val kotlinTime = files(provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
        componentFilter { it is ModuleComponentIdentifier && it.group == "org.jetbrains.kotlin" && it.module == "kotlin-stdlib" }
    }.files
})

/** D8 of a version that reads Kotlin 2.4's metadata. */
val d8: Configuration by configurations.creating
dependencies { d8("com.android.tools:r8:9.5.34") }

/** The host and its own libraries, as DEX for Android 8 and later: an asset the app loads (MangaRuntime). */
val mangaRuntime by tasks.registering(JavaExec::class) {
    dependsOn("bundleLibRuntimeToJarRelease")
    val hostJar = layout.buildDirectory.file("intermediates/runtime_library_classes_jar/release/bundleLibRuntimeToJarRelease/classes.jar")
    val out = layout.buildDirectory.dir("generated/mangaRuntime")
    val androidJar = androidComponents.sdkComponents.bootClasspath.map { it.first().asFile }
    inputs.files(hostJar, mangaDex, rhino, kotlinTime, ireaderApi); outputs.dir(out)
    classpath = d8; mainClass.set("com.android.tools.r8.D8")
    val timeDir = layout.buildDirectory.dir("kotlinTime")
    doFirst {
        out.get().asFile.apply { deleteRecursively(); mkdirs() }
        // Only those classes of Kotlin's (kotlinTime), as class files D8 is given.
        val dir = timeDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        kotlinTime.files.forEach { jar ->
            val z = ZipFile(jar)
            try {
                for (e in z.entries().toList()) if (Regex("kotlin/time/jdk8/[A-Za-z]+ConversionsJDK8Kt\\.class").matches(e.name))
                    File(dir, e.name).apply { parentFile.mkdirs() }.writeBytes(z.getInputStream(e).readBytes())
            } finally { z.close() }
        }
        check(dir.walk().count { it.isFile } == 2) { "Kotlin's InstantConversionsJDK8Kt and DurationConversionsJDK8Kt weren't found" }
    }
    argumentProviders.add(CommandLineArgumentProvider {
        listOf("--release", "--min-api", "26", "--lib", androidJar.get().absolutePath, "--classpath", rhino.singleFile.absolutePath, "--output", out.get().file("manga-runtime.jar").asFile.absolutePath) +
            hostJar.get().asFile.absolutePath + mangaDex.files.map { it.absolutePath } + ireaderApi.get().archiveFile.get().asFile.absolutePath + timeDir.get().asFile.walk().filter { it.isFile }.map { it.absolutePath }.toList()
    })
}
// Whatever reads the assets: their merge, packaging and lint.
tasks.matching { it.name != "mangaRuntime" && (it.name.endsWith("Assets") || it.name.contains("lint", ignoreCase = true)) && !it.name.startsWith("bundleLib") }.configureEach { dependsOn(mangaRuntime) }

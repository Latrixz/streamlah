// The manga host (engine-manga's sources) for Mac, Windows, Linux and iPhone: on the JVM the engine runs, with SkyStream's
// stand-ins of Android (android-stubs.jar, beside it at run time). Extensions are keiyoushi's .jar builds there.
plugins { kotlin("jvm"); kotlin("plugin.serialization") }
kotlin { compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    freeCompilerArgs.addAll("-Xannotation-default-target=param-property", "-opt-in=kotlin.contracts.ExperimentalContracts", "-opt-in=tsuki.InternalParsersApi")
} }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
sourceSets["main"].kotlin {
    srcDir("../engine-manga/src/main/kotlin")
    // Android's own: its boot class and its way of opening an .apk.
    exclude("com/streamlah/manga/boot/**", "com/streamlah/manga/android/**")
}
val stubs = files("../engine-desktop/lib/android-stubs.jar")
/**
 * IReader's extensions' API (io.github.ireaderorg:source-api, Apache-2.0), its build for computers: only its own classes
 * (ireader.*), as on Android (engine-manga's build.gradle.kts): its copy of Mihon's API is this host's already.
 */
val IREADER = "1.5.3"
val ireaderJar: Configuration by configurations.creating { isTransitive = false }
dependencies { ireaderJar("io.github.ireaderorg:source-api-desktop:$IREADER") }
val ireaderApi by tasks.registering(Jar::class) {
    archiveFileName.set("ireader-source-api-$IREADER.jar"); destinationDirectory.set(layout.buildDirectory.dir("ireader"))
    from({ zipTree(ireaderJar.singleFile) }) { include("ireader/**") }
}
dependencies {
    compileOnly(stubs); testImplementation(stubs)
    // QuickJS's stand-in (app.cash.quickjs) runs in Rhino, the engine's (lib).
    compileOnly(files("../engine-desktop/lib/rhino-1.8.1.jar"))
    // Tsuki's (Kotatsu's plugins' host API): org.json and AndroidX's annotations are the engine's (lib), its collections the host's.
    compileOnly(files("../engine-desktop/lib/android-json-0.0.20131108.vaadin1.jar", "../engine-desktop/lib/annotation-jvm-1.10.0.jar"))
    testImplementation(files("../engine-desktop/lib/android-json-0.0.20131108.vaadin1.jar", "../engine-desktop/lib/annotation-jvm-1.10.0.jar"))
    implementation("androidx.collection:collection-jvm:1.6.0") { isTransitive = false }
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    // The app's OkHttp, kept: Ktor's client for IReader's extensions (below) would lift it to the one it was built with.
    implementation("com.squareup.okhttp3:okhttp") { version { strictly("5.3.2") } }
    implementation("com.squareup.okio:okio") { version { strictly("3.16.4") } }
    implementation("com.squareup.okhttp3:okhttp-brotli:5.3.2")
    // zstd: stand-ins of okhttp-zstd's and zstd-kmp's (src/main/kotlin), decoding in Java, as iPhones load no native code.
    implementation("io.airlift:aircompressor:0.27")
    // Pictures some sites cut up, which extensions put together (android.graphics stand-ins, src/main/java): WebP read here.
    implementation("com.twelvemonkeys.imageio:imageio-webp:3.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.3.2")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("uy.kohesive.injekt:injekt-core:1.16.1")
    implementation("io.reactivex:rxjava:1.3.8")
    // Aniyomi's HttpServer, which some anime extensions serve their videos through.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // IReader's extensions (IReader.kt): its API (above), Ktor's client on the host's OkHttp, Ksoup, Kermit, kotlinx-datetime.
    implementation(files(ireaderApi))
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    // Typed answers read with Gson, as IReader's own client reads them.
    implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
    implementation("io.ktor:ktor-serialization-gson:3.6.2")
    implementation("com.fleeksoft.ksoup:ksoup:0.2.6")
    implementation("co.touchlab:kermit:2.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
    testImplementation(kotlin("test"))
    // Aniyomi's .apk opened as the engine opens them: its converter, its loaders, its reader of compiled XML.
    testImplementation(fileTree("../engine-desktop/lib") { include("engine-*.jar", "framework-gen.jar", "d2j-*.jar", "dex-*.jar", "asm-*.jar", "rhino-*.jar") })
}
tasks.test { useJUnitPlatform(); systemProperty("apks", System.getProperty("apks") ?: ""); systemProperty("debugHost", "1"); testLogging { showStandardStreams = true } }

/** What the engine's class path has of it: the way in (Entry), which loads the rest from lib/manga. */
val entry: SourceSet by sourceSets.creating
dependencies { "entryCompileOnly"(files("../engine-desktop/lib/android-json-0.0.20131108.vaadin1.jar")) }
val entryJar by tasks.registering(Jar::class) { archiveFileName.set("manga-entry.jar"); from(entry.output) }

/** Into the engine's folder, where StreamLah's EngineLoader loads it on its own, before the engine's classes: lib/manga. */
tasks.register<Sync>("intoEngine") {
    into(rootProject.file("engine-desktop/lib/manga"))
    // No longer there: zstd's native jars (stood in for).
    from(tasks.named("jar"))
    // Kotlin itself is the engine's.
    from(configurations.runtimeClasspath.map { c -> c.filter { !it.name.startsWith("kotlin-stdlib") && !it.name.startsWith("annotations-") } })
    doLast { entryJar.get().archiveFile.get().asFile.copyTo(rootProject.file("engine-desktop/lib/manga-entry.jar"), overwrite = true) }
    dependsOn(entryJar)
}

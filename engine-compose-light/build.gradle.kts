// Extensions' own screens made with Compose, for the engine on iPhone: its Java runtime is java.base alone, without the
// graphics (Skia, AWT) the computers' engine-compose runs Compose on. Here Compose's own runtime and value classes, as
// Google and JetBrains publish them, run such a screen, and the controls it names (Switch, Button, Column...) are stand-ins of
// Streamlah's that draw nothing: each only says what it is, and that is read as the engine's stand-in views.
// What they have is what extensions call (src/test/resources/calls.txt, made by tools/compose-calls.py): the tests fail on one missing.
plugins { kotlin("jvm"); kotlin("plugin.compose") }

/** As published, and put beside the stand-ins; the engine has Kotlin, coroutines and androidx.annotation already. */
val carried by configurations.creating { isTransitive = false }
dependencies {
    for (x in listOf("androidx.compose.runtime:runtime-desktop:1.12.1", "androidx.compose.runtime:runtime-annotation-jvm:1.12.1", "androidx.collection:collection-jvm:1.5.0") +
        listOf("unit", "geometry", "graphics", "text", "util").map { "org.jetbrains.compose.ui:ui-$it-desktop:1.12.2" }) { carried(x); compileOnly(x) { isTransitive = false } }
    val engine = fileTree("../engine-desktop/lib") { include("android-stubs.jar", "kotlinx-coroutines-core-jvm-*.jar", "annotation-jvm-*.jar") }
    compileOnly(engine)
    testImplementation(kotlin("test")); testImplementation(files(carried))
    testImplementation(fileTree("../engine-desktop/lib") { include("*.jar") })
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); freeCompilerArgs.add("-jvm-default=no-compatibility") } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
tasks.jar { archiveFileName.set("engine-compose-light.jar") }
tasks.test { useJUnitPlatform() }

/** Into the engine's folder, where tools/iphone.sh takes it from: `./gradlew :engine-compose-light:intoEngine`. */
tasks.register<Sync>("intoEngine") {
    from(tasks.jar); from(carried)
    into(rootProject.file("engine-desktop/lib/compose-light"))
}

import java.util.Properties
plugins { id("com.android.application"); kotlin("plugin.compose") }
// The version is said once, in AppVersion.kt. "0.9.0-beta.1" is 900001; "0.9.0" is 900099, after every beta of it.
val appVersion = Regex("APP_VERSION = \"([^\"]+)\"").find(rootProject.file("shared/src/commonMain/kotlin/AppVersion.kt").readText())!!.groupValues[1]
val appCode = appVersion.split('-', limit = 2).let { parts -> parts[0].split('.').map { it.toInt() }.let { (a, b, c) -> a * 10_000_000 + b * 100_000 + c * 1_000 } + (parts.getOrNull(1)?.substringAfterLast('.')?.toIntOrNull() ?: 99) }
// The release key stays outside the repo (~/.streamlah); every update must be signed with it.
val keys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
android {
    namespace = "com.streamlah.app"; compileSdk = 37
    defaultConfig { applicationId = "com.streamlah.app"; minSdk = 23; targetSdk = 36; versionCode = appCode; versionName = appVersion; manifestPlaceholders["appLabel"] = "Streamlah"; manifestPlaceholders["lite"] = "false"; manifestPlaceholders["whole"] = "true" }
    // Android 6 (API 23) lacks some of Java 8's library: desugaring brings it in, for the whole app.
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    lint { checkDependencies = true; abortOnError = false; checkOnly += "NewApi" }
    if (keys != null) signingConfigs { create("release") { storeFile = file(keys["storeFile"] as String); storePassword = keys["storePassword"] as String; keyAlias = keys["keyAlias"] as String; keyPassword = keys["keyPassword"] as String } }
    buildTypes { release {
        isMinifyEnabled = true; isShrinkResources = false
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    }
    // A build to try a change on a phone beside the person's StreamLah, never over it: its own app, "StreamLah Test", with data of its own.
    create("trial") { initWith(getByName("release")); applicationIdSuffix = ".test"; versionNameSuffix = "-test"; manifestPlaceholders["appLabel"] = "Streamlah Test"; matchingFallbacks += "release" }
    // Streamlah TV: the televisions' own app (Platform.lite), over the same app and its data (the same id and key), its own APKs.
    create("tv") { initWith(getByName("release")); manifestPlaceholders["appLabel"] = "Streamlah TV"; manifestPlaceholders["lite"] = "true"; manifestPlaceholders["whole"] = "false"; matchingFallbacks += "release"; proguardFiles("proguard-tv.pro")
        // Compiled as it is installed, on a slow chip, the app not opening until then: only what it was seen to use (tools/tv-profile.py), not the libraries' own lists.
        optimization { baselineProfile { ignoreFromAllExternalDependencies = true } } }
    // Streamlah TV to try beside the person's own, as trial is the whole app's.
    create("tvTrial") { initWith(getByName("tv")); applicationIdSuffix = ".test"; versionNameSuffix = "-test"; manifestPlaceholders["appLabel"] = "Streamlah TV Test"; matchingFallbacks += "release" } }
    sourceSets.getByName("tvTrial").baselineProfiles.srcDir("src/tv/baselineProfiles")
    splits { abi { isEnable = true; reset(); include("armeabi-v7a", "arm64-v8a"); isUniversalApk = false } }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module.bak",
        // Tables of a signature scheme nothing here signs with (Bouncy Castle's Picnic), 1.2 MB.
        "org/bouncycastle/pqc/crypto/picnic/**") }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
// Streamlah TV reads no manga: ML Kit, which reads a page's words to translate them, isn't in it (10 MB on 32-bit, 14 on 64).
configurations.matching { it.name == "tvRuntimeClasspath" || it.name == "tvTrialRuntimeClasspath" }.configureEach { exclude(group = "com.google.mlkit") }
dependencies {
    implementation(project(":shared")); implementation(project(":engine-android"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}

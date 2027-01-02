package com.streamlah

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.setFrom
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.AllSounds
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import kotlinx.serialization.json.*
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil3.Image
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.request.bitmapConfig
import coil3.toBitmap
import dev.akash.cs3engine.android.EngineHost
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import android.net.Uri
import androidx.activity.compose.BackHandler as SystemBack

actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asImageBitmap()
actual fun ImageBitmap.uploaded(): ImageBitmap =
    if (android.os.Build.VERSION.SDK_INT >= 26) asAndroidBitmap().copy(Bitmap.Config.HARDWARE, false)?.asImageBitmap() ?: this else this.also { asAndroidBitmap().prepareToDraw() }
actual fun ImageRequest.Builder.software() = allowHardware(false)
actual fun ImageRequest.Builder.lean() = if (Probe.on(4)) bitmapConfig(Bitmap.Config.ARGB_8888).allowHardware(false).allowRgb565(true) else allowRgb565(true)
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader =
    android.graphics.BitmapShader(bitmap.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
        setLocalMatrix(android.graphics.Matrix().apply { setFrom(matrix) })
    }

private const val AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"

/**
 * A box that doesn't say it is a TV: many with Amlogic's and Rockchip's chips (a Phicomm N1, as a user found) run plain
 * Android with a launcher of their own, neither Leanback nor a TV's UI mode, and were taken for a tablet: a remote's arrows
 * moved a focus that wasn't drawn. Such a box has no touchscreen, or says it is a box (ro.build.characteristics "mbx", "box",
 * "stb", "tv"). Not a Chromebook, which has no touchscreen either.
 */
private fun box(context: Context): Boolean {
    val pm = context.packageManager
    val pc = pm.hasSystemFeature("org.chromium.arc") || pm.hasSystemFeature("org.chromium.arc.device_management") ||
        android.os.Build.VERSION.SDK_INT >= 27 && pm.hasSystemFeature(PackageManager.FEATURE_PC)
    if (pc) return false
    if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) return true
    val said = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.build.characteristics") as String }.getOrNull().orEmpty()
    return said.split(',').any { it.trim() in setOf("tv", "mbx", "box", "stb") }
}

private const val FACE_KEY = "streamlah-finger"

class AndroidPlatform(private val context: Context, scope: CoroutineScope) : Platform, LineFiles, JsonFiles {
    // Before the first client is made: each keeps the way to a proxy there was then.
    init { Proxies.install() }
    init { AndroidCrashes.watch(context, runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()) }
    override val isTv = Probe.on(16) || context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION || box(context)
    // A remote's arrows used, or a keyboard's: the focus is shown, as on a TV, until the screen is touched (AppActivity).
    private var arrows by mutableStateOf(false)
    override val swipedAway get() = !isTv
    override fun musicStops(on: Boolean) { MusicService.stops = on }
    override val keyed get() = isTv || arrows
    fun arrowsUsed(on: Boolean) { if (arrows != on) arrows = on }
    // A mouse on a television: plugged in, paired, or an air mouse that says it isn't one but moves a pointer (mouseSeen).
    // Only then do the things pressed there listen for it: on a TV without one, each card did for nothing (pressable).
    private fun mouseNow() = runCatching { android.view.InputDevice.getDeviceIds().any { id -> android.view.InputDevice.getDevice(id)?.let { !it.isVirtual && it.supportsSource(android.view.InputDevice.SOURCE_MOUSE) } == true } }.getOrDefault(false)
    private var mice by mutableStateOf(isTv && mouseNow())
    override val mouse get() = !isTv || mice
    override fun mouseSeen() { if (!mice) mice = true }
    init {
        if (isTv) runCatching {
            val input = context.getSystemService(Context.INPUT_SERVICE) as android.hardware.input.InputManager
            input.registerInputDeviceListener(object : android.hardware.input.InputManager.InputDeviceListener {
                override fun onInputDeviceAdded(id: Int) { if (mouseNow()) mice = true }
                override fun onInputDeviceRemoved(id: Int) { mice = mouseNow() }
                override fun onInputDeviceChanged(id: Int) { if (mouseNow()) mice = true }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
    }
    override val lowMemory: Boolean = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).let { m ->
        val info = ActivityManager.MemoryInfo().also(m::getMemoryInfo)
        // debug.streamlah 512: as if short of memory, to try what such a device does.
        m.isLowRamDevice || info.totalMem < 2_300L * 1024 * 1024 || Probe.on(512)
    }.also { previewsFit = !it && android.os.Build.VERSION.SDK_INT >= 26 }
    // A "3 GB" phone tells 2.7 to 2.9 GB, a 4 GB one 3.6 and up: Neko Daioh's 3 GB phone lagged with the full look (2026-12-23).
    override val lightByDefault: Boolean = runCatching { ActivityManager.MemoryInfo().also((context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)::getMemoryInfo).totalMem < 3_300L * 1024 * 1024 }.getOrDefault(false)
    // Anime4K over the picture through ExoPlayer's effects. Where memory is short (a weak chip, a TV box), and before Android 7, whose
    // phones' chips are too weak for its networks in time, only in one pass, which keeps no pictures of its own.
    override val upscales: Boolean get() = true
    override val upscalesSimply: Boolean get() = lowMemory || android.os.Build.VERSION.SDK_INT < 24
    private val dns = SecureDns()
    @Volatile private var mirror = false
    override val hasDns = true
    override suspend fun knownHere(host: String) = javaKnownHere(host)
    private val scripts by lazy { Scripts(http).also { it.clearance = browser::clear; it.captcha = browser::captcha; if (lowMemory) it.keep = 2 } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?) = scripts.sky(setup, code, call, timeoutMs, ask)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.IO) { File(path).takeIf { it.isFile }?.readBytes() }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)
    private var hidden = true
    private var playing = false
    override fun bars(light: Boolean, hidden: Boolean) {
        this.hidden = hidden
        activity?.get()?.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
            // The window's ground in the page's colour, where a keyboard coming or going shows it a moment (Start.kt; a TV has none).
            if (!isTv) w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ink.base.toArgb())) }
        settleBars()
    }
    // Xiaomi's Android (HyperOS) draws the keyboard's window a status bar of its own where the app has hidden the real one: a white strip
    // coming up with the keyboard and staying at the top (Discord: genome). Nothing of ours is in that window, so there the status bar
    // is out while the keyboard is. debug.streamlah 4096: as on a Xiaomi, to try it on another.
    private val barForKeys = !isTv && (android.os.Build.MANUFACTURER.equals("Xiaomi", true) || Probe.on(4096))
    private var typing = false
    /** The keyboard is about to come up, or is gone (BarsWhileTyping). */
    fun typing(on: Boolean) { if (barForKeys && on != typing) { typing = on; settleBars() } }
    /** Also when the window comes back: a keyboard or another window brings them out. */
    fun settleBars() {
        val w = activity?.get()?.window ?: return
        androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val status = androidx.core.view.WindowInsetsCompat.Type.statusBars(); val under = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
            if ((playing || hidden) && !typing) hide(status) else show(status)
            if (playing) hide(under) else show(under)
        }
    }
    // Streamlah TV has no manga reader, and so no ML Kit (androidApp/build.gradle.kts).
    override val readsPictures get() = !lite
    override suspend fun pageWords(path: String, lang: String?, rows: IntRange?) = withContext(Dispatchers.IO) { if (lite) null else PageWordsAndroid.words(path, lang, rows) }
    override suspend fun pageGrey(path: String) = withContext(Dispatchers.IO) { PageWordsAndroid.grey(path) }
    override suspend fun pageGrounds(path: String, words: List<PageWords>) = withContext(Dispatchers.IO) { PageWordsAndroid.grounds(path, words) }
    override fun readsWordsIn(lang: String?) = PageWordsAndroid.reads(lang)
    override val readsOnline get() = true
    override suspend fun pageJpeg(path: String, top: Int, bottom: Int, most: Int) = withContext(Dispatchers.IO) { PageWordsAndroid.jpeg(path, top, bottom, most) }
    override suspend fun sendBytes(url: String, headers: Map<String, String>, body: ByteArray) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(okhttp3.RequestBody.create(null, body)).build()
        http.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; val b = body?.let { okhttp3.RequestBody.create(null, it.encodeToByteArray()) }; if (method != null) method(method, b) else if (b != null) post(b) }.build()
        http.newCall(r).execute().use { Answer(it.code, it.body.bytes(), it.header("Retry-After"), it.request.url.toString(), it.header("Content-Type")) }
    }
    override suspend fun leadsTo(url: String, headers: Map<String, String>, body: String?, method: String?) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; val b = body?.let { okhttp3.RequestBody.create(null, it.encodeToByteArray()) }; if (method != null) method(method, b) else if (b != null) post(b) }.build()
        http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build().newCall(r).execute().use { a ->
            a.header("Location")?.takeIf { a.isRedirect }?.let { a.request.url.resolve(it)?.toString() }
        }
    }
    private val patient by lazy { http.newBuilder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).callTimeout(180, java.util.concurrent.TimeUnit.SECONDS).build() }
    override suspend fun sendLong(url: String, headers: Map<String, String>, body: String) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(okhttp3.RequestBody.create(null, body.encodeToByteArray())).build()
        patient.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    // With a key the system keeps and doesn't hand out; where there is none, the app's own folder has to do.
    private fun vault() = runCatching {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("streamlah", null) as? javax.crypto.SecretKey) ?: javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(android.security.keystore.KeyGenParameterSpec.Builder("streamlah", android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }.getOrNull()
    override suspend fun secret(name: String) = withContext(Dispatchers.IO) {
        val f = java.io.File(context.filesDir, "$name.secret"); if (!f.exists()) return@withContext null
        runCatching {
            val b = f.readBytes()
            if (b[0] == 0.toByte()) String(b, 1, b.size - 1, Charsets.UTF_8)
            else { val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.DECRYPT_MODE, vault()!!, javax.crypto.spec.GCMParameterSpec(128, b, 1, 12)); String(c.doFinal(b, 13, b.size - 13), Charsets.UTF_8) }
        }.getOrNull()
    }
    override suspend fun keepSecret(name: String, text: String?) { withContext(Dispatchers.IO) {
        val f = java.io.File(context.filesDir, "$name.secret")
        if (text == null) { f.delete(); return@withContext }
        val bytes = runCatching { val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.ENCRYPT_MODE, vault()!!); byteArrayOf(1) + c.iv + c.doFinal(text.encodeToByteArray()) }.getOrElse { byteArrayOf(0) + text.encodeToByteArray() }
        val t = java.io.File(context.filesDir, "$name.secret.tmp"); t.writeThrough(bytes); t.renameTo(f)
    } }
    // A phone's finger or face: Android's own prompt (androidx.biometric), and for a space's key, one the Keystore gives only after it.
    override fun biometric(): Biometric? {
        if (isTv) return null
        val m = androidx.biometric.BiometricManager.from(context)
        val ok = androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
        if (m.canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK) != ok) return null
        val strong = m.canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG) == ok
        // Android says what the phone has, not which was set up: both, and it says either.
        val pm = context.packageManager
        val finger = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val face = android.os.Build.VERSION.SDK_INT >= 29 && pm.hasSystemFeature(PackageManager.FEATURE_FACE)
        val any = when { finger && face -> BioKind.Either; finger -> BioKind.Fingerprint; face -> BioKind.Face; else -> BioKind.Either }
        // A strong one is the fingerprint where there is one: most phones' face unlock isn't.
        return Biometric(any, if (!strong) null else when { finger -> BioKind.Fingerprint; face -> BioKind.Face; else -> BioKind.Either })
    }
    /** The prompt, over the app once it is in front; null where it was cancelled, missed too often, or can't be shown. */
    private suspend fun bioPrompt(title: String, back: String, strong: Boolean, crypto: androidx.biometric.BiometricPrompt.CryptoObject?): androidx.biometric.BiometricPrompt.AuthenticationResult? = withContext(Dispatchers.Main) {
        var a: androidx.fragment.app.FragmentActivity? = null
        // As the app starts or comes back, its window may not be in front yet.
        for (i in 0 until 40) { a = activity?.get() as? androidx.fragment.app.FragmentActivity; if (a != null && a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) break; delay(75) }
        val act = a?.takeIf { it.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) } ?: return@withContext null
        suspendCancellableCoroutine { k ->
            val p = androidx.biometric.BiometricPrompt(act, androidx.core.content.ContextCompat.getMainExecutor(act), object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) { if (k.isActive) k.resumeWith(Result.success(result)) }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { android.util.Log.i("StreamLah", "Biometric prompt: $errorCode $errString"); if (k.isActive) k.resumeWith(Result.success(null)) }
            })
            val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText(back).setConfirmationRequired(false)
                .setAllowedAuthenticators(if (strong) androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG else androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK).build()
            runCatching { if (crypto != null) p.authenticate(info, crypto) else p.authenticate(info) }.onFailure { if (k.isActive) k.resumeWith(Result.success(null)) }
            k.invokeOnCancellation { runCatching { p.cancelAuthentication() } }
        }
    }
    override suspend fun askBiometric(title: String, back: String) = biometric() != null && bioPrompt(title, back, false, null) != null
    /**
     * The Keystore's key behind the finger: usable for a few seconds after a strong one, and only after the app's own prompt has
     * asked for it (a key bound to one operation failed on phones whose sensor doesn't vouch for it, as the emulator's). A finger
     * added later leaves it as it was (the owner chose so).
     */
    private fun faceKey(fresh: Boolean = false): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (fresh) runCatching { store.deleteEntry(FACE_KEY) }
        (store.getKey(FACE_KEY, null) as? javax.crypto.SecretKey)?.let { return it }
        val spec = android.security.keystore.KeyGenParameterSpec.Builder(FACE_KEY, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setUserAuthenticationRequired(true)
        if (android.os.Build.VERSION.SDK_INT >= 24) spec.setInvalidatedByBiometricEnrollment(false)
        if (android.os.Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(10, android.security.keystore.KeyProperties.AUTH_BIOMETRIC_STRONG)
        else @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(10)
        return javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec.build()) }.generateKey()
    }
    /** Right after the prompt: its token may reach the Keystore a moment after the prompt says yes. */
    private suspend fun <T> afterPrompt(what: String, go: () -> T): T? = withContext(Dispatchers.IO) {
        for (i in 0 until 6) { runCatching { return@withContext go() }.onFailure { if (i == 5) android.util.Log.w("StreamLah", "Biometric $what", it) }; delay(250) }
        null
    }
    private fun faceFile(name: String) = java.io.File(context.filesDir, "$name.face")
    override suspend fun keepBehindBiometric(name: String, text: String?, title: String, back: String): Boolean {
        val f = faceFile(name)
        if (text == null) { withContext(Dispatchers.IO) { f.delete() }; return true }
        if (biometric()?.strong == null) return false
        if (bioPrompt(title, back, true, null) == null) return false
        // A key that can't be used any more (the screen lock taken away and set again): made anew.
        var fresh = false
        val bytes = afterPrompt("keep") {
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            try { c.init(javax.crypto.Cipher.ENCRYPT_MODE, faceKey(fresh)) } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) { fresh = true; throw e }
            c.iv.let { byteArrayOf(it.size.toByte()) + it } + c.doFinal(text.encodeToByteArray())
        } ?: return false
        return withContext(Dispatchers.IO) { runCatching { val t = java.io.File(context.filesDir, "$name.face.tmp"); t.writeBytes(bytes); t.renameTo(f) }.getOrDefault(false) }
    }
    override suspend fun takeBehindBiometric(name: String, title: String, back: String): String? {
        if (biometric()?.strong == null) return null
        // Asked whether anything is kept or not, so a miss looks as any other.
        if (bioPrompt(title, back, true, null) == null) return null
        val b = withContext(Dispatchers.IO) { faceFile(name).takeIf { it.exists() }?.readBytes() } ?: return null
        return afterPrompt("read") {
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            c.init(javax.crypto.Cipher.DECRYPT_MODE, faceKey(), javax.crypto.spec.GCMParameterSpec(128, b, 1, b[0].toInt()))
            String(c.doFinal(b, 1 + b[0], b.size - 1 - b[0]), Charsets.UTF_8)
        }
    }
    override val canSignIn = true
    override suspend fun signIn(name: String, url: String, back: String) = browser.signIn(name, url, back)
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = openSocket(http, url, onText, onEnd)
    override fun openDoor(answer: suspend (String) -> String?) = openNearDoor(answer)
    override fun openFilesDoor(port: Int, answer: suspend (String) -> ByteArray?) = openFilesDoorAt(port, answer)
    override fun lanAddress() = lanHere()
    override suspend fun appendBytes(path: String, bytes: ByteArray) = appendTo(path, bytes)
    override val deviceName by lazy { (if (isTv) "Android TV" else "Android") + " · Streamlah · " + listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL).filter { !it.isNullOrBlank() }.joinToString(" ").take(30) }
    override suspend fun unzip(bytes: ByteArray, size: Int, wanted: (String) -> Boolean) = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching { java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            // Subtitles are small: nothing here may grow without end.
            while (out.size < 200) { val e = z.nextEntry ?: break; if (!e.isDirectory && wanted(e.name)) { val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < size) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) }; out += e.name to b.toByteArray() } }
        } }
        out.toList()
    }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(File(context.cacheDir, "subtitles").apply { mkdirs(); listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86_400_000) it.delete() } }, "${System.currentTimeMillis()}-$name"); f.writeBytes(bytes); Uri.fromFile(f).toString() }
    override fun network(prefs: Prefs) {
        mirror = prefs.mirror; dns.use(prefs.dns, prefs.dnsUrl)
        val to = proxyAt(prefs.proxy)
        // Secure DNS for web pages too: WebView looks names up itself, so where no proxy is set it goes by a relay on this
        // device that asks secure DNS (TMDB's sign-in page stayed black on a network that blocks its name, the app's own
        // asking of TMDB going through).
        DnsRelay.lookup = dns::lookup
        val relay = if (to?.socks == true || to == null && prefs.dns != Resolver.Off) runCatching { DnsRelay.start() }.getOrNull() else null
        if (proxyTold && to == Proxying.now && relay == Proxying.relay) return
        val before = Proxying.now
        proxyTold = true; Proxying.now = to; Proxying.relay = relay
        // The browser (bot checks, sign-ins) goes the same way, or a check it clears would be for another address. A proxy
        // set or taken away is told at once; the relay when a page is made, as asking WebView starts all of it, seconds and
        // some 100 MB of a start on a TV box (as a Mi Box 4 of 2 GB closed on opening).
        browser.way = Proxying.outside
        if (to != null || before != null) browser.tell()
    }
    @Volatile private var proxyTold = false
    override val hasProxy = true
    /** Android before 7.1: today's certificate authorities beside its own, for the app and for its extensions alike. */
    private val trust = oldAndroidTrust(context)
    val http = OkHttpClient.Builder().oneWayAtATime().dns(dns).apply { trust?.let { (f, t) -> sslSocketFactory(f, t) } }.build().let { plain -> plain.newBuilder().addInterceptor(TmdbDetour(plain)).build() }
    /** A page of posters mostly comes from one host, where OkHttp allows five at a time. */
    val pictures = http.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = if (Probe.on(8)) 6 else 14 }).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    override val notes = androidx.compose.runtime.mutableStateMapOf<String, String>()
    override suspend fun showSupport(path: String) = host.showSupport(path)
    override suspend fun tip(path: String) = withContext(Dispatchers.IO) { tipIn(path) }
    override fun showNotes(path: String) { engineScope.launch(Dispatchers.Main) { host.showNotes(path) } }
    private val host = EngineHost(context, { path, words -> engineScope.launch(Dispatchers.Main) { if (words.isEmpty()) notes.remove(path) else notes[path] = words.joinToString(" ") } }, ::onEvent).also { dev.akash.cs3engine.host.HostHooks.dns = dns; dev.akash.cs3engine.host.HostHooks.tls = trust }
    private val engineScope = scope
    private var activity: java.lang.ref.WeakReference<android.app.Activity>? = null
    fun attach(activity: android.app.Activity?) { this.activity = activity?.let { java.lang.ref.WeakReference(it) }; host.attach(activity); if (secured) secure(true) }
    /** [gone] is destroyed: let go of only while it is the one held. Left with Back and opened again at once, the new screen is
     *  made before the old one is destroyed: letting go then left the new one unreached, so a private space opened in it could be
     *  recorded, and one locked in it left the screen refusing recordings. */
    fun detach(gone: android.app.Activity) { if (activity?.get().let { it == null || it === gone }) attach(null) }
    override val besideOthers get() = android.os.Build.VERSION.SDK_INT >= 24 && activity?.get()?.isInMultiWindowMode == true
    private var secured = false
    override fun secure(on: Boolean) {
        secured = on
        val a = activity?.get() ?: return
        a.runOnUiThread { if (on) a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }

    override val hasTouch = !isTv && context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    override suspend fun pictureBytes() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(context).diskCache?.bytes() ?: 0L }
    override suspend fun clearPictures() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(context).let { it.diskCache?.empty(); it.memoryCache?.clear() }; Unit }
    override suspend fun sweepPictures() { withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(context).diskCache?.sweep(System.currentTimeMillis() - 3_600_000) } }
    override val pagesDirs get() = listOf(File(context.cacheDir, "manga-pages").path)
    override val hasWindow = false
    override val androidHost = true
    // A television's own stand-in for a browser only says that there is none.
    override fun openPage(url: String) = runCatching {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)); val m = context.packageManager
        fun takers(i: android.content.Intent, flags: Int) = m.queryIntentActivities(i, flags).map { it.activityInfo }.filter { it.packageName != "com.android.tv.frameworkpackagestubs" && it.exported }
        // Streamlah can be the phone's browser itself: a page it sends out goes to another one, as it always did (Google's and others'
        // sign-ins turn an app's own pages away, and "open elsewhere" mustn't come back here). Its own links stay its own.
        if (view.scheme?.lowercase() in setOf("http", "https") && parseLink(url) == null) {
            val others = takers(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(android.content.Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL).filter { it.packageName != context.packageName }
                .sortedByDescending { it.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 }
            if (others.isEmpty() && takers(view, 0).none { it.packageName != context.packageName }) return@runCatching false
            if (m.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName) view.setPackage((others.firstOrNull() ?: return@runCatching false).packageName)
        } else if (takers(view, 0).isEmpty()) return@runCatching false
        context.startActivity(view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    override suspend fun logs() = withContext(Dispatchers.IO) { AndroidCrashes.endings(context, false) + AndroidCrashes.lately() + AndroidCrashes.kept() + logcat() }
    override fun note(text: String) = AndroidCrashes.note(text)
    override suspend fun logText() = withContext(Dispatchers.IO) {
        (listOf("StreamLah $version on Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL})${if (isTv) ", TV" else ""}") +
            AndroidCrashes.endings(context, true) + AndroidCrashes.lately() + AndroidCrashes.kept() + logcat()).joinToString("\n")
    }
    private fun logcat() =
        runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "1500", "--pid=${android.os.Process.myPid()}").redirectErrorStream(true).start()
            // The system's own chatter is most of it.
            p.inputStream.bufferedReader().useLines { l -> l.filter { x -> Regex("[WEF]/|StreamLah|cs3").containsMatchIn(x) && !Regex("/(BufferQueue|Surface|OpenGL|Choreographer|MediaCodec|CCodec|BpBinder|ViewRoot|InputMethod|hw-Process)").containsMatchIn(x) }.toList().takeLast(400) }
        }.getOrDefault(emptyList())
    override val version: String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    /** System pages open to choose a file or picture ([chooser]): the app is left for them, but not left (a private space stays open). */
    private val choosingNow = java.util.concurrent.atomic.AtomicInteger()
    override val choosing: Boolean get() = choosingNow.get() > 0
    /** [androidx.activity.result.ActivityResultRegistry.register], counted in [choosing] from its launch to its answer (a choice or none). */
    private fun <I, O> androidx.activity.ComponentActivity.chooser(key: String, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, onAnswer: (O) -> Unit): androidx.activity.result.ActivityResultLauncher<I> {
        var open = false
        fun shut() { if (open) { open = false; choosingNow.decrementAndGet() } }
        val l = activityResultRegistry.register(key, contract) { o -> shut(); onAnswer(o) }
        return object : androidx.activity.result.ActivityResultLauncher<I>() {
            override fun launch(input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                if (!open) { open = true; choosingNow.incrementAndGet() }
                try { l.launch(input, options) } catch (e: Throwable) { shut(); throw e }
            }
            override fun unregister() { shut(); l.unregister() }
            override val contract get() = l.contract
        }
    }
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.chooser("subtitle${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) {
                val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: tr("File")
                val ext = name.substringAfterLast('.', "").lowercase()
                onPicked(Subtitle(name.substringBeforeLast('.'), uri.toString(), kind = if (ext in setOf("srt", "ass", "ssa", "vtt", "ttml")) ext else "srt"))
            }
        }
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    // Where files of a kind were last kept or chosen ([Platform.pickText]'s place), this device's own.
    private val lastPlaces by lazy { context.getSharedPreferences("places", Context.MODE_PRIVATE) }
    private fun placeOf(place: FilePlace?): Uri = place?.let { lastPlaces.getString(it.name, null) }?.let(Uri::parse) ?: place?.first?.let(::documentOf) ?: android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")
    /** A folder's path as the system's picker knows it ([folderOf] the other way): "primary:Download/StreamLah", a card's "1A2B-3C4D:Anime"; null for one that isn't there. */
    private fun documentOf(path: String): Uri? = runCatching {
        if (!java.io.File(path).isDirectory) return null
        val main = android.os.Environment.getExternalStorageDirectory().path
        val id = if (path == main || path.startsWith("$main/")) "primary:" + path.removePrefix(main).trim('/')
            else path.removePrefix("/storage/").takeIf { it != path }?.let { it.substringBefore('/') + ":" + it.substringAfter('/', "") } ?: return null
        android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id)
    }.getOrNull()
    /** The folder of [uri] where its address tells it (the phone's storage, a card), so it is found with the file gone; else the file itself, whose folder the system's picker opens. */
    private fun keepPlace(place: FilePlace?, uri: Uri) {
        if (place == null) return
        val folder = runCatching {
            val id = android.provider.DocumentsContract.getDocumentId(uri)
            if (uri.authority != "com.android.externalstorage.documents") uri
            else android.provider.DocumentsContract.buildDocumentUri(uri.authority, if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":")
        }.getOrDefault(uri)
        lastPlaces.edit().putString(place.name, folder.toString()).apply()
    }
    override fun pickText(onFailed: () -> Unit, place: FilePlace?, onPicked: (String) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        // Opens where the last of its kind was; else in Downloads, where apps such as CloudStream keep their backups.
        val inPlace = object : androidx.activity.result.contract.ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>) = super.createIntent(context, input).apply {
                if (android.os.Build.VERSION.SDK_INT >= 26) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, placeOf(place))
            }
        }
        launcher = a.chooser("text${System.nanoTime()}", inPlace) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val text = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull().chosenText()
                if (text != null) keepPlace(place, uri)
                withContext(Dispatchers.Main) { if (text != null) onPicked(text) else onFailed() }
            }
        }
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    override fun saveFiles(files: List<Pair<String, ByteArray>>, onFailed: () -> Unit, place: FilePlace?, onSaved: () -> Unit): Boolean = runCatching {
        val (name, bytes) = files.singleOrNull() ?: return false
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
        // Offered where the last of its kind was; else in Downloads, where it is found again after the app is installed anew. Said to be a JSON
        // only where it is one: Android puts ".json" after any other name (".srt.json").
        val inPlace = object : androidx.activity.result.contract.ActivityResultContracts.CreateDocument(if (name.endsWith(".json")) "application/json" else "application/octet-stream") {
            override fun createIntent(context: Context, input: String) = super.createIntent(context, input).apply {
                if (android.os.Build.VERSION.SDK_INT >= 26) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, placeOf(place))
            }
        }
        launcher = a.chooser("save${System.nanoTime()}", inPlace) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val done = runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null }.getOrDefault(false)
                if (done) keepPlace(place, uri)
                withContext(Dispatchers.Main) { if (done) onSaved() else onFailed() }
            }
        }
        launcher.launch(name)
    }.isSuccess
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.chooser("video${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) {
                // Kept, so Keep watching opens it again after the app was closed.
                runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                onPicked(nameOf(uri) ?: tr("Video"), uri.toString())
            }
        }
        launcher.launch(arrayOf("video/*", "application/x-mpegURL", "application/vnd.apple.mpegurl"))
    }.isSuccess
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.chooser("torrent${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch { torrentAt(uri)?.let { (n, b) -> withContext(Dispatchers.Main) { onPicked(n, b) } } }
        }
        // Many file managers don't know a torrent's type: any file, and its contents decide.
        launcher.launch(arrayOf("application/x-bittorrent", "*/*"))
    }.isSuccess
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.chooser("file${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val b = runCatching { context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 200_000_000 } } }.getOrNull()
                if (b != null && b.isNotEmpty()) withContext(Dispatchers.Main) { onPicked(b) }
            }
        }
        // A backup's type is known to no file manager: any file, and its contents decide.
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    override fun textOf(bytes: ByteArray) = readText(bytes, null)
    override fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.chooser("files${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            launcher?.unregister()
            if (!uris.isNullOrEmpty()) CoroutineScope(Dispatchers.IO).launch { val all = uris.mapNotNull(::copied); withContext(Dispatchers.Main) { onPicked(all) } }
        }
        // Many file managers know no type for a book: any file, and its contents decide.
        launcher.launch(arrayOf("application/epub+zip", "application/octet-stream", "*/*"))
    }.isSuccess
    /** What another app lets this one read, copied where it can be read again; null where it can't be. */
    fun copied(uri: android.net.Uri): PickedFile? = runCatching {
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val to = File(File(context.cacheDir, "came").apply { mkdirs() }, "${System.nanoTime()}")
        context.contentResolver.openInputStream(uri)!!.use { i -> to.outputStream().use { o -> i.copyTo(o, 1 shl 18) } }
        PickedFile(name, to.path, copy = true)
    }.getOrNull()
    /** A file that says it is a book: by its type, or its name's end. */
    fun isBook(uri: android.net.Uri): Boolean = uri.path.orEmpty().endsWith(".epub", true) || runCatching { context.contentResolver.getType(uri) == "application/epub+zip" || context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() && it.getString(0).orEmpty().endsWith(".epub", true) } == true }.getOrDefault(false)
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest>? = null
        // The system's photo picker, which asks for no permission; before it, the files' own.
        launcher = a.chooser("picture${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val b = runCatching { context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 60_000_000 } } }.getOrNull()
                if (b != null) withContext(Dispatchers.Main) { onPicked(b) }
            }
        }
        launcher.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
    }.isSuccess
    /** A file that says it is a torrent: by its type, or its name's end. */
    fun isTorrent(uri: android.net.Uri): Boolean = uri.path.orEmpty().endsWith(".torrent", true) || runCatching { context.contentResolver.getType(uri) == "application/x-bittorrent" || context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() && it.getString(0).orEmpty().endsWith(".torrent", true) } == true }.getOrDefault(false)
    /** A torrent file's name and bytes, where it is one of a sensible size. */
    fun torrentAt(uri: android.net.Uri): Pair<String, ByteArray>? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 20_000_000 } } ?: return null
        (nameOf(uri) ?: "") to bytes
    }.getOrNull()
    /** A song another app handed over, read where it is ([openedSong]). */
    fun songAt(uri: android.net.Uri): HandedSong = openedSong(context, uri)
    /** A file's name, as the app that has it says; without what it ends in. */
    fun nameOf(uri: android.net.Uri): String? = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.let { n -> n.substringBeforeLast('.').ifBlank { n } }
    override suspend fun findServers() = withContext(Dispatchers.IO) { discoverServers() }
    override fun share(address: String, path: String, user: String, password: String): Folders = SmbFolders(address, path, user, password)
    override fun fullScreen(on: Boolean) { playing = on; settleBars() }
    /** The way the player asked to be held; let go of while it floats. */
    private var way: Way? = null
    override fun turn(way: Way?) { this.way = way; hold(if (floating) null else way) }
    private fun hold(way: Way?) {
        val a = activity?.get() ?: return
        // A tablet is wide enough as it is held.
        if (isTv || a.resources.configuration.smallestScreenWidthDp >= 600) return
        // Wide follows the phone to either side even with auto-rotate off, as a user asked: USER_LANDSCAPE kept to one.
        a.requestedOrientation = when (way) { Way.Wide -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; Way.Tall -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; null -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    override val canFloat = !isTv && android.os.Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    override fun float() {
        if (android.os.Build.VERSION.SDK_INT >= 26 && canFloat) { hold(null); if (runCatching { activity?.get()?.enterPictureInPictureMode(window(floats)) }.getOrNull() != true) hold(way) }
    }
    // A floating window held wide kept the phone turned for it: the home screen spun between wide and tall and went
    // black. It floats free, and is held as it was when it fills the screen again.
    private var floatingNow by mutableStateOf(false)
    override var floating: Boolean
        get() = floatingNow
        set(on) {
            if (on != floatingNow) lightFloats(on)
            floatingNow = on; hold(if (on) null else way)
        }
    /** The brightness swiped to in the player, let go of while it floats: a small window's is the whole phone's, and the home screen stayed as dark. */
    private var lightBefore: Float? = null
    private fun lightFloats(on: Boolean) {
        if (on) { lightBefore = activity?.get()?.window?.attributes?.screenBrightness?.takeIf { it >= 0 }; if (lightBefore != null) brightness(null) }
        else lightBefore?.let { lightBefore = null; brightness(it) }
    }
    private var floats: Floats? = null
    override fun floats(f: Floats?) {
        floats = f
        if (android.os.Build.VERSION.SDK_INT >= 26 && canFloat) runCatching { activity?.get()?.setPictureInPictureParams(window(f)) }
    }
    override val tellsWatching get() = true
    private val videoSession by lazy { VideoSession(context, scope, card = !isTv) }
    override fun watching(w: Watching?, atMs: Long, keys: WatchingKeys) = videoSession.tell(w, atMs, keys)
    /** Before Android 12 the app makes the window itself, as it is left. */
    fun left() {
        if (floats?.auto != true || !canFloat) return
        // From Android 12 the system makes it: let go before it does, so it never floats held wide.
        if (android.os.Build.VERSION.SDK_INT >= 31) hold(null) else float()
    }
    /** Back in the app without it having floated (Android said no): held as the player asked again. */
    fun back() { if (!floating) hold(way) }
    @androidx.annotation.RequiresApi(26)
    private fun window(f: Floats?): android.app.PictureInPictureParams = android.app.PictureInPictureParams.Builder().apply {
        // The system takes no others.
        val ratio = (f?.ratio ?: (16f / 9f)).coerceIn(.42f, 2.38f)
        setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
        // Where the picture is now, for the window to shrink from.
        activity?.get()?.window?.decorView?.let { v -> if (v.width > 0 && v.height > 0) {
            val w = minOf(v.width.toFloat(), v.height * ratio); val h = w / ratio
            setSourceRectHint(android.graphics.Rect(((v.width - w) / 2).toInt(), ((v.height - h) / 2).toInt(), ((v.width + w) / 2).toInt(), ((v.height + h) / 2).toInt()))
        } }
        setActions(if (f == null || !f.mine) emptyList() else listOf(act(1, tr("Back"), f.going), act(2, if (f.going) tr("Pause") else tr("Play"), f.going), act(3, tr("Forward"), f.going)))
        if (android.os.Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(f?.auto == true); setSeamlessResizeEnabled(true) }
    }.build()
    private val acts = context.packageName + ".FLOAT"
    @androidx.annotation.RequiresApi(26)
    private fun act(n: Int, name: String, going: Boolean) = android.app.RemoteAction(
        android.graphics.drawable.Icon.createWithResource(context, sign(n, going)), name, name,
        android.app.PendingIntent.getBroadcast(context, 900 + n, android.content.Intent(acts).setPackage(context.packageName).putExtra("n", n), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT),
    )
    /** By their number in the app, never as a drawn picture: Android 11 puts these signs in an Intent for the window's menu,
     *  which takes no picture of this size. The system's own screen (SystemUI) crashed as a video floated, and the phone went black. */
    private fun sign(n: Int, going: Boolean): Int = when {
        n == 1 -> com.streamlah.shared.R.drawable.float_back
        n == 3 -> com.streamlah.shared.R.drawable.float_forward
        going -> com.streamlah.shared.R.drawable.float_pause
        else -> com.streamlah.shared.R.drawable.float_play
    }
    init {
        if (canFloat) androidx.core.content.ContextCompat.registerReceiver(context, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) { val f = floats ?: return; when (i.getIntExtra("n", 0)) { 1 -> f.onStep(-1); 2 -> f.onToggle(); 3 -> f.onStep(1) } }
        }, android.content.IntentFilter(acts), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    private val music by lazy { AndroidAudio(context, http) }
    override fun audio(): AudioOut? = music
    override fun audioBeside(): AudioOut? = AndroidAudio(context, http, false)
    override suspend fun loop(name: String, sound: ByteArray): SoundLoop? = AndroidLoop.of(context, name, sound)
    override val buffers: List<Int> = (Runtime.getRuntime().maxMemory() / 1_048_576).let { heap -> listOf(16, 32, 64, 128, 256, 512).filter { it <= heap / 2 } }
    // As long as the check waits in all (REACH_MS), not OkHttp's 10 s between bytes: a resolver's answer comes after 6 to 14 s.
    private val asking = http.newBuilder().callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).readTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    // TorrServer's Android build (gomobile), downloaded once it is needed ([TorrPack]) and reached by name. It listens on 8090 of
    // this device's own; any app may knock there, so what matters is asked with a key.
    private val torrPack = TorrPack(context, http)
    override val torrentPack: FetchedPart get() = torrPack
    override val torrents get() = true
    override val soundFiles: SoundFiles = AndroidSounds(context, http)
    private var torr: TorrentServer? = null
    private val torrLock = kotlinx.coroutines.sync.Mutex()
    private fun echoes(url: String) = runCatching { http.newCall(Request.Builder().url("$url/echo").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    override suspend fun torrentServer(): TorrentServer? = torrLock.withLock { withContext(Dispatchers.IO) {
        val c = torrPack.server() ?: return@withContext null
        val url = "http://127.0.0.1:8090"
        torr?.let { if (echoes(url)) return@withContext it }
        // Another app's server there would be found instead of this one, and started over it would end this app.
        if (runCatching { java.net.ServerSocket(8090, 1, java.net.InetAddress.getByName("127.0.0.1")).close() }.isFailure) throw EngineError(tr("Another app's torrent server is in the way. Close that app and try again"))
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val keep = File(context.cacheDir, "torrents").apply { mkdirs() }
        c.getMethod("startTorrentServer", String::class.java, String::class.java).invoke(null, keep.path, token)
        repeat(50) { if (echoes(url)) return@withContext TorrentServer(url, token).also { torr = it }; delay(200) }
        null
    } }
    override suspend fun reach(stream: Stream): Reach = withContext(Dispatchers.IO) {
        try {
            val own = host.videoInterceptor(stream.url)
            val client = if (own == null) asking else asking.newBuilder().addInterceptor { c -> try { own.intercept(c) } catch (e: IOException) { throw e } catch (t: Throwable) { throw IOException(t) } }.build()
            val ask = Request.Builder().url(stream.url).apply { requestHeaders(stream.headers, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) }; if (stream.type != "M3U8" && stream.type != "DASH") header("Range", "bytes=0-1023") }.build()
            val call = client.newCall(ask)
            runInterruptible { call.execute() }.use { reachOf(it.code, it.header("Content-Type")) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    }
    private val links = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    override val metered get() = runCatching { links.isActiveNetworkMetered }.getOrDefault(false)
    override val hasMobile = !isTv && context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    // They say they open videos, and don't play streams.
    private val notPlayers = setOf("com.google.android.apps.photos", "com.android.tv.frameworkpackagestubs", "com.android.chrome", "com.google.android.apps.docs")
    override suspend fun players() = withContext(Dispatchers.IO) {
        runCatching {
            val m = context.packageManager
            m.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://a.b/c.mp4"), "video/mp4"), 0)
                .map { it.activityInfo.packageName to it.loadLabel(m).toString() }.filter { it.first != context.packageName && it.first !in notPlayers }.distinctBy { it.first }.sortedBy { it.second }
        }.getOrDefault(emptyList())
    }
    override fun copy(text: String) = runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Streamlah", text))
    }.isSuccess
    override val sharesText get() = !isTv
    // Pages may be looked inside from a computer's Chrome (chrome://inspect), with the device on a cable.
    override fun letInspect(on: Boolean) { android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { android.webkit.WebView.setWebContentsDebuggingEnabled(on) } } }
    override fun shareText(text: String): Boolean = runCatching {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
        context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)
    override fun pasted(): String? = runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }
    // 1DM, ADM, FDM and their kind take a shared link; a magnet opens in a torrent app.
    override fun downloadElsewhere(stream: Stream, name: String): Boolean = runCatching {
        val send = if (stream.url.startsWith("magnet:")) android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(stream.url))
            else android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, stream.url).putExtra(android.content.Intent.EXTRA_SUBJECT, name)
        val apps = context.packageManager.queryIntentActivities(send, 0).filter { it.activityInfo.exported }
        if (apps.none { it.activityInfo.packageName != context.packageName }) return@runCatching false
        // This app opens magnets too: not to itself.
        val mine = apps.filter { it.activityInfo.packageName == context.packageName }.map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
        val chooser = android.content.Intent.createChooser(send, tr("Download in another app")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mine.isNotEmpty()) chooser.putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, mine.toTypedArray())
        context.startActivity(chooser); true
    }.getOrDefault(false)
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        // A download is a file of this app's: Android won't let a file:// go to another app (it threw, and it played here as though
        // the player weren't there), and the player couldn't open it anyway. It is lent as content:// instead, read by the player
        // itself; where that can't be (a downloaded HLS list and its pieces, a memory card), at an address on this device.
        val lent = ArrayList<Uri>()
        fun reachable(url: String): Uri {
            if (!url.startsWith("file:")) return Uri.parse(url)
            val f = File(localPath(url))
            if (!f.name.endsWith(".m3u8")) runCatching { androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f) }.getOrNull()?.let { lent += it; return it }
            return Uri.parse(handOn.video("file://" + f.path, emptyMap()) ?: url)
        }
        val uri = reachable(stream.url); val m = context.packageManager
        // An HLS stream (most of Live TV) as the player takes it: Just Player takes no "application/x-mpegURL", only video/* (issue 21),
        // and a player handed a kind it doesn't take never opened, so it played here instead. One chosen: the first kind it takes;
        // asked each time: the kind the most players take.
        val kinds = if (stream.type == "M3U8") listOf("application/x-mpegURL", "application/vnd.apple.mpegurl", "video/*") else listOf("video/*")
        fun takers(kind: String, pkg: String?) = runCatching { m.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, kind).apply { if (pkg != null) setPackage(pkg) }, 0).map { it.activityInfo.packageName }.filter { it != context.packageName }.toSet() }.getOrDefault(emptySet())
        val one = player != null && player != "ask"
        val kind = if (one) kinds.firstOrNull { takers(it, player).isNotEmpty() } ?: kinds[0] else kinds.maxBy { takers(it, null).size }
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, kind)
            .putExtra("title", title).putExtra("position", atMs.toInt()).putExtra("return_result", true)
            .putExtra("headers", stream.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
        val subs = subtitles.map { reachable(it.url) }
        if (subtitles.isNotEmpty()) view.putExtra("subs", subs.map { it as android.os.Parcelable }.toTypedArray()).putExtra("subs.name", subtitles.map { it.lang }.toTypedArray()).putExtra("subtitles_location", subs[0].toString())
        view.putExtra("from_start", atMs <= 0)
        // What is lent is read by the player only, while it plays (its subtitles too: a grant reaches the intent's data and its clip).
        if (lent.isNotEmpty()) {
            view.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            view.clipData = android.content.ClipData.newRawUri(title, lent[0]).apply { lent.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        }
        var launcher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
        launcher = a.activityResultRegistry.register("play${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
            launcher?.unregister()
            // MX and its kind, then VLC: each says where it stopped in its own words, or not at all.
            fun of(vararg names: String): Long { val x = r.data?.extras ?: return 0; for (n in names) { @Suppress("DEPRECATION") (x.get(n) as? Number)?.toLong()?.takeIf { it > 0 }?.let { return it } }; return 0 }
            onBack(of("position", "extra_position"), of("duration", "extra_duration"))
        }
        try { launcher.launch(if (one) view.setPackage(player) else android.content.Intent.createChooser(view, tr("Play in"))) } catch (e: Throwable) { launcher.unregister(); throw e }
    }.onFailure { android.util.Log.w("StreamLah", "Another player wasn't opened ($player)", it) }.isSuccess
    /** A download another player on this device can't be lent ([playElsewhere]): given at an address on this device alone. */
    private val handOn by lazy { CastRelay(local = true) { saver.clientFor(it) } }
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private var volume = -1f
    override val setsVolume get() = !audio.isVolumeFixed
    override fun press(key: RemoteKey) {
        val code = when (key) { RemoteKey.Up -> android.view.KeyEvent.KEYCODE_DPAD_UP; RemoteKey.Down -> android.view.KeyEvent.KEYCODE_DPAD_DOWN; RemoteKey.Left -> android.view.KeyEvent.KEYCODE_DPAD_LEFT; RemoteKey.Right -> android.view.KeyEvent.KEYCODE_DPAD_RIGHT
            RemoteKey.Ok -> android.view.KeyEvent.KEYCODE_DPAD_CENTER; RemoteKey.Back -> android.view.KeyEvent.KEYCODE_BACK; RemoteKey.Menu -> android.view.KeyEvent.KEYCODE_MENU; else -> return }
        val a = activity?.get() ?: return
        a.runOnUiThread { val at = android.os.SystemClock.uptimeMillis(); for (what in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) runCatching { a.dispatchKeyEvent(android.view.KeyEvent(at, at, what, code, 0)) } }
    }
    override fun nudgeVolume(by: Float): Float {
        val most = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()
        if (volume < 0 || kotlin.math.abs(volume - audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / most) > 1.5f / most) volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / most
        volume = (volume + by).coerceIn(0f, 1f)
        runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(volume * most), 0) }
        return volume
    }
    override fun brightness(level: Float?): Boolean {
        // The player closed while it floated: nothing to come back to.
        if (level == null && floatingNow) lightBefore = null
        val w = activity?.get()?.window ?: return false
        w.attributes = w.attributes.apply { screenBrightness = level?.coerceIn(.01f, 1f) ?: android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        return true
    }
    override fun keepAwake(on: Boolean) {
        val w = activity?.get()?.window ?: return
        if (on) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override val volumeKeys get() = !isTv
    override fun nudgeBrightness(by: Float): Float {
        val w = activity?.get()?.window ?: return 1f
        // From the system's level the first time (the window's own is unset until then), not from half.
        val now = w.attributes.screenBrightness.takeIf { it >= 0 }
            ?: runCatching { android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrNull()?.coerceIn(.01f, 1f) ?: .5f
        val next = (now + by).coerceIn(.01f, 1f)
        w.attributes = w.attributes.apply { screenBrightness = next }
        return next
    }

    private val browser = Browser(context, { activity?.get() }, lowMemory) { method, params ->
        runCatching { org.json.JSONObject(host.call(org.json.JSONObject().put("id", 0).put("method", method).put("params", params).toString())) }.getOrNull()
    }
    override val checks: List<Check> get() = browser.waiting
    override suspend fun openCheck(check: Check) = browser.show(check)
    override suspend fun visit(url: String, agent: String?) = browser.visit(url, agent)
    override fun passed(url: String, cookies: Map<String, String>, agent: String?) { engineScope.launch(Dispatchers.Main) { browser.passed(url, cookies, agent) } }
    // Chasm, which runs them, wants Android 8.1.
    override val runsAidoku get() = android.os.Build.VERSION.SDK_INT >= 27
    override fun aidokuWorld(keep: (Map<String, String>) -> Unit) = if (runsAidoku) javaAidokuWorld(scripts.world(), keep, scripts.clearance) else null
    override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = browser.run(o)
    override val dom: AidokuDom get() = JsoupDom
    override suspend fun hiddenPage(script: String, lists: Filters?) = browser.hiddenPage(script, lists)
    override suspend fun forgetSite(url: String) = kotlinx.coroutines.withContext(Dispatchers.Main) {
        val site = siteOf(url) ?: return@withContext
        val jar = android.webkit.CookieManager.getInstance()
        for (at in listOfNotNull(hostIn(url), site, "www.$site").distinct().map { "https://$it" }) jar.getCookie(at)?.split(';')?.forEach { c ->
            val n = c.substringBefore('=').trim(); jar.setCookie(at, "$n=; Max-Age=0; Path=/"); jar.setCookie(at, "$n=; Max-Age=0; Path=/; Domain=.$site")
        }
        jar.flush()
    }
    override val playsTube get() = !isTv
    override suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer? = kotlinx.coroutines.withContext(Dispatchers.Main) { activity?.get()?.let { a -> runCatching { AndroidTube(a, url, headers) }.getOrNull() } }
    override suspend fun siteView(url: String, popups: Boolean): SiteView? = kotlinx.coroutines.withContext(Dispatchers.Main) { activity?.get()?.let { a -> runCatching { AndroidSiteView(a, url, popups) }.getOrNull() } }
    override fun personWaits(on: Boolean) = browser.personWaits(on)
    override var onSettingsClosed: ((String) -> Unit)? = null
    private fun onEvent(event: String) {
        if (event.contains("\"uiClosed\"")) runCatching { org.json.JSONObject(event) }.getOrNull()?.let { o -> engineScope.launch(Dispatchers.Main) { onSettingsClosed?.invoke(o.optString("plugin")) } }
        // A list an extension added (a "mega repository" adds many): the store takes them up.
        if (event.contains("\"repositoryAdded\"")) runCatching { org.json.JSONObject(event) }.getOrNull()?.optString("url")?.takeIf { it.isNotBlank() }?.let { u -> engineScope.launch(Dispatchers.Main) { EngineEvents.onRepository?.invoke(u) } }
        // A link found while the rest are looked for: the list being chosen from fills.
        if (event.contains("\"linkFound\"")) { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(event) as? kotlinx.serialization.json.JsonObject }.getOrNull()?.let { o -> EngineEvents.onLink?.invoke(o) }; return }
        if (EngineEvents.OF_CHECKS.any { event.contains("\"$it\"") }) runCatching { Json.parseToJsonElement(event).jsonObject }.getOrNull()?.takeIf { (it["event"] as? JsonPrimitive)?.contentOrNull in EngineEvents.OF_CHECKS }?.let { EngineEvents.onCheck?.invoke(it) }
        if (!event.contains("\"webRequest\"")) return
        val o = runCatching { org.json.JSONObject(event) }.getOrNull() ?: return
        engineScope.launch { browser.event(o) }
    }

    override suspend fun engine(request: String) = host.call(request)
    override suspend fun extensionPrefs(): Map<String, Map<String, String>>? = runCatching {
        val o = Json.parseToJsonElement(host.call("""{"id":1,"method":"prefs","params":{}}""")).jsonObject["result"]!!.jsonObject
        o.mapValues { (_, m) -> m.jsonObject.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap() }
    }.getOrNull()
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean = runCatching {
        val call = buildJsonObject { put("id", 1); put("method", "setPrefs"); putJsonObject("params") { put("store", store); putJsonObject("values") { values.forEach { (k, v) -> put(k, v) } } } }
        (Json.parseToJsonElement(host.call(call.toString())).jsonObject["result"] as? JsonPrimitive)?.booleanOrNull == true
    }.getOrDefault(false)
    /** Android 8 and later: the manga host is made for those (see engine-manga). */
    override suspend fun manga(request: String): String? = com.streamlah.manga.boot.MangaRuntime.of(context)?.call(request)
    override val reads get() = !lite && com.streamlah.manga.boot.MangaRuntime.supported
    /** Streamlah TV: its build (androidApp's "tv") says so in the manifest. */
    override val lite: Boolean = runCatching { context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData?.getBoolean("streamlah.lite") == true }.getOrDefault(false)
    // ProfileVerifier reads Android's own profiles: compiled with the app's (an update of its own, Google Play), or only waiting for it.
    override suspend fun uncompiled(): Boolean = withContext(Dispatchers.IO) { runCatching {
        android.os.Build.VERSION.SDK_INT >= 28 && !profileRefused(context) && androidx.profileinstaller.ProfileVerifier.writeProfileVerification(context).let { s ->
            !s.isCompiledWithProfile && s.appApkHasEmbeddedProfile() && s.profileInstallResultCode in setOf(
                androidx.profileinstaller.ProfileVerifier.CompilationStatus.RESULT_CODE_NO_PROFILE_INSTALLED, androidx.profileinstaller.ProfileVerifier.CompilationStatus.RESULT_CODE_PROFILE_ENQUEUED_FOR_COMPILATION)
        }
    }.getOrDefault(false) }
    // Its own APK, as an update of its own goes (installUpdate): the profile made for this device, beside it.
    override fun compileHere() { runCatching { installUpdate(context, java.io.File(context.applicationInfo.sourceDir), profile = true, again = true) }.onFailure { android.util.Log.w("StreamLah", "compile: $it") } }
    private val saver by lazy { Saver(http) { url -> host.videoInterceptor(url) } }
    override val caster: Caster? by lazy { if (isTv) null else AndroidCaster(context, CastRelay { saver.clientFor(it) }) }
    override suspend fun keptSize(stream: Stream, most: Int, wants: (String, String) -> Boolean) = saver.size(stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), most, wants)
    override suspend fun listInside(stream: Stream) = saver.inside(stream.url, requestHeaders(stream.headers, emptyMap(), AGENT))
    override suspend fun pace(stream: Stream, most: Int, bytes: Long) = saver.pace(stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), most, bytes)
    override suspend fun streamHead(stream: Stream, most: Int) = saver.head(stream.url, requestHeaders(stream.headers, emptyMap(), AGENT), most)
    override suspend fun <T> readingAt(path: String, use: (ReadAt) -> T) = fileAt(path, use)
    override suspend fun fileHead(path: String, most: Int) = withContext(Dispatchers.IO) { runCatching { java.io.File(path).inputStream().use { s -> val b = ByteArray(most); var n = 0; while (n < most) { val k = s.read(b, n, most - n); if (k < 0) break; n += k }; b.copyOf(n) } }.getOrNull() }
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit) =
        saver.save(stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), java.io.File(dir), name, most, parts, wants, told).path
            // In the Download folder, other apps find it at once.
            // Not where a folder says to leave it out (a private space's).
            .also { if (seenRoot(it) != null && !unscanned(it)) runCatching { android.media.MediaScannerConnection.scanFile(context, arrayOf(it), null, null) } }
    private fun unscanned(path: String): Boolean { val root = seenRoot(path) ?: publicDownloads.path; return generateSequence(java.io.File(path).parentFile) { it.parentFile }.takeWhile { it.path.startsWith(root) }.any { java.io.File(it, ".nomedia").exists() } }
    override suspend fun saveText(text: Subtitle, of: Stream, path: String) = withContext(Dispatchers.IO) {
        // One the person chose on this device (pickSubtitle).
        if (text.url.startsWith("content:")) return@withContext runCatching {
            val b = context.contentResolver.openInputStream(Uri.parse(text.url))!!.use { i -> val o = java.io.ByteArrayOutputStream(); val part = ByteArray(65536); while (o.size() <= 8_000_000) { val n = i.read(part); if (n < 0) break; o.write(part, 0, n) }; o.toByteArray() }
            if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true }
        }.getOrDefault(false)
        // A source may keep its subtitles unreadable, and make them out as they come.
        val client = saver.clientFor(of.url)
        subtitleHeaders(text.headers, of.headers, emptyList()).any { h -> runCatching {
            client.newCall(Request.Builder().url(text.url).apply { requestHeaders(h, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (!r.isSuccessful) false else { val b = r.body.bytes(); if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true } } }
        }.getOrDefault(false) }
    }
    // Where other apps see what is kept: told it is gone, so a gallery doesn't keep showing it.
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.IO) {
        val f = java.io.File(dir); val seen = if (seenRoot(dir) != null && f.isDirectory) f.walkTopDown().filter { it.isFile }.map { it.path }.toList() else emptyList()
        f.deleteRecursively()
        if (seen.isNotEmpty()) runCatching { android.media.MediaScannerConnection.scanFile(context, seen.toTypedArray(), null, null) }
    } }
    override suspend fun joinSaved(path: String, name: String) = withContext(Dispatchers.IO) { joinKept(java.io.File(path).parentFile, name)?.path }
    override suspend fun filesIn(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles().orEmpty().filter { it.isFile }.map { it.path } }
    override suspend fun filesUnder(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).let { root -> root.walkTopDown().maxDepth(6).onFail { _, _ -> }.filter { it.isFile }.map { FoundFile(it.path, it.length(), it.lastModified()) }.toList() } }
    // In the Download folder, other apps told: of the new place, and that the old is gone. A folder moves whole (into the folder of its kind:
    // Downloads.tidy), each file in it told so.
    override suspend fun moveFile(from: String, to: String) = withContext(Dispatchers.IO) {
        val f = java.io.File(from); val t = java.io.File(to)
        val inside = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.map { it.path.removePrefix(f.path) }.toList() else listOf("")
        if (!t.exists()) t.parentFile?.mkdirs()
        (!t.exists() && f.renameTo(t)).also { moved -> if (moved && seenRoot(to) != null && inside.isNotEmpty()) runCatching { android.media.MediaScannerConnection.scanFile(context, (inside.map { from + it } + if (unscanned(to + inside[0])) emptyList() else inside.map { to + it }).toTypedArray(), null, null) } }
    }
    override suspend fun copyTree(from: String, to: String, told: (Long) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val src = java.io.File(from); val dst = java.io.File(to)
        if (!src.isDirectory || dst.exists()) return@withContext false
        var copied = 0L; val buf = ByteArray(1 shl 20)
        val ok = runCatching {
            for (f in src.walkTopDown()) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val t = java.io.File(dst, f.relativeTo(src).path)
                if (f.isDirectory) { t.mkdirs(); continue }
                f.inputStream().use { i -> t.outputStream().use { o -> while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); copied += n; told(copied) } } }
                if (t.length() != f.length()) error("short")
                // Its time says a manga page's place, where its name doesn't (foundIn).
                t.setLastModified(f.lastModified())
            }
            true
        }.getOrElse { e -> dst.deleteRecursively(); if (e is kotlinx.coroutines.CancellationException) throw e; false }
        // Other apps told of the new files (and, by the caller's deleting, of the old ones gone).
        if (ok && seenRoot(to + "/") != null && !unscanned("$to/x")) runCatching { android.media.MediaScannerConnection.scanFile(context, dst.walkTopDown().filter { it.isFile }.map { it.path }.toList().toTypedArray(), null, null) }
        ok
    }
    /** A download as other apps may read it (content://, lent while they do); null where it can't be (a memory card's, an HLS list). */
    private fun lendable(path: String): Uri? = java.io.File(path).takeIf { it.isFile && !it.name.endsWith(".m3u8") }?.let { f -> runCatching { androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f) }.getOrNull() }
    override fun opensElsewhere(path: String) = lendable(path) != null
    override fun openElsewhere(path: String, name: String) = runCatching {
        val uri = lendable(path) ?: return@runCatching false
        val ext = path.substringAfterLast('.', "").lowercase()
        fun view(kind: String) = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, kind).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION).also { it.clipData = android.content.ClipData.newRawUri(name, uri) }
        fun others(kind: String) = context.packageManager.queryIntentActivities(view(kind), 0).count { it.activityInfo.packageName != context.packageName }
        // Comic apps each know a chapter's file by another of its names: the one most here take, else as a zip.
        val kind = if (ext == "cbz") listOf("application/vnd.comicbook+zip", "application/x-cbz").maxByOrNull(::others)!!.takeIf { others(it) > 0 } ?: "application/zip"
            else android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: if (ext == "epub") "application/epub+zip" else if (ext in setOf("mkv", "ts", "m2ts")) "video/*" else "*/*"
        val view = view(kind)
        val apps = context.packageManager.queryIntentActivities(view, 0)
        if (apps.none { it.activityInfo.packageName != context.packageName }) return@runCatching false
        // Not this app itself, which opens videos too.
        val mine = apps.filter { it.activityInfo.packageName == context.packageName }.map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
        val chooser = android.content.Intent.createChooser(view, tr("Open in another app")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (mine.isNotEmpty()) chooser.putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, mine.toTypedArray())
        context.startActivity(chooser); true
    }.getOrDefault(false)
    // Only the Download folder and the person's own, which a file manager can open: the app's own folders (This device, a card) are its alone.
    override fun showsWhere(path: String) = !isTv && android.os.Build.VERSION.SDK_INT >= 26 && seenRoot(path) != null && java.io.File(path).exists()
    // The folder as the system's file manager shows it (Files): opened at it, where the file manager takes that.
    override fun showWhere(path: String) = runCatching {
        val f = java.io.File(path).let { if (it.isDirectory) it else it.parentFile!! }
        val root = android.os.Environment.getExternalStorageDirectory().path
        if (!f.path.startsWith("$root/")) return@runCatching false
        val doc = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + f.path.removePrefix("$root/"))
        val asks = listOf(
            android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(doc, android.provider.DocumentsContract.Document.MIME_TYPE_DIR),
            android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(doc, "resource/folder"),
        // No grant: the folder is the file manager's to give, not this app's (a grant of what it hasn't is refused).
        ).map { it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
        // Tried in turn: which apps take a folder can't be asked of Android 11 and later without seeing every app.
        asks.any { runCatching { context.startActivity(it) }.isSuccess }
    }.getOrDefault(false)
    override suspend fun deleteIfEmpty(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).let { if (it.isDirectory && it.list().isNullOrEmpty()) it.delete() } } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles()?.sumOf { it.length() } ?: 0L }
    override fun fileThere(path: String) = java.io.File(path).let { it.isFile && it.length() > 0 }
    override suspend fun fileOpens(path: String) = withContext(Dispatchers.IO) { runCatching { java.io.File(path).inputStream().use { it.read() >= 0 } }.getOrDefault(false) }
    // Unread where the app may not read it (the Download folder before Android 10, unasked): as not there, so nothing is taken from the list for it.
    override fun folderThere(path: String) = java.io.File(path).let { it.isDirectory && it.canRead() }
    // Told by the nearest folder that is there: the Download folder's may not be, before it is written to.
    override fun freeBytes(path: String) = runCatching { generateSequence(java.io.File(path)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: -1L }.getOrDefault(-1L)
    override val memoryBytes: Long get() = runCatching { ActivityManager.MemoryInfo().also((context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)::getMemoryInfo).totalMem }.getOrDefault(0L)
    // Over a mirror where one is set for trying (testMirror): each file still checked by its SHA-256.
    override suspend fun fetchTo(url: String, path: String, total: Long, told: (Long) -> Boolean) = fetchResuming(http, testMirror?.let { "$it/${url.substringAfterLast('/')}" } ?: url, path, total, told)
    override suspend fun sha256Of(path: String) = sha256File(path)
    // llama.cpp's server, its pack downloaded with the first model (AndroidLlama.kt), in a process of its own: 64-bit only.
    override val deviceAi: DeviceAi? by lazy { if (LlamaPack.runs) AndroidLlama(context, http, scope) else null }
    /** The Download folder everyone sees (where a file manager opens), and ours in it. */
    private val publicDownloads by lazy { java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "StreamLah") }
    override fun places(): List<KeepPlace> = (runCatching { context.getExternalFilesDirs("downloads").filterNotNull().filter { android.os.Environment.getExternalStorageState(it) == android.os.Environment.MEDIA_MOUNTED } }.getOrDefault(emptyList())
        .mapIndexed { i, f -> KeepPlace(f.path, if (i == 0) tr("This device") else runCatching { (context.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager).getStorageVolume(f)?.getDescription(context) }.getOrNull() ?: tr("Card or drive")) }
        .ifEmpty { listOf(KeepPlace(java.io.File(context.filesDir, "downloads").path, tr("This device"))) } +
        // Where other apps and a computer find them, and they stay when the app goes.
        listOfNotNull(runCatching { KeepPlace(publicDownloads.path, publicDownloads.parentFile!!.name + "/" + publicDownloads.name, shared = true) }.getOrNull()?.takeIf { android.os.Environment.getExternalStorageState() == android.os.Environment.MEDIA_MOUNTED })).let { all ->
        // Folders of the person's own (Choose another folder), where the app may write in them now: a card's too.
        all.withChosen(chosen().filter { p -> java.io.File(p).let { it.isDirectory && it.canWrite() } }) }
    /** The folders of the person's own that were chosen, the last first. */
    private val chosenFile get() = java.io.File(context.filesDir, "folders.txt")
    private fun chosen() = runCatching { chosenFile.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
    /** Where other apps see what is kept: the Download folder's, and the person's own folders. */
    private fun seenRoot(path: String): String? = (listOf(publicDownloads.path) + chosen()).firstOrNull { path.startsWith("$it/") }
    // A folder of the person's own, on a phone: Android 11 and later let the app write anywhere only with All files access (asked first);
    // before that, with leave to write to storage. Then Android's own folder picker, its choice made a path the downloads use as they are.
    override val choosesFolder get() = !isTv && runCatching { android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE).resolveActivity(context.packageManager) != null }.getOrDefault(false)
    override val folderAccess get() = if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    override fun pickFolder(onPicked: (KeepPlace?) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        fun tree() {
            var launcher: androidx.activity.result.ActivityResultLauncher<Uri?>? = null
            launcher = a.chooser("folder${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
                launcher?.unregister()
                if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                    val f = folderOf(uri)
                    val ok = f != null && runCatching { f.mkdirs(); java.io.File(f, ".streamlah-${System.nanoTime()}").let { t -> t.writeText("x"); t.delete() } }.getOrDefault(false) &&
                        runCatching { chosenFile.writeText((listOf(f!!.path) + chosen().filter { it != f.path }).take(4).joinToString("\n")) }.isSuccess
                    withContext(Dispatchers.Main) { onPicked(if (ok) places().firstOrNull { it.at(f!!.path) } else null) }
                }
            }
            launcher.launch(null)
        }
        if (folderAccess) tree()
        else if (android.os.Build.VERSION.SDK_INT >= 30) {
            // Its page of Android's settings (All files access), come back from: the folder picker, if it was given.
            var launcher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
            launcher = a.chooser("access${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
                launcher?.unregister()
                if (folderAccess) tree() else onPicked(null)
            }
            val own = android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName))
            launcher.launch(if (own.resolveActivity(context.packageManager) != null) own else android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        } else {
            var launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
            launcher = a.chooser("write${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { yes ->
                launcher?.unregister()
                if (yes) tree() else onPicked(null)
            }
            launcher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }.isSuccess
    /** The folder Android's picker chose, as a path: on this device's storage ("primary:Movies/Anime") or a card's ("1A2B-3C4D:Anime"); null for another provider's. */
    private fun folderOf(tree: Uri): java.io.File? = runCatching {
        if (tree.authority != "com.android.externalstorage.documents") return null
        val id = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val volume = id.substringBefore(':'); val inside = id.substringAfter(':', "")
        val root = if (volume.equals("primary", true)) android.os.Environment.getExternalStorageDirectory() else {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager
            sm.storageVolumes.firstOrNull { it.uuid.equals(volume, true) }?.let { v -> if (android.os.Build.VERSION.SDK_INT >= 30) v.directory else null } ?: java.io.File("/storage/$volume")
        }
        if (inside.isEmpty()) root else java.io.File(root, inside)
    }.getOrNull()
    // Android 11 and later let an app write in the Download folder unasked; before that, it is asked for.
    override fun mayKeep(place: KeepPlace) {
        if (!place.shared || android.os.Build.VERSION.SDK_INT >= 30) return
        val a = activity?.get() ?: return
        if (a.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 72)
    }
    // Downloads go to the Download folder unless another place was chosen: a file manager and a computer find them there, and they stay when the app goes.
    // Before Android 11 only once writing there is allowed; until then, this device as before.
    override fun homePlace() = places().let { all -> all.firstOrNull { it.shared && (android.os.Build.VERSION.SDK_INT >= 30 || context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) } ?: all.firstOrNull() }
    override fun busy(what: String?, part: Float) = SaveService.tell(context, what, part)
    override fun busyPause(pause: (() -> Unit)?) { SaveService.pause = pause }
    // Notifications of what is new (NewJob.kt): not on a TV, which shows none.
    override val hasNotifications get() = !isTv
    override val notifies get() = !isTv && AndroidNotes.allowed(context)
    override val checksClosed get() = !isTv
    override fun notify(id: Int, heading: String, text: String, open: String?) = !isTv && AndroidNotes.show(context, id, heading, text, open)
    override fun showWidgets(shelf: WidgetShelf) { if (!isTv) HomeWidgets.keep(context, shelf) }
    override val hasHomeRows by lazy { isTv && TvHome.there(context) }
    override fun showHomeRows(shelf: TvShelf) { if (hasHomeRows) TvHome.keep(context, shelf) { activity?.get() } }
    override fun checkClosed(hours: Int) { if (!isTv) NewJob.every(context, hours) }
    /** Android 13 and on asks; the answer is waited for a while (no word comes back from its question but the permission itself). */
    override suspend fun allowNotifications(): Boolean {
        if (isTv) return false
        if (android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return AndroidNotes.allowed(context)
        val a = activity?.get() ?: return false
        a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
        repeat(60) { kotlinx.coroutines.delay(500); if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return AndroidNotes.allowed(context) }
        return false
    }
    /** What lets it see videos of its own from before it was installed again: Android 13 and on, videos alone. */
    private val seesVideos get() = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_VIDEO else if (android.os.Build.VERSION.SDK_INT >= 30) android.Manifest.permission.READ_EXTERNAL_STORAGE else android.Manifest.permission.WRITE_EXTERNAL_STORAGE
    override val deviceFiles: DeviceFiles? by lazy { AndroidVideos(context, { activity?.get() as? androidx.activity.ComponentActivity }, { asksToFind }, ::mayFind) { android.os.Build.VERSION.SDK_INT >= 30 && folderAccess } }
    private val seesSongs get() = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
    override val songFiles: SongFiles? by lazy { AndroidSongs(context, { activity?.get() as? androidx.activity.ComponentActivity }, { seesSongs }) }
    // All files access, given for a folder of the person's own ([folderAccess]), shows them too.
    override val asksToFind get() = !folderAccess && context.checkSelfPermission(seesVideos) != PackageManager.PERMISSION_GRANTED
    override suspend fun mayFind(): Boolean {
        if (!asksToFind) return true
        val a = activity?.get() as? androidx.activity.ComponentActivity ?: return false
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        // Its answer comes back as it is given, a refusal too.
        val asked = a.activityResultRegistry.register("find-downloads", androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { answer.complete(it) }
        return try { asked.launch(seesVideos); kotlinx.coroutines.withTimeoutOrNull(120_000) { answer.await() } ?: false } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { false } finally { asked.unregister() }
    }
    override suspend fun askToDelete(paths: List<String>) {
        if (android.os.Build.VERSION.SDK_INT < 30 || folderAccess) return
        // Its own question takes media by their number in the system's list, which it tells only of what this app may see.
        val uris = withContext(Dispatchers.IO) { paths.take(2000).mapNotNull(::mediaAt) }.ifEmpty { return }
        val a = activity?.get() as? androidx.activity.ComponentActivity ?: return
        val answer = kotlinx.coroutines.CompletableDeferred<Unit>()
        val asked = a.activityResultRegistry.register("delete-downloads${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { answer.complete(Unit) }
        try {
            asked.launch(androidx.activity.result.IntentSenderRequest.Builder(android.provider.MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender).build())
            kotlinx.coroutines.withTimeoutOrNull(120_000) { answer.await() }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { note("ask to delete: ${t.message}") } finally { asked.unregister() }
    }
    /** The video, sound or picture at [path] as the system lists it; null where it doesn't, or isn't one. */
    private fun mediaAt(path: String): Uri? = runCatching {
        val files = android.provider.MediaStore.Files.getContentUri("external"); val kind = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE
        // Listed by its real place, where /sdcard is another name for it.
        val real = runCatching { java.io.File(path).canonicalPath }.getOrDefault(path)
        context.contentResolver.query(files, arrayOf(android.provider.BaseColumns._ID, kind), "_data IN (?, ?)", arrayOf(path, real), null)?.use { c ->
            if (!c.moveToFirst()) null else when (c.getInt(1)) {
                android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                else -> null
            }?.let { android.content.ContentUris.withAppendedId(it, c.getLong(0)) }
        }
    }.getOrNull()
    override fun mayNotify() {
        val a = activity?.get() ?: return
        if (!isTv && android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
    }
    override suspend fun clockOff(url: String) = withContext(Dispatchers.IO) {
        runCatching { orMirror(url, mirror) { u -> http.newBuilder().cache(null).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(u).head().build()).execute().use { r -> r.headers.getDate("Date")?.let { now() - it.time } } } }.getOrNull()
    }
    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) {
        val patience = currentCoroutineContext()[Patience]
        orMirror(url, mirror) { u -> if (patience != null) fetchPatiently(http, u, patience.ms) else http.newCall(Request.Builder().url(u).build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() } }
    }
    override suspend fun follow(url: String) = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
        var at = url
        // Step by step, so a step that leads to GitHub can go by its mirror; the address stays GitHub's.
        repeat(8) {
            // Short-link sites leave what isn't a browser waiting.
            val (done, text) = orMirror(at, mirror) { u ->
                client.newCall(Request.Builder().url(u).header("User-Agent", AGENT).build()).execute().use { r ->
                    if (!r.isRedirect) { if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); true to r.body.string() }
                    else false to (r.header("Location")?.let { r.request.url.resolve(it) }?.toString() ?: throw IOException("HTTP ${r.code}"))
                }
            }
            if (done) return@withContext at to text
            at = text
        }
        throw IOException("HTTP 310")
    }
    override suspend fun download(url: String, name: String) = withContext(Dispatchers.IO) {
        val out = File(File(context.filesDir, "plugins").apply { mkdirs() }, name)
        out.delete()
        orMirror(url, mirror) { u -> http.newCall(Request.Builder().url(u).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); out.outputStream().use { r.body.byteStream().copyTo(it) } } }
        out.path
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { File(path).delete() } }
    override fun pagePath(name: String) = pageIn(File(context.cacheDir, "manga-pages"), name)
    override suspend fun writeBytes(path: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(path); f.parentFile?.mkdirs(); val t = File("$path.tmp"); t.writeBytes(bytes); if (!t.renameTo(f)) { t.delete(); throw IOException("Not written") } }
    override val pluginDir: String get() = File(context.filesDir, "plugins").path
    override fun dataPath(name: String): String = File(context.filesDir, name).path
    override suspend fun read(name: String) = withContext(Dispatchers.IO) { File(context.filesDir, name).takeIf { it.exists() }?.readText() }
    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        val to = File(context.filesDir, name)
        oneWriter(to) {
            val tmp = File(context.filesDir, "$name.tmp"); tmp.parentFile?.mkdirs()
            if (goesThrough(name)) tmp.writeThrough(text) else tmp.writeText(text)
            if (!tmp.renameTo(to)) android.util.Log.w("StreamLah", "Not saved: $name")
        }
    }
    override suspend fun <T> readLines(name: String, take: (Sequence<String>) -> T): T? = withContext(Dispatchers.IO) { linesOf(File(context.filesDir, name), take) }
    override suspend fun writeLines(name: String, lines: Sequence<String>) = withContext(Dispatchers.IO) {
        val to = File(context.filesDir, name)
        oneWriter(to) {
            val tmp = File(context.filesDir, "$name.tmp"); tmp.parentFile?.mkdirs()
            tmp.writeLines(lines, goesThrough(name))
            if (!tmp.renameTo(to)) android.util.Log.w("StreamLah", "Not saved: $name")
        }
    }
    override suspend fun <T> writeJson(name: String, json: kotlinx.serialization.json.Json, of: kotlinx.serialization.KSerializer<T>, what: T) = withContext(Dispatchers.IO) {
        val to = File(context.filesDir, name)
        oneWriter(to) {
            val tmp = File(context.filesDir, "$name.tmp"); tmp.parentFile?.mkdirs()
            tmp.writeJson(json, of, what, goesThrough(name))
            if (!tmp.renameTo(to)) android.util.Log.w("StreamLah", "Not saved: $name")
        }
    }
    override fun now() = System.currentTimeMillis()
    // The icon: a launcher entry (activity-alias) each, Classic's named as the screen was (.AppActivity), so a home screen's icon from
    // before the change still opens it. Switched as the app is left ([iconOnLeaving]): switching while it is in front can close it.
    override val iconChoice get() = !isTv
    @Volatile private var iconWanted: String? = null
    override fun showIcon(icon: String) { if (!isTv) iconWanted = icon }
    /** Called as the screen is left: the launcher entry of the icon wanted on, the others off. */
    fun iconOnLeaving() {
        val want = iconWanted ?: return
        val pm = context.packageManager
        val entries = mapOf("classic" to "com.streamlah.app.AppActivity") + AppIcon.entries.filter { it != AppIcon.Classic }.associate { it.id to "com.streamlah.app.Icon" + it.name }
        val on = entries[want] ?: entries.getValue("classic")
        runCatching {
            // The one wanted first, so there is never a moment with none.
            for ((_, cls) in entries.entries.sortedBy { it.value != on }) {
                val c = android.content.ComponentName(context, cls)
                val state = if (cls == on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                val now = pm.getComponentEnabledSetting(c)
                val shown = now == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || (now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && cls.endsWith(".AppActivity"))
                if (shown != (cls == on)) pm.setComponentEnabledSetting(c, state, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { android.util.Log.w("StreamLah", "App icon: $it") }
    }
    override fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    override fun todayAt() = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", java.util.Locale.US).format(java.util.Date())
    override val language: String get() = java.util.Locale.getDefault().toLanguageTag()
    override val hour12 get() = !android.text.format.DateFormat.is24HourFormat(context)
    override val voice: Voice by lazy { OnlineVoice(AndroidVoice(context), AndroidSound(), java.io.File(context.cacheDir, "voice")) { java.util.Locale.getDefault().toLanguageTag() } }
    override val hour get() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    private var tilting: android.hardware.SensorEventListener? = null
    override fun tilt(on: ((Float, Float) -> Unit)?) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager ?: return
        tilting?.let { sensors.unregisterListener(it) }; tilting = null
        if (on == null || isTv) return
        val gravity = sensors.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) ?: return
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) { on((-e.values[0] / 9.81f).coerceIn(-1f, 1f), (e.values[2] / 9.81f).coerceIn(-1f, 1f)) }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        tilting = l; sensors.registerListener(l, gravity, android.hardware.SensorManager.SENSOR_DELAY_GAME)
    }
    /** A TV's as loud as its system's own clicks, silent where those are off; a phone's (its remote's keys) was asked for here, whatever the system's touch sounds are. */
    override fun click() { if (isTv) audio.playSoundEffect(android.media.AudioManager.FX_KEY_CLICK) else audio.playSoundEffect(android.media.AudioManager.FX_KEY_CLICK, .5f) }
    override val battery: Int? get() = (context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
    override val batteryChanges = kotlinx.coroutines.flow.callbackFlow {
        val told = object : android.content.BroadcastReceiver() { override fun onReceive(c: Context, i: android.content.Intent) { trySend(Unit) } }
        androidx.core.content.ContextCompat.registerReceiver(context, told, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(told) }
    }
    /** Closed, as Back closes any other app: the next start begins at Home, not where it was left. */
    override fun leave() { activity?.get()?.finish() }
    override val updatesFrom: String? get() = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.streamlah.updates") as String }.getOrNull()?.ifEmpty { null }
    /** This device's own chip family: a 32-bit TV takes the 32-bit one. Streamlah TV takes its own ([updateApk]), a phone's app its own. */
    override fun updateFile(names: List<String>): String? = updateApk(names, android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a"), lite)
    override val updateAsks get() = true
    /**
     * Android's own installer puts it in place, asking the person as it always does. Its download shows in the
     * notifications too, for the app to be left meanwhile; one already down whole (its question closed) isn't fetched again.
     * What the installed APK has of it is taken from there, and one that stopped goes on from where it was ([UpdateFetch]).
     */
    override suspend fun update(r: Release, told: (Long, Long) -> Unit, ready: () -> Unit): String? = withContext(Dispatchers.IO) {
        // Not in the cache: Android and phones' cleaners empty it when they like, as one did between the download and the install (ENOENT).
        File(context.cacheDir, "update.apk").delete(); File(context.cacheDir, "update.from").delete()
        val apk = updateApk(context); val from = File(apk.parentFile, "update.from")
        val url = r.url
        if (!(apk.isFile && from.isFile && from.readText() == url)) {
            from.delete(); apk.delete()
            val bar = UpdateBar(context)
            try {
                val part = updatePart(context)
                // The file, then Android's copy of it while it installs: room for both, and some over. What came before counts.
                val room = apk.parentFile!!.usableSpace + part.length(); val short = r.size * 2 + 50L * 1024 * 1024 - room
                if (r.size > 0 && short > 0) return@withContext tr("There isn't room for the update. Free {1} MB and try again", (short + 1024 * 1024 - 1) / (1024 * 1024))
                // In pieces it is put together beside them: whole where there is no room for that.
                val have = InstalledApk(File(context.applicationInfo.sourceDir)).takeIf { r.size * 3 + 50L * 1024 * 1024 < room }
                UpdateFetch(http, r, part, "StreamLah/$version").get(have, apk) { got, total -> told(got, total); bar.at(got, total) }
            } catch (t: Throwable) { apk.delete(); throw t } finally { bar.done() }
            from.writeText(url.orEmpty())
        } else told(apk.length(), apk.length())
        if (!apk.isFile) { from.delete(); return@withContext tr("The update was taken away before it could be installed. Try again") }
        ready()
        try { install(apk) } catch (e: IOException) { android.util.Log.w("StreamLah", "update: $e"); return@withContext tr("Android couldn't start installing the update. Try again") }
        null
    }
    override suspend fun updateTakes(r: Release): Long? = withContext(Dispatchers.IO) { UpdateFetch(http, r, updatePart(context), "StreamLah/$version").size(InstalledApk(File(context.applicationInfo.sourceDir))) }
    private fun install(apk: File) = installUpdate(context, apk, profile = true)
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = SystemBack(enabled, onBack)
    @Composable override fun goBack(): (() -> Unit)? { val d = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return null; return { d.onBackPressed() } }
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player {
        val c = LocalContext.current; val second = LocalStore.current.prefs.secondPlayer; val behind = LocalStore.current.prefs.keepBehind
        return remember { TwoPlayers(c, { ExoVideo(c, http, if (bufferMb > 0) bufferMb.coerceAtMost(buffers.lastOrNull() ?: 16) else usualAhead(lowMemory, Runtime.getRuntime().maxMemory() / 1_048_576, behind), bufferMb > 0, software, host::videoInterceptor, behind, cache = videoCache, tv = isTv, small = lowMemory && bufferMb <= 0) }, { mpvVideo(bufferMb, software)?.apply { behindSecs = behind } }, second) }
    }
    /**
     * mpv, where its pack is here: every stream it plays (and its subtitles) fetched by the app itself and handed on from this device
     * ([handOn]), as ExoPlayer's are: through secure DNS, a proxy, a source's own changes to its requests, IPv4 first. FFmpeg
     * would ask by itself, past all of them.
     */
    private fun mpvVideo(bufferMb: Int, software: Boolean): MpvVideo? {
        mpvFonts(context)
        val core = AndroidMpv.make(context) ?: return null
        val cache = File(context.cacheDir, "mpv")
        return MpvVideo(AndroidMpvHost({ saver.clientFor(it) }, cache, AGENT), core, if (bufferMb > 0) bufferMb else if (lowMemory) 32 else 0, software,
            relay = { url, headers, _, _ -> if (url.startsWith("http")) handOn.video(url, headers) else null }, ownFiles = OwnMpvNow.ready).also { it.keeps = mpvKeep }
    }
    override val videoCache: VideoCache by lazy { VideoCache(KeptVideo.of(context), scope, Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis) }
    /** The same cache as mpv is given it, asking servers as [handOn] does. */
    private val mpvKeep: VideoKeep by lazy {
        val cookies = StreamCookies(); val ask = { url: String -> saver.clientFor(url).newBuilder().addNetworkInterceptor(cookies).build() }
        SocketKeep(videoCache, KeptVideo.of(context), KeptVideo.run, AndroidMpvHost(ask, File(context.cacheDir, "mpv"), AGENT), asApp = true, client = ask)
    }
    override val secondPlayer: SecondPlayer = object : SecondPlayer {
        override val firstName = "ExoPlayer"
        override val name = "mpv"
        private var have by mutableStateOf(MpvPack.here(context))
        override val here: Boolean get() = have
        override var downloading by mutableStateOf<Float?>(null); private set
        override val megabytes: Int get() = ((MpvPack.size + 999_999) / 1_000_000).toInt()
        private val scope = MainScope()
        override fun download(done: (String?) -> Unit) {
            if (have) return done(null)
            if (downloading != null) return
            downloading = 0f
            scope.launch {
                val said = try { MpvPack.download(context, http) { n, all -> scope.launch { downloading = if (all > 0) n.toFloat() / all else 0f } } } catch (e: CancellationException) { throw e } catch (t: Throwable) { tr("mpv didn't download. Try again") }
                have = MpvPack.here(context); downloading = null
                done(said)
            }
        }
        override fun remove() { if (downloading == null) { MpvPack.remove(context); have = false } }
        override fun plays(p: Player) = (p as? TwoPlayers)?.isMpv == true
        override fun swap(p: Player) = (p as? TwoPlayers)?.swap() == true
    }
    @Composable override fun rememberPreview(): Player? { val c = LocalContext.current; return remember { ExoVideo(c, http, 16, false, false, host::videoInterceptor, preview = true, tv = isTv) } }

    @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) {
        when (val p = (player as? TwoPlayers)?.now ?: player) {
            is MpvVideo -> MpvSurface(p, modifier, zoom)
            is ExoVideo -> ExoPicture(p, modifier, zoom)
            else -> Unit
        }
    }

    @OptIn(UnstableApi::class)
    @Composable private fun ExoPicture(player: ExoVideo, modifier: Modifier, zoom: Zoom) {
        val exo = player.exo
        // A page's quiet one draws as the page does, so that it fades in under a picture (a SurfaceView is a black hole until its first frame).
        if (player.preview) { AndroidView({ c -> android.view.TextureView(c) }, modifier, onRelease = { exo.clearVideoTextureView(it) }) { v -> exo.setVideoTextureView(v) }; return }
        val p = player.looks
        // A font file's letters, read off the main thread; plain ones until then. Bold from its own file where it has one, else made bold.
        val file = player.font?.let { if (p.bold) it.bold else it.regular }
        val own by androidx.compose.runtime.produceState<android.graphics.Typeface?>(null, file) { value = file?.let { withContext(Dispatchers.IO) { runCatching { android.graphics.Typeface.createFromFile(it) }.getOrNull() } } }
        // A surface the processor drew on is no chip's any more: a new one then ([ExoVideo.canvas]).
        key(player.canvas) { AndroidView({ c -> PlayerView(c).apply { useController = false; isFocusable = false; keepScreenOn = true
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { surfaceShape(v as PlayerView, player) } }
            subtitlesOnScreen(this)
        } }, modifier, onRelease = { it.player = null; if (player.view === it.videoSurfaceView) player.view = null }) { v ->
            v.player = exo
            player.view = v.videoSurfaceView
            surfaceShape(v, player)
            // The effects' way tells the picture's box no size of the video's own (Fit and Fill the screen take their shape from it): it is given the format's.
            val boxShape = player.videoShape.takeIf { player.graphed && it > 0f }; player.ratio
            if (boxShape != null) v.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)?.setAspectRatio(boxShape)
            val fit = fitHere(p.fit, player.ratio, if (v.height > 0) v.width.toFloat() / v.height else 0f)
            v.resizeMode = when { fit == Fit.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; fit.stretches -> AspectRatioFrameLayout.RESIZE_MODE_FILL; else -> AspectRatioFrameLayout.RESIZE_MODE_FIT }
            // Made larger by hand: the picture's own surface, its middle the screen's (the subtitles stay as they are).
            v.videoSurfaceView?.apply { scaleX = zoom.scale; scaleY = zoom.scale; translationX = zoom.x * v.width; translationY = zoom.y * v.height }
            v.subtitleView?.apply {
                alpha = if (player.linesHidden) 0f else 1f
                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * p.size / 100f)
                setBottomPaddingFraction(p.raise / 100f)
                setApplyEmbeddedFontSizes(false)
                val letters = own?.takeIf { player.font != null } ?: when (p.font) { Letters.Serif -> android.graphics.Typeface.SERIF; Letters.Mono -> android.graphics.Typeface.MONOSPACE; else -> android.graphics.Typeface.SANS_SERIF }
                val madeBold = p.bold && (own == null || player.font == null || player.font?.bold == player.font?.regular)
                setStyle(CaptionStyleCompat(
                    p.textArgb, p.boxArgb, 0,
                    when (p.edge) { Edge.None -> CaptionStyleCompat.EDGE_TYPE_NONE; Edge.Outline -> CaptionStyleCompat.EDGE_TYPE_OUTLINE; Edge.Shadow -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW },
                    p.edgeArgb, android.graphics.Typeface.create(letters, if (madeBold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL),
                ))
                outlineWidth(this, 2f * resources.displayMetrics.density * p.outline / 100)
                subtitleSides(this, p.subtitles.width)
            }
        } }
    }
}

/** What is on a video's surface of [w] by [h], copied small by the graphics chip ([copy], PixelCopy: Android 7 and later) and read ([Player.glance]). */
internal suspend fun glanceAt(w: Int, h: Int, copy: (android.graphics.Bitmap, android.view.PixelCopy.OnPixelCopyFinishedListener, android.os.Handler) -> Unit): IntArray? {
    if (android.os.Build.VERSION.SDK_INT < 24 || w <= 0 || h <= 0) return null
    val b = android.graphics.Bitmap.createBitmap(GLANCE_W * 4, GLANCE_H * 4, android.graphics.Bitmap.Config.ARGB_8888)
    // Not recycled where it wasn't waited for: the copy may still be writing it.
    val ok = withTimeoutOrNull(1000) { kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { c ->
        runCatching { copy(b, { r -> if (c.isActive) c.resumeWith(Result.success(r == android.view.PixelCopy.SUCCESS)) }, android.os.Handler(android.os.Looper.getMainLooper())) }.onFailure { if (c.isActive) c.resumeWith(Result.success(false)) }
    } } == true
    return if (!ok) null else withContext(Dispatchers.Default) { glanceOf(b.asImageBitmap()).also { b.recycle() } }
}

/** Each SubtitleView's [SidesKept], so it is given one only. */
private val sidesKept = java.util.WeakHashMap<SubtitleView, SidesKept>()
/** Subtitles' lines kept to [width] hundredths of the screen across, in its middle ([SubtitleLook.width]): the SubtitleView's sides padded, again as its width changes. */
private fun subtitleSides(v: SubtitleView, width: Int) {
    val kept = sidesKept.getOrPut(v) { SidesKept(width).also { v.addOnLayoutChangeListener(it) } }
    kept.width = width; kept.pad(v)
}
private class SidesKept(var width: Int) : android.view.View.OnLayoutChangeListener {
    fun pad(v: android.view.View) {
        val side = v.width * (100 - width.coerceIn(40, 100)) / 200
        if (v.paddingLeft != side || v.paddingRight != side) v.post { v.setPadding(side, v.paddingTop, side, v.paddingBottom) }
    }
    override fun onLayoutChange(v: android.view.View, l: Int, t: Int, r: Int, b: Int, wasL: Int, wasT: Int, wasR: Int, wasB: Int) { if (r - l != wasR - wasL) pad(v) }
}

/**
 * The video effects' way ([ExoVideo.graphed]) fits each frame into its surface after the effects, keeping the video's shape, so that
 * Stretch, a shape of its own (16:9, 4:3…) and Fill the screen came out as Fit, as Fallingsky found on Discord, even with the look
 * since taken off. Its surface is given the video's shape (no larger than the picture's box), which the screen then stretches or
 * fills the box with, as it does a video going straight to the screen. Back to the box's own size when the effects' way is left.
 */
@OptIn(UnstableApi::class)
private fun surfaceShape(v: PlayerView, player: ExoVideo) {
    val holder = (v.videoSurfaceView as? android.view.SurfaceView)?.holder ?: return
    val w = v.width; val h = v.height; val r = player.videoShape
    val fixed = player.surfaceFixed
    if (!player.graphed || w <= 0 || h <= 0 || r <= 0f) { if (fixed != null) { player.surfaceFixed = null; holder.setSizeFromLayout() }; return }
    val (fw, fh) = if (r >= w.toFloat() / h) w to kotlin.math.round(w / r).toInt() else kotlin.math.round(h * r).toInt() to h
    val want = fw.coerceAtLeast(2).toLong() shl 32 or fh.coerceAtLeast(2).toLong()
    if (want != fixed) { player.surfaceFixed = want; holder.setFixedSize((want shr 32).toInt(), want.toInt()) }
}

/**
 * Media3 puts the subtitles inside the picture's box, so with Fill the screen (a box larger than the screen) they grew with it
 * and their lower lines went off the screen, as jeckson found on Discord. They are moved out onto the whole screen, just over
 * the picture: the same size whatever the picture's shape, as mpv draws them (in the black bars where there are some).
 */
@OptIn(UnstableApi::class)
private fun subtitlesOnScreen(v: PlayerView) {
    val subs = v.subtitleView ?: return
    val box = subs.parent as? android.view.ViewGroup ?: return
    if (box === v) return
    box.removeView(subs)
    val frame = v.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_content_frame)
    val at = if (frame != null && frame.parent === v) v.indexOfChild(frame) + 1 else 0
    v.addView(subs, at, android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
}

/**
 * Media3 draws every outline 2dp wide and has no setting for it. It keeps a painter for each line on the screen and makes
 * one only when there are more lines than painters: here they are made ahead, and all of them set to [px].
 * Should Media3 change inside (OutlineTest says so), outlines stay as they were. Kept by name in androidApp/proguard-rules.pro.
 */
@OptIn(UnstableApi::class)
private fun outlineWidth(v: SubtitleView, px: Float) = runCatching {
    val output = SubtitleView::class.java.getDeclaredField("output").apply { isAccessible = true }.get(v) as? android.view.View ?: return@runCatching
    @Suppress("UNCHECKED_CAST") val painters = output.javaClass.getDeclaredField("painters").apply { isAccessible = true }.get(output) as MutableList<Any?>
    val painter = Class.forName("androidx.media3.ui.SubtitlePainter")
    val width = painter.getDeclaredField("outlineWidth").apply { isAccessible = true }
    val make = painter.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
    while (painters.size < 8) painters += make.newInstance(v.context)
    if (painters.all { width.getFloat(it) == px }) return@runCatching
    painters.forEach { width.setFloat(it, px) }
    output.invalidate()
}

@OptIn(UnstableApi::class)
private class ExoVideo(private val context: Context, http: OkHttpClient, private val bufferMb: Int, private val long: Boolean, private var software: Boolean, private val hook: (String) -> okhttp3.Interceptor?,
    /** [Prefs.keepBehind]: seconds kept of what was played; 0 what suits the device, -1 none. */ behind: Int = 0,
    /** A page's quiet one ([Platform.rememberPreview]): without sound, and so without taking it from other apps, until it is given some. */ val preview: Boolean = false,
    /** Where what it streams is kept on the disk. */ private val cache: VideoCache? = null,
    /** A television: its video chip is the video's alone. */ private val tv: Boolean = false,
    /** Memory is short, and the person chose no size: most of [usualAhead] is for what is to come. */ small: Boolean = false) : Player, TakesFrames, Previews {
    /** Where its pictures are drawn, while they are: a bookmark's picture is copied from it ([frame]). */
    var view: android.view.View? = null
    /** From the surface, which the video's chip and the effects draw on alike; a protected video's can't be copied. */
    override suspend fun glance(): IntArray? = withContext(Dispatchers.Main) { (view as? android.view.SurfaceView)?.let { v -> glanceAt(v.width, v.height) { b, done, h -> if (v.holder.surface?.isValid == true) android.view.PixelCopy.request(v, b, done, h) else done.onPixelCopyFinished(-1) } } }
    override suspend fun frame(path: String): Boolean = withContext(Dispatchers.Main) {
        val v = view ?: return@withContext false
        if (v.width <= 0 || v.height <= 0) return@withContext false
        val s = minOf(1f, 640f / v.width); val bw = (v.width * s).toInt().coerceAtLeast(1); val bh = (v.height * s).toInt().coerceAtLeast(1)
        val bmp = when (v) {
            is android.view.TextureView -> v.getBitmap(bw, bh)
            is android.view.SurfaceView -> if (android.os.Build.VERSION.SDK_INT < 24) null else {
                val b = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
                val ok = withTimeoutOrNull(2000) { kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { c ->
                    android.view.PixelCopy.request(v, b, { r -> if (c.isActive) c.resumeWith(Result.success(r == android.view.PixelCopy.SUCCESS)) }, android.os.Handler(android.os.Looper.getMainLooper()))
                } } == true
                if (ok) b else { b.recycle(); null }
            }
            else -> null
        } ?: return@withContext false
        withContext(Dispatchers.IO) { try { java.io.File(path).apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) } } catch (_: Throwable) { false } finally { bmp.recycle() } }
    }
    /** Seconds kept behind: by the memory Android gives the app (a megabyte a second at most, added to what may be read ahead), 2 minutes where it is
     *  most phones' 512 MB, 1 minute at 256 MB, else half a minute, or 10 s where memory is short (a small TV); none for a page's preview. */
    private val behindSecs = if (preview || behind < 0) 0 else if (behind > 0) behind else if (small || bufferMb <= 24) SMALL_BEHIND else
        (Runtime.getRuntime().maxMemory() / 1_048_576).let { heap -> if (heap >= 500) 120 else if (heap >= 250) 60 else 30 }
    private var muted = preview
    private val heard = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    override fun mute(on: Boolean) { muted = on; exo.volume = if (on) 0f else 1f
        // Heard, it takes the sound from other apps and gives way to theirs: one built anew while muted ([build]) was not told to.
        if (preview || !on) exo.setAudioAttributes(heard, !on)
    }
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(false); private set
    override var going by mutableStateOf(true); private set
    override val liveMs get() = exo.currentPosition
    override var live by mutableStateOf(false); private set
    override var liveEdgeMs by mutableLongStateOf(0L); private set
    private val window = androidx.media3.common.Timeline.Window()
    override var ended by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var height by mutableIntStateOf(0); private set
    override var shape by mutableStateOf<Way?>(null); private set
    override var showing by mutableStateOf(false); private set
    override var ratio by mutableFloatStateOf(16f / 9f); private set
    private val scope = MainScope()
    private val cookies = StreamCookies()
    /** A refused subtitle is asked for again as from another of the sites it may belong to. */
    private val client = http.newBuilder().readTimeout(8, java.util.concurrent.TimeUnit.SECONDS).addInterceptor { chain ->
        // The torrent server answers once the piece asked for is in, which can be half a minute: it is waited for.
        val r = chain.request()
        if (r.url.host == "127.0.0.1" && r.url.port == 8090) return@addInterceptor chain.withReadTimeout(60, java.util.concurrent.TimeUnit.SECONDS).proceed(r)
        // The stream's own address is given 20 s to answer, as mpv gives on computers and iPhones, as a resolver that works out the
        // file first (pengu.uk's: 6 to 14 s, on opening and on each seek) timed out at 8 s every time it was opened by itself, and
        // played only when tapped and asked again and again. What it sends once it has answered, and every other address (a
        // playlist's pieces), 8 s, so a server that stalls mid-film is asked again as soon.
        if (opened != r.url) chain.proceed(r)
        else chain.withReadTimeout(20, java.util.concurrent.TimeUnit.SECONDS).proceed(r).also { a -> runCatching { a.body.source().timeout().timeout(8, java.util.concurrent.TimeUnit.SECONDS) } }
    }.addInterceptor { chain ->
        // Some servers turn browsers away (403, 428) and let players in, as Nuvio's player finds: asked again as one, and so from then on.
        val r = chain.request()
        if (r.header("User-Agent") != AGENT) return@addInterceptor chain.proceed(r)
        val player = r.newBuilder().header("User-Agent", PLAYER_AGENT).build()
        if (synchronized(playerHosts) { r.url.host in playerHosts }) return@addInterceptor chain.proceed(player)
        val a = chain.proceed(r)
        if (a.code != 403 && a.code != 428) return@addInterceptor a
        a.close()
        chain.proceed(player).also { if (it.isSuccessful) synchronized(playerHosts) { playerHosts += r.url.host } }
    }.addInterceptor { chain ->
        // Media3 asks for no part of a file at its start, and some proxies answer that with 500 (Asiaflix's, for a whole
        // file): asked again from its first byte, as mpv asks on computers and iPhones, where it played.
        val r = chain.request()
        val a = chain.proceed(r)
        if (a.code < 500 || r.method != "GET" || r.header("Range") != null) return@addInterceptor a
        a.close()
        chain.proceed(r.newBuilder().header("Range", "bytes=0-").build())
    }.addInterceptor { chain ->
        // What the source itself does to its requests and answers, such as decoding its subtitles.
        val own = sourceHook?.value ?: return@addInterceptor chain.proceed(chain.request())
        try { own.intercept(chain).withOwnLength() } catch (t: Throwable) {
            if (chain.call().isCanceled()) throw t as? IOException ?: IOException(t)
            android.util.Log.w("StreamLah", "The source's own hook failed", t)
            chain.proceed(chain.request())
        }
    }.addInterceptor { chain ->
        val request = chain.request()
        val ways = subtitleAsks[request.url.toString()] ?: subtitleAsks.entries.firstOrNull { it.key.toHttpUrlOrNull() == request.url }?.value ?: return@addInterceptor chain.proceed(request)
        var answer: okhttp3.Response? = null
        for (way in ways) {
            answer?.close()
            answer = chain.proceed(request.newBuilder().apply { way.forEach { (k, v) -> header(k, v) } }.build())
            if (answer.isSuccessful) break
        }
        answer ?: chain.proceed(request)
    }.addInterceptor(FoundAddress { opened }).addNetworkInterceptor(cookies).build()
    // A slow server's file over several connections (MoreLines).
    private val web = OkHttpDataSource.Factory(MoreLines.on(client, linesFor((context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice || Runtime.getRuntime().maxMemory() < 200L shl 20)))
    private var headers: Map<String, String> = emptyMap()
    /** The address of the stream playing: given longer to answer ([client]). */
    @Volatile private var opened: okhttp3.HttpUrl? = null
    @Volatile private var sourceHook: Lazy<okhttp3.Interceptor?>? = null
    @Volatile private var subtitleAsks: Map<String, List<Map<String, String>>> = emptyMap()
    /** Each address gets its own headers: a subtitle's server refuses the video's. */
    private val source = ResolvingDataSource.Factory(web) { spec ->
        val own = if (spec.uri.toString() in subtitleAsks) emptyMap() else headers
        spec.buildUpon().setHttpRequestHeaders(requestHeaders(own, spec.httpRequestHeaders, AGENT)).build()
    }
    /**
     * A stream of several sizes begins at the largest allowed, as mpv does on computers, rather than at Media3's guess of the
     * country's speed (a few Mbit/s): that began at 360p and only reached the size set after a while. A slow connection still
     * steps down once pieces are timed. One for every player made, so what was timed stays.
     * Before [exo]: its build uses this, and a lazy declared after it is still null then (every player made crashed).
     */
    private val meter by lazy { androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).setInitialBitrateEstimate(50_000_000L).build() }
    /** Whose video this is in the cache ([VideoCache.ownerOf]), while it is to be kept. */
    @Volatile private var owner: String? = null
    /** What is read beside it too: the sound ahead, and the timeline's pictures ([looked]), which take a little from all along it and keep nothing more: that was a third of the cache. */
    private fun from(looked: Boolean): DataSource.Factory = DefaultDataSource.Factory(context, source).let { f ->
        if (cache == null) f else ThroughCache(f, { KeptVideo.of(context).cache }, looked) { spec -> if (!cache.on || live || spec.uri.toString() in subtitleAsks) null else owner } }
    private val playsFrom = from(false)
    /** As the player's own (build), for what is put together here. */
    private val sources by lazy { AllSounds(playsFrom, Extractors(), ReadingFactory) }
    /** Another stream opens in this player ([to] its owner), or none: the one before is done with here, and deleted where it was finished. */
    private fun ownedBy(to: String?, url: String? = null) {
        val was = owner; owner = to
        if (to != null) cache?.open(to, url)
        if (to == null || to != was) dry.anew()
        // A live one counts as finished: nothing of it is gone back to.
        if (was != null) cache?.letGo(was, live || finished(positionMs, durationMs))
    }
    /** A chip's decoder can also trip mid-film; the same stream is opened once more there before anything else. */
    private var mayRepeat = true
    /** Before [exo]: its build uses this. */
    private val dry = RunsDry()
    var exo by mutableStateOf(build(software)); private set
    private fun build(soft: Boolean): ExoPlayer {
        val renderers = object : NextRenderersFactory(context) {
            // Its sound heard on its way out, where subtitles are timed by speech.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                LaterSink(HearingSink(super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams) ?: androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context).build(), { ear })) { soundDelayMs * 1000 }
            // Subtitles see a clock of their own, shifted by what the person set.
            override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {
                // Media3's own and no other: the add-on's second drawer cleared what this one showed.
                out += SubtitleClock(output, outputLooper) { delayUs }
            }
            override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean, eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<Renderer>) {
                super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
                if (!soft) for (i in out.indices) if (out[i] is io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer) out[i] = AfterTheChip(context, out[i], mediaCodecSelector, tv)
            }
        }.apply {
            setEnableDecoderFallback(true)
            setExtensionRendererMode(if (soft) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        }
        return ExoPlayer.Builder(context, renderers)
            .setBandwidthMeter(meter)
            .setMediaSourceFactory(AllSounds(playsFrom, Extractors(), ReadingFactory))
            // A size the person set is there to be filled; otherwise under a minute is plenty.
            // What was just watched is kept a while (Media3 keeps none), so a jump back plays at once instead of loading
            // again; it counts in the target, so the target grows by about what it holds, a megabyte a second (a small TV keeps less).
            // One that ran out loads more than Media3's 2 seconds before it goes on ([PatientLoad]).
            .setLoadControl(PatientLoad(DefaultLoadControl.Builder().setTargetBufferBytes((bufferMb + behindSecs.coerceAtLeast(0)) * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(behindSecs.coerceAtLeast(0) * 1000, true)
                .apply { if (long) setBufferDurationsMs(50_000, 600_000, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS) }.build(), dry, (bufferMb + behindSecs.coerceAtLeast(0)) * 1024 * 1024) { live })
            .setAudioAttributes(heard, !muted)
            .setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC).build().also { made ->
                made.addListener(Listener(made)); if (muted) made.volume = 0f
                made.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onLoadCompleted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, l: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData) {
                        if (made === exo && !showing) step(when (m.dataType) { C.DATA_TYPE_MANIFEST -> "playlist"; C.DATA_TYPE_MEDIA -> "piece of ${l.bytesLoaded / 1024}K"; else -> "other" })
                        // A piece of a playlist's video: its bits over the time it lasts are the stream's rate.
                        if (made === exo && m.dataType == C.DATA_TYPE_MEDIA && m.trackType != C.TRACK_TYPE_AUDIO && m.mediaStartTimeMs != C.TIME_UNSET && m.mediaEndTimeMs > m.mediaStartTimeMs) pieceRate = l.bytesLoaded * 8000 / (m.mediaEndTimeMs - m.mediaStartTimeMs)
                    }
                    override fun onVideoDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, at: Long, took: Long) { if (made === exo) { videoDecoder = name; if (name.contains("ffmpeg", true)) painted = true; step("decoder") } }
                    override fun onAudioDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, at: Long, took: Long) { if (made === exo) audioDecoder = name }
                    override fun onLoadError(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, load: androidx.media3.exoplayer.source.LoadEventInfo, media: androidx.media3.exoplayer.source.MediaLoadData, error: java.io.IOException, wasCanceled: Boolean) {
                        if (made !== exo || wasCanceled || media.trackType != C.TRACK_TYPE_TEXT && media.trackFormat?.sampleMimeType != MimeTypes.APPLICATION_MEDIA3_CUES) return
                        subtitleTracks.firstOrNull { it.on }?.let { deadSubtitles = deadSubtitles + it.id }
                    }
                })
            }
    }

    private inner class Listener(private val of: ExoPlayer) : androidx.media3.common.Player.Listener {
        private val current get() = of === exo
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (current) going = playWhenReady }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!current) return
            playing = isPlaying
            if (isPlaying) playedSince = System.currentTimeMillis() else if (playedSince > 0 && System.currentTimeMillis() - playedSince > 20_000) quiet = 0
            // Sound alone has no first picture to wait for.
            if (isPlaying && of.videoFormat == null && !of.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) showing = true
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (!current) return
            val waits = state == androidx.media3.common.Player.STATE_BUFFERING
            if (waits && !buffering && showing) rebuffers++
            buffering = waits; ended = state == androidx.media3.common.Player.STATE_ENDED
            if (ended) owner?.let { cache?.ended(it) }
        }
        override fun onEvents(player: androidx.media3.common.Player, events: androidx.media3.common.Player.Events) { if (current) readTime() }
        override fun onTracksChanged(tracks: Tracks) { if (current) { readTracks(tracks); readShape() } }
        override fun onAudioSessionIdChanged(audioSessionId: Int) { if (current) applyBoost() }
        override fun onVideoSizeChanged(v: VideoSize) { if (current) { height = v.height; if (v.width > 0 && v.height > 0) { ratio = v.width * v.pixelWidthHeightRatio / v.height; shape = if (v.width * v.pixelWidthHeightRatio >= v.height) Way.Wide else Way.Tall } } }
        override fun onPlayerError(e: PlaybackException) {
            if (!current) return
            android.util.Log.w("StreamLah", "${e.errorCodeName} software=$software at ${of.currentPosition}", e)
            // The effects' frame processor couldn't start or draw: no effects on this device; the next try opens a new player without them.
            if (e.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED || e.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED) effectsBroke = true
            // What was kept is of another file than the server has now, and is gone: opened anew where it was.
            if (generateSequence<Throwable>(e) { it.cause }.any { it is OtherFile } && quiet < 5) { quiet++; buffering = true; of.prepare(); return }
            val decode = e.errorCode in 4000..4999
            // Again where it had played on for minutes since: a long film's second trip gave it to the processor, too slow for it on a television.
            val since = if (startedAt > 0) System.currentTimeMillis() - startedAt else 0
            if (decode && (mayRepeat && since > 15_000 || since > 180_000)) { mayRepeat = false; of.prepare(); return }
            // Live, fallen behind what the playlist still has (paused, or slow to fetch): back to its edge, as a TV channel does.
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && quiet < 5) { quiet++; buffering = true; of.seekToDefaultPosition(); of.prepare(); return }
            // A live playlist names a piece its server hasn't got yet, or no longer has (403, 404, 5xx): asked again, a little later.
            val live = of.isCurrentMediaItemLive && e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            // A server that stopped answering is asked again from the same place, the picture staying; then the next way of playing.
            if (showing && quiet < 5 && (live || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)) {
                quiet++; buffering = true
                val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[quiet - 1]
                scope.launch { delay(wait); if (of === exo) of.prepare() }
                return
            }
            // A live channel that was playing, stopped by anything else in reading it (a piece cut short or garbled, a connection that
            // broke some other way): back to its edge, a little later, as a TV channel carries on, rather than the next stream or an
            // end; a channel has no other. Five times, counted again once it has played on for a while.
            if (showing && quiet < 5 && of.isCurrentMediaItemLive && e.errorCode in 2000..3999) {
                quiet++; buffering = true
                val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[quiet - 1]
                scope.launch { delay(wait); if (of === exo) { of.seekToDefaultPosition(); of.prepare() } }
                return
            }
            // A playlist behind an address that doesn't say so (an add-on's own proxy): opened once more as one, as other players find by looking.
            if (!showing && !asList && e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && of.currentMediaItem?.localConfiguration?.mimeType == null) {
                asList = true
                of.currentMediaItem?.let { put(it.buildUpon().setMimeType(MimeTypes.APPLICATION_M3U8).build(), of.currentPosition); of.prepare(); return }
            }
            // Taken for an HLS list (by the look above, or a live channel's address that doesn't say) and not one: opened once more as DASH.
            if (!showing && !asDash && e.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED && of.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
                asDash = true
                of.currentMediaItem?.let { put(it.buildUpon().setMimeType(MimeTypes.APPLICATION_MPD).build(), of.currentPosition); of.prepare(); return }
            }
            failure = if (decode) Failure.Decode else Failure.Other
        }
        override fun onRenderedFirstFrame() { if (current) { readShape(); if (!showing) { firstFrameMs = System.currentTimeMillis() - openedAt; android.util.Log.w("StreamLah", "Picture $firstFrameMs ms after opening: $steps") }; startedAt = System.currentTimeMillis(); showing = true } }
    }
    private var startedAt = 0L
    /** It was opened again as a playlist. */
    private var asList = false
    /** It was opened again as DASH. */
    private var asDash = false
    /** Gives the player an item to open from a place, with the keys and the sound files of the stream playing ([begin]). */
    private var put: (MediaItem, Long) -> Unit = { _, _ -> }
    /** Times it was asked again; forgotten once it has played on for a while. */
    private var quiet = 0
    private var playedSince = 0L
    private var openedAt = 0L
    private var steps = ""
    private fun step(what: String) { if (!showing && steps.length < 120) steps += "$what ${System.currentTimeMillis() - openedAt}  " }

    private fun readTime() { positionMs = exo.currentPosition; durationMs = exo.duration.coerceAtLeast(0); bufferedMs = exo.bufferedPosition; live = exo.isCurrentMediaItemLive
        val t = exo.currentTimeline
        liveEdgeMs = if (live && !t.isEmpty) t.getWindow(exo.currentMediaItemIndex, window).defaultPositionMs.coerceIn(0, maxOf(0, durationMs)) else durationMs
        // Told once it counts as finished, so that it is deleted at the next start should the app be closed before it is left.
        if (finished(positionMs, durationMs) && !live) owner?.let { cache?.finish(it) } }
    /** Since when a live stream has been waiting, once it had played. */
    private var stuckSince = 0L
    /**
     * A live stream that waits on and on without an error (its playlist stopped moving, a piece that never comes) starts again
     * at its edge, as a TV channel does; five times, then it is left as it is.
     */
    private fun unstick() {
        val now = System.currentTimeMillis()
        if (!(showing && going && buffering && exo.isCurrentMediaItemLive)) { stuckSince = 0; return }
        if (stuckSince == 0L) stuckSince = now
        else if (now - stuckSince > 12_000 && quiet < 5) { quiet++; stuckSince = now; exo.seekToDefaultPosition(); exo.prepare() }
    }
    // Once everything above exists.
    init { scope.launch { while (isActive) { readTime(); unstick(); delay(500) } } }

    @Volatile private var delayUs = 0L
    /** The ids of the files made for this stream ([Subtitle.near]). */
    private var nearSubtitles: Set<String> = emptySet()
    override var subtitleTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var deadSubtitles by mutableStateOf<Set<String>>(emptySet()); private set
    override var audioTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var heights by mutableStateOf<List<Int>>(emptyList()); private set
    override var chosenHeight by mutableIntStateOf(0); private set
    override var speed by mutableFloatStateOf(1f); private set
    var looks by mutableStateOf(Prefs()); private set

    private fun readTracks(tracks: Tracks) {
        fun language(code: String?) = code?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { it } }
        fun list(type: Int, what: String, name: (Format) -> String?): List<Track> {
            val all = tracks.groups.withIndex().filter { it.value.type == type }.flatMap { (g, group) ->
                (0 until group.length).filter { group.isTrackSupported(it, true) }.map { i -> Triple("$g:$i", group.getTrackFormat(i), group.isTrackSelected(i)) }
            }
            // Streams announce captions in the picture whether or not there are any: listed last, and never on by themselves.
            fun caption(f: Format) = f.sampleMimeType in setOf(MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_CEA708) || f.codecs?.contains("cea") == true
            val (captions, found) = all.partition { caption(it.second) }
            // The files made for this stream come first, then those the stream names itself (timed for it, though often gone: one
            // that fails gives way), then the source's others, timed for other copies of the video; the same one once.
            val (files, inside) = found.partition { (_, f, _) -> Regex("(^|:)s[0-9]+$").containsMatchIn(f.id.orEmpty()) }
            val (near, far) = files.partition { (_, f, _) -> f.id.orEmpty().substringAfterLast(':') in nearSubtitles }
            val given = near.mapNotNull { name(it.second) }.toSet()
            val real = near + inside.filter { name(it.second)?.let { n -> n !in given } ?: true } + far
            val labels = named(real.map { name(it.second) }, what); val ccLabels = named(captions.map { "Closed captions" }, what)
            return real.mapIndexed { n, (id, f, on) -> Track(id, labels[n], f.language, on, forced = type == C.TRACK_TYPE_TEXT && f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) } + captions.mapIndexed { n, (id, f, on) -> Track(id, ccLabels[n], f.language, on, true) }
        }
        subtitleTracks = list(C.TRACK_TYPE_TEXT, tr("Other")) { f -> forcedName(f.label ?: language(f.language), f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) }
        // One in a file of its own is what its source, or its download, says it is: such a file seldom says so itself. They are played after the picture, numbered so in their ids.
        fun apart(f: Format) = openedSound.takeIf { it.isNotEmpty() }?.getOrNull((Regex("^([0-9]+):").find(f.id.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0) - 1)?.lang?.ifBlank { null }
        audioTracks = list(C.TRACK_TYPE_AUDIO, tr("Audio")) { f -> (apart(f) ?: soundName(f.label, language(f.language)))?.let { l -> l + when (f.channelCount) { 6 -> "  5.1"; 8 -> "  7.1"; else -> "" } } }
        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        heights = video?.let { g -> (0 until g.length).filter { g.isTrackSupported(it, true) }.map { g.getTrackFormat(it).height }.filter { it > 0 }.distinct().sortedDescending() }.orEmpty().let { if (it.size > 1) it else emptyList() }
    }
    private fun override(id: String, type: Int) {
        val (g, i) = id.split(':').map { it.toInt() }
        val group = exo.currentTracks.groups.getOrNull(g) ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
    }
    override fun selectSubtitle(id: String?) {
        if (id == null) exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() else override(id, C.TRACK_TYPE_TEXT)
    }
    override fun selectAudio(id: String) = override(id, C.TRACK_TYPE_AUDIO)
    override fun selectHeight(height: Int) {
        chosenHeight = height
        val b = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).clearVideoSizeConstraints()
        val group = exo.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        if (height > 0 && group != null) {
            val picks = (0 until group.length).filter { group.getTrackFormat(it).height == height }
            if (picks.isNotEmpty()) b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, picks))
        }
        exo.trackSelectionParameters = b.build()
    }
    override fun changeSpeed(to: Float) { speed = to; exo.setPlaybackSpeed(to) }
    override fun delaySubtitles(ms: Long) { delayUs = ms * 1000 }
    @Volatile override var soundDelayMs = 0L; private set
    override fun delaySound(ms: Long) { soundDelayMs = ms }
    override val delaysSound get() = true
    /** Where to go for the picture to be at [ms]: its clock goes on by the sound's delay as the sound begins ([LaterSink]). */
    private fun placeFor(ms: Long) = if (ms <= 0) ms else (ms - soundDelayMs.coerceAtLeast(0)).coerceAtLeast(0)
    /** The subtitles' lines kept out of sight a while ([hideSubtitles]). */
    var linesHidden by mutableStateOf(false); private set
    override fun hideSubtitles(hidden: Boolean) { linesHidden = hidden }
    @Volatile private var ear: Ear? = null
    override fun listen(ear: Ear?): Boolean { this.ear = ear; return !preview }
    /** What was opened last: the quiet player that reads the sound ahead opens the same. */
    private var openedItem: MediaItem? = null
    private var openedSound: List<AudioFile> = emptyList()
    private var openedSubtitles: List<Subtitle> = emptyList()
    override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear): Boolean {
        val item = withContext(Dispatchers.Main) { openedItem } ?: return false
        val sound = openedSound
        val source = if (sound.isEmpty()) sources.createMediaSource(item)
            else androidx.media3.exoplayer.source.MergingMediaSource(true, true, sources.createMediaSource(item), *sound.map { a -> sources.createMediaSource(MediaItem.Builder().setUri(a.url).build()) }.toTypedArray())
        return runCatching { hearQuietly(context, source, fromMs, toMs, ear) }.getOrElse { if (it is CancellationException) throw it; false }
    }
    override suspend fun subtitleFile(): String? {
        val id = withContext(Dispatchers.Main) {
            exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).id } }
        } ?: return null
        val i = Regex("(?:^|:)s([0-9]+)$").find(id)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val sub = openedSubtitles.getOrNull(i) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val d = DefaultDataSource.Factory(context, source).createDataSource()
                try { d.open(androidx.media3.datasource.DataSpec(Uri.parse(sub.url))); androidx.media3.datasource.DataSourceUtil.readToEnd(d) } finally { d.close() }
            }.getOrNull()?.let { readText(it) }
        }
    }
    /** The font file subtitles are lettered in ([Player.subFont]), as [Video] draws them. */
    var font by mutableStateOf<SubFont?>(null); private set
    override fun subFont(f: SubFont?) { font = f }
    override fun look(prefs: Prefs) { encoding = prefs.encoding; soundsHidden = prefs.subtitles.noSounds; val sound = prefs.volume != looks.volume || prefs.boost != looks.boost; looks = prefs; if (sound) applyBoost(); applyEffects() }
    /** The video effects' dials, read by the effect at every frame. */
    @Volatile private var dials = VideoEffects().dials
    @Volatile private var lookStrength = 1f
    /** The look the frames are drawn through now; null while they go as they are, through nothing. */
    private var drawnLook: VideoLook? = null
    /**
     * Whether this player's video goes the effects' way (a frame processor before the screen). ExoPlayer decides that only as its video
     * starts, from the effects set by then: set later, while it plays, they are kept and not drawn until it starts again. Once
     * so, every video after goes that way, effects or none, until a new player is made ([begin], once there are none).
     */
    var graphed by mutableStateOf(false); private set
    /** The video's own shape (wide over high) from its format, turned and its pixels' shape taken in; 0 before it is known. */
    var videoShape by mutableFloatStateOf(0f); private set
    /**
     * Read from the format, as a video going the effects' way has its size told as the effects make it, if at all: there the player's
     * [ratio] and [shape] are taken from it too.
     */
    private fun readShape() {
        val f = exo.videoFormat ?: return
        if (f.width <= 0 || f.height <= 0) return
        val turned = f.rotationDegrees % 180 != 0
        val w = (if (turned) f.height else f.width) * (if (f.pixelWidthHeightRatio > 0f) f.pixelWidthHeightRatio else 1f); val h = (if (turned) f.width else f.height).toFloat()
        videoShape = w / h
        // Its height too, or the player took a video drawn through effects for sound alone (no size is told of it).
        if (graphed) { ratio = w / h; shape = if (w >= h) Way.Wide else Way.Tall; if (height == 0) height = if (turned) f.width else f.height }
    }
    /** The size [surfaceShape] gave its surface (width in the high half), while it has fixed one. */
    var surfaceFixed: Long? = null
    /** The effects' way failed here (no frame processor on this device): videos go as they are, effects or not. */
    private var effectsBroke = false
    /** How large the picture is shown, in pixels: its surface's fixed size, else the screen's. */
    private fun shownSize(): Pair<Int, Int> = surfaceFixed?.let { (it shr 32).toInt() to it.toInt() }
        ?: context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) to minOf(it.widthPixels, it.heightPixels) }
    /** Anime4K's shaders for this video ([Player.upscale]), drawn before the look; none while empty. */
    @Volatile private var upscaling: List<String> = emptyList()
    /** The shaders drawn now. */
    private var drawnUpscale: List<String> = emptyList()
    /** Anime upscaling couldn't be drawn here (no OpenGL ES 3, or no textures of half floats): videos go without it. */
    @Volatile private var upscaleBroke = false
    override fun upscale(shaders: List<String>) { upscaling = shaders; applyEffects() }
    @Volatile private var upscaleStrength = 1f
    @Volatile private var compared: Compare? = null
    override fun upscaleBy(strength: Float) { if (strength != upscaleStrength) { upscaleStrength = strength; redraw() } }
    override fun tune(e: VideoEffects) { looks = looks.copy(effects = e); applyEffects() }
    override val canUpscale get() = !upscaleBroke && !effectsBroke
    // Media3's players of what the processor decodes take no effects: the video goes to the screen as it is.
    override val drawsEffects get() = videoDecoder?.contains("ffmpeg", true) != true
    override val effectsNeedChip get() = true
    override fun framesDrawn() = exo.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount to it.droppedBufferCount }
    override fun compare(at: Compare?) { if (at != compared) { compared = at; redraw() } }
    private var redrawing: Job? = null
    /** Where [redraw] last went, to step back from it and not on through the video. */
    private var redrawn = -1L
    /**
     * Read by the effects at every frame; paused there is none, so the one shown is asked for again, the last of a finger's many. A
     * millisecond aside, and back the next time: ExoPlayer does nothing for a seek to where it is. Not a channel, which has no place to go to.
     */
    private fun redraw() {
        if (!graphed || exo.playWhenReady || redrawing?.isActive == true) return
        redrawing = scope.launch {
            delay(120)
            if (!graphed || exo.playWhenReady || exo.playbackState != androidx.media3.common.Player.STATE_READY || !exo.isCurrentMediaItemSeekable || exo.isCurrentMediaItemLive) return@launch
            val at = exo.currentPosition; val to = if (at == redrawn && at > 0) at - 1 else at + 1
            redrawn = to; seekExactly(to)
        }
    }
    /** Whether anything is to be drawn over the picture: a look or its dials, or anime upscaling. */
    private val drawsOver get() = !looks.effects.none || upscaling.isNotEmpty() && !upscaleBroke
    /** The person's look over the picture ([VideoEffect]) and anime upscaling ([AndroidUpscale]): made anew only when either changes, the dials taken as they are. Never for a page's quiet one. */
    private fun applyEffects() {
        if (preview || effectsBroke) return
        val e = looks.effects
        if (!dials.contentEquals(e.dials) || lookStrength != e.strength / 100f) { dials = e.dials; lookStrength = e.strength / 100f; redraw() }
        val want = if (e.none) null else e.look
        val up = if (upscaleBroke) emptyList() else upscaling
        if (want == drawnLook && up === drawnUpscale) return
        // Upscaling changes the frames' size and the chain's length: as it plays, only a start again where it is takes it in.
        val restart = !graphed && (want != null || up.isNotEmpty()) || graphed && up !== drawnUpscale
        drawnLook = want; drawnUpscale = up
        runCatching {
            exo.setVideoEffects(listOfNotNull(
                up.takeIf { it.isNotEmpty() }?.let { AndroidUpscale(it, ::shownSize, { upscaleStrength to (compared?.video ?: -1f) }) { upscaleBroke = true; android.util.Log.w("StreamLah", "Anime upscaling can't be drawn here") } },
                want?.let { VideoEffect(it, { lookStrength to (compared?.video ?: -1f) }) { dials } },
            ))
            // Turned on as it plays: the video starts again where it is, the effects' way now.
            if (restart) { graphed = true; if (exo.playbackState != androidx.media3.common.Player.STATE_IDLE) { val at = exo.currentPosition; exo.stop(); exo.seekTo(at); exo.prepare() } }
            // Another way on a video held still: its frame is drawn anew, as none comes by itself.
            else redraw()
        }.onFailure { android.util.Log.w("StreamLah", "Video effects: $it") }
    }
    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var leveller: android.media.audiofx.AudioEffect? = null
    private fun dropEffects() { runCatching { enhancer?.release() }; runCatching { leveller?.release() }; enhancer = null; leveller = null }
    /** Louder than the video is, and quiet speech brought up beside loud scenes. Boxes without these effects play as they are. */
    private fun applyBoost() {
        dropEffects()
        val session = exo.audioSessionId
        if (session == C.AUDIO_SESSION_ID_UNSET) return
        if (looks.volume > 100) runCatching { enhancer = android.media.audiofx.LoudnessEnhancer(session).apply { setTargetGain(gainOf(looks.volume)); enabled = true } }
        if (looks.boost) runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val channels = 2
                val config = android.media.audiofx.DynamicsProcessing.Config.Builder(android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, channels, false, 0, true, 1, false, 0, true).build()
                leveller = android.media.audiofx.DynamicsProcessing(0, session, config).apply {
                    setMbcBandAllChannelsTo(0, android.media.audiofx.DynamicsProcessing.MbcBand(true, 20000f, 8f, 250f, 4f, -32f, 8f, -90f, 1f, 0f, 9f))
                    setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 10f, -1.5f, 0f))
                    enabled = true
                }
            }
        }
    }
    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) = begin(stream, subtitles, startMs, software, maxHeight, others, true)
    /** ClearKey with the stream's own keys (hex, by their KID), as ExoPlayer's ClearKey asks for them: base64url, unpadded. */
    private fun clearKeyDrm(keys: Map<String, String>): androidx.media3.exoplayer.drm.DrmSessionManager {
        fun b64(hex: String) = android.util.Base64.encodeToString(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
        val json = keys.entries.joinToString(",", "{\"keys\":[", "],\"type\":\"temporary\"}") { (kid, key) -> "{\"kty\":\"oct\",\"k\":\"${b64(key)}\",\"kid\":\"${b64(kid)}\"}" }
        return androidx.media3.exoplayer.drm.DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, androidx.media3.exoplayer.drm.FrameworkMediaDrm.DEFAULT_PROVIDER).setMultiSession(false)
            .build(androidx.media3.exoplayer.drm.LocalMediaDrmCallback(json.encodeToByteArray()))
    }
    // Paused from the start, it doesn't ask for the sound: the one playing keeps it.
    override fun ready(stream: Stream, subtitles: List<Subtitle>, software: Boolean, maxHeight: Int, others: List<Stream>) = begin(stream, subtitles, 0, software, maxHeight, others, false)
    private fun begin(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>, play: Boolean) {
        openedAt = System.currentTimeMillis(); steps = ""; firstFrameMs = 0; rebuffers = 0; pieceRate = 0; videoDecoder = null; audioDecoder = null; android.util.Log.w("StreamLah", "Opening ${stream.type} ${stream.quality}")
        thumbs?.forget()
        // Before its place is forgotten: whether the one before was finished.
        ownedBy(cache?.ownerOf(stream.url), stream.url)
        quiet = 0; stuckSince = 0; playedSince = 0; failure = null; ended = false; showing = false; positionMs = startMs; durationMs = 0; bufferedMs = 0; startedAt = 0; mayRepeat = true; height = 0; asList = false; asDash = false
        // A player that went the effects' way, the effects since taken off (or failed): a new one, so that the video goes straight to the screen again.
        if (software != this.software || graphed && (!drawsOver || effectsBroke)) { val old = exo; this.software = software; exo = build(software); old.release(); exo.setPlaybackSpeed(speed); applyBoost(); graphed = false; drawnLook = null; drawnUpscale = emptyList(); applyEffects() }
        if (painted && !software) { painted = false; exo.clearVideoSurface(); canvas++ }
        chosenHeight = 0; deadSubtitles = emptySet(); subtitleTracks = emptyList(); audioTracks = emptyList(); heights = emptyList()
        sourceHook = lazy { hook(stream.url) }
        opened = stream.url.toHttpUrlOrNull(); cookies.clear()
        nearSubtitles = subtitles.withIndex().filter { it.value.near }.map { "s${it.index}" }.toSet()
        headers = stream.headers; subtitleAsks = subtitles.associate { it.url to subtitleHeaders(it.headers, stream.headers, others.map { o -> o.headers }) }
        // Decoded by the processor, no more than 1080p of a stream that has several: a larger one works it hard and warms the phone.
        val most = if (software) (if (maxHeight in 1..1080) maxHeight else 1080) else maxHeight
        // No subtitle until one is chosen ([PicksSubtitle]): by itself ExoPlayer puts on one the file marks as its default, in any language.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setMaxVideoSize(if (most > 0) most * 16 / 9 else Int.MAX_VALUE, if (most > 0) most else Int.MAX_VALUE).build()
        openedSound = stream.audio; openedSubtitles = subtitles
        val item = MediaItem.Builder().setUri(stream.url).setMimeType(when (stream.type) { "M3U8" -> MimeTypes.APPLICATION_M3U8; "DASH" -> MimeTypes.APPLICATION_MPD; else -> null })
            .setSubtitleConfigurations(subtitles.mapIndexed { i, s ->
                val path = s.url.substringBefore('?').lowercase()
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url)).setLabel(s.lang).setLanguage(s.lang)
                    .setId("s$i")
                    .setMimeType(when { s.kind == "srt" || path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP; s.kind == "ass" || s.kind == "ssa" || path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA; path.endsWith(".ttml") -> MimeTypes.APPLICATION_TTML; else -> MimeTypes.TEXT_VTT })
                    .build()
            }).build()
        // With ClearKey's key (SkTech's live DASH) it is opened with it, as CloudStream does; the quiet player that reads the sound ahead doesn't open it.
        openedItem = item.buildUpon().setSubtitleConfigurations(emptyList()).build().takeIf { stream.keys.isEmpty() }
        val keyed = stream.keys.takeIf { it.isNotEmpty() }?.let { keys -> val drm = clearKeyDrm(keys); DefaultMediaSourceFactory(DefaultDataSource.Factory(context, source), Extractors()).setSubtitleParserFactory(ReadingFactory).setDrmSessionManagerProvider { drm } }
        // Its sound in files of their own (Aniyomi's audio tracks): played together with the picture, each a track to choose.
        // From the start, a stream's own beginning: for a live one its edge, not the oldest piece its playlist still has, which falls behind at once.
        put = { m, from ->
            if (stream.audio.isEmpty() && keyed == null && behindSecs <= 0) { if (from > 0) exo.setMediaItem(m, from) else exo.setMediaItem(m) }
            else {
                val whole = if (stream.audio.isEmpty()) (keyed ?: sources).createMediaSource(m) else androidx.media3.exoplayer.source.MergingMediaSource(true, true, (keyed ?: sources).createMediaSource(m),
                    *stream.audio.map { a -> (keyed ?: sources).createMediaSource(MediaItem.Builder().setUri(a.url).build()) }.toTypedArray())
                // What was played never takes the room of what is to come.
                val kept = if (behindSecs > 0) SharedRoom(whole, behindSecs, bufferMb) else whole
                if (from > 0) exo.setMediaSource(kept, from) else exo.setMediaSource(kept)
            }
        }
        put(item, startMs)
        exo.prepare(); exo.playWhenReady = play; going = play
    }
    override fun toggle() { if (exo.playWhenReady) exo.pause() else exo.play() }
    override fun play() { exo.play() }
    override fun pause() = exo.pause()
    override fun seekTo(ms: Long) { exo.seekTo(placeFor(ms)); positionMs = ms }
    override fun seekExactly(ms: Long) { val usual = exo.seekParameters; exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT); exo.seekTo(placeFor(ms)); exo.setSeekParameters(usual); positionMs = ms }
    override fun release() { ownedBy(null); scope.cancel(); thumbs?.end(); thumbs = null; dropEffects(); exo.release() }

    private var thumbs: ExoThumbs? = null
    override val previewPicture get() = thumbs?.picture
    override val previewMs get() = thumbs?.pictureMs ?: -1L
    override val previewExact get() = thumbs?.exact == true
    /** What pictures of other moments are made from: what plays, without its subtitles; of a playlist of several sizes, the smallest. */
    private fun aside(): MediaItem? {
        if (openedItem == null) return null
        var small = height
        val b = exo.currentMediaItem?.buildUpon()?.setSubtitleConfigurations(emptyList()) ?: return null
        (exo.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest)?.multivariantPlaylist?.variants?.filter { it.format.height > 0 }?.minByOrNull { it.format.height }
            ?.let { small = it.format.height; b.setUri(it.url).setMimeType(MimeTypes.APPLICATION_M3U8) }
        // A television's processor has enough to do beside a large video: only from a small one, or a small size of it.
        if (tv && (small <= 0 || small > 720)) return null
        return b.build()
    }
    private fun thumbsNow(): ExoThumbs? {
        if (!previewsHere || !showing || live || durationMs <= 0) return null
        val t = thumbs ?: ExoThumbs(context, AllSounds(from(true), Extractors(), ReadingFactory), tv).also { thumbs = it }
        t.shape(ratio)
        // Near enough: as on computers and iPhones (MpvVideo).
        t.near = maxOf(10_000L, durationMs / 200)
        if (t.item == null) t.open(aside() ?: return null)
        return t
    }
    override fun preview(ms: Long) { thumbsNow()?.want(ms, durationMs) }
    /** What plays has enough loaded for something else to be read beside it. */
    private val spare get() = showing && !buffering && (bufferedMs - positionMs >= 10_000 || bufferedMs >= durationMs - 1000)
    override fun ready(): Boolean {
        if (!previewsHere || live || durationMs in 1 until 180_000) return true
        if (openedItem?.localConfiguration?.uri?.let { fromPeers(it.toString()) } == true) return true
        if (durationMs <= 0 || !spare) return false
        (thumbsNow() ?: return true).ahead(listOf(positionMs) + previewsAhead(durationMs)) { spare }
        return true
    }

    private var firstFrameMs = 0L
    private var rebuffers = 0
    @Volatile private var pieceRate = 0L
    private var videoDecoder by mutableStateOf<String?>(null)
    /** The processor drew on the surface there is ([canvas]): Android gives such a one to no chip, whose decoder failed on it (Software decoding turned off as a video played, or the next video the chip's). */
    private var painted = false
    /** The surface videos are drawn on, counted: another number is a new one. */
    var canvas by mutableIntStateOf(0); private set
    private var audioDecoder: String? = null
    override suspend fun facts(): Facts {
        val v = exo.videoFormat; val a = exo.audioFormat
        fun soft(name: String?) = name != null && (name.startsWith("c2.android.") || name.startsWith("OMX.google.") || "ffmpeg" in name.lowercase() || "libgav1" in name.lowercase() || "dav1d" in name.lowercase())
        val dv = v?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || v?.codecs?.startsWith("dvh") == true || v?.codecs?.startsWith("dvav") == true
        val profile = v?.codecs?.takeIf { dv }?.split('.')?.getOrNull(1)?.toIntOrNull()
        val hdr = when {
            dv -> if (profile != null) "Dolby Vision $profile" else "Dolby Vision"
            v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        }
        val display = if (android.os.Build.VERSION.SDK_INT >= 24) runCatching {
            @Suppress("DEPRECATION") val d = (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
            d.hdrCapabilities?.supportedHdrTypes?.map { when (it) { 1 -> "Dolby Vision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "$it" } }.orEmpty()
        }.getOrNull() else null
        fun named(mime: String?) = when (mime) {
            MimeTypes.VIDEO_H264 -> "H.264"; MimeTypes.VIDEO_H265 -> "HEVC"; MimeTypes.VIDEO_AV1 -> "AV1"; MimeTypes.VIDEO_VP9 -> "VP9"; MimeTypes.VIDEO_VP8 -> "VP8"
            MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"; MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.AUDIO_AAC -> "AAC"; MimeTypes.AUDIO_AC3 -> "AC-3"; MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"; MimeTypes.AUDIO_AC4 -> "AC-4"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"; MimeTypes.AUDIO_TRUEHD -> "TrueHD"; MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_MPEG -> "MP3"; MimeTypes.AUDIO_FLAC -> "FLAC"; MimeTypes.AUDIO_VORBIS -> "Vorbis"
            else -> mime?.substringAfter('/')
        }
        val rate = v?.averageBitrate?.takeIf { it > 0 } ?: v?.bitrate?.takeIf { it > 0 } ?: v?.peakBitrate?.takeIf { it > 0 }
        return Facts(
            "Media3", videoDecoder ?: audioDecoder, soft(videoDecoder),
            named(v?.sampleMimeType), v?.width?.takeIf { it > 0 } ?: 0, v?.height?.takeIf { it > 0 } ?: 0, rate?.toLong() ?: pieceRate, v?.frameRate?.takeIf { it > 0 } ?: 0f, hdr,
            named(a?.sampleMimeType), a?.channelCount?.takeIf { it > 0 } ?: 0, a?.sampleRate?.takeIf { it > 0 } ?: 0,
            display, firstFrameMs, rebuffers,
        )
    }
}

/** Reads a subtitle by what is in it: servers name WebVTT, SubRip and SSA files anything, and old ones aren't in UTF-8. */
@OptIn(UnstableApi::class)
private object ReadingFactory : androidx.media3.extractor.text.SubtitleParser.Factory {
    private val real = androidx.media3.extractor.text.DefaultSubtitleParserFactory()
    private val texts = setOf(MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_TTML)
    override fun supportsFormat(format: Format) = real.supportsFormat(format)
    override fun getCueReplacementBehavior(format: Format) = real.getCueReplacementBehavior(format)
    // Only whole files are read this way: a stream's own come in pieces and say truly what they are.
    override fun create(format: Format): androidx.media3.extractor.text.SubtitleParser =
        if (format.sampleMimeType in texts && format.initializationData.isEmpty() && Regex("(^|:)s[0-9]+$").containsMatchIn(format.id.orEmpty())) Reading(format) else Raised(real.create(format), format.sampleMimeType == MimeTypes.TEXT_SSA)

    /**
     * Lines a file puts "at the bottom" go where the person set the bottom; ones placed elsewhere stay there.
     * An SSA file's own colours and bold give way to the person's style, as everything else in it does (italics stay: they say something),
     * as in CloudStream; and a line left empty, a sign's drawing without its words, isn't shown.
     */
    private fun raised(output: Consumer<androidx.media3.extractor.text.CuesWithTiming>, ssa: Boolean) = Consumer<androidx.media3.extractor.text.CuesWithTiming> { c ->
        output.accept(androidx.media3.extractor.text.CuesWithTiming(
            // Fansubs draw a sign's words twice or more (an outline beneath, the letters above): with their looks gone, once is enough, as CloudStream does.
            c.cues.filter { !ssa || it.bitmap != null || !it.text.isNullOrBlank() }.let { all -> if (ssa) all.distinctBy { listOf(it.text?.toString(), it.position, it.line, it.bitmap) } else all }.map { q ->
                val placed = if (q.lineType == androidx.media3.common.text.Cue.LINE_TYPE_NUMBER && q.line == -1f) q.buildUpon().setLine(androidx.media3.common.text.Cue.DIMEN_UNSET, androidx.media3.common.text.Cue.TYPE_UNSET).build() else q
                if (ssa) ownLooks(placed) else placed
            },
            c.startTimeUs, c.durationUs,
        ))
    }
    private fun ownLooks(q: androidx.media3.common.text.Cue): androidx.media3.common.text.Cue {
        val t = q.text as? android.text.Spanned ?: return q
        val s = android.text.SpannableString(t)
        s.getSpans(0, s.length, Any::class.java).forEach { span ->
            when {
                span is android.text.style.ForegroundColorSpan || span is android.text.style.BackgroundColorSpan -> s.removeSpan(span)
                span is android.text.style.StyleSpan && span.style and android.graphics.Typeface.BOLD != 0 -> {
                    val a = s.getSpanStart(span); val b = s.getSpanEnd(span); val f = s.getSpanFlags(span)
                    s.removeSpan(span)
                    if (span.style and android.graphics.Typeface.ITALIC != 0) s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), a, b, f)
                }
            }
        }
        return q.buildUpon().setText(s).clearWindowColor().build()
    }
    /** A stream's SSA comes a line at a time ("Dialogue: …"), its drawings taken out as a file's are. */
    private class Raised(val parser: androidx.media3.extractor.text.SubtitleParser, val ssa: Boolean) : androidx.media3.extractor.text.SubtitleParser {
        override fun parse(data: ByteArray, offset: Int, length: Int, options: androidx.media3.extractor.text.SubtitleParser.OutputOptions, output: Consumer<androidx.media3.extractor.text.CuesWithTiming>) {
            if (!ssa) return parser.parse(data, offset, length, options, raised(output, false))
            val clean = withoutDrawings(String(data, offset, length, Charsets.UTF_8)).encodeToByteArray()
            parser.parse(clean, 0, clean.size, options, raised(output, true))
        }
        override fun reset() = parser.reset()
        override fun getCueReplacementBehavior() = parser.cueReplacementBehavior
    }
    private class Reading(val format: Format) : androidx.media3.extractor.text.SubtitleParser {
        private var parser: androidx.media3.extractor.text.SubtitleParser = real.create(format)
        override fun parse(data: ByteArray, offset: Int, length: Int, options: androidx.media3.extractor.text.SubtitleParser.OutputOptions, output: Consumer<androidx.media3.extractor.text.CuesWithTiming>) {
            val bytes = data.copyOfRange(offset, offset + length)
            val text = readText(bytes)
            val mime = when (subtitleKind(text)) { "vtt" -> MimeTypes.TEXT_VTT; "srt" -> MimeTypes.APPLICATION_SUBRIP; "ssa" -> MimeTypes.TEXT_SSA; "ttml" -> MimeTypes.APPLICATION_TTML; else -> null }
            if (mime == null) { parser.parse(data, offset, length, options, raised(output, format.sampleMimeType == MimeTypes.TEXT_SSA)); return }
            if (mime != format.sampleMimeType) parser = real.create(format.buildUpon().setSampleMimeType(mime).build())
            val ssa = mime == MimeTypes.TEXT_SSA
            val clean = (if (ssa) withoutDrawings(text) else text).encodeToByteArray()
            parser.parse(clean, 0, clean.size, options, raised(output, ssa))
        }
        override fun reset() = parser.reset()
        override fun getCueReplacementBehavior() = real.getCueReplacementBehavior(format)
    }
}

/** What files that aren't in UTF-8 are read as, when the person set it. */
@Volatile private var encoding: String? = null

private fun readText(b: ByteArray) = readText(b, encoding)

/**
 * Android before 7.1 knows only the certificate authorities of its day: GitHub's downloads (Let's Encrypt's ISRG Root X1)
 * and others since were "Trust anchor for certification path not found" there, so a TV on Android 6 couldn't update.
 * There, the system's own authorities and Mozilla's current list (assets/cacert.pem, from curl.se) are trusted together;
 * certificates are checked just as fully. Newer systems keep their own list alone.
 */
private fun oldAndroidTrust(context: Context): Pair<javax.net.ssl.SSLSocketFactory, javax.net.ssl.X509TrustManager>? {
    if (android.os.Build.VERSION.SDK_INT >= 25) return null
    return runCatching {
        val system = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }
            .trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        trustWith(system.acceptedIssuers.toList(), context.assets.open("cacert.pem").use { it.readBytes().decodeToString() }).also { (f, t) ->
            // What the app reaches by other ways (an extension's own page, say) trusts the same.
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(f)
            trustedByDefault(t)
        }
    }.getOrNull()
}

/** An update coming down, in the notifications: its bar, a few times a second at most; gone once it is down or stopped. */
private class UpdateBar(private val context: Context) {
    private val m = context.getSystemService(android.app.NotificationManager::class.java)
    private var at = 0L
    fun at(got: Long, whole: Long) = runCatching {
        val now = System.currentTimeMillis(); if (now - at < 700 && got != whole) return@runCatching; at = now
        if (android.os.Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(android.app.NotificationChannel("updates", "Updates", android.app.NotificationManager.IMPORTANCE_LOW))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val b = if (android.os.Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, "updates") else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        val part = if (whole > 0) (got * 100 / whole).toInt() else 0
        m.notify(9, b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(tr("Downloading the update")).setContentText(if (whole > 0) "$part%" else null)
            .setProgress(100, part, whole <= 0).setOngoing(true).setOnlyAlertOnce(true)
            .apply { if (open != null) setContentIntent(android.app.PendingIntent.getActivity(context, 1, open, android.app.PendingIntent.FLAG_IMMUTABLE)) }.build())
    }
    fun done() { runCatching { m.cancel(9) } }
}

/** Where the app's own update waits for Android's installer: kept out of the cache, and out of backups; gone once it is installed ([Updated]). */
internal fun updateApk(context: Context) = File(context.noBackupFilesDir, "update.apk")
/** What has come of an update that isn't whole yet: it goes on from there. */
internal fun updatePart(context: Context) = File(context.noBackupFilesDir, "update.part")

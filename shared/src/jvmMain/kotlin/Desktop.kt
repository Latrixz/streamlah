package com.streamlah

import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.pointer.pointerHoverIcon
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()
// Done with: Skia then draws its pixels as they are and keeps them on the graphics chip. Changeable, each frame copied them
// whole (a screen's 14 MB) and sent them again: a background behind a moving circle stuttered, and memory grew until a crash.
actual fun ImageBitmap.uploaded() = also { it.asSkiaBitmap().setImmutable() }
actual fun ImageRequest.Builder.software() = this
actual fun ImageRequest.Builder.lean() = this
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader {
    val v = matrix.values
    return org.jetbrains.skia.Image.makeFromBitmap(bitmap.asSkiaBitmap()).makeShader(
        org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.MITCHELL,
        org.jetbrains.skia.Matrix33(v[0], 0f, v[12], 0f, v[5], v[13], 0f, 0f, 1f),
    ).asComposeShader()
}

/** The app's own Compose jars: extensions' screens made with Compose run on them, in the engine ([EngineLoader]). */
fun composeJars(): List<File> = System.getProperty("java.class.path").orEmpty().split(File.pathSeparator).map(::File)
    .filter { f -> f.extension == "jar" && Regex("^(runtime|ui|foundation|animation|skiko-awt|collection|material-ripple|savedstate|lifecycle|navigationevent)-").containsMatchIn(f.name) }

/** Where a computer may keep downloads, as its system has them: StreamLah's own folder, a folder of StreamLah's in the Downloads folder and in Videos (Movies on a Mac), and folders the person chose ([chosen], the last first). Those but the first are named for each title, as people would. */
internal fun computerPlaces(os: String, home: File, own: File, chosen: List<String>, env: (String) -> String? = System::getenv): List<KeepPlace> {
    // Linux: the desktop's own folders (named in its language), from user-dirs.dirs.
    fun xdg(key: String, usual: String): File {
        val conf = File(env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".config").path, "user-dirs.dirs")
        val line = runCatching { conf.readLines() }.getOrDefault(emptyList()).firstOrNull { it.trim().startsWith("$key=") }
        val v = line?.substringAfter('=')?.trim()?.trim('"')?.replace("\$HOME", home.path)?.takeIf { it.startsWith("/") && it.trimEnd('/') != home.path.trimEnd('/') }
        return v?.let(::File) ?: File(home, usual)
    }
    val system = when {
        os.startsWith("Mac") -> listOf(File(home, "Downloads") to Folder.Downloads.label, File(home, "Movies") to Folder.Movies.label)
        os.startsWith("Win") -> listOf(File(env("USERPROFILE") ?: home.path, "Downloads") to Folder.Downloads.label, File(env("USERPROFILE") ?: home.path, "Videos") to Folder.Videos.label)
        else -> listOf(xdg("XDG_DOWNLOAD_DIR", "Downloads") to Folder.Downloads.label, xdg("XDG_VIDEOS_DIR", "Videos") to Folder.Videos.label)
    }.filter { it.first.isDirectory }.map { (f, name) -> KeepPlace(File(f, "StreamLah").path, name, shared = true) }
    val mine = chosen.map(::File).filter { it.isDirectory }.map { KeepPlace(it.path, it.name.ifEmpty { it.path }, shared = true) }
    return (listOf(KeepPlace(own.path, Folder.Own.label)) + system + mine).distinctBy { it.path }
}

/** The engine runs beside the app, as its own java process, so a source can't freeze the window. */
class DesktopPlatform(private val dir: File, private val engineJars: File, private val scope: CoroutineScope) : Platform, LineFiles, JsonFiles {
    override val isTv = false
    override val lowMemory = false
    // Anime4K: mpv draws it on the graphics chip, in an OpenGL context of its own (OffscreenGl), on a Mac, on Windows and on Linux.
    override val upscales get() = OffscreenGl.can
    // The app as packaged, or asked for (its own test), keeps a log: not in tests, whose output is their own.
    private val log = if (System.getProperty("compose.application.resources.dir") != null || System.getProperty("streamlah.log") == "1") DesktopLog(dir, APP_VERSION).also { it.start() } else null
    // Before the first client is made: each keeps the way to a proxy there was then.
    init { Proxies.install() }
    private val http = OkHttpClient.Builder().oneWayAtATime().build().let { plain -> plain.newBuilder().addInterceptor(TmdbDetour(plain)).build() }
    private var mirror = false
    override fun network(prefs: Prefs) {
        mirror = prefs.mirror
        // Secure DNS: the app asks it through Java; the engine follows its file as it changes.
        if (DesktopDns.use(prefs.dns, prefs.dnsUrl) || !proxyTold) DesktopDns.write(File(dir, "engine/dns.txt"), prefs.dns)
        val to = proxyAt(prefs.proxy)
        val relay = if (to?.socks == true || to == null && DesktopDns.on) runCatching { DnsRelay.start() }.getOrNull() else null
        if (proxyTold && to == Proxying.now && relay == Proxying.relay) return
        val outside = Proxying.outside; val before = Proxying.now
        val was = proxyTold; proxyTold = true; Proxying.now = to; Proxying.relay = relay
        // The engine follows the file as it changes; the browser is started again with it, where it runs.
        Proxies.write(File(dir, "engine/proxy.txt"), to)
        if (was && (outside != Proxying.outside || to != before)) web.proxyChanged()
    }
    private var proxyTold = false
    override val hasDns = true
    override suspend fun knownHere(host: String) = javaKnownHere(host)
    override val hasProxy = true
    internal val scripts by lazy { Scripts(http).also { it.clearance = browsing::clear; it.captcha = browsing::captcha } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?) = scripts.sky(setup, code, call, timeoutMs, ask)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.IO) { File(path).takeIf { it.isFile }?.readBytes() }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)
    override fun bars(light: Boolean, hidden: Boolean) {}
    private val web = WebHelper(scope, dir)
    override fun letInspect(on: Boolean) { web.inspectable = on }
    private val browsing = Browsing(web, scope, ::now, note = ::note) { method, params -> runCatching { Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject }.getOrNull() }
    override val checks: List<Check> get() = browsing.waiting
    override suspend fun openCheck(check: Check) = browsing.show(check)
    override suspend fun visit(url: String, agent: String?) = browsing.visit(url, agent)
    override fun passed(url: String, cookies: Map<String, String>, agent: String?) = browsing.passed(url, cookies, agent ?: AGENT)
    override suspend fun forgetSite(url: String) { siteOf(url)?.let { web.forget(it) } }
    override val runsAidoku get() = true
    override fun aidokuWorld(keep: (Map<String, String>) -> Unit) = javaAidokuWorld(scripts.world(), keep, scripts.clearance)
    override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = browsing.run(o)
    override val dom: AidokuDom get() = JsoupDom
    override suspend fun hiddenPage(script: String, lists: Filters?) = web.openWith(script, lists)
    override suspend fun siteAhead() = coroutineScope {
        launch { web.ahead() }
        // An address no extractor knows and nothing is asked of: all of them are loaded to say so, the most of what the first player takes.
        launch { runCatching { engine("""{"id":1,"method":"extract","params":{"url":"https://none.invalid/"}}""") } }; Unit
    }
    override suspend fun siteView(url: String, popups: Boolean): SiteView? {
        val page = web.openSite(AdShield.script(DesktopSiteView.TELL, popups), popups, shielded = !FilterLists.offOn(url)) ?: return null
        return DesktopSiteView(page, url, popups, own = !System.getProperty("os.name").startsWith("Mac"))
    }
    override val playsTube get() = web.lacks == null
    override suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer? = web.openTube()?.let { DesktopTube(it, url, headers, own = !System.getProperty("os.name").startsWith("Mac")) }
    override val siteLacks get() = web.lacks
    override val inside get() = web.inside
    override val docked get() = web.docked
    override fun personWaits(on: Boolean) = browsing.personWaits(on)
    // A Mac reads a page's words with Vision; Windows and Linux with Tesseract, its language's data fetched the first time.
    private val tesseract = TesseractPageWords(File(dir, "tessdata")) { url -> runCatching { send(url, emptyMap(), null).takeIf { it.ok }?.bytes }.getOrNull() }
    override val readsPictures get() = DesktopPageWords.here || tesseract.here
    override suspend fun pageGrey(path: String) = withContext(Dispatchers.IO) {
        runCatching { val raw = File(path).readBytes(); (pagePixels(raw) ?: ApplePictures.read(raw, null, null))?.let(::greyOf) }.getOrNull()
    }
    override suspend fun pageWords(path: String, lang: String?, rows: IntRange?) = if (DesktopPageWords.here) DesktopPageWords.words(path, lang, rows, ::note) else tesseract.words(path, lang, rows, ::note)
    // What Skia can't read (AVIF, HEIC), the Mac's own ImageIO does.
    override suspend fun carefulReading(path: String, lang: String?) { if (DesktopPageWords.here) DesktopPageWords.awaitReady(path, lang, ::note) }
    override suspend fun pageGrounds(path: String, words: List<PageWords>) = groundsSkia(path, words) { raw -> pagePixels(raw) ?: ApplePictures.read(raw, null, null) }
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
    override val readsOnline get() = true
    override suspend fun pageJpeg(path: String, top: Int, bottom: Int, most: Int) = pageJpegSkia(path, top, bottom, most)
    override suspend fun sendBytes(url: String, headers: Map<String, String>, body: ByteArray) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(okhttp3.RequestBody.create(null, body)).build()
        http.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    private val patient by lazy { http.newBuilder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).callTimeout(180, java.util.concurrent.TimeUnit.SECONDS).build() }
    override suspend fun sendLong(url: String, headers: Map<String, String>, body: String) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(okhttp3.RequestBody.create(null, body.encodeToByteArray())).build()
        patient.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    override suspend fun secret(name: String) = withContext(Dispatchers.IO) { File(dir, "$name.secret").takeIf { it.exists() }?.readText() }
    override suspend fun keepSecret(name: String, text: String?) { withContext(Dispatchers.IO) { val f = File(dir, "$name.secret"); if (text == null) f.delete() else { dir.mkdirs(); f.createNewFile(); f.setReadable(false, false); f.setReadable(true, true); f.writeText(text) } } }
    override val canSignIn get() = web.there
    override suspend fun signIn(name: String, url: String, back: String) = browsing.signIn(name, url, back)
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = openSocket(http, url, onText, onEnd)
    override fun openDoor(answer: suspend (String) -> String?) = openNearDoor(answer)
    override fun openFilesDoor(port: Int, answer: suspend (String) -> ByteArray?) = openFilesDoorAt(port, answer)
    override fun lanAddress() = lanHere()
    override suspend fun appendBytes(path: String, bytes: ByteArray) = appendTo(path, bytes)
    override val deviceName = System.getProperty("os.name").let { if (it.startsWith("Mac")) "Mac" else if (it.startsWith("Win")) "Windows" else "Linux" } + " · Streamlah"
    override suspend fun unzip(bytes: ByteArray, size: Int, wanted: (String) -> Boolean) = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching { java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            // Subtitles are small: nothing here may grow without end.
            while (out.size < 200) { val e = z.nextEntry ?: break; if (!e.isDirectory && wanted(e.name)) { val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < size) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) }; out += e.name to b.toByteArray() } }
        } }
        out.toList()
    }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(dir, "subtitles").apply { mkdirs() }.resolve("${System.currentTimeMillis()}-$name"); f.writeBytes(bytes); f.toURI().toString() }
    private val ids = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private var process: Process? = null

    /** CloudStream extensions' settings, as the engine keeps them; what comes from elsewhere goes in before it starts. */
    private val prefFiles by lazy {
        val at = File(dir, "engine/shared_prefs")
        PrefFiles({ at.list()?.toList().orEmpty() }, { n -> File(if ('/' in n) dir else at, n.substringAfterLast('/')).takeIf { it.isFile }?.readText(Charsets.ISO_8859_1) },
            { n, t -> val f = File(if ('/' in n) dir else at, n.substringAfterLast('/')); f.parentFile.mkdirs(); f.writeText(t, Charsets.ISO_8859_1) }, "/engine-prefs-waiting.json")
    }
    override suspend fun extensionPrefs() = withContext(Dispatchers.IO) { runCatching { prefFiles.all() }.getOrNull() }
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
        // The engine running sets them itself, so the extension has them at once; else they go into its files before it starts.
        if (process?.isAlive == true && prefsTaken(runCatching { engine(setPrefsCall(store, values)) }.getOrDefault(""))) {
            withContext(Dispatchers.IO) { synchronized(this@DesktopPlatform) { runCatching { prefFiles.applied(store, values.keys) } } }; return true
        }
        return withContext(Dispatchers.IO) { synchronized(this@DesktopPlatform) { prefFiles.set(store, values, process?.isAlive == true) } }
    }
    @Synchronized private fun process(): Process = process?.takeIf { it.isAlive } ?: run {
        runCatching { prefFiles.beforeStart() }
        // A packaged app has no java of its own to call: it starts itself as the engine.
        val java = File(System.getProperty("java.home"), if (System.getProperty("os.name").startsWith("Win")) "bin/java.exe" else "bin/java")
        // The launcher itself: on Linux the process says it is java, and the launcher is bin/StreamLah beside lib/app/resources.
        val linuxLauncher = System.getProperty("compose.application.resources.dir")?.let { File(it, "../../../bin/StreamLah").canonicalFile }?.takeIf { onLinux && it.canExecute() }
        val self = linuxLauncher?.path ?: ProcessHandle.current().info().command().orElse("")
        val heap = engineHeapMb(computerMemory())
        val line = if (java.exists() && engineJars.listFiles().orEmpty().any { it.extension == "jar" }) listOf(java.path, "-Xmx${heap}m", "-Dfile.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), EngineLoader::class.java.name, engineJars.path, File(dir, "engine").path) else listOf(self, "--engine", File(dir, "engine").path)
        ProcessBuilder(line).apply {
            fresh()
            // Started as itself, the engine has the app's -Xmx700m from its launcher: _JAVA_OPTIONS comes after it, and wins.
            environment()["_JAVA_OPTIONS"] = listOfNotNull(environment()["_JAVA_OPTIONS"], engineJavaOptions(heap)).joinToString(" ")
        }
            .redirectError(System.getenv("STREAMLAH_ENGINE_LOG")?.let { ProcessBuilder.Redirect.appendTo(File(it)) } ?: if (log != null) ProcessBuilder.Redirect.PIPE else ProcessBuilder.Redirect.DISCARD).start().also { p ->
                process = p
                if (System.getenv("STREAMLAH_ENGINE_LOG") == null) log?.engine(p)
                Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
                Thread { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine(::onLine)
                    // Which extension it was at: said before those waiting are told, which forgets it.
                    asked.values.toList().takeIf { it.isNotEmpty() }?.let { log?.line("The engine ended while: " + it.take(12).joinToString("; ")) }
                    waiting.values.forEach { it.completeExceptionally(IOException("The engine stopped")) }; waiting.clear() }.apply { isDaemon = true }.start()
            }
    }
    private val idAt = Regex("\"id\":(\\d+)")
    private fun onLine(line: String) {
        if (line.startsWith("{\"event\"")) {
            val o = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
            scope.launch { if (line.contains("\"webRequest\"")) browsing.event(o) else own.event(o) }
            return
        }
        val id = idAt.find(line.take(40))?.groupValues?.get(1)?.toInt() ?: return
        waiting.remove(id)?.complete(line)
    }
    override suspend fun engine(request: String): String = withContext(Dispatchers.IO) {
        val id = ids.getAndIncrement(); val done = CompletableDeferred<String>(); waiting[id] = done
        if (log != null && !hidden) asked[id] = asked(request)
        try {
            val p = process()
            synchronized(p) { p.outputStream.write((request.replaceFirst("\"id\":1", "\"id\":$id") + "\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush() }
            done.await()
        } finally { asked.remove(id) }
    }
    /** What the engine is asked and hasn't answered, said in the log should it stop: which extension it was at. */
    private val asked = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private fun asked(request: String): String = runCatching {
        val o = Json.parseToJsonElement(request).jsonObject
        val params = o["params"] as? JsonObject
        // Manga's own request is inside.
        val inner = (params?.get("request") as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val method = inner?.get("method")?.jsonPrimitive?.contentOrNull?.let { "manga $it" } ?: o["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val p = (inner?.get("params") as? JsonObject) ?: params
        fun str(k: String) = (p?.get(k) as? JsonPrimitive)?.contentOrNull
        listOfNotNull(method, str("provider") ?: str("source")?.take(60), (str("plugin") ?: str("path"))?.substringAfterLast('/').orEmpty().substringAfterLast('\\').ifEmpty { null }).joinToString(" ")
    }.getOrDefault("?")
    /** Manga extensions run in the engine's process, where the engine's folder has the manga host (lib/manga). */
    override val reads get() = File(engineJars, "manga").isDirectory
    override val readsJars = true
    override val converts = true
    override suspend fun manga(request: String): String? {
        if (!reads) return null
        val line = engine(buildJsonObject { put("id", 1); put("method", "manga"); putJsonObject("params") { put("request", request) } }.toString())
        val o = Json.parseToJsonElement(line).jsonObject
        return (o["result"] ?: o["error"]?.let { e -> buildJsonObject { put("error", (e as? JsonObject)?.get("message") ?: e) } })?.toString()
    }
    private val saver by lazy { Saver(http) { null } }
    override val caster: Caster? by lazy { DesktopCaster(CastRelay { saver.clientFor(it) }) }
    private suspend fun relay(url: String, headers: Map<String, String>, of: String, always: Boolean = false) = engineRelay(::engine, url, headers, of, always)
    override suspend fun keptSize(stream: Stream, most: Int, wants: (String, String) -> Boolean) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.size(relay(stream.url, h, stream.url) ?: stream.url, stream.type == "M3U8", h, most, wants) }
    override suspend fun listInside(stream: Stream) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.inside(relay(stream.url, h, stream.url) ?: stream.url, h) }
    override suspend fun pace(stream: Stream, most: Int, bytes: Long) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.pace(relay(stream.url, h, stream.url) ?: stream.url, stream.type == "M3U8", h, most, bytes) }
    override suspend fun streamHead(stream: Stream, most: Int) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.head(relay(stream.url, h, stream.url) ?: stream.url, h, most) }
    override suspend fun <T> readingAt(path: String, use: (ReadAt) -> T) = fileAt(path, use)
    override suspend fun fileHead(path: String, most: Int) = withContext(Dispatchers.IO) { runCatching { java.io.File(path).inputStream().use { it.readNBytes(most) } }.getOrNull() }
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit) =
        saver.save((if (stream.plain) null else relay(stream.url, requestHeaders(stream.headers, emptyMap(), AGENT), stream.url)) ?: stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), java.io.File(dir), name, most, parts, wants, told).path
    override suspend fun saveText(text: Subtitle, of: Stream, path: String) = withContext(Dispatchers.IO) {
        // A source may keep its subtitles unreadable, and make them out as they come.
        val client = saver.clientFor(of.url); val by = relay(text.url, requestHeaders(subtitleHeaders(text.headers, of.headers, emptyList()).first(), emptyMap(), AGENT), of.url) ?: text.url
        subtitleHeaders(text.headers, of.headers, emptyList()).any { h -> runCatching {
            client.newCall(Request.Builder().url(by).apply { requestHeaders(h, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (!r.isSuccessful) false else { val b = r.body.bytes(); if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true } } }
        }.getOrDefault(false) }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).deleteRecursively() } }
    override suspend fun joinSaved(path: String, name: String) = withContext(Dispatchers.IO) { joinKept(java.io.File(path).parentFile, name)?.path }
    override suspend fun filesIn(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles().orEmpty().filter { it.isFile }.map { it.path } }
    override suspend fun filesUnder(dir: String) = withContext(Dispatchers.IO) { filesOf(java.io.File(dir)) }
    override suspend fun moveFile(from: String, to: String) = withContext(Dispatchers.IO) { runCatching { File(to).parentFile?.mkdirs(); java.nio.file.Files.move(File(from).toPath(), File(to).toPath()); true }.getOrDefault(false) }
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
            }
            true
        }.getOrElse { e -> dst.deleteRecursively(); if (e is kotlinx.coroutines.CancellationException) throw e; false }
        ok
    }
    override suspend fun deleteIfEmpty(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).let { if (it.isDirectory && it.list().isNullOrEmpty()) it.delete() } } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles()?.sumOf { it.length() } ?: 0L }
    override fun fileThere(path: String) = java.io.File(path).let { it.isFile && it.length() > 0 }
    override suspend fun fileOpens(path: String) = withContext(Dispatchers.IO) { runCatching { java.io.File(path).inputStream().use { it.read() >= 0 } }.getOrDefault(false) }
    override fun folderThere(path: String) = java.io.File(path).isDirectory
    // A download's folder is made as it begins; a place only offered (in Downloads, Videos) isn't until something is kept in it: the nearest folder there is tells.
    override fun freeBytes(path: String) = runCatching { File(path).let { f -> if (places().none { it.path == path }) f.mkdirs(); generateSequence(f.absoluteFile) { it.parentFile }.first { it.isDirectory }.usableSpace } }.getOrDefault(-1L)
    override val memoryBytes: Long get() = runCatching { (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize }.getOrDefault(0L)
    override suspend fun fetchTo(url: String, path: String, total: Long, told: (Long) -> Boolean) = fetchResuming(http, url, path, total, told)
    override suspend fun sha256Of(path: String) = sha256File(path)
    // llama.cpp's llama-server: models run on this computer. A Mac's in native/ (tools/llama.sh); Windows' (x64) llama.cpp's own
    // build, fetched with the first model (WindowsLlama). None on Linux yet.
    override val deviceAi: DeviceAi? by lazy {
        val d = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
        val os = System.getProperty("os.name")
        when {
            os.startsWith("Win") -> if (System.getProperty("os.arch").let { it == "amd64" || it == "x86_64" })
                LlamaServer(null, dir, http, scope, WindowsLlama(dir, File(System.getProperty("java.home"), "bin"), d) { mirror }) else null
            os.startsWith("Mac") -> File(d, "llama-server").takeIf { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }?.let { LlamaServer(it, dir, http, scope) }
            else -> null
        }
    }
    /** The folders of the person's own that were chosen, the last first. */
    private val chosenFile get() = File(dir, "folders.txt")
    private fun chosen() = runCatching { chosenFile.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
    override fun places() = computerPlaces(System.getProperty("os.name").orEmpty(), File(System.getProperty("user.home")), File(dir, "downloads"), chosen())
    override fun mayKeep(place: KeepPlace) { runCatching { File(place.path).mkdirs() } }
    override val canPickFolder get() = true
    /** A folder chosen in the system's own panel; null where none was. On the window's thread. */
    private fun askFolder(title: String): File? = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) {
        // A Mac's own panel, choosing folders rather than files.
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try { val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD); d.isVisible = true; d.file?.let { File(d.directory, it) } }
        finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
    } else {
        val c = javax.swing.JFileChooser(File(System.getProperty("user.home"))).apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; dialogTitle = title }
        if (c.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) c.selectedFile else null
    }
    // The system's folder for videos: Movies on a Mac, Videos elsewhere.
    override val deviceFiles: DeviceFiles? by lazy {
        val home = File(System.getProperty("user.home")); val os = System.getProperty("os.name").orEmpty()
        val videos = if (os.startsWith("Mac")) File(home, "Movies") else if (os.startsWith("Win")) File(System.getenv("USERPROFILE") ?: home.path, "Videos") else File(home, "Videos")
        DesktopVideos(this, videos, File(dir, "device-folders.txt"), scope) { told -> javax.swing.SwingUtilities.invokeLater { told(askFolder(tr("Add a folder"))) } }
    }
    @Composable override fun takesFolders(onDrop: (List<String>) -> Unit) = foldersDropped(onDrop = onDrop)
    @Composable override fun takesFiles(onDrop: (List<String>) -> Unit) = foldersDropped(any = true, onDrop)
    override val songFiles: SongFiles? by lazy {
        val home = File(if (System.getProperty("os.name").orEmpty().startsWith("Win")) System.getenv("USERPROFILE") ?: System.getProperty("user.home") else System.getProperty("user.home"))
        DesktopSongs(this, File(home, "Music"), DesktopVideos(this, File(home, "Music"), File(dir, "song-folders.txt"), scope) { told -> javax.swing.SwingUtilities.invokeLater { told(askFolder(tr("Add a folder"))) } },
            File(home, "Music/Music").takeIf { System.getProperty("os.name").orEmpty().startsWith("Mac") })
    }
    override fun pickFolder(onPicked: (KeepPlace?) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val f = askFolder(tr("Choose another folder"))
            if (f != null) scope.launch {
                val ok = withContext(Dispatchers.IO) { f.isDirectory && f.canWrite() && runCatching { chosenFile.writeText((listOf(f.path) + chosen().filter { it != f.path }).take(4).joinToString("\n")) }.isSuccess }
                onPicked(if (ok) places().firstOrNull { it.path == f.path } else null)
            }
        }
        return true
    }
    override fun showFolder(path: String) = runCatching {
        val f = File(path).apply { mkdirs() }
        val os = System.getProperty("os.name").orEmpty()
        ProcessBuilder(when { os.startsWith("Mac") -> listOf("open", f.path); os.startsWith("Win") -> listOf("explorer", f.path); else -> listOf("xdg-open", f.path) }).start(); true
    }.getOrDefault(false)
    override fun opensElsewhere(path: String) = File(path).isFile
    // The system's own app for it (QuickTime, Films & TV, VLC where it is the one chosen).
    override fun openElsewhere(path: String, name: String) = runCatching {
        val f = File(path); val os = System.getProperty("os.name").orEmpty()
        if (os.startsWith("Mac")) ProcessBuilder("open", f.path).start()
        else if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) java.awt.Desktop.getDesktop().open(f)
        else ProcessBuilder("xdg-open", f.path).start()
        true
    }.getOrDefault(false)
    override fun showsWhere(path: String) = File(path).exists()
    // A file chosen in Finder or Explorer; elsewhere its folder opened.
    override fun showWhere(path: String) = runCatching {
        val f = File(path); val os = System.getProperty("os.name").orEmpty()
        if (f.isDirectory) return showFolder(f.path)
        ProcessBuilder(when { os.startsWith("Mac") -> listOf("open", "-R", f.path); os.startsWith("Win") -> listOf("explorer", "/select,${f.path}"); else -> listOf("xdg-open", f.parent) }).start(); true
    }.getOrDefault(false)
    override suspend fun clockOff(url: String) = withContext(Dispatchers.IO) {
        runCatching { orMirror(url, mirror) { u -> http.newBuilder().cache(null).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(u).head().build()).execute().use { r -> r.headers.getDate("Date")?.let { now() - it.time } } } }.getOrNull()
    }
    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) { val patience = currentCoroutineContext()[Patience]; orMirror(url, mirror) { u -> if (patience != null) fetchPatiently(http, u, patience.ms) else http.newCall(Request.Builder().url(u).build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() } } }
    override suspend fun follow(url: String) = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
        var at = url
        // Step by step, so a step that leads to GitHub can go by its mirror; the address stays GitHub's.
        repeat(8) {
            // Short-link sites leave what isn't a browser waiting.
            val (done, text) = orMirror(at, mirror) { u ->
                client.newCall(Request.Builder().url(u).header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36").build()).execute().use { r ->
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
        val out = File(File(dir, "plugins").apply { mkdirs() }, name)
        orMirror(url, mirror) { u -> http.newCall(Request.Builder().url(u).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); out.outputStream().use { r.body.byteStream().copyTo(it) } } }
        out.path
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { File(path).delete() } }
    override fun pagePath(name: String) = pageIn(File(dir, "manga-pages"), name)
    override suspend fun writeBytes(path: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(path); f.parentFile?.mkdirs(); val t = File("$path.tmp"); t.writeBytes(bytes); java.nio.file.Files.move(t.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); Unit }
    override val pluginDir: String get() = File(dir, "plugins").path
    override fun dataPath(name: String): String = File(dir, name).path
    override suspend fun read(name: String) = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.exists() }?.readText() }
    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) { synchronized(writing) {
        dir.mkdirs(); val t = File(dir, "$name.tmp"); t.parentFile?.mkdirs(); if (goesThrough(name)) t.writeThrough(text) else t.writeText(text)
        inPlace(t, name)
    } }
    override suspend fun <T> readLines(name: String, take: (Sequence<String>) -> T): T? = withContext(Dispatchers.IO) { linesOf(File(dir, name), take) }
    // A long one keeps only its own file's writers waiting, not every other's.
    override suspend fun writeLines(name: String, lines: Sequence<String>) = withContext(Dispatchers.IO) { val to = File(dir, name); oneWriter(to) {
        val t = File(dir, "$name.tmp"); t.parentFile?.mkdirs(); t.writeLines(lines, goesThrough(name))
        inPlace(t, name)
    } }
    override suspend fun <T> writeJson(name: String, json: kotlinx.serialization.json.Json, of: kotlinx.serialization.KSerializer<T>, what: T) = withContext(Dispatchers.IO) { synchronized(writing) {
        dir.mkdirs(); val t = File(dir, "$name.tmp"); t.parentFile?.mkdirs(); t.writeJson(json, of, what, goesThrough(name))
        inPlace(t, name)
    } }
    private fun inPlace(t: File, name: String) = putInPlace(t, File(dir, name), name)
    private val writing = Any()
    override fun now() = System.currentTimeMillis()
    // The icon: the window's (Windows' and Linux's taskbar) and the Mac's Dock, while it runs; the installed files keep Classic's.
    override val iconChoice get() = true
    override val christmasIcon get() = true
    /** The icon shown ([AppIcon.id] or [CHRISTMAS_ICON]): the window takes its picture from it (Main.kt). */
    val iconShown = mutableStateOf(AppIcon.Classic.id)
    override fun showIcon(icon: String) {
        if (iconShown.value == icon) return
        iconShown.value = icon
        if (onMac) runCatching { iconPicture(icon, mac = true)?.let { java.awt.Taskbar.getTaskbar().iconImage = it } }
    }
    /** [icon]'s picture (desktopApp's resources): a window's, or the Dock's (with the Mac's margin and shadow). */
    fun iconPicture(icon: String, mac: Boolean = false): java.awt.image.BufferedImage? = runCatching {
        val name = if (icon == AppIcon.Classic.id && !mac) "/icon.png" else "/icons/$icon${if (mac) "-mac" else ""}.png"
        DesktopPlatform::class.java.getResourceAsStream(name)?.use { javax.imageio.ImageIO.read(it) }
    }.getOrNull()
    override fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    override fun todayAt() = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", java.util.Locale.US).format(java.util.Date())
    override val language: String get() = java.util.Locale.getDefault().toLanguageTag()
    override val voice: Voice? by lazy { OnlineVoice(desktopVoice(), DesktopSound(), File(System.getProperty("java.io.tmpdir"), "streamlah-voice")) { java.util.Locale.getDefault().toLanguageTag() } }
    override fun freshZone() = zoneAgain()
    override val hour12 by lazy { computer12() }
    override val hour get() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    private val backs = mutableStateListOf<() -> Unit>()
    fun back() { backs.lastOrNull()?.invoke() }
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val latest by rememberUpdatedState(onBack)
        if (enabled) DisposableEffect(Unit) { val f = { latest() }; backs += f; onDispose { backs -= f } }
    }
    // The window itself becomes the small one, over the others: Main.kt makes it so.
    override val canFloat = true
    override var floating by mutableStateOf(false)
    override fun float() { floating = true }
    override fun unfloat() { floating = false }
    /** The app's window, for moving it from within (Main.kt sets it). */
    var window: java.awt.Window? = null
        set(v) { field = v; web.window = v }
    /** While a private space is open: the window left out of screenshots, recordings and screen sharing (Mac and Windows). */
    override fun secure(on: Boolean) { hidden = on; macUnshared(on); window?.let { windowsUnshared(it, on) } }
    // A private space open: what the engine was asked stays out of the log.
    @Volatile private var hidden = false
    override fun note(text: String) { log?.line("extension: $text") }
    private var dragFrom: Pair<java.awt.Point, java.awt.Point>? = null
    /** Windows' small window has no frame, so no edges of the system's: these are drawn in it (STREAMLAH_EDGES=1 tries them elsewhere). */
    private val ownEdges = System.getProperty("os.name").startsWith("Win") || System.getenv("STREAMLAH_EDGES") == "1"
    @Composable override fun SmallWindowEdges(modifier: Modifier) {
        if (!ownEdges) return
        val w = window ?: return
        androidx.compose.foundation.layout.Box(modifier) {
            // Where it is held: which sides follow the mouse (-1 the left or top, 1 the right or bottom, 0 neither).
            for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to -1, -1 to 1, 1 to 1)) {
                val cursor = java.awt.Cursor(when (x to y) { -1 to 0 -> java.awt.Cursor.W_RESIZE_CURSOR; 1 to 0 -> java.awt.Cursor.E_RESIZE_CURSOR; 0 to -1 -> java.awt.Cursor.N_RESIZE_CURSOR; 0 to 1 -> java.awt.Cursor.S_RESIZE_CURSOR
                    -1 to -1 -> java.awt.Cursor.NW_RESIZE_CURSOR; 1 to -1 -> java.awt.Cursor.NE_RESIZE_CURSOR; -1 to 1 -> java.awt.Cursor.SW_RESIZE_CURSOR; else -> java.awt.Cursor.SE_RESIZE_CURSOR })
                val thick = 8.dp; val corner = 16.dp
                val place = when { x != 0 && y != 0 -> Modifier.size(corner); x != 0 -> Modifier.width(thick).fillMaxHeight().padding(vertical = corner); else -> Modifier.height(thick).fillMaxWidth().padding(horizontal = corner) }
                val at = when (x to y) { -1 to 0 -> Alignment.CenterStart; 1 to 0 -> Alignment.CenterEnd; 0 to -1 -> Alignment.TopCenter; 0 to 1 -> Alignment.BottomCenter
                    -1 to -1 -> Alignment.TopStart; 1 to -1 -> Alignment.TopEnd; -1 to 1 -> Alignment.BottomStart; else -> Alignment.BottomEnd }
                var from by remember { mutableStateOf<Pair<java.awt.Point, java.awt.Rectangle>?>(null) }
                androidx.compose.foundation.layout.Box(Modifier.align(at).then(place).pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon(cursor)).pointerInput(x, y) {
                    detectDragGestures(onDragStart = { from = (java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures) to w.bounds }, onDragEnd = { from = null }) { c, _ ->
                        c.consume()
                        val (mouse, was) = from ?: return@detectDragGestures
                        val now = java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                        w.bounds = smallResized(was, now.x - mouse.x, now.y - mouse.y, x, y, (shown?.ratio ?: (16f / 9f)).toDouble())
                    }
                })
            }
        }
    }
    // By where the mouse is on the screen, so the screen's own scale doesn't matter.
    override fun dragWindow(start: Boolean) {
        val w = window ?: return; val at = java.awt.MouseInfo.getPointerInfo()?.location ?: return
        if (start) { dragFrom = at to w.location; return }
        val (mouse, was) = dragFrom ?: return
        w.setLocation(was.x + at.x - mouse.x, was.y + at.y - mouse.y)
    }
    /**
     * In VLC, PotPlayer, mpv or IINA (OtherPlayers): the one chosen, else the first there is. A stream that needs more than a referer and
     * an agent goes to VLC and PotPlayer through the engine's relay. Back as the player closes, with no word of where it stopped.
     */
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit): Boolean {
        if (stream.drm) return false
        val all = OtherPlayers.found()
        val p = all.firstOrNull { it.id == player } ?: all.firstOrNull() ?: return false
        scope.launch(Dispatchers.IO) {
            val headers = if (stream.headers.isEmpty()) emptyMap() else requestHeaders(stream.headers, emptyMap(), AGENT)
            val plain = headers.keys.all { it.equals("User-Agent", true) || it.equals("Referer", true) }
            fun reach(url: String) = if (url.startsWith("file:")) localPath(url) else url
            val url = if (!stream.url.startsWith("http") || plain || p.id == "mpv" || p.id == "iina") reach(stream.url) else relay(stream.url, headers, stream.url, true) ?: stream.url
            // Fetched here first, as the built-in player does: VLC and PotPlayer take only files (an address became "file:////https%3A//…"),
            // and a source's subtitles may want its headers or be made out by the relay. One not fetched goes to mpv and IINA as its address.
            val made = mutableListOf<String>()
            val subs = subtitles.distinctBy { it.url }.mapIndexedNotNull { i, s -> if (!s.url.startsWith("http")) reach(s.url) else subtitleFile(s, stream, i)?.also { made += it } ?: s.url.takeIf { p.id == "mpv" || p.id == "iina" } }
            val run = runCatching { ProcessBuilder(OtherPlayers.command(p, url, title, atMs, subs, headers))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.onFailure { System.err.println("${p.name} wasn't opened: $it") }.getOrNull()
            run?.waitFor()
            made.forEach { File(it).delete() }
            withContext(Dispatchers.Main) { onBack(0, 0) }
        }
        return true
    }
    /** [s] kept as a file of its own for another player, named by what it is (srt, vtt, ass), or null where it couldn't be fetched. */
    private suspend fun subtitleFile(s: Subtitle, of: Stream, n: Int): String? {
        val d = File(dir, "subtitles").apply { mkdirs() }
        val f = File(d, "elsewhere-$n.part")
        if (!saveText(s, of, f.path)) return null
        val text = runCatching { readText(f.readBytes(), null) }.getOrNull() ?: return null
        val kind = subtitleKind(text) ?: s.kind ?: s.url.substringBefore('?').substringAfterLast('.', "srt").takeIf { it.length in 2..4 } ?: "srt"
        // Named for the language too: VLC shows a track by its file's name.
        val name = s.lang.ifBlank { "subtitle" }.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(40)
        val out = File(d, "${System.currentTimeMillis()}-$n-$name.${if (kind == "ssa") "ass" else kind}")
        f.delete(); out.writeText(text)
        return out.path
    }
    private val music by lazy { MpvAudio({ JvmMpv.make() }, "StreamLah/$APP_VERSION", desktopControls(), host = JvmHost(http, File(dir, "subtitles"))) }
    override fun audio(): AudioOut? = music
    override fun audioBeside(): AudioOut? = music.beside()
    override suspend fun loop(name: String, sound: ByteArray): SoundLoop? = desktopLoop(name, sound)
    // As on a phone, its small ones for old computers (a user with a slow Windows one); no more than a quarter of the computer's memory.
    override val buffers = readAheads(memoryBytes / 1_048_576)
    override val metered = false
    // TorrServer, beside the app as a program of its own (tools/torrserver.sh puts it in native/): on a free port of this
    // computer's own, with a key made anew each time, handed over in its environment where other programs don't see it.
    private val torrServer: File? by lazy {
        val d = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
        File(d, if (System.getProperty("os.name").startsWith("Win")) "torrserver.exe" else "torrserver").takeIf { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }
    }
    override val torrents get() = torrServer != null
    private var torr: Pair<Process, TorrentServer>? = null
    private val torrLock = kotlinx.coroutines.sync.Mutex()
    override suspend fun torrentServer(): TorrentServer? = torrLock.withLock { withContext(Dispatchers.IO) {
        torr?.takeIf { it.first.isAlive }?.let { return@withContext it.second }
        val program = torrServer ?: return@withContext null
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val keep = File(dir, "torrents").apply { mkdirs() }
        val p = ProcessBuilder(program.path, "-p", "$port", "-d", keep.path).directory(keep).redirectErrorStream(true)
            // What it says names the torrents played (a private space's too): kept only where asked for (STREAMLAH_TORRENT_LOG), and the old log goes.
            .redirectOutput(System.getenv("STREAMLAH_TORRENT_LOG")?.let { ProcessBuilder.Redirect.appendTo(File(it)) } ?: ProcessBuilder.Redirect.DISCARD).also { File(keep, "server.log").delete() }
            .apply { environment()["TORRSERVER_AUTH_TOKEN"] = token }.start()
        Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
        val server = TorrentServer("http://127.0.0.1:$port", token)
        // It answers once it is up.
        repeat(50) {
            if (!p.isAlive) return@withContext null
            if (runCatching { http.newCall(Request.Builder().url("${server.url}/echo").build()).execute().use { it.isSuccessful } }.getOrDefault(false)) { torr = p to server; return@withContext server }
            delay(200)
        }
        p.destroy(); null
    } }
    override suspend fun reach(stream: Stream): Reach = withContext(Dispatchers.IO) {
        try {
            val ask = Request.Builder().url(stream.url).apply { requestHeaders(stream.headers, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) }; if (stream.type != "M3U8" && stream.type != "DASH") header("Range", "bytes=0-1023") }.build()
            val call = asking.newCall(ask)
            runInterruptible { call.execute() }.use { reachOf(it.code, it.header("Content-Type")) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    }
    // As long as the check waits in all (REACH_MS), not OkHttp's 10 s between bytes: a resolver's answer comes after 6 to 14 s.
    private val asking by lazy { http.newBuilder().callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).readTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build() }
    override val hasMobile = false
    override suspend fun players() = withContext(Dispatchers.IO) { OtherPlayers.found().map { it.id to it.name } }
    override val hasTouch = false
    override suspend fun pictureBytes() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache?.bytes() ?: 0L }
    override suspend fun clearPictures() { withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).let { it.diskCache?.empty(); it.memoryCache?.clear() } } }
    override suspend fun sweepPictures() { withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache?.sweep(System.currentTimeMillis() - 3_600_000) } }
    override val pagesDirs get() = listOf(File(dir, "manga-pages").path, File(dir, "engine/cache/manga-pages").path)
    override val version = APP_VERSION
    override val updatesFrom: String? get() = System.getProperty("streamlah.updates")
    private val onMac = System.getProperty("os.name").startsWith("Mac")
    private val onLinux = System.getProperty("os.name").startsWith("Linux")
    /** The AppImage this runs from, if it does: the one file a Linux update replaces. */
    private val appImage get() = System.getenv("APPIMAGE")?.let { java.io.File(it) }?.takeIf { it.isFile }
    private val linuxArch = if (System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }) "arm64" else "x64"
    override fun updateFile(names: List<String>) = names.firstOrNull {
        if (onMac) Regex("streamlah-macos-.*\\.zip").matches(it)
        else if (onLinux) appImage != null && Regex("streamlah-linux-$linuxArch-.*\\.AppImage").matches(it)
        else Regex("streamlah-windows-x64-.*\\.zip").matches(it)
    }
    /** The update in pieces or whole, going on where it stopped; what comes is kept in [part] meanwhile. */
    private fun fetch(r: Release, part: java.io.File) = UpdateFetch(http, r, part, "StreamLah/$APP_VERSION")
    /** This app as it is installed: a Mac's .app, or on Windows a folder that is StreamLah's own as it was unpacked (its exe, app\StreamLah.cfg and runtime). Null where it isn't one (run from its source). */
    private val installed: String? get() {
        val self = ProcessHandle.current().info().command().orElse("")
        return if (onMac) self.substringBefore("/Contents/MacOS/", "").takeIf { it.endsWith(".app") }
            else java.io.File(self).parentFile?.takeIf { java.io.File(it, "StreamLah.exe").isFile && java.io.File(it, "app/StreamLah.cfg").isFile && java.io.File(it, "runtime").isDirectory }?.path
    }
    /** An AppImage is one packed file with no list of what is in it: it comes down whole. */
    override suspend fun updateTakes(r: Release): Long? = withContext(Dispatchers.IO) {
        if (onLinux) null else installed?.let { fetch(r, java.io.File(java.io.File(System.getProperty("java.io.tmpdir"), "streamlah-update"), "new.part")).size(InstalledFolder(java.io.File(it))) }
    }
    /** Linux: the new AppImage beside the old one, then in its place (a running file can be replaced there), and opened. */
    private fun updateAppImage(r: Release, told: (Long, Long) -> Unit, ready: () -> Unit): String? {
        val now = appImage ?: return cantUpdateHere()
        val dir = now.parentFile ?: return cantUpdateHere()
        if (!dir.canWrite()) return cantWriteHere()
        val next = java.io.File(dir, ".${now.name}.new")
        fetch(r, java.io.File(dir, ".${now.name}.part")).get(null, next, told)
        ready()
        next.setExecutable(true, false)
        if (!next.renameTo(now)) { next.delete(); return cantWriteHere() }
        // The engine and the web helper go first; the new version starts once this one is gone (else it would hand itself to it).
        ProcessHandle.current().descendants().forEach { it.destroy() }
        ProcessBuilder("/bin/sh", "-c", "while kill -0 ${ProcessHandle.current().pid()} 2>/dev/null; do sleep 0.2; done; exec \"$0\"", now.path).apply { fresh() }.inheritIO().start()
        Thread { Thread.sleep(2500); Runtime.getRuntime().halt(0) }.apply { isDaemon = true }.start()
        kotlin.system.exitProcess(0)
    }

    /** The new one comes down beside the app; once this one has closed, a small script puts it in its place and opens it. */
    override suspend fun update(r: Release, told: (Long, Long) -> Unit, ready: () -> Unit): String? = withContext(Dispatchers.IO) {
        if (onLinux) return@withContext updateAppImage(r, told, ready)
        val home = installed
        if (home.isNullOrEmpty()) return@withContext cantUpdateHere()
        if (!java.io.File(home).parentFile.canWrite()) return@withContext cantWriteHere()
        val work = java.io.File(System.getProperty("java.io.tmpdir"), "streamlah-update").apply { mkdirs() }
        // What an earlier update left goes, but for what had come of this one (new.part).
        work.listFiles().orEmpty().filter { !it.name.startsWith("new.part") }.forEach { it.deleteRecursively() }
        val zip = java.io.File(work, "new.zip")
        fetch(r, java.io.File(work, "new.part")).get(InstalledFolder(java.io.File(home)), zip, told)
        ready()
        val out = java.io.File(work, "new").apply { mkdirs() }
        if (onMac) { if (ProcessBuilder("/usr/bin/ditto", "-x", "-k", zip.path, out.path).start().waitFor() != 0) return@withContext tr("The update didn't download") }
        else java.util.zip.ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; val f = java.io.File(out, e.name); if (!f.canonicalPath.startsWith(out.canonicalPath)) continue; if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); f.outputStream().use { z.copyTo(it) } } } }
        val pid = ProcessHandle.current().pid()
        if (onMac) {
            val app = out.listFiles()?.firstOrNull { it.name.endsWith(".app") } ?: return@withContext tr("The update didn't download")
            val script = java.io.File(work, "swap.sh")
            script.writeText("""#!/bin/sh
while /usr/bin/pgrep -f "$home/Contents/MacOS/" >/dev/null; do sleep 0.3; done
rm -rf "$home.old"
mv "$home" "$home.old" && /usr/bin/ditto "${app.path}" "$home" && rm -rf "$home.old" || { rm -rf "$home"; mv "$home.old" "$home"; }
/usr/bin/xattr -cr "$home"
/usr/bin/open "$home"
""")
            ProcessBuilder("/bin/sh", "-c", "nohup /bin/sh '${script.path}' >/dev/null 2>&1 &").start().waitFor()
        } else {
            val app = out.listFiles()?.firstOrNull { java.io.File(it, "StreamLah.exe").exists() } ?: return@withContext tr("The update didn't download")
            val script = java.io.File(work, "swap.cmd")
            // Only the app's own parts are replaced (app, runtime, the exe): never the folder as a whole, which a person may
            // have unpacked into one holding other things (their downloads, AppData, StreamLah's own data), and a mirror of it
            // would delete all of those.
            val copy = "/MIR /R:20 /W:1 /NFL /NDL /NJH /NJS /NP >nul"
            script.writeText("@echo off\r\n:wait\r\ntasklist /FI \"PID eq $pid\" | find \"$pid\" >nul && (timeout /t 1 /nobreak >nul & goto wait)\r\n" +
                "robocopy \"${app.path}\\app\" \"$home\\app\" $copy\r\n" +
                "robocopy \"${app.path}\\runtime\" \"$home\\runtime\" $copy\r\n" +
                "copy /y \"${app.path}\\StreamLah.exe\" \"$home\\StreamLah.exe\" >nul\r\n" +
                "start \"\" \"$home\\StreamLah.exe\"\r\n")
            // Started with /b: no window of its own. /min opened one (cmd /K) that stayed open, minimised, after the swap;
            // started as it is, it is no longer the app's child, so the descendants ended below don't take it with them.
            ProcessBuilder("cmd", "/c", "start", "\"\"", "/b", script.path).start()
        }
        delay(400)
        // Its engine and player go with it; should anything hold the way out, it goes regardless.
        ProcessHandle.current().descendants().forEach { it.destroy() }
        Thread { Thread.sleep(2500); Runtime.getRuntime().halt(0) }.apply { isDaemon = true }.start()
        kotlin.system.exitProcess(0)
    }
    // A window that stops answering is written down, with what each thread was doing, so a freeze can be found from its report.
    private val hangs get() = File(dir, "hangs")
    private fun hangLines() = hangs.listFiles().orEmpty().sortedBy { it.name }.takeLast(3).flatMap { f -> runCatching { f.readLines() }.getOrDefault(emptyList()) }
    override suspend fun logs() = withContext(Dispatchers.IO) { (hangLines() + log?.text(1500).orEmpty()).takeLast(1500) }
    override suspend fun logText() = withContext(Dispatchers.IO) { (hangLines() + log?.text().orEmpty()).joinToString("\n") }
    private fun watchWindow() {
        if (java.awt.GraphicsEnvironment.isHeadless()) return
        // The app as packaged, or asked for (its own test): not in tests, whose window is held on purpose.
        if (System.getProperty("compose.application.resources.dir") == null && System.getProperty("streamlah.watchWindow") != "1") return
        val answered = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        Thread({
            var written = false
            var ticked = System.currentTimeMillis()
            while (true) {
                runCatching { Thread.sleep(1000) }
                val now = System.currentTimeMillis()
                // This thread woke much later than asked: the computer was asleep (or held as a whole), not the window.
                if (slept(now - ticked)) answered.set(now)
                ticked = now
                java.awt.EventQueue.invokeLater { answered.set(System.currentTimeMillis()) }
                val held = System.currentTimeMillis() - answered.get()
                if (held < 6000) { written = false; continue }
                if (written) continue
                written = true
                runCatching {
                    hangs.mkdirs()
                    hangs.listFiles().orEmpty().sortedBy { it.name }.dropLast(4).forEach { it.delete() }
                    val all = Thread.getAllStackTraces().entries.sortedByDescending { it.key.name.startsWith("AWT-EventQueue") }
                    val text = buildString {
                        appendLine("StreamLah $APP_VERSION on ${System.getProperty("os.name")} ${System.getProperty("os.version")}: the window didn't answer for ${held / 1000} s, ${java.time.LocalDateTime.now().withNano(0)}")
                        for ((t, at) in all) { appendLine("${t.name} (${t.state})"); at.take(40).forEach { appendLine("    at $it") } }
                    }
                    File(hangs, "hang-${System.currentTimeMillis()}.txt").writeText(text)
                    System.err.println(text)
                }
            }
        }, "window-watch").apply { isDaemon = true; start() }
    }
    private suspend fun engineAsk(method: String, params: JsonObject): JsonObject = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject
    override val own = OwnScreens(scope, ::engineAsk)
    init { watchWindow() }
    init { own.onCopy = { copy(it) } }
    override fun copy(text: String) = runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }.isSuccess
    override fun pasted(): String? = runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String }.getOrNull()?.takeIf { it.isNotBlank() }
    override val notes: Map<String, String> get() = own.notes
    override fun showNotes(path: String) { own.notes.remove(path); own.open(path) }
    override suspend fun showSupport(path: String) = (path in own.notes).also { if (it) showNotes(path) }
    override var onSettingsClosed: ((String) -> Unit)?
        get() = own.onClosed
        set(v) { own.onClosed = v }
    override suspend fun tip(path: String) = withContext(Dispatchers.IO) { tipIn(path) }
    override val hasWindow = true
    // Tests (streamlah.discord=off, set by Gradle for them) never reach the Discord running on this computer: a fake song would show as the owner's.
    private val discord = Discord(if (System.getProperty("streamlah.discord") == "off") "" else TrackerIds.discord, scope)
    override fun showing(s: Showing?) = discord.show(s)
    override val tellsDiscord = TrackerIds.discord.isNotEmpty()
    override fun openPage(url: String) = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)); true }.getOrDefault(false)
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in setOf("srt", "ass", "ssa", "vtt", "ttml", "sub") }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile) onPicked(Subtitle(chosenSubtitleName(f.name), f.toURI().toString(), emptyMap(), f.extension.lowercase()))
        }
        return true
    }
    override suspend fun findServers() = withContext(Dispatchers.IO) { discoverServers() }
    override fun share(address: String, path: String, user: String, password: String): Folders = SmbFolders(address, path, user, password)
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.endsWith(".torrent", true) }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() < 20_000_000) { val b = f.readBytes(); scope.launch { onPicked(f.nameWithoutExtension, b) } }
        }
        return true
    }
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            if (ends.isNotEmpty()) d.setFilenameFilter { _, n -> ends.any { n.endsWith(it, true) } }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() in 1 until 200_000_000) { val b = f.readBytes(); scope.launch { onPicked(b) } }
        }
        return true
    }
    override fun textOf(bytes: ByteArray) = readText(bytes, null)
    override fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.isMultipleMode = true
            d.setFilenameFilter { _, n -> ends.any { n.endsWith(it, true) } }
            d.isVisible = true
            val all = d.files.orEmpty().filter { it.isFile }.map { PickedFile(it.name, it.path, copy = false) }
            if (all.isNotEmpty()) scope.launch { onPicked(all) }
        }
        return true
    }
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            File(System.getProperty("user.home"), "Pictures").takeIf { it.isDirectory }?.let { d.directory = it.path }
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp") }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() < 60_000_000) { val b = f.readBytes(); scope.launch { onPicked(b) } }
        }
        return true
    }
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in playableEnds }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile) scope.launch { onPicked(f.nameWithoutExtension, f.toURI().toString()) }
        }
        return true
    }
    /** The folder files of a kind were last kept in or chosen from ([pickText]'s place), this computer's own; its first before there is one, or with it gone (a drive taken out). */
    internal fun placeOf(place: FilePlace?): File? = place?.let { p -> listOfNotNull(runCatching { File(dir, "places/${p.name}").readText() }.getOrNull(), p.first) }?.map(::File)?.firstOrNull { it.isDirectory }
    internal fun keepPlace(place: FilePlace?, file: File) { if (place != null) runCatching { File(dir, "places/${place.name}").apply { parentFile.mkdirs() }.writeText(file.absoluteFile.parent) } }
    override fun saveFiles(files: List<Pair<String, ByteArray>>, onFailed: () -> Unit, place: FilePlace?, onSaved: () -> Unit): Boolean {
        val (name, bytes) = files.singleOrNull() ?: return false
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.SAVE)
            (placeOf(place) ?: File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory })?.let { d.directory = it.path }
            d.file = name
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null) { val done = runCatching { f.writeBytes(bytes) }.isSuccess; if (done) keepPlace(place, f); scope.launch { if (done) onSaved() else onFailed() } }
        }
        return true
    }
    override fun pickText(onFailed: () -> Unit, place: FilePlace?, onPicked: (String) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            placeOf(place)?.let { d.directory = it.path }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null) { val text = runCatching { f.inputStream() }.getOrNull().chosenText(); if (text != null) keepPlace(place, f); scope.launch { if (text != null) onPicked(text) else onFailed() } }
        }
        return true
    }
    override fun fullScreen(on: Boolean) {}
    /** What keeps the screen on while a manga is read: a Mac's caffeinate, Linux's systemd-inhibit; on Windows, a thread that told the system so. */
    private var awake: Any? = null
    override fun keepAwake(on: Boolean) {
        when (val a = awake) { is Process -> a.destroy(); is Thread -> a.interrupt() }
        awake = null
        if (!on) return
        val pid = ProcessHandle.current().pid().toString()
        awake = when {
            onMac -> runCatching { ProcessBuilder("caffeinate", "-d", "-i", "-w", pid).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull()
            onLinux -> runCatching { ProcessBuilder("systemd-inhibit", "--what=idle", "--who=Streamlah", "--why=Reading", "tail", "--pid=$pid", "-f", "/dev/null").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull()
            else -> windowsAwake()
        }
    }
    /** Windows keeps the screen on while this thread lives: ES_CONTINUOUS | ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED, let go when it is interrupted. */
    private fun windowsAwake() = Thread({
        val k = runCatching { com.sun.jna.NativeLibrary.getInstance("kernel32").getFunction("SetThreadExecutionState") }.getOrNull() ?: return@Thread
        k.invokeInt(arrayOf(0x80000003.toInt()))
        try { Thread.sleep(Long.MAX_VALUE) } catch (_: InterruptedException) {}
        k.invokeInt(arrayOf(0x80000000.toInt()))
    }, "awake").apply { isDaemon = true; start() }
    override var full by mutableStateOf(false)
    override fun toggleFull() { full = !full }
    override var keyed by mutableStateOf(false)
    override var onArrow: ((androidx.compose.ui.focus.FocusDirection) -> Unit)? = null
    override var loose: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null
    override var topBar by mutableStateOf(androidx.compose.ui.unit.Dp(0f))
    private val soundFile get() = File(dir, "sound")
    private var loudness by mutableFloatStateOf(runCatching { File(dir, "sound").readText().toFloat() }.getOrDefault(1f).coerceIn(0f, 1f))
    override val sound get() = loudness
    private var shown: MpvVideo? = null
    fun shownNow() = shown
    override fun lead(player: Player) { (player as? MpvVideo)?.let { shown = it } }
    /** Compose has no key of a keyboard for Menu: its own number for it, as the app asks for [androidx.compose.ui.input.key.Key.Menu]. */
    internal fun keyCodeOf(key: RemoteKey): Int? = when (key) { RemoteKey.Up -> java.awt.event.KeyEvent.VK_UP; RemoteKey.Down -> java.awt.event.KeyEvent.VK_DOWN; RemoteKey.Left -> java.awt.event.KeyEvent.VK_LEFT; RemoteKey.Right -> java.awt.event.KeyEvent.VK_RIGHT
        RemoteKey.Ok -> java.awt.event.KeyEvent.VK_ENTER; RemoteKey.Menu -> androidx.compose.ui.input.key.Key.Menu.nativeKeyCode; else -> null }
    override fun press(key: RemoteKey) {
        val w = window ?: return
        if (key == RemoteKey.Back) { back(); return }
        val code = keyCodeOf(key) ?: return
        java.awt.EventQueue.invokeLater {
            // To the window's own, though another app is in front: the person is on the sofa, not at the keyboard.
            val to = w.mostRecentFocusOwner ?: w; val m = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager(); val at = System.currentTimeMillis()
            for (what in listOf(java.awt.event.KeyEvent.KEY_PRESSED, java.awt.event.KeyEvent.KEY_RELEASED)) m.redispatchEvent(to, java.awt.event.KeyEvent(to, what, at, 0, code, java.awt.event.KeyEvent.CHAR_UNDEFINED))
        }
    }
    override fun nudgeVolume(by: Float): Float {
        loudness = ((loudness + by).coerceIn(0f, 1f) * 100).toInt() / 100f
        shown?.loud(); scope.launch(Dispatchers.IO) { runCatching { dir.mkdirs(); soundFile.writeText("$loudness") } }
        return loudness
    }
    private val noArrow by lazy { androidx.compose.ui.input.pointer.PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none")) }
    // Always there, only its arrow changing: taken away as the mouse moved, it cut short what the mouse was dragging inside it (the torrent's card).
    override fun pointer(hidden: Boolean): Modifier = Modifier.pointerHoverIcon(if (hidden) noArrow else androidx.compose.ui.input.pointer.PointerIcon.Default)
    override fun nudgeBrightness(by: Float) = 1f
    private val videoKeep by lazy { desktopKeep(http, File(dir, "video-cache"), scope) }
    override val videoCache get() = videoKeep.rules
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player { val behind = LocalStore.current.prefs.keepBehind; return remember { mpvVideo(http, File(dir, "subtitles"), bufferMb, software, { loudness }, ::relay, own = OwnMpvNow.ready).also { it.keeps = videoKeep; it.behindSecs = behind; shown = it } } }
    @Composable override fun rememberQuietPlayer(bufferMb: Int, software: Boolean): Player { val behind = LocalStore.current.prefs.keepBehind; return remember { mpvVideo(http, File(dir, "subtitles"), bufferMb, software, { loudness }, ::relay).also { it.keeps = videoKeep; it.behindSecs = behind } } }
    @Composable override fun rememberPreview(): Player? = remember { mpvVideo(http, File(dir, "subtitles"), 16, false, { loudness }, ::relay, previews = false).also { it.quiet = true; it.mute(true) } }
    @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) {
        val p = player as MpvVideo
        // Made larger as it is drawn: mpv makes the picture the window's size all the same.
        MpvPicture(p, if (!zoom.on) modifier else modifier.clipToBounds().graphicsLayer { scaleX = zoom.scale; scaleY = zoom.scale; translationX = zoom.x * size.width; translationY = zoom.y * size.height }, fill = floating)
        val playing = p.playing
        // Started and stopped away from the window: listing processes (a Linux holder's own children) sat in the system for good once
        // on a Mac whose list of processes stopped answering (ps did too), and the window froze with the sound going on. A Mac's
        // caffeinate has none of its own, so they aren't looked for there.
        // Windows has no such process: a thread tells it (issue 31: the screen went dark during a film there).
        DisposableEffect(playing) {
            val windows = if (playing && System.getProperty("os.name").startsWith("Windows")) windowsAwake() else null
            val awake = if (playing && windows == null) java.util.concurrent.CompletableFuture.supplyAsync { stayAwake() } else null
            onDispose { windows?.interrupt(); awake?.thenAcceptAsync { p -> if (p != null && !System.getProperty("os.name").startsWith("Mac")) p.descendants().forEach { it.destroy() }; p?.destroy() } }
        }
    }
    /** The screen stays on while a video plays (Mac and Linux; Windows by [windowsAwake]). */
    private fun stayAwake(): Process? {
        val pid = ProcessHandle.current().pid().toString()
        if (System.getProperty("os.name").startsWith("Mac")) return runCatching { ProcessBuilder("/usr/bin/caffeinate", "-d", "-w", pid).start() }.getOrNull()
        if (!System.getProperty("os.name").startsWith("Linux")) return null
        // GNOME's own, else systemd's (KDE and most others), held for as long as the app lives or until stopped.
        val hold = arrayOf("tail", "--pid=$pid", "-f", "/dev/null")
        return listOf(listOf("gnome-session-inhibit", "--inhibit", "idle", "--reason", "Playing a video", *hold), listOf("systemd-inhibit", "--what=idle", "--who=Streamlah", "--why=Playing a video", *hold))
            .firstNotNullOfOrNull { c -> runCatching { ProcessBuilder(c).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().takeIf { p -> !p.waitFor(400, java.util.concurrent.TimeUnit.MILLISECONDS) } }.getOrNull() }
    }
}

/** Whether what it is packed with works: the engine answers, and the player shows [video]. */
/** [pictures]: where the last picture is kept, as it played and as anime upscaling drew it (`<pictures>-plain.png`, `-upscaled.png`). */
suspend fun selfCheck(platform: DesktopPlatform, video: String, dir: File, pictures: String? = null): String = withContext(Dispatchers.Main) {
    fun keep(name: String, f: org.jetbrains.skia.Image?) { if (pictures != null && f != null) runCatching { File("$pictures-$name.png").writeBytes(f.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) } }
    val engine = withTimeoutOrNull(20_000) { runCatching { platform.engine("""{"id":1,"method":"hello"}""").take(160) }.getOrElse { it.toString() } } ?: "no answer"
    val p = mpvVideo(OkHttpClient(), File(dir, "check"), 0, false)
    var frames = 0; var last: Any? = null; val from = System.currentTimeMillis(); var first = 0L
    p.size(1280, 720); p.look(Prefs(volume = 0))
    p.open(Stream("check", video, 0, if (".m3u8" in video) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 720)
    while (System.currentTimeMillis() - from < 25_000) { delay(5); if (p.frame !== last) { last = p.frame; frames++; if (first == 0L) first = System.currentTimeMillis() - from }; if (first > 0 && System.currentTimeMillis() - from > first + 5000) break }
    // Its sound as decoded: a codec this library can't decode (Windows' had no TrueHD) gives no channels, the picture playing on without it.
    val heard = runCatching { p.facts() }.getOrNull()?.let { f -> f.audioCodec?.let { c -> if (f.channels > 0) "$c, ${f.channels} channels at ${f.sampleRate} Hz" else "$c, not decoded" } ?: "none" } ?: "unknown"
    val out = "engine: $engine\nplayer: ${if (LibMpv.it == null) "its library isn't there" else "showing ${p.showing}, first picture after $first ms, $frames pictures, at ${p.positionMs} of ${p.durationMs}, failure ${p.failure}\nsound: $heard"}"
    // Anime upscaling, where it is drawn here: the same video through Anime4K's Fast, on the graphics chip.
    keep("plain", p.frame)
    val up = if (!platform.upscales || first == 0L) "not here" else {
        p.upscale(Anime4K.load(Upscaling(Upscale.A))); delay(2500)
        var n = 0; var shaded = 0; val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 4000) { delay(5); if (p.frame !== last) { last = p.frame; n++; if (p.frameShaded) shaded++ } }
        keep("upscaled", p.frame)
        "$n pictures in 4 s, $shaded drawn by mpv on the graphics chip"
    }
    p.release(); delay(1200); "$out\nupscaling: $up"
}

/** Windows' own title bar as dark as the app. */
/**
 * The small window [was], held by the side or corner [x],[y] (-1 left or top, 1 right or bottom, 0 neither) and moved by
 * [dx],[dy]: larger or smaller in the video's shape [ratio], the side across from the one held staying where it was.
 */
fun smallResized(was: java.awt.Rectangle, dx: Int, dy: Int, x: Int, y: Int, ratio: Double): java.awt.Rectangle {
    val byWidth = if (x != 0) was.width + x * dx else ((was.height + y * dy) * ratio).toInt()
    val wide = byWidth.coerceIn(240, 3840)
    // From a corner, whichever way the mouse went further leads.
    val w = if (x != 0 && y != 0) maxOf(wide, ((was.height + y * dy) * ratio).toInt()).coerceIn(240, 3840) else wide
    val h = (w / ratio).toInt()
    val left = if (x < 0) was.x + was.width - w else if (x == 0) was.x + (was.width - w) / 2 else was.x
    val top = if (y < 0) was.y + was.height - h else if (y == 0) was.y + (was.height - h) / 2 else was.y
    return java.awt.Rectangle(left, top, w, h)
}

/** How a Windows window was before it filled the screen. */
private class Framed(val style: Long, val x: Int, val y: Int, val w: Int, val h: Int, val zoomed: Boolean)
private var framed: Framed? = null
/**
 * Windows: the screen filled as its browsers and players fill it, the window without its frame over the whole monitor,
 * rather than Java's own full screen. That one takes the display for itself: keys could stop reaching the app and,
 * with the taskbar gone, a stalled video left only Task Manager to get out (reported twice). False elsewhere.
 */
fun windowsFull(window: java.awt.Window, on: Boolean): Boolean {
    if (!System.getProperty("os.name").startsWith("Win")) return false
    return runCatching {
        val u = com.sun.jna.NativeLibrary.getInstance("user32"); val h = com.sun.jna.Native.getComponentPointer(window)
        fun f(name: String) = u.getFunction(name)
        val styleAt = -16; val frame = 0x00C00000L or 0x00040000L  // GWL_STYLE; WS_CAPTION | WS_THICKFRAME
        val changed = 0x0020; val noOwner = 0x0200; val show = 0x0040  // SWP_FRAMECHANGED, SWP_NOOWNERZORDER, SWP_SHOWWINDOW
        if (on) {
            // Already filled: only made to cover its monitor again (Windows can still move a window that has just been shown).
            val style = framed?.style ?: f("GetWindowLongPtrW").invokeLong(arrayOf(h, styleAt))
            if (framed == null) {
                val r = com.sun.jna.Memory(16); f("GetWindowRect").invokeInt(arrayOf(h, r))
                framed = Framed(style, r.getInt(0), r.getInt(4), r.getInt(8) - r.getInt(0), r.getInt(12) - r.getInt(4), f("IsZoomed").invokeInt(arrayOf(h)) != 0)
            }
            val monitor = f("MonitorFromWindow").invokePointer(arrayOf(h, 2))  // the nearest
            val m = com.sun.jna.Memory(40); m.clear(); m.setInt(0, 40); f("GetMonitorInfoW").invokeInt(arrayOf(monitor, m))
            f("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style and frame.inv()))
            f("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, m.getInt(4), m.getInt(8), m.getInt(12) - m.getInt(4), m.getInt(16) - m.getInt(8), changed or noOwner or show))
        } else {
            val b = framed ?: return@runCatching
            framed = null
            f("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, b.style))
            if (b.zoomed) { f("ShowWindow").invokeInt(arrayOf(h, 9)); f("ShowWindow").invokeInt(arrayOf(h, 3)) }  // restored, then maximized again
            else f("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, b.x, b.y, b.w, b.h, changed or noOwner or show))
        }
    }.isSuccess
}

private var unframed: Long? = null
/** Windows: the window without its title bar and border where it stays put (the small one over the others), or with them again. */
fun windowsFrame(window: java.awt.Window, shown: Boolean) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val u = com.sun.jna.NativeLibrary.getInstance("user32"); val h = com.sun.jna.Native.getComponentPointer(window)
        val styleAt = -16; val frame = 0x00C00000L or 0x00040000L  // GWL_STYLE; WS_CAPTION | WS_THICKFRAME
        if (!shown) {
            if (unframed != null) return@runCatching
            val style = u.getFunction("GetWindowLongPtrW").invokeLong(arrayOf(h, styleAt)); unframed = style
            u.getFunction("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style and frame.inv()))
        } else {
            val style = unframed ?: return@runCatching; unframed = null
            u.getFunction("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style))
        }
        // SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_FRAMECHANGED: the same place and size, drawn anew.
        u.getFunction("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, 0, 0, 0, 0, 0x0002 or 0x0001 or 0x0004 or 0x0020))
    }
}

/** Run on the Mac's own main thread, where its windows must be touched. */
private interface OnMain : com.sun.jna.Callback { fun invoke(context: com.sun.jna.Pointer?) }
private val onMain = java.util.Collections.synchronizedList(ArrayList<OnMain>())
/**
 * The Mac's three window buttons (close, minimize, zoom), shown or not: the small window over the others is the video
 * alone, with buttons of its own. The window is found by its title, StreamLah.
 */
fun macButtons(shown: Boolean) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    runCatching {
        val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
        fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
        fun cls(n: String) = objc.getFunction("objc_getClass").invokePointer(arrayOf(n))
        fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
        val job = object : OnMain {
            override fun invoke(context: com.sun.jna.Pointer?) {
                runCatching {
                    val windows = p(p(cls("NSApplication"), "sharedApplication"), "windows")
                    val count = send.invokeLong(arrayOf(windows, sel("count")))
                    for (i in 0 until count) {
                        val w = p(windows, "objectAtIndex:", i)
                        val title = p(p(w, "title"), "UTF8String")?.getString(0) ?: continue
                        if (title != "Streamlah") continue
                        for (b in 0..2) p(w, "standardWindowButton:", b.toLong())?.let { send.invokeVoid(arrayOf(it, sel("setHidden:"), if (shown) 0.toByte() else 1.toByte())) }
                    }
                }
                onMain.remove(this)
            }
        }
        onMain.add(job)
        val system = com.sun.jna.NativeLibrary.getInstance("System")
        system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
    }
}

/** Mac: the window named StreamLah left out of screenshots, recordings and screen sharing (NSWindowSharingNone), or not. */
fun macUnshared(on: Boolean) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    runCatching {
        val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
        fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
        fun cls(n: String) = objc.getFunction("objc_getClass").invokePointer(arrayOf(n))
        fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
        val job = object : OnMain {
            override fun invoke(context: com.sun.jna.Pointer?) {
                runCatching {
                    val windows = p(p(cls("NSApplication"), "sharedApplication"), "windows")
                    val count = send.invokeLong(arrayOf(windows, sel("count")))
                    for (i in 0 until count) {
                        val w = p(windows, "objectAtIndex:", i)
                        val title = p(p(w, "title"), "UTF8String")?.getString(0) ?: continue
                        if (title != "Streamlah") continue
                        // NSWindowSharingNone 0, NSWindowSharingReadOnly 1 (as windows are).
                        send.invokeVoid(arrayOf(w, sel("setSharingType:"), if (on) 0L else 1L))
                    }
                }
                onMain.remove(this)
            }
        }
        onMain.add(job)
        val system = com.sun.jna.NativeLibrary.getInstance("System")
        system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
    }
}
/** Windows: the window left out of screenshots, recordings and screen sharing (WDA_EXCLUDEFROMCAPTURE, Windows 10 2004 and later), or not. */
fun windowsUnshared(window: java.awt.Window, on: Boolean) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val u = com.sun.jna.NativeLibrary.getInstance("user32"); val h = com.sun.jna.Native.getComponentPointer(window)
        u.getFunction("SetWindowDisplayAffinity").invokeInt(arrayOf(h, if (on) 0x11 else 0))
    }
}

/** A Mac's size of two numbers, handed as it is (not as a pointer). */
@com.sun.jna.Structure.FieldOrder("width", "height")
open class MacSize(@JvmField var width: Double = 0.0, @JvmField var height: Double = 0.0) : com.sun.jna.Structure() { class ByValue(w: Double = 0.0, h: Double = 0.0) : MacSize(w, h), com.sun.jna.Structure.ByValue }
/**
 * The Mac keeps the window named StreamLah in the shape [ratio] (width over height) while it is made larger or smaller,
 * as its own picture in picture does; null lets it take any shape again.
 */
fun macShape(ratio: Double?) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    runCatching {
        val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
        fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
        fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
        val job = object : OnMain {
            override fun invoke(context: com.sun.jna.Pointer?) {
                runCatching {
                    val windows = p(p(objc.getFunction("objc_getClass").invokePointer(arrayOf("NSApplication")), "sharedApplication"), "windows")
                    for (i in 0 until send.invokeLong(arrayOf(windows, sel("count")))) {
                        val w = p(windows, "objectAtIndex:", i)
                        if (p(p(w, "title"), "UTF8String")?.getString(0) != "Streamlah") continue
                        // Any shape again is the same as growing a point at a time.
                        if (ratio != null) send.invokeVoid(arrayOf(w, sel("setAspectRatio:"), MacSize.ByValue(ratio, 1.0)))
                        else send.invokeVoid(arrayOf(w, sel("setResizeIncrements:"), MacSize.ByValue(1.0, 1.0)))
                    }
                }
                onMain.remove(this)
            }
        }
        onMain.add(job)
        val system = com.sun.jna.NativeLibrary.getInstance("System")
        system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
    }
}

fun darkTitle(window: java.awt.Window) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val at = com.sun.jna.Native.getComponentPointer(window); val set = com.sun.jna.NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        fun put(what: Int, v: Int) = set.invoke(Int::class.java, arrayOf(at, what, com.sun.jna.ptr.IntByReference(v), 4))
        put(20, 1); put(35, 0x000F0C0B); put(36, 0x00E8F1F5)
    }
}

/** A launcher started by the app is a launcher of its own: told otherwise (Linux), it runs as plain java and ignores its settings. */
/**
 * The CloudStream engine's heap on a computer: a quarter of its memory, from 700 MB to 4 GB. Converting the biggest
 * methods takes about 2 GB (StreamPlay's invokeMovieBox, Dex2Jar.Memory: within 60% of the heap). Idle, it gives memory back.
 */
internal fun engineHeapMb(computer: Long): Long = (computer / 4 shr 20).coerceIn(700, 4096)

/**
 * The engine's Java settings beside its heap: G1 takes more time collecting before it grows (GCTimeRatio 4, 20% of
 * its time rather than 8%) and gives back what it holds free above 30%, so it holds about what it uses. With hundreds
 * of extensions, a heap grown to its 4 GB at once ran a 15 GB Windows laptop out of memory as they loaded.
 */
internal fun engineJavaOptions(heap: Long) = "-Xmx${heap}m -XX:G1PeriodicGCInterval=60000 -XX:GCTimeRatio=4 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30"

/** The window watch's second took [gapMs]: much more and the computer slept, which isn't the window not answering. */
internal fun slept(gapMs: Long) = gapMs > 5000

/** The computer's memory in bytes; 0 where the JVM doesn't tell. */
internal fun computerMemory(): Long = runCatching { (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize }.getOrNull() ?: 0

internal fun ProcessBuilder.fresh() { environment().remove("_JPACKAGE_LAUNCHER") }

package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.pointer.pointerHoverIcon
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()
actual fun ImageBitmap.uploaded() = this
actual fun ImageRequest.Builder.software() = this
actual fun ImageRequest.Builder.lean() = this
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader {
    val v = matrix.values
    return org.jetbrains.skia.Image.makeFromBitmap(bitmap.asSkiaBitmap()).makeShader(
        org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.MITCHELL,
        org.jetbrains.skia.Matrix33(v[0], 0f, v[12], 0f, v[5], v[13], 0f, 0f, 1f),
    ).asComposeShader()
}

/** The engine runs beside the app, as its own java process, so a source can't freeze the window. */
class DesktopPlatform(private val dir: File, private val engineJars: File, private val scope: CoroutineScope) : Platform {
    override val isTv = false
    override val lowMemory = false
    private val http = OkHttpClient()
    private var mirror = false
    private fun by(url: String) = if (mirror) mirrored(url) else url
    override fun network(prefs: Prefs) { mirror = prefs.mirror }
    override val hasDns = false
    private val scripts by lazy { Scripts(http) }
    override suspend fun nuvio(polyfill: String, code: String, id: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, "{}", tmdbKey, call, timeoutMs)
    override fun bars(light: Boolean, hidden: Boolean) {}
    private val web = WebHelper(scope, dir)
    private val browsing = Browsing(web, scope, ::now) { method, params -> runCatching { Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject }.getOrNull() }
    override val checks: List<Check> get() = browsing.waiting
    override suspend fun openCheck(check: Check) = browsing.show(check)
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; val b = body?.let { okhttp3.RequestBody.create(null, it.encodeToByteArray()) }; if (method != null) method(method, b) else if (b != null) post(b) }.build()
        http.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    override suspend fun secret(name: String) = withContext(Dispatchers.IO) { File(dir, "$name.secret").takeIf { it.exists() }?.readText() }
    override suspend fun keepSecret(name: String, text: String?) { withContext(Dispatchers.IO) { val f = File(dir, "$name.secret"); if (text == null) f.delete() else { dir.mkdirs(); f.createNewFile(); f.setReadable(false, false); f.setReadable(true, true); f.writeText(text) } } }
    override val canSignIn get() = web.there
    override suspend fun signIn(name: String, url: String, back: String) = browsing.signIn(name, url, back)
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = openSocket(http, url, onText, onEnd)
    override val deviceName = (if (System.getProperty("os.name").startsWith("Mac")) "Mac" else "Windows") + " · StreamLah"
    override suspend fun unzip(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching { java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            // Subtitles are small: nothing here may grow without end.
            while (out.size < 200) { val e = z.nextEntry ?: break; if (!e.isDirectory) { val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < 8 shl 20) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) }; out += e.name to b.toByteArray() } }
        } }
        out.toList()
    }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(dir, "subtitles").apply { mkdirs() }.resolve("${System.currentTimeMillis()}-$name"); f.writeBytes(bytes); f.toURI().toString() }
    private val ids = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private var process: Process? = null

    @Synchronized private fun process(): Process = process?.takeIf { it.isAlive } ?: run {
        // A packaged app has no java of its own to call: it starts itself as the engine.
        val java = File(System.getProperty("java.home"), if (System.getProperty("os.name").startsWith("Win")) "bin/java.exe" else "bin/java")
        val self = ProcessHandle.current().info().command().orElse("")
        val line = if (java.exists() && engineJars.listFiles().orEmpty().any { it.extension == "jar" }) listOf(java.path, "-Xmx512m", "-Dfile.encoding=UTF-8", "-cp", "${engineJars.path}${File.separator}*", "dev.akash.cs3engine.jvm.MainKt", "--stdio", File(dir, "engine").path) else listOf(self, "--engine", File(dir, "engine").path)
        ProcessBuilder(line)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start().also { p ->
                process = p
                Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
                Thread { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine(::onLine); waiting.values.forEach { it.completeExceptionally(IOException("The engine stopped")) }; waiting.clear() }.apply { isDaemon = true }.start()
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
        val p = process()
        synchronized(p) { p.outputStream.write((request.replaceFirst("\"id\":1", "\"id\":$id") + "\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush() }
        done.await()
    }
    private val saver by lazy { Saver(http) { null } }
    private suspend fun relay(url: String, headers: Map<String, String>, of: String, always: Boolean = false) = engineRelay(::engine, url, headers, of, always)
    override suspend fun save(stream: Stream, dir: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit) =
        saver.save(relay(stream.url, requestHeaders(stream.headers, emptyMap(), AGENT), stream.url) ?: stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), java.io.File(dir), most, 4, wants, told).path
    override suspend fun saveText(text: Subtitle, of: Stream, path: String) = withContext(Dispatchers.IO) {
        // A source may keep its subtitles unreadable, and make them out as they come.
        val client = saver.clientFor(of.url); val by = relay(text.url, requestHeaders(subtitleHeaders(text.headers, of.headers, emptyList()).first(), emptyMap(), AGENT), of.url) ?: text.url
        subtitleHeaders(text.headers, of.headers, emptyList()).any { h -> runCatching {
            client.newCall(Request.Builder().url(by).apply { requestHeaders(h, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (!r.isSuccessful) false else { val b = r.body.bytes(); if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true } } }
        }.getOrDefault(false) }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).deleteRecursively() } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles()?.sumOf { it.length() } ?: 0L }
    override fun fileThere(path: String) = java.io.File(path).let { it.isFile && it.length() > 0 }
    override fun freeBytes(path: String) = runCatching { java.io.File(path).let { it.mkdirs(); it.usableSpace } }.getOrDefault(-1L)
    override fun places() = listOf(KeepPlace(java.io.File(dir, "downloads").path, "This device"))
    override suspend fun clockOff(url: String) = withContext(Dispatchers.IO) {
        runCatching { http.newBuilder().cache(null).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(by(url)).head().build()).execute().use { r -> r.headers.getDate("Date")?.let { now() - it.time } } }.getOrNull()
    }
    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) { http.newCall(Request.Builder().url(by(url)).build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() } }
    override suspend fun follow(url: String) = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
        var at = url
        // Step by step, so a step that leads to GitHub can go by its mirror; the address stays GitHub's.
        repeat(8) {
            // Short-link sites leave what isn't a browser waiting.
            client.newCall(Request.Builder().url(by(at)).header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36").build()).execute().use { r ->
                if (!r.isRedirect) { if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); return@withContext at to r.body.string() }
                val next = r.header("Location")?.let { r.request.url.resolve(it) }?.toString() ?: throw IOException("HTTP ${r.code}")
                at = next
            }
        }
        throw IOException("HTTP 310")
    }
    override suspend fun download(url: String, name: String) = withContext(Dispatchers.IO) {
        val out = File(File(dir, "plugins").apply { mkdirs() }, name)
        http.newCall(Request.Builder().url(by(url)).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); out.outputStream().use { r.body.byteStream().copyTo(it) } }
        out.path
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { File(path).delete() } }
    override suspend fun read(name: String) = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.exists() }?.readText() }
    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) { synchronized(writing) {
        dir.mkdirs(); val t = File(dir, "$name.tmp"); t.writeText(text)
        // Renaming can't replace a file on Windows, and something there may be looking at it for a moment.
        for (n in 1..6) try { java.nio.file.Files.move(t.toPath(), File(dir, name).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); break } catch (e: IOException) { if (n == 6) System.err.println("Not saved: $name: $e") else Thread.sleep(60L * n) }
    } }
    private val writing = Any()
    override fun now() = System.currentTimeMillis()
    override fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    override val language: String get() = java.util.Locale.getDefault().toLanguageTag()
    override val hour get() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    private val backs = mutableStateListOf<() -> Unit>()
    fun back() { backs.lastOrNull()?.invoke() }
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val latest by rememberUpdatedState(onBack)
        if (enabled) DisposableEffect(Unit) { val f = { latest() }; backs += f; onDispose { backs -= f } }
    }
    override val canFloat = false
    override fun float() {}
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit) = false
    override val buffers = listOf(100, 200, 400, 800)
    override val metered = false
    override suspend fun reach(stream: Stream): Reach = withContext(Dispatchers.IO) {
        try {
            val ask = Request.Builder().url(stream.url).apply { requestHeaders(stream.headers, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) }; if (stream.type != "M3U8" && stream.type != "DASH") header("Range", "bytes=0-1023") }.build()
            val call = asking.newCall(ask)
            runInterruptible { call.execute() }.use { reachOf(it.code, it.header("Content-Type")) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    }
    private val asking by lazy { http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build() }
    override val hasMobile = false
    override suspend fun players() = emptyList<Pair<String, String>>()
    override val hasTouch = false
    override suspend fun pictureBytes() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache?.size ?: 0L }
    override suspend fun clearPictures() { withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).let { it.diskCache?.clear(); it.memoryCache?.clear() } } }
    override val version = APP_VERSION
    override val updatesFrom: String? get() = System.getProperty("streamlah.updates")
    private val onMac = System.getProperty("os.name").startsWith("Mac")
    override fun updateFile(names: List<String>) = names.firstOrNull { if (onMac) Regex("streamlah-macos-.*\\.zip").matches(it) else Regex("streamlah-windows-x64-.*\\.zip").matches(it) }
    /** The new one comes down beside the app; once this one has closed, a small script puts it in its place and opens it. */
    override suspend fun update(url: String, told: (Float) -> Unit): String? = withContext(Dispatchers.IO) {
        val self = ProcessHandle.current().info().command().orElse("")
        val home = if (onMac) self.substringBefore("/Contents/MacOS/", "").takeIf { it.endsWith(".app") } else java.io.File(self).parentFile?.takeIf { java.io.File(it, "StreamLah.exe").exists() }?.path
        if (home.isNullOrEmpty()) return@withContext cantUpdateHere()
        if (!java.io.File(home).parentFile.canWrite()) return@withContext cantWriteHere()
        val work = java.io.File(System.getProperty("java.io.tmpdir"), "streamlah-update").apply { deleteRecursively(); mkdirs() }
        val zip = java.io.File(work, "new.zip")
        http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "StreamLah/$APP_VERSION").build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext tr("The update didn't download")
            val total = r.body.contentLength(); var got = 0L
            r.body.byteStream().use { i -> zip.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; if (total > 0) told(got.toFloat() / total) } } }
        }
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
            script.writeText("@echo off\r\n:wait\r\ntasklist /FI \"PID eq $pid\" | find \"$pid\" >nul && (timeout /t 1 /nobreak >nul & goto wait)\r\nrobocopy \"${app.path}\" \"$home\" /MIR /XF \"Uninstall StreamLah.exe\" /NFL /NDL /NJH /NJS /NP >nul\r\nstart \"\" \"$home\\StreamLah.exe\"\r\n")
            ProcessBuilder("cmd", "/c", "start", "\"\"", "/min", script.path).start()
        }
        delay(400)
        // Its engine and player go with it; should anything hold the way out, it goes regardless.
        ProcessHandle.current().descendants().forEach { it.destroy() }
        Thread { Thread.sleep(2500); Runtime.getRuntime().halt(0) }.apply { isDaemon = true }.start()
        kotlin.system.exitProcess(0)
    }
    override suspend fun logs() = emptyList<String>()
    private suspend fun engineAsk(method: String, params: JsonObject): JsonObject = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject
    override val own = OwnScreens(scope, ::engineAsk)
    init { own.onCopy = { t -> runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(t), null) } } }
    override val notes: Map<String, String> get() = own.notes
    override fun showNotes(path: String) { own.notes.remove(path); own.open(path) }
    override suspend fun showSupport(path: String) = (path in own.notes).also { if (it) showNotes(path) }
    override var onSettingsClosed: ((String) -> Unit)?
        get() = own.onClosed
        set(v) { own.onClosed = v }
    override suspend fun tip(path: String) = withContext(Dispatchers.IO) { tipIn(path) }
    override val hasWindow = true
    override fun openPage(url: String) = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)); true }.getOrDefault(false)
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in setOf("srt", "ass", "ssa", "vtt", "ttml", "sub") }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile) onPicked(Subtitle(f.nameWithoutExtension.take(40), f.toURI().toString(), emptyMap(), f.extension.lowercase()))
        }
        return true
    }
    override fun fullScreen(on: Boolean) {}
    override var full by mutableStateOf(false)
    override fun toggleFull() { full = !full }
    override var keyed by mutableStateOf(false)
    override var onArrow: ((androidx.compose.ui.focus.FocusDirection) -> Unit)? = null
    override var topBar by mutableStateOf(androidx.compose.ui.unit.Dp(0f))
    private val soundFile get() = File(dir, "sound")
    private var loudness by mutableFloatStateOf(runCatching { File(dir, "sound").readText().toFloat() }.getOrDefault(1f).coerceIn(0f, 1f))
    override val sound get() = loudness
    private var shown: MpvVideo? = null
    fun shownNow() = shown
    override fun nudgeVolume(by: Float): Float {
        loudness = ((loudness + by).coerceIn(0f, 1f) * 100).toInt() / 100f
        shown?.loud(); scope.launch(Dispatchers.IO) { runCatching { dir.mkdirs(); soundFile.writeText("$loudness") } }
        return loudness
    }
    private val noArrow by lazy { androidx.compose.ui.input.pointer.PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none")) }
    override fun pointer(hidden: Boolean): Modifier = if (hidden) Modifier.pointerHoverIcon(noArrow) else Modifier
    override fun nudgeBrightness(by: Float) = 1f
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player = remember { mpvVideo(http, File(dir, "subtitles"), bufferMb, software, { loudness }, ::relay).also { shown = it } }
    @Composable override fun Video(player: Player, modifier: Modifier) {
        val p = player as MpvVideo
        MpvPicture(p, modifier)
        val playing = p.playing
        DisposableEffect(playing) { val awake = if (playing) stayAwake() else null; onDispose { awake?.destroy() } }
    }
    /** The screen stays on while a video plays. */
    private fun stayAwake(): Process? = if (System.getProperty("os.name").startsWith("Mac")) runCatching { ProcessBuilder("/usr/bin/caffeinate", "-d", "-w", ProcessHandle.current().pid().toString()).start() }.getOrNull() else null
}

/** Whether what it is packed with works: the engine answers, and the player shows [video]. */
suspend fun selfCheck(platform: DesktopPlatform, video: String, dir: File): String = withContext(Dispatchers.Main) {
    val engine = withTimeoutOrNull(20_000) { runCatching { platform.engine("""{"id":1,"method":"hello"}""").take(160) }.getOrElse { it.toString() } } ?: "no answer"
    val p = mpvVideo(OkHttpClient(), File(dir, "check"), 0, false)
    var frames = 0; var last: Any? = null; val from = System.currentTimeMillis(); var first = 0L
    p.size(1280, 720); p.look(Prefs(volume = 0))
    p.open(Stream("check", video, 0, if (".m3u8" in video) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 720)
    while (System.currentTimeMillis() - from < 25_000) { delay(5); if (p.frame !== last) { last = p.frame; frames++; if (first == 0L) first = System.currentTimeMillis() - from }; if (first > 0 && System.currentTimeMillis() - from > first + 5000) break }
    val out = "engine: $engine\nplayer: ${if (LibMpv.it == null) "its library isn't there" else "showing ${p.showing}, first picture after $first ms, $frames pictures, at ${p.positionMs} of ${p.durationMs}, failure ${p.failure}"}"
    p.release(); delay(1200); out
}

/** Windows' own title bar as dark as the app. */
fun darkTitle(window: java.awt.Window) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val at = com.sun.jna.Native.getComponentPointer(window); val set = com.sun.jna.NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        fun put(what: Int, v: Int) = set.invoke(Int::class.java, arrayOf(at, what, com.sun.jna.ptr.IntByReference(v), 4))
        put(20, 1); put(35, 0x000F0C0B); put(36, 0x00E8F1F5)
    }
}

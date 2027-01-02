@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import com.streamlah.engine.engine_ask
import com.streamlah.engine.engine_listen
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import okio.SYSTEM
import okio.openZip
import platform.Foundation.*
import platform.AVFAudio.*
import platform.UIKit.*
import platform.MediaPlayer.MPVolumeView
import platform.Network.*
import platform.darwin.dispatch_get_main_queue
import platform.darwin.NSObject

internal const val AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

/** What the window itself is to do; the app's own controller listens. */
object Window {
    var lightBars = false; private set
    var hideBars = false; private set
    /** 0 as it is held, 1 standing, 2 lying. */
    var way = 0; private set
    var onChange: (() -> Unit)? = null
    internal fun bars(light: Boolean, hide: Boolean) { lightBars = light; hideBars = hide; onChange?.invoke() }
    internal fun turn(w: Int) { way = w; onChange?.invoke() }
}

/** What the engine answers, by the number it was asked with. It calls from threads of its own. */
private object Asked {
    private val lock = NSLock(); private var last = 0L
    private val waiting = HashMap<Long, CompletableDeferred<String>>()
    var onEvent: ((String) -> Unit)? = null
    private inline fun <T> locked(f: () -> T): T { lock.lock(); try { return f() } finally { lock.unlock() } }
    fun add(d: CompletableDeferred<String>) = locked { (++last).also { waiting[it] = d } }
    fun done(n: Long, text: String) { locked { waiting.remove(n) }?.complete(text) }
    fun drop(n: Long) { locked { waiting.remove(n) } }
    val listening by lazy { engine_listen(staticCFunction { n, t -> done(n, t?.toKString().orEmpty()) }, staticCFunction { t -> onEvent?.invoke(t?.toKString().orEmpty()) }) }
}

/** An update moves the app's folder: what was kept by its whole path is found where it is now.
 * Inside LiveContainer the app's home sits a level deeper, …/Containers/Data/Application/<its>/Documents/Data/Application/<this app's>:
 * matched whole, or a current path grew that level again on every look and a downloaded file was never found where it was written. */
private val moved = Regex("/[^\"\\\\]*?/Containers/Data/Application/[0-9A-Fa-f-]{36}(?:/Documents/Data/Application/[0-9A-Fa-f-]{36})?")
internal fun hereNow(path: String, home: String = NSHomeDirectory()) = moved.replace(path, Regex.escapeReplacement(home))

class IosPlatform(private val scope: CoroutineScope) : Platform, LineFiles {
    // Notifications of what is new (IosNotes.kt): local ones, and iOS's background refresh while the app is closed.
    override val hasNotifications get() = true
    override val notifies get() = IosNotes.allowed.also { IosNotes.refresh() }
    override val checksClosed get() = true
    override fun notify(id: Int, heading: String, text: String, open: String?) = IosNotes.show(id, heading, text, open)
    override suspend fun allowNotifications() = IosNotes.ask()
    override fun checkClosed(hours: Int) = IosNotes.every(hours)
    private val files = FileSystem.SYSTEM
    private val root: Path = (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String).toPath() / "StreamLah"
    init { files.createDirectories(root) }
    override val isTv = false
    override val clockTaps get() = true
    override val lowMemory = NSProcessInfo.processInfo.physicalMemory < 2_900_000_000uL
    override val memoryBytes: Long get() = NSProcessInfo.processInfo.physicalMemory.toLong()
    // Models translating on the phone: llama.cpp's server inside the app (IosLlama).
    override val deviceAi: DeviceAi? by lazy { IosLlama(scope, dataPath("llama-log.txt"), ::note) }
    override suspend fun fetchTo(url: String, path: String, total: Long, told: (Long) -> Boolean) = fetchResumingIos(url, hereNow(path), total, told)
    override suspend fun sha256Of(path: String) = sha256FileIos(hereNow(path))
    // mpv draws on the graphics chip here and reads Anime4K's shaders itself (only while the picture is in sight).
    override val upscales = true
    // Nuvio's scrapers at once as on other phones (Platform.scriptsAtOnce: 20, 8 where memory is small): held 3 after ten closed the
    // owner's iPhone 17 Pro Max, it took 20 well on 2026-12-23, the closing then being a website source's page made off the main thread.
    // The engine's threads (8 MB of stack each, for its interpreter) came to 220 with four sources asked at once beside ten scrapers,
    // and an iPhone 17 Pro Max ran out of memory (2026-12-15): two where memory is small, four where it isn't (tried with twenty scrapers).
    override val sourcesAtOnce get() = if (lowMemory) 2 else 4
    override val converts = true
    override val engineAtOnce get() = if (lowMemory) 2 else 4
    // What is left of the app's addresses: 190 threads (4 MB of stack each) left no 64 MB for the next extension's classes on an iPhone
    // 17 Pro Max as Search asked 130 extensions' sources, and Java closed the app (2026-12-26, its hs_err in tmp). Reserved and given back: nothing is used.
    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    override val engineRoom: Boolean get() {
        val size = 384uL * 1024uL * 1024uL
        val p = platform.posix.mmap(null, size, platform.posix.PROT_NONE, platform.posix.MAP_ANON or platform.posix.MAP_PRIVATE, -1, 0)
        if (p == null || p == platform.posix.MAP_FAILED) return false
        platform.posix.munmap(p, size); return true
    }
    private var mirror = false
    override fun network(prefs: Prefs) { mirror = prefs.mirror; SecureDns.use(prefs.dns, prefs.dnsUrl) }
    override val hasDns = true
    override suspend fun knownHere(host: String): Boolean? = withTimeoutOrNull(6_000) {
        withContext(Dispatchers.IO) {
            memScoped {
                val found = alloc<CPointerVar<platform.posix.addrinfo>>()
                when (platform.posix.getaddrinfo(host, null, null, found.ptr)) {
                    0 -> { platform.posix.freeaddrinfo(found.value); true }
                    platform.posix.EAI_NONAME -> false
                    else -> null
                }
            }
        }
    }

    /** CloudStream extensions' settings, as the engine keeps them; what comes from elsewhere is set through it once started, else goes in before it starts. */
    private val prefFiles by lazy {
        val at = root / "engine" / "shared_prefs"
        PrefFiles({ runCatching { files.list(at).map { it.name } }.getOrDefault(emptyList()) }, { n -> (if ('/' in n) root / n.substringAfterLast('/') else at / n).takeIf { files.exists(it) }?.let { p -> files.read(p) { readUtf8() } } },
            { n, t -> val p = if ('/' in n) root / n.substringAfterLast('/') else at / n; files.createDirectories(p.parent!!); files.write(p) { writeUtf8(t) } }, "/engine-prefs-waiting.json")
    }
    private var engineStarted = false
    private val starting = kotlinx.coroutines.sync.Mutex()
    override suspend fun extensionPrefs() = withContext(Dispatchers.Default) { runCatching { prefFiles.all() }.getOrNull() }
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
        // The engine started sets them itself, so the extension has them at once; else they go into its files before it starts.
        if (engineStarted && prefsTaken(runCatching { engine(setPrefsCall(store, values)) }.getOrDefault(""))) {
            starting.withLock { withContext(Dispatchers.Default) { runCatching { prefFiles.applied(store, values.keys) } } }; return true
        }
        return starting.withLock { withContext(Dispatchers.Default) { prefFiles.set(store, values, engineStarted) } }
    }
    override suspend fun engine(request: String): String {
        if (!engineStarted) starting.withLock { if (!engineStarted) { withContext(Dispatchers.Default) { runCatching { prefFiles.beforeStart() } }; engineStarted = true } }
        Asked.listening
        Asked.onEvent = { e -> scope.launch { runCatching { val o = Json.parseToJsonElement(e).jsonObject; if ("\"webRequest\"" in e) browsing.event(o) else own.event(o) } } }
        val d = CompletableDeferred<String>(); val n = Asked.add(d)
        engine_ask(n, hereNow(request), (root / "engine").toString())
        try { return d.await() } finally { Asked.drop(n) }
    }
    /** Manga runs in the engine's Java (Engine.m hands it to manga-entry.jar), where the app carries its host. */
    override val reads by lazy { NSFileManager.defaultManager.fileExistsAtPath((NSBundle.mainBundle.resourcePath ?: "") + "/engine/manga") }
    override val readsJars = true
    override val keepsInstalled = false
    override suspend fun manga(request: String): String? {
        if (!reads) return null
        val o = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", "manga"); putJsonObject("params") { put("request", request) } }.toString())).jsonObject
        return (o["result"] ?: o["error"]?.let { e -> buildJsonObject { put("error", (e as? JsonObject)?.get("message") ?: e) } })?.toString()
    }
    override suspend fun fetch(url: String): String { val patience = currentCoroutineContext()[Patience]; val g = orMirror(url, mirror) { u -> Net.ask(Net.request(u, seconds = (patience?.ms ?: 30_000L) / 1000.0)).also { if (it.code !in 200..299) throw NetError("HTTP ${it.code}") } }; return withContext(Dispatchers.Default) { g.text } }
    override suspend fun clockOff(url: String): Long? = runCatching {
        val g = orMirror(url, mirror) { u -> Net.ask(Net.request(u, method = "HEAD", seconds = 10.0)) }
        val f = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz" }
        g.header("date")?.let { f.dateFromString(it) }?.let { now() - (it.timeIntervalSince1970 * 1000).toLong() }
    }.getOrNull()
    override suspend fun follow(url: String): Pair<String, String> {
        var at = url
        repeat(8) {
            var asked = at
            val g = orMirror(at, mirror) { u -> asked = u; Net.ask(Net.request(u, mapOf("User-Agent" to AGENT), seconds = 12.0), follow = false).also { if (it.code !in 200..399) throw NetError("HTTP ${it.code}") } }
            if (g.code !in 300..399) return at to g.text
            at = g.header("location")?.let { NSURL.URLWithString(it, relativeToURL = NSURL.URLWithString(asked))?.absoluteString } ?: throw NetError("HTTP ${g.code}")
        }
        throw NetError("HTTP 310")
    }
    override suspend fun download(url: String, name: String): String {
        val g = orMirror(url, mirror) { u -> Net.ask(Net.request(u, seconds = 60.0)).also { if (it.code !in 200..299) throw NetError("HTTP ${it.code}") } }
        return withContext(Dispatchers.Default) { val f = root / "plugins" / name; files.createDirectories(f.parent!!); files.write(f) { write(g.data.toBytes()) }; f.toString() }
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.Default) { files.delete(hereNow(path).toPath(), mustExist = false) } }
    // Among the caches, which the system empties when it is short of room.
    override fun pagePath(name: String) = ((NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String) + "/manga-pages/" + name)
    override suspend fun writeBytes(path: String, bytes: ByteArray) { withContext(Dispatchers.Default) { val f = hereNow(path).toPath(); f.parent?.let { files.createDirectories(it) }; val t = "$f.tmp".toPath(); files.write(t) { write(bytes) }; files.atomicMove(t, f) } }
    override val pluginDir: String get() = (root / "plugins").toString()
    // While a private space is open: covered as the app is left, so the app switcher's picture of it shows nothing.
    private var secured = false; private var cover: UIView? = null
    private val coverWatch by lazy {
        listOf(NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationWillResignActiveNotification, null, null) { _ -> if (secured) showCover() },
            NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) { _ -> hideCover() })
    }
    override fun secure(on: Boolean) { secured = on; coverWatch; if (!on) hideCover() }
    private fun showCover() {
        if (cover != null) return
        val w = UIApplication.sharedApplication.keyWindow ?: (UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow) ?: return
        cover = UIView(frame = w.bounds).apply { backgroundColor = UIColor.blackColor; autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight }.also { w.addSubview(it) }
    }
    private fun hideCover() { cover?.removeFromSuperview(); cover = null }
    override suspend fun filesIn(dir: String) = withContext(Dispatchers.Default) { files.listOrNull(hereNow(dir).toPath()).orEmpty().filter { files.metadataOrNull(it)?.isRegularFile == true }.map { it.toString() } }
    override suspend fun filesUnder(dir: String) = withContext(Dispatchers.Default) { runCatching { files.listRecursively(hereNow(dir).toPath()).mapNotNull { p -> files.metadataOrNull(p)?.takeIf { it.isRegularFile }?.let { FoundFile(p.toString(), it.size ?: 0, it.lastModifiedAtMillis ?: 0) } }.toList() }.getOrDefault(emptyList()) }
    override fun pathNow(path: String) = hereNow(path)
    // A manga's pages read with Apple's Vision here, as on a Mac.
    override val readsPictures get() = true
    override suspend fun pageGrey(path: String) = withContext(Dispatchers.Default) {
        runCatching { fileBytes(path)?.let { raw -> (pagePixels(raw) ?: readPicture(raw, null, null))?.let(::greyOf) } }.getOrNull()
    }
    override suspend fun pageWords(path: String, lang: String?, rows: IntRange?) = IosPageWords.words(path, lang, rows)
    override suspend fun pageGrounds(path: String, words: List<PageWords>) = IosPageWords.grounds(path, words)
    // Models (Translate on this device) are GBs the phone fetches again itself: their folder is kept out of iCloud's backups.
    override fun dataPath(name: String): String = (root / name).also { p ->
        // The person's own files are kept elsewhere too, and can be large.
        if (name in setOf("models", "own-books", "own-songs") && !files.exists(p)) { files.createDirectories(p); NSURL.fileURLWithPath(p.toString()).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null) }
    }.toString()
    override suspend fun moveFile(from: String, to: String) = withContext(Dispatchers.Default) {
        runCatching { val t = hereNow(to).toPath(); t.parent?.let { files.createDirectories(it) }; if (files.exists(t)) false else { files.atomicMove(hereNow(from).toPath(), t); true } }.getOrDefault(false)
    }
    override suspend fun read(name: String) = withContext(Dispatchers.Default) { (root / name).takeIf { files.exists(it) }?.let { p -> files.read(p) { readUtf8() } } }
    private val writing = Mutex()
    override suspend fun write(name: String, text: String) { withContext(Dispatchers.Default) { writing.withLock { val t = root / "$name.tmp"; t.parent?.let { files.createDirectories(it) }; files.write(t) { writeUtf8(text) }; if (goesThrough(name)) toDisk(t.toString()); files.atomicMove(t, root / name) } } }
    override suspend fun <T> readLines(name: String, take: (Sequence<String>) -> T): T? = withContext(Dispatchers.Default) { (root / name).takeIf { files.exists(it) }?.let { p -> files.read(p) { take(generateSequence { readUtf8Line() }) } } }
    // A long one keeps only others like it waiting, not every other file's.
    private val writingLines = Mutex()
    override suspend fun writeLines(name: String, lines: Sequence<String>) { withContext(Dispatchers.Default) { writingLines.withLock {
        val t = root / "$name.tmp"; t.parent?.let { files.createDirectories(it) }
        try { files.write(t) { for (l in lines) { writeUtf8(l); writeUtf8("\n") } } } catch (e: Throwable) { runCatching { files.delete(t) }; throw e }
        if (goesThrough(name)) toDisk(t.toString()); files.atomicMove(t, root / name)
    } } }
    /** What was written to [path], on the disk itself before it takes the old file's place ([goesThrough]). */
    private fun toDisk(path: String) { val f = platform.posix.open(path, platform.posix.O_RDONLY); if (f >= 0) { platform.posix.fsync(f); platform.posix.close(f) } }
    override suspend fun secret(name: String) = read("$name.secret")
    override suspend fun keepSecret(name: String, text: String?) { if (text == null) delete((root / "$name.secret").toString()) else { write("$name.secret", text); NSFileManager.defaultManager.setAttributes(mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication), (root / "$name.secret").toString(), null) } }

    override fun biometric() = IosBiometric.kind()
    override suspend fun askBiometric(title: String, back: String) = IosBiometric.ask(title, back)
    override suspend fun keepBehindBiometric(name: String, text: String?, title: String, back: String) = IosBiometric.keep(name, text, title, back)
    override suspend fun takeBehindBiometric(name: String, title: String, back: String) = IosBiometric.take(name, title, back)

    override fun now() = (NSDate().timeIntervalSince1970 * 1000).toLong()
    override fun freshZone() { NSTimeZone.resetSystemTimeZone() }
    override val hour12 get() = platform.Foundation.NSDateFormatter.dateFormatFromTemplate("j", 0u, NSLocale.currentLocale)?.contains("a") == true
    override val language get() = (NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"
    override val voice: Voice by lazy { IosVoice() }
    override val hour get() = NSCalendar.currentCalendar.component(NSCalendarUnitHour, NSDate()).toInt()
    override val battery: Int? get() = UIDevice.currentDevice.let { d -> d.batteryMonitoringEnabled = true; d.batteryLevel.takeIf { it >= 0f }?.let { (it * 100).toInt() } }
    override val batteryChanges = kotlinx.coroutines.flow.callbackFlow {
        UIDevice.currentDevice.batteryMonitoringEnabled = true
        val told = NSNotificationCenter.defaultCenter.addObserverForName(UIDeviceBatteryLevelDidChangeNotification, null, NSOperationQueue.mainQueue) { _ -> trySend(Unit) }
        awaitClose { NSNotificationCenter.defaultCenter.removeObserver(told) }
    }
    // The icon: iOS's alternate icons (Assets.xcassets, named by tools/iphone.sh), Classic the app's own. iOS tells the person each time.
    private var motion: platform.CoreMotion.CMMotionManager? = null
    override fun tilt(on: ((Float, Float) -> Unit)?) {
        motion?.stopDeviceMotionUpdates(); motion = null
        if (on == null) return
        val m = platform.CoreMotion.CMMotionManager()
        if (!m.deviceMotionAvailable) return
        m.deviceMotionUpdateInterval = 1.0 / 60
        m.startDeviceMotionUpdatesToQueue(NSOperationQueue.mainQueue) { d, _ -> d?.gravity?.useContents { on(x.toFloat().coerceIn(-1f, 1f), (-z).toFloat().coerceIn(-1f, 1f)) } }
        motion = m
    }
    override val iconChoice get() = true
    override val christmasIcon get() = true
    override fun showIcon(icon: String) {
        val name = if (icon == AppIcon.Classic.id) null else icon.replaceFirstChar { it.uppercase() }
        platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) {
            val app = UIApplication.sharedApplication
            if (app.supportsAlternateIcons && app.alternateIconName != name && app.applicationState == UIApplicationState.UIApplicationStateActive)
                app.setAlternateIconName(name) { e -> if (e != null) NSLog("App icon: ${e.localizedDescription}") }
        }
    }
    override fun today() = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "yyyy-MM-dd" }.stringFromDate(NSDate())
    override fun todayAt() = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "yyyy-MM-dd-HH-mm-ss" }.stringFromDate(NSDate())
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.compose.ui.backhandler.BackHandler(enabled, onBack)

    private val music by lazy { MpvAudio({ IosMpv.make(shown = false) }, "StreamLah/$APP_VERSION", IosControls(), host = IosHost(root / "subtitles")) }
    override fun audio(): AudioOut? = music
    override fun audioBeside(): AudioOut? = music.beside()
    override suspend fun loop(name: String, sound: ByteArray): SoundLoop? = iosLoop(sound, besideMusic = music.playing)
    override val buffers = listOf(50, 100, 200)
    override val metered = false
    /** Whether the connection is mobile data or another phone's, as the system says; so until it has said. */
    private var costs = true
    private val watchesPath = nw_path_monitor_create().also { m ->
        nw_path_monitor_set_queue(m, dispatch_get_main_queue())
        nw_path_monitor_set_update_handler(m) { path -> costs = nw_path_is_expensive(path) }
        nw_path_monitor_start(m)
    }
    override val countsData get() = costs
    override val hasMobile = true
    override suspend fun players() = emptyList<Pair<String, String>>()
    override val canFloat = platform.AVKit.AVPictureInPictureController.isPictureInPictureSupported()
    override var floating by mutableStateOf(false)
    override val playsUnseen get() = floating
    private var pip: Pip? = null
    override fun float() { pip?.tick(); pip?.start() }
    /** As last told: a player that comes to the front (the next short drama's episode) is told it too. */
    private var floatsNow: Floats? = null
    override fun floats(f: Floats?) { floatsNow = f; pip?.tell(f) }
    /**
     * Each player's own way into the small window, made once and kept while it is shown: one made again for the same picture as quickly
     * as a swipe goes (a short drama's episodes) isn't started by the system. Only the one in front ([shown]) is told to float.
     */
    private val pips = mutableMapOf<MpvVideo, Pip>()
    private fun pipToFront() {
        val front = shown?.let { pips[it] }
        pips.values.forEach { if (it !== front) it.tell(null) }
        if (pip !== front) { pip = front; front?.tell(floatsNow) }
    }
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit) = false
    override val hasTouch = true
    private val pictures get() = coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE)
    override suspend fun pictureBytes() = withContext(Dispatchers.Default) { pictures.diskCache?.bytes() ?: 0L }
    override suspend fun clearPictures() { withContext(Dispatchers.Default) { pictures.diskCache?.empty(); pictures.memoryCache?.clear() } }
    override suspend fun sweepPictures() { withContext(Dispatchers.Default) { pictures.diskCache?.sweep((NSDate().timeIntervalSince1970 * 1000).toLong() - 3_600_000) } }
    override val pagesDirs get() = listOf(pagePath("x").substringBeforeLast('/'))
    private val scripts by lazy { scripts().also { it.clearance = browsing::clear; it.captcha = browsing::captcha; if (lowMemory) it.keep = 2 } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?) = scripts.sky(setup, code, call, timeoutMs, ask)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.Default) { hereNow(path).toPath().let { p -> if (files.exists(p)) files.read(p) { readByteArray() } else null } }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)

    private var playing = false; private var light = false; private var hidden = false
    private fun settle() = Window.bars(light, hidden || playing)
    override fun bars(light: Boolean, hidden: Boolean) { this.light = light; this.hidden = hidden; settle() }
    override fun fullScreen(on: Boolean) { playing = on; settle() }
    override fun turn(way: Way?) = Window.turn(when (way) { null -> 0; Way.Tall -> 1; Way.Wide -> 2 })

    private val browsing = Browsing(IosPages, scope, ::now, note = ::note) { method, params -> runCatching { Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject }.getOrNull() }
    override val checks: List<Check> get() = browsing.waiting
    override suspend fun openCheck(check: Check) = withContext(Dispatchers.Main) { browsing.show(check) }
    override suspend fun visit(url: String, agent: String?) = withContext(Dispatchers.Main) { browsing.visit(url, agent) }
    override fun passed(url: String, cookies: Map<String, String>, agent: String?) { scope.launch(Dispatchers.Main) { browsing.passed(url, cookies, agent ?: AGENT) } }
    override val runsAidoku get() = true
    override fun aidokuWorld(keep: (Map<String, String>) -> Unit) = iosAidokuWorld(scripts.newWorld(), keep, scripts.clearance)
    // A website source's pages are WKWebViews, made and used only on the main thread: asked from another (Look in other sources, a
    // search's website shelf), WebKit stopped the app at once (the owner's iPhone, 2026-12-23).
    override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = withContext(Dispatchers.Main) { browsing.run(o) }
    override val dom: AidokuDom get() = KsoupDom
    override suspend fun forgetSite(url: String) { siteOf(url)?.let { withContext(Dispatchers.Main) { IosPages.forget(it) } } }
    override suspend fun hiddenPage(script: String, lists: Filters?): WebPage? = withContext(Dispatchers.Main) { IosPages.openWith(script, lists) }
    override val playsTube get() = true
    override suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer? = withContext(Dispatchers.Main) { runCatching { IosTube(url, headers) }.getOrNull() }
    override suspend fun siteView(url: String, popups: Boolean): SiteView? = withContext(Dispatchers.Main) { runCatching { IosSiteView(url, popups) }.getOrNull() }
    override fun personWaits(on: Boolean) = browsing.personWaits(on)
    override suspend fun pageJpeg(path: String, top: Int, bottom: Int, most: Int) = pageJpegSkia(path, top, bottom, most)
    override suspend fun sendLong(url: String, headers: Map<String, String>, body: String): Answer { val g = Net.ask(Net.request(url, headers, "POST", body.encodeToByteArray(), 120.0)); return Answer(g.code, g.data.toBytes()) }
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { val g = Net.ask(Net.request(url, headers, method, body?.encodeToByteArray())); return Answer(g.code, g.data.toBytes(), g.header("Retry-After"), g.url, g.header("Content-Type")) }
    override suspend fun leadsTo(url: String, headers: Map<String, String>, body: String?, method: String?): String? {
        val g = Net.ask(Net.request(url, headers, method, body?.encodeToByteArray(), seconds = 15.0), follow = false)
        if (g.code !in 300..399) return null
        return g.header("location")?.let { NSURL.URLWithString(it, relativeToURL = NSURL.URLWithString(url))?.absoluteString }
    }
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = Net.socket(url, onText, onEnd)
    override val canSignIn = true
    override suspend fun signIn(name: String, url: String, back: String) = withContext(Dispatchers.Main) { browsing.signIn(name, url, back) }
    override val deviceName = (if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) "iPad" else "iPhone") + " · Streamlah"
    private fun inside(zip: Path, most: Int, size: Long, wanted: (Path) -> Boolean): List<Pair<String, ByteArray>> {
        val z = files.openZip(zip)
        return z.listRecursively("/".toPath()).filter { z.metadata(it).isRegularFile && (z.metadata(it).size ?: 0) <= size && wanted(it) }.take(most).map { p -> p.name to z.read(p) { readByteArray() } }.toList()
    }
    override suspend fun unzip(bytes: ByteArray, size: Int, wanted: (String) -> Boolean) = withContext(Dispatchers.Default) { runCatching { val t = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "in${NSUUID().UUIDString}.zip"; files.write(t) { write(bytes) }; try { inside(t, 200, size.toLong()) { wanted(it.name) } } finally { files.delete(t, false) } }.getOrDefault(emptyList()) }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.Default) { val d = root / "subtitles"; files.createDirectories(d); val f = d / "${now()}-$name"; files.write(f) { write(bytes) }; NSURL.fileURLWithPath(f.toString()).absoluteString!! }
    override val version = APP_VERSION
    // An error nothing caught, kept before the app ends (its last 3), for the Logs page and to be saved and sent.
    private val crashes = root / "crashes"
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    private fun watchCrashes() {
        val before = setUnhandledExceptionHook(null)
        setUnhandledExceptionHook { e ->
            runCatching {
                files.createDirectories(crashes)
                files.write(crashes / "crash-${now()}.txt") { writeUtf8("StreamLah $APP_VERSION on ${UIDevice.currentDevice.systemName} ${UIDevice.currentDevice.systemVersion}: not caught\n${e.stackTraceToString().take(16_000)}\n") }
                files.list(crashes).sortedBy { it.name }.dropLast(3).forEach { files.delete(it) }
            }
            before?.invoke(e)
        }
    }
    init { watchCrashes() }
    // What was done with extensions lately (its last 40), in a file, as a crash ends the run that knew it.
    private val lately get() = root / "lately.txt"
    private val noting = NSLock()
    override fun note(text: String) { noting.lock(); try { runCatching {
        val was = if (files.exists(lately)) files.read(lately) { readUtf8() }.lines() else emptyList()
        files.write(lately) { writeUtf8((was + "${NSDate()} extension: ${text.take(600)}").takeLast(40).joinToString("\n")) }
    } } finally { noting.unlock() } }
    override suspend fun logs() = withContext(Dispatchers.Default) {
        runCatching { if (files.exists(lately)) files.read(lately) { readUtf8() }.lines() else emptyList() }.getOrDefault(emptyList()) +
            runCatching { if (!files.exists(crashes)) emptyList() else files.list(crashes).sortedBy { it.name }.flatMap { f -> listOf("—— ${f.name}") + files.read(f) { readUtf8() }.lines() } }.getOrDefault(emptyList())
    }
    private suspend fun engineAsk(method: String, params: JsonObject): JsonObject = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject
    override val own = OwnScreens(scope, ::engineAsk)
    init { own.onCopy = { copy(it) } }
    override fun copy(text: String): Boolean { UIPasteboard.generalPasteboard.string = text; return true }
    override val sharesText get() = true
    // Pages may be looked inside from a Mac's Safari (Develop), with the device on a cable: read by each page as it opens.
    override fun letInspect(on: Boolean) { PagesInspected.on = on }
    override fun shareText(text: String): Boolean {
        val from = topController() ?: return false
        val sheet = platform.UIKit.UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
        // An iPad shows it as a bubble, which must be told where it stands.
        sheet.popoverPresentationController?.let { p -> p.sourceView = from.view; from.view.bounds.useContents { p.sourceRect = platform.CoreGraphics.CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0) } }
        from.presentViewController(sheet, true, null)
        return true
    }
    override fun opensElsewhere(path: String) = fileThere(path)
    // The share sheet, with the file: Save to Files, AirDrop, VLC and the like.
    override fun openElsewhere(path: String, name: String): Boolean {
        val from = topController() ?: return false
        val sheet = platform.UIKit.UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(hereNow(path))), applicationActivities = null)
        sheet.popoverPresentationController?.let { p -> p.sourceView = from.view; from.view.bounds.useContents { p.sourceRect = platform.CoreGraphics.CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0) } }
        from.presentViewController(sheet, true, null)
        return true
    }
    override fun pasted(): String? = UIPasteboard.generalPasteboard.string?.takeIf { it.isNotBlank() }
    override val notes: Map<String, String> get() = own.notes
    override fun showNotes(path: String) { own.notes.remove(path); own.open(path) }
    override suspend fun showSupport(path: String) = (path in own.notes).also { if (it) showNotes(path) }
    override var onSettingsClosed: ((String) -> Unit)?
        get() = own.onClosed
        set(v) { own.onClosed = v }
    override suspend fun tip(path: String) = withContext(Dispatchers.Default) { runCatching { inside(hereNow(path).toPath(), 9, 60L shl 20) { it.name.endsWith(".dex") }.firstNotNullOfOrNull { (_, b) -> tipLink(CharArray(b.size) { (b[it].toInt() and 0xff).toChar() }.concatToString()) } }.getOrNull().orEmpty() }
    override fun here(path: String) = hereNow(path)
    override val hasWindow = false
    /** The unsigned .ipa a sideloading app (SideStore, AltStore, Sideloadly, LiveContainer) puts in this one's place. */
    override fun sideloadFile(names: List<String>) = names.firstOrNull { Regex("streamlah-ios-.*\\.ipa").matches(it) }
    override fun openPage(url: String): Boolean { val u = NSURL.URLWithString(url) ?: return false; UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any>(), null); return true }
    override val deviceFiles: DeviceFiles? by lazy { IosVideos(this, dataPath("device-folders.json"), scope) }
    override val songFiles: SongFiles? by lazy { IosSongs(this, IosVideos(this, dataPath("song-folders.json"), scope)) }
    override fun lanAddress() = lanHere()
    override fun openFilesDoor(port: Int, answer: suspend (String) -> ByteArray?): Door? = lanAddress()?.let { openIosDoor(it, port, answer) }
    override suspend fun appendBytes(path: String, bytes: ByteArray) { withContext(Dispatchers.Default) { val f = hereNow(path).toPath(); f.parent?.let { files.createDirectories(it) }; files.appendingSink(f).buffer().use { it.write(bytes) } } }
    private var picking: NSObject? = null
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty(); val ext = name.substringAfterLast('.', "").lowercase()
                if (b != null && b.isNotEmpty() && b.size < 8_000_000) scope.launch { onPicked(Subtitle(chosenSubtitleName(name), keep(name.filter { it.isLetterOrDigit() || it == '.' }.takeLast(40), b), kind = if (ext in setOf("srt", "ass", "ssa", "vtt", "ttml")) ext else "srt")) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty().substringBeforeLast('.')
                if (b != null && b.isNotEmpty() && b.size < 20_000_000) scope.launch { onPicked(name, b) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                if (b != null && b.isNotEmpty() && b.size < 200_000_000) scope.launch { onPicked(b) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun textOf(bytes: ByteArray) = textOf(bytes, null)
    override fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                // Copies iOS made for this app: moved where they go, or taken away.
                val all = didPickDocumentsAtURLs.mapNotNull { (it as? NSURL)?.let { u -> u.path?.let { p -> PickedFile(u.lastPathComponent.orEmpty(), p, copy = true) } } }
                if (all.isNotEmpty()) scope.launch { onPicked(all) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        val kinds = ends.mapNotNull { platform.UniformTypeIdentifiers.UTType.typeWithFilenameExtension(it.removePrefix(".")) }.ifEmpty { listOf(platform.UniformTypeIdentifiers.UTTypeData) }
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = kinds, asCopy = true).apply { delegate = told; allowsMultipleSelection = true }, true, null)
        return true
    }
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), platform.PhotosUI.PHPickerViewControllerDelegateProtocol {
            override fun picker(picker: platform.PhotosUI.PHPickerViewController, didFinishPicking: List<*>) {
                picker.dismissViewControllerAnimated(true, null); picking = null
                val p = (didFinishPicking.firstOrNull() as? platform.PhotosUI.PHPickerResult)?.itemProvider ?: return
                // A GIF as it is, so it moves; a photo (HEIC as often as not) as a JPEG, which is read everywhere.
                val gif = p.hasItemConformingToTypeIdentifier("com.compuserve.gif")
                p.loadDataRepresentationForTypeIdentifier(if (gif) "com.compuserve.gif" else "public.image") { data, _ ->
                    val b = if (data == null) null else if (gif) data.toBytes() else UIImage.imageWithData(data)?.let { UIImageJPEGRepresentation(it, 0.9)?.toBytes() } ?: data.toBytes()
                    if (b != null && b.isNotEmpty()) scope.launch { onPicked(b) }
                }
            }
        }
        picking = told
        val config = platform.PhotosUI.PHPickerConfiguration().apply { filter = platform.PhotosUI.PHPickerFilter.imagesFilter; selectionLimit = 1 }
        from.presentViewController(platform.PhotosUI.PHPickerViewController(configuration = config).apply { delegate = told }, true, null)
        return true
    }
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                // Opened where it is, not copied: a film is large. The access stays for as long as the app runs.
                u.startAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty()
                val path = u.absoluteString ?: return
                scope.launch { onPicked(name.substringBeforeLast('.').ifBlank { name }, path) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeMovie, platform.UniformTypeIdentifiers.UTTypeVideo, platform.UniformTypeIdentifiers.UTTypeData), asCopy = false).apply { delegate = told }, true, null)
        return true
    }
    override fun saveFiles(files: List<Pair<String, ByteArray>>, onFailed: () -> Unit, place: FilePlace?, onSaved: () -> Unit): Boolean {
        val from = topController() ?: return false
        // Written beside the app first; the picker copies it where the person chooses (Files, iCloud Drive).
        val paths = files.map { NSTemporaryDirectory().toPath() / it.first }
        if (runCatching { files.forEachIndexed { i, f -> this.files.write(paths[i]) { write(f.second) } } }.isFailure) { onFailed(); return true }
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) { picking = null; scope.launch { onSaved() } }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forExportingURLs = paths.map { NSURL.fileURLWithPath(it.toString()) }, asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickText(onFailed: () -> Unit, place: FilePlace?, onPicked: (String) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                scope.launch { if (b != null && b.isNotEmpty() && b.size < TEXT_FILE_MOST) onPicked(b.decodeToString()) else onFailed() }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    // The phone's own volume, as Android's swipe sets it (it was the player's alone, under the phone's, so 100% wasn't the phone's loudest).
    // Set through the system's volume slider, an MPVolumeView kept off the screen, which also keeps iOS's volume box away while a finger moves it.
    // Read back late as the brightness is: a swipe's steps add to what it set itself, the phone read again after a pause (its buttons may have changed it).
    // That slider in the window keeps iOS's box away from the phone's buttons too: so the player says the volume they set itself (keyedVolume),
    // and the slider is taken out as the player closes, the rest of the app having iOS's box again.
    private var volumeView: MPVolumeView? = null
    private fun systemSlider(): UISlider? {
        val v = volumeView ?: run {
            val w = UIApplication.sharedApplication.keyWindow ?: (UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow) ?: return null
            MPVolumeView(platform.CoreGraphics.CGRectMake(-2000.0, -2000.0, 10.0, 10.0)).also { w.addSubview(it); volumeView = it }
        }
        return v.subviews.firstOrNull { it is UISlider } as? UISlider
    }
    private var loudness by mutableFloatStateOf(1f)
    private var loudAt = 0L
    override val sound get() = loudness
    private var buttons by mutableStateOf<Float?>(null)
    override val keyedVolume get() = buttons
    /** The keyboard's own click, for the remote's keys. */
    override fun click() { platform.AudioToolbox.AudioServicesPlaySystemSound(1104u) }
    override fun nudgeVolume(by: Float): Float {
        val slider = systemSlider()
        if (now() - loudAt > 1500) loudness = AVAudioSession.sharedInstance().outputVolume
        loudness = (loudness + by).coerceIn(0f, 1f); loudAt = now()
        slider?.setValue(loudness, animated = false)
        return loudness
    }
    // The screen's brightness, read back, is still the old one for a while after it is set (iOS sets it slowly): a swipe adding its many small steps
    // to what was read stayed where it began. So a swipe's steps add to what it set itself; the screen is read again only after a pause (Control Centre may have changed it).
    private var swiped = 0.0; private var lightAt = 0L
    override fun nudgeBrightness(by: Float): Float {
        val s = UIScreen.mainScreen
        if (now() - lightAt > 1500) swiped = s.brightness
        if (ownLight == null) ownLight = s.brightness
        swiped = (swiped + by).coerceIn(0.0, 1.0); lightAt = now(); s.brightness = swiped; setLight = swiped
        lightWatch
        return swiped.toFloat()
    }
    /** The system's brightness before the reader or the player's swipe set its own: given back as they close. */
    private var ownLight: Double? = null
    /** What the app set, put back as it comes back from the background (where the phone had its own again). */
    private var setLight: Double? = null
    override fun brightness(level: Float?): Boolean {
        val s = UIScreen.mainScreen
        if (level == null) { ownLight?.let { s.brightness = it }; ownLight = null; setLight = null; return true }
        if (ownLight == null) ownLight = s.brightness
        s.brightness = level.toDouble().coerceIn(.01, 1.0); setLight = s.brightness
        lightWatch
        return true
    }
    // iOS's brightness is the whole phone's: left as the app set it, the home screen and other apps would have it too.
    private val lightWatch by lazy {
        listOf(NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationDidEnterBackgroundNotification, null, null) { _ -> ownLight?.let { UIScreen.mainScreen.brightness = it } },
            NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationWillEnterForegroundNotification, null, null) { _ ->
                val to = setLight ?: return@addObserverForName
                ownLight = UIScreen.mainScreen.brightness; UIScreen.mainScreen.brightness = to })
    }
    override fun keepAwake(on: Boolean) { UIApplication.sharedApplication.idleTimerDisabled = on }
    override val caster: Caster? by lazy { IosCaster() }
    override suspend fun reach(stream: Stream): Reach = try {
        val h = requestHeaders(stream.headers, emptyMap(), AGENT) + (if (stream.type != "M3U8" && stream.type != "DASH") mapOf("Range" to "bytes=0-1023") else emptyMap())
        val g = Net.ask(Net.request(stream.url, h, seconds = 25.0)); reachOf(g.code, g.header("content-type"))
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    private var shown by mutableStateOf<MpvVideo?>(null)
    override fun lead(player: Player) { (player as? MpvVideo)?.let { if (shown !== it) shown = it; pipToFront() } }
    private var players = 0
    // Another app's video or a call pauses this one's, in the small window too, as every app's does; after a call it plays on.
    private var soundLost = false
    private var pausedFor: MpvVideo? = null
    private val soundTaken = onSoundTaken({
        soundLost = true
        pausedFor = shown?.takeIf { players > 0 && it.going }?.also { it.pause() }
    }) { goOn ->
        val p = pausedFor; pausedFor = null
        // Nothing goes on unseen: the small window may have been closed meanwhile.
        val seen = floating || UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground
        if (goOn && seen && p != null && p === shown && players > 0 && !p.going) p.play()
    }
    private fun soundBack() { if (soundLost) { soundLost = false; takeSound() } }
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player {
        Volumes()
        return rememberMpv(bufferMb, software)
    }
    /** In the phone's caches, which iOS may empty and doesn't back up. */
    private val videoKeep by lazy { IosKeep((NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String).toPath() / "video", scope) }
    override val videoCache get() = videoKeep.rules
    /** Swipe's first title readied on Home: no sound session taken (another app's music plays on) until it is heard, then as a player's. */
    @Composable override fun rememberQuietPlayer(bufferMb: Int, software: Boolean): Player { val behind = LocalStore.current.prefs.keepBehind; return remember {
        MpvVideo(IosHost(root / "subtitles"), IosMpv.make(), bufferMb, software, { 1f }) { u, h, of, always -> relay(u, h, of, always) }.also { it.keeps = videoKeep; it.behindSecs = behind; it.previewCore = { IosMpv.make(shown = false) }; it.soundless = true; it.onPlay = ::soundBack
            it.onSound = { runCatching { AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null); AVAudioSession.sharedInstance().setActive(true, null) } } } }
    }
    /** The quiet player taken up by the page: the volume's slider and keys as for one of its own. */
    @Composable override fun rememberGiven(p: Player): Player {
        Volumes()
        return remember { systemSlider(); loudness = AVAudioSession.sharedInstance().outputVolume; (p as? MpvVideo)?.let { shown = it }; p }
    }
    /** While a page has a player: the phone's volume read, and the slider that keeps iOS's box away. */
    @Composable private fun Volumes() {
        DisposableEffect(Unit) { players++; onDispose { if (--players == 0) { volumeView?.removeFromSuperview(); volumeView = null; buttons = null } } }
        // The phone's buttons (or Control Centre) moving the volume, read a few times a second: not a swipe's own steps, which say the volume themselves.
        LaunchedEffect(Unit) {
            while (true) {
                delay(250)
                val v = AVAudioSession.sharedInstance().outputVolume
                val since = now() - loudAt
                // Just after a swipe the phone may settle a little off what it was set to: taken quietly.
                if (since > 1500 && kotlin.math.abs(v - loudness) > .001f) { loudness = v; if (since > 3000) buttons = v }
            }
        }
    }
    @Composable private fun rememberMpv(bufferMb: Int, software: Boolean): Player { val behind = LocalStore.current.prefs.keepBehind; return remember {
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null); AVAudioSession.sharedInstance().setActive(true, null)
        systemSlider(); loudness = AVAudioSession.sharedInstance().outputVolume
        MpvVideo(IosHost(root / "subtitles"), IosMpv.make(), bufferMb, software, { 1f }, OwnMpvNow.ready) { u, h, of, always -> relay(u, h, of, always) }.also { shown = it; it.onPlay = ::soundBack; it.keeps = videoKeep; it.behindSecs = behind; it.previewCore = { IosMpv.make(shown = false) }
            // A player whose video ended lets the app's sound go (mpv's audiounit, as it closes): taken again as another's comes on,
            // or the next short drama's episode, taking over, would stand still on its first picture.
            it.onSound = { runCatching { AVAudioSession.sharedInstance().setActive(true, null) } } } }
    }
    @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) {
        val p = player as MpvVideo
        // Pictures of the video's own shape, as the small window takes its shape from them.
        var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val fit = p.looks.fit; val ratio = p.ratio; val tall = p.height
        val larger = p.upscaling.isNotEmpty()
        LaunchedEffect(room, fit, ratio, tall, larger) {
            (p.core as? IosMpv)?.stretch(fit.stretches)
            if (room.width > 0 && room.height > 0) {
                val (w, h) = if (fit != Fit.Fit) room.width to room.height else if (room.width > room.height * ratio) (room.height * ratio).toInt() to room.height else room.width to (room.width / ratio).toInt()
                // No larger than the video itself: the layer enlarges it on the graphics chip, where the processor would for every picture.
                // Anime upscaling draws it larger itself, twice as large at most: asked for no more than the video's own, it had nothing to draw larger.
                val k = (if (larger) tall * 2 else tall).let { if (it in 1 until h) it.toFloat() / h else 1f }
                p.size((w * k).toInt(), (h * k).toInt())
            }
        }
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        (p.core as? IosMpv)?.let { c -> androidx.compose.ui.viewinterop.UIKitView({ VideoView(c.layer) }, modifier.onSizeChanged { room = it }, update = { it.zoom = zoom }, properties = androidx.compose.ui.viewinterop.UIKitInteropProperties(interactionMode = null)) }
        val on = p.playing
        // The screen stays on while a video plays.
        if (canFloat && !p.quiet) {
            DisposableEffect(p) {
                val made = (p.core as? IosMpv)?.let { Pip(it.layer, { shown }) { on -> floating = on } }
                if (made != null) pips[p] = made
                pip = null; pipToFront()
                onDispose { made?.end(); pips.remove(p); if (pip === made) { pip = null; floating = false }; pipToFront() }
            }
            LaunchedEffect(p) { while (true) { delay(1000); if (pip === pips[p]) pip?.tick() } }
        }
        DisposableEffect(on) { UIApplication.sharedApplication.idleTimerDisabled = on; onDispose { UIApplication.sharedApplication.idleTimerDisabled = false } }
    }

    private val saver = IosSaver()
    private suspend fun relay(url: String, headers: Map<String, String>, of: String, always: Boolean = false) = engineRelay(::engine, url, headers, of, always)
    override suspend fun keptSize(stream: Stream, most: Int, wants: (String, String) -> Boolean) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.size(relay(stream.url, h, stream.url) ?: stream.url, stream.type == "M3U8", h, most, wants) }
    override suspend fun listInside(stream: Stream) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.inside(relay(stream.url, h, stream.url) ?: stream.url, h) }
    override suspend fun pace(stream: Stream, most: Int, bytes: Long) = requestHeaders(stream.headers, emptyMap(), AGENT).let { h -> saver.pace(relay(stream.url, h, stream.url) ?: stream.url, stream.type == "M3U8", h, most, bytes) }
    override suspend fun <T> readingAt(path: String, use: (ReadAt) -> T): T? = withContext(Dispatchers.Default) {
        runCatching {
            val h = files.openReadOnly(hereNow(path).toPath())
            try { use(object : ReadAt { override val size = h.size(); override fun read(at: Long, into: ByteArray, n: Int) = h.read(at, into, 0, n).coerceAtLeast(0) }) } finally { h.close() }
        }.getOrNull()
    }
    override suspend fun fileHead(path: String, most: Int) = withContext(Dispatchers.Default) { runCatching { files.read(hereNow(path).toPath()) { val b = okio.Buffer(); while (b.size < most) { if (read(b, minOf(65_536L, most - b.size)) < 0) break }; b.readByteArray() } }.getOrNull() }
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
        val h = requestHeaders(stream.headers, emptyMap(), AGENT)
        return saver.save((if (stream.plain) null else relay(stream.url, h, stream.url)) ?: stream.url, stream.type == "M3U8", h, hereNow(dir).toPath(), name, most, parts, wants, told).toString()
    }
    override suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean {
        val ways = subtitleHeaders(text.headers, of.headers, emptyList())
        // A source may keep its subtitles unreadable, and make them out as they come.
        val by = relay(text.url, requestHeaders(ways.first(), emptyMap(), AGENT), of.url) ?: text.url
        return ways.any { h -> try {
            val g = Net.ask(Net.request(by, requestHeaders(h, emptyMap(), AGENT))); val b = g.data.toBytes()
            if (g.code !in 200..299 || b.isEmpty() || b.size > 8_000_000) false else withContext(Dispatchers.Default) { files.write(hereNow(path).toPath()) { write(b) }; true }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } }
    }
    private var task = UIBackgroundTaskInvalid
    /** A little longer after the app is left, as long as the system gives; it goes on when the app is back. */
    override fun busy(what: String?, part: Float) {
        val app = UIApplication.sharedApplication
        if (what != null && task == UIBackgroundTaskInvalid) task = app.beginBackgroundTaskWithName("downloads") { app.endBackgroundTask(task); task = UIBackgroundTaskInvalid }
        else if (what == null && task != UIBackgroundTaskInvalid) { app.endBackgroundTask(task); task = UIBackgroundTaskInvalid }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.Default) { files.deleteRecursively(hereNow(dir).toPath(), mustExist = false) } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.Default) { files.listOrNull(hereNow(dir).toPath())?.sumOf { files.metadataOrNull(it)?.size ?: 0L } ?: 0L }
    override fun fileThere(path: String) = (files.metadataOrNull(hereNow(path).toPath())?.size ?: 0L) > 0
    override fun folderThere(path: String) = files.metadataOrNull(hereNow(path).toPath())?.isDirectory == true
    // Not into the person's iCloud backup.
    private val kept by lazy { (root / "downloads").also { files.createDirectories(it); NSURL.fileURLWithPath(it.toString()).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null) } }
    override fun places() = listOf(KeepPlace(kept.toString(), tr("This device")))
    override fun freeBytes(path: String) = (NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: -1L
}

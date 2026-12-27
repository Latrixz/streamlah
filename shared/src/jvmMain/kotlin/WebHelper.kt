package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** How long Windows' (and Linux's) check waits in StreamLah's window for its first picture before it opens in a window of its own. */
internal const val INSIDE_WAIT = 5000L
/** How long a docked page waits for the helper to say it is laid over StreamLah's window, before it has a window of its own. */
internal const val DOCK_WAIT = 2000L

/** The system's own browser, in a small program beside the app: WebKit on a Mac, WebView2 on Windows, the system's WebKitGTK on Linux. */
internal class WebHelper(private val scope: CoroutineScope, private val data: File) : WebPages {
    private val windows = System.getProperty("os.name").startsWith("Win")
    private val linux = System.getProperty("os.name").startsWith("Linux")
    /** A page the person sees has a window of its own (Windows, Linux), where a Mac's is laid over StreamLah's window. */
    private val own = windows || linux
    /** The helper is here but can't start: the system lacks WebKitGTK (Linux). What installs it there, as [webKitFor] says. */
    val lacks: String? by lazy { if (linux && carried != null && !starts) webKitFor(runCatching { File("/etc/os-release").readText() }.getOrDefault("")) else null }
    private val starts by lazy { !linux || carried?.let { f -> runCatching {
        val p = ProcessBuilder(f.path, "--there").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).apply { environment().systemsOwn() }.start()
        if (p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) p.exitValue() == 0 else { p.destroyForcibly(); false }
    }.getOrDefault(false) } == true }
    private val program: File? get() = carried?.takeIf { starts }
    /** Without the app's own libraries (its launcher's LD_LIBRARY_PATH): the helper is the system's WebKitGTK's. */
    private fun MutableMap<String, String>.systemsOwn() {
        if (!linux) return
        val app = File(System.getProperty("java.home")).parentFile?.parentFile?.path ?: return
        val left = this["LD_LIBRARY_PATH"]?.split(':')?.filter { it.isNotEmpty() && !it.startsWith(app) } ?: return
        if (left.isEmpty()) remove("LD_LIBRARY_PATH") else this["LD_LIBRARY_PATH"] = left.joinToString(":")
    }
    private val carried: File? by lazy {
        val dir = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
        File(dir, if (windows) "streamlah-web.exe" else "streamlah-web").takeIf { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }
    }
    val there get() = program != null
    private val numbers = AtomicInteger(1)
    private val pages = ConcurrentHashMap<Int, Page>()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JsonElement?>>()
    private var process: Process? = null
    /** The filter lists the helper running has been given (their [Filters.id]). */
    @Volatile private var filtersSent: String? = null
    /** The page drawn in StreamLah's window now (a Mac's or Windows'): a check the person answers there. */
    var inside by mutableStateOf<PageInside?>(null)
        private set
    /** A game's page laid over StreamLah's window now (a Mac's). */
    var docked by mutableStateOf<DockedPage?>(null)
        private set
    /** StreamLah's window, which a docked page is laid over (Desktop sets it). */
    @Volatile var window: java.awt.Window? = null
    /** StreamLah or the helper is the app in front (the helper says as it changes): what is laid over a page shows only then. */
    var front by mutableStateOf(true); private set
    /** The same, read off Compose's thread. */
    @Volatile var frontNow = true; private set
    /** Told at once as that changes, on the helper's thread: a window laid over a page hides then, though StreamLah's isn't drawn
     *  (a Mac stops drawing a window another app's covers, and with it what would take that window away). */
    val onFront = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    @Synchronized private fun process(): Process? = process?.takeIf { it.isAlive } ?: program?.let { f -> runCatching {
        ProcessBuilder(f.path, File(data, "web").path).redirectError(ProcessBuilder.Redirect.DISCARD).apply {
            environment().systemsOwn()
            // Two fingers along a precision touchpad go back and forward, as in Edge (WebView2's swipe is for touch screens).
            if (windows) environment()["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"] = listOfNotNull(environment()["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"], "--enable-features=TouchpadOverscrollHistoryNavigation").joinToString(" ")
            // The proxy set in the app (or the relay of secure DNS): WebView2 is told by its arguments, the Mac's and Linux's helpers read it themselves.
            Proxying.outside?.let { to ->
                environment()["STREAMLAH_PROXY"] = to.toString()
                if (windows) environment()["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"] = listOfNotNull(environment()["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"], "--proxy-server=${to.url} --proxy-bypass-list=${NEARBY_RULES.joinToString(";")}").joinToString(" ")
            }
        }.start().also { p ->
            process = p; filtersSent = null
            // Started again: told again whether pages may be looked inside.
            if (inspectable) runCatching { p.outputStream.write((buildJsonObject { put("op", "inspectable"); put("on", true) }.toString() + "\n").toByteArray()); p.outputStream.flush() }
            Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
            Thread {
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { l -> runCatching { Json.parseToJsonElement(l).jsonObject }.getOrNull()?.let(::heard) }
                waiting.values.forEach { it.complete(null) }; waiting.clear()
                scope.launch { pages.values.toList().forEach { it.onShut?.invoke() }; pages.clear() }
            }.apply { isDaemon = true }.start()
        }
    }.getOrNull() }
    /** Pages may be looked inside (Settings › Browser › Let pages be inspected): Safari's Develop menu or Chrome's DevTools. */
    @Volatile var inspectable = false
        set(v) { if (field == v) return; field = v; if (process?.isAlive == true) say { put("op", "inspectable"); put("on", v) } }
    /** The proxy changed: the browser running ends, and starts again with it when it is next wanted. */
    @Synchronized fun proxyChanged() { process?.takeIf { it.isAlive }?.destroy() }
    private fun heard(o: JsonObject) {
        o["n"]?.jsonPrimitive?.intOrNull?.let { waiting.remove(it)?.complete(o["r"]); return }
        o["front"]?.jsonPrimitive?.booleanOrNull?.let { on ->
            frontNow = on; front = on; onFront.forEach { it(on) }
            // A page was clicked (the helper came to the front from StreamLah): what is open over the pages closes.
            if (o["page"]?.jsonPrimitive?.booleanOrNull == true) scope.launch(kotlinx.coroutines.Dispatchers.Main) { pages.values.toList().forEach { it.onPressed?.invoke() } }
            return
        }
        // A browser's key pressed while a page had the keyboard (a capital: with Shift; "tab<": the tab before): the Browser does it.
        o["key"]?.jsonPrimitive?.contentOrNull?.let { k -> scope.launch(kotlinx.coroutines.Dispatchers.Main) { BrowserKeys.press(browserKeyOf(k)) }; return }
        val p = pages[o["p"]?.jsonPrimitive?.intOrNull ?: return] ?: return
        if ("docked" in o) { p.dockedHere = true; return }
        // A picture of a page drawn in StreamLah's window, read here, off the window's thread.
        o["frame"]?.jsonPrimitive?.contentOrNull?.let { f ->
            val image = runCatching { org.jetbrains.skia.Image.makeFromEncoded(java.util.Base64.getDecoder().decode(f)).toComposeImageBitmap() }.getOrNull() ?: return
            scope.launch { p.frame = image }
            return
        }
        scope.launch {
            o["stop"]?.jsonPrimitive?.contentOrNull?.let { k -> p.onStop?.invoke(k, o["host"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["url"]?.jsonPrimitive?.contentOrNull) }
            o["ask"]?.jsonPrimitive?.contentOrNull?.let { p.onAsk?.invoke(it, o["m"]?.jsonPrimitive?.contentOrNull ?: "GET") }
            o["go"]?.jsonPrimitive?.contentOrNull?.let { p.onGo?.invoke(it) }
            o["tab"]?.jsonPrimitive?.contentOrNull?.let { p.onTab?.invoke(it) }
            if ("shut" in o) p.onShut?.invoke()
            if ("pressed" in o) withContext(kotlinx.coroutines.Dispatchers.Main) { p.onPressed?.invoke() }
        }
    }
    /** Something was shown over the pages (in a floating window of StreamLah's): each page goes beneath it. */
    fun under() = say { put("op", "under") }
    private fun say(f: JsonObjectBuilder.() -> Unit) { val p = process() ?: return; runCatching { synchronized(p) { p.outputStream.write((buildJsonObject(f).toString() + "\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush() } } }
    private suspend fun ask(ms: Long = 8000, f: JsonObjectBuilder.() -> Unit): JsonElement? { val n = numbers.getAndIncrement(); val d = CompletableDeferred<JsonElement?>(); waiting[n] = d; say { f(); put("n", n) }; return withTimeoutOrNull(ms) { d.await() }.also { waiting.remove(n) } }

    inner class Page(val n: Int) : WebPage, PageInside, DockedPage {
        override var stopAt: String? = null
            set(v) { field = v; say { put("op", "stop"); put("p", n); put("at", v) } }
        override var onGo: ((String) -> Unit)? = null
        override var onAsk: ((String, String) -> Unit)? = null
        override var onShut: (() -> Unit)? = null
        /** A website's shield stopped something ("popup", "jump"), going to [host], at [url]. */
        var onStop: ((kind: String, host: String, url: String?) -> Unit)? = null
        /** A link opened with ⌘ (Ctrl) or the middle button: for a new tab. */
        var onTab: ((String) -> Unit)? = null
        /** The page was clicked (it is a window of the helper's: StreamLah's own window never hears it). */
        var onPressed: (() -> Unit)? = null
        /** Out of sight (another tab in front), where it is a window of its own (Windows', Linux's). */
        fun hideOwn(on: Boolean) = say { put("op", "hidden"); put("p", n); put("on", on) }
        override fun tap(x: Float, y: Float) { pointer("down", x, y); pointer("up", x, y) }
        /** The sites whose pages may not send themselves to another ([StrictSites]): all the helper's pages'. */
        fun strict(sites: Set<String>) = say { put("op", "strict"); put("p", n); putJsonArray("sites") { sites.forEach { add(it) } } }
        fun popups(on: Boolean) = say { put("op", "popups"); put("p", n); put("on", on) }
        /** Its ad blocking on, or off on a site the person let ads on. */
        fun shield(on: Boolean) = say { put("op", "shield"); put("p", n); put("on", on) }
        /** Its inspector opened (Safari's Web Inspector, Chrome's DevTools), where pages may be looked inside. */
        fun inspect() = say { put("op", "inspect"); put("p", n) }
        override fun load(url: String, headers: Map<String, String>) = say { put("op", "load"); put("p", n); put("url", url); putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } } }
        override suspend fun eval(script: String) = ask { put("op", "eval"); put("p", n); put("js", script) }?.jsonPrimitive?.contentOrNull
        /** [script] run as if the person pressed (picture in picture asks for it): DevTools' way on Windows, as any script on a Mac. */
        suspend fun pip(script: String): String? = ask { put("op", "pip"); put("p", n); put("js", script) }?.jsonPrimitive?.contentOrNull?.let { r ->
            if (!r.startsWith("{")) r else runCatching { Json.parseToJsonElement(r).jsonObject["result"]?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull }.getOrNull()
        }
        override suspend fun cookies(url: String) = (ask { put("op", "cookies"); put("p", n); put("url", url) } as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
        override suspend fun agent() = eval("navigator.userAgent")?.let { runCatching { Json.parseToJsonElement(it).jsonPrimitive.content }.getOrNull() } ?: AGENT
        override fun agent(name: String) = say { put("op", "agent"); put("p", n); put("name", name) }
        override fun show(title: String, inside: Boolean) {
            // Drawn in StreamLah's window (WebKit's on a Mac and Linux, WebView2's on Windows), else in a window of its own.
            if (inside) {
                this.title = title; this@WebHelper.inside = this; size(900, 640)
                // A helper that sends no pictures (an older one, or WebView2 that can't): its own window after all, never an empty panel.
                if (own) scope.launch { delay(INSIDE_WAIT); if (frame == null && this@WebHelper.inside === this@Page && pages.containsKey(n)) { this@WebHelper.inside = null; say { put("op", "show"); put("p", n); put("title", title) } } }
            }
            else say { put("op", "show"); put("p", n); put("title", title) }
        }
        override fun close() { undock(); if (this@WebHelper.inside === this) this@WebHelper.inside = null; pages.remove(n); say { put("op", "close"); put("p", n) } }
        // A game's page on a Mac: laid over StreamLah's window, where the helper can (one from before docking had: its own window).
        override fun showWhole(title: String) {
            val w = window
            if (own || w == null) return show(title)
            this.title = title; docked = this
            w.addComponentListener(follows); (w as? java.awt.Frame)?.addWindowStateListener(minimised)
            scope.launch { delay(DOCK_WAIT); if (!dockedHere && docked === this@Page && pages.containsKey(n)) { undock(); say { put("op", "show"); put("p", n); put("title", title) } } }
        }
        @Volatile var dockedHere = false
        /** Laid over the part of StreamLah's window a page of its own holds (a website's), not the whole window as a game's is. */
        @Volatile var placedHere = false
        /** Out of sight a while where it is laid (what plays, or a sheet, is over its part of the window). */
        @Volatile var hiddenHere = false
        /** Laid where [place] says, in StreamLah's window; on Windows and Linux, which can't, a window of its own. */
        fun dockHere(title: String) {
            val w = window
            if (own || w == null) return show(title)
            this.title = title; placedHere = true
            w.addComponentListener(follows); (w as? java.awt.Frame)?.addWindowStateListener(minimised)
        }
        /** Where StreamLah's window's drawing begins on the screen (points) and its scale, as the page was last laid. */
        var drawnAt by mutableStateOf<Triple<Float, Float, Double>?>(null)
        /** Laid and shown now (not hidden beneath a panel, nor the window minimised). */
        var shownNow by mutableStateOf(false)
        val docks get() = placedHere && !own
        val owner get() = this@WebHelper
        fun hideHere(on: Boolean) { if (hiddenHere != on) { hiddenHere = on; redock() } }
        /** Where it was last put in StreamLah's window, in its pixels. */
        private var at: FloatArray? = null
        override fun place(x: Float, y: Float, width: Float, height: Float) { at = floatArrayOf(x, y, width, height); redock() }
        /** Laid again where StreamLah's window now puts it: hidden while the window is minimised. */
        fun redock() {
            val w = window ?: return; val a = at ?: return
            if (docked !== this && !placedHere) return
            val room = (w as? javax.swing.RootPaneContainer)?.contentPane ?: w
            val o = runCatching { room.locationOnScreen }.getOrNull() ?: return
            val scale = w.graphicsConfiguration?.defaultTransform?.scaleX?.takeIf { it > 0 } ?: 1.0
            val shown = !hiddenHere && w.isShowing && ((w as? java.awt.Frame)?.extendedState?.and(java.awt.Frame.ICONIFIED) ?: 0) == 0
            // Where in the window too: the helper keeps it there as the window is dragged, a late word of ours on where
            // the window was never pulling it back.
            val corner = runCatching { w.locationOnScreen }.getOrNull() ?: return
            val x = o.x + a[0] / scale; val y = o.y + a[1] / scale
            // Where StreamLah's window's drawing begins on the screen, and its scale: for what is laid over the page in a window of its own.
            drawnAt = Triple(o.x.toFloat(), o.y.toFloat(), scale); shownNow = shown
            say {
                put("op", "dock"); put("p", n); put("x", x); put("y", y); put("ox", x - corner.x); put("oy", y - corner.y)
                put("w", a[2] / scale); put("h", a[3] / scale); put("shown", shown)
            }
        }
        private val follows = object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(e: java.awt.event.ComponentEvent?) = redock()
            override fun componentResized(e: java.awt.event.ComponentEvent?) = redock()
            override fun componentHidden(e: java.awt.event.ComponentEvent?) = redock()
            override fun componentShown(e: java.awt.event.ComponentEvent?) = redock()
        }
        private val minimised = java.awt.event.WindowStateListener { redock() }
        private fun undock() {
            if (docked !== this && !placedHere) return
            if (docked === this) docked = null
            placedHere = false
            window?.let { w -> w.removeComponentListener(follows); (w as? java.awt.Frame)?.removeWindowStateListener(minimised) }
        }
        override var title = ""
        override var frame by mutableStateOf<ImageBitmap?>(null)
        override fun size(width: Int, height: Int) = say { put("op", "mirror"); put("p", n); put("w", width); put("h", height) }
        override fun pointer(kind: String, x: Float, y: Float) = say { put("op", "pointer"); put("p", n); put("kind", kind); put("x", x); put("y", y) }
        override fun scroll(x: Float, y: Float, dx: Float, dy: Float) = say { put("op", "scroll"); put("p", n); put("x", x); put("y", y); put("dx", dx); put("dy", dy) }
        override fun shut() {
            // A docked page has no window of its own to close: it goes with the panel.
            if (docked === this) { onShut?.invoke(); close(); return }
            if (this@WebHelper.inside === this) this@WebHelper.inside = null; onShut?.invoke()
        }
    }
    override suspend fun open(): WebPage? = withContext(Dispatchers.IO) {
        if (process() == null) return@withContext null
        Page(numbers.getAndIncrement()).also { p -> pages[p.n] = p; say { put("op", "open"); put("p", p.n); put("watch", if (windows) "" else watchScript("webkit.messageHandlers.sl.postMessage([u, m]);")) } }
    }
    /** The helper started, so that its first page doesn't wait for it. */
    suspend fun ahead() { withContext(Dispatchers.IO) { process() } }
    /** A page whose videos play by themselves, ad servers never asked, [script] in each frame as it begins. */
    override suspend fun openWith(script: String, lists: Filters?): WebPage? = opened(script, plays = true, site = false, popups = true, lists = lists)
    /** A website the person browses: ads blocked, its pop-ups and jumps to other sites stopped and told ([Page.onStop]). */
    suspend fun openSite(script: String, popups: Boolean, shielded: Boolean = true): Page? = opened(script, plays = false, site = true, popups = popups, shielded = shielded, lists = FilterLists.now)
    /** YouTube's own player ([DesktopTube]): it plays at once, with nothing of StreamLah's in it and nothing blocked; its links told, not gone to. */
    suspend fun openTube(): Page? = opened("", plays = true, site = true, popups = false, shielded = false)
    private suspend fun opened(script: String, plays: Boolean, site: Boolean, popups: Boolean, shielded: Boolean = true, lists: Filters? = null): Page? = withContext(Dispatchers.IO) {
        if (process() == null) return@withContext null
        Page(numbers.getAndIncrement()).also { p -> pages[p.n] = p; say {
            // Windows' pages tell what they ask for themselves (WebResourceRequested): only [script] goes in, as each page and frame begins.
            put("op", "open"); put("p", p.n); put("watch", if (windows) script else watchScript("webkit.messageHandlers.sl.postMessage([u, m]);") + script)
            put("plays", plays); put("site", site); put("popups", popups); if (!shielded) put("shield", false)
            // A private space's: its own store, in memory (a Mac's, Linux's), InPrivate (Windows'); let go when the space locks.
            if (site && PrivatePages.on) { put("private", true); PrivatePages.onForget("helper") { say { put("op", "unprivate") } } }
            putJsonArray("block") { AdShield.hosts.forEach { add(it) } }
            // The filter lists' servers too (a website the person browses, a page a video is looked for on), sent once to each helper that runs (kept there by their id).
            lists?.let { f ->
                put("filters", f.id)
                if (filtersSent != f.id) { putJsonArray("fany") { f.any.forEach { add(it) } }; putJsonArray("fthird") { f.third.forEach { add(it) } }; putJsonArray("fpages") { f.pages.forEach { add(it) } }; filtersSent = f.id }
            }
        } }
    }
    override suspend fun forget(site: String) { ask { put("op", "forget"); put("site", site) } }
    override fun serve(name: String, folder: String, bridge: String, call: suspend (String) -> String) = PageServer.serve(name, File(folder), bridge, call)
}

/** What installs WebKitGTK on the Linux [release] (/etc/os-release) says it is: its command, else the library's name. */
internal fun webKitFor(release: String): String {
    val said = release.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim().trim('"', '\'') } }.toMap()
    val kinds = (listOf(said["ID"].orEmpty()) + said["ID_LIKE"].orEmpty().split(' ')).map { it.lowercase() }
    return when {
        kinds.any { it == "debian" || it == "ubuntu" } -> "sudo apt install libwebkit2gtk-4.1-0"
        kinds.any { it == "fedora" || it == "rhel" || it == "centos" } -> "sudo dnf install webkit2gtk4.1"
        kinds.any { it == "arch" } -> "sudo pacman -S webkit2gtk-4.1"
        kinds.any { it.startsWith("opensuse") || it == "suse" } -> "sudo zypper install libwebkit2gtk-4_1-0"
        else -> "WebKitGTK 4.1 (libwebkit2gtk-4.1)"
    }
}

/** A key as the helper says it: a capital is with Shift, "tab<" the tab before. */
internal fun browserKeyOf(k: String) = when {
    k == "tab<" -> KeyPress("tab", true)
    k.length == 1 && k[0].isUpperCase() -> KeyPress(k.lowercase(), true)
    else -> KeyPress(k)
}

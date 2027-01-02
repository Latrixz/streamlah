package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reader as a computer's window shows it, with pages read before (MANGA_PAGES=<folder> with w/ a webtoon's and
 * m/ a book's, as 0.img, 1.img…); without it, pages drawn here for the tests that need none in particular. Pictures: LOOKS=<folder>.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** The platform of the reader [shot] shows. */
    private lateinit var shown: Fake
    /** Its store. */
    private lateinit var store: Store
    private class Fake(real: Platform) : Platform by real {
        /** The words read off any page, where it is translated; never done reading where [stuck]. */
        var words: List<PageWords>? = null; var stuck = false
        /** A page whose picture comes only once [late] is let go: its file's name ending so. */
        var lateOne: String? = null; val late = CompletableDeferred<Unit>()
        override val readsPictures get() = words != null
        var charge: Int? = null
        /** What time it is, where a test says: the computer's own minute could turn between two looks at it. */
        var time: Long? = null
        override fun now() = time ?: System.currentTimeMillis()
        override val battery get() = charge
        override val batteryChanges = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override suspend fun pageWords(path: String, lang: String?, rows: IntRange?): List<PageWords>? { if (stuck) awaitCancellation(); return words }
        override suspend fun pageGrounds(path: String, words: List<PageWords>) = words.map { if (it.y > 700) 0xFFC83C3C.toInt() else -1 }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val qs = body.orEmpty().split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
            return Answer(200, qs.joinToString(",", "[", "]") { "\"Traduit : ${it.uppercase()}\"" }.encodeToByteArray())
        }
        /** What is written, where a test keeps it. */
        var files: HashMap<String, String>? = null
        override suspend fun read(name: String): String? = files?.get(name)
        override suspend fun write(name: String, text: String) { files?.put(name, text) }
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override val visits = true
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val p = o["params"]!!.jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Asura Scans"); put("lang", "en"); put("latest", true) } } }
                "details" -> buildJsonObject { putJsonObject("manga") { put("url", "/s"); put("title", "Full-time Hunter"); putJsonArray("genres") { add("Manga"); add("Action") } }; putJsonArray("chapters") {} }
                "pages" -> {
                    val dir = File(pagesDir, Json.parseToJsonElement(p["chapter"]!!.jsonObject["url"]!!.jsonPrimitive.content).jsonPrimitive.content)
                    buildJsonArray { dir.listFiles()!!.sortedBy { it.name }.forEachIndexed { i, f -> addJsonObject { put("index", i); put("url", f.path) } } }
                }
                "image" -> p["url"]!!.jsonPrimitive.content.also { u -> if (lateOne?.let(u::endsWith) == true) late.await() }.let(::JsonPrimitive)
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    private fun shot(name: String, kind: String, reading: Reading, chapters: Int = 1, lang: String = "en", phone: Boolean = false, look: (ReaderLook) -> ReaderLook = { it },
                     words: List<PageWords>? = null, stuck: Boolean = false, lateOne: String? = null, light: Boolean = true, /** The chapter opened, of [chapters]; [read] are read already. */ open: Int = 0, read: Int = 0, more: ComposeUiTest.(Nav) -> Unit = {}) = runComposeUiTest {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)).also { it.words = words; it.stuck = stuck; it.lateOne = lateOne; shown = it }
        val store = Store(fake, scope).also { this@ReaderLooksTest.store = it }; val nav = Nav()
        runBlocking {
            Lang.use(lang)
            store.start().join()
            store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
            Lang.use(lang)
        }
        val t = Title("Damn Reincarnation", "/s", "asura/Asura Scans", type = "Manga")
        store.setPrefs { it.copy(readingOf = mapOf(t.key to reading), reader = look(it.reader), mangaTranslate = words != null, translateTo = "fr", graphics = if (light) it.graphics else Graphics.Full) }
        // Translated afresh: none kept from a run before.
        pagesDir.walk().filter { it.name.endsWith(".words.json") || it.name.endsWith(".said.json") }.forEach { it.delete() }
        val chapters = (1..chapters).map { n -> Episode("Chapter $n", null, n, JsonPrimitive(kind).toString().let { if (n == 1) """{"url":$it}""" else """{"url":$it,"n":$n}""" }, null, null, null) }
        chapters.take(read).forEach { store.watched(t, it, 4, 4, 1f) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides !phone) { val moves = androidx.compose.ui.platform.LocalFocusManager.current; Box(Modifier.size(if (phone) 390.dp else 1440.dp, if (phone) 760.dp else 900.dp).background(Ink.base).arrows(true, moves)) { ReaderScreen(remember { Screen.Read(t, chapters, open, 0) }, nav) } } }
        repeat(30) { Thread.sleep(100); waitForIdle() }
        more(nav)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        snap(name)
        runBlocking { Lang.use("en") }
    }

    /** A chapter only looked at (Lims, Discord): nothing kept as it is read, turned on from or closed; its pill, under the bar, keeps the place from there. */
    @Test fun previewed() { for (phone in listOf(true, false)) for (lang in if (phone) listOf("en", "ta", "ar") else listOf("en")) runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav(); var open by mutableStateOf(true)
        val t = Title("Damn Reincarnation", "/s", "asura/Asura Scans", type = "Manga"); val all = (1..3).map { Episode("Chapter $it", null, it, """{"url":"m","n":$it}""", null, null, null) }
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join(); Lang.use(lang) }
        val r = Screen.Read(t, all, 0, 0).also { it.preview = true }
        fun rest() { waitUntil(timeoutMillis = 20_000) { onAllNodesWithContentDescription(tr("Scroll by itself")).fetchSemanticsNodes().isNotEmpty() }; repeat(12) { Thread.sleep(100); waitForIdle() } }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides !phone) { Box(Modifier.size(if (phone) 390.dp else 1440.dp, if (phone) 760.dp else 900.dp).background(Ink.base)) { if (open) ReaderScreen(r, nav) } } }
        rest(); onNodeWithTag("previewing").assertExists(); snap("reader-preview-${if (phone) "phone" else "wide"}-$lang"); assertEquals(null, store.progress(t))
        runOnIdle { r.index = 1 }; rest(); assertEquals(null, store.progress(t)); assertTrue(store.marks(t).isEmpty())
        onNodeWithTag("previewing").performClick(); waitForIdle(); val keep = nav.sheet!!.actions.last(); assertEquals(tr("Keep my place here"), keep.first)
        runOnIdle { nav.sheet = null; keep.second() }; waitForIdle(); assertEquals(all[1].data, store.progress(t)!!.data); assertTrue(onAllNodesWithTag("previewing").fetchSemanticsNodes().isEmpty())
        // On from there it is kept as ever.
        runOnIdle { r.index = 2 }; rest(); assertEquals(all[2].data, store.progress(t)!!.data); runOnIdle { open = false }; waitForIdle(); runBlocking { Lang.use("en") }
    } }
    /** The phone locked locks an open private space at once, After 5 minutes chosen (Discord), its pages closed; not where that is turned off. Left alone it waits its minutes, a window made again meanwhile or not. */
    @Test fun spaceLocksWithTheScreen() = runComposeUiTest {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)); var at = 1_000_000L; fake.time = at; fake.files = HashMap()
        val store = Store(fake, scope); val nav = Nav()
        class Window : androidx.lifecycle.LifecycleOwner { override val lifecycle = androidx.lifecycle.LifecycleRegistry.createUnsafe(this) }
        fun window() = Window().also { it.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED }
        var on by mutableStateOf(window())
        fun turn(s: androidx.lifecycle.Lifecycle.State) { runOnIdle { on.lifecycle.currentState = s }; waitForIdle() }
        fun pass(ms: Long) { at += ms; fake.time = at }
        fun open() { runBlocking { assertTrue(store.openSpace("hunter22", again = true)) }; store.setSpace(lockAfter = 5); nav.stack.add(Screen.Setting(Part.Space)) }
        fun locks() = waitUntil(timeoutMillis = 10_000) { store.space == null && nav.stack.isEmpty() }
        runBlocking { store.start().join() }; store.keptNav = store.saved.profile to nav
        setContent { LocksSpaceAway(store, nav, on.lifecycle) }
        val front = androidx.lifecycle.Lifecycle.State.RESUMED; val away = androidx.lifecycle.Lifecycle.State.CREATED
        turn(front); open()
        // Left for two minutes: open still. Locked in sight, or while away: shut there and then.
        turn(away); pass(120_000); turn(front); assertTrue(store.space != null); assertEquals(1, nav.stack.size)
        store.screenLocked(); locks()
        open(); turn(away); store.screenLocked(); locks(); turn(front)
        // Turned off: only its minutes count, kept in it.
        open(); store.setSpace(own = store.space!!.own.copy(lockWithScreen = false)); store.screenLocked(); waitForIdle(); assertTrue(store.space != null)
        // Three minutes away, its window made again, three more: that is six.
        turn(away); pass(180_000); runOnIdle { on = window() }; waitForIdle(); pass(180_000); turn(front); locks()
        runBlocking { assertTrue(store.openSpace("hunter22")) }; assertFalse(store.space!!.own.lockWithScreen)
    }
    /** A chapter open in a private space that locks under it (the app put away, or closed as it was: Neko Daioh, Discord) isn't in the profile's Keep watching, neither as its page is kept nor as it closes. */
    @Test fun spaceLocksUnderAChapter() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        val t = Title("Damn Reincarnation", "/s", "asura/Asura Scans", type = "Manga"); val chapter = Episode("Chapter 1", null, 1, """{"url":"m"}""", null, null, null)
        runBlocking {
            store.start().join(); assertTrue(store.openSpace("hunter22", again = true))
            store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        }
        var up by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1440.dp, 900.dp).background(Ink.base)) { if (up) ReaderScreen(remember { Screen.Read(t, listOf(chapter), 0, 0) }, nav) } } }
        waitUntil(timeoutMillis = 15_000) { (store.saved.history.firstOrNull()?.positionMs ?: 0) > 0 }
        runBlocking { store.lockSpace() }; assertTrue(store.space == null); assertEquals(emptyList(), store.saved.history.map { it.title.name })
        repeat(12) { Thread.sleep(100); waitForIdle() }
        up = false; waitForIdle()
        assertEquals(emptyList(), store.saved.history.map { it.title.name }, "The space's chapter is in the profile's Keep watching"); assertTrue(store.saved.marks.isEmpty())
    }

    companion object {
        /** Pages to read: MANGA_PAGES, else a book's (a drawing in white margins) and a webtoon's tall slices, drawn once. */
        val pagesDir: File by lazy {
            System.getenv("MANGA_PAGES")?.let(::File) ?: File(System.getProperty("java.io.tmpdir"), "streamlah-reader-pages").also { root ->
                fun draw(dir: String, n: Int, w: Int, h: Int, paint: (java.awt.Graphics2D, Int) -> Unit) {
                    val d = File(root, dir).apply { mkdirs() }
                    for (i in 0 until n) {
                        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
                        val g = img.createGraphics(); paint(g, i); g.dispose()
                        javax.imageio.ImageIO.write(img, "png", File(d, "$i.img"))
                    }
                }
                draw("m", 4, 900, 1300) { g, i ->
                    g.color = java.awt.Color.WHITE; g.fillRect(0, 0, 900, 1300)
                    g.color = java.awt.Color(40, 40, 46); g.fillRect(110, 130, 680, 1040)
                    g.color = java.awt.Color(236, 200, 150); g.fillOval(250, 300, 400, 400)
                    g.color = java.awt.Color(200, 60, 60); g.fillRect(180, 800, 540, 260)
                    g.color = java.awt.Color.WHITE; g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 120); g.drawString("${i + 1}", 400, 1000)
                }
                // A comic's pages (p): a wide panel over two over two with a leaning gutter; one drawing; four rows; two.
                draw("p", 4, 900, 1300) { g, i ->
                    g.color = java.awt.Color.WHITE; g.fillRect(0, 0, 900, 1300)
                    fun panel(n: Int, hue: Float, vararg at: Int) { val p = java.awt.Polygon(IntArray(at.size / 2) { at[it * 2] }, IntArray(at.size / 2) { at[it * 2 + 1] }, at.size / 2)
                        g.color = java.awt.Color.getHSBColor(hue, .45f, .8f); g.fill(p); g.color = java.awt.Color.BLACK; g.stroke = java.awt.BasicStroke(5f); g.draw(p)
                        g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 90); val b = p.bounds; g.drawString("$n", b.centerX.toInt() - 25, b.centerY.toInt() + 30) }
                    when (i) {
                        0 -> { panel(1, .1f, 50, 50, 850, 50, 850, 400, 50, 400); panel(2, .3f, 480, 420, 850, 420, 850, 800, 420, 800); panel(3, .5f, 50, 420, 460, 420, 400, 800, 50, 800); panel(4, .7f, 300, 820, 850, 820, 850, 1250, 300, 1250); panel(5, .9f, 50, 820, 280, 820, 280, 1250, 50, 1250) }
                        1 -> panel(1, .2f, 50, 50, 850, 50, 850, 1250, 50, 1250)
                        2 -> for (k in 0..3) panel(k + 1, k / 4f, 50, 50 + k * 302, 850, 50 + k * 302, 850, 334 + k * 302, 50, 334 + k * 302)
                        else -> { panel(1, .4f, 50, 50, 850, 50, 850, 600, 50, 600); panel(2, .8f, 50, 620, 850, 620, 850, 1250, 50, 1250) }
                    }
                }
                // A webtoon's slices with a much longer one among them (j/1), black, the others striped.
                for ((i, h) in listOf(2600, 6000, 2600, 2600).withIndex()) {
                    val img = java.awt.image.BufferedImage(800, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    val g = img.createGraphics()
                    for (y in 0 until h step 20) { g.color = if (i == 1) java.awt.Color.BLACK else java.awt.Color.getHSBColor((i * 2600 + y) / 10400f, .45f, .9f); g.fillRect(0, y, 800, 20) }
                    g.dispose(); javax.imageio.ImageIO.write(img, "png", File(File(root, "j").apply { mkdirs() }, "$i.img"))
                }
                // Du5ht's chapter, ending in two groups' banners (e), and one all in sight at once (f).
                for ((dir, heights) in listOf("e" to listOf(5000, 5000, 820, 280), "f" to listOf(300, 300)))
                    heights.forEachIndexed { i, h -> draw(dir, 1, 800, h) { g, _ -> g.color = java.awt.Color.getHSBColor(i / 4f, .5f, .8f); g.fillRect(0, 0, 800, h) }; File(root, "$dir/0.img").renameTo(File(root, "$dir/p$i.img")) }
                // A chapter of very many pages (l), none the same colour as the one beside it.
                draw("l", 130, 80, 160) { g, i -> g.color = java.awt.Color.getHSBColor((i % 10) / 10f, .5f, .8f); g.fillRect(0, 0, 80, 160) }
                // One drawing cut into pictures shaped as a book's pages (s).
                draw("s", 6, 800, 1280) { g, i -> for (y in 0 until 1280 step 2) for (x in 0 until 800 step 4) {
                    val far = i * 1280 + y; val v = (128 + 60 * kotlin.math.sin(x / 31.0 + far / 90.0) + 40 * kotlin.math.sin(x / 13.0 - far / 70.0)).toInt()
                    g.color = java.awt.Color(v, v, v * 3 / 4); g.fillRect(x, y, 4, 2)
                } }
                draw("w", 4, 800, 2600) { g, i ->
                    for (y in 0 until 2600 step 20) { g.color = java.awt.Color.getHSBColor((i * 2600 + y) / 10400f, .45f, .9f); g.fillRect(0, y, 800, 20) }
                    g.color = java.awt.Color(30, 30, 30); g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 140); g.drawString("${i + 1}", 330, 1300)
                }
            }
        }
    }

    /**
     * A source that says only "Manga" of a strip (Du5ht, Discord: Automatic read it from the right): its pictures, shaped as a book's
     * pages (s), have one drawing going on through them, and it is read as a long strip, the next time at once. A book's pages (m) stay as they were, and so does what the person chose.
     */
    @Test fun stripSaidToBeManga() {
        for ((kind, own, want) in listOf(Triple("s", null, "Long strip"), Triple("m", null, "Right to left"), Triple("s", Reading.Right, null))) runComposeUiTest {
            StripsFound.titles.clear()
            val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
            val t = Title("Full-time Hunter", "/s", "asura/Asura Scans", type = "Manga")
            runBlocking { store.start().join(); store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join(); store.details(t) }
            assertEquals(Reading.Right, readingFor(store.known(t)!!.tags, "en"))
            if (own != null) store.setPrefs { it.copy(readingOf = mapOf(t.key to own)) }
            val r = Screen.Read(t, listOf(Episode("Chapter 1", null, 1, """{"url":"$kind"}""", null, null, null)), 0, 0)
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 760.dp).background(Ink.base)) { ReaderScreen(r, nav) } } }
            repeat(40) { Thread.sleep(100); waitForIdle() }
            assertEquals(want == "Long strip", t.key in StripsFound.titles, kind)
            onNodeWithContentDescription(tr("Reader settings")).performClick(); repeat(8) { Thread.sleep(100); waitForIdle() }
            if (want != null) onNodeWithText(tr("Automatic ({1})", tr(want))).assertExists() else onNodeWithText(tr("Right to left")).assertExists()
            snap("reader-auto-$kind-${own ?: "auto"}")
        }
        StripsFound.titles.clear()
    }

    /** Real chapters (STRIPS=<folder> of strip-… and pages-… folders): each told for what it is. */
    @Test fun realChapters() {
        val root = System.getenv("STRIPS")?.let(::File) ?: return
        val platform = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val wrong = ArrayList<String>()
        for (d in root.listFiles()!!.filter { it.isDirectory }.sorted()) runBlocking {
            val files = d.listFiles()!!.sorted().take(8).map { it.path }; val sizes = files.associateWith { pageDims(it) }
            val tall = webtoon(files.take(6).mapNotNull { sizes[it]?.let { (w, h) -> w.toFloat() / h } })
            val edges = files.map { platform.pageGrey(it)?.let(::edgesOf) }
            val seams = edges.zipWithNext().count { (a, b) -> a != null && b != null && goesOn(a.bottom, b.top) }
            val found = tall || StripFinder(platform).strip(files) { sizes[it] }
            println("${d.name}: ${if (found) "strip" else "pages"} tall=$tall seams=$seams uneven=${unevenCuts(sizes.values.filterNotNull())} ${sizes.values}")
            if (found != d.name.startsWith("strip")) wrong += d.name
        }
        println("WRONG: $wrong"); assertTrue(wrong.none { it.startsWith("pages") }, "$wrong")
    }

    /** Lims's bookmarks: the key in the top bar keeps the page, lit once kept; B on a keyboard takes it away again. A phone, in English and Tamil. */
    @Test fun bookmark() { for (lang in listOf("en", "ta")) shot("reader-bookmark-$lang", "m", Reading.Pages, lang = lang, phone = true) {
        onNodeWithContentDescription(tr("Bookmark")).performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithContentDescription(tr("Remove bookmark")).assertExists()
        // The mouse off the key, its name gone with it.
        fun away() { onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(10f, 400f)) }; repeat(5) { Thread.sleep(100); waitForIdle() } }
        away(); onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.B) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithContentDescription(tr("Bookmark")).assertExists()
        // Kept again, for the picture: lit, its line on the bar of pages.
        onNodeWithContentDescription(tr("Bookmark")).performClick(); away()
    } }
    /** At page [n] of 4: the bars say so, or the number under the page once they are away. */
    private fun ComposeUiTest.pageIs(n: Int) = assertTrue(onAllNodesWithText("Page $n of 4").fetchSemanticsNodes().size + onAllNodesWithText("$n / 4").fetchSemanticsNodes().size > 0, "at page $n")
    /**
     * The bars go once the pages are moved, as the novel reader's do (Du5ht, Discord): a swipe, a wheel, a key or a tap that turns, in
     * the strip, a page at a time and two side by side; a tap in the middle brings them back. They stay while a page is chosen on the bar.
     */
    @Test fun barsGoOnceMoved() {
        val k = androidx.compose.ui.input.key.Key
        fun ComposeUiTest.root() = onAllNodes(isRoot()).onFirst()
        fun ComposeUiTest.bars(on: Boolean, why: String) = assertEquals(if (on) 1 else 0, onAllNodesWithTag("page-bar").fetchSemanticsNodes().size, why)
        fun ComposeUiTest.back() { root().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle(); bars(true, "a tap brings them back") }
        for ((n, way) in listOf(Reading.Strip, Reading.Pages, Reading.Right).withIndex()) for (wide in listOf(false, true)) shot("reader-bars-go-$n-$wide", if (way == Reading.Strip) "w" else "m", way, phone = !wide) {
            bars(true, "as it opens")
            root().performTouchInput { if (way == Reading.Strip) swipeUp(centerY, centerY - 300f, 200) else if (way == Reading.Right) swipeRight(centerX - 150f, centerX + 150f, 200) else swipeLeft(centerX + 150f, centerX - 150f, 200) }; idle()
            bars(false, "$way: a swipe"); back()
            // A page all in sight on an upright phone has nothing for a wheel to move.
            if (wide || way == Reading.Strip) { root().performMouseInput { advanceEventTime(500); scroll(2f, ScrollWheel.Vertical) }; idle(); bars(false, "$way: a wheel"); back() }
            root().performKeyInput { pressKey(k.DirectionUp) }; idle(); bars(false, "$way: a key"); back()
            root().performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .05f, centerY)) }; mainClock.advanceTimeBy(400); idle(); bars(false, "$way: a tap at the side"); back()
            // Chosen on the bar: it moves the pages, and stays.
            onNodeWithTag("page-bar").performTouchInput { click(center) }; idle(); bars(true, "$way: the page bar")
        }
    }
    /** A trackpad's scroll down a tall page wobbles sideways at its end: no page turns. A clear swipe turns one, each way. */
    @Test fun swipes() { if (System.getenv("MANGA_PAGES") != null) shot("reader-swipes", "w", Reading.Pages) {
        fun at(n: Int) = pageIs(n)
        at(1)
        repeat(12) { k -> onRoot().performMouseInput { scroll(2f, ScrollWheel.Vertical); scroll(if (k % 2 == 0) .4f else -.4f, ScrollWheel.Horizontal) }; mainClock.advanceTimeBy(30) }
        repeat(3) { Thread.sleep(100); waitForIdle() }; at(1)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(2)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(-1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(1)
    } }
    /**
     * A page turned curls over as the novel reader's (Lims, Discord): held mid-turn, for the picture, on a phone and in a wide window, one page and
     * two, from the left and the right, in Arabic too; let go, the next is read, and it is that one a touch reaches (the page turned lay over it, unseen).
     */
    @Test fun pagesCurl() {
        val white: (ReaderLook) -> ReaderLook = { it.copy(ground = PageGround.White) }
        for ((name, way, phone) in listOf(Triple("phone", Reading.Pages, true), Triple("phone-right", Reading.Right, true), Triple("wide", Reading.Pages, false), Triple("wide-right", Reading.Right, false)))
            for (lang in if (phone) listOf("en", "ar") else listOf("en")) for (dark in listOf(false, true)) shot("reader-curl-$name-$lang-$dark", "m", way, lang = lang, phone = phone, light = false, look = if (dark) { l -> l } else white) {
                val root = onAllNodes(isRoot()).onFirst(); val by = if (way == Reading.Right) 1 else -1
                root.performTouchInput { down(androidx.compose.ui.geometry.Offset(if (by < 0) width * .92f else width * .08f, height * .5f)); repeat(9) { moveBy(androidx.compose.ui.geometry.Offset(by * width * .05f, 0f)) } }; idle()
                snap("reader-curl-$name-$lang-$dark-held")
                root.performTouchInput { repeat(6) { moveBy(androidx.compose.ui.geometry.Offset(by * width * .05f, 0f)) }; up() }; idle()
                // Two side by side: the first alone, then the second and third.
                val now = if (phone) 2 else 3
                assertTrue(onAllNodesWithText("$now / 4").fetchSemanticsNodes().isNotEmpty(), "$name $lang: at $now")
                root.performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
                onNodeWithTag("page-bar").assertExists()
            }
    }
    /** How pages turn is chosen (genome, Discord): slid, the next is seen coming after a tap; with None it is there. A finger's drag turns either, one page and two side by side. */
    @Test fun pagesTurnAsChosen() { for (turn in listOf(PageTurn.Slide, PageTurn.None)) for ((name, way, phone) in listOf(Triple("phone", Reading.Pages, true), Triple("right", Reading.Right, true), Triple("wide", Reading.Pages, false)))
        shot("reader-turn-$turn-$name", "m", way, phone = phone, light = false, look = { it.copy(turn = turn, ground = PageGround.White) }) {
            val root = onAllNodes(isRoot()).onFirst(); val on = if (way == Reading.Right) .08f else .92f
            // Two side by side: the first alone, then the second and third.
            val then = if (phone) 2 else 3
            fun at(n: Int) = onAllNodesWithText("$n / 4").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText("Page $n of 4").fetchSemanticsNodes().isNotEmpty()
            root.performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle(); assertTrue(at(1))
            // A tap waits 0.3 s to know it isn't the first of two (a zoom).
            val drawn = turning(300) { root.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * on, height * .5f)) } }
            if (turn == PageTurn.None) assertTrue(drawn <= 3, "$name: there at once, drawn $drawn ways") else assertTrue(drawn > 4, "$name: slid, drawn $drawn ways")
            idle(); assertTrue(at(then), "$turn $name")
            // Back by a finger: the pages move with it, and let go it is the one before.
            root.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * (1 - on), height * .5f)); repeat(14) { moveBy(androidx.compose.ui.geometry.Offset(width * (if (on > .5f) .05f else -.05f), 0f)) } }; idle()
            snap("reader-turn-$turn-$name-held"); root.performTouchInput { up() }; idle(); assertTrue(at(1), "$turn $name back")
        }
    }
    /** Panel by panel (the owner): a tap, a key and scrolling by itself go from panel to panel, then to the next page, back from its last; a double tap shows the page whole; a page of one drawing is turned as ever. The files read stay as they were. */
    @Test fun panelByPanel() { for (others in OtherPanels.entries) for ((name, way, phone) in listOf(Triple("phone", Reading.Right, true), Triple("wide", Reading.Pages, false)))
        shot("reader-panels-$others-$name", "p", way, phone = phone, light = false, look = { it.copy(panels = true, otherPanels = others, turn = PageTurn.Slide) }) {
            val files = File(pagesDir, "p").listFiles()!!.sortedBy { it.name }; val were = files.map { it.readBytes().contentHashCode() }
            val root = onAllNodes(isRoot()).onFirst(); val on = if (way == Reading.Right) .08f else .92f
            fun at(n: Int) = onAllNodesWithText("$n / 4").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText("Page $n of 4").fetchSemanticsNodes().isNotEmpty()
            fun tap(x: Float) { root.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * x, height * .5f)) }; mainClock.advanceTimeBy(1200); idle() }
            fun picture(n: String): IntArray { snap("reader-panels-$others-$name-$n"); return root.captureToImage().toPixelMap().buffer.copyOf() }
            tap(.5f); assertTrue(at(1)); var last = picture("1")
            for (n in 2..5) { tap(on); assertTrue(at(1), "$others $name: panel $n is on the first page"); val now = picture("$n"); assertFalse(now.contentEquals(last), "$others $name: panel $n looks another"); last = now }
            // The whole page, and back to its panel.
            fun twice() { root.performTouchInput { doubleClick(center) }; mainClock.advanceTimeBy(1200); idle() }
            twice(); assertFalse(picture("whole").contentEquals(last)); twice(); assertTrue(at(1)); assertTrue(picture("again").contentEquals(last), "$others $name: as it was")
            tap(on); assertTrue(at(2), "$others $name: on to the next page"); tap(on); assertTrue(at(3), "$others $name: one drawing is one step"); val first = picture("third")
            tap(1 - on); assertTrue(at(2)); tap(1 - on); assertTrue(at(1)); assertTrue(picture("back").contentEquals(last), "$others $name: gone back to at its last panel")
            tap(on); tap(on); assertTrue(at(3)); assertTrue(picture("third-again").contentEquals(first))
            // A remote's or a keyboard's.
            val key = if (way == Reading.Right) androidx.compose.ui.input.key.Key.DirectionLeft else androidx.compose.ui.input.key.Key.DirectionRight
            for (n in 1..3) { root.performKeyInput { pressKey(key) }; mainClock.advanceTimeBy(1200); idle(); assertTrue(at(3), "$others $name: key $n") }
            root.performKeyInput { pressKey(key) }; mainClock.advanceTimeBy(1200); idle(); assertTrue(at(4))
            assertEquals(were, files.map { it.readBytes().contentHashCode() }); assertEquals(files.map { it.name }, File(pagesDir, "p").listFiles()!!.map { it.name }.sorted())
        }
    }
    /** Panel by panel under Reader settings: the choice of the others comes with it; in a long strip it says it is not for that. */
    @Test fun panelsChosen() { for ((lang, phone) in listOf("en" to true, "ta" to true, "zh" to true, "ar" to true, "en" to false)) for (way in listOf(Reading.Right, Reading.Strip)) shot("reader-panels-choice-$lang-$phone-$way", if (way == Reading.Strip) "w" else "p", way, lang = lang, phone = phone) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); idle()
        fun to(words: String) { onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(words)); idle() }
        to(tr("Panel by panel")); onNodeWithText(tr("The other panels")).assertDoesNotExist()
        onNodeWithText(tr("Panel by panel")).performTouchInput { click(center) }; idle(); assertTrue(store.prefs.reader.panels)
        if (way == Reading.Strip) { onNodeWithText(tr("Only page by page or right to left, not in a long strip")).assertExists(); onNodeWithText(tr("The other panels")).assertDoesNotExist() }
        else { to(tr("The other panels")); onNodeWithText(tr("Hidden until you get to them"), useUnmergedTree = true).performTouchInput { click(center) }; idle(); assertEquals(OtherPanels.Hidden, store.prefs.reader.otherPanels) }
        snap("reader-panels-choice-$lang-$phone-$way-open")
    } }
    /** Page turn under Reader settings: Curl where it can be, only Slide and None where graphics are light, where it already slides. */
    @Test fun pageTurnChosen() { for ((lang, phone) in listOf("en" to true, "ta" to true, "zh" to true, "en" to false)) for (light in listOf(false, true)) shot("reader-turn-choice-$lang-$phone-$light", "m", Reading.Right, lang = lang, phone = phone, light = false, look = { it.copy(fit = PageFit.Whole) }) {
        if (light) { store.setPrefs { it.copy(graphics = Graphics.Light) }; idle() }
        onNodeWithContentDescription(tr("Reader settings")).performClick(); idle()
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Page turn"))); idle()
        snap("reader-turn-choice-$lang-$phone-$light-open")
        assertEquals(if (light) 0 else 1, onAllNodesWithText(tr("Curl")).fetchSemanticsNodes().size)
        // Slide is what it does there already: nothing is changed for the other devices.
        if (light) { onNodeWithText(tr("Slide"), useUnmergedTree = true).performTouchInput { click(center) }; idle(); assertEquals(PageTurn.Curl, store.prefs.reader.turn) }
        onAllNodesWithText(tr("None"), useUnmergedTree = true).onFirst().performTouchInput { click(center) }; idle(); assertEquals(PageTurn.None, store.prefs.reader.turn); assertEquals(PageTurn.Curl, store.prefs.ambience.turn)
    } }
    /** Held along the bar, a page is seen before it is gone to (Lims, Discord): its picture and its number, one far ahead fetched for it, a webtoon's slice too; let go, it is gone to and the card is away. */
    @Test fun barPreview() { for ((name, kind, way) in listOf(Triple("pages", "m", Reading.Pages), Triple("right", "m", Reading.Right), Triple("strip", "w", Reading.Strip))) for (phone in listOf(true, false)) shot("reader-bar-preview-$name-$phone", kind, way, phone = phone) {
        val bar = onNodeWithTag("page-bar"); val to = if (way == Reading.Right) .34f else .66f
        onNodeWithTag("page-card").assertDoesNotExist()
        bar.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(if (to > .5f) 30f else -30f, 0f)); moveTo(androidx.compose.ui.geometry.Offset(width * to, centerY)) }; idle(); idle()
        onNodeWithTag("page-card").assertExists(); onNodeWithTag("page-card-picture", useUnmergedTree = true).assertExists(); onNodeWithText("3 / 4").assertExists()
        snap("reader-bar-preview-$name-$phone-held")
        bar.performTouchInput { up() }; idle()
        onNodeWithTag("page-card").assertDoesNotExist(); onNodeWithText("Page 3 of 4").assertExists(); onNodeWithText("Back to page 1").assertExists()
    } }
    /** A wheel on a page shown whole turns it, one a notch. */
    @Test fun wheel() { if (System.getenv("MANGA_PAGES") != null) shot("reader-wheel", "m", Reading.Pages) {
        onNodeWithText("Page 1 of 4").assertExists()
        onRoot().performMouseInput { scroll(1f, ScrollWheel.Vertical) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        pageIs(2)
    } }
    /** The arrow keys: left and right turn, down scrolls a tall page and then turns, up comes back. */
    @Test fun keys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-keys", "m", Reading.Pages) {
        fun at(n: Int) = pageIs(n)
        fun press(k: androidx.compose.ui.input.key.Key) { onRoot().performKeyInput { pressKey(k) }; repeat(8) { Thread.sleep(100); waitForIdle() } }
        at(1); press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionLeft); at(1)
        press(androidx.compose.ui.input.key.Key.DirectionDown); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionUp); at(1)
        // After the settings are opened and closed, the keys still reach the reader.
        press(androidx.compose.ui.input.key.Key.Enter)
        onNodeWithContentDescription("Reader settings").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Reader settings").assertExists()
        onNodeWithContentDescription("Close").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Reader settings").assertDoesNotExist()
        press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
    } }
    /** In the long strip, down and up move it. */
    @Test fun stripKeys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-strip-keys", "w", Reading.Strip) {
        repeat(12) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("1 / 4").assertDoesNotExist()
        repeat(20) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("1 / 4").assertExists()
    } }
    /** A page chosen from the list, or along the bar, is gone to; Back to returns to where it was read. */
    private fun ComposeUiTest.jumps(nav: Nav) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun idle() = repeat(8) { Thread.sleep(100); waitForIdle() }
        at(1)
        onNodeWithText("Page 1 of 4").performClick(); idle()
        assertEquals(4, nav.sheet!!.actions.size)
        runOnIdle { nav.sheet!!.actions[2].second(); nav.sheet = null }; idle()
        at(3); onNodeWithText("Back to page 1").assertExists()
        onNodeWithText("Back to page 1").performClick(); idle()
        at(1); onNodeWithText("Back to page 1").assertDoesNotExist()
        // Along the bar: its far end is the last page.
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(right - 30.dp.toPx(), bottom - 68.dp.toPx())) }; idle()
        at(4); onNodeWithText("Back to page 1").assertExists()
        // Another chapter from the list, and back to the page left in the first.
        onNodeWithText("Chapter 1").performClick(); idle()
        runOnIdle { nav.sheet!!.actions[1].second(); nav.sheet = null }; idle()
        onNodeWithText("Chapter 2").assertExists(); at(1)
        onNodeWithText("Back to Chapter 1, page 1").performClick(); idle()
        // Its bars go, as when a chapter is turned to: a tap brings them back.
        onRoot().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
        onNodeWithText("Chapter 1").assertExists(); at(1)
    }
    /** The bar with a remote or a keyboard: its arrows hold a page, Back lets go of it, OK goes there; read from the right, Left goes on. */
    @Test fun barKeys() { for (way in listOf(Reading.Pages, Reading.Right)) shot("reader-bar-keys-$way", "m", way, phone = true) {
        val k = androidx.compose.ui.input.key.Key; val on = if (way == Reading.Right) k.DirectionLeft else k.DirectionRight
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun press(key: androidx.compose.ui.input.key.Key) { onRoot().performKeyInput { pressKey(key) }; idle() }
        onNodeWithTag("page-bar").requestFocus(); press(on); press(on); at(3); onNodeWithText("Back to page 1").assertDoesNotExist()
        press(k.Escape); at(1); press(on); press(k.Enter); at(2)
        onNodeWithText("Back to page 1").assertExists(); press(k.DirectionUp); press(k.Enter); at(1)
    } }
    @Test fun jumpPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-pages", "m", Reading.Pages, 2) { jumps(it) } }
    @Test fun jumpStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-strip", "w", Reading.Strip, 2) { jumps(it) } }
    @Test fun webtoonStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-strip", "w", Reading.Strip) }
    @Test fun webtoonPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-pages", "w", Reading.Pages) }
    @Test fun mangaStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-strip", "m", Reading.Strip) }
    @Test fun mangaPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-pages", "m", Reading.Pages) }

    /** Words on the page: on the white margin and the red box (the colour around them each covered in), across the face; a column written down (its room widened to hold its longest word). */
    private val balloons = listOf(PageWords(300, 40, 300, 60, "what happened?", 1), PageWords(220, 860, 460, 160, "does this mean I have to stay like this until my body recovers?", 3), PageWords(60, 300, 64, 272, "爸爸", 1))

    /**
     * A page translated: what it says drawn over it, in the colour around each balloon, as large as fits, centred, sharp at the
     * screen's size, no new picture made of it. On a computer, a phone (its words smaller), and the page's margins cut.
     */
    @Test fun translated() {
        for ((n, phone) in listOf("wide" to false, "phone" to true)) shot("reader-translated-$n", "m", Reading.Pages, phone = phone, words = balloons) {
            assertEquals(0, onAllNodesWithText("Translating…").fetchSemanticsNodes().size)
        }
        shot("reader-translated-cropped", "m", Reading.Pages, phone = true, look = { it.copy(crop = true) }, words = balloons)
        shot("reader-translated-strip", "m", Reading.Strip, words = balloons)
    }


    /** The page in sight still being translated: said, at its top, shown as it is meanwhile. */
    @Test fun translating() = shot("reader-translating", "m", Reading.Pages, words = balloons, stuck = true) {
        onNodeWithText("Translating…").assertExists()
    }

    /** The window as it is (not a mouse's tip over it). */
    private fun ComposeUiTest.snap(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.idle() = repeat(8) { Thread.sleep(100); waitForIdle() }
    /** The settings over a phone's pages, in a long language and a short one: the top of them, and the rest scrolled to. */
    @Test fun settingsOnAPhone() { for (lang in listOf("en", "ta", "zh")) shot("reader-settings-$lang", "m", Reading.Right, lang = lang, phone = true) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); idle()
        // The title's own way is the one set; where the ways are side by side (a short language), Automatic is there too, unlit.
        onNodeWithText(tr("Page turn")).assertExists(); onNodeWithText(tr("Right to left")).assertExists()
        snap("reader-settings-$lang-top")
        onNodeWithText(tr("Page turn")).performTouchInput { swipeUp(startY = centerY, endY = centerY - 900f) }; idle()
        onNodeWithText(tr("Keep the screen on")).assertExists()
    } }
    /** A wide window's settings at its side; a title's way set back to as its kind is read. */
    @Test fun settingsWide() = shot("reader-settings-wide", "m", Reading.Pages) { nav ->
        onNodeWithContentDescription("Reader settings").performClick(); idle()
        onNodeWithText("Two pages side by side").assertExists()
        onNodeWithText("Pages").performClick(); idle()
        runOnIdle { nav.sheet!!.actions[0].second(); nav.sheet = null }; idle()
        onNodeWithText(tr("Automatic ({1})", Reading.Strip.label)).assertExists()
    }
    /** On white, in sepia, the margins cut; the page's number while the bars are hidden. */
    @Test fun whiteSepiaCropped() = shot("reader-white-sepia-cropped", "m", Reading.Pages, phone = true, look = { it.copy(ground = PageGround.White, filter = PageFilter.Sepia, crop = true, tint = PageTint.Warm) }) {
        onAllNodes(isRoot()).onFirst().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
        onNodeWithText("1 / 4").assertExists()
    }
    /** The time and battery while the bars are hidden: in a strip of their own the page ends above, or over the page, the page's number between them; gone with the bars. */
    @Test fun timeAndBattery() { for ((n, look) in listOf<(ReaderLook) -> ReaderLook>({ it.copy(clock = ReadClock(on = true)) }, { it.copy(clock = ReadClock(true, true)) }, { it.copy(ground = PageGround.White, tint = PageTint.Warm, clock = ReadClock(on = true)) }, { it.copy(ground = PageGround.White, clock = ReadClock(true, true)) }).withIndex())
        for ((kind, way) in listOf("w" to Reading.Strip, "m" to Reading.Pages)) shot("reader-clock-$kind-$n", kind, way, phone = true, look = look) {
            val minute = 1_800_000_000_000L; shown.time = minute + 5_000; shown.charge = 82
            onNodeWithTag("reading-foot").assertDoesNotExist()
            onAllNodes(isRoot()).onFirst().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
            onNodeWithText("1 / 4").assertExists(); onNodeWithText(clockText(shown.now())).assertExists(); onNodeWithText("82%").assertExists()
            // A minute on, so is what is shown.
            shown.time = minute + 61_000; mainClock.advanceTimeBy(56_000); idle()
            onNodeWithText(clockText(minute)).assertDoesNotExist(); onNodeWithText(clockText(minute + 60_000)).assertExists()
            // The system tells of a change: shown at once.
            shown.charge = 9; shown.batteryChanges.tryEmit(Unit); idle(); onNodeWithText("9%").assertExists()
            if (n > 1) { shown.charge = 64; shown.batteryChanges.tryEmit(Unit); idle() }
        } }
    /** Fit to the height, from the right: a page wider than the phone moved across. */
    @Test fun fitHeight() = shot("reader-fit-height", "m", Reading.Right, phone = true, look = { it.copy(fit = PageFit.Height) })
    /** Settings, Manga reader: the same lines as the reader's panel, for every title, on a phone in a long language and a short one. */
    @Test fun settingsPage() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 760.dp).background(Ink.base)) { SettingPage(Part.Manga, nav) } } }
        idle()
        onNodeWithText(tr("Page turn")).assertExists(); onNodeWithText(tr("Scroll by itself")).assertDoesNotExist()
        snap("reader-settings-page-$lang-top")
        onNodeWithText(tr("Page turn")).performTouchInput { swipeUp(startY = centerY, endY = centerY - 1100f) }; idle()
        onNodeWithText(tr("Speed of scrolling by itself")).assertExists(); onNodeWithText(tr("Tap zones")).assertExists(); onNodeWithText(TapZones.Ends.label).assertExists()
        snap("reader-settings-page-$lang")
        runBlocking { Lang.use("en") }
    } }
    /** The mouse on a line of the panel (the first, one in a group's middle, a dial): its ring lies inside it, whole. */
    @Test fun panelHover() { for ((n, line) in listOf("Pages", "Crop borders", "Brightness").withIndex()) shot("reader-panel-hover-$n", "m", Reading.Pages, phone = n < 2) {
        onNodeWithContentDescription("Reader settings").performClick(); idle()
        // Brought into the panel first: its colours as swatches and tiles make it longer than the window.
        onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(line)); idle()
        onNodeWithText(line).performMouseInput { moveTo(center) }; idle()
    } }
    /**
     * A page that comes late, longer than the rest, while it is at the top of the screen partly scrolled past, grows
     * upwards: the page under it stays where it is on the screen. The long strip jumped under the finger as such pages came.
     */
    @Test fun lateLongPageDoesNotJump() { if (System.getenv("MANGA_PAGES") == null) shot("reader-late-page", "j", Reading.Strip, phone = true, lateOne = "j/1.img") {
        val strip = onNode(hasScrollToIndexAction())
        strip.performScrollToIndex(2); repeat(5) { Thread.sleep(100); waitForIdle() }
        // Back up a little: the late page (still coming) across the top, the one after it below.
        onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(10) { Thread.sleep(100); waitForIdle() }
        fun colourAt(y: Int) = onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap().let { b -> b.getColor(b.width / 2, y) }
        val y = (onAllNodes(isRoot()).onFirst().fetchSemanticsNode().size.height * .9f).toInt()
        val before = colourAt(y)
        assertTrue(before != 0xFF000000.toInt(), "the page after the late one is in sight at first")
        shown.late.complete(Unit); repeat(20) { Thread.sleep(100); waitForIdle() }
        assertEquals(before, colourAt(y), "the page under the late one stayed where it was")
        // And it did come: the late page is above, black, scrolled up to.
        onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(10) { Thread.sleep(100); waitForIdle() }
        assertEquals(0xFF000000.toInt(), colourAt(y / 2), "the late page drawn")
    } }
    /** A chapter whose last page is short, scrolled to its end, is at its last page and marked read (Du5ht, Discord); so is one that is all in sight. */
    @Test fun shortLastPageIsReached() { if (System.getenv("MANGA_PAGES") == null) {
        shot("reader-short-last", "e", Reading.Strip, phone = true) {
            onNodeWithText("Page 1 of 4").assertExists()
            repeat(14) { onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
            onNodeWithText("End of the chapter").assertExists()
            // The page before it is still the one across the middle: the last never gets there.
            val across = onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap().let { it.getColor(it.width / 2, it.height / 2) }
            assertEquals(java.awt.Color.getHSBColor(2 / 4f, .5f, .8f).rgb, across)
            pageIs(4)
            repeat(3) { onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
            onNodeWithText("4 / 4").assertDoesNotExist()
        }
        shot("reader-all-in-sight", "f", Reading.Strip, phone = true) { onNodeWithText("Page 2 of 2").assertExists() }
    } }
    /** Straight on into the next chapter (Silent Monarch, Discord): its pages follow in the same strip, the first is read, the place is the second's; off, the strip ends as it did. */
    @Test fun flowsIntoTheNext() { if (System.getenv("MANGA_PAGES") == null) {
        for ((lang, on) in listOf("en" to true, "ta" to true, "en" to false)) shot("reader-flow-$lang-$on", "e", Reading.Strip, chapters = 2, lang = lang, phone = true, look = { it.copy(flow = on) }) {
            fun at() = onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
            val t = store.saved.history.single().title; val one = """{"url":"e"}"""; val two = """{"url":"e","n":2}"""
            assertEquals(one, store.progress(t)!!.data)
            var said = false; var there = false
            repeat(if (on) 22 else 12) { i -> onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(4) { Thread.sleep(100); waitForIdle() }
                // Where it came to it stays, as the place goes from one chapter to the other too; and it never goes back to the first.
                val now = at(); repeat(3) { Thread.sleep(80); waitForIdle() }; assertEquals(now, at(), "the strip jumped, press $i")
                val inTwo = store.progress(t)!!.data == two; assertTrue(inTwo || !there, "back in the first chapter, press $i"); there = inTwo
                if (on && !said && onAllNodesWithText("Chapter 2").fetchSemanticsNodes().isNotEmpty()) { said = true; snap("reader-flow-join-$lang") } }
            assertEquals(1f, store.marks(t)[Episode("Chapter 1", null, 1, one, null, null, null).id])
            if (on) { assertTrue(said); assertEquals(two, store.progress(t)!!.data); onNodeWithText("4 / 4").assertExists(); assertEquals(1f, store.marks(t)[Episode("Chapter 2", null, 2, two, null, null, null).id], "the second is read too") } else { assertEquals(one, store.progress(t)!!.data); onNodeWithText("End of the chapter").assertExists() }
        }
    } }
    /**
     * The chapter before is above the first page (Lims, Discord): opened at the second, nothing moves as the first comes above it; scrolled up,
     * the card between them and then the first's last pages, at their own numbers. Only looked back at: read stays read, one not read isn't, and
     * the place stays in the second; gone up to its start, one not read is read from there.
     */
    @Test fun flowsBackIntoTheOneBefore() { if (System.getenv("MANGA_PAGES") == null) {
        for ((lang, read) in listOf("en" to 1, "ta" to 1, "en" to 0)) shot("reader-back-$lang-$read", "e", Reading.Strip, chapters = 3, lang = lang, phone = true, open = 1, read = read, look = { it.copy(flow = true) }) {
            val t = store.saved.history.first().title; val two = """{"url":"e","n":2}"""; val first = Episode("Chapter 1", null, 1, """{"url":"e"}""", null, null, null).id
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(k) }; repeat(12) { Thread.sleep(100); waitForIdle() } }
            fun colour() = onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap().let { it.getColor(it.width / 2, it.height / 2) }
            fun slice(i: Int) = java.awt.Color.getHSBColor(i / 4f, .5f, .8f).rgb
            // Still at the top of the second, with the first above it.
            waitUntil("the one before is above", 20_000) { onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value() > 0f }
            assertEquals(slice(0), colour()); assertEquals(two, store.progress(t)!!.data)
            press(androidx.compose.ui.input.key.Key.DirectionUp); snap("reader-back-join-$lang-$read")
            onNodeWithText(tr("End of the chapter")).assertExists(); onNodeWithText("4 / 4").assertExists()
            press(androidx.compose.ui.input.key.Key.DirectionUp); press(androidx.compose.ui.input.key.Key.DirectionUp)
            assertEquals(slice(1), colour()); onNodeWithText("2 / 4").assertExists()
            assertEquals(two, store.progress(t)!!.data, "the place stays in the second"); assertEquals(if (read == 1) 1f else null, store.marks(t)[first])
            if (read == 1) { repeat(4) { press(androidx.compose.ui.input.key.Key.DirectionDown) }; assertEquals(slice(0), colour()); assertEquals(two, store.progress(t)!!.data); assertEquals(1f, store.marks(t)[first]) }
            else { repeat(14) { press(androidx.compose.ui.input.key.Key.DirectionUp) }; onNodeWithText("1 / 4").assertExists(); assertEquals("""{"url":"e"}""", store.progress(t)!!.data); assertTrue(store.marks(t)[first]!! < 1f) }
        }
    } }
    /** One of 130 pages above: further than the list looks for the page in sight, which stays there all the same. */
    @Test fun longOneBeforeStaysAbove() { if (System.getenv("MANGA_PAGES") == null) shot("reader-back-long", "l", Reading.Strip, chapters = 2, phone = true, open = 1, look = { it.copy(flow = true) }) {
        fun down() = onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        waitUntil("the one before is above", 20_000) { down() > 0f }
        // Its 130 pages and the card: the second's first page is the 131st, at the top as it was.
        assertEquals(131 * 500f, down()); onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(10) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("130 / 130").assertExists()
    } }
    /** Where chapters begin in one strip, and which one its middle is in. */
    @Test fun stripOfChapters() {
        assertEquals(listOf(0, 5, 9), stripStarts(listOf(4, 3, 2))); assertEquals(listOf(0), stripStarts(listOf(7)))
        val starts = stripStarts(listOf(4, 3)); fun of(vararg at: Int) = at.mapIndexed { i, x -> StripItem(x, i * 100, 100) }
        assertEquals(0, stripChapter(of(2, 3, 4), 250, starts)); assertEquals(1, stripChapter(of(3, 4, 5), 250, starts)); assertEquals(0, stripChapter(emptyList(), 100, starts))
    }
    /** Scrolling by itself starts and stops from the bar, and a finger resting on the strip holds it until it is lifted (Lims, Discord). */
    @Test fun scrollsByItself() = shot("reader-scrolls-by-itself", "w", Reading.Strip, phone = true) {
        fun down() = onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        fun frames(ms: Long) { mainClock.advanceTimeBy(ms); Thread.sleep(50) }
        onNodeWithContentDescription("Scroll by itself").performClick()
        mainClock.autoAdvance = false
        frames(500); val a = down(); frames(1000); val b = down()
        assertTrue(b > a + 20, "scrolls: $a, $b")
        onRoot().performTouchInput { down(center) }; frames(300); val c = down(); frames(1500); val d = down()
        assertTrue(d - c < 1f, "held: $c, $d")
        onRoot().performTouchInput { up() }; frames(500); val e = down(); frames(1000)
        assertTrue(down() > e + 20, "lifted: $e, ${down()}")
        // The tap showed the bars: stopped from there.
        onNodeWithContentDescription("Stop scrolling").performClick(); frames(500); val f = down(); frames(1000)
        assertEquals(f, down()); onNodeWithContentDescription("Scroll by itself").assertExists()
        mainClock.autoAdvance = true
    }
    /**
     * The long strip on a phone zooms only when pinched (the owner: it zoomed as it was swiped): a thumb resting at the edge
     * while a finger swipes scrolls it; a double tap still zooms, as a pinch does.
     */
    @Test fun stripZoomsOnlyWhenPinched() = shot("reader-strip-zoom", "w", Reading.Strip, phone = true) {
        val strip = onNode(hasScrollToIndexAction())
        fun left() = strip.fetchSemanticsNode().layoutInfo.coordinates.localToRoot(androidx.compose.ui.geometry.Offset.Zero).x
        fun down() = strip.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        val a = down()
        onRoot().performTouchInput {
            down(0, center); repeat(3) { moveBy(0, androidx.compose.ui.geometry.Offset(0f, -40f)) }
            down(1, androidx.compose.ui.geometry.Offset(8f, centerY)); repeat(10) { moveBy(0, androidx.compose.ui.geometry.Offset(0f, -40f)) }; up(0); up(1)
        }; idle()
        assertTrue(down() > a + 100, "scrolled: $a, ${down()}")
        assertEquals(0f, left(), .5f, "not zoomed by a thumb and a swipe")
        // The thumb resting first, then the swipe.
        onRoot().performTouchInput {
            down(1, androidx.compose.ui.geometry.Offset(8f, centerY))
            down(0, center); repeat(10) { moveBy(0, androidx.compose.ui.geometry.Offset(0f, -40f)) }; up(0); up(1)
        }; idle()
        assertEquals(0f, left(), .5f, "not zoomed by a resting thumb, then a swipe")
        onRoot().performTouchInput { doubleClick(center) }; idle()
        assertTrue(left() < -10f, "a double tap zooms: ${left()}")
        onRoot().performTouchInput { doubleClick(center) }; idle()
        assertEquals(0f, left(), .5f, "and back")
        onRoot().performTouchInput { pinch(center - androidx.compose.ui.geometry.Offset(20f, 0f), center - androidx.compose.ui.geometry.Offset(200f, 0f), center + androidx.compose.ui.geometry.Offset(20f, 0f), center + androidx.compose.ui.geometry.Offset(200f, 0f)) }; idle()
        assertTrue(left() < -10f, "a pinch zooms: ${left()}")
    }
    /** The chapter's page or the title's, on the source's own site; the chapter's in the app's own browser too, where there is one (Lims, Discord: Open in WebView). */
    @Test fun openInTheBrowser() = shot("reader-browser", "m", Reading.Pages, phone = true) { nav ->
        onNodeWithContentDescription("Open the site").performClick(); idle()
        val inApp = listOf("This chapter in the app", "This chapter in the browser", "The title's page")
        assertEquals(inApp, nav.sheet!!.actions.map { it.first })
    }
}

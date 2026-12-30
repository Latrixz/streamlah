package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A novel's chapter as a window shows it, and its text's looks opened over it. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class NovelLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val words = (1..40).joinToString("") { n -> "<p>Paragraph $n. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home, thinking of the sect he had left.</p>" }
    /** Says nothing, slowly: each sentence takes a while, its third word said. */
    private object Quiet : Voice {
        val heard = mutableListOf<String>()
        override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
            heard += text
            val w = Regex("\\S+").findAll(text).drop(2).firstOrNull(); if (w != null) onWord(w.range.first, w.range.last + 1)
            delay(60_000)
        }
        override fun stop() {}
        override suspend fun voices() = listOf(VoiceChoice("a", "Ava", "en-US", true, 2), VoiceChoice("e", "Evan", "en-US", false, 1), VoiceChoice("s", "Samantha", "en-US", true, 0))
    }
    private class Fake(real: Platform, val html: String, val browser: Boolean = false, val remote: Boolean = false) : Platform by real {
        override val keyed get() = remote
        override val voice: Voice = Quiet
        override val visits get() = browser
        override val battery: Int? get() = 82
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "/tmp/none/p.js"
        override suspend fun readBytes(path: String) = "exports.default = {}".encodeToByteArray()
        /** Google's translator, as capitals. */
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val qs = body.orEmpty().split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
            return Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase()}\"" }.encodeToByteArray())
        }
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String {
            val v: JsonElement = when {
                "\"about\"" in call -> buildJsonObject { put("id", "lnr") }
                "\"chapter\"" in call -> JsonPrimitive("<h3>Chapter 1: The Road Home</h3>$html")
                else -> JsonArray(emptyList())
            }
            return buildJsonObject { put("value", v) }.toString()
        }
    }

    private fun shot(name: String, lang: String, wide: Boolean, pages: Boolean = false, light: Boolean = pages, setup: (Prefs) -> Prefs = { it }, remote: Boolean = false, more: ComposeUiTest.(Store) -> Unit = {}) = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words, remote = remote), scope); val nav = Nav()
        runBlocking {
            store.start().join()
            store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
            // Pages slid, not turned, to be told apart by where they are.
            store.setPrefs { setup(it.copy(bookPages = pages, graphics = if (light) Graphics.Light else it.graphics)) }
            Lang.use(lang)
        }
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        val chapters = (1..3).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide,
            androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) { val moves = androidx.compose.ui.platform.LocalFocusManager.current; Box(Modifier.size(if (wide) 1440.dp else 400.dp, if (wide) 900.dp else 860.dp).background(Ink.base).testTag("reader").arrows(remote, moves)) { NovelReaderScreen(remember { Screen.Novel(t, chapters, 0) }, nav) } } }
        repeat(20) { Thread.sleep(100); waitForIdle() }
        more(store)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { Lang.use("en") }
    }

    @Test fun chapter() = shot("novel", "en", true) {
        assertTrue(onAllNodesWithText("Paragraph 1.", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
    /** The time and battery while the bars are hidden: scrolled, under the words or over them with how much is read; page by page beside the page's number. */
    @Test fun timeAndBattery() { for ((lang, paper) in listOf("en" to Paper.Night, "ta" to Paper.Sepia, "ar" to Paper.Day)) for (way in listOf("strip", "clear", "pages"))
        shot("novel-clock-$lang-$way", lang, false, pages = way == "pages", setup = { it.copy(paper = paper, bookTint = if (lang == "ta") PageTint.Warm else PageTint.None, ambience = it.ambience.copy(clock = ReadClock(true, way == "clear"))) }) {
            onNodeWithTag("reading-foot").assertDoesNotExist()
            onAllNodes(isRoot()).onFirst().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); repeat(8) { Thread.sleep(100); waitForIdle() }
            onNodeWithTag("reading-foot").assertExists(); onNodeWithText(tr("{1}%", 82)).assertExists()
        } }
    /** Lims's bookmarks: the key keeps the paragraph at the top, with its first words. A phone, in English and Tamil. */
    @Test fun bookmark() { for (lang in listOf("en", "ta")) shot("novel-bookmark-$lang", lang, false) { s ->
        onNodeWithContentDescription(tr("Bookmark")).performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        assertEquals(1, s.bookmarks().size); onNodeWithContentDescription(tr("Remove bookmark")).assertExists()
        onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(10f, 400f)) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        assertTrue(s.bookmarks().single().second.words.orEmpty().isNotEmpty())
    } }
    /** Issue 64: words chosen are highlighted where they are, scrolling and page by page; a highlight's own words chosen take it away; a wider choice takes its place, with its note.
     *  All of a novel's are beside its chapters: pressed, gone to, in this chapter or another; held, the note and taking it away. */
    @Test fun highlight() { for ((lang, paper) in listOf("en" to Paper.Night, "ta" to Paper.Sepia, "zh" to Paper.Day, "ar" to Paper.Black)) for (pages in listOf(false, true)) {
        val name = "novel-highlight-$lang" + if (pages) "-pages" else ""
        shot(name, lang, false, pages = pages, setup = { it.copy(paper = paper) }) { s ->
            fun rest() = repeat(6) { Thread.sleep(100); waitForIdle() }
            fun marks() = s.bookmarks().map { it.second }
            fun seen(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().first { it.positionInRoot.x >= 0f && it.positionInRoot.x < onNodeWithTag("reader").fetchSemanticsNode().size.width }
            fun hold(text: String, across: Float = .5f, down: Float = .5f) { val r = seen(text).boundsInRoot; onRoot().performTouchInput { longClick(Offset(r.left + r.width * across, r.top + r.height * down)) }; rest() }
            fun tap(tag: String) = onNodeWithTag(tag).performTouchInput { click(center) }
            onNodeWithTag("reader").performTouchInput { click(center) }; rest()
            // A word: the one held, where it is in its paragraph, though "the" is there four times.
            hold("Paragraph 2.")
            onNodeWithText(tr("Highlight")).assertExists()
            tap("chosen-bookmark"); rest()
            onNodeWithTag("chosen-bookmark").assertDoesNotExist()
            val one = marks().single(); val at = one.mark!!
            assertEquals(2, one.page); assertEquals(one.page, at.last); assertTrue(at.to > at.from && !one.words!!.contains(' '), "$one")
            s.noteBookmark(s.bookmarks().single().first, "mine")
            // The key in the bar above is a bookmark's, not lit by a highlight. Held again: taken away.
            hold("Paragraph 2."); onNodeWithText(tr("Remove")).assertExists(); save("$name-bar")
            tap("chosen-bookmark"); rest(); assertTrue(marks().isEmpty())
            hold("Paragraph 2."); tap("chosen-bookmark"); rest(); assertEquals(at, marks().single().mark)
            s.noteBookmark(s.bookmarks().single().first, "mine")
            // All that is drawn: over several paragraphs, the word's highlight in it, and its note.
            hold("Paragraph 2."); tap("chosen-all"); rest(); tap("chosen-bookmark"); rest()
            val all = marks().single(); assertEquals("mine", all.note); assertEquals(0, all.page); assertEquals(0, all.mark!!.from); assertTrue(all.mark!!.last >= 3, "$all"); assertTrue(all.words!!.startsWith("Chapter 1: The Road Home\nParagraph 1. The wind"), all.words)
            s.removeBookmark(s.bookmarks().single().first)
            hold("Paragraph 2."); tap("chosen-bookmark"); rest()
            // One of the next chapter, far down it.
            val t = marks().single().title
            s.highlight(Bookmark(t, "/c/2", "Chapter 2", null, 2, page = 30, within = 30.5f / 41, words = "the lanterns of the old town", mark = MarkedWords(56, 30, 84))); rest()
        }
    } }
    /** The highlights beside the chapters: with none, how one is made; one here or in another chapter gone to; held, what is done with it. */
    @Test fun highlightsList() { for (lang in listOf("en", "ta", "zh")) for (pages in listOf(false, true)) runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking {
            store.start().join(); store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
            store.setPrefs { it.copy(bookPages = pages, graphics = Graphics.Light) }; Lang.use(lang)
        }
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        val r = Screen.Novel(t, (1..3).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }, 0)
        fun rest() = repeat(8) { Thread.sleep(100); waitForIdle() }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false, LocalNav provides nav) { Box(Modifier.size(400.dp, 860.dp).background(Ink.base).testTag("reader")) {
            NovelReaderScreen(r, nav); nav.sheet?.let { key(it) { SheetPanel(it, nav, Modifier) } } } } }
        rest()
        fun open() { if (onAllNodesWithContentDescription(tr("Reader settings")).fetchSemanticsNodes().isEmpty()) { onNodeWithTag("reader").performTouchInput { click(center) }; rest() }
            onAllNodesWithText("Martial Peak").onLast().performClick(); rest(); onNodeWithText(tr("Highlights")).performClick(); mainClock.advanceTimeBy(500); rest() }
        fun inSight(n: Int) = onAllNodesWithText("Paragraph $n.", substring = true).fetchSemanticsNodes().any { val b = it.boundsInRoot; b.width > 0 && b.height > 0 && b.left in 0f..399f }
        val name = "novel-highlights-$lang" + if (pages) "-pages" else ""
        if (lang != "zh") { open(); onNodeWithText(tr("No highlights yet. Choose words in a chapter, then press Highlight.")).assertExists(); save("$name-none"); runOnIdle { nav.sheet = null }; rest() }
        val para = "Paragraph 30. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home, thinking of the sect he had left."
        val from = para.indexOf("the lanterns"); val said = "the lanterns of the old town swayed"
        fun mark(c: Int, note: String = "") = store.highlight(Bookmark(t, "/c/$c", "Chapter $c", null, c, page = 30, within = 30.5f / 41, words = said, note = note, mark = MarkedWords(from, 30, from + said.length)))!!.also { if (note.isNotEmpty()) store.noteBookmark(it, note) }
        runOnIdle { mark(2, "the old town again"); mark(1) }; rest()
        open(); assertEquals(2, onAllNodesWithTag("highlight").fetchSemanticsNodes().size); save(name)
        // In this chapter.
        onAllNodesWithTag("highlight")[0].performClick(); rest(); assertEquals(0, r.index); assertTrue(inSight(30) && !inSight(1)); assertEquals(null, nav.sheet); save("$name-here")
        // In the next.
        open(); onAllNodesWithTag("highlight")[1].performClick(); rest(); rest(); assertEquals(1, r.index); assertTrue(inSight(30) && !inSight(1)); save("$name-there")
        // Held.
        open(); onAllNodesWithTag("highlight")[1].performTouchInput { longClick() }; rest(); onNodeWithText(tr("Edit note")).assertExists(); save("$name-held")
        onNodeWithText(tr("Remove highlight")).performClick(); rest(); assertEquals(listOf("/c/1"), store.bookmarks(t).map { it.second.data })
        runBlocking { Lang.use("en") }
    } }
    /** With a mouse, on a computer: words dragged over have the bar where they end; copied, highlighted, all chosen; a click elsewhere lets go. */
    @Test fun highlightMouse() { for (pages in listOf(false, true)) shot("novel-highlight-mouse" + if (pages) "-pages" else "", "en", true, pages = pages) { s ->
        fun rest() = repeat(6) { Thread.sleep(100); waitForIdle() }
        fun over() { val r = onAllNodesWithText("Paragraph 2.", substring = true).onFirst().fetchSemanticsNode().boundsInRoot
            onRoot().performMouseInput { moveTo(Offset(r.left + 2f, r.top + 12f)); press(); repeat(8) { moveTo(Offset(r.left + 2f + 30f * (it + 1), r.top + 12f)) }; release() }; rest() }
        onNodeWithTag("reader").performMouseInput { click(center) }; rest()
        onNodeWithTag("chosen-bookmark").assertDoesNotExist()
        over(); onNodeWithTag("chosen-bookmark").assertExists(); save("novel-highlight-mouse-bar$pages")
        onNodeWithTag("chosen-bookmark").performClick(); rest(); onNodeWithTag("chosen-bookmark").assertDoesNotExist()
        val one = s.bookmarks().single().second; assertEquals(2, one.page); assertEquals(0, one.mark!!.from); assertTrue(one.words!!.startsWith("Paragraph 2. The wind"), "$one")
        over(); onNodeWithText(tr("Remove")).assertExists(); onNodeWithTag("chosen-bookmark").performClick(); rest(); assertTrue(s.bookmarks().isEmpty())
        over(); onNodeWithTag("chosen-all").performClick(); rest(); onNodeWithTag("chosen-bookmark").performClick(); rest(); assertTrue(s.bookmarks().single().second.mark!!.last > 2)
        over(); onNodeWithTag("reader").performMouseInput { click(Offset(width * .5f, height * .8f)) }; rest(); onNodeWithTag("chosen-bookmark").assertDoesNotExist()
    } }
    /** With a remote: from the chapter lit up to the switch, across to Highlights, down to one, and OK goes to it. With none, there is only the chapters. */
    @Test fun highlightsRemote() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words, remote = true), scope); val nav = Nav(); var went: Bookmark? = null
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND); val chapters = (1..3).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }
        runBlocking { store.start().join() }
        assertEquals(null, highlightsOf(store, nav, t, chapters) {})
        for (n in listOf(2, 1)) store.highlight(Bookmark(t, "/c/$n", "Chapter $n", null, n, page = 3, words = "words of $n", mark = MarkedWords(0, 3, 10)))
        nav.sheet = Sheet("Chapters", null, chapters.map { it.label to {} }, 0, beside = highlightsOf(store, nav, t, chapters) { went = it })
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true, LocalNav provides nav) { val moves = androidx.compose.ui.platform.LocalFocusManager.current
            Box(Modifier.size(1280.dp, 720.dp).background(Ink.base).arrows(true, moves)) { nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
        // The panel's own first focus, wholly settled before a key is pressed.
        waitUntil(timeoutMillis = 10_000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; mainClock.advanceTimeBy(1500); settle()
        press(Key.DirectionUp); press(Key.DirectionRight); press(Key.Enter); assertEquals(2, onAllNodesWithTag("highlight").fetchSemanticsNodes().size)
        press(Key.DirectionDown); save("novel-highlights-remote"); press(Key.DirectionDown); press(Key.Enter)
        assertEquals("/c/2", went?.data); assertEquals(null, nav.sheet)
    }
    /** Lims: words held are chosen, with the reader's own bar over them (Copy, Select all, Bookmark), scrolling and page by page; a tap lets go. A phone, in Tamil and Chinese. */
    @Test fun chooseWords() { for (lang in listOf("ta", "zh")) for (pages in listOf(false, true)) shot("novel-chosen-$lang" + if (pages) "-pages" else "", lang, false, pages = pages) { s ->
        // The bars away first: a tap in the middle.
        onNodeWithTag("reader").performTouchInput { click(center) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithContentDescription(tr("Reader settings")).assertDoesNotExist()
        val p = onAllNodesWithText("Paragraph 2.", substring = true).fetchSemanticsNodes().first { it.positionInRoot.x >= 0f && it.positionInRoot.x < onNodeWithTag("reader").fetchSemanticsNode().size.width }
        onRoot().performTouchInput { longClick(p.boundsInRoot.center) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        for (t in listOf("chosen-copy", "chosen-all", "chosen-bookmark")) onNodeWithTag(t).assertExists()
        onNodeWithContentDescription(tr("Reader settings")).assertDoesNotExist()
        // Over the words, inside the window.
        val bar = onNodeWithTag("chosen-copy").fetchSemanticsNode().boundsInRoot
        assertTrue(bar.bottom <= p.boundsInRoot.bottom && bar.left >= 0f, "$bar ${p.boundsInRoot}")
        if (System.getenv("LOOKS") != null) File(System.getenv("LOOKS")).also { it.mkdirs() }.resolve("novel-chosen-$lang${if (pages) "-pages" else ""}-bar.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
        onNodeWithTag("chosen-copy").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithTag("chosen-copy").assertDoesNotExist()
        assertEquals(tr("Copied"), s.notice)
        // Held again, then a tap elsewhere: let go, the page not turned nor the bars shown.
        onRoot().performTouchInput { longClick(p.boundsInRoot.center) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithTag("chosen-copy").assertExists()
        onNodeWithTag("reader").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .5f, height * .5f)) }; repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithTag("chosen-copy").assertDoesNotExist()
        onNodeWithContentDescription(tr("Reader settings")).assertDoesNotExist()
        if (pages) assertEquals(listOf(1), pageSaid())
    } }
    /** Atmosphere (Lims): a scene, then a sound of one's own beside it, each with its volume; then the bar over the reader's keys pauses it. */
    private fun air(name: String, lang: String, wide: Boolean) = shot(name, lang, wide) { s ->
        fun rest() = repeat(6) { Thread.sleep(100); waitForIdle() }
        fun save(n: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$n.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
        onNodeWithContentDescription(tr("Reader settings")).performClick(); rest()
        onAllNodesWithText(tr("Atmosphere")).onFirst().let { runCatching { it.performScrollTo() }; it.performClick() }; rest()
        onNodeWithText(tr("Cosy evening")).performClick(); rest()
        assertTrue(s.prefs.ambience.on); assertEquals(Scene.Cosy, s.prefs.ambience.now); save("$name-panel")
        onAllNodesWithText(tr("Brook")).onFirst().performClick(); rest()
        assertEquals(Scene.Mine, s.prefs.ambience.now); assertEquals(setOf(NatureSound.Rain, NatureSound.Fireplace, NatureSound.Brook), s.prefs.ambience.mix.keys); save("$name-mine")
        onNodeWithContentDescription(tr("Close")).performClick(); rest()
        onNodeWithText(tr("My mix")).assertExists(); onNodeWithContentDescription(tr("Pause")).performClick(); rest()
        kotlin.test.assertFalse(s.prefs.ambience.on); onNodeWithText(tr("My mix")).assertExists(); onNodeWithContentDescription(tr("Play")).performClick(); rest(); assertTrue(s.prefs.ambience.on)
    }
    /** The scene behind the words: drawn on every paper, as it scrolls and page by page, and the words just as they are without it. */
    private fun moving(name: String, mix: Map<NatureSound, Int>, paper: Paper, pages: Boolean = false, strength: Int = 70) = shot("novel-moving-$name-${paper.name}${if (pages) "-pages" else ""}-$strength", "en", false, pages, light = false, setup = { it.copy(paper = paper, graphics = Graphics.Full, ambience = Ambience(scene = Scene.Mine.key, mine = mix.mapKeys { it.key.key }, moving = true, strength = strength)) }) { s ->
        fun rest() = repeat(6) { Thread.sleep(100); waitForIdle() }
        fun seen() = onRoot().captureToImage().toPixelMap()
        // The bars away, as it is read.
        onRoot().performTouchInput { click(center) }; rest(); onNodeWithTag("moving").assertExists(); val with = seen()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name-${paper.name}${if (pages) "-pages" else ""}-$strength.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { s.setPrefs { it.copy(ambience = it.ambience.copy(moving = false)) } }; rest(); onNodeWithTag("moving").assertDoesNotExist(); val without = seen()
        val ink = androidx.compose.ui.graphics.Color(paper.ink); var letters = 0; var lit = 0
        for (y in with.height / 2 until with.height) for (x in 0 until with.width) {
            val a = with[x, y]; val b = without[x, y]
            fun off(p: androidx.compose.ui.graphics.Color, q: androidx.compose.ui.graphics.Color) = maxOf(kotlin.math.abs(p.red - q.red), kotlin.math.abs(p.green - q.green), kotlin.math.abs(p.blue - q.blue))
            if (off(b, ink) < .02f) { letters++; assertTrue(off(a, b) < .02f, "a letter changed at $x, $y: $b to $a") } else if (off(a, b) > .04f) lit++
        }
        assertTrue(letters > 200, "few letters: $letters"); assertTrue(lit > 400, "nothing drawn: $lit")
    }
    private fun only(s: NatureSound, paper: Paper = Paper.Night) = moving(s.name, mapOf(s to 70), paper)
    @Test fun movingFire() = only(NatureSound.Fireplace)
    @Test fun movingRain() = only(NatureSound.Rain)
    @Test fun movingRainSepia() = only(NatureSound.Rain, Paper.Sepia)
    @Test fun movingForest() = only(NatureSound.Forest)
    @Test fun movingForestDay() = only(NatureSound.Forest, Paper.Day)
    @Test fun movingWind() = only(NatureSound.Wind)
    @Test fun movingWaves() = only(NatureSound.Waves)
    @Test fun movingWavesSepia() = only(NatureSound.Waves, Paper.Sepia)
    @Test fun movingBrook() = only(NatureSound.Brook)
    /** The ready scenes, at the strongest on black, where the ink is dimmest; and page by page. */
    @Test fun movingCosy() = moving("Cosy", Scene.Cosy.mix, Paper.Black, strength = 100)
    @Test fun movingCosySepia() = moving("Cosy", Scene.Cosy.mix, Paper.Sepia)
    @Test fun movingStorm() = moving("Storm", Scene.Storm.mix, Paper.Night)
    @Test fun movingForestBrook() = moving("ForestBrook", Scene.ForestBrook.mix, Paper.Night)
    @Test fun movingSea() = moving("Sea", Scene.Sea.mix, Paper.Black, strength = 100)
    @Test fun movingRainyForest() = moving("RainyForest", Scene.RainyForest.mix, Paper.Night, pages = true)
    /** The reader's settings are a drawer on a phone: a little pull goes back; its top, or its lines at the first one, pulled down close it; so do a flick and its key. */
    @Test fun drawer() = shot("novel-drawer", "en", false) {
        fun rest() = repeat(6) { Thread.sleep(100); waitForIdle() }
        fun open() { onNodeWithContentDescription(tr("Reader settings")).performClick(); rest(); onNodeWithText(tr("Reader settings")).assertExists() }
        fun top() = onNodeWithText(tr("Reader settings")).fetchSemanticsNode().boundsInRoot.center
        fun shut() = onNodeWithText(tr("Reader settings")).assertDoesNotExist()
        open(); val at = top()
        onRoot().performTouchInput { down(at); repeat(6) { moveBy(Offset(0f, 12.dp.toPx()), 40) } }; waitForIdle()
        assertTrue(top().y > at.y + 40, "it doesn't follow the finger: ${at.y} to ${top().y}")
        onRoot().performTouchInput { advanceEventTime(300); up() }; rest(); assertEquals(at.y, top().y, 1f)
        onRoot().performTouchInput { swipe(at, at + Offset(0f, 330.dp.toPx()), 600) }; rest(); shut()
        // By its lines: scrolled on and back they only scroll; at the first, they take it down.
        open(); val lines = Offset(at.x, at.y + 160.dp.value * density.density)
        onRoot().performTouchInput { swipe(lines + Offset(0f, 200f), lines, 300) }; rest(); assertEquals(at.y, top().y, 1f)
        repeat(3) { if (onAllNodesWithText(tr("Reader settings")).fetchSemanticsNodes().isNotEmpty()) { onRoot().performTouchInput { swipe(lines, lines + Offset(0f, 330.dp.toPx()), 500) }; rest() } }; shut()
        open(); onNodeWithContentDescription(tr("Close")).performClick(); rest(); shut()
        open(); onRoot().performTouchInput { click(Offset(centerX, 90.dp.toPx())) }; rest(); shut()
    }
    @Test fun atmosphere() = air("novel-air", "en", false)
    @Test fun atmosphereTamil() = air("novel-air-ta", "ta", false)
    @Test fun atmosphereChinese() = air("novel-air-zh", "zh", false)
    @Test fun atmosphereWide() = air("novel-air-wide", "en", true)
    /** Read aloud from a paragraph tapped: its sentence and word lit, its own small bar. */
    @Test fun aloud() = shot("novel-aloud", "en", true) {
        // Read aloud is the key just before the gear.
        val b = onNodeWithContentDescription(tr("Reader settings")).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(b.left - 30.dp.toPx(), b.center.y)) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onAllNodesWithText("Paragraph 2.", substring = true).onFirst().performClick()
        repeat(10) { Thread.sleep(100); waitForIdle() }
        assertTrue(Quiet.heard.last().startsWith("Paragraph 2."), Quiet.heard.toString())
    }
    /** Translated while it is read aloud (Discord): the voice went on in English, and on screen too, until stopped; now both go on translated from the same sentence. */
    @Test fun translatedWhileAloud() = shot("novel-aloud-translated", "en", true) {
        val b = onNodeWithContentDescription(tr("Reader settings")).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(b.left - 30.dp.toPx(), b.center.y)) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onAllNodesWithText("Paragraph 2.", substring = true).onFirst().performClick()
        repeat(10) { Thread.sleep(100); waitForIdle() }
        assertTrue(Quiet.heard.last().startsWith("Paragraph 2."), Quiet.heard.toString())
        // Translation turned on mid-way, into German.
        runBlocking { it.setPrefs { p -> p.copy(translateTo = "de", novelTranslate = true) } }
        repeat(20) { Thread.sleep(100); waitForIdle() }
        assertTrue(Quiet.heard.last().startsWith("PARAGRAPH 2."), Quiet.heard.toString())
        onAllNodesWithText("PARAGRAPH 2.", substring = true).onFirst().assertExists()
        onAllNodesWithText("Paragraph 2.", substring = true).fetchSemanticsNodes().let { n -> assertTrue(n.isEmpty(), "still the original on screen") }
        runBlocking { it.setPrefs { p -> p.copy(novelTranslate = false) } }
    }
    @Test fun looks() = shot("novel-looks", "en", true) { onNodeWithContentDescription(tr("Reader settings")).performClick() }
    @Test fun phoneTamil() = shot("novel-ta", "ta", false) { onNodeWithContentDescription(tr("Reader settings")).performClick() }
    @Test fun extensions() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking { store.start().join() }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(400.dp, 860.dp).background(Ink.base)) { ExtensionsScreen(remember { Screen.Extensions(Kind.Novels) }, nav) } } }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        // Nothing suggested (180c23a): no LNReader row, only how to add a list.
        onNodeWithText(tr("Add a list of LNReader's plugins, or of Tsundoku's or IReader's extensions, then choose the sites you want to read from.")).assertExists()
        onNodeWithText("LNReader").assertDoesNotExist()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-extensions.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }
    @Test fun settings() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join() }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(400.dp, 860.dp).background(Ink.base)) { SettingPage(Part.Novels, nav) } } }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-settings-top.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        // Below the page's preview: scrolled to.
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Ava", substring = true)); waitForIdle()
        onNodeWithText("Ava", substring = true).assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-settings.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }
    /** A novel's Open the site asks whether in the app or the browser, as a manga's does (Lims, on Discord): it went to the browser at once. */
    @Test fun openSiteAsks() {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words, browser = true), scope); val nav = Nav()
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join() }
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        assertTrue(store.visitable(t, "https://novelbin.test/n/peak"))
        nav.openSite(store, scope, t, "https://novelbin.test/n/peak") {}
        assertEquals(listOf(tr("In the app"), tr("In the browser")), nav.sheet?.actions?.map { it.first })
        assertTrue(!store.visitable(t), "with no address of its own and none given, nothing to open in the app")
    }
    @Test fun phoneChinese() = shot("novel-zh", "zh", false) { onNodeWithContentDescription(tr("Reader settings")).performClick() }
    /** The Text panel's three parts on a phone, in a long language and in Chinese: Look (size, paper, tint), Reading mode (scrolling by itself, the screen kept on), Read aloud. */
    @Test fun tintAndScrolling() { for (lang in listOf("ta", "zh")) shot("novel-tint-$lang", lang, false) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNodeWithText(tr("Text size")).assertExists(); onNodeWithText(tr("Paper")).assertExists(); onNode(hasScrollToKeyAction() and hasAnyDescendant(hasText(tr("Text size")))).performScrollToKey("tint"); onNodeWithText(tr("Tint")).assertExists()
        onNodeWithText(NovelTab.Mode.label).performClick(); settle()
        onNodeWithText(tr("Keep the screen on")).assertExists(); onNodeWithText(tr("Speed of scrolling by itself")).assertExists()
        onNodeWithText(tr("How chapters are read")).assertExists()
    } }
    /** Margins, as Lims asked: set wide above and below and narrow at the sides, the words move in; the panel's lines drag, step and put them back. Phone, Tamil and Chinese. */
    @Test fun margins() { for (lang in listOf("ta", "zh")) shot("novel-margins-$lang", lang, false) { store ->
        fun top() = onAllNodesWithText("Martial Peak")[0].fetchSemanticsNode().boundsInRoot
        val before = top()
        runBlocking { store.setPrefs { it.copy(bookSides = 2, bookEnds = 60) } }; settle()
        val after = top()
        assertTrue(after.top >= before.top + 50 && after.left <= before.left - 15, "$before -> $after")
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-margins-$lang-read.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNodeWithText(tr("Side margins")).performScrollTo(); onNodeWithText(tr("Top and bottom margins")).performScrollTo().assertExists()
        onNodeWithText(tr("Reset margins")).performScrollTo(); settle()
        // Its track dragged to its far end: the most there is.
        onNodeWithText(tr("Side margins")).performTouchInput { swipe(Offset(centerX, bottom - 20.dp.toPx()), Offset(right + 40f, bottom - 20.dp.toPx())) }; settle()
        assertEquals(BOOK_MARGIN_MOST, store.prefs.bookSides); assertEquals(120, BOOK_MARGIN_MOST)
        onNodeWithText(tr("Reset margins")).performClick(); settle()
        assertEquals(-1, store.prefs.bookSides); assertEquals(0, store.prefs.bookEnds)
    } }
    /** Margins at their most, scrolled and page by page: a phone's words keep a column to be read in, and nothing fails where there is no room for them at all. */
    @Test fun widestMargins() { for (pages in listOf(false, true)) shot("novel-widest-$pages", "en", false, pages = pages, setup = { it.copy(bookSides = 120, bookEnds = 120) }) {
        val at = onAllNodesWithText("Paragraph 1.", substring = true).fetchSemanticsNodes().first().boundsInRoot
        assertTrue(at.left >= 100 && at.width >= 100, "$at")
    } }
    /** Novels' letters, as Lims asked: each font for reading, the words drawn in it; on a phone in Tamil and Chinese, page by page and scrolled. */
    @Test fun letters() { for (lang in listOf("ta", "zh")) shot("novel-letters-$lang", lang, false) { store ->
        fun save(n: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$n.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
        if (lang == "zh") for (l in listOf(BookLetters.Literata, BookLetters.Lora, BookLetters.Atkinson)) { runBlocking { store.setPrefs { it.withBookLetters(l) } }; settle(); save("novel-letters-${l.key}") }
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNode(hasScrollToKeyAction() and hasAnyDescendant(hasText(tr("Text size")))).performScrollToKey("book font"); settle()
        onNodeWithText(tr("Font file")).assertExists(); onNodeWithText("Atkinson Hyperlegible").assertExists(); onNodeWithText(BookLetters.Own.label).assertDoesNotExist()
        onNodeWithText("Lora", useUnmergedTree = true).performTouchInput { click(center) }; settle(); assertEquals(BookLetters.Lora, store.prefs.bookLetters); assertTrue(store.prefs.bookSerif)
        onNodeWithText(BookLetters.Plain.label, useUnmergedTree = true).performTouchInput { click(center) }; settle(); assertEquals(BookLetters.Plain, store.prefs.bookLetters)
    } }
    /** The words' size goes one at a time with − and +, none passed over (Lims, on Discord: from 16 to 14, 15 left out), and stops at its ends. */
    @Test fun sizeOneAtATime() = shot("novel-size", "en", false) { store ->
        runBlocking { store.setPrefs { it.copy(bookSize = 16) } }; settle()
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        fun tap(fromEnd: Int) { onNodeWithText(tr("Text size")).performTouchInput { click(Offset(right - fromEnd.dp.toPx(), centerY)) }; settle() }
        val less = 122; val more = 32
        assertEquals(listOf(15, 14, 14), List(3) { tap(less); store.prefs.bookSize })
        assertEquals((15..32).toList() + 32, List(19) { tap(more); store.prefs.bookSize })
    }
    /** Paragraph spacing, as Lims asked: paragraphs move apart, their own lines as they were; none leaves them one after the other. Its track drags to the most there is. */
    @Test fun paragraphs() { for (lang in listOf("ta", "zh")) shot("novel-paragraphs-$lang", lang, false) { store ->
        fun of(n: Int) = onAllNodesWithText("Paragraph $n.", substring = true)[0].fetchSemanticsNode()
        fun gap(v: Int) { runBlocking { store.setPrefs { it.copy(ambience = it.ambience.copy(gap = v)) } }; settle() }
        // Each paragraph's room is in its own node, or between two: told by how far the next one moves.
        fun step() = (of(2).positionInRoot.y - of(1).positionInRoot.y) / density.density
        val usual = step(); gap(0); val none = step(); gap(20); val wide = step()
        assertEquals(19 * .9f, usual - none, 1.5f); assertEquals(19 * 2f, wide - none, 1.5f)
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-paragraphs-$lang-read.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNodeWithText(tr("Paragraph spacing")).performScrollTo(); settle()
        onNodeWithText(tr("Paragraph spacing")).performTouchInput { swipe(Offset(centerX, bottom - 20.dp.toPx()), Offset(right + 40f, bottom - 20.dp.toPx())) }; settle()
        assertEquals(30, store.prefs.bookGap)
    } }
    /** Page by page with the most room between paragraphs: what is on a page still ends above its number, the first too, under the chapter's name. */
    @Test fun paragraphsPaged() = shot("novel-paragraphs-pages", "en", false, pages = true, setup = { it.copy(bookSize = 24, ambience = it.ambience.copy(gap = 30)) }) {
        assertEquals(listOf(1), pageSaid())
        val w = onNodeWithTag("reader").fetchSemanticsNode().size.width
        val foot = onAllNodesWithText("Page 1 of", substring = true)[0].fetchSemanticsNode().positionInRoot.y
        val here = onAllNodesWithText("Paragraph", substring = true).fetchSemanticsNodes().filter { it.positionInRoot.x >= 0f && it.positionInRoot.x < w }
        assertTrue(here.isNotEmpty() && here.all { it.positionInRoot.y + it.size.height <= foot + 1f }, here.map { it.positionInRoot.y + it.size.height }.toString() + " / $foot")
    }
    /** Page by page, the same margins: the page's words kept inside them. */
    @Test fun marginsPaged() { for (lang in listOf("ta", "zh")) shot("novel-margins-$lang-pages", lang, false, pages = true, setup = { it.copy(bookSides = 2, bookEnds = 60) }) {
        assertEquals(listOf(1), pageSaid())
        assertTrue(onAllNodesWithText("Martial Peak")[0].fetchSemanticsNode().boundsInRoot.left < 12.dp.value * density.density)
    } }
    /** Read aloud's part: turned on there, it reads, and the panel closes to show the words. */
    @Test fun panelAloud() = shot("novel-panel-aloud", "en", false) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNodeWithText(NovelTab.Aloud.label).performClick(); settle()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-panel-aloud-tab.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onNodeWithText(tr("Speed")).assertExists()
        val before = Quiet.heard.size
        onAllNodesWithText(tr("Read aloud")).fetchSemanticsNodes().size.let { assertTrue(it >= 2, "tab and line: $it") }
        onAllNodesWithText(tr("Read aloud"))[1].performClick(); settle()
        assertTrue(Quiet.heard.size > before, Quiet.heard.toString()); onNodeWithText(tr("Speed")).assertDoesNotExist()
    }

    private fun ComposeUiTest.settle() = repeat(6) { Thread.sleep(100); waitForIdle() }
    /** Which pages say so under them ("Page 2 of 9", in the language it is in). */
    private fun ComposeUiTest.pageSaid(): List<Int> {
        val said = Regex(Regex.escape(tr("Page {1} of {2}", "\u0001", "\u0002")).replace("\u0001", "\\E(\\d+)\\Q").replace("\u0002", "\\E\\d+\\Q"))
        // Only those in the window: the pages either side are there too, beyond its edges.
        val w = onNodeWithTag("reader").fetchSemanticsNode().size.width
        return onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().filter { it.positionInRoot.x >= 0f && it.positionInRoot.x + it.size.width <= w }
            .flatMap { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty() }
            .mapNotNull { said.matchEntire(it.text)?.groupValues?.get(1)?.toInt() }.distinct() // The bars say it too.
    }

    /** Page by page on a phone: the first page with the chapter's name, which of how many; its right side turns on, its left back, as a remote's arrows do. */
    @Test fun pagesPhone() = shot("novel-pages", "en", false, pages = true) {
        assertTrue(onAllNodesWithText("Paragraph 1.", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithText("Paragraph 40.", substring = true).fetchSemanticsNodes().isEmpty())
        assertEquals(listOf(1), pageSaid())
        // Its bars away first: a tap in the middle shows and hides them.
        onNodeWithTag("reader").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .9f, height * .5f)) }; settle()
        assertEquals(listOf(2), pageSaid())
        onNodeWithTag("reader").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .1f, height * .5f)) }; settle()
        assertEquals(listOf(1), pageSaid())
        // The bars hidden (a tap in the middle), a remote's Right turns on and Left back.
        onNodeWithTag("reader").performTouchInput { click(center) }; settle()
        onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; settle()
        assertEquals(listOf(2), pageSaid())
        onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; settle()
        onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }; settle()
        assertEquals(listOf(2), pageSaid())
    }
    private fun ComposeUiTest.save(n: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$n.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.barAt(part: Float) = onNodeWithTag("page-bar").fetchSemanticsNode().boundsInRoot.let { Offset(it.left + it.width * part, it.center.y) }
    private fun ComposeUiTest.drag(from: Float, to: Float) { val a = barAt(from); val b = barAt(to); onRoot().performTouchInput { down(a); repeat(8) { moveTo(a + (b - a) * ((it + 1) / 8f)) } }; settle() }
    private fun ComposeUiTest.press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(k) }; mainClock.advanceTimeBy(300); settle() }
    /** The page the reader's bar says. */
    private fun ComposeUiTest.barSays() = Regex("\\d+").find(onNodeWithTag("novel-page").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text)!!.value.toInt()
    private val cosy = Ambience(on = true, scene = Scene.Cosy.key, moving = true)

    /** Lims's slider, page by page: dragged, a card says which page and its first words, the page itself turned once it is let go; Back to returns. With Atmosphere, on dark and light paper, in long and short words. */
    @Test fun slider() { for ((lang, paper) in listOf("en" to Paper.Night, "ta" to Paper.Sepia, "zh" to Paper.Day)) shot("novel-slider-$lang", lang, false, pages = true, setup = { it.copy(paper = paper, ambience = cosy, graphics = Graphics.Full) }) {
        onNodeWithTag("page-card").assertDoesNotExist()
        drag(0f, .56f); save("novel-slider-$lang-held")
        val said = barSays(); assertTrue(said > 1)
        val card = onNodeWithTag("page-card").fetchSemanticsNode().boundsInRoot; val bar = onNodeWithTag("page-bar").fetchSemanticsNode().boundsInRoot
        assertTrue(card.bottom <= bar.top && card.left >= bar.left && card.right <= bar.right, "$card $bar")
        onRoot().performTouchInput { up() }; settle()
        onNodeWithTag("page-card").assertDoesNotExist(); assertEquals(said, barSays()); assertTrue(said in pageSaid())
        onNodeWithText(tr("Back to page {1}", 1)).performClick(); settle()
        assertEquals(1, barSays()); onNodeWithText(tr("Back to page {1}", 1)).assertDoesNotExist()
        // Its far end is the last page, still with the bars over it.
        val end = barAt(1f); onRoot().performTouchInput { click(end - Offset(2f, 0f)) }; settle()
        assertTrue(barSays() > said); onNodeWithTag("page-bar").assertExists()
    } }
    /** Scrolled, the same in percent: what the card says is what comes to the top, and Back to is exactly where it was. */
    @Test fun sliderScrolled() = shot("novel-slider-scrolled", "en", false) { s ->
        drag(0f, .5f); save("novel-slider-scrolled-held"); onNodeWithText("50%").assertExists(); onNodeWithText("50% read").assertExists()
        val words = onAllNodes(hasText("Paragraph", substring = true) and hasAnyAncestor(hasTestTag("page-card"))).fetchSemanticsNodes().single().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        onRoot().performTouchInput { up() }; settle()
        val n = Regex("Paragraph (\\d+)").find(words)!!.value + "."
        val p = onAllNodesWithText(n, substring = true).fetchSemanticsNodes(); assertTrue(p.any { it.positionInRoot.y < 200f }, "$n ${p.map { it.positionInRoot }}")
        onNodeWithText("Back to 0%").performClick(); settle()
        onAllNodesWithText("Paragraph 1.", substring = true).onFirst().assertExists(); onNodeWithText("0% read").assertExists(); onNodeWithTag("page-bar").assertExists()
    }
    /** With a remote: OK shows the bars, Up from the keys comes onto the slider, its arrows hold a page (shown by the card), OK goes there, Back lets go of it, then hides the bars; and Back to is pressed with it too. */
    @Test fun sliderRemote() = shot("novel-slider-remote", "en", true, pages = true, remote = true) {
        val k = androidx.compose.ui.input.key.Key
        // The bars it opens with hidden, then shown with the focus on them; down through them onto the slider.
        mainClock.advanceTimeBy(300); settle(); press(k.DirectionCenter); onNodeWithTag("page-bar").assertDoesNotExist(); press(k.DirectionCenter); onNodeWithTag("page-bar").assertExists()
        var n = 0; while (onAllNodes(hasTestTag("page-bar") and isFocused()).fetchSemanticsNodes().isEmpty() && n++ < 3) press(k.DirectionDown)
        onNodeWithTag("page-bar").assertIsFocused()
        press(k.DirectionRight); press(k.DirectionRight); save("novel-slider-remote-held")
        onNodeWithTag("page-card").assertExists(); onNodeWithTag("novel-page").assertTextContains("Page 5 of", substring = true)
        press(k.Escape); onNodeWithTag("page-card").assertDoesNotExist(); onNodeWithTag("novel-page").assertTextContains("Page 1 of", substring = true)
        press(k.DirectionRight); press(k.DirectionCenter); assertEquals(listOf(3, 4), pageSaid().sorted())
        onNodeWithTag("page-bar").assertIsFocused()
        press(k.DirectionUp); press(k.DirectionCenter); assertEquals(listOf(1, 2), pageSaid().sorted())
        press(k.Escape); onNodeWithTag("page-bar").assertDoesNotExist()
    }
    /** In Arabic the bar goes from the right, as the pages do. */
    @Test fun sliderArabic() = shot("novel-slider-ar", "ar", false, pages = true) {
        drag(.99f, .7f); save("novel-slider-ar-held"); val said = barSays(); assertTrue(said > 1)
        onRoot().performTouchInput { up() }; settle(); assertEquals(listOf(said), pageSaid())
        onNodeWithTag("page-bar").requestFocus(); press(androidx.compose.ui.input.key.Key.DirectionLeft); press(androidx.compose.ui.input.key.Key.Enter)
        assertEquals(listOf(said + 1), pageSaid())
    }
    /** Read aloud, it goes on from the page gone to, not back to where the voice was; its bar, Atmosphere's line and Back to lie clear of one another. */
    @Test fun sliderAloud() { for (pages in listOf(true, false)) shot("novel-slider-aloud-$pages", "en", false, pages = pages, setup = { it.copy(ambience = cosy, graphics = Graphics.Light) }) {
        Quiet.heard.clear(); onAllNodesWithContentDescription("Read aloud").onFirst().performClick(); settle()
        // The mouse away: its key's tip lies over the slider.
        onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(Offset(10f, 300f)) }; settle()
        val at = barAt(.6f); onAllNodes(isRoot()).onFirst().performTouchInput { click(at) }; mainClock.advanceTimeBy(300); settle(); save("novel-slider-aloud-$pages-gone")
        val n = Regex("Paragraph (\\d+)").find(Quiet.heard.last())?.groupValues?.get(1)?.toInt() ?: 0
        assertTrue(n in 15..32 || Quiet.heard.last().startsWith("The wind"), Quiet.heard.toString())
        if (pages) assertTrue(pageSaid().single() > 1)
        val stop = onNodeWithContentDescription("Stop reading aloud").fetchSemanticsNode().boundsInRoot
        val way = onNodeWithText("Back to", substring = true).fetchSemanticsNode().boundsInRoot; val air = onNodeWithText("Cosy evening").fetchSemanticsNode().boundsInRoot
        assertTrue(way.bottom <= stop.top && stop.bottom <= air.top, "$way $stop $air")
    } }
    /** Read aloud page by page: a paragraph tapped at the page's side turns it (as on Mac, where it read from there instead), in its middle is read from. */
    @Test fun pagesAloud() = shot("novel-pages-aloud", "en", false, pages = true) {
        val b = onNodeWithContentDescription(tr("Reader settings")).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(b.left - 30.dp.toPx(), b.center.y)) }; settle()
        assertTrue(Quiet.heard.last().startsWith("Chapter 1"), Quiet.heard.toString())
        onNodeWithTag("reader").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .9f, height * .5f)) }; settle()
        assertEquals(listOf(2), pageSaid())
        val p = onAllNodesWithText("Paragraph", substring = true).fetchSemanticsNodes().first { it.positionInRoot.x >= 0f && it.positionInRoot.x < onNodeWithTag("reader").fetchSemanticsNode().size.width }
        val said = p.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }!!.joinToString().substringBefore(".") + "."
        onRoot().performTouchInput { click(p.boundsInRoot.center) }; settle()
        assertTrue(Quiet.heard.last().startsWith(said), Quiet.heard.toString() + " " + said)
        assertEquals(listOf(2), pageSaid())
    }
    /** Lims's smoother turn: a page held mid-turn is curled over along a slanted fold, its words faint through the back, not tilted flat. */
    @Test fun pagesCurl() = shot("novel-curl", "en", false, pages = true, light = false) {
        onNodeWithTag("reader").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .92f, height * .5f)); repeat(9) { moveBy(androidx.compose.ui.geometry.Offset(-width * .05f, 0f)) } }
        settle()
        // Held mid-way: the page beneath has come into the window, the one leaving still over it.
        assertTrue(pageSaid().contains(2), pageSaid().toString())
    }
    /** A wide window: two pages side by side, as a book lies open. */
    @Test fun pagesWide() = shot("novel-pages-wide", "en", true, pages = true) {
        assertEquals(listOf(1, 2), pageSaid().sorted().take(2))
    }
    /** Chosen in the reader's Text: Scrolling | Page by page, where it was kept. */
    @Test fun pagesChosen() { for (lang in listOf("en", "ta", "zh")) shot("novel-pages-choice-$lang", lang, false, light = true) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); settle()
        onNodeWithText(NovelTab.Mode.label).performClick(); settle()
        onNodeWithText(tr("Keep the screen on")).performTouchInput { swipeUp(startY = centerY, endY = centerY - 500f) }; settle()
        onNodeWithText(tr("Tap zones")).assertExists(); onNodeWithText(TapZones.Sides.label).assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-tap-zones-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Page by page"))); settle()
        onNodeWithText(tr("Page by page")).performClick(); settle()
        onNodeWithContentDescription(tr("Close")).performClick(); settle()
        assertTrue(pageSaid().isNotEmpty(), pageSaid().toString())
    } }
}

/** Arrows go from key to key, as the app's do for a remote. */
internal fun Modifier.arrows(on: Boolean, moves: androidx.compose.ui.focus.FocusManager) = if (!on) this else onKeyEvent { e ->
    val d = when (e.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; Key.DirectionLeft -> FocusDirection.Left; Key.DirectionRight -> FocusDirection.Right; else -> null }
    if (d != null && e.type == KeyEventType.KeyDown) moves.moveFocus(d) else false
}

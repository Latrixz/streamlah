package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.foundation.background
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class BannerTest {
    /** A phone or tablet: fingers, no window. */
    private fun handheld(scope: CoroutineScope): Platform { val dir = kotlin.io.path.createTempDirectory("banner").toFile().also { it.deleteOnExit() }; val real = DesktopPlatform(dir, dir, scope); return object : Platform by real { override val hasWindow = false; override val hasTouch = true; override val keyed = false } }
    private fun knows(store: Store, d: Details) { @Suppress("UNCHECKED_CAST") (Store::class.java.getDeclaredField("known").also { it.isAccessible = true }.get(store) as MutableMap<String, Details>)[d.title.key] = d }

    private fun turns(wide: Boolean, touch: Boolean = false) = runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(if (touch) handheld(scope) else DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val nav = Nav()
        val titles = (1..5).map { Title("T$it", "https://x/$it", "s/p", type = "Movie") }
        var opened = 0
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) { Box(Modifier.size(if (wide) 1000.dp else 400.dp, 800.dp)) { LazyColumn { item { Banner(titles, nav, 20.dp) { opened++ } }; item { Spacer(Modifier.height(1500.dp)) } } } } }
        fun rest() { repeat(50) { mainClock.advanceTimeByFrame() } }
        val y = 150f
        fun swipe(by: Float) { onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, y)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(by / 10, 1f)) }; up() }; rest() }
        fun push(by: Float) { onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .5f, y)); repeat(8) { scroll(by, ScrollWheel.Horizontal) } }; repeat(20) { mainClock.advanceTimeByFrame() }; rest() }
        rest(); assertEquals(0, nav.banner)
        // On and on, one at a time, and back; from the first to the last.
        for (n in 1..4) { swipe(-260f); assertEquals(n, nav.banner) }
        swipe(-260f); assertEquals(0, nav.banner); swipe(260f); assertEquals(4, nav.banner); swipe(260f); assertEquals(3, nav.banner)
        // Too little: as it was.
        swipe(-30f); assertEquals(3, nav.banner)
        // A trackpad: a push is one page, however long it rolls.
        push(1f); assertEquals(4, nav.banner); push(1f); assertEquals(0, nav.banner); push(-1f); assertEquals(4, nav.banner)
        // Down, and not quite straight: no page.
        onRoot().performMouseInput { repeat(6) { scroll(1f); scroll(.3f, ScrollWheel.Horizontal) }; repeat(8) { scroll(-1f) } }; rest(); assertEquals(4, nav.banner)
        // Its dots.
        for (n in listOf(1, 3, 0)) { onNodeWithContentDescription("${n + 1} / 5", useUnmergedTree = true).performClick(); rest(); assertEquals(n, nav.banner) }
        assertEquals(0, opened)
        // Dragged with a mouse, a page and never the title.
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .7f, y)); press(); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-26f, 0f)) }; release() }; rest()
        assertEquals(1, nav.banner); assertEquals(0, opened)
        // The picture opens it on every screen, and there is no button.
        onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .8f, y)) }; rest()
        assertEquals(1, opened); onNodeWithText(tr("Details")).assertDoesNotExist()
        // And Enter, from the keyboard.
        onNode(isFocusable() and hasClickAction()).requestFocus(); onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; rest(); assertEquals(2, opened)
    }
    @Test fun phone() = turns(false)
    @Test fun wide() = turns(true)
    @Test fun phoneOnItsSide() = turns(true, touch = true)

    /** A source's "wide" picture that is another poster (VMovies'), its name on it, isn't stretched across: the wide one found for the title is, or its own poster. */
    @Test fun uprightIsNoWide() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined); val store = Store(handheld(scope), scope); store.setPrefs { it.copy(matchNames = false) }
        fun d(t: Title, back: String?) = Details(t, null, back, emptyList(), null, null, emptyList(), emptyList())
        val a = Title("A", "https://x/a", "s/p", poster = "https://x/a.jpg", type = "Series"); val b = a.copy(name = "B", url = "https://x/b"); val c = a.copy(name = "C", url = "https://x/c"); val e = a.copy(name = "E", url = "https://x/e")
        val asked = ArrayList<String>()
        val looks = BannerLooks(store, true) { _, u -> asked += u; if ("gone" in u) null else "upright" !in u }
        knows(store, d(a, "https://x/upright.jpg")); assertTrue(looks.held(a), "shown before it was looked at")
        store.explore.logos.keepPicture(a.key, "https://t/found.jpg"); looks.look(a); assertEquals("https://t/found.jpg", looks.picture(a))
        knows(store, d(b, "https://x/upright.jpg")); looks.look(b); assertEquals(b.poster, looks.picture(b)); assertNull(store.explore.logos.pictureOf(b.key))
        // A wide one is shown, and one that can't be looked at is taken at its source's word; each is looked at once.
        knows(store, d(c, "https://x/wide.jpg")); looks.look(c); looks.look(c); assertEquals("https://x/wide.jpg", looks.picture(c)); assertEquals(1, asked.count { it == "https://x/wide.jpg" })
        knows(store, d(e, "https://x/gone.jpg")); looks.look(e); assertEquals("https://x/gone.jpg", looks.picture(e))
        // One kept before this was known.
        store.explore.logos.keepPicture(b.key, "https://images.metahub.space/poster/small/tt1/img"); assertNull(store.explore.logos.pictureOf(b.key))
    }
    /** Drawn: the upright one never lights the window, a wide one does. */
    @Test fun uprightNeverDrawn() { for (tall in listOf(true, false)) runComposeUiTest {
        val dir = kotlin.io.path.createTempDirectory("upright").toFile().also { it.deleteOnExit() }; val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(dir, dir, scope), scope); store.setPrefs { it.copy(matchNames = false) }; val nav = Nav().also { it.stage = true }
        val back = File(dir, "back.png").also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(if (tall) 200 else 640, if (tall) 300 else 360, 1), "png", it) }.path
        val t = Title("Emily", "https://x/1", "s/p", poster = "https://x/p.jpg", type = "Series"); knows(store, Details(t, null, back, emptyList(), null, null, emptyList(), emptyList()))
        val seen = LinkedHashSet<String?>()
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { val art = nav.art; val glow = nav.artGlows; androidx.compose.runtime.SideEffect { if (!glow) seen += art }; Box(Modifier.size(1000.dp, 560.dp)) { Banner(listOf(t), nav, 20.dp) {} } } }
        val want = if (tall) t.poster else back
        waitUntil(timeoutMillis = 20_000) { nav.art == want && !nav.artGlows }
        assertEquals(tall, back !in seen, "$seen")
    } }

    /** A manga's or novel's poster is there at once, its source not asked yet (Lims, Discord), and stays while it is up; a film is still waited for. */
    @Test fun readingAtOnce() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined); val store = Store(handheld(scope), scope); store.setPrefs { it.copy(matchNames = false) }
        for (wide in listOf(false, true)) for (kind in listOf(MangaParts.KIND, NovelParts.KIND)) {
            val t = Title("Pick Me Up", "https://x/$kind/$wide", "s/p", poster = "https://x/p.jpg", type = kind)
            val looks = BannerLooks(store, wide) { _, _ -> true }
            assertFalse(looks.held(t), kind); assertEquals(t.poster, looks.picture(t)); looks.settle(t)
            knows(store, Details(t, null, "https://x/wide.jpg", emptyList(), null, null, emptyList(), emptyList())); looks.look(t); looks.settle(t)
            assertEquals(t.poster, looks.picture(t), "changed while it was up")
            // The next time it comes up: the wide one its source gave.
            looks.leave(emptySet()); assertEquals("https://x/wide.jpg", looks.picture(t))
            assertTrue(looks.held(t.copy(url = t.url + "/film", type = "Movie")))
        }
    }

    /** One picture a slide: never its poster (its name on it) and then another. Its poster where there is nothing else, and then for as long as it is up. */
    @Test fun onePicture() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined); val store = Store(handheld(scope), scope); store.setPrefs { it.copy(matchNames = false) }
        fun d(t: Title, back: String?, logo: String? = null) = Details(t, null, back, emptyList(), null, null, emptyList(), emptyList(), logo = logo)
        val a = Title("A", "https://x/a", "s/p", poster = "https://x/a.jpg", type = "Movie"); val b = a.copy(name = "B", url = "https://x/b", poster = "https://x/b.jpg"); val c = a.copy(name = "C", url = "https://x/c")
        val looks = BannerLooks(store, false)
        assertTrue(looks.held(a)); assertNull(looks.picture(a)); looks.settle(a); assertTrue(looks.held(a))
        knows(store, d(a, "https://x/wide.jpg", "https://x/logo.png")); looks.look(a); looks.settle(a)
        assertEquals("https://x/wide.jpg", looks.picture(a)); assertEquals("https://x/logo.png", looks.logo(a))
        // Its wide picture is its poster again: no other picture of it.
        knows(store, d(c, c.poster)); looks.look(c); assertEquals(c.poster, looks.picture(c)); assertEquals("", looks.logo(c))
        // Waited for long enough: its poster, kept while it is up though the other comes; the next time, the other.
        looks.enough(b); looks.settle(b); assertEquals(b.poster, looks.picture(b))
        knows(store, d(b, "https://x/b-wide.jpg")); assertEquals(b.poster, looks.picture(b))
        looks.leave(setOf(a.key)); assertEquals("https://x/b-wide.jpg", looks.picture(b))
        // A logo that wouldn't load: its name in words.
        looks.inWords(a); assertEquals("", looks.logo(a))
    }

    /** Its logo in place of its name, wherever the banner is: whole, clear of what is under it. LOOKS=<folder> draws them. */
    @Test fun logo() { for (where in listOf("phone", "side", "computer", "tv")) for (size in BannerSize.entries) for (shape in listOf("wide", "tall")) runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined); val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val store = Store(when (where) { "phone", "side" -> handheld(scope); "tv" -> object : Platform by real { override val isTv = true; override val hasWindow = false; override val keyed = true }; else -> real }, scope); val nav = Nav()
        store.setPrefs { it.copy(bannerSize = size, matchNames = false) }
        fun draw(name: String, w: Int, h: Int, paint: (java.awt.Graphics2D) -> Unit) = File("/tmp/banner-$name.png").also { f -> val i = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB); i.createGraphics().apply(paint).dispose(); javax.imageio.ImageIO.write(i, "png", f) }.path
        val mark = if (shape == "wide") draw("wide", 500, 90) { it.color = java.awt.Color.WHITE; it.fillRect(0, 0, 500, 90) } else draw("tall", 300, 300) { it.color = java.awt.Color.WHITE; it.fillRect(0, 0, 300, 300) }
        val back = draw("back", 1280, 720) { it.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0xC05030), 1280f, 720f, java.awt.Color(0x3060A0)); it.fillRect(0, 0, 1280, 720) }
        val t = Title("Guarding Stars", "https://x/1", "s/p", poster = back, type = "Movie", year = 2026)
        knows(store, Details(t, "A story of two people and a winter.", back, listOf("Romance"), 109, null, emptyList(), emptyList(), rating = "PG-13", logo = mark))
        // Stepped, not run to rest: a phone's picture drifts for nine seconds.
        mainClock.autoAdvance = false
        val w = when (where) { "phone" -> 400; "side" -> 860; "tv" -> 960; else -> 1000 }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides (where != "phone")) { Box(Modifier.size(w.dp, 560.dp).ambient(rememberAmbient { nav.art?.let { Light(t, it, where != "phone", centre = where != "phone", start = where == "side") } })) { LazyColumn { item { Banner(listOf(t), nav, 20.dp) { } } } } } }
        // Its pictures are read beside the clock.
        repeat(12) { repeat(8) { mainClock.advanceTimeByFrame() }; Thread.sleep(30) }
        // At rest nothing changes: no frame is drawn for nothing.
        if (where != "phone") { var changes = 0; val watch = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { set, _ -> changes += set.size }
            repeat(10) { mainClock.advanceTimeByFrame() }; watch.dispose(); assertEquals(0, changes, "$where-$size-$shape at rest") }
        val what = "$where-$size-$shape"
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "logo-$what.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        // A mouse over a computer's: a soft light in its middle.
        if (where == "computer") System.getenv("LOOKS")?.let { dir -> onRoot().performMouseInput { moveTo(center.copy(y = 150f)) }; repeat(30) { mainClock.advanceTimeByFrame() }
            File(dir, "logo-$what-over.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes); onRoot().performMouseInput { exit() }; repeat(30) { mainClock.advanceTimeByFrame() } }
        onNodeWithText("Guarding Stars", useUnmergedTree = true).assertDoesNotExist()
        val n = onNodeWithContentDescription("Guarding Stars", useUnmergedTree = true).fetchSemanticsNode(); val dp = density.density
        val top = n.positionInRoot.y / dp; val foot = top + n.size.height / dp; val left = n.positionInRoot.x / dp; val right = left + n.size.width / dp
        assertTrue(top >= 0f && n.size.height / dp >= 56f, "$what: $top to $foot")
        val under = onNodeWithText("2026", substring = true, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y / dp
        assertTrue(foot <= under, "$what: $foot over $under")
        if (where == "side" || where == "tv") assertEquals(20f, left, 1f, what) else assertEquals(w / 2f, (left + right) / 2, 1f, what)
    } }

    /** A television's Watch is whole whatever is above it (it was squashed to a line under a name of two, in the compact banner), and what is above it doesn't lie on it. LOOKS=<folder> draws it. */
    @Test fun tvWatchWhole() { for (lang in listOf("en", "ta", "zh")) for (size in BannerSize.entries) for (long in listOf(true, false)) for (tagged in listOf(false, true)) runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val store = Store(object : Platform by real { override val isTv = true; override val hasWindow = false; override val keyed = true }, scope); val nav = Nav()
        runBlocking { Lang.use(lang) }; store.setPrefs { it.copy(bannerSize = size, posters = it.posters.copy(siteNames = true)) }
        val name = if (long) "The Further Mis-Adventures of Cliff Booth and Everyone He Met in Hollywood" else "Elf"
        val t = Title(name, "https://x/1", "s/p", type = "Movie", year = 2026, score = 7.4)
        val plot = "Eight years after the events of Once Upon a Time in Hollywood, Cliff Booth returns to a changing Los Angeles. Now working as a fixer for the studios, he is asked to find someone who does not want to be found."
        knows(store, Details(t, plot, null, emptyList(), 143, null, emptyList(), emptyList(), rating = "M18"))
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp).background(Ink.base)) { LazyColumn { item { Banner(listOf(t), nav, 28.dp, tags = if (tagged) mapOf(t.key to "Out today") else emptyMap()) { } } } } } }
        repeat(60) { mainClock.advanceTimeByFrame() }
        val what = "$lang-$size-${if (long) "long" else "short"}${if (tagged) "-tag" else ""}"
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "tv-banner-$what.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        fun at(s: String) = onNodeWithText(s, useUnmergedTree = true).fetchSemanticsNode().let { it.positionInRoot.y to it.positionInRoot.y + it.size.height }
        val watch = at(tr("Watch")); val foot = with(density) { ((if (size == BannerSize.Low) 206 else 268) - 22).dp.toPx() }; val half = with(density) { 23.dp.toPx() }
        // In the middle of a button of its full height, at the banner's foot.
        assertEquals(foot - half, (watch.first + watch.second) / 2, 2f, what); assertTrue(watch.second - watch.first > with(density) { 14.dp.toPx() }, what)
        val top = foot - half * 2
        assertTrue(at(name).first >= 0f, what); assertTrue(at("M18").second <= top, what)
        val told = onAllNodesWithText(plot, useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
        if (!long && !tagged) assertEquals(1, told.size, what)
        for (n in told) assertTrue(n.positionInRoot.y + n.size.height <= top, what)
    }; runBlocking { Lang.use("en") } }

    /** Scrolled more than half away it waits, its words gone; back, it turns again. LOOKS=<folder> draws it in English, Tamil and Chinese. */
    private fun away(wide: Boolean) { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); val nav = Nav()
        runBlocking { Lang.use(lang) }
        val titles = listOf(Title("Moonlit Kingdom of the Last Physician Who Could Not Sleep", "https://x/1", "s/p", type = "AsianDrama", year = 2026)) + (2..5).map { Title("T$it", "https://x/$it", "s/p", type = "Movie") }
        val list = androidx.compose.foundation.lazy.LazyListState()
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) { Box(Modifier.size(if (wide) 1000.dp else 390.dp, 800.dp).background(Ink.base)) { LazyColumn(state = list) { item { Banner(titles, nav, 20.dp, list = list) { } }; item { Spacer(Modifier.height(1500.dp)) } } } } }
        repeat(60) { mainClock.advanceTimeByFrame() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "banner-${if (wide) "wide" else "phone"}-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        nav.stage = true; waitForIdle()
        runBlocking { list.scrollToItem(0, 300) }; waitForIdle()
        mainClock.advanceTimeBy(20_000); waitForIdle()
        assertEquals(0, nav.banner, "turned while scrolled away")
        runBlocking { list.scrollToItem(0, 0) }; waitForIdle()
        mainClock.advanceTimeBy(9_000); repeat(60) { mainClock.advanceTimeByFrame() }
        assertEquals(1, nav.banner, "didn't turn once back")
        runBlocking { Lang.use("en") }
    } }
    @Test fun phoneAway() = away(false)
    @Test fun wideAway() = away(true)
}

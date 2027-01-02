package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** The calendar and the trailers to swipe through: what is in them, and how they are drawn on a phone, a TV and a computer. Pictures: LOOKS=<folder>, with PICS=<folder> of p0.jpg…, w0.jpg… for posters. */
@OptIn(ExperimentalTestApi::class)
class CalendarTest {
    /** A quiet player that shows what it is given; [end] and [fail] as a video's end and one that won't play. */
    private class Quiet : Player {
        val given = mutableStateListOf<String>(); var muted = false; var released = false; var end by mutableStateOf(false); var fail by mutableStateOf<Failure?>(null); var on by mutableStateOf(false)
        override val positionMs get() = 41_000L; override val durationMs = 120_000L; override val bufferedMs = 0L; override val playing get() = on; override val going get() = on
        override val buffering = false; override val ended get() = end; override val failure get() = fail; override val height = 720; override val showing get() = given.isNotEmpty()
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { given += stream.url; end = false; fail = null; on = true }
        override fun mute(on: Boolean) { muted = on }
        override fun toggle() { on = !on }; override fun pause() { on = false }; override fun seekTo(ms: Long) {}; override fun release() { released = true }
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private companion object { val NAMES = listOf("Night Ferry", "Lantern Street", "Harbour Nine", "Iron Petal", "Cloud Kitchen", "The Quiet Orchard") }
    private class Shown(first: String) : TubePlayer {
        val went = mutableListOf(first); var state = 1; var closed = false; var muted = false; var bad = false
        override var gone by mutableStateOf(false); override var onLink: ((String?) -> Unit)? = null
        @Composable override fun Page(modifier: Modifier) { Box(modifier.background(Color(0xFFB0433A))) }
        override fun go(url: String) {}
        override suspend fun ask(script: String): String? { Regex("loadVideoById\\('([\\w-]+)'\\)").find(script)?.let { went += it.groupValues[1]; state = -1; bad = false }
            if ("p.playVideo()" in script) state = 1; if ("p.pauseVideo()" in script) state = 2; if ("p.mute()" in script) muted = true; if ("p.unMute()" in script) muted = false
            return if ("getPlayerState()" in script) "${went.last()}|$state|${if (bad) 1 else 0}|0" else null }
        override fun close() { closed = true }
    }
    private val names = listOf("Night Ferry", "Lantern Street", "Harbour Nine", "Iron Petal", "Cloud Kitchen", "The Quiet Orchard", "Tomorrow Again", "Salt and Sky")
    private class P(val real: Platform, override val isTv: Boolean, val phone: Boolean, val quiet: Quiet, val clock: Long) : Platform by real {
        /** YouTube's player, as its page answers; those it won't show in an app. */
        var tube: Shown? = null; val shut = setOf("closed00003")
        override val playsTube get() = !isTv
        override suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer = Shown(url.substringAfter("/embed/").substringBefore('?')).also { tube = it }
        val files = HashMap<String, String>(); val asked: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        override val hasWindow get() = !phone && !isTv
        override val hasTouch get() = phone
        override val keys get() = !phone
        override fun now() = clock
        override fun today() = "2027-01-04"
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        @Composable override fun rememberPreview(): Player? = quiet
        @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) { Box(modifier.background(Color(0xFF38506B))) }
        override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
        override suspend fun fetch(url: String): String { asked += url
            val pics = System.getenv("PICS"); val names = listOf("Night Ferry", "Lantern Street", "Harbour Nine", "Iron Petal", "Cloud Kitchen", "The Quiet Orchard")
            return when {
                "/discover/movie" in url || "/trending/" in url || "/movie/now_playing" in url -> """{"total_pages":1,"results":[${names.indices.joinToString(",") { i -> """{"id":${i + 1},"title":"${names[i]}","release_date":"2027-01-${15 + i}","poster_path":"/p$i.jpg","backdrop_path":"/w$i.jpg"}""" }}]}"""
                "/movie/" in url -> { val id = Regex("/movie/(\\d+)").find(url)!!.groupValues[1].toInt()
                    """{"id":$id,"title":"${names[id - 1]}","release_date":"2027-01-${14 + id}","runtime":118,"overview":"A lighthouse keeper's daughter crosses the strait to find the brother who stopped writing.","genres":[{"name":"Drama"}],"external_ids":{"imdb_id":"tt000000$id"}${if (pics != null) ",\"x\":1" else ""}}""" }
                else -> throw java.io.IOException("offline")
            } }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if ("/oembed?" in url) return Answer(if (shut.any { it in url }) 401 else 200, ByteArray(0))
            if ("anilist" in url) { asked += body.orEmpty(); return Answer(200, """{"data":{"Page":{"pageInfo":{"hasNextPage":false},"media":[${NAMES.indices.joinToString(",") { i -> """{"id":${i + 1},"type":"ANIME","format":"TV","title":{"english":"${NAMES[i]}"},"coverImage":{"large":"/p$i.jpg"},"startDate":{"year":2027,"month":1,"day":${15 + i}},"genres":["Drama"],"duration":24,"description":"A lighthouse keeper's daughter crosses the strait to find the brother who stopped writing.","trailer":${if (i == 3) "null" else """{"id":"${if (i == 2) "closed00003" else "anime00000$i"}","site":"youtube"}"""}}""" }}]}}}""".encodeToByteArray()) }
            if ("imdb" !in url || body == null) throw java.io.IOException("offline")
            // The third has no trailer.
            Regex("tt000000(\\d)").find(body)?.let { m -> val n = m.groupValues[1]; if ("latestTrailer" in body) return Answer(200, (if (n == "3") """{"data":{"title":{"latestTrailer":null}}}""" else """{"data":{"title":{"latestTrailer":{"id":"vi$n"}}}}""").encodeToByteArray()) }
            Regex("vi(\\d)").find(body)?.let { m -> return Answer(200, """{"data":{"video":{"playbackURLs":[{"url":"https://v/${m.groupValues[1]}.mp4","videoMimeType":"MP4","videoDefinition":"DEF_720p"}]}}}""".encodeToByteArray()) }
            throw java.io.IOException("offline")
        }
    }
    private val day0 = epochDay(2027, 1, 4).toLong(); private val clock = day0 * DAY_MS + 9 * 3_600_000L
    private var moves: androidx.compose.ui.focus.FocusManager? = null
    private fun pic(name: String) = System.getenv("PICS")?.let { "file://$it/$name.jpg" }
    private fun title(i: Int, film: Boolean = false) = Title(names[i], "https://k/$i", "K", pic("p$i"), null, if (film) "Movie" else "AsianDrama", if (film) 2027 else 2026, null)
    private fun progress(i: Int, daysAgo: Long) = Progress(title(i), "d$i", null, 600_000, 3_000_000, clock - daysAgo * DAY_MS, 1, 8, backdrop = pic("w$i"))

    private fun show(name: String, lang: String = "en", where: String = "phone", saved: Boolean = true, before: suspend (Store) -> Unit = {}, page: @Composable (Store, Nav) -> Unit, more: ComposeUiTest.(Store, Nav, P) -> Unit = { _, _, _ -> }) {
        val main = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined); val dir = Files.createTempDirectory("sl-looks").toFile()
        try { runComposeUiTest {
            val (w, h) = when (where) { "phone" -> 390.dp to 844.dp; "lying" -> 844.dp to 390.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }
            val p = P(DesktopPlatform(dir, File("/tmp/none"), main), where == "tv", where == "phone" || where == "lying", Quiet(), clock)
            val store = Store(p, main); val nav = Nav()
            runBlocking { store.start().join(); Lang.use(lang); store.setKeys { it.copy(tmdb = "k") }
                store.changeForTests { s -> s.copy(history = listOf(progress(0, 1), progress(6, 2), progress(3, 40), progress(5, 200))) }
                if (saved) for (i in listOf(1, 2, 4)) store.toggleSaved(title(i))
                if (saved) store.toggleSaved(title(7, film = true))
                // Weekly ones, and one each weekday; asked just now.
                fun weekly(first: Long, from: Int, n: Int = 8, step: Int = 7) = AiringOf(clock, (0 until n).map { Aired(from + it, 1, (first + it * step) * DAY_MS) })
                store.airing = mapOf(title(0).key to weekly(day0 - 7, 8), title(1).key to weekly(day0 + 4, 5), title(2).key to weekly(day0 + 2, 3), title(3).key to weekly(day0 - 1, 14), title(4).key to weekly(day0 + 15, 1),
                    title(5).key to weekly(day0, 1), title(6).key to AiringOf(clock, (-10L..25L).filter { weekday(day0 + it) < 5 }.mapIndexed { i, d -> Aired(405 + i, null, (day0 + d) * DAY_MS + 11 * 3_600_000L, true) }), title(7).key to AiringOf(clock, listOf(Aired(FILM_DAY, null, (day0 + 11) * DAY_MS))))
                before(store) }
            // TMDB's pictures of the feed: PICS' own.
            coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(coil3.PlatformContext.INSTANCE).components { add(coil3.map.Mapper<String, String> { d, _ -> Regex("image.tmdb.org/.*/([pw]\\d)\\.jpg").find(d)?.let { pic(it.groupValues[1]) } }) }.build())
            setContent { moves = androidx.compose.ui.platform.LocalFocusManager.current; CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(), LocalWide provides (where != "phone"), LocalLifter provides nav.lifter) {
                Box(Modifier.size(w, h).background(Ink.base)) { page(store, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } }
            } }
            fun settle(n: Int = 8) = repeat(n) { Thread.sleep(40); waitForIdle() }
            settle(); val bad = runCatching { more(store, nav, p) }.exceptionOrNull(); settle(4)
            System.getenv("LOOKS")?.let { d -> File(d).mkdirs(); File(d, "${if (bad != null) "BAD-" else ""}$name-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            bad?.let { throw it }
        } } finally { runBlocking { Lang.use("en") }; main.cancel(); dir.deleteRecursively() }
    }
    private fun ComposeUiTest.wait(what: () -> Boolean) = waitUntil(timeoutMillis = 5000) { what() }
    /** Something has the focus: a remote's keys go to it. */
    private fun ComposeUiTest.focused() { runCatching { wait { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } }; assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(), "nothing has the focus") }
    private fun ComposeUiTest.there(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** January 2027 begins on a Friday: from Monday 28 December, five weeks; and the months about it. */
    @Test fun months() {
        val m = monthFrom(day0, 0); assertEquals(2027 to 1, m.year to m.month); assertEquals(5, m.weeks)
        assertEquals(epochDay(2026, 12, 28).toLong(), m.from); assertEquals(epochDay(2027, 1, 31).toLong(), m.to); assertEquals(0, weekday(m.from))
        assertEquals(2026 to 12, monthFrom(day0, -1).let { it.year to it.month }); assertEquals(2027 to 3, monthFrom(day0, 2).let { it.year to it.month })
        assertEquals(epochDay(2027, 2, 28).toLong(), monthFrom(day0, 1).last)
        // What is asked for holds every day it can show.
        for (d in listOf(day0, epochDay(2027, 1, 31).toLong(), epochDay(2027, 3, 1).toLong())) { assertTrue(monthFrom(d, -1).first >= d - AIR_BACK); assertTrue(monthFrom(d, 2).last <= d + AIR_AHEAD) }
    }
    /** A day's picture: a film before all, else the show with the fewest days, so one that comes daily doesn't fill the month. */
    @Test fun faces() {
        fun due(i: Int, film: Boolean = false) = DueEpisode(title(i, film), Aired(1, 1, day0 * DAY_MS))
        val often = mapOf(title(6).key to 20, title(0).key to 4)
        assertEquals(names[0], dayFace(listOf(due(6), due(0)), often)!!.title.name)
        assertEquals(names[7], dayFace(listOf(due(6), due(0), due(7, true)), often)!!.title.name)
        assertNull(dayFace(emptyList(), often))
    }
    /** Watched in the last 90 days counts though it is saved nowhere, once; hidden, it is in none of them, and what is saved is still told of. */
    @Test fun watchedCounts() = show("x", page = { _, _ -> }) { s, _, _ ->
        assertEquals(listOf(names[0], names[6], names[3]), s.watchedLately().map { it.name })
        assertEquals(setOf(1, 2, 4, 0, 6, 3).map { names[it] }.toSet(), s.theirs().map { it.title.name }.toSet())
        assertEquals("Keep watching", s.theirs().first { it.title.name == names[0] }.from)
        // Saved as well (from another source, its name written otherwise): once.
        s.toggleSaved(title(0).copy(url = "https://other/0", source = "O")); assertEquals(1, s.theirs().count { it.title.name == names[0] }); assertEquals("My list", s.theirs().first { it.title.name == names[0] }.from)
        s.setOffCalendar(title(0), true)
        assertTrue(s.theirs().none { it.title.name == names[0] }); assertTrue(s.theirs(hidden = true).any { it.title.name == names[0] })
        assertTrue(s.calendarTitles(null).none { it.name == names[0] })
        // Its name isn't kept with the settings.
        assertTrue(s.prefs.orders.offCalendar.none { "ferry" in it.lowercase() })
        s.setOffCalendar(title(0), false); assertTrue(s.theirs().any { it.title.name == names[0] })
        // The film saved is the calendar's alone, on its day.
        assertTrue(s.calendarTitles(null).any { it.name == names[7] }); assertTrue(s.theirs().none { it.title.name == names[7] })
    }
    /** Still to come: only what isn't out nor listed already, of the season shown. */
    @Test fun toCome() = show("x", page = { _, _ -> }) { s, _, _ ->
        val eps = (1..9).map { Episode("E$it", 1, it, "d$it", null, null, null) }
        assertEquals(listOf(10, 11), s.toCome(title(0), eps, 1).map { it.episode }.take(2)); assertEquals(emptyList(), s.toCome(title(0), eps, 2))
        assertEquals(12, s.toCome(title(0), (1..11).map { Episode("E$it", 1, it, "d$it", null, null, null) }, 1).first().episode)
    }

    @Test fun month() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "phone" to "ar", "tv" to "en", "wide" to "en", "wide" to "ta")) {
        val s0 = Screen.Calendar()
        show("calendar", lang, where, page = { _, n -> CalendarScreen(s0, n) }) { s, nav, _ ->
            assertTrue(there(tr("Calendar"))); assertTrue(there(monthTitle(MonthOf(2027, 1))))
            // Today's: the one it goes by, and the daily one.
            assertTrue(there(names[0])); assertTrue(there(names[6]))
            if (where != "tv") {
                onNodeWithContentDescription(tr("Next month")).performClick(); wait { there(monthTitle(MonthOf(2027, 2))) }
                onAllNodesWithText(tr("Today")).onFirst().performClick(); wait { there(monthTitle(MonthOf(2027, 1))) }
                // The film's day, in full.
                onNode(hasContentDescription(dayText((day0 + 11).toInt()), substring = true)).performClick(); wait { there(names[7]) }; assertEquals(day0 + 11, s0.day)
            } else {
                // A remote: it is on today; Right goes to the next day, shown beside it.
                wait { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                repeat(6) { Thread.sleep(60); waitForIdle() }
                val on = onAllNodes(isFocused()).fetchSemanticsNodes().map { it.boundsInRoot.toString() + it.config }
                runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Right) }; repeat(6) { Thread.sleep(60); waitForIdle() }
                assertEquals(day0 + 1, s0.day, "focus was on $on, now ${onAllNodes(isFocused()).fetchSemanticsNodes().map { it.boundsInRoot.toString() + it.config }}")
                runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Right) }; wait { s0.day == day0 + 2 }
                // OK goes into the day; its first is a button.
                onRoot().performKeyInput { pressKey(Key.DirectionCenter) }; waitForIdle(); onRoot().performKeyInput { pressKey(Key.DirectionCenter) }; wait { nav.stack.isNotEmpty() }
                assertEquals(names[2], (nav.stack.last() as Screen.DetailsOf).title.name)
            }
        }
    } }
    /** Held: what can be done with it, hiding it last; hidden, the page offers it back. */
    @Test fun held() { for (lang in listOf("en", "ta")) show("calendar-held", lang, page = { _, n -> CalendarScreen(remember { Screen.Calendar() }, n) }) { s, nav, _ ->
        onAllNodesWithText(names[6]).onLast().performTouchInput { longClick() }; wait { nav.sheet != null }
        assertEquals(tr("Resume {1}", "E8"), nav.sheet!!.actions.first().first); assertEquals(tr("Hide from the calendar"), nav.sheet!!.actions.last().first)
        val menu = nav.sheet!!
        runOnIdle { menu.actions.last().second(); nav.sheet = null }; wait { !there(names[6]) }
        onNodeWithText(tr("Show the hidden ones again ({1})", 1)).performScrollTo().performClick(); wait { s.prefs.orders.offCalendar.isEmpty() }
        runOnIdle { nav.sheet = menu }
    } }
    /** The Library's week: watched ones among the saved; with nothing saved, the week alone over the way to save. */
    @Test fun week() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "en", "wide" to "en")) for (saved in listOf(true, false)) show(if (saved) "week" else "week-nothing", lang, where, saved, page = { _, n -> LibraryScreen(n) }) { s, nav, _ ->
        if (saved) { runOnIdle { s.showMyGrid("$MY_PLAN:Films", false) }; repeat(6) { Thread.sleep(40); waitForIdle() }
            if (where == "phone") onAllNodes(hasScrollToNodeAction()).let { all -> all[all.fetchSemanticsNodes().indexOfLast { androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange in it.config }] }.let { l -> l.performScrollToNode(hasText(tr("This week"))); l.performTouchInput { swipeUp(height * .7f, height * .4f) } } }
        wait { there(tr("This week")) }; assertTrue(there(tr("Month")))
        if (!saved) { assertTrue(there(names[6])); if (where != "phone") assertTrue(there(tr("Your list starts here"))) }
        if (where != "tv") { repeat(10) { Thread.sleep(40); waitForIdle() }; onNodeWithText(tr("Month")).performClick(); wait { nav.stack.lastOrNull() is Screen.Calendar } }
        if (where == "phone" && saved) runOnIdle { nav.stack.clear() }
    } }

    /** A phone's week goes on for four, all of it scrolled down: the strip stays at the top with the day come to lit, and a day pressed in it is gone to. */
    @Test fun weekScrolls() { for (saved in listOf(true, false)) show(if (saved) "week-far" else "week-far-nothing", saved = saved, page = { _, n -> LibraryScreen(n) }) { s, nav, _ ->
        if (saved) { runOnIdle { s.showMyGrid("$MY_PLAN:Films", false) }; repeat(6) { Thread.sleep(40); waitForIdle() } }
        val list = onAllNodes(hasScrollToNodeAction() and SemanticsMatcher("up and down") { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) }).onLast()
        val text = androidx.compose.ui.semantics.SemanticsProperties.Text
        fun words(n: androidx.compose.ui.semantics.SemanticsNode): List<String> = (if (text in n.config) n.config[text].map { it.text } else emptyList()) + n.children.flatMap { words(it) }
        fun lit() = onAllNodes(isSelected()).fetchSemanticsNodes().flatMap { words(it) }
        fun head(d: Int) = tr("{1} {2}", dayWord(day0 + d), today((day0 + d) * DAY_MS)[2])
        fun num(d: Int) = today((day0 + d) * DAY_MS)[2].toString()
        list.performScrollToNode(hasText(tr("Today"))); waitForIdle()
        // Down past the first week: the day under the strip is the one lit, and the strip is still there.
        list.performScrollToNode(hasText(head(18))); waitForIdle()
        wait { lit().any { it == num(18) || it == num(17) || it == num(16) || it == num(15) || it == num(14) } }
        assertFalse(num(0) in lit(), "today isn't lit any more: ${lit()}")
        // Back up by a day pressed.
        repeat(3) { Thread.sleep(200); waitForIdle() }
        val near = (12..18).first { d -> onAllNodes(hasClickAction() and hasText(num(d))).fetchSemanticsNodes().isNotEmpty() && there(num(d)) }
        onAllNodes(hasClickAction() and hasText(num(near))).onFirst().performClick(); wait { num(near) in lit() && there(head(near)) }
        // To the very end: the last day of the four weeks.
        list.performScrollToNode(hasText(head(25))); wait { there(head(25)) }
    } }

    /** The feed: each that has a trailer, in turn; the third, with none, passed over. It goes on at the end, and past one that won't play. */
    @Test fun feed() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "ar", "lying" to "en", "tv" to "en", "wide" to "en", "wide" to "ta")) {
        lateinit var s0: Screen.Trailers
        show("trailers", lang, where, page = { s, n -> s0 = remember { Screen.Trailers(TrailerFeed(s, TrailerList.Soon, null)) }; TrailersScreen(s0, n) }) { s, nav, p ->
            wait { p.quiet.given.size == 1 }; assertEquals("https://v/1.mp4", p.quiet.given[0]); assertFalse(p.quiet.muted)
            wait { there(names[0]) }; assertTrue(there(tr("Details")))
            p.quiet.end = true; wait { p.quiet.given.size == 2 }; assertEquals("https://v/2.mp4", p.quiet.given[1])
            repeat(8) { Thread.sleep(40); waitForIdle() }
            p.quiet.fail = Failure.Other; wait { p.quiet.given.size == 3 }; assertEquals("https://v/4.mp4", p.quiet.given[2])
            repeat(8) { Thread.sleep(40); waitForIdle() }
            if (where == "tv" || where == "wide") { focused(); onRoot().performKeyInput { pressKey(Key.DirectionUp) }; wait { p.quiet.given.size == 4 }; assertEquals("https://v/2.mp4", p.quiet.given[3]) }
            else { onRoot().performTouchInput { swipeDown(height * .4f, height * .75f) }; wait { p.quiet.given.size == 4 }; assertEquals("https://v/2.mp4", p.quiet.given[3]) }
            // Nothing of it is watched.
            assertEquals(4, s.saved.history.size)
            onAllNodesWithContentDescription(tr("Mute")).onFirst().performClick(); wait { p.quiet.muted }
            // The one on the screen: the pages before and after it are drawn too.
            repeat(8) { Thread.sleep(40); waitForIdle() }
            val seen = onAllNodesWithText(tr("Details")).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.height > 0 }] }
            seen.performClick(); assertEquals("movie/2", (nav.stack.last() as Screen.DetailsOf).title.url)
        }
    } }
    /** Another list, chosen from its name at the top. */
    @Test fun feedLists() { lateinit var s0: Screen.Trailers
        show("trailers-lists", page = { s, n -> s0 = remember { Screen.Trailers(TrailerFeed(s, TrailerList.Soon, null)) }; TrailersScreen(s0, n) }) { _, nav, p ->
            wait { p.quiet.given.isNotEmpty() }; onNodeWithText(tr("Coming soon")).performClick(); wait { nav.sheet != null }
            assertEquals(TrailerList.Soon.beside.map { it.label }, nav.sheet!!.actions.map { it.first })
            val sheet = nav.sheet!!; runOnIdle { sheet.actions[1].second() }; assertEquals(TrailerList.Cinemas, s0.feed.list); wait { p.quiet.given.size >= 2 }; assertTrue(p.asked.any { "now_playing" in it })
        } }
    /** Anime's, which YouTube's own player plays: one of them for all, told the next; those it won't show in an app, and those without one, passed over. */
    @Test fun animeFeed() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "ar", "lying" to "en", "lying" to "ta", "wide" to "en", "wide" to "zh")) {
        lateinit var s0: Screen.Trailers
        show("trailers-anime", lang, where, page = { s, n -> s0 = remember { Screen.Trailers(TrailerFeed(s, TrailerList.AnimeSoon, null)) }; if (n.stack.isEmpty()) TrailersScreen(s0, n) }) { _, nav, p ->
            fun sit(n: Int = 8) = repeat(n) { Thread.sleep(40); waitForIdle() }
            wait { p.tube?.went == listOf("anime000000") }; wait { there(names[0]) }; assertTrue(there(tr("Played by YouTube"))); assertTrue(p.quiet.given.isEmpty())
            // Once it has the video: on its page's place, till then aside.
            wait { onNodeWithTag("tube").fetchSemanticsNode().boundsInRoot.width > 300 }; val at = onNodeWithTag("tube").fetchSemanticsNode().boundsInRoot; val whole = onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue(at.left >= 0 && at.right <= whole.right && at.width > 300, "$at of $whole")
            // Nothing of the app's lies on it.
            for (x in listOf(tr("Details"), names[0], tr("Played by YouTube"))) for (n in onAllNodesWithText(x).fetchSemanticsNodes()) assertFalse(n.boundsInRoot.let { it.width > 0 && it.height > 0 && it.overlaps(at) }, "$x lies on it")
            onAllNodesWithContentDescription(tr("Mute")).onFirst().performClick(); wait { p.tube!!.muted }
            val one = p.tube!!; one.state = 0; wait { one.went.last() == "anime000001" }; wait { one.state == 1 }; sit(12)
            // A finger on it.
            if (where == "wide") onRoot().performKeyInput { pressKey(Key.DirectionDown) } else onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(at.center.x, at.bottom - 4), androidx.compose.ui.geometry.Offset(at.center.x, at.bottom - 4 - whole.height * .16f), 700) }; wait { one.went.last() == "anime000004" }; sit(12)
            one.bad = true; wait { one.went.last() == "anime000005" }; sit(12); assertSame(one, p.tube)
            runOnIdle { nav.push(Screen.Browse) }; wait { one.closed }; runOnIdle { nav.pop() }; wait { p.tube !== one && p.tube!!.went == listOf("anime000005") }; sit(12)
        }
    } }
    /** Explore's row: opened at the one pressed. */
    @Test fun trailersRow() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "tv" to "en")) show("trailers-row", lang, where, page = { s, n -> LaunchedEffect(Unit) { s.explore.findTrailers() }; if (s.explore.trailers.isNotEmpty()) Box(Modifier.padding(top = 60.dp)) { TrailersRow(s.explore.trailers, 20.dp, n) {} } }) { s, nav, _ ->
        wait { there(tr("Trailers")) }; assertTrue(there(tr("In cinemas {1}", dayText(epochDay(2027, 1, 15)))))
        if (where != "tv") { onNodeWithText(names[1]).performClick(); val f = (nav.stack.last() as Screen.Trailers).feed; f.want(1); wait { f.ready.isNotEmpty() }; assertEquals(names[1], f.ready[0].title.name) }
    } }
    /** Episodes still to come, under those there are. */
    @Test fun stillToCome() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "wide" to "en")) show("still-to-come", lang, where, page = { s, n -> Box(Modifier.padding(top = 60.dp)) { StillToCome(title(0), s.toCome(title(0), emptyList(), 1), pic("w0"), 20.dp, if (where == "wide") 3 else 1, true) { n.push(Screen.Calendar(null, it)) } } }) { _, nav, _ ->
        onAllNodesWithText(tr("Episode {1}", 10)).onFirst().performClick(); assertEquals(day0 + 7, (nav.stack.last() as Screen.Calendar).day)
    } }
}

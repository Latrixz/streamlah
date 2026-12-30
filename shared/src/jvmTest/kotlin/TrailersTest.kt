package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Trailers found and made playable: IMDb's first, YouTube's after, and never kept as watched. LIVE_TRAILERS=1 asks the real sites too. */
@OptIn(ExperimentalTestApi::class)
class TrailersTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val asked = mutableListOf<String>()
    /** A page's quiet player, as one that shows at once: what it was given, and whether without sound. */
    private class Quiet : Player {
        var given: Stream? = null; var muted: Boolean? = null; var released = false
        override val positionMs = 0L; override val durationMs = 90_000L; override val bufferedMs = 0L; override val playing get() = given != null
        override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 720; override val showing get() = given != null
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { given = stream }
        override fun mute(on: Boolean) { muted = on }
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) {}; override fun release() { released = true }
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private var scenes = false
    /** What Cinemeta says, by "series/tt….json". */
    private val cinemeta = HashMap<String, String>()
    /** YouTube plays the Hindi ones on its own page alone; the pages opened. */
    private var closed = false; private val opened = ArrayList<String>()
    /** Those YouTube's player may show in the app; and that player, as the app drives it. */
    private var embeds = emptySet<String>(); private var tube: Shown? = null
    private class Shown(val headers: Map<String, String>, url: String) : TubePlayer {
        val went = mutableListOf(url); var hidden = false; var closed = false
        override var gone by mutableStateOf(false); override var onLink: ((String?) -> Unit)? = null
        @Composable override fun Page(modifier: Modifier) { Box(modifier.background(Color(0xFF5D86A8))) }
        override fun go(url: String) { went += url }
        override fun covered(on: Boolean) { hidden = on }
        override fun close() { closed = true }
    }
    private fun platform(imdb: Boolean = true, quiet: Player? = null, files: MutableMap<String, String> = HashMap()): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return object : Platform by real {
            @Composable override fun rememberPreview(): Player? = quiet
            @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) { Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFFC0884F), Color(0xFF1B2A38))))) }
            override fun openPage(url: String): Boolean { opened += url; return true }
            override val playsTube get() = true
            override suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer = Shown(headers, url).also { tube = it }
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String { asked += url; return cinemeta[url.substringAfter("/meta/", "")] ?: throw java.io.IOException("HTTP 404") }
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += url + " " + body.orEmpty()
                if ("/oembed?" in url) return Answer(if (embeds.any { it in url }) 200 else 401, ByteArray(0))
                val text = when {
                    "imdb.com" in url && headers["x-imdb-client-name"] == null -> return Answer(403, ByteArray(0))
                    "imdb.com" in url && "title(id" in body!! -> if (imdb && "tt0000001" in body) """{"data":{"title":{"latestTrailer":null,"primaryVideos":{"edges":[{"node":{"id":"vi9","contentType":{"id":"amzn1.imdb.video.contenttype.clip"}}},{"node":{"id":"vi123","contentType":{"id":"amzn1.imdb.video.contenttype.trailer"}}}]}}}}""" else """{"data":{"title":{"latestTrailer":null}}}"""
                    "imdb.com" in url -> """{"data":{"video":{"playbackURLs":[{"url":"https://v/1080.mp4","videoMimeType":"MP4","videoDefinition":"DEF_1080p"},{"url":"https://v/m.m3u8","videoMimeType":"M3U8","videoDefinition":"DEF_AUTO"},{"url":"https://v/sd.mp4","videoMimeType":"MP4","videoDefinition":"DEF_SD"}]}}}"""
                    "youtubei/v1/player" in url && closed && "\"videoId\":\"hindi" in body!! -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":137,"url":"https://g/137"}]}}"""
                    "youtubei/v1/player" in url && "\"IOS\"" in body!! -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":137,"url":"https://g/137"}]}}"""
                    "youtubei/v1/player" in url && "ANDROID_VR" in body!! -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"formats":[{"itag":18,"url":"https://g/18"}]}}"""
                    "youtubei/v1/player" in url -> """{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}"""
                    // Issue 37: asked in Hindi, the answers are Hindi's (or not, a whole film, another language's).
                    "youtubei/v1/search" in url && "Hindi" in body!! && "Queen of Tears" in body && "dubbed scene" !in body -> """{"contents":{"a":[
                        {"videoRenderer":{"videoId":"malayalam01","title":{"runs":[{"text":"Queen of Tears | Official Malayalam Trailer"}]},"lengthText":{"simpleText":"1:30"}}},
                        {"videoRenderer":{"videoId":"hinditrail1","title":{"runs":[{"text":"Queen of Tears | Official Trailer | Hindi Dubbed"}]},"lengthText":{"simpleText":"1:41"}}}]}}"""
                    "youtubei/v1/search" in url && "Hindi" in body!! && "Crash Landing" in body && "dubbed scene" in body -> """{"contents":{"a":[
                        {"videoRenderer":{"videoId":"wholefilm01","title":{"runs":[{"text":"Crash Landing on You Full Movie Hindi Dubbed"}]},"lengthText":{"simpleText":"58:10"}}},
                        {"videoRenderer":{"videoId":"hindiclip01","title":{"runs":[{"text":"Crash Landing on You | हिंदी में | Best Scene"}]},"lengthText":{"simpleText":"4:05"}}}]}}"""
                    "youtubei/v1/search" in url && scenes && "Queen of Tears Hindi dubbed scene" in body!! -> """{"contents":{"a":[
                        {"videoRenderer":{"videoId":"hinditrail1","title":{"runs":[{"text":"Queen of Tears | Hindi Trailer"}]},"lengthText":{"simpleText":"1:41"}}},
                        {"videoRenderer":{"videoId":"explained01","title":{"runs":[{"text":"Queen of Tears explained in Hindi"}]},"lengthText":{"simpleText":"5:00"}}},
                        {"videoRenderer":{"videoId":"hindiscene1","title":{"runs":[{"text":"Queen of Tears best scene in Hindi dubbed"}]},"lengthText":{"simpleText":"3:12"}}}]}}"""
                    "youtubei/v1/search" in url && "Hindi" in body!! -> """{"contents":{"a":[]}}"""
                    "youtubei/v1/search" in url -> """{"contents":{"a":[{"videoRenderer":{"videoId":"clip0000001","title":{"runs":[{"text":"Queen of Tears | Official Clip"}]},"lengthText":{"simpleText":"4:25"}}},
                        {"videoRenderer":{"videoId":"other000001","title":{"runs":[{"text":"Another Show | Official Trailer"}]},"lengthText":{"simpleText":"1:30"}}},
                        {"videoRenderer":{"videoId":"long0000001","title":{"runs":[{"text":"Queen of Tears trailer reaction"}]},"lengthText":{"simpleText":"22:10"}}},
                        {"videoRenderer":{"videoId":"qgN3YCu8NmU","title":{"runs":[{"text":"Queen of Tears | Official Trailer | Netflix"}]},"lengthText":{"simpleText":"1:27"}}}]}}"""
                    else -> return Answer(404, ByteArray(0))
                }
                return Answer(200, text.encodeToByteArray())
            }
        }
    }

    @Test fun ids() {
        assertEquals("dQw4w9WgXcQ", youTubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://youtu.be/dQw4w9WgXcQ?t=3"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertNull(youTubeId("https://vimeo.com/123"))
    }

    @Test fun made() = runBlocking<Unit> {
        val t = Trailers(platform())
        assertEquals("vi123", t.imdbVideo("tt0000001"), "the first of its videos that is a trailer, not the clip")
        assertNull(t.imdbVideo("not an id"))
        val imdb = t.streams("imdb:vi123").links
        assertEquals(listOf("IMDb 1080p", "IMDb", "IMDb 240p"), imdb.map { it.name })
        assertEquals("M3U8", imdb[1].type); assertEquals(1080, imdb[0].quality)
        // Neither HLS nor a file with its sound from the iPhone's answer: Quest's has the 360p one.
        val yt = t.streams("yt:dQw4w9WgXcQ").links
        assertEquals(listOf("https://g/18"), yt.map { it.url }); assertEquals(360, yt[0].quality)
        assertEquals(listOf("qgN3YCu8NmU"), t.youTubeSearch("Queen of Tears", 2024, false), "not a clip, another show's, or a long reaction")
        assertEquals(emptyList(), t.youTubeSearch("Hidden Love", null, false))
        assertEquals(listOf("qgN3YCu8NmU"), t.youTubeSearch("Queen of Tears (2024)", 2024, false), "a year in its source's name isn't in the video's (issue 53)")
        assertEquals("https://v/a.mp4", t.streams("https://v/a.mp4").links.single().url)
    }

    /**
     * Issue 37: a trailer in the person's sound language. Said in that language (in English or as it writes itself), not another one
     * ("Malayalam" isn't Malay, nor Hindi); no whole film for a clip; clips only where wanted; none in the language a title was made in.
     */
    @Test fun dubbed() = runBlocking<Unit> {
        val t = Trailers(platform())
        assertEquals(listOf("hinditrail1"), t.youTubeDubbed("Queen of Tears", 2024, "Hindi", false))
        assertEquals(listOf("hinditrail1"), t.youTubeDubbed("Queen of Tears (2024) Season 1 NetFlix : Dual-Audio (Hindi-Korean) 720p WEB-DL", 2024, "Hindi", false), "issue 53")
        assertEquals(emptyList(), t.youTubeDubbed("Queen of Tears", 2024, "Malay", false), "Malayalam isn't Malay")
        assertEquals(listOf("hindiclip01"), t.youTubeDubbed("Crash Landing on You", 2019, "Hindi", true), "written हिंदी; not the whole film")
        val files = HashMap<String, String>()
        val store = Store(platform(files = files), scope); store.start().join()
        assertNull(store.trailerLanguage())
        store.setPrefs { it.copy(audio = "Hindi") }
        assertEquals("Hindi", store.trailerLanguage())
        val show = Title("Queen of Tears", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
        val d = Details(show, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
        val hindi = store.dubbedTrailer(show, d, "Hindi")
        assertEquals("yt:hinditrail1", hindi.data); assertEquals("Hindi", hindi.lang); assertFalse(hindi.clip)
        assertEquals("Trailer in Hindi", trailerName(hindi))
        // As the person wants it: theirs, or the original.
        assertEquals("yt:hinditrail1", store.trailerChosen(show, d).data)
        store.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = false)) }
        assertEquals("yt:qgN3YCu8NmU", store.trailerChosen(show, d).data)
        store.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = true)) }
        // No trailer in Hindi: a scene of it, where clips are wanted.
        val other = Title("Crash Landing on You", "c", "Nowhere/Nowhere", type = "TvSeries", year = 2019)
        val od = Details(other, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
        val clip = store.dubbedTrailer(other, od, "Hindi")
        assertEquals("yt:hindiclip01", clip.data); assertTrue(clip.clip); assertEquals("Clip in Hindi", trailerName(clip))
        store.setPrefs { it.copy(trailer = it.trailer.copy(clips = false)) }
        assertNull(store.dubbedTrailer(other, od, "Hindi").data)
        // An anime is heard in Japanese already.
        val anime = Title("Queen of Tears", "a", "Nowhere/Nowhere", type = "Anime", year = 2024)
        assertNull(store.dubbedTrailer(anime, d.copy(title = anime), "Japanese").data)
        // Kept as a clip, by title and language: the next time, without asking anyone.
        store.setPrefs { it.copy(trailer = it.trailer.copy(clips = true)) }
        assertEquals("yt:hindiclip01", store.trailerSoon(other, od, "Hindi").await().data)
        withTimeout(5000) { while ("hindiclip01" !in files["trailers.json"].orEmpty()) delay(20) }
        assertTrue("\"${other.key}|Hindi\":\"scene|yt:hindiclip01\"" in files["trailers.json"]!!, files["trailers.json"])
        val again = Store(platform(files = files), scope); again.start().join()
        asked.clear()
        val kept = again.trailerSoon(other, null, "Hindi").await()
        assertEquals("yt:hindiclip01", kept.data); assertTrue(kept.clip); assertEquals("Hindi", kept.lang)
        assertTrue(asked.none { "youtube" in it }, "asked again: $asked")
    }

    /** Issue 53: a dubbed trailer and a dubbed scene both found: Hindi, Hindi clip, Original, each playing its own; the scene for this page alone. */
    @Test fun heroBoth() { for (wide in listOf(false, true)) runComposeUiTest {
        mainClock.autoAdvance = true; scenes = true
        try {
            val quiet = Quiet()
            val store = Store(platform(quiet = quiet), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)); runBlocking { store.start().join() }
            store.setPrefs { it.copy(audio = "Hindi", trailer = it.trailer.copy(wait = 0)) }
            val show = Title("Queen of Tears (2024)", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
            val d = Details(show, "What happens in it.", null, listOf("Drama"), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
                Box(Modifier.size(if (wide) 960.dp else 360.dp, if (wide) 540.dp else 800.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(show).also { it.details = d } }, nav) }
            } }
            fun playing(): String { onNodeWithContentDescription("Full screen").performClick(); waitForIdle(); return (nav.stack.last() as Screen.Play).episodes.single().name.orEmpty().also { nav.stack.removeAt(nav.stack.lastIndex); waitForIdle() } }
            fun comes(name: String) { waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("Full screen").fetchSemanticsNodes().isNotEmpty() && playing() == name } }
            waitUntil(timeoutMillis = 10_000) { quiet.given != null && onAllNodesWithText("Hindi clip").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("Trailer in Hindi", playing())
            onNodeWithText("Hindi clip").performClick(); comes("Clip in Hindi"); assertTrue(store.prefs.trailer.dubbed)
            System.getenv("LOOKS")?.let { dir -> repeat(10) { Thread.sleep(100); waitForIdle() }; File(dir).mkdirs(); File(dir, "hero-both-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            // The switch keeps clear of Full screen and the sound beside it.
            assertFalse(onNodeWithText("Original").fetchSemanticsNode().boundsInRoot.overlaps(onNodeWithContentDescription("Full screen").fetchSemanticsNode().boundsInRoot)); assertTrue(onNodeWithText("Original").fetchSemanticsNode().boundsInRoot.right < with(density) { (if (wide) 960 else 360).dp.toPx() })
            onNodeWithText("Original").performClick(); comes("Trailer"); assertFalse(store.prefs.trailer.dubbed)
            onNodeWithText("Hindi").performClick(); comes("Trailer in Hindi")
        } finally { scenes = false }
    } }

    /** Issue 53: Hindi ones YouTube plays only on its own page: its own trailer plays here, the switch and the button open theirs there; a name of the page's that isn't the trailer's gives way to the row's. */
    @Test fun outside() { for (wide in listOf(false, true)) runComposeUiTest {
        mainClock.autoAdvance = true; scenes = true; closed = true; opened.clear()
        try {
            val quiet = Quiet()
            val store = Store(platform(quiet = quiet), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)); runBlocking { store.start().join() }
            store.setPrefs { it.copy(audio = "Hindi", trailer = it.trailer.copy(wait = 0)) }
            val show = Title("Queen of Tears (2024)", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
            val d = Details(show.copy(name = "Show Business"), "What happens in it.", null, listOf("Drama"), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
            val found = runBlocking { store.dubbedTrailer(show, d, "Hindi") }
            assertNull(found.data); assertTrue(found.outside); assertEquals("https://www.youtube.com/watch?v=hinditrail1", found.page); assertFalse(found.clip)
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
                Box(Modifier.size(if (wide) 960.dp else 360.dp, if (wide) 540.dp else 800.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(show).also { it.details = d } }, nav) }
            } }
            waitUntil(timeoutMillis = 10_000) { quiet.given != null && onAllNodesWithText("Hindi clip ↗").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(null, runBlocking { store.trailerSoon(show, d).await() }.lang)
            System.getenv("LOOKS")?.let { dir -> repeat(10) { Thread.sleep(100); waitForIdle() }; File(dir).mkdirs(); File(dir, "hero-outside-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            assertFalse(onNodeWithText("Original").fetchSemanticsNode().boundsInRoot.overlaps(onNodeWithContentDescription("Full screen").fetchSemanticsNode().boundsInRoot)); assertTrue(onNodeWithText("Original").fetchSemanticsNode().boundsInRoot.right < with(density) { (if (wide) 960 else 360).dp.toPx() })
            onNodeWithText("Hindi ↗").performClick(); waitForIdle(); onNodeWithText("Hindi clip ↗").performClick(); waitForIdle()
            assertEquals(listOf("hinditrail1", "hindiscene1").map { "https://www.youtube.com/watch?v=$it" }, opened.toList()); assertTrue(nav.stack.none { it is Screen.Play })
            // The page's Trailer: the three to choose from.
            onAllNodes(hasText("Trailer") and hasClickAction())[0].performClick(); waitForIdle()
            assertEquals(listOf("Trailer in Hindi", "Clip in Hindi", "Original"), nav.sheet!!.actions.map { it.first })
            nav.sheet!!.actions[0].second(); assertEquals(3, opened.size)
            nav.sheet!!.actions[2].second(); assertEquals("Trailer", (nav.stack.last() as Screen.Play).episodes.single().name)
        } finally { scenes = false; closed = false }
    } }

    /**
     * Issue 53: one YouTube lets apps show plays in its player over the page, told who asks: the switch has no arrow for it, what plays
     * beneath waits, the clip and the original are chosen there, a link in it opens YouTube, and Close takes it away.
     */
    @Test fun tubePanel() { for ((wide, lang) in listOf(true to "en", false to "en", true to "ta", false to "ta", false to "ar", true to "zh")) runComposeUiTest {
        mainClock.autoAdvance = true; scenes = true; closed = true; opened.clear(); embeds = setOf("hinditrail1", "hindiscene1"); tube = null
        try {
            val quiet = Quiet()
            val store = Store(platform(quiet = quiet), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)); runBlocking { store.start().join() }
            store.setPrefs { it.copy(audio = "Hindi", trailer = it.trailer.copy(wait = 0)) }
            val show = Title("Queen of Tears", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
            val d = Details(show, "What happens in it.", null, listOf("Drama"), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
            runBlocking { Lang.use(lang) }
            val nav = Nav(); val hindi = tr("Hindi"); val clip = tr("{1} clip", hindi)
            nav.stack.add(Screen.DetailsOf(show).also { it.details = d })
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
                Box(Modifier.size(if (wide) 960.dp else 360.dp, if (wide) 640.dp else 800.dp).background(Ink.base)) {
                    nav.stack.firstOrNull()?.let { DetailsScreen(it as Screen.DetailsOf, nav) }
                    Slides(nav.tube) { v, slide -> key(v) { TubePanel(v, nav, slide) } }
                }
            } }
            fun shut() { onNodeWithContentDescription(tr("Close")).performClick(); waitForIdle(); assertNull(nav.tube); assertTrue(tube!!.closed); waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tube").fetchSemanticsNodes().isEmpty() } }
            waitUntil(timeoutMillis = 10_000) { quiet.given != null && onAllNodesWithText(clip).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(hindi).performClick(); waitUntil(timeoutMillis = 10_000) { tube != null }; waitForIdle()
            val first = tube!!
            assertEquals(listOf(tubeAddress("hinditrail1")), first.went.toList()); assertTrue(first.headers["Referer"]!!.startsWith("https://")); assertTrue(opened.isEmpty())
            System.getenv("LOOKS")?.let { dir -> repeat(6) { Thread.sleep(80); waitForIdle() }; File(dir).mkdirs(); File(dir, "tube-$lang-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            val seen = onNodeWithTag("tube").fetchSemanticsNode().boundsInRoot
            assertTrue(seen.left >= 0 && seen.right <= with(density) { (if (wide) 960 else 360).dp.toPx() } && kotlin.math.abs(seen.width / seen.height - 16f / 9f) < .05f, "$seen")
            // The clip, in the same player; a menu over it puts it out of sight.
            onAllNodesWithText(clip).let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); waitForIdle()
            assertEquals(tubeAddress("hindiscene1"), first.went.last()); assertSame(first, tube)
            nav.sheet = Sheet("A question", null, listOf("Yes" to {})); waitForIdle(); assertTrue(first.hidden); nav.sheet = null; waitForIdle(); assertFalse(first.hidden)
            // The original: back to the page, where it plays.
            onAllNodesWithText(tr("Original")).let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); waitForIdle(); assertNull(nav.tube); assertTrue(first.closed)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tube").fetchSemanticsNodes().isEmpty() }
            // Again, and closed; then a link pressed in it.
            tube = null; onNodeWithText(hindi).performClick(); waitUntil(timeoutMillis = 10_000) { tube != null }; waitForIdle(); shut()
            tube = null; onNodeWithText(hindi).performClick(); waitUntil(timeoutMillis = 10_000) { tube?.onLink != null }; tube!!.onLink!!(null); waitForIdle()
            assertNull(nav.tube); assertEquals(listOf("https://www.youtube.com/watch?v=hinditrail1"), opened.toList())
            // Gone with its page.
            tube = null; waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tube").fetchSemanticsNodes().isEmpty() }
            onNodeWithText(hindi).performClick(); waitUntil(timeoutMillis = 10_000) { tube?.onLink != null }; nav.stack.clear(); waitForIdle(); assertTrue(tube!!.closed); assertNull(nav.tube)
        } finally { scenes = false; closed = false; embeds = emptySet(); runBlocking { Lang.use("en") } }
    } }

    /**
     * Issue 37 on a title's page: the trailer plays in Hindi, its switch beside Fullscreen and its sound; Original plays its own and is kept
     * for every title; Fullscreen opens the player with the one playing. On a phone and wide.
     */
    @Test fun heroDubbed() { for (wide in listOf(false, true)) runComposeUiTest {
        mainClock.autoAdvance = true
        val quiet = Quiet()
        // As the app's: what one page asks failing doesn't end the rest.
        val store = Store(platform(quiet = quiet), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)); runBlocking { store.start().join() }
        store.setPrefs { it.copy(audio = "Hindi", trailer = it.trailer.copy(wait = 0)) }
        val show = Title("Queen of Tears", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
        val d = Details(show, "What happens in it.", null, listOf("Drama"), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())
        val nav = Nav()
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
            Box(Modifier.size(if (wide) 960.dp else 390.dp, if (wide) 540.dp else 800.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(show).also { it.details = d } }, nav) }
        } }
        waitUntil(timeoutMillis = 10_000) { quiet.given != null && onAllNodesWithText("Original").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Hindi").assertExists()
        System.getenv("LOOKS")?.let { dir -> repeat(10) { Thread.sleep(100); waitForIdle() }; File(dir).mkdirs(); File(dir, "hero-dubbed-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        onNodeWithContentDescription("Full screen").performClick(); waitForIdle()
        assertEquals("Trailer in Hindi", (nav.stack.last() as Screen.Play).episodes.single().name)
        nav.stack.removeAt(nav.stack.lastIndex); waitForIdle()
        onNodeWithText("Original").performClick()
        waitUntil(timeoutMillis = 10_000) { !store.prefs.trailer.dubbed && onAllNodesWithContentDescription("Full screen").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Full screen").performClick(); waitForIdle()
        waitUntil(timeoutMillis = 10_000) { (nav.stack.lastOrNull() as? Screen.Play)?.episodes?.single()?.name == "Trailer" }
        assertTrue(store.saved.history.isEmpty())
    } }

    /** A website's video is caught in a page out of sight, which takes a while: the link it last played with plays again at once, as an extension's does (Continue watching). A media server's is found at once anyway. One no longer added says which it was. */
    @Test fun websiteKeepsItsLink() = runBlocking<Unit> {
        val store = Store(platform(), scope); store.start().join()
        val site = MediaServer("site-1", ServerKind.Website, "cinezo", "https://www.cinezo.st/", site = SiteMap(works = true))
        val jelly = MediaServer("jf-1", ServerKind.Jellyfin, "Home", "http://192.168.1.5:8096", "me")
        store.keepServer(site, null); store.keepServer(jelly, null)
        val film = Title("Inception", "https://www.cinezo.st/movie/27205", site.sourceId, type = "Movie")
        val data = "https://www.cinezo.st/watch/movie/27205"
        val stream = Stream("vidgold", "https://q.vidgold.vip/pk/movie/27205/index.m3u8", 1080, "M3U8", mapOf("Referer" to "https://player.cinezo.live/"), false)
        store.playedWith(film, data, stream, emptyList())
        var got: Streams? = null
        repeat(50) { if (got == null) { delay(20); got = store.lastLink(film, data) } }
        assertEquals(stream.url, got?.links?.single()?.url); assertEquals("https://player.cinezo.live/", got?.links?.single()?.headers?.get("Referer"))
        // One kept before trailers were told from the film (cinezo's first YouTube trailer): looked for anew, and forgotten.
        val trailerKept = Stream("Caught on cinezo.st", "https://rr4---sn-nu5gi0c-npoy.googlevideo.com/videoplayback?expire=1&itag=22", 720, "VIDEO", emptyMap(), false, from = PAGE_FROM)
        store.playedWith(film, "https://www.cinezo.st/movie/617126", trailerKept, emptyList()); delay(200)
        assertNull(store.lastLink(film, "https://www.cinezo.st/movie/617126"))
        val own = Title("Inception", "abc", jelly.sourceId, type = "Movie")
        store.playedWith(own, "abc", stream, emptyList()); delay(200)
        assertNull(store.lastLink(own, "abc"))
        // Taken away: a website's says so, a media server's as before.
        val gone = Title("火场追凶", "https://kubb.tv/play/8Fzrob8Uqr3", "$SERVER_PLUGIN/kubb")
        assertEquals("kubb is no longer one of your websites. Add it again in Extensions, Websites", assertFailsWith<EngineError> { store.streams(gone, "https://kubb.tv/play/8Fzrob8Uqr3?id=b") }.message)
        val goneServer = Title("Film", "123", "$SERVER_PLUGIN/NAS")
        assertEquals("NAS is one of your media servers. Add it on this device in Settings, Media servers", assertFailsWith<EngineError> { store.streams(goneServer, "123") }.message)
    }

    @Test fun chain() = runBlocking<Unit> {
        val store = Store(platform(), scope); store.start().join()
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        // By its IMDb id first.
        val byImdb = store.trailer(film, Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"), trailers = listOf("https://youtu.be/dQw4w9WgXcQ")))
        // IMDb's is there to play without asking for its files yet.
        assertEquals("imdb:vi123", byImdb.data); assertNull(byImdb.streams)
        // IMDb has none: the source's own on YouTube.
        val other = film.copy(url = "v")
        val own = store.trailer(other, Details(other, null, null, emptyList(), null, "v", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000002"), trailers = listOf("https://youtu.be/dQw4w9WgXcQ")))
        assertEquals("yt:dQw4w9WgXcQ", own.data)
        // Nothing named anywhere: what YouTube finds for its name.
        val show = Title("Queen of Tears", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
        assertEquals("yt:qgN3YCu8NmU", store.trailer(show, Details(show, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())).data)
        // Cinemeta, asked for a show as a film, tells of TMDB's film of the same number (genome, Discord): not that one's; the same name's is.
        fun told(name: String) = """{"meta":{"name":"$name","trailerStreams":[{"title":"$name","ytId":"dQw4w9WgXcQ"}]}}"""
        val numbered = show.copy(url = "x"); val its = Details(numbered, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList(), ids = mapOf("imdb" to "tt0000003"))
        cinemeta["movie/tt0000003.json"] = told("Scottish Mussel")
        assertEquals("yt:qgN3YCu8NmU", store.trailer(numbered, its).data)
        // Nor where Cinemeta has no episodes of it yet, and it could be a film.
        val fresh = numbered.copy(url = "y"); val bare = Details(fresh, null, null, emptyList(), null, "y", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000003", "tmdb" to "346145"))
        assertEquals("yt:qgN3YCu8NmU", store.trailer(fresh, bare).data)
        cinemeta["movie/tt0000003.json"] = told("Queen of Tears")
        assertEquals("yt:dQw4w9WgXcQ", store.trailer(fresh, bare).data)
        assertEquals("yt:dQw4w9WgXcQ", store.trailer(numbered, its).data)
        cinemeta["series/tt0000003.json"] = told("Another of its names")
        assertEquals("yt:dQw4w9WgXcQ", store.trailer(numbered, its).data)
        // Nothing at all.
        val none = Title("Hidden Love", "z", "Nowhere/Nowhere", type = "TvSeries")
        val nothing = store.trailer(none, null)
        assertNull(nothing.data); assertNull(nothing.page)

        // Played, it is found again from what it was, and kept nowhere.
        val tt = trailerTitle(film).copy(url = byImdb.data!!)
        assertTrue(tt.trailer)
        assertEquals("IMDb 1080p", store.streams(tt, byImdb.data!!).links[0].name)
        val e = Episode("Trailer", null, null, byImdb.data!!, null, null, null)
        store.opened(tt, e); store.watched(tt, e, 60_000, 120_000)
        assertTrue(store.saved.history.isEmpty()); assertTrue(store.keepWatching().isEmpty())
        assertNull(store.watchOf(tt, null, e, true))
        assertNull(store.lastLink(tt, byImdb.data!!))
        assertTrue(store.elsewhere(tt, null, e, true).links.isEmpty())
        // Nor is a live channel looked for in the other sources: theirs by that name is something else.
        val channel = Title("Channel 8", directData("https://tv.example/ch8", null, emptyMap(), "M3U8"), LIVE, null, null, "Live")
        assertTrue(store.elsewhere(channel, null, Episode("Channel 8", null, null, channel.url, null, null, null), true).links.isEmpty())
        assertEquals(tt.name, store.details(tt).title.name)
    }

    /** A title's page plays its trailer without sound in its picture, on a phone and wide; not where the setting is off. */
    @Test fun hero() { for (wide in listOf(false, true)) for (on in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true
        val quiet = Quiet()
        val store = Store(platform(quiet = quiet), scope); runBlocking { store.start().join() }
        if (!on) store.setPrefs { it.copy(heroTrailers = false) }
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        val d = Details(film, "What happens in it.", null, listOf("Drama"), 120, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"))
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
            Box(Modifier.size(if (wide) 960.dp else 390.dp, if (wide) 540.dp else 800.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(film).also { it.details = d } }, Nav()) }
        } }
        if (on) {
            waitUntil(timeoutMillis = 10_000) { quiet.given != null }
            // A phone's at most 720p; across a computer's or a television's page, 1080p.
            assertEquals(if (wide) "IMDb 1080p" else "IMDb 240p", quiet.given!!.name); assertEquals(true, quiet.muted)
            repeat(10) { Thread.sleep(100); waitForIdle() }
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "hero-trailer-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } else { Thread.sleep(2500); waitForIdle(); assertNull(quiet.given) }
        assertTrue(store.saved.history.isEmpty())
    } }

    /** The button is there for a title that has a trailer, and not for one that has none. */
    @Test fun buttonOnlyWithOne() { for (has in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true
        val store = Store(platform(), scope); runBlocking { store.start().join() }
        store.setPrefs { it.copy(heroTrailers = false) }
        val film = Title(if (has) "Some Film" else "Hidden Love", if (has) "u" else "z", "Nowhere/Nowhere", type = "Movie", year = 2020)
        val d = Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = if (has) mapOf("imdb" to "tt0000001") else emptyMap())
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) {
            Box(Modifier.size(960.dp, 540.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(film).also { it.details = d } }, Nav()) }
        } }
        waitUntil(timeoutMillis = 10_000) { store.trailerLooks[film.key]?.isCompleted == true }
        waitForIdle()
        if (has) onNodeWithText("Trailer").assertExists() else onNodeWithText("Trailer").assertDoesNotExist()
        onNodeWithText("My list").assertExists()
    } }

    /** One found is kept on the device: the next time the app opens, its page has it without asking anyone. */
    @Test fun kept() = runBlocking<Unit> {
        val files = HashMap<String, String>()
        val a = Store(platform(files = files), scope); a.start().join()
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        assertEquals("imdb:vi123", a.trailerSoon(film, Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"))).await().data)
        withTimeout(5000) { while ("vi123" !in files["trailers.json"].orEmpty()) delay(20) }
        val b = Store(platform(files = files), scope); b.start().join()
        asked.clear()
        // No details yet, as when its page has only just opened.
        assertEquals("imdb:vi123", b.trailerSoon(film).await().data)
        assertTrue(asked.none { "imdb.com" in it || "youtube" in it }, "asked again: $asked")
    }

    @Test fun live() = runBlocking<Unit> {
        System.getenv("LIVE_TRAILERS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "trailers-live").apply { deleteRecursively(); mkdirs() }
        val s = CoroutineScope(Dispatchers.Default)
        val p = DesktopPlatform(dir, dir, s)
        val store = Store(p, s); store.start().join()
        suspend fun opens(url: String) = p.send(url, mapOf("Range" to "bytes=0-65535"), null).code in 200..299
        for ((t, d) in listOf(
            Title("Inception", "x1", "Nowhere/Nowhere", type = "Movie", year = 2010).let { it to Details(it, null, null, emptyList(), null, "x", emptyList(), emptyList(), ids = mapOf("imdb" to "tt1375666")) },
            Title("Breaking Bad", "x2", "Nowhere/Nowhere", type = "TvSeries", year = 2008).let { it to Details(it, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e", null, null, null)), emptyList()) },
            Title("Frieren: Beyond Journey's End", "x3", "Nowhere/Nowhere", type = "Anime", year = 2023).let { it to Details(it, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e", null, null, null)), emptyList(), ids = mapOf("mal" to "52991")) },
            Title("Queen of Tears", "x4", "Nowhere/Nowhere", type = "TvSeries", year = 2024).let { it to null },
        )) {
            val t0 = System.currentTimeMillis()
            val f = store.trailer(t, d)
            val found = System.currentTimeMillis() - t0
            val links = f.streams?.links ?: f.data?.let { store.trailers.streams(it).links }.orEmpty()
            println("FOUND   %-32s in %d ms".format(t.name, found))
            println("TRAILER %-32s %-22s %s in %d ms".format(t.name, f.data, links.joinToString { it.name }, System.currentTimeMillis() - t0))
            assertTrue(links.isNotEmpty(), "${t.name}: nothing to play")
            assertTrue(opens(ranked(links, 0).first().url), "${t.name}: its video doesn't open")
        }
        // One YouTube gives an HD stream for, and a trailer it gives only the 360p file for.
        for (id in listOf("dQw4w9WgXcQ", "qgN3YCu8NmU")) {
            val yt = Trailers(p).streams("yt:$id").links
            println("YOUTUBE $id " + yt.joinToString { it.name })
            assertTrue(yt.isNotEmpty(), "$id: nothing to play"); assertTrue(yt.all { opens(it.url) }, "$id: one doesn't open")
        }
    }
}

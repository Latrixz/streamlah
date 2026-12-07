package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*
import kotlin.math.abs

/** Pictures of screens, without a device: LOOKS=<folder> ./gradlew :shared:jvmTest --tests '*LooksTest*' */
@OptIn(ExperimentalTestApi::class)
class LooksTest {
    private class Still(at: Long, val loads: Boolean = true) : Player {
        override var positionMs by mutableLongStateOf(at); override val durationMs = 1_430_000L; override val bufferedMs get() = positionMs + 120_000
        override var playing by mutableStateOf(true); override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 1080; override val showing get() = loads
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() { playing = !playing }; override fun pause() {}; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = listOf(Track("1", "English", "en", true), Track("2", "中文 Chinese", "zh", false)); override val audioTracks = listOf(Track("3", "Japanese", "ja", true), Track("4", "English  5.1", "en", false))
        override val heights = listOf(1080, 720, 480); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** A phone, where the next [look] is one. */
    private var phone = false
    private class Fake(val real: Platform, val player: Player, tv: Boolean = true) : Platform by real {
        override val isTv = tv
        // As a television's own: a remote's, not the computer's beneath.
        override val keyed get() = isTv
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        var newest = 1
        override suspend fun follow(url: String): Pair<String, String> = if (url.endsWith("none") || "CSasian" in url) throw java.io.IOException("HTTP 404") else "https://lists/" + url.substringAfterLast('/') to """{"name":"${url.substringAfterLast('/').replaceFirstChar { it.uppercase() }} list","pluginLists":["https://lists/plugins"]}"""
        override val deviceName = "Android TV · StreamLah · Box"
        override suspend fun secret(name: String) = if (signedIn) """{"Trakt":{"token":"a"},"AniList":{"token":"b"}}""" else null
        override suspend fun keepSecret(name: String, text: String?) {}
        var signedIn = false
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(200, (if ("device/code" in url) """{"device_code":"D","user_code":"5F2A91C8","verification_url":"https://trakt.tv/activate","interval":60,"expires_in":600}""" else if (url.endsWith("/pair")) """{"pin":"482913"}""" else if ("/pair/" in url) """{"waiting":true}""" else if (url.endsWith("/devices")) """{"devices":[{"id":"${headers["x-device-id"]}","name":"Android%20TV%20%C2%B7%20StreamLah%20%C2%B7%20Box","lastSeen":${System.currentTimeMillis()}},{"id":"other123","name":"Mac%20%C2%B7%20SkyStream","lastSeen":${System.currentTimeMillis() - 7_300_000}}]}""" else """{"seq":1,"entries":[]}""").encodeToByteArray())
        var hear: (String) -> Unit = {}
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket { hear = onText; return object : Socket { override fun send(text: String) {}; override fun close() {} } }
        override suspend fun delete(path: String) {}
        override suspend fun fetch(url: String) = if (url == "https://lists/plugins") listOf("KokoTV:zh", "DramaCool:en", "AniWave:en", "Viki:ko", "NetMirror:hi", "OneTouch:en", "Bilibili:zh", "AsiaFlix:th").joinToString(",", "[", "]") { x -> """{"internalName":"${x.substringBefore(':')}","name":"${x.substringBefore(':')}","url":"u","version":$newest,"status":${if (x.startsWith("Viki")) 0 else 1},"language":"${x.substringAfter(':')}","tvTypes":["TvSeries","Movie"]}""" }
            else if (url.endsWith(".m3u")) "#EXTM3U\n" + listOf("CNN Headlines:News", "Bloomberg TV+:News", "Little Stars Universe:Kids", "Scripps News:News", "NHK World Japan:World", "Al Jazeera English:World").joinToString("\n") { x -> "#EXTINF:-1 group-title=\"${x.substringAfter(':')}\",${x.substringBefore(':')}\nhttps://tv/${x.hashCode()}.m3u8" }
            else if (url.endsWith("/manifest.json") && "n.b" !in url) """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
            else if (url == "https://n.b/manifest.json") """{"name":"Nuvio one","version":"2","scrapers":[{"id":"a","name":"AllAnime","filename":"a.js","supportedTypes":["tv"],"contentLanguage":["en"]},{"id":"b","name":"UHDMovies","filename":"b.js"},{"id":"c","name":"Off one","filename":"c.js","enabled":false}]}"""
            else if ("/meta/movie/tt1" in url) """{"meta":{"name":"A film","moviedb_id":27205}}"""
            else if ("suggestion/x/" in url) """{"d":[{"id":"tt1","l":"Teach You a Lesson","y":2026,"qid":"tvSeries"},{"id":"tt2","l":"Teachers","y":2016,"qid":"tvSeries"},{"id":"tt3","l":"Teacher's Pet","y":1958,"qid":"movie"}]}"""
            else if ("/catalog/" in url) """{"metas":[{"id":"tt1","type":"movie","name":"A film"}]}"""
            else if ("aniskip" in url) """{"results":[{"interval":{"startTime":10,"endTime":100},"skipType":"op"},{"interval":{"startTime":1290,"endTime":1428},"skipType":"ed"}]}""" else "{}"
        override suspend fun engine(request: String): String = when {
            "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"VidPlay 1080p","url":"u","quality":1080,"type":"M3U8"},{"name":"VidPlay 720p","url":"v","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
            "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"},{"name":"c","season":1,"episode":3,"data":"3"}],"syncIds":{"mal":"21"}}}"""
            "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
            else -> """{"id":1,"result":{}}"""
        }
        override suspend fun download(url: String, name: String) = "p"
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}
        @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean) = player
        @Composable override fun Video(player: Player, modifier: Modifier) { Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38))))) }
    }
    /** One that has pictures of other moments, as mpv's does: a made one, for whichever is asked. */
    private class Previewed(at: Long, val still: Still = Still(at)) : Player by still, Previews {
        override var previewMs by mutableLongStateOf(-1L)
        override val previewPicture = org.jetbrains.skia.Surface.makeRasterN32Premul(320, 180).run { canvas.clear(0xFF6B3850.toInt()); canvas.drawCircle(220f, 80f, 50f, org.jetbrains.skia.Paint().apply { color = 0xFFF2BE3E.toInt() }); makeImageSnapshot().toComposeImageBitmap() }
        override val previewExact = true
        override fun preview(ms: Long) { previewMs = ms }
    }
    /** The player the next [look] has, where not a still one. */
    private var next: Player? = null
    /** The size of the next [look]. */
    private var area = 960.dp to 540.dp
    private fun ComposeUiTest.look(name: String, at: Long, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), next ?: Still(at), !phone), scope); val nav = Nav(); next = null; val area = area; this@LooksTest.area = 960.dp to 540.dp; phone = false
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); runCatching { store.details(t) } }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(area.first, area.second).background(Ink.base)) { content(store, nav) } } }
        waitForIdle(); more(store, nav); waitForIdle()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes; File(dir, "$name.png").writeBytes(png) }
    }
    private val t = Title("One Piece", "t", "P/S", type = "Anime", year = 1999)
    private val eps = (1..3).map { Episode(listOf("I'm Luffy!", "Pirate Hunter", "Morgan")[it - 1], 1, it, "$it", null, null, null) }

    @Test fun intro() = runComposeUiTest { mainClock.autoAdvance = true; look("player-intro", 40_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Skip intro").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** Paused a while, untouched: what is playing over the picture, in place of the controls. */
    @Test fun resting() = runComposeUiTest { mainClock.autoAdvance = true; next = Still(300_000).also { it.playing = false }; look("player-resting", 300_000, { _, _ ->
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Pirate Hunter").assertExists(); onNodeWithText("S1 E2").assertExists()
        if (System.getenv("LOOKS") != null) repeat(10) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps.map { it.copy(plot = "Luffy meets Zoro, a swordsman the navy has tied up in its yard, and asks him to join his crew. Captain Morgan's son has other plans.") }, 1, 0) }, nav) } }
    /** The mouse over the line of time: a picture of that moment above it, and its time. */
    @Test fun preview() = runComposeUiTest { mainClock.autoAdvance = true; val p = Previewed(600_000); next = p; look("player-preview", 600_000, { _, _ ->
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty() }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height - 200f)); for (y in (height - 200)..(height - 40) step 4) moveTo(androidx.compose.ui.geometry.Offset(width * .3f, y.toFloat())) }
        waitUntil(timeoutMillis = 4000) { p.previewMs >= 0 }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height * 463f / 540)) }
        waitUntil(timeoutMillis = 4000) { abs(p.previewMs - 1_430_000 * .3) < 60_000 }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    @Test fun credits() = runComposeUiTest { look("player-credits", 1_300_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    @Test fun liveTv() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertEquals(counted(6, "channel"), s.live.add("https://tv/list.m3u")); s.live.load(); repeat(20) { if (!s.live.loading) return@repeat; Thread.sleep(50) } }; waitForIdle(); assertEquals(2, onAllNodesWithText(tr("Live TV")).fetchSemanticsNodes().size) }) { _, nav ->
            Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** Held, the row is arranged: dragged and moved along, then kept in that order. */
    @Test fun liveArrange() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-arrange", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            // Watched, a channel stays out of Keep watching.
            runOnIdle { val t = s.live.row()[0].title; val e = Episode(t.name, null, null, t.url, null, null, null); s.opened(t, e); s.watched(t, e, 60_000, 120_000); assertTrue(s.keepWatching().none { it.title.key == t.key }); assertTrue(s.saved.history.none { it.title.key == t.key }) }
            onNodeWithText(before[0]).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-held.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            // The second is dragged straight away, without holding it: two places along.
            onNodeWithText(before[1]).performTouchInput { down(androidx.compose.ui.geometry.Offset(centerX, -60f)); moveBy(androidx.compose.ui.geometry.Offset(30f, 0f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(26f, 0f)) }; up() }; waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-arranging.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertDoesNotExist()
            val after = s.prefs.livePinned.map { k -> s.live.channels.first { it.title.key == k }.title.name }
            assertEquals(before.size, after.size); assertNotEquals(before, after); assertEquals(before[0], after[0]); assertTrue(after.indexOf(before[1]) >= 2, after.toString())
        }) { _, nav -> Column { LiveRow(nav, 20.dp) } }
    }
    /** Held at the end of the row, the one dragged goes along to the places out of view. */
    @Test fun liveDragsAlong() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-along", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            onNodeWithText(before[0]).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(before[0]).performTouchInput {
                down(androidx.compose.ui.geometry.Offset(centerX, -60f))
                // To the right edge, and held there while the row goes along.
                repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(25f, 0f)) }
                repeat(90) { moveBy(androidx.compose.ui.geometry.Offset(0.01f, 0f), 32) }
                up()
            }
            waitForIdle()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            val after = s.prefs.livePinned.map { k -> s.live.channels.first { it.title.key == k }.title.name }
            assertEquals(before[0], after.last(), after.toString())
        }) { _, nav -> Column { LiveRow(nav, 20.dp) } }
    }
    @Test fun settings() = runComposeUiTest { look("settings", 0) { _, nav -> SettingsScreen(nav) } }
    /** The groups of lines on a phone, dark and light. */
    @Test fun settingsPhone() { for (room in listOf(Room.Ink, Room.Light)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = room))
        look("settings-phone-${room.name}", 0) { _, nav -> SettingsScreen(nav) }
    }; Ink.use(Prefs()) }
    @Test fun subtitleServices() = runComposeUiTest { look("services", 0, { _, _ -> onNodeWithText("OpenSubtitles").performClick(); waitForIdle(); onNodeWithText("Save and check").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) } }
    @Test fun trackersPage() = runComposeUiTest { look("trackers", 0, { _, _ -> onNodeWithText("Trakt").performClick(); repeat(6) { Thread.sleep(50); waitForIdle() } }) { _, nav -> TrackersPage(nav) } }
    @Test fun trackersOn() = runComposeUiTest { look("trackers-on", 0, { s, _ -> runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load(); s.trackers.choose(Tracker.Trakt, Kindof.Anime).join() }; waitForIdle() }) { _, nav -> TrackersPage(nav) } }
    @Test fun syncPages() {
        runComposeUiTest { look("sync-off", 0) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-pin", 0, { _, _ -> onNodeWithText("Show a PIN").performClick(); waitForIdle(); Thread.sleep(200); waitForIdle() }) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-on", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> SyncPage(nav) } }
    }
    @Test fun about() { runComposeUiTest { look("settings-end", 0, { _, _ -> onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Licences")); waitForIdle() }) { _, nav -> SettingsScreen(nav) } }
        runComposeUiTest { look("developer", 0) { _, nav -> Box(Modifier.fillMaxSize()) { DeveloperPanel(nav) } } }
        runComposeUiTest { look("link", 0) { _, nav -> Box(Modifier.fillMaxSize()) { LinkPanel("Telegram", "https://t.me/csasian") {} } } } }
    @Test fun settingPages() { for (x in Part.entries) runComposeUiTest { look("settings-${x.name}", 0) { _, nav -> SettingPage(x, nav) } } }
    private suspend fun fill(s: Store) { s.addRepo("CSasian").join(); s.addRepo("megarepo").join(); s.addRepo("https://x.y/phisher").join(); for (r in s.saved.repos.take(2)) s.toggleInstall(r.plugins[0], r).join(); s.addAddon("stremio://v3-cinemeta.strem.io/manifest.json").join() }
    @Test fun extensions() = runComposeUiTest { look("extensions", 0, { s, _ -> runBlocking { fill(s) } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions() }, nav) } }
    @Test fun stremio() = runComposeUiTest { look("extensions-stremio", 0, { s, _ -> runBlocking { fill(s) } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.Stremio) }, nav) } }
    @Test fun list() = runComposeUiTest { look("extensions-list", 0, { s, _ -> runBlocking { fill(s) } }) { s, nav -> if (s.saved.repos.isNotEmpty()) ListScreen(remember { Screen.InList(s.saved.repos[0].url) }, nav) } }

    /** cutt.ly turns away a home that asked much: the example still works, and no other code is said not to be. */
    @Test fun busyShortLinks() = runBlocking<Unit> {
        var asked = 0
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by fake { override suspend fun follow(url: String): Pair<String, String> { if ("cutt.ly" in url) { asked++; throw java.io.IOException("HTTP 429") }; return url to """{"name":"L","pluginLists":[]}""" } }, scope); s.start().join()
        assertTrue(s.addRepo("Csasian").await()); assertEquals(1, asked); assertEquals("L", s.saved.repos.single().name)
        val j = s.addRepo("other"); delay(500); assertTrue("busy" in s.notice!!, s.notice); j.cancel()
    }
    @Test fun listsAnExtensionAdds() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join()
        s.addRepo("csasian").join()
        // As a "mega repository" does when it is loaded: several at once, one already here, one twice.
        for (u in listOf("csasian", "megarepo", "https://x.y/phisher", "megarepo")) EngineEvents.onRepository!!.invoke(u)
        withTimeout(10_000) { while (s.saved.repos.size < 3 || "added" !in s.notice.orEmpty()) delay(50) }
        delay(500)
        assertEquals(listOf("https://lists/csasian", "https://lists/megarepo", "https://lists/phisher"), s.saved.repos.map { it.url })
        assertTrue("2 lists" in s.notice!!, s.notice)
    }
    @Test fun addAll() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join()
        s.addRepo("csasian").join(); val r = s.saved.repos.single()
        s.toggleInstall(r.plugins[0], r).join()
        // Those added already and the one marked down (Viki) are left out.
        assertEquals(6, s.toAdd(r, r.plugins).size); assertFalse(s.toAdd(r, r.plugins).any { it.name == "Viki" })
        s.installAll(r, r.plugins).join(); assertNull(s.adding)
        assertEquals(7, s.installedOf(r).size); assertTrue(s.toAdd(r, r.plugins).isEmpty()); assertTrue("6" in s.notice!!, s.notice)
        // A language's only: what is shown.
        s.removeAll(r, r.plugins.filter { it.language == "en" }).join(); assertEquals(4, s.installedOf(r).size)
        s.removeAll(r, r.plugins).join(); assertEquals(0, s.installedOf(r).size)
    }
    @Test fun lists() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        s.addRepo("none").join(); assertTrue(s.saved.repos.isEmpty()); assertTrue("No list by the code" in s.notice!!)
        fill(s)
        assertEquals(listOf("https://lists/csasian", "https://lists/megarepo", "https://lists/phisher"), s.saved.repos.map { it.url })
        s.addRepo("csasian").join(); assertEquals(3, s.saved.repos.size)
        // The same extension from two lists: two of them, each its own.
        val (a, b) = s.saved.repos; assertEquals(2, s.saved.installed.map { it.key }.distinct().size); assertEquals(1, s.installedOf(a).size); assertEquals(1, s.installedOf(b).size)
        assertTrue(s.homeSources.any { it.addon != null }); assertEquals(s.sources.size, s.sources.map { it.id }.distinct().size)
        fake.newest = 2; s.refreshRepos().join(); assertEquals(2, s.updates); s.updateAll(a).join(); assertEquals(1, s.updates)
        s.removeRepo(b, true).join(); assertEquals(1, s.saved.installed.size); s.removeRepo(a, false).join(); assertEquals(1, s.saved.installed.size)
        val film = s.sources.first { it.addon != null }
        val found = s.search(film, "film"); assertNull(found)
    }
    @Test fun playerTabs() { for (x in listOf("Quality", "Sound", "Subtitles", "Skipping")) runComposeUiTest { look("player-tab-$x", 0, { _, _ -> onNodeWithText(x).performClick() }) { _, nav -> PlayerSettings(nav) } } }
    @Test fun choices() = runComposeUiTest { look("player-choice", 0, { _, nav -> onNodeWithText("Left and right move by").performClick(); waitForIdle(); assertEquals(1, nav.sheet!!.chosen) }) { _, nav -> PlayerSettings(nav); nav.sheet?.let { s -> Box(Modifier.fillMaxSize()) { SheetPanel(s, nav, Modifier) } } } }
    private fun many(n: Int, seasons: Int = 1) = Details(t.copy(type = "TvSeries"), "A plot that says what it is about.", null, listOf("Drama"), 45, null, (1..seasons).flatMap { k -> (1..n).map { Episode("第${it}集 ${if (it % 2 == 0) "The one with a name" else "Another name"}", if (seasons > 1) k else null, it, "$k-$it", null, null, null) } }, emptyList())
    @Test fun episodes() = runComposeUiTest { look("episodes", 0, { _, nav -> onNodeWithText("1–30").performScrollTo(); waitForIdle(); onNodeWithText("1–30").performClick(); waitForIdle(); assertEquals(listOf("1–30", "31–60", "61–78"), nav.sheet!!.actions.map { it.first }); nav.sheet!!.actions[1].second(); nav.sheet = null; waitForIdle(); onNodeWithText("31–60").assertExists() }) { _, nav ->
        val sc = remember { Screen.DetailsOf(t).also { it.details = many(78) } }; DetailsScreen(sc, nav) } }
    @Test fun seasons() = runComposeUiTest { look("seasons", 0, { _, nav -> onNodeWithText("Season 1").performScrollTo(); waitForIdle(); onNodeWithText("Season 1").performClick(); waitForIdle(); assertEquals(9, nav.sheet!!.actions.size) }) { _, nav ->
        val sc = remember { Screen.DetailsOf(t).also { it.details = many(12, 9) } }; DetailsScreen(sc, nav); nav.sheet?.let { s -> Box(Modifier.fillMaxSize()) { SheetPanel(s, nav, Modifier) } } } }
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun atTheEpisode() = runComposeUiTest { look("at-episode", 0, { store, nav ->
        runBlocking { store.setWatched(t, many(78).episodes.take(64), true) }; waitForIdle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        mainClock.advanceTimeBy(3000); waitForIdle(); onNode(isFocused()).assert(hasText("65", substring = true))
    }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(78); it.page = 2 } }; if (nav.sheet == null) DetailsScreen(sc, nav) } }
    @Test fun nextRange() = runComposeUiTest { look("next-range", 0, { _, nav ->
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Continue to 31–60")); waitForIdle()
        onNodeWithText("Continue to 31–60").performClick(); mainClock.advanceTimeBy(3000); waitForIdle(); onNodeWithText("31–60").assertExists()
    }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(78) } }; DetailsScreen(sc, nav) } }
    /** A torrent pack's episodes in the player, a season at a time: the first season's, then the second's. */
    @Test fun torrentPack() {
        val files = (1..3).flatMap { k -> (1..(if (k == 3) 6 else 13)).map { e -> TorrentFile("0", "The Show/Season $k/The.Show.S0${k}E${"%02d".format(e)}.1080p.WEB.x265.mkv", 1) } } + TorrentFile("0", "The Show/Extras/Behind the scenes.mkv", 1)
        val pack = torrentEpisodes("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", files)
        val play = Screen.Play(directTitle("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", null), pack, 2, 0)
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, { play.index = it }, {}, {}, {})
        for ((name, tap) in listOf("torrent-pack" to null, "torrent-pack-season-2" to "Season 2")) runComposeUiTest { look(name, 0, { _, _ -> if (tap != null) { onNodeWithText(tap).performClick(); waitForIdle() } }) { store, _ ->
            Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                PlayerPanel(Panel.Episodes, {}, play, Still(0), false, false, null, 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(420.dp)) }
        } }
    }
    /** Episodes with TMDB's pictures: a drama's numbered episodes on its page, and a pack's in the player (pictures fetched only with LOOKS). */
    private val stills = listOf("lzzYcJD84iycMmHNimJCsNmvHNI", "qsf9RRhR3G3YsiE8tPwvvxuyupU", "o8MoUtaLAGvVjCRSwhQQW9V9qDX", "vXOcRm4emzk2G1fz4mxp9tVNr3i", "ev5PLgm0GYT0oBZ6q0yM8yHYcEN").map { "https://image.tmdb.org/t/p/w300/$it.jpg" }
    private fun ComposeUiTest.pictures() { if (System.getenv("LOOKS") != null) repeat(50) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() } }
    @Test fun episodePictures() = runComposeUiTest {
        val d = many(16).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        val looks = Store.Looks(1, (1..16).associate { (1 to it) to EpisodeLook(if (it % 3 == 0) "A name of its own" else null, stills[it % stills.size].takeIf { _ -> it != 4 }, "What happens in it.") })
        look("episode-pictures", 0, { store, _ -> pictures(); onNodeWithText("A name of its own", substring = true).assertExists() }) { store, nav ->
            val sc = remember { store.putLooks(t, looks); Screen.DetailsOf(t).also { it.details = d } }; DetailsScreen(sc, nav) }
    }
    @Test fun packPictures() {
        val files = (1..2).flatMap { k -> (1..8).map { e -> TorrentFile("0", "The Show/Season $k/The.Show.S0${k}E0$e.1080p.WEB.x265.mkv", 1) } }
        val pack = torrentEpisodes("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", files)
        val play = Screen.Play(directTitle("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", null), pack, 1, 0)
        val names = listOf("Pilot", "Red Hair and Silver Tape", "Red Tide", "Ladies in Red", "Redwood", null, "Red Brick and Ivy", "Red Handed")
        val looks = Store.Looks(1, (1..2).flatMap { k -> (1..8).map { (k to it) to EpisodeLook(names[it - 1], stills[it % stills.size], null) } }.toMap())
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, { play.index = it }, {}, {}, {})
        runComposeUiTest { look("pack-pictures", 0, { _, _ -> pictures(); onNodeWithText("Red Tide").assertExists() }) { store, _ ->
            remember { store.putLooks(play.title, looks) }
            Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                PlayerPanel(Panel.Episodes, {}, play, Still(0), false, false, null, 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(440.dp)) }
        } }
    }
    @Test fun aLook() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        s.opened(t, eps[0]); assertEquals(1, s.keepWatching().size); assertEquals(0, s.progress(t)!!.positionMs)
        s.watched(t, eps[0], 1500, 1_430_000); assertEquals(1500, s.progress(t)!!.positionMs)
        // Looking in again keeps the place; another title comes first; another episode starts at its beginning.
        s.watched(t, eps[0], 600_000, 1_430_000); s.opened(t.copy(url = "other"), eps[0]); s.opened(t, eps[0])
        assertEquals(600_000, s.progress(t)!!.positionMs); assertEquals(listOf("t", "other"), s.keepWatching().map { it.title.url })
        s.opened(t, eps[1]); assertEquals(2, s.progress(t)!!.number); assertEquals(0, s.progress(t)!!.positionMs); assertEquals(2, s.keepWatching().size)
        s.setPrefs { it.copy(history = false) }; s.opened(t.copy(url = "third"), eps[0]); assertEquals(2, s.keepWatching().size)
    }
    private fun playing(loads: Boolean): Int { var n = -1; runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(40_000, loads)), scope); val nav = Nav()
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join() }
        var on by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp)) { if (on) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } } }
        mainClock.autoAdvance = false; mainClock.advanceTimeBy(3000); on = false; mainClock.advanceTimeBy(500); n = store.keepWatching().size
    }; return n }
    @Test fun onlyWhatLoaded() { assertEquals(1, playing(true)); assertEquals(0, playing(false)) }
    @Test fun early() = runBlocking<Unit> {
        var asked = 0
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real { override suspend fun engine(request: String): String { if ("loadLinks" in request) asked++; return real.engine(request) } }, scope); s.start().join()
        s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        s.prepare(t, "1"); s.prepare(t, "1"); assertEquals(2, s.streams(t, "1").links.size); assertEquals(1, asked)
        // Once: tried again is asked again.
        s.streams(t, "1"); assertEquals(2, asked); s.prepare(t, "2"); withTimeout(5000) { while (asked < 3) delay(5) }; s.streams(t, "3"); assertEquals(4, asked)
        s.setPrefs { it.copy(early = false) }; s.prepare(t, "4"); assertEquals(4, asked)
    }
    @Test fun colours() { for (r in Room.entries) runComposeUiTest { look("room-${r.name}", 0, { s, _ -> s.setPrefs { it.copy(room = r, accent = Accent.entries[r.ordinal % Accent.entries.size]) } }) { s, nav -> remember(s.prefs) { Ink.use(s.prefs) }; Box(Modifier.fillMaxSize().background(Ink.base)) { SettingsScreen(nav) } } }; Ink.use(Prefs()) }
    @Test fun profiles() = runBlocking<Unit> {
        val files = HashMap<String, String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        fun kept() = object : Platform by real { override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }
        suspend fun settle(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        val s = Store(kept(), scope); s.start().join()
        assertTrue(s.entered); assertEquals(listOf(MAIN), s.profiles.map { it.id }); assertEquals("Me", s.profile.label); assertEquals(ROBOT, s.profile.avatar)
        s.opened(t, eps[0]); s.toggleSaved(t); s.searched("luffy"); s.setPrefs { it.copy(room = Room.Plum, size = 130) }
        s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true)
        val ann = s.profiles[1]; assertTrue(ann.opens("1234")); assertFalse(ann.opens("4321")); assertEquals(Room.Plum, s.prefs.room)
        // The same as SkyStream Dev writes, so a PIN set there opens it here.
        assertEquals(64, ann.pin!!.length); assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc"))
        s.enter(ann.id); settle { s.profile.id == ann.id }
        // Nothing of the first one's, but the colours of its own; the rest of the settings are the device's.
        assertTrue(s.saved.history.isEmpty() && s.saved.library.isEmpty() && s.saved.searches.isEmpty()); assertEquals(Room.Pink to Accent.Pink, s.prefs.room to s.prefs.accent); assertEquals(130, s.prefs.size)
        s.opened(t.copy(url = "hers"), eps[1]); s.setPrefs { it.copy(room = Room.Navy) }
        s.enter(MAIN); settle { s.profile.id == MAIN }
        assertEquals(listOf("t"), s.saved.history.map { it.title.url }); assertEquals(listOf("luffy"), s.saved.searches); assertEquals(Room.Plum, s.prefs.room); assertEquals(Room.Navy, s.lookOf(s.profiles[1]).first)
        delay(200)
        // Started again: asked who is watching, and her own things are where she left them.
        val b = Store(kept(), scope); b.start().join(); assertFalse(b.entered); b.enter(ann.id); settle { b.entered }
        assertEquals(listOf("hers"), b.saved.history.map { it.title.url }); assertEquals(Room.Navy, b.prefs.room)
        b.askAtStart(false); delay(200)
        // Not asked, but for the PIN of the one in use.
        val c = Store(kept(), scope); c.start().join(); assertTrue(c.asked); assertFalse(c.entered); c.enter(ann.id); assertTrue(c.entered)
        c.saveProfile(c.profile, "Ann", 5, Room.Navy, Accent.Pink, null, false); assertFalse(c.profile.locked)
        c.removeProfile(ann.id); settle { c.profiles.size == 1 }; assertEquals(MAIN, c.profile.id); assertEquals(listOf("t"), c.saved.history.map { it.title.url }); assertEquals(Room.Plum, c.prefs.room); delay(100); assertEquals("", files[shelfFile(ann.id)])
        c.removeProfile(MAIN); assertEquals(1, c.profiles.size)
        assertEquals(64, pictureOrder.toSet().size); for (n in 0 until PICTURES) assertTrue(com.streamlah.res.Res.readBytes(pictureFile(n)).size > 1000)
    }
    @Test fun ownExtensions() = runBlocking<Unit> {
        val files = HashMap<String, String>(); val gone = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        fun kept() = object : Platform by real {
            override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun download(url: String, name: String) = name; override suspend fun delete(path: String) { gone += path }
        }
        suspend fun settle(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        // A turn still finishing takes no other: asked again until it does.
        suspend fun to(id: String) = settle { s0.enter(id); s0.profile.id == id }
        fun has() = s0.saved.installed.map { it.info.internalName }
        s0 = Store(kept(), scope); val s = s0; s.start().join()
        val r = Repo("r", "R"); s.toggleInstall(PluginInfo("P", "P", "u"), r).join()
        s.saveProfile(null, "Kids", 14, Room.Light, Accent.Orange, null, false, kits = Kits.Fresh)
        settle { s.profiles.size == 2 }; val kids = s.profiles[1]; assertTrue(kids.ownExtensions)
        s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "abcd1", true, password = true, kits = Kits.Copy)
        settle { s.profiles.size == 3 }; val ann = s.profiles[2]
        assertTrue(ann.password && ann.opens("abcd1") && !ann.opens("1234")); assertTrue(form(ann).toString().contains("\"password\":true"))
        s.saveProfile(null, "Dad", 9, Room.Ink, Accent.Blue, null, false); val dad = s.profiles[3]; assertFalse(dad.ownExtensions)
        // The fresh one starts with none, and what it adds is its own.
        to(kids.id); assertEquals(emptyList(), has())
        s.toggleInstall(PluginInfo("Q", "Q", "u"), r).join(); assertEquals(listOf("Q"), has())
        // One who shares has the first one's.
        to(dad.id); assertEquals(listOf("P"), has())
        to(ann.id); assertEquals(listOf("P"), has())
        // Her copy goes, but its file stays: the others still have it.
        s.forgetExtension(s.saved.installed[0]).join(); assertEquals(emptyList(), has()); assertEquals(emptyList(), gone)
        to(MAIN); assertEquals(listOf("P"), has())
        // Kids gone: so is what only it had.
        s.removeProfile(kids.id); settle { s.profiles.size == 3 }; settle { gone.isNotEmpty() }; assertTrue(gone.single().startsWith("Q")); assertEquals("", files[kitFile(kids)])
        // Ann takes the shared ones again, from where she is.
        to(ann.id); assertEquals(emptyList(), has())
        s.saveProfile(s.profile, "Ann", 5, Room.Pink, Accent.Pink, null, true, kits = Kits.Shared); settle { !s.profile.ownExtensions && has() == listOf("P") }
        assertTrue(s.profile.password && s.profile.opens("abcd1"))
        // A new start finds each where it was.
        delay(200); val b = Store(kept(), scope); b.start().join(); assertEquals(listOf("P"), b.saved.installed.map { it.info.internalName })
    }
    private lateinit var s0: Store
    private fun family(s: Store) { s.saveProfile(s.profile, "Sam", 20, Room.Ink, Accent.Lime, null, false); s.saveProfile(null, "Ann", 30, Room.Pink, Accent.Pink, "1234", true); s.saveProfile(null, "Kids", 45, Room.Navy, Accent.Orange, null, false) }
    @Test fun profilePages() {
        fun ComposeUiTest.wait() { repeat(12) { Thread.sleep(60); waitForIdle() } }
        runComposeUiTest { look("profiles", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) } }
        runComposeUiTest { look("profiles-pin", 0, { s, _ -> family(s); wait(); onNodeWithText("Ann").assertExists(); onAllNodes(hasClickAction())[1].performClick(); wait(); onNodeWithText("1").performClick(); onNodeWithText("2").performClick(); wait() }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        runComposeUiTest { look("profile-edit", 0, { s, _ -> family(s); wait() }) { s, nav -> if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) } }
        runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); look("profiles-pink", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { look("profiles-whole", 0, { s, _ -> family(s); wait() }) { s, _ -> App(s) } }
    }
    private fun ComposeUiTest.party(name: String, host: Boolean, media: Boolean, at: Long = 60_000, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) = look(name, at, { s, nav ->
        s.party.enter("ABCD2345", "Sam", 20)
        val fake = s.platform as Fake; val now = System.currentTimeMillis()
        val m = if (media) ""","media":${s.partyMedia(t.copy(source = s.sources[0].id), Episode("Pilot", 1, 2, "2", null, null, null), false)!!.json()}""" else ""
        fake.hear("""{"t":"room","you":"a","host":"${if (host) "a" else "b"}","everyone":false,"hostIdle":false,"m":1,"playing":true,"pos":60,"at":$now,"waiting":${if (media) "[\"c\"]" else "[]"},"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true},{"id":"c","name":"Lee","avatar":45,"ready":false,"watching":true,"slow":true}]$m}""")
        fake.hear("""{"t":"chats","list":[{"n":1,"from":"b","name":"Ann","avatar":30,"x":"Ready when you are","at":$now},{"n":2,"from":"a","name":"Sam","avatar":20,"x":"Popcorn first, one minute","at":$now}]}""")
        repeat(4) { Thread.sleep(60); waitForIdle() }
        more(s, nav)
    }, content)
    /** What isn't in the languages yet stands out: only names may be without their marks. */
    @Test fun unsaid() {
        Lang.words = spoken.associateWith { "«$it»" }
        try {
            val all = TreeSetOf()
            fun ComposeUiTest.gather() { onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) } }
            val parts = Part.entries; val kinds = Kind.entries
            for (c in 0 until 11 + parts.size + kinds.size) runComposeUiTest { look("unsaid", 0, { _, _ -> gather() }) { s, n ->
                when {
                    c == 0 -> SettingsScreen(n); c == 1 -> PlayerSettings(n); c == 2 -> SyncPage(n); c == 3 -> TrackersPage(n); c == 4 -> App(s); c == 5 -> ProfilesScreen(n); c == 6 -> EditProfile(null, n)
                    c == 7 -> ExploreScreen(n); c == 8 -> LibraryScreen(n); c == 9 -> SearchScreen(n); c == 10 -> SourcePicker(n)
                    c < 11 + parts.size -> SettingPage(parts[c - 11], n)
                    else -> ExtensionsScreen(remember { Screen.Extensions(kinds[c - 11 - parts.size]) }, n)
                }
            } }
            val names = "1x AniList Apache-2.0 C L LNReader smbj Cinemeta CloudStream Emby FFmpeg Jellyfin Plex WebDAV Subsonic Audius LRCLIB MusicBrainz GPL-3.0 LGPL-2.1 MPL-2.0 TorrServer anacrolix/torrent mpv LGPL OpenJDK libffi MIT AGPL-3.0 Media3 MyAnimeList NewPipeExtractor NextLib Nuvio OpenSubtitles P S Simkl SkyStream Stremio SubDL SubSource TMDB Trakt".split(" ") + listOf("Bouncy Castle", "cheerio, htmlparser2, dayjs, noble-ciphers", "edge-tts (its Read aloud stamp, ported)", "LGPL-3.0", "Anime titles and pictures", "Compose and Compose Multiplatform", "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools", "SkyStream's CloudStream engine, by Akash", "This product uses the TMDB API but is not endorsed or certified by TMDB")
            assertEquals(emptySet(), all - names.toSet(), "Not in the languages: put these in tr()")
        } finally { Lang.words = emptyMap() }
    }
    private fun TreeSetOf() = java.util.TreeSet<String>()
    @Test fun parties() {
        val drawer: (PartyView) -> @Composable (Store, Nav) -> Unit = { v -> { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyDrawer(nav, v) } } }
        runComposeUiTest { look("party-start", 0, content = drawer(PartyView.Room)) }
        runComposeUiTest { party("party-host", true, false, content = drawer(PartyView.Room)) }
        runComposeUiTest { party("party-guest", false, true, content = drawer(PartyView.Room)) }
        runComposeUiTest { party("party-chat", true, true, content = drawer(PartyView.Chat)) }
        runComposeUiTest { party("party-over", false, true, more = { s, _ -> mainClock.autoAdvance = false; val f = s.platform as Fake; f.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"x":"That twist!","at":1}"""); f.hear("""{"t":"chat","n":4,"from":"a","name":"Sam","avatar":20,"x":"Knew it","at":1}"""); f.hear("""{"t":"react","from":"c","e":"${reactions[0]}"}"""); mainClock.advanceTimeBy(1600) }) { s, _ -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyOverlay() } } }
        runComposeUiTest { party("party-lobby", false, false) { s, _ -> App(s) } }
    }
    @Test fun updates() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join(); fill(s)
        val v = s.saved.installed[0].info.version; fake.newest = v + 1
        // At every start, not again meanwhile; and in a list as it is opened.
        s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version); assertTrue("pdated" in s.notice!!)
        fake.newest = v + 2; s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version)
        s.look(s.saved.repos[0]); assertEquals(v + 2, s.saved.installed[0].info.version); assertEquals(v + 1, s.saved.installed[1].info.version)
        s.setPrefs { it.copy(autoUpdate = false) }; s.look(s.saved.repos[1]); assertEquals(v + 1, s.saved.installed[1].info.version); assertEquals(1, s.updates)
    }
    @Test fun reset() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join(); fill(s)
        s.opened(t, eps[0]); s.toggleSaved(t); s.setPrefs { it.copy(room = Room.Plum) }
        s.reset(true).join(); assertTrue(s.saved.history.isEmpty() && s.saved.library.isEmpty()); assertEquals(Prefs(), s.prefs); assertEquals(3, s.saved.repos.size); assertEquals(2, s.saved.installed.size); assertEquals(1, s.saved.addons.size)
        s.reset(false).join(); assertEquals(Saved(), s.saved.copy(currentSource = null))
    }
    @Test fun tags() = runComposeUiTest { look("tags", 0) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { PosterCard(t.copy(quality = "HD", dub = listOf("Dubbed", "Subbed")), 112.dp) {}; PosterCard(t.copy(quality = "FourK"), 112.dp) {}; PosterCard(t.copy(quality = "CamRip"), 112.dp) {}; PosterCard(t.copy(quality = "BlueRay", dub = listOf("Subbed")), 112.dp) {}; PosterCard(t, 112.dp) {} } } }
    /** Streams to pick from, grouped by height, the bigger first: each name whole, however long, its size beside the others' and what it is picked out. */
    @Test fun streamSheet() {
        val names = listOf(
            "🐧 PenguPlay ❄️ 4K • 2Peckle 🍿 The Odyssey (2026) 🎞️ 4K • HLS • BluRay • HEVC • HDR • ~8.2 GB • 🇬🇧 English",
            "🐧 PenguPlay ❄️ 4K • 4KHDHub · R2 🍿 The Odyssey (2026) 🎞️ 4K • MKV • REMUX • HDR10+ • DV • 💾 68.4 GiB",
            "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 👤 120 💾 2,1 GB",
            "Server 2",
        )
        assertEquals(StreamFace("PenguPlay", "8.2 GB", listOf("4K", "HDR", "HEVC", "HLS", "BluRay"), listOf("2Peckle", "The Odyssey (2026)", "English"), 2160), streamFace(names[0]))
        assertEquals(StreamFace("PenguPlay", "68.4 GB", listOf("4K", "DV", "HDR10+", "MKV", "REMUX"), listOf("4KHDHub", "R2", "The Odyssey (2026)"), 2160), streamFace(names[1]))
        assertEquals(StreamFace("Torrentio", "2.1 GB", listOf("1080p", "H.264"), listOf("The.Odyssey.2026.1080p.WEB-DL.x264", "👤 120"), 1080), streamFace(names[2]))
        assertEquals(StreamFace("Server 2", null, emptyList(), emptyList()), streamFace(names[3]))
        for (room in listOf(Room.Ink, Room.Light)) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = room))
            look("stream-sheet${if (room.light) "-light" else ""}", 0) { _, nav -> val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
            onNodeWithText("68.4 GB").assertExists(); onNodeWithText("4KHDHub  ·  R2  ·  The Odyssey (2026)").assertExists(); onNodeWithText("Quality not given").assertExists(); onNodeWithText("2 streams").assertExists()
        }
        // A television: no dots on its rows, the remote holds OK for them.
        runComposeUiTest {
            Ink.use(Prefs())
            look("stream-sheet-tv", 0) { _, nav -> val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
            onNodeWithText("68.4 GB").assertExists(); onNodeWithText("Hold OK on a stream to copy its link, play it in another app or see its details").assertExists()
        }
        // Tamil's long words and Chinese, on a phone.
        // The store starts in English: the language is set after it.
        try { for (code in listOf("ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = Room.Light))
            look("stream-sheet-$code", 0, { _, _ -> runBlocking { Lang.use(code) }; waitForIdle(); assertNotEquals("Quality not given", tr("Quality not given")); onNodeWithText(tr("Quality not given")).assertExists() }) { _, nav ->
                val actions = remember { names.map { it to {} } }; Box(Modifier.fillMaxSize()) { SheetPanel(Sheet(tr("Which stream?"), null, actions, streams = true), nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A stream held, or its dots pressed: its own actions in the list's place, then all it is; Tamil's and Chinese too. */
    @Test fun streamHeld() {
        val names = listOf("PenguPlay 4K HDR10+ DV REMUX MKV | 4KHDHub | R2 | The Odyssey (2026) 💾 68.4 GB", "Server 2")
        fun of(i: Int) = Stream(names[i], "https://cdn.example.com/v/very/long/path/The.Odyssey.2026.2160p.REMUX.mkv?token=abcdef0123456789", 2160, "VIDEO", mapOf("Referer" to "https://example.com/", "User-Agent" to "Mozilla/5.0"), false)
        // A television's too: no dots there, holding OK opens them.
        try { for (code in listOf("en", "ta", "zh", "tv")) for (details in listOf(false, true)) runComposeUiTest {
            val tv = code == "tv"
            if (!tv) { area = 390.dp to 800.dp; phone = true }
            Ink.use(Prefs(room = if (tv) Room.Ink else Room.Light))
            look("stream-held-$code${if (details) "-details" else ""}", 0, { _, _ ->
                runBlocking { Lang.use(if (tv) "en" else code) }; waitForIdle()
                onNodeWithText("Server 2").performTouchInput { longClick() }; waitForIdle()
                onNodeWithText(tr("Copy the link")).assertExists(); onNodeWithText(tr("Details")).assertExists()
                if (details) { onNodeWithText(tr("Details")).performClick(); waitForIdle(); onNodeWithText("User-Agent: Mozilla/5.0", substring = true).assertExists(); onNodeWithText(tr("Headers")).assertExists() }
            }) { _, nav ->
                val actions = remember { names.map { it to {} } }
                val sheet = remember { Sheet(tr("Which stream?"), null, actions, streams = true, held = { i -> Held(of(i), listOf(tr("Copy the link") to {}, tr("Copy the name") to {}, tr("Play in another app") to {}, tr("Download in another app") to {})) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A phone's tabs in each way, on Dark and on Glass; Adaptive once more after the page went down. */
    @Test fun docks() { for (d in Dock.entries) for (glass in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-${d.name}${if (glass) "-glass" else ""}", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = d, room = if (glass) Room.Glass else Room.Ink) }; waitForIdle()
            // To Settings, the last tab: a long page that goes under the tabs.
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset((if (d == Dock.Expanded) 335 else 299).dp.toPx(), 725.dp.toPx())) }; waitForIdle()
            onRoot().performTouchInput { swipeUp(bottom * .8f, bottom * .45f) }; waitForIdle()
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /** Adaptive under a mouse's wheel: small going down, whole going up. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun dockWheel() { for (back in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-wheel${if (back) "-back" else ""}", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Adaptive, room = Room.Glass) }; waitForIdle()
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(299.dp.toPx(), 725.dp.toPx())) }; waitForIdle()
            onRoot().performMouseInput { moveTo(center); scroll(3f) }; waitForIdle()
            if (back) { onRoot().performMouseInput { scroll(-1f) }; waitForIdle() }
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /** A profile's lock and extensions, on a phone, in a long language and a short one. */
    @Test fun profileWords() { for (code in listOf("en", "ta", "zh")) for (new in listOf(true, false)) runComposeUiTest {
        area = 390.dp to 760.dp; phone = true
        look("profile-${if (new) "new" else "edit"}-$code", 0, { s, _ -> family(s); runBlocking { Lang.use(code) }; repeat(12) { Thread.sleep(60); waitForIdle() }; onRoot().performMouseInput { moveTo(center); scroll(12f) }; repeat(4) { Thread.sleep(60); waitForIdle() } }) { s, nav -> if (new) EditProfile(null, nav) else if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) }
    }; runBlocking { Lang.use("en") } }
    /** Names on the tabs in a long language and a short one. */
    @Test fun dockWords() { for (code in listOf("ta", "zh")) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-Expanded-$code", 0, { s, _ -> runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle() }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    @Test fun names() { for (n in Names.entries) runComposeUiTest { look("names-${n.name}", 0, { s, _ -> s.setPrefs { it.copy(names = n) } }) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { for (x in listOf("One Piece", "The long name of a show that runs to two lines")) PosterCard(t.copy(name = x), 112.dp) {} } } } }
    @Test fun archives() = runBlocking<Unit> {
        val dir = java.nio.file.Files.createTempDirectory("sl").toFile(); val real = DesktopPlatform(dir, dir, scope)
        val zip = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> for (n in listOf("S.S01E01.srt", "S.S01E02.ass")) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(n.encodeToByteArray()); z.closeEntry() } } }.toByteArray()
        val asked = ArrayList<String>()
        val s = SubtitleServices(object : Platform by real { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += "$url $headers $body"; return if ("download" in url && "opensub" in url) Answer(200, """{"link":"https://dl/x.srt"}""".encodeToByteArray()) else Answer(200, zip) } }) { Keys("k", "", "", "d", "s") }
        val a = s.fetch(Subtitle("English", "subdl:https://dl.subdl.com/subtitle/c.zip"), 1, 2); assertEquals("ass", a.kind); assertEquals("S.S01E02.ass", File(java.net.URI(a.url)).readText())
        val b = s.fetch(Subtitle("English", "subsource:5"), 1, 1); assertEquals("S.S01E01.srt", File(java.net.URI(b.url)).readText()); assertTrue("X-API-Key=s" in asked.last())
        assertEquals("https://dl/x.srt", s.fetch(Subtitle("English", "os:77"), 1, 1).url); assertTrue("\"file_id\":77" in asked.last())
        assertFailsWith<EngineError> { s.fetch(Subtitle("English", "subsource:5"), 1, 9) }
        assertEquals("u", s.fetch(Subtitle("English", "u"), 1, 1).url)
    }
    @Test fun light() { for ((n, r) in listOf("light" to Room.Light, "pink" to Room.Pink)) for (what in listOf("title", "settings", "cards")) runComposeUiTest {
        Ink.use(Prefs(room = r, accent = if (r == Room.Pink) Accent.Pink else Accent.Lime))
        look("$n-$what", 0) { s, nav -> when (what) { "title" -> DetailsScreen(remember { Screen.DetailsOf(t).also { it.details = many(78) } }, nav); "settings" -> PlayerSettings(nav); else -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CategoryTile("Movies", 0) {}; CategoryTile("电视剧", 1) {}; Chip("All", true) {}; Chip("Korean", false) {}; Button("Watch", Icons.play, Look.Primary) {}; Button("My list", Icons.plus) {} }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { PosterCard(t, 112.dp) {}; WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, null, 3, null), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 0, 0, 0, null, 4, null, newEpisode = true), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 9, 10, 0, null, 4, null, caughtUp = true), 206.dp, 0, Modifier, {}, {}) {} } } } } }
        Ink.use(Prefs()) }
    @Test fun themes() { assertEquals(Room.Ink, Room.System.resolved(true)); assertEquals(Room.Light, Room.System.resolved(false)); Ink.use(Prefs(room = Room.Pink), night = true); assertFalse(Ink.light); Ink.use(Prefs(room = Room.Pink)); assertTrue(Ink.light); Ink.use(Prefs()) }
    @Test fun nuvioScreens() { runComposeUiTest { look("extensions-nuvio", 0, { s, _ -> runBlocking { fill(s); s.addNuvio("nuvio://n.b").join() } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.Nuvio) }, nav) } }
        runComposeUiTest { look("nuvio-list", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) NuvioScreen(remember { Screen.InNuvio(s.saved.nuvio[0].url) }, nav) } }
        runComposeUiTest { look("nuvio-scraper", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) ScraperScreen(remember { Screen.InScraper(s.saved.nuvio[0].url, "b") }, nav) } } }
    @Test fun nuvioStreams() = runBlocking<Unit> {
        val asked = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real { override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { synchronized(asked) { asked += if (settings != "{}") "$id $settings" else "$id ${Regex("f\\((.*)\\)").find(call)!!.groupValues[1]}" }; return """{"streams":[{"url":"https://h/$id.m3u8","quality":"1080p"}]}""" } }, scope); s.start().join()
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join()
        val film = s.homeSources.first { it.addon != null }
        val got = s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1")
        assertEquals(listOf("https://h/b.m3u8"), got.links.map { it.url }); assertEquals(listOf("b \"27205\", \"movie\", undefined, undefined"), asked)
        val l = s.saved.nuvio[0]; s.turn(l, l.scrapers[2]); asked.clear(); s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1"); assertEquals(setOf("b", "c"), asked.map { it.take(1) }.toSet())
        s.turnAll(s.saved.nuvio[0], false); assertFailsWith<EngineError> { s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1") }
        s.turnAll(s.saved.nuvio[0], true); assertTrue(s.saved.nuvio[0].scrapers.all { s.saved.nuvio[0].on(it) })
        // A scraper's own settings go with it, and stay when the list is refreshed.
        s.turnAll(s.saved.nuvio[0], false); s.turn(s.saved.nuvio[0], s.saved.nuvio[0].scrapers[1]); s.setScraper(s.saved.nuvio[0], s.saved.nuvio[0].scrapers[1], kotlinx.serialization.json.buildJsonObject { put("hd", kotlinx.serialization.json.JsonPrimitive(true)) })
        s.addNuvio("n.b").join(); asked.clear(); s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1"); assertEquals(listOf("b {\"hd\":true}"), asked)
    }
    @Test fun ownFirst() = runBlocking<Unit> {
        val asked = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real {
            override suspend fun engine(request: String): String { if ("loadLinks" !in request) return real.engine(request); val own = "\"backups\":\"later\"" in request; asked += if (own) "own" else "all"
                return if (own) """{"id":1,"result":{"links":[{"name":"O","url":"own","quality":720,"type":"M3U8"}],"subtitles":[],"backups":true}}""" else """{"id":1,"result":{"links":[{"name":"O","url":"own","quality":720,"type":"M3U8"},{"name":"B","url":"other","quality":1080,"type":"M3U8"}],"subtitles":[]}}""" }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { asked += "nuvio"; return """{"streams":[{"url":"https://h/$id.m3u8"}]}""" }
            override suspend fun fetch(url: String) = if ("/stream/" in url) """{"streams":[{"url":"https://h/addon.mp4"}]}""" else if (url == "https://s.b/manifest.json") """{"name":"S","types":["movie"],"resources":["stream"],"idPrefixes":["tt"]}""" else real.fetch(url)
        }, scope); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val a = s.streams(t, "1"); assertTrue(a.more); assertEquals(listOf("own"), asked); assertEquals(listOf("own", "other"), s.others(t, "1").links.map { it.url }); assertEquals(listOf("own", "all"), asked)
        // Add-ons before scrapers, which are asked only when wanted.
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join(); s.addAddon("s.b").join(); asked.clear()
        val film = s.homeSources.first { it.addon != null && "Cinemeta" in it.name }; val m = Title("A film", "movie|tt1", film.id)
        val b = s.streams(m, "movie|tt1"); assertEquals(listOf("https://h/addon.mp4"), b.links.map { it.url }); assertTrue(b.more); assertTrue(asked.isEmpty())
        assertEquals(listOf("https://h/b.m3u8"), s.others(m, "movie|tt1").links.map { it.url }); assertEquals(listOf("nuvio"), asked)
    }
    @Test fun inOtherSources() = runBlocking<Unit> {
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val asked = ArrayList<String>()
        val s = Store(object : Platform by real { override suspend fun engine(request: String): String { val who = Regex("\"provider\":\"(\\w+)\"").find(request)?.groupValues?.get(1)
            return when {
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"A","hasMainPage":true,"sections":[],"lang":"en"},{"name":"B","hasMainPage":true,"sections":[],"lang":"en"},{"name":"C","hasMainPage":true,"sections":[],"lang":"zh"}]}}"""
                "\"search\"" in request -> { synchronized(asked) { asked += who!! }; """{"id":1,"result":{"items":[{"name":"One Piece Film","url":"no","type":"Movie"},{"name":"One Piece (1999)","url":"$who-op","type":"Anime","year":${if (who == "C") 2023 else 1999}}]}}""" }
                "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"VidPlay","url":"$who-link","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
                "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"x","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"}]}}"""
                else -> real.engine(request) } } }, scope); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val here = t.copy(source = "P/A")
        val got = s.elsewhere(here, null, eps[1], false); assertEquals(listOf("B-link"), got.links.map { it.url }); assertEquals("B  VidPlay", got.links[0].name); assertEquals(setOf("B", "C"), asked.toSet()); assertNull(s.asking)
        // No such episode there, and not a film.
        assertTrue(s.elsewhere(here, null, eps[1].copy(number = 99), false).links.isEmpty()); assertTrue(s.elsewhere(here, null, eps[1], true).links.isEmpty())
        // Each one's streams are heard as it answers.
        val heard = ArrayList<String>(); s.elsewhere(here, null, eps[1], false) { from, got -> heard += from.name + ":" + got.links.joinToString { it.url } }; assertEquals(listOf("B:B-link"), heard)
    }
    /** A computer's scroll bar: a hairline, wider under the mouse; its thumb dragged moves the list, a click below it goes a page. */
    @Test fun scrollBar() = runComposeUiTest { mainClock.autoAdvance = true; lateinit var list: androidx.compose.foundation.lazy.LazyListState
        look("scrollbar", 0, { _, _ ->
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, 20f)) }; waitForIdle()
            onRoot().performMouseInput { press(); moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .5f)); release() }; waitForIdle()
            val dragged = list.firstVisibleItemIndex; assertTrue(dragged > 20, "dragged to $dragged")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height - 4f)); press(); release() }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            assertTrue(list.firstVisibleItemIndex > dragged, "paged from $dragged to ${list.firstVisibleItemIndex}")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .7f)) }; waitForIdle()
        }) { _, _ -> list = androidx.compose.foundation.lazy.rememberLazyListState(); Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), list) { items(100) { Txt("Row $it", LocalType.current.body, Modifier.padding(16.dp)) } }
            ScrollBar(list)
        } } }
    @Test fun search() { runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); look("search-pink", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { look("search-empty", 0, { s, _ -> runBlocking { fill(s) }; for (x in listOf("庆余年", "Squid Game", "Teach You a Lesson")) s.searched(x) }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { look("search-typed", 0, { s, nav -> runBlocking { fill(s) }; s.searched("teacher of the year"); s.opened(t.copy(name = "Teach Me Tonight"), eps[0]); nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teach You a Lesson").assertExists(); onNodeWithText("Keep watching").assertExists(); onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { look("search-made", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teachers").performClick(); waitForIdle(); assertEquals("Teachers", nav.query.text.toString()); assertEquals("Teachers", s.saved.searches.first()); assertEquals("Teachers", s.finder.query); onNodeWithText("Teacher's Pet").assertDoesNotExist() }) { _, nav -> SearchScreen(nav) } } }
}

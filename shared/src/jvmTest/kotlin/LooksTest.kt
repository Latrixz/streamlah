package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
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
        override suspend fun subtitleFile() = "1\n00:00:01,000 --> 00:00:02,500\nHello\n"
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** The store on one thread, the pages' own, as the apps have it (Dispatchers.Main): for what goes on by itself while a page is used. Once. */
    private var oneThread = false
    /** A phone, where the next [look] is one. */
    private var phone = false
    /** Touched with fingers, where the next [look] is (a phone, not a television). */
    private var touch = false
    private class Fake(val real: Platform, val player: Player, tv: Boolean = true, val many: Int = 0, touch: Boolean = false, val dubbed: Boolean = false, window: Boolean = true, val subs: String = "[]", val others: List<Pair<String, String>>? = null) : Platform by real {
        override val isTv = tv
        /** The person's own videos here: those a test says, never the computer's. */
        var ownVideos: DeviceFiles? by mutableStateOf(null)
        override val deviceFiles get() = ownVideos
        /** An Android's, its other apps there to play in (a test says so). */
        var android = false
        override val androidHost get() = android
        /** The other players this computer has, where not the real computer's. */
        override suspend fun players() = others ?: real.players()
        // A phone's fingers, and no window of a computer.
        override val hasTouch = touch || real.hasTouch; override val hasWindow = window && !touch && real.hasWindow
        // As a television's own: a remote's, not the computer's beneath.
        /** A computer's arrow keys in use. */
        var arrows = false
        override val keyed get() = isTv || arrows
        /** A phone's battery, for the player's time and battery. */
        override val battery: Int? get() = if (hasTouch) 82 else null
        /** Playing out of sight, as an iPhone's floating window does (the app away, drawing nothing). */
        var away = false
        override val playsUnseen get() = away
        /** No pictures kept: the computer's own, grown past 1 MB by other tests, showed its size ("4 MB") among the words of [unsaid]. */
        override suspend fun pictureBytes() = 0L
        /** Each swipe's step at the light and the sound (a step of none only reads where it is). */
        var nudged = 0; var levelNow = .5f
        override fun nudgeBrightness(by: Float): Float { if (by != 0f) nudged++; return levelNow }
        override fun nudgeVolume(by: Float): Float { if (by != 0f) nudged++; return levelNow }
        /** The app's own level on a computer, where a test keeps one. */
        var kept: Float? = null
        override val sound get() = kept?.let { levelNow } ?: real.sound
        /** Manga and Aniyomi run here, for the pages that show them. */
        var hosts = false
        override val reads get() = hosts
        /** This device's date, where not the real one ("2026-12-20"): Snow's season. */
        var day: String? = null
        override fun today() = day ?: real.today()
        /** Only profiles' own pictures are kept: everything else starts anew. */
        private val photos = HashMap<String, String>()
        override suspend fun read(name: String): String? = if (name.startsWith("photo-") || name == SUB_FONT_FILE || name == "islands-tour.txt" || name == "wheel-hint.txt") photos[name] else null
        override suspend fun write(name: String, text: String) { if (name.startsWith("photo-") || name == SUB_FONT_FILE || name == "islands-tour.txt" || name == "wheel-hint.txt") photos[name] = text }
        var newest = 1
        override suspend fun follow(url: String): Pair<String, String> = if (url.startsWith("http://127.0.0.1:")) real.follow(url) else if (url.endsWith("none") || "CSasian" in url) throw java.io.IOException("HTTP 404") else "https://lists/" + url.substringAfterLast('/') to """{"name":"${url.substringAfterLast('/').replaceFirstChar { it.uppercase() }} list","pluginLists":["https://lists/plugins"]}"""
        override val deviceName = "Android TV · Streamlah · Box"
        override suspend fun secret(name: String) = if (signedIn) """{"Trakt":{"token":"a"},"AniList":{"token":"b"}}""" else null
        override suspend fun keepSecret(name: String, text: String?) {}
        var signedIn = false
        /** How long the party server takes to make a room, to see a button at work. */
        var roomsWait = 0L
        /** A server this network's DNS says doesn't exist, which a resolver over https finds; its source's streams are on it. */
        var blockedName: String? = null
        override suspend fun knownHere(host: String) = host != blockedName
        /** Its source's links for what is asked, where not the usual ones (JSON). */
        var linksOf: ((String) -> String?)? = null
        /** Its source's stream is NetMirror's, whose server sends a "404 Not Found" page in place of the playlist. */
        var refusesPage = false
        /** Its source's server says 4K in its name, of a stream of 1080p at most (MultiStream's "Movy - Boise (Multi/4K)"). */
        var claims4k = false
        /** Its links change each time they are asked for, as those that stop working after a while do; and how far on its clock is. */
        var ages = false; var asks = 0; @Volatile var ahead = 0L
        override fun now() = real.now() + ahead
        /** Its source says its age rating (as some CloudStream ones do). */
        var rated = false
        /** …and its IMDb id, whose parents guide IMDb answers: what is in it. */
        var advised = false
        /** …and sends "File Has been Removed." with HTTP 200 instead, as its other server does to a link it doesn't take. */
        var removedFile = false
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        private fun found(url: String): ByteArray {
            val q = kotlin.io.encoding.Base64.UrlSafe.decode(url.substringAfter("dns=").let { it + "=".repeat((4 - it.length % 4) % 4) })
            q[2] = (q[2].toInt() or 0x80).toByte(); q[7] = 1
            return q + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 1, 44, 0, 4, 104, 21, 14, 7)
        }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = if (url.startsWith("http://127.0.0.1:")) real.send(url, headers, body, method) else if (advised && "graphql.imdb.com" in url && body?.contains("parentsGuide") == true) Answer(200, """{"data":{"title":{"parentsGuide":{"categories":[{"category":{"id":"VIOLENCE"},"severity":{"id":"moderateVotes"}},{"category":{"id":"PROFANITY"},"severity":{"id":"mildVotes"}},{"category":{"id":"ALCOHOL"},"severity":{"id":"mildVotes"}},{"category":{"id":"FRIGHTENING"},"severity":{"id":"moderateVotes"}}]}}}}""".encodeToByteArray())
            else if (url.startsWith("https://tv.imgcdn.kim/") && removedFile) Answer(200, "File Has been Removed.".encodeToByteArray()) else if (url.startsWith("https://tv.imgcdn.kim/")) Answer(404, "<!DOCTYPE HTML PUBLIC \"-//IETF//DTD HTML 2.0//EN\">\n<html><head>\n<title>404 Not Found</title>\n</head><body>\n<h1>Not Found</h1>\n</body></html>".encodeToByteArray()) else if ("dns=" in url) Answer(200, found(url)) else also { if (url.endsWith("/v1/rooms") && roomsWait > 0) kotlinx.coroutines.delay(roomsWait) }.let { Answer(200, (if ("device/code" in url) """{"device_code":"D","user_code":"5F2A91C8","verification_url":"https://trakt.tv/activate","interval":60,"expires_in":600}""" else if (url.endsWith("/pair")) """{"pin":"482913"}""" else if ("/pair/" in url) """{"waiting":true}""" else if (url.endsWith("/devices")) """{"devices":[{"id":"${headers["x-device-id"]}","name":"Android%20TV%20%C2%B7%20Streamlah%20%C2%B7%20Box","lastSeen":${System.currentTimeMillis()}},{"id":"other123","name":"Mac%20%C2%B7%20SkyStream","lastSeen":${System.currentTimeMillis() - 7_300_000}}]}""" else """{"seq":1,"entries":[]}""").encodeToByteArray()) }
        var hear: (String) -> Unit = {}
        /** What this device said to the party's room. */
        val told = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket { hear = onText; return object : Socket { override fun send(text: String) { told += text }; override fun close() {} } }
        override suspend fun delete(path: String) {}
        override suspend fun fetch(url: String) = if ("api.themoviedb.org" in url) seriesTmdb(url) else if (url == "https://dir.example/lists.json") """{"lists":[{"kind":"cloudstream","url":"https://lists.example/repo.json"}]}"""
            else if (url == "https://dir.example/two.json") """{"lists":[{"kind":"cloudstream","url":"https://lists.example/repo.json"},{"kind":"nuvio","url":"https://n.b/manifest.json"}]}"""
            else if (url == "https://lists/plugins") listOf("KokoTV:zh", "DramaCool:en", "AniWave:en", "Viki:ko", "NetMirror:hi", "OneTouch:en", "Bilibili:zh", "AsiaFlix:th").joinToString(",", "[", "]") { x -> """{"internalName":"${x.substringBefore(':')}","name":"${x.substringBefore(':')}","url":"u","version":$newest,"status":${if (x.startsWith("Viki")) 0 else 1},"language":"${x.substringAfter(':')}","tvTypes":["TvSeries","Movie"]}""" }
            // A playlist that names its guide (url-tvg), each channel by its id there; Bloomberg's by its name alone, NHK's in none.
            else if (url.endsWith("guided.m3u")) "#EXTM3U url-tvg=\"https://tv/guide.xml\"\n" + listOf("CNN Headlines:News:cnn", "Bloomberg TV+:News:", "Little Stars Universe:Kids:stars", "Scripps News:News:scripps", "NHK World Japan:World:", "Al Jazeera English:World:aje").joinToString("\n") { x -> val (n, g, id) = x.split(':'); "#EXTINF:-1 tvg-id=\"$id\" group-title=\"$g\",$n\nhttps://tv/${n.hashCode()}.m3u8" }
            else if (url.endsWith(".m3u")) "#EXTM3U\n" + listOf("CNN Headlines:News", "Bloomberg TV+:News", "Little Stars Universe:Kids", "Scripps News:News", "NHK World Japan:World", "Al Jazeera English:World").joinToString("\n") { x -> "#EXTINF:-1 group-title=\"${x.substringAfter(':')}\",${x.substringBefore(':')}\nhttps://tv/${x.hashCode()}.m3u8" }
            else if (url.startsWith("https://pengu.x/stream/movie/tt1")) """{"streams":[{"name":"Pengu Play 1080p","title":"A film 1080p","url":"https://v/1.mp4"},{"name":"Pengu Play 720p","title":"A film 720p","url":"https://v/2.mp4"}]}"""
            else if (url == "https://pengu.x/manifest.json") """{"id":"pengu","name":"Pengu Play","version":"1","resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}"""
            else if (url.endsWith("/manifest.json") && "n.b" !in url) """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
            else if (url == "https://n.b/manifest.json") """{"name":"Nuvio one","version":"2","scrapers":[{"id":"a","name":"AllAnime","filename":"a.js","supportedTypes":["tv"],"contentLanguage":["en"]},{"id":"b","name":"UHDMovies","filename":"b.js"},{"id":"c","name":"Off one","filename":"c.js","enabled":false}]}"""
            else if ("/meta/movie/tt1" in url) """{"meta":{"name":"A film","moviedb_id":27205}}"""
            else if ("suggestion/x/" in url) """{"d":[{"id":"tt1","l":"Teach You a Lesson","y":2026,"qid":"tvSeries"},{"id":"tt2","l":"Teachers","y":2016,"qid":"tvSeries"},{"id":"tt3","l":"Teacher's Pet","y":1958,"qid":"movie"}]}"""
            else if ("/catalog/" in url) """{"metas":[{"id":"tt1","type":"movie","name":"A film"}]}"""
            else if ("aniskip" in url) """{"results":[{"interval":{"startTime":10,"endTime":100},"skipType":"op"},{"interval":{"startTime":1290,"endTime":1428},"skipType":"ed"}]}""" else "{}"
        override suspend fun engine(request: String): String = when {
            "loadLinks" in request && linksOf?.invoke(request) != null -> """{"id":1,"result":{"links":${linksOf!!(request)},"subtitles":[]}}"""
            "loadLinks" in request && many > 0 -> """{"id":1,"result":{"links":[${(1..many).joinToString(",") { """{"name":"Server $it","url":"u$it","quality":1080,"type":"M3U8"}""" }}],"subtitles":[]}}"""
            "loadLinks" in request && refusesPage -> """{"id":1,"result":{"links":[{"name":"NetMirror","url":"https://tv.imgcdn.kim/newtv/hls/hs/1271447784.m3u8?in=a::b::1::gs::t","quality":1080,"type":"M3U8","headers":{"Referer":"https://net89.cc"}}],"subtitles":[]}}"""
            "loadLinks" in request && blockedName != null -> """{"id":1,"result":{"links":[{"name":"Channel 8","url":"https://$blockedName/163189/ch8","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
            "loadLinks" in request && ages -> { val n = ++asks; """{"id":1,"result":{"links":[{"name":"VidPlay 720p","url":"https://x/v$n","quality":720,"type":"M3U8"},{"name":"VidPlay 1080p","url":"https://x/u$n","quality":1080,"type":"M3U8"}],"subtitles":[]}}""" }
            "loadLinks" in request && claims4k -> """{"id":1,"result":{"links":[{"name":"Boise 1080p","url":"u","quality":1080,"type":"M3U8"},{"name":"Boise (Multi/4K)","url":"k","quality":2160,"type":"M3U8"}],"subtitles":[]}}"""
            "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"VidPlay 1080p","url":"u","quality":1080,"type":"M3U8"},{"name":"VidPlay 720p","url":"v","quality":720,"type":"M3U8"}],"subtitles":$subs}}"""
            "\"load\"" in request && dubbed -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","episodes":[{"name":"b","season":1,"episode":2,"data":"2","dub":"Subbed"},{"name":"b","season":1,"episode":2,"data":"2d","dub":"Dubbed"}]}}"""
            "\"load\"" in request && rated && advised -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","contentRating":"TV-14","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"},{"name":"c","season":1,"episode":3,"data":"3"}],"syncIds":{"mal":"21","imdb":"tt0388629"}}}"""
            "\"load\"" in request && rated -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","contentRating":"TV-14","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"},{"name":"c","season":1,"episode":3,"data":"3"}],"syncIds":{"mal":"21"}}}"""
            "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"},{"name":"c","season":1,"episode":3,"data":"3"}],"syncIds":{"mal":"21"}}}"""
            "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
            // Home's rows, where a test wants a full Home (tvHome).
            "mainPage" in request && homeRows -> """{"id":1,"result":{"sections":[${listOf("Trending", "New dramas", "Films").joinToString(",") { r -> """{"name":"$r","items":[${(1..10).joinToString(",") { """{"name":"$r $it","url":"$r/$it","type":"TvSeries","year":2026,"score":8.$it,"quality":"HD"}""" }}]}""" }}]}}"""
            else -> """{"id":1,"result":{}}"""
        }
        /** Home's source has three rows of ten ([tvHome]). */
        var homeRows = false
        override suspend fun download(url: String, name: String) = if (url == "https://tv/guide.xml") java.io.File.createTempFile("guide", ".xml").apply { deleteOnExit(); writeText(guideXml()) }.path else "p"
        /** What Back would do, the last taken first, as a device's Back takes the newest. */
        val backs = mutableStateListOf<() -> Unit>()
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
            val now by rememberUpdatedState(onBack)
            if (enabled) DisposableEffect(Unit) { val f: () -> Unit = { now() }; backs += f; onDispose { backs -= f } }
        }
        @Composable override fun goBack(): (() -> Unit)? = { backs.lastOrNull()?.invoke() ?: left++ }
        /** Backs that nothing here took: the app's, out of the page. */
        var left = 0
        @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean) = makes?.let { m -> remember { m() } } ?: player
        /** Each player a new one of its own ([rememberPlayer]), where not all the one [player]. */
        var makes: (() -> Player)? = null
        /** How many times each player's picture was made, and those drawn now. */
        val pictures = mutableMapOf<Player, Int>(); val drawn = mutableSetOf<Player>()
        /** An iPhone's own small window over other apps, open; each picture's size as last drawn. */
        var floatingNow by mutableStateOf(false); override val floating get() = floatingNow
        val sizes = mutableMapOf<Player, androidx.compose.ui.unit.IntSize>()
        /** Every size a picture has had, in turn. */
        val sized = mutableListOf<Pair<Player, androidx.compose.ui.unit.IntSize>>()
        // No page's trailer: those are TrailersTest's.
        @Composable override fun rememberPreview(): Player? = null
        @Composable override fun Video(player: Player, modifier: Modifier, zoom: Zoom) { DisposableEffect(player) { pictures[player] = (pictures[player] ?: 0) + 1; drawn += player; onDispose { drawn -= player } }; Box(modifier.onSizeChanged { sizes[player] = it; sized += player to it }.background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38))))) }
    }
    /** One that has pictures of other moments, as mpv's does: a made one, for whichever is asked. */
    private class Previewed(at: Long, val still: Still = Still(at)) : Player by still, Previews {
        override var previewMs by mutableLongStateOf(-1L)
        override val previewPicture = org.jetbrains.skia.Surface.makeRasterN32Premul(320, 180).run { canvas.clear(0xFF6B3850.toInt()); canvas.drawCircle(220f, 80f, 50f, org.jetbrains.skia.Paint().apply { color = 0xFFF2BE3E.toInt() }); makeImageSnapshot().toComposeImageBitmap() }
        override val previewExact = true
        override fun preview(ms: Long) { previewMs = ms }
        var readied = false; override fun ready(): Boolean { readied = true; return true }
    }
    /** The next [look] is a television's alone, without a computer's window (the player's own keys and bar, not a computer's). */
    private var windowless = false
    /** The next [look]'s source has its episode in Sub and Dub. */
    private var dubbed = false
    /** The next look's source says its age rating. */
    private var ratedSource = false
    private var advisedSource = false
    /** How many streams the next [look]'s source gives, where not its two. */
    private var many = 0
    /** The subtitles the next [look]'s source gives with its streams, as the engine says them. */
    private var givenSubs = "[]"
    /** The other players the next [look]'s computer has (VLC, PotPlayer), where not this one's. */
    private var givenPlayers: List<Pair<String, String>>? = null
    /** The player the next [look] has, where not a still one. */
    private var next: Player? = null
    /** The size of the next [look]. */
    private var area = 960.dp to 540.dp
    /** The next [look] is a TV not yet asked which look it is to have (LookChoice.kt); the others were. */
    private var unasked = false
    /** The next [look]'s device hasn't been asked its languages (LanguageChoice.kt); the others were. */
    private var unspoken = false
    /** What lies beneath the next [look] (the window): a page that paints no ground of its own shows it. */
    private var beneath: Color? = null
    /** The screen as it is now, where LOOKS says where pictures go. */
    private fun ComposeUiTest.shot(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.look(name: String, at: Long, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) {
        val scope = if (oneThread) CoroutineScope(SupervisorJob() + Dispatchers.Main) else scope; oneThread = false
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), next ?: Still(at), !phone, many, touch, dubbed, !windowless, givenSubs, givenPlayers).also { it.rated = ratedSource; it.advised = advisedSource }, scope); ratedSource = false; advisedSource = false; val nav = Nav(); val under = beneath; beneath = null; next = null; windowless = false; many = 0; givenSubs = "[]"; givenPlayers = null; dubbed = false; touch = false; val area = area; this@LooksTest.area = 960.dp to 540.dp; phone = false
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); runCatching { store.details(t) } }
        if (!unasked) store.setPrefs { it.copy(lookAsked = true) }; unasked = false
        if (!unspoken) store.languagesChosen(); unspoken = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(area.first, area.second).background(under ?: Ink.base)) { content(store, nav) } } }
        waitForIdle(); more(store, nav); waitForIdle()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes; File(dir, "$name.png").writeBytes(png) }
    }
    /** The player's controls brought up as a person would, as they stay away when it starts to play: the mouse moving (a computer's, or one on a television). */
    private fun ComposeUiTest.wake() {
        // Once it plays: the controls going away gives the player the keys.
        waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
        onRoot().performMouseInput { moveTo(center); moveTo(center + androidx.compose.ui.geometry.Offset(4f, 4f)) }
        waitForIdle()
    }
    /** A chip under the mouse in Library's first row, beneath My list and Downloads: its ring, 6dp outside it, shows above it too, not cut where the two slide. */
    /** A device that has just joined sync: what comes shown coming, then the way to who's watching; on a television and on a phone, in a long language and a short one. */
    @Test fun joining() {
        val stages = listOf("coming" to (JoinStage.Coming to JoinStage.Waiting), "installing" to (JoinStage.Done to JoinStage.Coming), "done" to (JoinStage.Done to JoinStage.Done), "failed" to (JoinStage.Failed to JoinStage.Waiting))
        for ((where, lang) in listOf("tv" to "en", "phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "ta")) for ((name, st) in stages) {
            if (lang != "en" && name !in setOf("installing", "done")) continue
            runComposeUiTest {
                mainClock.autoAdvance = false; runBlocking { Lang.use(lang) }
                val tv = where == "tv"; if (!tv) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 540.dp
                look("joining-$where-$lang-$name", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); mainClock.advanceTimeBy(500) }) { _, _ -> CompositionLocalProvider(LocalWide provides tv) {
                    JoiningLook(st.first, st.second, 3, 214, Triple("Kisskh", 3, 7).takeIf { name == "installing" }, 7, tr("The server can't be reached").takeIf { name == "failed" }, false, {}, {})
                } }
                mainClock.advanceTimeBy(500)
                assertTrue(onAllNodesWithText(tr(if (name == "done") "Everything is here" else "Bringing everything over")).fetchSemanticsNodes().isNotEmpty())
            }
        }
        runBlocking { Lang.use("en") }
    }
    @Test fun chipRingWhole() = runComposeUiTest { look("library-chip-hover", 0, { s, _ ->
        runOnIdle { s.toggleSaved(t); s.newCollection("Mine", t) }; waitForIdle()
        onNodeWithText("Mine").performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        val b = onNodeWithText("Mine").fetchSemanticsNode().boundsInRoot
        val img = onRoot().captureToImage().asSkiaBitmap()
        // The middle of the ring's line above the chip (36dp high): 18dp up from its middle, then 4.5dp.
        val y = (b.center.y - (18 + 4.5f) * density.density).toInt(); val x = b.center.x.toInt()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "library-chip-ring.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(img).encodeToData()!!.bytes) }
        val c = img.getColor(x, y); val g = (c shr 8) and 0xFF; val bl = c and 0xFF
        assertTrue(g > 50 && g > bl + 25, "No ring above the chip at $x,$y: ${Integer.toHexString(c)}")
    }) { _, nav -> Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
    private val t = Title("One Piece", "t", "P/S", type = "Anime", year = 1999)
    private val eps = (1..3).map { Episode(listOf("I'm Luffy!", "Pirate Hunter", "Morgan")[it - 1], 1, it, "$it", null, null, null) }

    @Test fun intro() = runComposeUiTest { mainClock.autoAdvance = true; look("player-intro", 40_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Skip intro").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** As mpv's: until the next stream shows, the position is still the last one's; then it plays on from where it was asked to (into an intro, from the start). */
    private class Opening(at: Long, val still: Still = Still(at)) : Player by still {
        override var showing by mutableStateOf(false)
        val opened = java.util.Collections.synchronizedList(ArrayList<Long>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            opened += startMs; val n = opened.size; showing = false
            fun later(ms: Long, then: () -> Unit) = Thread { Thread.sleep(ms); if (opened.size == n) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot(then) }.start()
            later(400) { still.positionMs = startMs; showing = true }
            if (startMs == 0L) later(800) { still.positionMs = 20_000 }
        }
    }
    /** Credits skipped without asking go on to the next episode, not past it (the old position isn't the next one's), whose intro is then skipped without asking too. */
    @Test fun skipsOnNext() = runComposeUiTest { mainClock.autoAdvance = true; val p = Opening(1_291_000); next = p; val play = Screen.Play(t, eps, 0, 1_291_000); look("player-skips-on", 1_291_000, { _, _ ->
        waitUntil(timeoutMillis = 15_000) { p.opened.size >= 2 && p.positionMs == 100_000L }
        assertEquals(1, play.index, "went on past the next episode")
        assertEquals(listOf(1_291_000L, 0L), p.opened.toList())
    }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoSkip = setOf(SkipKind.Intro, SkipKind.Credits), autoNext = true) } }; if (store.ready && store.sources.isNotEmpty() && SkipKind.Credits in store.prefs.autoSkip) PlayerScreen(play, nav) } }
    /**
     * Someone on 1.5.0: Next in an episode's credits played the end. The player holds the one before until the next one's stream is
     * given to it, and where that was, was taken for the next one's place: where its streams weren't found and Try again was pressed,
     * and where a torrent of it didn't start and its links were asked for again.
     */
    @Test fun nextFromItsStart() {
        for (way in listOf("again", "torrent")) runComposeUiTest { mainClock.autoAdvance = true; val p = Opening(1_291_000); next = p; val play = Screen.Play(t, eps, 0, 1_291_000)
            val well = java.util.concurrent.atomic.AtomicBoolean(false); val asked = java.util.concurrent.atomic.AtomicInteger(0)
            look("player-next-from-start-$way", 1_291_000, { _, _ ->
                waitUntil(timeoutMillis = 15_000) { play.index == 1 }
                if (way == "again") {
                    waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(tr("Try again")).fetchSemanticsNodes().isNotEmpty() }
                    well.set(true); onNodeWithText(tr("Try again")).performClick()
                }
                waitUntil(timeoutMillis = 15_000) { p.opened.size >= 2 }
                assertEquals(1, play.index); assertEquals(listOf(1_291_000L, 0L), p.opened.toList(), "$way: the next episode didn't start from its beginning")
            }) { store, nav ->
                remember { (store.platform as Fake).linksOf = { r -> when {
                    "\"2\"" !in r -> null
                    way == "again" -> if (well.get()) null else "[]"
                    asked.getAndIncrement() == 0 -> """[{"name":"Pack","url":"magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c","quality":1080,"type":"TORRENT"}]"""
                    else -> null
                } } }
                LaunchedEffect(Unit) { store.setPrefs { it.copy(autoSkip = setOf(SkipKind.Credits), autoNext = true, elsewhere = false) } }
                if (store.ready && store.sources.isNotEmpty() && SkipKind.Credits in store.prefs.autoSkip) PlayerScreen(play, nav) }
        }
    }
    /** An episode plays to its very end before the next (Discord, and the owner: it went on 10 s after Up next came, up to 10 s early); Up next says what is left, and the end opens the next. */
    @Test fun playsToItsEnd() = runComposeUiTest { mainClock.autoAdvance = true; val o = Opening(1_416_000); val play = Screen.Play(t, eps, 0, 1_416_000)
        val p = object : Player by o { override var ended by mutableStateOf(false)
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { ended = false; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p
        look("player-to-its-end", 1_416_000, { _, _ ->
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(tr("Next in {1} s", 14)).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(11_500); waitForIdle()
            assertEquals(0, play.index, "went on before the episode ended")
            runOnIdle { o.still.positionMs = 1_427_000 }; waitForIdle(); onNodeWithText(tr("Next in {1} s", 3)).assertExists()
            runOnIdle { o.still.positionMs = 1_430_000; p.ended = true }
            waitUntil(timeoutMillis = 15_000) { o.opened.size >= 2 }
            assertEquals(1, play.index); assertEquals(listOf(1_416_000L, 0L), o.opened.toList())
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true, autoSkip = emptySet()) } }
            if (store.ready && store.sources.isNotEmpty() && store.prefs.autoNext) PlayerScreen(play, nav) } }
    /** A television's remote in Up next (Discord: Hide couldn't be reached): the focus on Play now, Right to Hide, from the bar with Up; hidden, the keys are the player's again. Left of Play now goes back in the video. */
    private fun upNextRemote(way: String) = runComposeUiTest { mainClock.autoAdvance = true; val o = Opening(1_416_000); next = o; windowless = true; val play = Screen.Play(t, eps, 0, 1_416_000)
        val key = androidx.compose.ui.input.key.Key
        look("player-up-next-remote-$way", 1_416_000, { s, _ ->
            fun card() = onAllNodesWithText(tr("Play now")).fetchSemanticsNodes().isNotEmpty()
            fun on(what: String) = onAllNodes(isFocused() and hasText(tr(what))).fetchSemanticsNodes().isNotEmpty()
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            waitUntil("Play now hasn't the focus", 15_000) { on("Play now") }
            if (way == "bar") {
                press(key.DirectionDown); waitUntil("Down didn't go into the bar", 4000) { !on("Play now") && onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(400); waitForIdle()
                press(key.DirectionUp); waitUntil("Up from the bar didn't come to Up next", 4000) { on("Play now") }
            }
            when (way) {
                "left" -> { press(key.DirectionLeft); waitUntil("Left didn't go back in the video", 6000) { o.still.positionMs < 1_410_000 && !card() } }
                "play" -> { press(key.DirectionCenter); waitUntil(timeoutMillis = 15_000) { play.index == 1 && o.opened.size == 2 } }
                "back" -> { press(key.Back); waitUntil("Back didn't hide Up next", 4000) { !card() }; assertEquals(0, (s.platform as Fake).left) }
                else -> { press(key.DirectionRight); assertTrue(on("Hide"), "Right didn't go to Hide"); press(key.DirectionCenter); waitUntil(timeoutMillis = 4000) { !card() }; assertEquals(0, play.index) }
            }
            waitUntil("nothing has the focus after Up next", 4000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            // The player's own: OK plays and pauses.
            if (way == "hide" || way == "back") { Thread.sleep(300); val was = o.still.playing; press(key.DirectionCenter); assertEquals(!was, o.still.playing, "the keys aren't the player's after Hide") }
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true, autoSkip = emptySet()) } }
            if (store.ready && store.sources.isNotEmpty() && store.prefs.autoNext) PlayerScreen(play, nav) } }
    @Test fun upNextHide() = upNextRemote("hide")
    @Test fun upNextFromBar() = upNextRemote("bar")
    @Test fun upNextBack() = upNextRemote("back")
    @Test fun upNextLeft() = upNextRemote("left")
    @Test fun upNextPlay() = upNextRemote("play")
    /** A stream that stops in an episode's last seconds is its end: the next episode opens, not this one again on another stream (Discord, The Rookie). Stopped earlier, it is tried on, where it was. */
    @Test fun brokenAtItsEnd() {
        for ((at, on) in listOf(1_418_000L to 1, 700_000L to 0)) runComposeUiTest { mainClock.autoAdvance = true; val play = Screen.Play(t, eps, 0, at)
            val o = Opening(at)
            val p = object : Player by o { override var failure by mutableStateOf<Failure?>(null)
                override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { failure = null; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
            next = p
            look("player-broken-at-end-$on", at, { _, _ ->
                waitUntil(timeoutMillis = 15_000) { p.showing }; Thread.sleep(500); waitForIdle()
                runOnIdle { p.failure = Failure.Other }
                waitUntil(timeoutMillis = 15_000) { o.opened.size >= 2 }
                assertEquals(on, play.index); assertEquals(listOf(at, if (on == 1) 0L else at), o.opened.toList())
            }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true, elsewhere = false) } }
                if (store.ready && store.sources.isNotEmpty() && store.prefs.autoNext) PlayerScreen(play, nav) }
        }
    }
    /** As a real one opens: nothing shows for a moment, then it plays from where it was asked to; sought, it goes there. */
    private class Starting(val still: Still = Still(0)) : Player by still {
        override var showing by mutableStateOf(false)
        val opened = java.util.Collections.synchronizedList(ArrayList<Long>()); val sought = java.util.Collections.synchronizedList(ArrayList<Long>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            opened += startMs; val n = opened.size; showing = false
            Thread { Thread.sleep(300); if (opened.size == n) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { still.positionMs = startMs; showing = true } }.start()
        }
        override fun seekTo(ms: Long) { sought += ms; still.seekTo(ms) }
    }
    /**
     * Issue 42 (Wisso2278): episode 2 left halfway, then episode 3 begun, Keep watching is on 3; episode 2 opened again from its page
     * (from its start, as the title's place is another episode's) goes on where it was left, by its mark.
     */
    @Test fun episodeGoesOnWhereLeft() = runComposeUiTest { mainClock.autoAdvance = true; val p = Starting(); next = p; look("player-episode-goes-on", 0, { _, _ ->
        waitUntil(timeoutMillis = 8000) { p.showing && p.sought.isNotEmpty() }
        assertEquals(listOf(0L), p.opened.toList()); assertEquals(715_000L, p.sought.single(), "Episode 2 didn't go on where it was left")
    }) { store, nav -> val ready = store.ready && store.sources.isNotEmpty()
        LaunchedEffect(ready) { if (ready) { store.watched(t, eps[1], 715_000, 1_430_000); store.watched(t, eps[2], 100_000, 1_430_000) } }
        if (ready && store.marks(t).size == 2) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The app going away (put away, or closed on a computer) keeps where the player is at once, not at its next ten seconds. */
    @Test fun leavingKeepsPlace() = runComposeUiTest { mainClock.autoAdvance = true; val p = Starting(); next = p; look("player-leaving", 0, { store, _ ->
        waitUntil(timeoutMillis = 8000) { p.showing }; Thread.sleep(300); waitForIdle()
        runOnIdle { p.still.positionMs = 600_000 }
        assertNotEquals(600_000L, store.progress(t)?.positionMs)
        runBlocking { store.leaving() }
        assertEquals(600_000L, store.progress(t)?.positionMs, "Where it was wasn't kept as the app went away")
        assertEquals("2", store.progress(t)?.data)
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** One seen to its end, or only looked into, starts from the beginning; one opened at a place of its own (Keep watching) stays there. */
    @Test fun episodeSeenStartsOver() {
        assertNull(markedPlace(.95f, 1_430_000)); assertNull(markedPlace(.01f, 1_430_000)); assertNull(markedPlace(null, 1_430_000)); assertNull(markedPlace(.5f, 0))
        assertEquals(715_000L, markedPlace(.5f, 1_430_000))
        for ((mark, start) in listOf(1_430_000L to 0L, 715_000L to 300_000L)) runComposeUiTest { mainClock.autoAdvance = true; val p = Starting(); next = p; look("player-episode-starts-over", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { p.showing }; Thread.sleep(500); waitForIdle()
            assertEquals(listOf(start), p.opened.toList()); assertTrue(p.sought.isEmpty(), "sought to ${p.sought}")
        }) { store, nav -> val ready = store.ready && store.sources.isNotEmpty()
            LaunchedEffect(ready) { if (ready) store.watched(t, eps[1], mark, 1_430_000) }
            if (ready && store.marks(t).isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, start) }, nav) } }
    }
    /** A stream picked in Sources while another plays, that doesn't play: the one that played comes back where it was, said so, not every other stream in turn. */
    private class Picky(val still: Still = Still(0)) : Player by still {
        override var showing by mutableStateOf(false); override var failure by mutableStateOf<Failure?>(null)
        val opened = java.util.Collections.synchronizedList(ArrayList<Pair<String, Long>>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            opened += stream.url to startMs; val n = opened.size; showing = false; failure = null
            Thread { Thread.sleep(300); if (opened.size == n) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { if (stream.url == "v") failure = Failure.Other else { still.positionMs = maxOf(startMs, 60_000); showing = true } } }.start()
        }
    }
    @Test fun pickedFailsBack() = runComposeUiTest { mainClock.autoAdvance = true; val p = Picky(); next = p; look("player-picked-back", 0, { store, _ ->
        waitUntil(timeoutMillis = 8000) { p.showing }
        assertEquals("u", p.opened.single().first)
        // Sources, from the controls' bar; the other stream in it.
        wake(); onNode(hasContentDescription(tr("Episodes")) and hasClickAction()).performClick(); waitForIdle()
        onAllNodes((hasText(Panel.Sources.label) or hasContentDescription(Panel.Sources.label)) and hasClickAction()).onFirst().performClick(); waitForIdle()
        onNodeWithText("VidPlay 720p").performClick(); waitForIdle()
        waitUntil(timeoutMillis = 8000) { p.opened.size >= 3 && p.showing }
        assertEquals(listOf("u", "v", "u"), p.opened.map { it.first })
        assertEquals(60_000L, p.opened[2].second, "It didn't come back where it was")
        assertEquals(tr("{1} didn't play. Back to {2}", "VidPlay 720p", "VidPlay 1080p"), store.notice)
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /**
     * A stream said to be 4K by its server's name that is 1080p at most (someone on Discord: 4K chosen, 1080p played): once it shows,
     * the list goes by what it is, and 4K chosen where it was the only one to say it is said not to be had, Auto chosen again.
     */
    @Test fun claimedQualityIsWhatShows() = runComposeUiTest { mainClock.autoAdvance = true; val p = Picky(); next = p; look("player-claimed-4k", 0, { store, _ ->
        waitUntil(timeoutMillis = 8000) { p.showing }
        fun quality() { wake(); onNode(hasContentDescription(tr("Episodes")) and hasClickAction()).performClick(); waitForIdle()
            onAllNodes((hasText(Panel.Quality.label) or hasContentDescription(Panel.Quality.label)) and hasClickAction()).onFirst().performClick(); waitForIdle() }
        assertEquals("u", p.opened.single().first)
        // 4K chosen: its one stream plays, 1080p, and is said not to have it; Auto again, 4K gone from the list.
        quality(); onNodeWithText("4K").performClick(); waitForIdle()
        waitUntil(timeoutMillis = 8000) { p.opened.size >= 2 && p.showing && store.notice == tr("{1} isn't available right now", "4K") }
        assertEquals(listOf("u", "k"), p.opened.map { it.first })
        quality()
        onAllNodesWithText("4K").assertCountEquals(0)
        assertTrue(onAllNodesWithText("1080p").fetchSemanticsNodes().isNotEmpty())
    }) { store, nav -> remember { (store.platform as Fake).claims4k = true }; if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** As a real one opens, and stopped when told to. */
    private class Aging(val still: Still = Still(0)) : Player by still {
        override var showing by mutableStateOf(false); override var failure by mutableStateOf<Failure?>(null)
        val opened = java.util.Collections.synchronizedList(ArrayList<Pair<String, Long>>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            opened += stream.url to startMs; val n = opened.size; showing = false; failure = null
            Thread { Thread.sleep(300); if (opened.size == n) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { still.positionMs = startMs; showing = true } }.start()
        }
    }
    /**
     * A link that stops working after five minutes (someone on Telegram: it failed and went to another quality every five minutes):
     * the same stream goes on by a fresh link, where it was, each time; one that stops at once after gives way to the next, as before.
     */
    @Test fun agedLinkRenewed() = runComposeUiTest { mainClock.autoAdvance = true; val p = Aging(); next = p; look("player-aged-link", 0, { store, _ ->
        val f = store.platform as Fake
        waitUntil(timeoutMillis = 8000) { p.showing }; Thread.sleep(500); waitForIdle()
        val kind = p.opened.single().first.substringBeforeLast('/') + "/" + p.opened.single().first.substringAfterLast('/').take(1)
        for (i in 1..3) {
            f.ahead += 300_000
            runOnIdle { p.still.positionMs = i * 300_000L; p.failure = Failure.Other }
            waitUntil(timeoutMillis = 15_000) { p.opened.size == i + 1 && p.showing }; Thread.sleep(500); waitForIdle()
            assertTrue(p.opened[i].first.startsWith(kind), "It went to another stream: ${p.opened}")
            assertNotEquals(p.opened[i - 1].first, p.opened[i].first, "Its old link was opened again")
            assertEquals(i * 300_000L, p.opened[i].second, "It didn't go on where it was")
        }
        runOnIdle { p.failure = Failure.Other }
        waitUntil(timeoutMillis = 15_000) { p.opened.size == 5 }
        assertFalse(p.opened[4].first.startsWith(kind), "One that stops at once wasn't given up on: ${p.opened}")
    }) { store, nav -> remember { (store.platform as Fake).ages = true }; LaunchedEffect(Unit) { store.setPrefs { it.copy(elsewhere = false, stillAsk = 0) } }
        if (store.ready && store.sources.isNotEmpty() && !store.prefs.elsewhere) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** Nothing it is given plays. */
    private class Failing(val still: Still = Still(0)) : Player by still {
        override var showing by mutableStateOf(false); override var failure by mutableStateOf<Failure?>(null)
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            failure = null; Thread { Thread.sleep(200); androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { failure = Failure.Other } }.start()
        }
    }
    /**
     * A stream whose server this network blocks by name (a mobile network's DNS, as Channel 8's on a phone): when none plays, that
     * is said under why, and Secure DNS opens Settings' Network, where it is chosen. On a phone in a long language and in Chinese, and on a television.
     */
    @Test fun blockedByNetwork() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
        mainClock.autoAdvance = true; next = Failing()
        if (where == "phone") { phone = true; touch = true; area = 390.dp to 844.dp } else { phone = false; touch = false; area = 960.dp to 540.dp; windowless = true }
        look("player-blocked-$where-$lang", 0, { store, nav ->
            runBlocking { Lang.use(lang) }
            val said = tr("This network blocks {1}, which this stream needs. Secure DNS gets around that.", "cdn6.cc.cd")
            waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText(tr("Secure DNS")) and hasClickAction()).assertExists()
            if (lang == "en" && where == "phone") {
                onNode(hasText(tr("Secure DNS")) and hasClickAction()).performClick(); waitForIdle()
                assertEquals(Part.Network, (nav.stack.lastOrNull() as? Screen.Setting)?.page)
            }
        }) { store, nav -> remember { (store.platform as Fake).blockedName = "cdn6.cc.cd" }; if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        runBlocking { Lang.use("en") }; phone = false; touch = false; area = 960.dp to 540.dp
    } }
    /**
     * None would play, and the server sent a web page in place of the playlist (NetMirror's Disney+ Hotstar on a person's phone,
     * in CloudStream too, where a phone's player says only "malformed"): the failure says which server, and what its page said.
     */
    @Test fun refusedByServer() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
        mainClock.autoAdvance = true; next = Failing()
        if (where == "phone") { phone = true; touch = true; area = 390.dp to 844.dp } else { phone = false; touch = false; area = 960.dp to 540.dp; windowless = true }
        look("player-refused-$where-$lang", 0, { store, nav ->
            runBlocking { Lang.use(lang) }
            val said = tr("{1} sent a web page instead of the video: {2}.", "tv.imgcdn.kim", "404 Not Found")
            waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
            // Nothing the network does: no Secure DNS.
            onNode(hasText(tr("Secure DNS")) and hasClickAction()).assertDoesNotExist()
        }) { store, nav -> remember { (store.platform as Fake).refusesPage = true }; if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        runBlocking { Lang.use("en") }; phone = false; touch = false; area = 960.dp to 540.dp
    } }
    /** What a server wrote in place of the playlist, where it isn't a web page, is quoted as it wrote it. */
    @Test fun refusedSaying() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        mainClock.autoAdvance = true; next = Failing(); phone = true; touch = true; area = 390.dp to 844.dp
        look("player-refused-said-$lang", 0, { store, nav ->
            runBlocking { Lang.use(lang) }
            val said = tr("{1} didn't send the video's playlist (HTTP {2}). It said: “{3}”", "tv.imgcdn.kim", 200, "File Has been Removed.")
            waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
        }) { store, nav -> remember { (store.platform as Fake).run { refusesPage = true; removedFile = true } }; if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        runBlocking { Lang.use("en") }; phone = false; touch = false; area = 960.dp to 540.dp
    } }
    /** Opened once, however often it is made small and whole again. */
    private class Kept(val still: Still = Still(60_000)) : Player by still { @Volatile var opens = 0; override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { opens++ } }
    /**
     * Minimise makes the video small in a corner of the page under it (Lims, Discord), playing on in the same player: not opened again,
     * small or whole. Back is the page's while it is small. Dragged, it goes to the nearest corner; Back to the player makes it whole; Close ends it.
     * On a computer (the mouse over it shows its keys) and a phone (a tap does).
     */
    /** A player whose subtitles are those it is given: added as it plays where it [adds] (mpv), else only as it is opened (Android's own). */
    private class Subbed(val adds: Boolean, val still: Still = Still(60_000)) : Player by still {
        val opened = java.util.concurrent.CopyOnWriteArrayList<List<String>>(); val added = java.util.concurrent.CopyOnWriteArrayList<String>()
        override var subtitleTracks by mutableStateOf(emptyList<Track>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { opened += subtitles.map { it.url }; subtitleTracks = subtitles.mapIndexed { i, x -> Track("s$i", x.lang, null, false) } }
        override fun addSubtitle(s: Subtitle): Boolean { if (!adds) return false; added += s.url; subtitleTracks = subtitleTracks + Track("a${subtitleTracks.size}", s.lang, null, false); return true }
        override fun selectSubtitle(id: String?) { subtitleTracks = subtitleTracks.map { it.copy(on = it.id == id) } }
    }
    /**
     * Continue watching opens the link kept from last time, kept without the subtitles that came after it played (Deco, Discord: SweetFox's
     * there opened afresh, none from Continue watching): the source's, come as it plays, are given to the player and put on (added where
     * it can, else it is opened again where it is), and kept with the link for the next time.
     */
    @Test fun lateSubtitlesFromKeptLink() { for (adds in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Subbed(adds); next = p; givenSubs = """[{"lang":"English","url":"https://x/en.srt"}]"""
        val play = Screen.Play(t, eps, 1, 60_000); val key = t.source + "|" + eps[1].data
        look("late-subtitles-$adds", 60_000, { store, _ ->
            runCatching { waitUntil(timeoutMillis = 15_000) { p.subtitleTracks.any { it.on && it.label == "English" } } }.onFailure { fail("opened ${p.opened} added ${p.added} tracks ${p.subtitleTracks}") }
            assertEquals(emptyList(), p.opened.first(), "opened with the kept link and its subtitles")
            if (adds) { assertEquals(listOf("https://x/en.srt"), p.added); assertEquals(1, p.opened.size, "not opened again where it could add it") }
            else assertEquals(listOf(listOf("https://x/en.srt")), p.opened.drop(1).map { o -> o.filter { it.startsWith("https://x/") } })
            waitUntil(timeoutMillis = 5_000) { runBlocking { store.lastLinks.of(key, 24) }?.subtitles?.any { it.url == "https://x/en.srt" } == true }
            runBlocking { store.lastLinks.forget(key).join() }
        }) { store, nav -> remember { runBlocking { store.lastLinks.keep(key, Stream("VidPlay 1080p", "u", 1080, "M3U8", emptyMap(), false), emptyList()).join() } }
            LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) nav.push(play) }
            if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) }
    } }
    /** The same with a kept subtitle in another language already on (the owner's sister, on a TV): the wanted one, come late, is put on in its place. */
    @Test fun lateSubtitlesOverAnotherLanguage() { for (adds in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Subbed(adds); next = p; givenSubs = """[{"lang":"English","url":"https://x/en.srt"}]"""
        val play = Screen.Play(t, eps, 1, 60_000); val key = t.source + "|" + eps[1].data
        look("late-subtitles-over-$adds", 60_000, { store, _ ->
            runCatching { waitUntil(timeoutMillis = 15_000) { p.subtitleTracks.singleOrNull { it.on }?.label == "English" } }.onFailure { fail("opened ${p.opened} added ${p.added} tracks ${p.subtitleTracks}") }
            assertEquals(listOf("https://x/ms.srt"), p.opened.first()); assertEquals(if (adds) 1 else 2, p.opened.size)
            runBlocking { store.lastLinks.forget(key).join() }
        }) { store, nav -> remember { runBlocking { store.lastLinks.keep(key, Stream("VidPlay 1080p", "u", 1080, "M3U8", emptyMap(), false), listOf(Subtitle("Malay", "https://x/ms.srt"))).join() } }
            LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) nav.push(play) }
            if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) }
    } }
    /**
     * Gone on with, a title has the subtitle picked for it, in the person's language (English) or not (the owner): Malay over English, off, and one
     * put on again whatever was picked in another video since. With none picked, one in another language is left off.
     */
    @Test fun subtitlePickedForTitle() { for ((picked, elsewhere, want) in listOf(Triple("Malay", null, "Malay"), Triple("", null, null), Triple("Malay", "", "Malay"), Triple(null, null, "English"))) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Subbed(true); next = p
        val play = Screen.Play(t, eps, 1, 60_000); val key = t.source + "|" + eps[1].data
        look("subtitle-picked-for-title", 60_000, { store, _ ->
            runCatching { waitUntil(timeoutMillis = 15_000) { p.subtitleTracks.size >= 2 && p.subtitleTracks.singleOrNull { it.on }?.label == want } }.onFailure { fail("picked $picked: ${p.subtitleTracks}") }
            waitForIdle(); assertEquals(want, p.subtitleTracks.singleOrNull { it.on }?.label); assertEquals(picked, store.progress(t)?.subtitle)
            runBlocking { store.lastLinks.forget(key).join() }
        }) { store, nav -> remember { runBlocking { store.lastLinks.keep(key, Stream("VidPlay 1080p", "u", 1080, "M3U8", emptyMap(), false), listOf(Subtitle("English", "https://x/en.srt"), Subtitle("Malay", "https://x/ms.srt"))).join() } }
            LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) { store.opened(t, eps[1]); if (picked != null) store.keepSubtitle(t, picked); nav.subtitle = elsewhere; nav.push(play) } }
            if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) }
    } }
    /** The player's bar shows the title's logo for its name (the owner, after Roni's ask for title pages): on a phone and a computer, a logo kept from its page. */
    @Test fun playerLogo() { for (where in listOf("computer", "phone")) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Kept(); next = p; val play = Screen.Play(t, eps, 1, 60_000)
        val onPhone = where == "phone"
        phone = true; if (onPhone) { area = 390.dp to 844.dp; touch = true } else area = 960.dp to 540.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        fun ComposeUiTest.controls() { repeat(6) { Thread.sleep(200); waitForIdle(); if (onAllNodes(hasContentDescription(tr("Minimise")) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) return; if (onPhone) onRoot().performTouchInput { click(center) } else wake(); waitForIdle() } }
        look("player-logo-$where", 60_000, { _, _ ->
            waitUntil(timeoutMillis = 8000) { p.opens == 1 }
            controls()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithContentDescription(t.name).fetchSemanticsNodes().isNotEmpty() }
            // In the bar at the top, beside Back.
            val logo = onAllNodesWithContentDescription(t.name).onFirst().getBoundsInRoot()
            assertTrue(logo.top < 120.dp, "at the top: ${logo.top}")
        }) { store, nav -> remember { runBlocking { store.explore.logos.keep(t.key, png.absolutePath) } }
            LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) nav.push(play) }
            CompositionLocalProvider(LocalWide provides !onPhone) { if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) } }
    } }
    /** The rating as it starts never meets the controls' title (its logo, its facts, a phone's keys under it): brought up over it, it goes below them. */
    @Test fun ratingBelowBar() { for (where in listOf("computer", "phone")) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Kept(); next = p; val play = Screen.Play(t, eps, 1, 0)
        val onPhone = where == "phone"; ratedSource = true
        phone = true; if (onPhone) { area = 390.dp to 844.dp; touch = true } else area = 960.dp to 540.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        look("rating-below-bar-$where", 60_000, { s0, _ ->
            waitUntil(timeoutMillis = 8000) { p.opens == 1 }
            // By hand from here: the rating is up for a few seconds only, which the clock running by itself passes at once.
            mainClock.autoAdvance = false
            var up = false
            repeat(600) { if (!up) { mainClock.advanceTimeBy(50); Thread.sleep(5); up = onAllNodes(hasContentDescription(tr("Age rating"), substring = true)).fetchSemanticsNodes().isNotEmpty() } }
            assertTrue(up, "the rating as it starts")
            if (onPhone) onRoot().performTouchInput { click(Offset(width * .5f, height * .6f)) } else wake()
            mainClock.advanceTimeBy(500); waitForIdle()
            val logo = onAllNodesWithContentDescription(t.name).onFirst().getBoundsInRoot()
            val mark = onAllNodes(hasContentDescription(tr("Age rating"), substring = true)).onFirst().getBoundsInRoot()
            assertTrue(mark.top >= logo.bottom, "the rating ${mark.top} below the title ${logo.bottom}")
        }) { store, nav -> remember { runBlocking { store.explore.logos.keep(t.key, png.absolutePath) } }
            LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) nav.push(play) }
            CompositionLocalProvider(LocalWide provides !onPhone) { if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) } }
    } }
    /**
     * The rating pill as a film starts, frame by frame (LOOKS saves each), the controls coming up while it shows and up from the start: one pill
     * all the way, never two, never gone and back (the owner: it showed, blinked off and showed again). Up from the start, the controls have no
     * pill of their own before the rating's moment, and it opens where it stays, under the title; coming up later, it glides there without a jump.
     */
    @Test fun ratingEntrance() { for (where in listOf("computer", "computer-up", "phone")) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Kept(); next = p; val play = Screen.Play(t, eps, 1, 0)
        val onPhone = where == "phone"; val upFirst = where == "computer-up"; ratedSource = true; advisedSource = true
        phone = true; if (onPhone) { area = 390.dp to 844.dp; touch = true } else area = 960.dp to 540.dp
        look("rating-entrance-$where", 60_000, { _, _ ->
            waitUntil(timeoutMillis = 8000) { p.opens == 1 }
            mainClock.autoAdvance = false
            val pill = hasContentDescription(tr("Age rating"), substring = true)
            val log = StringBuilder(); var seen = 0; var first: androidx.compose.ui.geometry.Rect? = null; var last: androidx.compose.ui.geometry.Rect? = null; var gone = false
            // Seen, not only there: for a frame or two it is kept unseen while its place under the title settles.
            fun drawn(r: androidx.compose.ui.geometry.Rect): Boolean { val img = onRoot().captureToImage().asSkiaBitmap(); val c = Ink.pandan
                return (r.left.toInt()..r.right.toInt()).any { x -> (r.top.toInt()..r.bottom.toInt()).any { y -> x in 0 until img.width && y in 0 until img.height && Color(img.getColor(x, y)).let { kotlin.math.abs(it.red - c.red) + kotlin.math.abs(it.green - c.green) + kotlin.math.abs(it.blue - c.blue) < .12f } } } }
            if (upFirst) { wake(); mainClock.advanceTimeBy(50) }
            for (i in 0 until 160) {
                mainClock.advanceTimeBy(50); Thread.sleep(3)
                if (i == 70 && !upFirst) { if (onPhone) onRoot().performTouchInput { click(Offset(width * .5f, height * .6f)) } else wake() }
                if (upFirst && i % 20 == 0) onRoot().performMouseInput { moveTo(Offset(width * .5f + i, height * .5f)) }
                val n = onAllNodes(pill).fetchSemanticsNodes()
                log.append("${i * 50} ms: ${n.size} ${n.joinToString { "${it.boundsInRoot.left.toInt()},${it.boundsInRoot.top.toInt()} ${it.boundsInRoot.width.toInt()}" }}\n")
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); if (i % 2 == 0) java.io.File(dir, "entrance-$where-${"%03d".format(i)}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                if (i > 110) continue
                if (n.isNotEmpty()) { seen++; if (first == null && drawn(n.last().boundsInRoot)) first = n.last().boundsInRoot; last = n.last().boundsInRoot; assertFalse(gone, "the pill went and came back at ${i * 50} ms\n$log") } else if (seen > 0) gone = true
            }
            System.getenv("LOOKS")?.let { java.io.File(it, "entrance-$where.txt").writeText(log.toString()) }
            assertTrue(seen > 0, "no pill\n$log"); assertNotNull(first, "the pill was never drawn\n$log")
            // Up from the start, it opened where it stayed: under the title, not at the top and then down.
            if (upFirst) assertTrue(kotlin.math.abs(first!!.top - last!!.top) < 2f, "it moved from ${first!!.top} to ${last!!.top}\n$log")
            // Only as it starts: gone, the controls brought up again don't show it (a user found it there all the time ugly).
            if (!onPhone) { wake(); mainClock.advanceTimeBy(600); Thread.sleep(3)
                assertTrue(onAllNodes(pill).fetchSemanticsNodes().isEmpty(), "the pill is in the controls after it went\n$log") }
        }) { store, nav -> LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty()) nav.push(play) }
            CompositionLocalProvider(LocalWide provides !onPhone) { if (store.ready && store.sources.isNotEmpty() && nav.stack.isNotEmpty()) PlayerScreen(play, nav) } }
    } }
    @Test fun miniPlayer() { for (where in listOf("computer", "phone")) runComposeUiTest {
        mainClock.autoAdvance = true; val p = Kept(); next = p; val play = Screen.Play(t, eps, 1, 60_000)
        val onPhone = where == "phone"; // Not a television (none has it): a phone's fingers, or a computer's window and mouse.
        phone = true; if (onPhone) { area = 390.dp to 844.dp; touch = true } else area = 960.dp to 540.dp
        // The player's controls brought up, where they aren't already: a tap, or the mouse moving.
        fun ComposeUiTest.controls() { repeat(6) { Thread.sleep(200); waitForIdle(); if (onAllNodes(hasContentDescription(tr("Minimise")) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) return; if (onPhone) onRoot().performTouchInput { click(center) } else wake(); waitForIdle() } }
        look("mini-player-$where", 60_000, { store, nav ->
            val backs = (store.platform as Fake).backs
            waitUntil(timeoutMillis = 8000) { p.opens == 1 }
            controls()
            // Among the top bar's buttons at the right, first, beside Bookmark (the owner, 2026-12-17): after the title, not beside Back.
            val minimise = onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).getBoundsInRoot()
            val bookmark = onNode(hasContentDescription(tr("Bookmark")) and hasClickAction()).getBoundsInRoot()
            val titles = onAllNodesWithText(t.name).let { n -> (0 until n.fetchSemanticsNodes().size).map { n[it].getBoundsInRoot() } }
            assertTrue(titles.all { minimise.left >= it.right || it.top >= minimise.bottom || it.bottom <= minimise.top } && bookmark.left >= minimise.right && bookmark.left - minimise.right < 40.dp, "Minimise isn't first among the buttons at the right, beside Bookmark: $minimise $bookmark $titles")
            onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).performClick(); waitForIdle()
            assertSame(play, nav.mini); assertTrue(nav.stack.isEmpty())
            assertTrue(backs.isEmpty(), "Back is still the player's while it is small")
            onNodeWithTag("mini video").assertExists()
            // In the corner it starts in, bottom right, clear of the edges.
            val box = onNodeWithTag("mini video").fetchSemanticsNode().boundsInRoot
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue(box.right < root.right && box.bottom < root.bottom && box.center.x > root.center.x && box.center.y > root.center.y, "Not in the bottom right: $box in $root")
            // Its keys: by the mouse over it, or a tap.
            if (onPhone) { onNodeWithTag("mini video").performTouchInput { click(center) }; mainClock.advanceTimeBy(400) } else onNodeWithTag("mini video").performMouseInput { moveTo(center); moveTo(center + Offset(2f, 2f)) }
            waitForIdle()
            onNode(hasContentDescription(tr("Back to the player")) and hasClickAction()).assertExists()
            // Dragged up and to the left, let go: the top left corner.
            onNodeWithTag("mini video").performTouchInput { down(center); moveBy(Offset(-root.width * .4f, -root.height * .4f), 200); up() }
            waitForIdle(); Thread.sleep(500); waitForIdle()
            assertEquals(0, nav.miniCorner)
            val moved = onNodeWithTag("mini video").fetchSemanticsNode().boundsInRoot
            assertTrue(moved.center.x < root.center.x && moved.center.y < root.center.y && moved.left > 0f && moved.top > 0f, "Not in the top left: $moved")
            if (onPhone) { onNodeWithTag("mini video").performTouchInput { click(center) }; mainClock.advanceTimeBy(400) } else onNodeWithTag("mini video").performMouseInput { moveTo(center + Offset(1f, 1f)) }
            waitForIdle()
            onNode(hasContentDescription(tr("Back to the player")) and hasClickAction()).performClick(); waitForIdle()
            assertNull(nav.mini); assertSame(play, nav.stack.lastOrNull())
            assertEquals(1, p.opens, "It was opened again")
            onNodeWithTag("mini video").assertDoesNotExist()
            // Small again, then closed.
            controls()
            onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).performClick(); waitForIdle()
            if (onPhone) { onNodeWithTag("mini video").performTouchInput { click(center) }; mainClock.advanceTimeBy(400) } else onNodeWithTag("mini video").performMouseInput { moveTo(center) }
            waitForIdle()
            onNode(hasContentDescription(tr("Close")) and hasClickAction()).performClick(); waitForIdle()
            assertNull(nav.mini); assertTrue(nav.stack.isEmpty())
            onNodeWithTag("mini video").assertDoesNotExist()
            assertEquals(1, p.opens)
            // For the picture: small over the page, its keys showing.
            nav.push(play); waitForIdle(); waitUntil(timeoutMillis = 8000) { p.opens == 2 }
            controls(); onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).performClick(); waitForIdle()
            // The mouse at its foot, on none of its keys (whose names would show).
            if (onPhone) { onNodeWithTag("mini video").performTouchInput { click(center) }; mainClock.advanceTimeBy(400) } else onNodeWithTag("mini video").performMouseInput { moveTo(Offset(width * .5f, height - 4f)) }
            waitForIdle()
        }) { store, nav -> LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty() && nav.mini == null) nav.push(play) }
            CompositionLocalProvider(LocalWide provides !onPhone) { Box(Modifier.fillMaxSize()) {
                Column(Modifier.padding(24.dp)) { Txt(t.name, LocalType.current.title); for (e in eps) Txt(e.full(), LocalType.current.row, Modifier.padding(top = 12.dp)) }
                if (store.ready && store.sources.isNotEmpty()) PlayerLayer(nav, !onPhone)
            } }
        }
    } }
    /** A small video and a private space (Du5ht, Discord): the profile's plays on as one is opened and locked, and is never in its Keep
     *  watching; one opened in the space closes as it locks, its place kept in the space alone. */
    @Test fun miniPlayerSpace() = runComposeUiTest {
        mainClock.autoAdvance = true; val p = Kept(); next = p; phone = true; touch = true; area = 390.dp to 844.dp
        val mine = Screen.Play(t, eps, 1, 60_000); val secret = Screen.Play(t.copy(name = "Secret", url = "https://k/secret"), eps, 1, 60_000)
        look("mini-player-space", 60_000, { store, nav ->
            fun go(what: suspend () -> Unit) { val j = store.scope.async { runCatching { what() } }; waitUntil(timeoutMillis = 15_000) { j.isCompleted }; runBlocking { j.await().getOrThrow() }; waitForIdle() }
            fun names() = store.saved.history.map { it.title.name }
            waitUntil(timeoutMillis = 8000) { p.opens == 1 && names() == listOf(t.name) }
            nav.shrink(mine); waitForIdle(); assertSame(mine, nav.mini)
            go { assertTrue(store.openSpace("hunter22", again = true)) }
            store.placeNow!!(); assertEquals(emptyList(), names(), "The profile's video is in the space")
            go { store.lockSpace() }
            assertSame(mine, nav.mini, "The profile's own video closed with the space"); assertEquals(1, p.opens); assertEquals(listOf(t.name), names())
            go { assertTrue(store.openSpace("hunter23", again = true)); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join() }
            nav.push(secret); waitForIdle(); waitUntil(timeoutMillis = 8000) { p.opens == 2 && names() == listOf("Secret") }
            nav.shrink(secret); waitForIdle(); store.placeNow!!()
            go { store.lockSpace() }
            assertNull(nav.mini, "The space's video plays on outside it"); onNodeWithTag("mini video").assertDoesNotExist()
            assertEquals(listOf(t.name), names(), "The space's video is in the profile's Keep watching")
        }) { store, nav -> LaunchedEffect(store.ready) { store.closeSpaceVideo = nav::closeSpaceVideo; if (store.ready && nav.stack.isEmpty() && nav.mini == null) nav.push(mine) }
            Box(Modifier.fillMaxSize()) { if (store.ready) PlayerLayer(nav, false) }
        }
    }
    /**
     * Made small, the video takes the picture's shape: a tall one (a short) is tall in its corner, clear of the tabs and narrower than
     * a wide one, and goes wide when the next picture is, and tall again. Dragged, it still goes to the nearest corner.
     */
    @Test fun miniPlayerTall() = runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(60_000); var r by mutableFloatStateOf(9f / 16f)
        val p = object : Player by still { override val ratio get() = r }
        next = p; phone = true; touch = true; area = 390.dp to 844.dp
        val play = Screen.Play(t, eps, 1, 60_000)
        look("mini-player-tall", 60_000, { _, nav ->
            repeat(6) { Thread.sleep(200); waitForIdle(); if (onAllNodes(hasContentDescription(tr("Minimise")) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) return@repeat; onRoot().performTouchInput { click(center) }; waitForIdle() }
            onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).performClick(); waitForIdle(); Thread.sleep(600); waitForIdle()
            assertSame(play, nav.mini)
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            fun box() = onNodeWithTag("mini video").fetchSemanticsNode().boundsInRoot
            fun shapeOf(b: androidx.compose.ui.geometry.Rect) = b.width / b.height
            val tall = box()
            assertEquals(9f / 16f, shapeOf(tall), .03f, "Not tall: $tall")
            assertTrue(tall.right < root.right && tall.bottom < root.bottom - 80f && tall.top > root.center.y * .5f && tall.center.x > root.center.x, "Not in the bottom right clear of the tabs: $tall in $root")
            // The next picture wide: wide, in the same corner.
            r = 16f / 9f; waitForIdle(); Thread.sleep(800); waitForIdle()
            val wide = box()
            assertEquals(16f / 9f, shapeOf(wide), .03f, "Not wide: $wide")
            assertTrue(wide.width > tall.width && wide.height < tall.height, "Wide isn't wider and lower than tall: $wide, $tall")
            assertEquals(tall.right, wide.right, 2f); assertEquals(tall.bottom, wide.bottom, 2f)
            // Tall again; dragged up and left, it goes to the top left, still tall.
            r = 9f / 16f; waitForIdle(); Thread.sleep(800); waitForIdle()
            assertEquals(9f / 16f, shapeOf(box()), .03f)
            onNodeWithTag("mini video").performTouchInput { down(center); moveBy(Offset(-root.width * .4f, -root.height * .4f), 200); up() }
            waitForIdle(); Thread.sleep(500); waitForIdle()
            assertEquals(0, nav.miniCorner)
            val moved = box()
            assertTrue(moved.left > 0f && moved.top > 0f && moved.center.x < root.center.x && moved.center.y < root.center.y, "Not in the top left: $moved")
            assertEquals(9f / 16f, shapeOf(moved), .03f)
            // For the picture: back in the bottom right.
            onNodeWithTag("mini video").performTouchInput { down(center); moveBy(Offset(root.width * .4f, root.height * .4f), 200); up() }
            waitForIdle(); Thread.sleep(500); waitForIdle()
        }) { store, nav -> LaunchedEffect(store.ready) { if (store.ready && nav.stack.isEmpty() && nav.mini == null) nav.push(play) }
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.padding(24.dp)) { Txt(t.name, LocalType.current.title); for (e in eps) Txt(e.full(), LocalType.current.row, Modifier.padding(top = 12.dp)) }
                if (store.ready && store.sources.isNotEmpty()) PlayerLayer(nav, false)
            }
        }
    }
    /** A slow server's stream, given up on for its slowness while others are tried: when none of them plays it is tried again with the time it needs, and plays; meanwhile it says it was slow, not that it didn't play. */
    private class Slow(val still: Still = Still(0)) : Player by still {
        override var showing by mutableStateOf(false); override var failure by mutableStateOf<Failure?>(null)
        // Nothing has come until it shows: no length, nothing in hand.
        override val durationMs get() = if (showing) still.durationMs else 0L; override val bufferedMs get() = if (showing) still.bufferedMs else 0L
        val opened = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
            opened += stream.url; val n = opened.size; showing = false; failure = null
            // u1 never shows the first time (it would, in half a minute); the second time it does. The others fail.
            val first = opened.count { it == stream.url } == 1
            Thread { Thread.sleep(300); if (opened.size == n) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { if (stream.url != "u1") failure = Failure.Other else if (!first) { still.positionMs = 1000; showing = true } } }.start()
        }
    }
    @Test fun slowTriedLast() = runComposeUiTest { mainClock.autoAdvance = true; val p = Slow(); next = p; many = 3; look("player-slow-last", 0, { _, _ ->
        waitUntil(timeoutMillis = 8000) { p.opened.size >= 2 }
        assertEquals(listOf("u1", "u2"), p.opened.take(2), "The slow one wasn't given up on")
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Slow to start")).fetchSemanticsNodes().isNotEmpty() || p.showing }
        waitUntil(timeoutMillis = 15_000) { p.showing }
        assertEquals(listOf("u1", "u2", "u3", "u1"), p.opened.toList())
    }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(streamWait = 3) } }; if (store.ready && store.sources.isNotEmpty() && store.prefs.streamWait == 3) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The streams a press away while one opens: none listed by themselves, all by the card's button; Back or a press beside them closes them, one picked is opened. */
    @Test fun openingStreamsAsked() = runComposeUiTest { mainClock.autoAdvance = true; val p = object : Player by Still(0) { override val showing = false; override val durationMs = 0L; override val bufferedMs = 0L; val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, most: Int, all: List<Stream>) { opened += stream.url } }; next = p; many = 3; touch = true; look("player-opening-asked", 0, { _, _ ->
        fun listed() = onAllNodesWithText("Server 3").fetchSemanticsNodes().isNotEmpty()
        waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("All {1} streams", 3)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(listed(), "Listed unasked")
        onNodeWithText(tr("All {1} streams", 3)).performClick(); waitUntil(timeoutMillis = 3000) { listed() }
        onRoot().performTouchInput { click(Offset(width * .3f, height * .3f)) }; waitUntil(timeoutMillis = 3000) { !listed() }
        onNodeWithText(tr("All {1} streams", 3)).performClick(); waitUntil(timeoutMillis = 3000) { listed() }
        onNodeWithText("Server 3").performClick(); waitUntil(timeoutMillis = 3000) { p.opened.lastOrNull() == "u3" && onAllNodesWithText("Server 2").fetchSemanticsNodes().isEmpty() }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The card a video opens with, its art and logo there: on a phone either way, a computer and a television, in a long language and a short one, and with its streams listed; its words whole on the screen, clear of each other. */
    @Test fun openingCard() { for ((where, lang) in listOf("upright" to "en", "upright" to "ta", "sideways" to "en", "sideways" to "ta", "computer" to "zh", "tv" to "en")) runComposeUiTest {
        mainClock.autoAdvance = true; runBlocking { Lang.use(lang) }; next = Still(0, loads = false); many = 4
        val up = where == "upright"; val tv = where == "tv"
        if (!tv) phone = true else windowless = true; if (up || where == "sideways") touch = true
        area = when (where) { "upright" -> 390.dp to 844.dp; "sideways" -> 844.dp to 390.dp; else -> 960.dp to 540.dp }
        fun picture(w: Int, h: Int, draw: java.awt.Graphics2D.() -> Unit) = java.io.File.createTempFile("pic", ".png").apply { deleteOnExit(); javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().draw() }, "png", this) }.absolutePath
        val art = picture(1600, 900) { paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0xD9A04A), 1600f, 900f, java.awt.Color(0x35608A)); fillRect(0, 0, 1600, 900); color = java.awt.Color(0xF2D9C0); fillOval(700, 120, 260, 320) }
        val logo = picture(470, 100) { color = java.awt.Color.WHITE; font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("ONE PIECE", 0, 88) }
        look("player-opening-card-$where-$lang", 0, { _, _ ->
            runBlocking { Lang.use(lang) }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Server 1", substring = true).fetchSemanticsNodes().isNotEmpty() && onAllNodesWithContentDescription(t.name).fetchSemanticsNodes().isNotEmpty() }
            repeat(12) { Thread.sleep(80); mainClock.advanceTimeBy(150); waitForIdle() }
            val screen = onRoot().fetchSemanticsNode().boundsInRoot; val mark = onNodeWithContentDescription(t.name).fetchSemanticsNode().boundsInRoot
            val said = onNodeWithText("Server 1", substring = true).fetchSemanticsNode().boundsInRoot
            assertTrue(mark.bottom < said.top && said.bottom <= screen.bottom && mark.top > screen.height * .4f, "the logo $mark over the words $said")
            if (tv) { onNodeWithText(tr("Press down to choose")).assertExists(); shot("player-opening-card-tv-found")
                // Down: the streams, in the player's own panel.
                onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(6) { Thread.sleep(40); mainClock.advanceTimeBy(120); waitForIdle() }
                onNodeWithText(tr("Press down to choose")).assertDoesNotExist(); assertTrue(onAllNodesWithText(Panel.Sources.label).fetchSemanticsNodes().isNotEmpty(), "Down opened nothing")
            } else {
                val key = onNodeWithText(tr("All {1} streams", 4)); val b = key.fetchSemanticsNode().boundsInRoot
                assertTrue(!b.overlaps(said) && b.bottom <= screen.bottom && b.right <= screen.right, "the button $b, the words $said")
                shot("player-opening-card-$where-$lang-found")
                key.performClick(); repeat(6) { Thread.sleep(40); mainClock.advanceTimeBy(120); waitForIdle() }
                val last = onNodeWithText("Server 4").fetchSemanticsNode().boundsInRoot
                assertTrue(last.bottom <= screen.bottom, "the last stream $last")
                assertTrue(!onNodeWithText("Server 2").fetchSemanticsNode().boundsInRoot.overlaps(onNodeWithContentDescription(t.name).fetchSemanticsNode().boundsInRoot), "the list over the logo")
            }
        }) { store, nav -> remember { runBlocking { store.explore.logos.keep(t.key, logo) } }
            CompositionLocalProvider(LocalWide provides !up) { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0, art) }, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** A phone's More open, held either way: up and down beside it or on it (the light at the left) change nothing (Discord); closed, they do. */
    @Test fun noSwipeBesidePanel() { for (tall in listOf(false, true)) runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(60_000); phone = true; touch = true; area = if (tall) 390.dp to 844.dp else 844.dp to 390.dp
        // Lying down, the video beside the panel; standing, above it (its top quarter).
        val (top, bottom) = if (tall) .22f to .08f else .75f to .3f
        look("player-swipe-panel-${if (tall) "tall" else "wide"}", 60_000, { s, _ ->
            val fake = s.platform as Fake
            fun more() = onAllNodesWithContentDescription(tr("More")).fetchSemanticsNodes().isNotEmpty()
            // Its tabs' words: the bar's buttons have none.
            fun open() = onAllNodesWithText(Panel.More.label).fetchSemanticsNodes().isNotEmpty()
            fun openMore() {
                waitUntil(timeoutMillis = 8000) { more() || onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                // Not waitForIdle: it would run the clock past the controls hiding again (3.2 s), shown now as the finger lifts; their coming in is let finish.
                if (!more()) { onRoot().performTouchInput { click(center) }; waitUntil(timeoutMillis = 4000) { more() }; mainClock.advanceTimeBy(500) }
                onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle()
                waitUntil(timeoutMillis = 4000) { open() }
            }
            fun swipeLeft(y0: Float = top, y1: Float = bottom) { onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .15f, height * y0), androidx.compose.ui.geometry.Offset(width * .15f, height * y1), 250) }; Thread.sleep(300); waitForIdle() }
            openMore(); swipeLeft()
            assertEquals(0, fake.nudged, "The light changed beside More")
            // Closed by a tap on the video, away from its buttons at the top's left (standing, Minimise is there).
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width * (if (tall) .8f else .15f), height * (top + bottom) / 2)) }; waitForIdle()
            waitUntil(timeoutMillis = 4000) { !open() }
            // Where the panel was too (standing, the screen's lower part is the video's, its controls along the top).
            if (tall) swipeLeft(.7f, .45f) else swipeLeft()
            assertTrue(fake.nudged > 0, "Closed, a swipe didn't change the light")
            // Standing, up and down on the sheet itself (Volume 68% in the recording, the sheet pulled up).
            if (tall) { fake.nudged = 0; openMore(); swipeLeft(.8f, .5f); swipeLeft(.5f, .8f); assertEquals(0, fake.nudged, "The light changed on More") }
        }) { store, nav -> CompositionLocalProvider(LocalWide provides !tall) { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    } }
    /** On a phone, the player's panel is a drawer (Discord: More couldn't be hidden): a little pull goes back, its handle pulled down or its list pulled down at its top close it. */
    @Test fun panelDrawer() = runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(60_000); phone = true; touch = true; area = 390.dp to 844.dp
        look("player-panel-drawer", 60_000, { _, _ ->
            fun more() = onAllNodesWithContentDescription(tr("More")).fetchSemanticsNodes().isNotEmpty()
            fun open() = onAllNodesWithText(Panel.More.label).fetchSemanticsNodes().isNotEmpty()
            fun openMore() {
                waitUntil(timeoutMillis = 8000) { more() || onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                // Not waitForIdle: it would run the clock past the controls hiding again (3.2 s), shown now as the finger lifts; their coming in is let finish.
                if (!more()) { onRoot().performTouchInput { click(center) }; waitUntil(timeoutMillis = 4000) { more() }; mainClock.advanceTimeBy(500) }
                onAllNodesWithContentDescription(tr("More")).onFirst().performClick(); waitForIdle()
                waitUntil(timeoutMillis = 4000) { open() }; Thread.sleep(400); waitForIdle()
            }
            // From just above its tabs (the handle), by so much of the screen, slowly (no flick).
            fun pull(from: Float, by: Float) { val tabs = onNodeWithText(Panel.More.label).fetchSemanticsNode().boundsInRoot
                onRoot().performTouchInput { val y = if (from < 0f) tabs.top - 6f else height * from; swipe(androidx.compose.ui.geometry.Offset(width * .5f, y), androidx.compose.ui.geometry.Offset(width * .5f, y + height * by), 900) }
                Thread.sleep(500); waitForIdle() }
            openMore()
            val at = onNodeWithText(Panel.More.label).fetchSemanticsNode().boundsInRoot.top
            pull(-1f, .08f)
            assertTrue(open(), "A little pull closed it")
            assertEquals(at, onNodeWithText(Panel.More.label).fetchSemanticsNode().boundsInRoot.top, 2f, "A little pull didn't go back up")
            pull(-1f, .45f)
            waitUntil(timeoutMillis = 3000) { !open() }
            // Its list, at its top, pulled down.
            openMore(); pull(.6f, .35f)
            waitUntil(timeoutMillis = 3000) { !open() }
        }) { store, nav -> CompositionLocalProvider(LocalWide provides false) { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    }
    /** A tall video of several episodes on a phone: up in its middle draws the next one over it and goes there, down the one before; its outer quarters are still the light and the sound. */
    @Test fun flipsTall() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall }; next = p; phone = true; touch = true; area = 390.dp to 844.dp
        val play = Screen.Play(t, eps, 1, 0)
        look("player-flip", 0, { _, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            shown(1); Thread.sleep(300); waitForIdle()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { play.index == 2 }
            shown(2); Thread.sleep(300); waitForIdle()
            onRoot().performTouchInput { swipeDown(height * .3f, height * .75f, 250) }
            waitUntil(timeoutMillis = 5000) { play.index == 1 }
            shown(3); Thread.sleep(300); waitForIdle()
            // At the edge it is the light, not another episode.
            onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .08f, height * .7f), androidx.compose.ui.geometry.Offset(width * .08f, height * .3f), 250) }
            Thread.sleep(600); waitForIdle(); assertEquals(1, play.index, "The edge went to another episode")
            assertEquals(3, o.opened.size)
            // A thumb coming to rest at the edge as the swipe goes on: the next episode, not a zoom (the owner: Shorts zoomed as they were swiped).
            onRoot().performTouchInput {
                down(0, androidx.compose.ui.geometry.Offset(width * .5f, height * .7f)); moveBy(0, androidx.compose.ui.geometry.Offset(0f, -40f))
                down(1, androidx.compose.ui.geometry.Offset(width * .03f, height * .6f)); repeat(10) { moveBy(0, androidx.compose.ui.geometry.Offset(0f, -40f)) }; up(0); up(1)
            }
            waitUntil(timeoutMillis = 5000) { play.index == 2 }
            shown(4); Thread.sleep(300); waitForIdle()
            assertEquals(0, onAllNodesWithText("Zoom", substring = true).fetchSemanticsNodes().size, "Zoomed by a thumb and a swipe")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(play, nav) }
    }
    /** An ordinary (wide) episode on a phone held upright (issue 47): up and down in its middle are the light and the sound, never another episode. */
    @Test fun uprightWideKeepsEpisode() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = o; phone = true; touch = true; area = 390.dp to 844.dp
        val play = Screen.Play(t, eps, 1, 0)
        look("player-upright-wide", 0, { s, _ ->
            val fake = s.platform as Fake
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(300); waitForIdle()
            for (x in listOf(.4f, .6f)) for ((from, to) in listOf(.7f to .25f, .3f to .75f)) {
                fake.nudged = 0
                onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * x, height * from), androidx.compose.ui.geometry.Offset(width * x, height * to), 250) }
                Thread.sleep(600); waitForIdle()
                assertEquals(1, play.index, "A swipe at $x went to another episode")
                assertTrue(fake.nudged > 0, "A swipe at $x changed neither the light nor the sound")
            }
            assertEquals(1, o.opened.size)
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(turning = it.turning.copy(opens = Way.Tall)) } }
            if (store.ready && store.sources.isNotEmpty() && store.prefs.turning.opens == Way.Tall) PlayerScreen(play, nav) }
    }
    /** Swipe's feed (Shorts) of three titles, as [startSwipe] makes it: each one's first episode, its streams found. */
    /**
     * A short made small and grown again after a swipe (the user: other apps' carry on, ours loaded again both ways): the picture of the one playing is never made again.
     * Swiped once, it plays in the second of Swipe's three players; made small, the others' pictures leave, and its own took the first's place and was made anew.
     */
    @Test fun swipeMiniKeepsPicture() = runComposeUiTest {
        mainClock.autoAdvance = true; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-mini-keeps-picture", 0, { s, nav ->
            val fake = s.platform as Fake
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Drama A").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(800); waitForIdle()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; Thread.sleep(1500); waitForIdle()
            assertTrue(fake.pictures.size >= 2, "Swipe's other players weren't made: ${fake.pictures.size}")
            val before = fake.pictures.toMap()
            runOnIdle { nav.shrink(pl) }; Thread.sleep(600); waitForIdle()
            assertSame(pl, nav.mini); val playing = fake.drawn.single()
            assertEquals(before[playing], fake.pictures[playing], "Made small, its picture was made again")
            runOnIdle { nav.grow() }; Thread.sleep(600); waitForIdle()
            assertEquals(before[playing], fake.pictures[playing], "Grown again, its picture was made again"); assertTrue(playing in fake.drawn)
        }) { store, nav ->
            (store.platform as Fake).makes = { object : Player by Opening(0) { override val shape = Way.Tall; override val ratio = 9f / 16 } }
            LaunchedEffect(store.ready, store.sources.size) {
                if (!store.ready || store.sources.isEmpty() || play != null) return@LaunchedEffect
                val f = Feed(store, false)
                for (n in listOf("A", "B", "C")) { val x = n.lowercase(); val line = (1..3).map { Episode("$n $it", 1, it + 1, "$x$it", null, null, null) }; val t = Title("Drama $n", x, "P/S", type = "TvSeries"); f.items += FeedItem(t, line[0], line, store.streams(t, line[0].data), store.platform.now()) }
                play = Screen.Play(f.items[0].title, f.items.map { it.first }, 0, 0, feed = f).also { nav.push(it) }
            }
            PlayerLayer(nav, false)
        }
    }
    /**
     * A short in an iPhone's own small window over other apps (the owner: it loaded as it went into it and again coming back, where other apps' carry on):
     * its picture keeps its size. Made "small" as the in-app one is, the tall video's place at the top became the whole screen, its picture made again
     * at another size going and coming back (videos that fill the screen anyway didn't).
     */
    @Test fun swipeFloatKeepsSize() = androidx.compose.ui.test.runDesktopComposeUiTest(390, 844) {
        mainClock.autoAdvance = true; val o = Opening(0); next = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-float-keeps-size", 0, { s, _ ->
            val fake = s.platform as Fake
            waitUntil(timeoutMillis = 8000) { play != null && o.showing }; Thread.sleep(600); waitForIdle()
            val before = fake.sizes[fake.player]; assertTrue(before != null && before.height < 830, "Not in its tall place: $before")
            runOnIdle { fake.floatingNow = true }; Thread.sleep(400); waitForIdle()
            assertEquals(before, fake.sizes[fake.player], "Floating, its picture changed size")
            runOnIdle { fake.floatingNow = false }; Thread.sleep(400); waitForIdle()
            assertEquals(before, fake.sizes[fake.player], "Back, its picture changed size")
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /** A torrent plays, as far as the player knows: its card can be shown. */
    private fun torrentOn(s: Store) { @Suppress("UNCHECKED_CAST") (Torrents::class.java.getDeclaredField("playing\$delegate").apply { isAccessible = true }.get(s.torrents) as MutableState<String?>).value = "abc" }
    private fun ComposeUiTest.cardAt() = onNodeWithText("Finding peers").getBoundsInRoot()
    /** The torrent's card held by a finger and dragged (anandver, Discord): it goes along, stays there and is kept; the hold isn't twice the speed, a tap on it is the video's, and the bars are kept clear. */
    @Test fun torrentCardDragged() = runComposeUiTest {
        mainClock.autoAdvance = true; phone = true; touch = true; area = 844.dp to 390.dp
        var fastest = 1f; next = object : Player by Still(60_000) { override fun changeSpeed(to: Float) { fastest = maxOf(fastest, to) } }
        look("torrent-card-dragged", 60_000, { s, _ ->
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Finding peers").fetchSemanticsNodes().isEmpty() }
            runOnIdle { torrentOn(s); StatsPlace(s).toggle() }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Finding peers").fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(300); waitForIdle(); val was = cardAt()
            val p = with(density) { androidx.compose.ui.geometry.Offset(was.left.toPx() + 10, was.top.toPx() + 5) }
            onRoot().performTouchInput { down(p) }; mainClock.advanceTimeBy(800); waitForIdle()
            onRoot().performTouchInput { repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(60f, 30f)) } }; waitForIdle()
            onRoot().performTouchInput { up() }; waitForIdle()
            val now = cardAt(); assertTrue(now.left > was.left + 200.dp && now.top > was.top + 40.dp, "It went from $was to $now")
            assertEquals(1f, fastest, "Held to be moved, the video went faster")
            val kept = assertNotNull(s.prefs.turning.stats); assertEquals(1f, kept.y)
            assertTrue(onAllNodesWithContentDescription(tr("Torrent details")).fetchSemanticsNodes().isEmpty(), "Letting go was a tap")
            assertEquals(kept, StatsPlace(s).spot)
            // A tap on it brings the controls, and it goes above their bar.
            val q = with(density) { androidx.compose.ui.geometry.Offset(now.left.toPx() + 10, now.top.toPx() + 5) }
            onRoot().performTouchInput { down(q); up() }; mainClock.advanceTimeBy(1000); waitForIdle()
            val key = onNodeWithContentDescription(tr("Torrent details")).getBoundsInRoot()
            assertTrue(cardAt().top < now.top, "Still over the bar"); assertTrue(onNodeWithText("Buffer").getBoundsInRoot().bottom < key.top, "Over the bar")
        }) { _, nav -> PlayerScreen(Screen.Play(t, eps, 0, 0), nav) }
    }
    /** Just turned on, the torrent's card says how it is moved, whole on the screen in the bottom corner too, in a long language and a short one. */
    @Test fun torrentCardTold() {
        try { for (lang in listOf("en", "ta", "zh")) for (where in listOf("phone", "desk", "tv")) runComposeUiTest {
            runBlocking { Lang.use(lang) }; if (where == "phone") { phone = true; touch = true; area = 390.dp to 844.dp } else { windowless = where == "tv"; area = 960.dp to 540.dp }; val room = area
            look("torrent-card-told-$where-$lang", 0, { _, _ ->
                val text = when (where) { "phone" -> "Hold and drag to move it"; "desk" -> "Drag to move it"; else -> "Hold OK on its button to move it" }
                val b = onNodeWithText(tr(text)).getBoundsInRoot(); assertTrue(b.right <= room.first && b.bottom <= room.second && b.left >= 0.dp, "$where $lang $b")
            }) { s, _ -> runBlocking { Lang.use(lang) }; StatsCard(remember { StatsPlace(s).apply { next(); next(); next(); told = true } }, null, false, false, false) {} }
        } } finally { runBlocking { Lang.use("en") } }
    }
    /** On a computer the mouse drags it at once; a click on it is still the video's. */
    @Test fun torrentCardMouse() = runComposeUiTest {
        mainClock.autoAdvance = true; area = 960.dp to 540.dp; val still = Still(60_000); next = still; phone = true
        look("torrent-card-mouse", 60_000, { s, _ ->
            runOnIdle { torrentOn(s); StatsPlace(s).toggle() }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Finding peers").fetchSemanticsNodes().isNotEmpty() }; waitForIdle(); val was = cardAt()
            val p = with(density) { androidx.compose.ui.geometry.Offset(was.left.toPx() + 10, was.top.toPx() + 5) }
            onRoot().performMouseInput { moveTo(p); press() }; repeat(10) { n -> onRoot().performMouseInput { moveTo(p + androidx.compose.ui.geometry.Offset(30f, 10f) * (n + 1f)) }; waitForIdle() }; onRoot().performMouseInput { release() }; mainClock.advanceTimeBy(600); waitForIdle()
            assertTrue(cardAt().left > was.left + 200.dp && s.prefs.turning.stats != null, "From $was to ${cardAt()}"); assertTrue(still.playing, "The drag was a click")
            val now = cardAt(); onRoot().performMouseInput { moveTo(with(density) { androidx.compose.ui.geometry.Offset(now.left.toPx() + 10, now.top.toPx() + 5) }); press(); release() }; mainClock.advanceTimeBy(600); waitForIdle()
            assertTrue(!still.playing, "A click on it didn't pause")
        }) { _, nav -> PlayerScreen(Screen.Play(t, eps, 0, 0), nav) }
    }
    /** A remote moves the torrent's card from corner to corner by holding OK on its button; pressed, the button still turns it off. */
    @Test fun torrentCardCorners() = runComposeUiTest {
        mainClock.autoAdvance = true; windowless = true; area = 960.dp to 540.dp
        look("torrent-card-corners", 60_000, { s, _ ->
            runOnIdle { torrentOn(s); StatsPlace(s).toggle() }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Finding peers").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle(); val place = StatsPlace(s); assertTrue(cardAt().left > 480.dp)
            val seen = ArrayList<CardSpot?>(); repeat(4) { runOnIdle { place.next(); seen += s.prefs.turning.stats } }
            assertEquals(listOf<CardSpot?>(CardSpot(1f, 1f), CardSpot(0f, 1f), CardSpot(0f, 0f), CardSpot(1f, 0f)), seen)
            // The button itself: OK held moves it (and only that), OK pressed turns it off.
            runOnIdle { s.setPrefs { it.copy(turning = it.turning.copy(stats = null)) } }; val was = cardAt()
            onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle()
            val key = onNodeWithContentDescription(tr("Torrent details")); mainClock.advanceTimeBy(500); waitForIdle()
            key.requestFocus(); waitForIdle(); key.assertIsFocused()
            onNode(isFocused()).performKeyInput { keyDown(androidx.compose.ui.input.key.Key.Enter) }; mainClock.advanceTimeBy(800); waitForIdle(); onNode(isFocused()).performKeyInput { keyUp(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle()
            assertEquals(CardSpot(1f, 1f), s.prefs.turning.stats); assertTrue(s.prefs.torrentStats); key.assertIsFocused()
            assertTrue(cardAt().top > was.top && onNodeWithText("Buffer").getBoundsInRoot().bottom < key.getBoundsInRoot().top, "Over the bar, or not moved: ${cardAt()}")
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle(); assertTrue(!s.prefs.torrentStats)
        }) { _, nav -> PlayerScreen(Screen.Play(t, eps, 0, 0), nav) }
    }
    /**
     * A phone's floating window (Android) is the app's own, made small: a tall short fills it from its first frame. It was laid out a
     * frame by the whole screen's size, 137 high here, and Android could leave its picture that small in the corner (Du5ht, Discord).
     */
    @Test fun swipeFloatFillsWindow() = androidx.compose.ui.test.runDesktopComposeUiTest(390, 844) {
        mainClock.autoAdvance = true; val o = Opening(0); next = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null; var window by mutableStateOf(390.dp to 844.dp)
        look("swipe-float-fills-window", 0, { s, _ ->
            val fake = s.platform as Fake; val whole = androidx.compose.ui.unit.IntSize(390, 693); val small = androidx.compose.ui.unit.IntSize(126, 224)
            waitUntil(timeoutMillis = 8000) { play != null && o.showing }; Thread.sleep(600); waitForIdle()
            assertEquals(whole, fake.sizes[fake.player])
            fake.sized.clear(); runOnIdle { fake.floatingNow = true; window = 126.dp to 224.dp }; Thread.sleep(400); waitForIdle()
            assertEquals(listOf(small), fake.sized.map { it.second }.distinct(), "Going into the window")
            fake.sized.clear(); runOnIdle { fake.floatingNow = false; window = 390.dp to 844.dp }; Thread.sleep(400); waitForIdle()
            assertEquals(listOf(whole), fake.sized.map { it.second }.distinct(), "Coming back")
        }) { store, nav -> Box(Modifier.size(window.first, window.second)) { SwipeFeed(store, nav) { play = it } } }
    }
    @Composable private fun SwipeFeed(store: Store, nav: Nav, before: (Feed) -> Unit = {}, made: (Screen.Play) -> Unit) {
        var play by remember { mutableStateOf<Screen.Play?>(null) }
        LaunchedEffect(store.ready, store.sources.size) {
            if (!store.ready || store.sources.isEmpty() || play != null) return@LaunchedEffect
            val f = Feed(store, false)
            for (n in listOf("A", "B", "C")) { val x = n.lowercase(); val line = (1..3).map { Episode("$n $it", 1, it + 1, "$x$it", null, null, null) }; val t = Title("Drama $n", x, "P/S", type = "TvSeries"); f.items += FeedItem(t, line[0], line, store.streams(t, line[0].data), store.platform.now()) }
            before(f)
            play = Screen.Play(f.items[0].title, f.items.map { it.first }, 0, 0, feed = f).also(made)
        }
        play?.let { PlayerScreen(it, nav) }
    }
    /**
     * Swipe's feed on a phone: up goes to another title, which only swiped past isn't in Keep watching; its bar goes into the title
     * (the episode playing goes on, not opened again), whose episodes are then swiped through; Back comes out on the feed's next title.
     */
    @Test fun swipeFeed() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall }; next = p; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-feed", 0, { s, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            shown(1); Thread.sleep(300); waitForIdle()
            onNodeWithText(tr("Ep {1} / {2}", 1, 3), substring = true).assertExists(); onNodeWithText("Drama A").assertExists()
            // Swiping: Back out of Swipe, not Minimise (that is inside a title).
            onNode(hasContentDescription(tr("Back")) and hasClickAction()).assertExists()
            assertTrue(onAllNodes(hasContentDescription(tr("Minimise"))).fetchSemanticsNodes().isEmpty(), "Minimise while swiping")
            // Its buttons hidden, as short-drama apps do: Back and the bar stay, still playing, and one tap pauses (not a first one to bring them back).
            onNode(hasContentDescription(tr("Hide controls")) and hasClickAction()).performClick(); Thread.sleep(400); waitForIdle()
            assertTrue(onAllNodes(hasContentDescription(tr("More"))).fetchSemanticsNodes().isEmpty(), "Its buttons stayed"); assertTrue(o.still.playing)
            onNodeWithText("Drama A").assertExists(); onNode(hasContentDescription(tr("Back")) and hasClickAction()).assertExists()
            shot("swipe-feed-bare")
            onRoot().performTouchInput { click(center) }; Thread.sleep(600); waitForIdle()
            waitUntil(timeoutMillis = 3000) { !o.still.playing }; onNodeWithText("Drama A").assertExists()
            onRoot().performTouchInput { click(center) }; Thread.sleep(600); waitForIdle(); waitUntil(timeoutMillis = 3000) { o.still.playing }
            onNode(hasContentDescription(tr("Show controls")) and hasClickAction()).performClick(); Thread.sleep(400); waitForIdle()
            onNode(hasContentDescription(tr("More")) and hasClickAction()).assertExists()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("Drama B", pl.title.name)
            shown(2); Thread.sleep(300); waitForIdle()
            assertTrue(s.keepWatching().none { it.title.name == "Drama A" }, "Only swiped past, it went into Keep watching")
            onNodeWithText(tr("Watch all"), substring = true).performClick(); waitForIdle()
            assertTrue(f.inside); assertEquals(listOf("b1", "b2", "b3"), pl.episodes.map { it.data }); assertEquals("Drama B", pl.title.name)
            Thread.sleep(500); waitForIdle(); assertEquals(2, o.opened.size, "Going into it opened it again")
            assertTrue(s.keepWatching().any { it.title.name == "Drama B" }, "Gone into, it isn't in Keep watching")
            onNodeWithText(tr("Episodes"), substring = true).assertExists()
            onNode(hasContentDescription(tr("Minimise")) and hasClickAction()).assertExists()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("Drama B", pl.title.name); assertEquals("b2", pl.episodes[pl.index].data)
            shown(3); Thread.sleep(300); waitForIdle()
            val opened = o.opened.size
            // Out by its ‹: still playing (the tap that pressed it isn't the picture's, which pauses).
            assertTrue(o.still.playing)
            onNode(hasContentDescription(tr("Back to swiping")) and hasClickAction()).performTouchInput { click() }; waitForIdle()
            // Back on the feed, on that title at the episode it was left on, playing on (not opened again).
            waitUntil(timeoutMillis = 5000) { !f.inside }; assertEquals(1, pl.index); assertEquals("Drama B", pl.title.name); assertEquals("b2", pl.episodes[pl.index].data)
            Thread.sleep(500); waitForIdle(); assertEquals(opened, o.opened.size, "Coming out opened it again")
            onNodeWithText(tr("Ep {1} / {2}", 2, 3), substring = true).assertExists()
            assertTrue(o.still.playing, "Coming out paused it")
            // Swiped on and back: still that episode.
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 2 }; assertEquals("Drama C", pl.title.name); shown(opened + 1); Thread.sleep(300); waitForIdle()
            onRoot().performTouchInput { swipeDown(height * .25f, height * .7f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("Drama B", pl.title.name); assertEquals("b2", pl.episodes[pl.index].data)
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /**
     * Swipe's feed: a short in another language than the sound chosen (short dramas are in their own, with subtitles) plays as it is, no
     * other stream tried; its subtitle's file gone, another is shown without a word said.
     */
    @Test fun swipeFeedAnySound() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = object : Player by o { override val shape = Way.Tall; override val deadSubtitles = setOf("1") }; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null; var store: Store? = null; val said = java.util.Collections.synchronizedList(ArrayList<String?>())
        look("swipe-feed-any-sound", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null && store!!.prefs.audio == "Korean" }
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(2500); waitForIdle()
            assertEquals(1, o.opened.size, "Another stream was tried for its sound")
            assertTrue(said.none { it == tr("None of the streams had the sound in a language you chose") || it == tr("Not in a language you chose for the sound. Trying the next stream") }, "Its sound was said: $said")
            assertTrue(said.none { it == tr("That subtitle isn't there any more. Try Find online") || it == tr("That subtitle wasn't there. Showing {1}", "中文 Chinese") }, "Its subtitle was said: $said")
        }) { s, nav -> store = s; LaunchedEffect(Unit) { s.setPrefs { it.copy(audio = "Korean") } }; LaunchedEffect(Unit) { snapshotFlow { s.notice }.collect { said += it } }
            if (s.prefs.audio == "Korean") SwipeFeed(s, nav) { play = it } }
    }
    /**
     * Swipe's feed swiped quickly, as the short-video apps take it: a finger landing on a page still sliding catches it there (the swipe
     * before is done at once), and a swipe past the last title found goes on to a page that waits for the next, which plays as it comes.
     */
    @Test fun swipeFeedQuick() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var quiet = false
        next = object : Player by o { override val shape = Way.Tall; override fun pause() { quiet = true }; override fun play() { quiet = false }
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { quiet = false; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null; var store: Store? = null
        look("swipe-feed-quick", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(300); waitForIdle()
            // Let go and still sliding (the clock held): the next finger's touch has it there at once.
            mainClock.autoAdvance = false
            onRoot().performTouchInput { swipeUp(height * .7f, height * .4f, 120) }
            mainClock.advanceTimeBy(48)
            assertEquals(0, pl.index, "It was there before it had slid")
            onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, height * .6f)); moveBy(androidx.compose.ui.geometry.Offset(0f, -60f)) }
            mainClock.advanceTimeBy(16)
            assertEquals(1, pl.index, "The finger fought the slide instead of catching it")
            onRoot().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, -700f)); up() }
            mainClock.autoAdvance = true
            waitUntil(timeoutMillis = 5000) { pl.index == 2 }; assertEquals("Drama C", pl.title.name)
            waitUntil(timeoutMillis = 8000) { o.showing }; Thread.sleep(300); waitForIdle()
            // Where a swipe settles and how far a finger may draw it, past the last title found (here none more can be: as though more were coming).
            runOnIdle { f.stop(); f.done = false }
            val h = 1000f
            assertEquals(-1, flipTo(pl, f, FeedFlip(), -300f, h, false), "Held back at the last title while more are found")
            assertEquals(-h, flipRoom(pl, f, h, FeedFlip()).start)
            assertEquals(0, flipTo(pl, null, FeedFlip(), -300f, h, false), "A drama's last episode let go of the edge")
            assertEquals(-1, flipTo(pl, f, FeedFlip().also { it.awaiting = true }, -h + 50f, h, false), "Waiting, a touch took it back")
            assertEquals(0, flipTo(pl, f, FeedFlip().also { it.awaiting = true }, -h + 300f, h, false), "Waiting, drawn down it stayed")
            // Past the last: the page that waits, this one paused above it; the next found, it plays.
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 3000) { onAllNodesWithText(tr("Finding the next one…")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(500); waitForIdle()
            assertEquals(2, pl.index); assertTrue(quiet, "The one above played on unseen")
            runOnIdle { val line = (1..3).map { Episode("D $it", 1, it + 1, "d$it", null, null, null) }; val t = Title("Drama D", "d", "P/S", type = "TvSeries")
                kotlinx.coroutines.runBlocking { f.items += FeedItem(t, line[0], line, store!!.streams(t, line[0].data), store!!.platform.now()) } }
            waitUntil(timeoutMillis = 5000) { pl.index == 3 }; assertEquals("Drama D", pl.title.name)
            waitUntil(timeoutMillis = 8000) { o.showing && !quiet }
        }) { s, nav -> store = s; SwipeFeed(s, nav) { play = it } }
    }
    /** Swipe's first title readied on Home ([WarmSwipe]): its page plays that player as it is, heard, its stream not opened again in another. */
    @Test fun swipeWarmTakenUp() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = object : Player by o { override val shape = Way.Tall }; phone = true; touch = true; area = 390.dp to 844.dp
        val wo = Still(0); var heard = false; var played = false
        val warm = object : Player by wo { override val shape = Way.Tall; override val showing = true
            override fun mute(on: Boolean) { if (!on) heard = true }
            override fun play() { played = true; wo.play() } }
        var play: Screen.Play? = null; var store: Store? = null
        look("swipe-warm", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null && played }; waitForIdle()
            assertTrue(heard, "Played without its sound")
            // At once: the readied one plays, nothing opened in the page's own player (the next title is readied there only later).
            assertEquals(0, o.opened.size, "Its stream was opened again")
            assertNull(store!!.swipeWarm); assertNull(store!!.swipeTaken, "Its streams weren't taken up")
            onNodeWithText("Drama A").assertExists()
        }) { s, nav -> store = s; SwipeFeed(s, nav, before = { f -> s.swipeWarm = SwipeWarm(f.items[0].first.data, warm).also { it.streams = f.items[0].streams; it.taken = true } }) { play = it } }
    }
    /** Swipe's feed left alone: episode 1 played to its end goes into that title, on its episode 2, not another title's. */
    @Test fun swipeFeedPlaysOn() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var over by mutableStateOf(false)
        val p = object : Player by o { override val shape = Way.Tall; override val ended get() = over; override val durationMs = 90_000L
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { over = false; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-feed-plays-on", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(1500); waitForIdle()
            // Swiped once, to Drama B, then left alone.
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; waitUntil(timeoutMillis = 8000) { o.opened.size >= 2 && o.showing }; Thread.sleep(1500); waitForIdle()
            runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { o.still.positionMs = 90_000; over = true } }
            waitUntil(timeoutMillis = 8000) { pl.episodes.getOrNull(pl.index)?.data != "b1" }; Thread.sleep(800); waitForIdle()
            assertTrue(f.inside, "It didn't go into the title")
            assertEquals("Drama B", pl.title.name); assertEquals("b2", pl.episodes[pl.index].data)
            // Numbered by its place, not the source's numbers (one too high here, as WatchDrama's are).
            waitUntil(timeoutMillis = 5000) { o.showing }; waitForIdle()
            onNodeWithText(tr("Ep {1} / {2}", 2, 3), substring = true).assertExists()
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true) } }; SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's feed out of sight (an iPhone's floating window): an episode's end opens the next in the same player, no slide waited for. */
    @Test fun swipeFeedPlaysOnUnseen() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var over by mutableStateOf(false)
        val p = object : Player by o { override val shape = Way.Tall; override val ended get() = over; override val durationMs = 90_000L
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { over = false; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-feed-plays-on-unseen", 0, { store, _ ->
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(1500); waitForIdle()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; waitUntil(timeoutMillis = 8000) { o.opened.size >= 2 && o.showing }; Thread.sleep(1500); waitForIdle()
            (store.platform as Fake).away = true; val opens = o.opened.size
            runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { o.still.positionMs = 90_000; over = true } }
            waitUntil(timeoutMillis = 8000) { pl.episodes.getOrNull(pl.index)?.data == "b2" }
            assertTrue(f.inside, "It didn't go into the title"); assertTrue(o.opened.size > opens, "The next wasn't opened"); assertEquals(0L, o.opened.last())
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true) } }; SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's feed: an episode stuck loading a breath short of its end (as one did in the floating window) goes on as one that ended does. */
    @Test fun swipeFeedStuckAtEnd() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var loading by mutableStateOf(false)
        val p = object : Player by o { override val shape = Way.Tall; override val durationMs = 90_000L; override val buffering get() = loading
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { loading = false; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-feed-stuck-at-end", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(1500); waitForIdle()
            onRoot().performTouchInput { swipeUp(height * .7f, height * .25f, 250) }
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; waitUntil(timeoutMillis = 8000) { o.opened.size >= 2 && o.showing }; Thread.sleep(1500); waitForIdle()
            // Sought to 8 seconds short of its end, loading and going nowhere: not ended, until it has stood there a while.
            runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { o.still.positionMs = 82_000; loading = true } }
            mainClock.advanceTimeBy(4_000); waitForIdle()
            assertEquals("b1", pl.episodes[pl.index].data, "It went on before it had waited")
            mainClock.advanceTimeBy(8_000)
            waitUntil(timeoutMillis = 8000) { pl.episodes.getOrNull(pl.index)?.data != "b1" }; Thread.sleep(800); waitForIdle()
            assertTrue(f.inside, "It didn't go into the title"); assertEquals("b2", pl.episodes[pl.index].data)
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(autoNext = true) } }; SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's feed: a title whose stream won't play gives way to the next, not its picture standing still. */
    @Test fun swipeFeedSkipsDead() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var bad by mutableStateOf<Failure?>(null); var play: Screen.Play? = null
        val p = object : Player by o { override val shape = Way.Tall; override val failure get() = bad
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
                bad = null
                if (play?.title?.name == "Drama A") Thread { Thread.sleep(300); androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { bad = Failure.Other } }.start() else o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p; phone = true; touch = true; area = 390.dp to 844.dp
        look("swipe-feed-skips", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!
            waitUntil(timeoutMillis = 20_000) { pl.title.name == "Drama B" }
            waitUntil(timeoutMillis = 8000) { o.showing }
            assertEquals(listOf("Drama B", "Drama C"), pl.feed!!.items.map { it.title.name })
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's feed with a remote: down to the next title, right into it, down to its next episode, Back out to the feed's next. */
    @Test fun swipeFeedRemote() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = o; windowless = true
        var play: Screen.Play? = null
        look("swipe-feed-tv", 0, { s, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            shown(1); waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            // Left takes the remote into Swipe's buttons: Back first, Right along them; Back gives the keys to the video again.
            press(androidx.compose.ui.input.key.Key.DirectionLeft)
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasContentDescription(tr("Back"))).fetchSemanticsNodes().isNotEmpty() }
            // The arrows there are the buttons' (the window moves the focus with them), not the feed's.
            press(androidx.compose.ui.input.key.Key.DirectionRight); press(androidx.compose.ui.input.key.Key.DirectionDown)
            assertEquals(0, pl.index); assertFalse(f.inside, "An arrow in the buttons went along the feed")
            runOnIdle { (s.platform as Fake).backs.last()() }; waitForIdle()
            assertSame(play, pl); assertEquals(0, pl.index)
            press(androidx.compose.ui.input.key.Key.DirectionDown)
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("Drama B", pl.title.name); shown(2)
            press(androidx.compose.ui.input.key.Key.DirectionRight); assertTrue(f.inside)
            press(androidx.compose.ui.input.key.Key.DirectionDown)
            waitUntil(timeoutMillis = 5000) { pl.index == 1 && pl.episodes[1].data == "b2" }; shown(3)
            runOnIdle { (s.platform as Fake).backs.last()() }; waitForIdle()
            waitUntil(timeoutMillis = 5000) { !f.inside && pl.index == 1 }; assertEquals("Drama B", pl.title.name); assertEquals("b2", pl.episodes[1].data)
            press(androidx.compose.ui.input.key.Key.DirectionDown)
            waitUntil(timeoutMillis = 5000) { pl.index == 2 }; assertEquals("Drama C", pl.title.name); shown(4); Thread.sleep(300); waitForIdle()
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's feed in a computer's window: its up and down beside the video go along it, as a mouse has no swipe. */
    @Test fun swipeFeedMouse() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = o
        var play: Screen.Play? = null
        look("swipe-feed-window", 0, { _, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!
            shown(1); Thread.sleep(300); waitForIdle()
            onNode(hasContentDescription(tr("Next title"))).performClick(); waitForIdle()
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("Drama B", pl.title.name); shown(2)
            onNode(hasContentDescription(tr("Previous title"))).performClick(); waitForIdle()
            waitUntil(timeoutMillis = 5000) { pl.index == 0 }; assertEquals("Drama A", pl.title.name); shown(3); Thread.sleep(300); waitForIdle()
            // Hidden, the mouse moving brings no controls back (the one frame of the player's own that flickered is too short for this clock to see).
            mainClock.autoAdvance = false
            onNode(hasContentDescription(tr("Hide controls"))).performClick(); mainClock.advanceTimeByFrame()
            repeat(6) { i -> onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(100f + i * 40, 200f + i * 20)) }; mainClock.advanceTimeByFrame()
                onAllNodes(hasContentDescription(tr("Back"))).assertCountEquals(0) }
            mainClock.autoAdvance = true
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /**
     * Swipe's source chosen from within it: the pill lies beside Back (and the bookmark keeps the title in My list), and the player stays (the feed is put in its place once the new
     * one finds a title, or it is said that none would play) rather than going back to Home.
     */
    @Test fun swipeSourceInPlace() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var fit: Fit? = null; val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16; override fun look(prefs: Prefs) { fit = prefs.fit } }; next = p; phone = true; touch = true; area = 390.dp to 844.dp
        var play: Screen.Play? = null
        look("swipe-source-in-place", 0, { s, nav ->
            waitUntil(timeoutMillis = 8000) { play != null && o.showing }; val pl = play!!; Thread.sleep(300); waitForIdle()
            val back = onNode(hasContentDescription(tr("Back")) and hasClickAction()).getBoundsInRoot()
            val pill = onNodeWithText(s.current!!.name).getBoundsInRoot()
            // A tall video in Swipe is shown as the source gives it, with the person's Fit, not zoomed to fill the screen.
            assertEquals(Fit.Fit, fit); assertEquals(Fit.Fit, s.prefs.fit)
            assertTrue(pill.left - back.right < 16.dp, "The source's pill isn't beside Back: ${pill.left} after ${back.right}")
            // Its bookmark keeps the title in My list, and takes it out again.
            onNode(hasContentDescription(tr("My list")) and hasClickAction()).performClick(); waitForIdle()
            assertTrue(s.isSaved(pl.title)); onNode(hasContentDescription(tr("In my list")) and hasClickAction()).assertExists()
            onNode(hasContentDescription(tr("In my list")) and hasClickAction()).performClick(); waitForIdle()
            assertFalse(s.isSaved(pl.title))
            runOnIdle { s.setPrefs { it.copy(swipeOne = false) }; switchSwipe(s, nav, pl) }
            waitUntil(timeoutMillis = 8000) { !nav.swipeStarting }; waitForIdle()
            assertSame(pl, nav.stack.lastOrNull(), "Choosing a source left the player")
            assertEquals(tr("Add a Shorts source to swipe through"), s.notice)
        }) { store, nav ->
            var made by remember { mutableStateOf(false) }
            SwipeFeed(store, nav) { play = it; if (!made) { made = true; nav.push(it) } }
        }
    }
    /**
     * Swipe on a phone, as the short-drama apps have it: a tall video sits at the screen's top with its bar in the black below it, not over it;
     * gone into, the bar opens the title's episodes in a sheet, the video playing on above; pulled up over the video it pauses it, down again
     * it plays on; an episode picked plays and the sheet goes.
     */
    @Test fun swipeEpisodeSheet() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0)
        // As a real one: paused, and playing again as each is opened.
        val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16; override fun pause() { o.still.playing = false }
            override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { o.still.playing = true; o.open(stream, subtitles, startMs, software, maxHeight, others) } }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        var play: Screen.Play? = null
        look("swipe-episode-sheet", 0, { _, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            shown(1); Thread.sleep(300); waitForIdle()
            // The video at the top (360 wide, 9:16: 640 high), the bar below it.
            val bar = onNodeWithText("Drama A").getBoundsInRoot()
            assertTrue(bar.top > 640.dp, "The bar is over the video: ${bar.top}")
            onNodeWithText(tr("Watch all"), substring = true).performClick(); Thread.sleep(500); waitForIdle()
            assertTrue(f.inside)
            // Inside: ‹ and the episode it is on, at the top.
            onNode(hasContentDescription(tr("Back to swiping")) and hasClickAction()).assertExists()
            onNodeWithText(tr("Episode {1}", 1)).assertExists()
            // Its light (hovered, focused) fits ‹ and the words, not the top's width.
            val back = onNode(hasContentDescription(tr("Back to swiping")) and hasClickAction()).getBoundsInRoot()
            assertTrue(back.right - back.left < 160.dp, "The back button is ${back.right - back.left} wide")
            assertTrue(onNodeWithText("Drama A").getBoundsInRoot().top > 640.dp)
            shot("swipe-inside-top")
            onNodeWithText(tr("Episodes"), substring = true).performClick(); Thread.sleep(500); waitForIdle()
            // The sheet: its episodes, the video still playing above it.
            onNode(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).assertExists()
            onNodeWithText(counted(3, "episode")).assertExists()
            assertTrue(o.still.playing, "Opening the episodes paused it")
            shot("swipe-sheet-half")
            // Pulled up by its head: over the video, which waits paused.
            val head = onAllNodes(hasContentDescription(tr("Close"))).onFirst().getBoundsInRoot()
            onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .7f, ((head.top + head.bottom) / 2).toPx()), androidx.compose.ui.geometry.Offset(width * .7f, 4f), 300) }
            Thread.sleep(700); waitForIdle()
            assertTrue(onAllNodes(hasContentDescription(tr("Close"))).onFirst().getBoundsInRoot().top < 80.dp, "It didn't go up over the video")
            assertFalse(o.still.playing, "Pulled up over the video, it went on playing")
            shot("swipe-sheet-full")
            // Down again: it plays on.
            val up = onAllNodes(hasContentDescription(tr("Close"))).onFirst().getBoundsInRoot()
            onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * .7f, ((up.top + up.bottom) / 2).toPx()), androidx.compose.ui.geometry.Offset(width * .7f, height * .42f), 300) }
            Thread.sleep(700); waitForIdle()
            assertTrue(o.still.playing, "Down again, it stayed paused")
            // An episode picked: it plays, the sheet gone.
            val opened = o.opened.size
            onNode(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).performClick(); Thread.sleep(700); waitForIdle()
            waitUntil(timeoutMillis = 5000) { pl.index == 2 }; assertEquals("a3", pl.episodes[pl.index].data); shown(opened + 1)
            assertTrue(onAllNodes(hasContentDescription(tr("Episode {1}", 2)) and hasClickAction()).fetchSemanticsNodes().isEmpty(), "The sheet stayed")
            onNodeWithText(tr("Episode {1}", 3)).assertExists()
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe gone into, and its episodes, in Tamil (long) and Chinese on a phone: the episode's name and the sheet's words fit. */
    @Test fun swipeEpisodeSheetLanguages() { for (lang in listOf("ta", "zh")) runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        var play: Screen.Play? = null
        try {
            look("swipe-sheet-$lang", 0, { _, _ ->
                runBlocking { Lang.use(lang) }
                waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!
                waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(300); waitForIdle()
                onNodeWithText(tr("Watch all"), substring = true).performClick(); Thread.sleep(500); waitForIdle()
                assertTrue(pl.feed!!.inside); onNodeWithText(tr("Episode {1}", 1)).assertExists()
                shot("swipe-inside-$lang")
                onNodeWithText(tr("Episodes"), substring = true).performClick(); Thread.sleep(500); waitForIdle()
                onNodeWithText(counted(3, "episode")).assertExists(); onNodeWithText(tr("About")).assertExists()
            }) { store, nav -> SwipeFeed(store, nav) { play = it } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /**
     * Swipe on a phone: Back alone at the top, the buttons in a rail at the lower right and the source a line beside it (a Discord thread:
     * the buttons in a corner, the video in the middle). On a tall phone (20.5:9) the video's middle is the screen's, the bar in the black
     * under it; inside a title the rail has the watch party and Minimise. In Tamil and Chinese on a narrow phone too.
     */
    @Test fun swipeRail() { for ((lang, size) in listOf("en" to (412.dp to 939.dp), "en" to (390.dp to 844.dp), "ta" to (360.dp to 800.dp), "zh" to (360.dp to 800.dp))) androidx.compose.ui.test.runDesktopComposeUiTest(size.first.value.toInt(), size.second.value.toInt()) {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        next = p; phone = true; touch = true; area = size
        var play: Screen.Play? = null
        val name = "swipe-rail-$lang-${size.first.value.toInt()}x${size.second.value.toInt()}"
        try {
            look(name, 0, { _, _ ->
                runBlocking { Lang.use(lang) }
                waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!
                waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(500); waitForIdle()
                val screen = onRoot().fetchSemanticsNode().boundsInRoot
                fun at(tip: String) = onNode(hasContentDescription(tip) and hasClickAction()).fetchSemanticsNode().boundsInRoot
                // Only Back at the top; the rest in the rail, low on the right.
                assertTrue(at(tr("Back")).bottom < screen.height * .15f, "Back left the top")
                for (tip in listOf(tr("My list"), tr("More"))) { val b = at(tip)
                    assertTrue(b.center.x > screen.width * .8f && b.top > screen.height * .4f, "$tip isn't in the rail: $b") }
                // Hide beside the bar at the right, as tall as it, its words whole.
                val bar0 = onNodeWithText("Drama A").fetchSemanticsNode().boundsInRoot; val hide = at(tr("Hide controls"))
                assertTrue(hide.left > bar0.right && hide.right <= screen.width && hide.top < bar0.bottom && hide.bottom > bar0.top, "Hide isn't beside the bar: $hide, $bar0")
                shot("$name-shown")
                // Its line of time a hairline on the video's foot; held and dragged, its time large over the video, gone as it lets go.
                val lineY = bar0.top - with(density) { 21.dp.toPx() }
                onRoot().performTouchInput { down(Offset(width * .2f, lineY)); moveBy(Offset(width * .1f, 0f), 100); moveBy(Offset(width * .1f, 0f), 100) }
                Thread.sleep(300); waitForIdle(); onNodeWithText("  /  ", substring = true).assertExists(); shot("$name-seeking")
                onRoot().performTouchInput { up() }; Thread.sleep(300); waitForIdle()
                assertTrue(onAllNodesWithText("  /  ", substring = true).fetchSemanticsNodes().isEmpty(), "The time stayed after letting go")
                onNode(hasContentDescription(tr("Hide controls")) and hasClickAction()).performClick(); Thread.sleep(500); waitForIdle()
                assertTrue(onAllNodes(hasContentDescription(tr("More"))).fetchSemanticsNodes().isEmpty(), "The rail stayed"); shot("$name-bare")
                onNode(hasContentDescription(tr("Show controls")) and hasClickAction()).performClick(); Thread.sleep(500); waitForIdle()
                onNodeWithText(tr("Save")).assertExists()
                // The bar under the rail, the rail above the line of time.
                val bar = onNodeWithText("Drama A").fetchSemanticsNode().boundsInRoot
                assertTrue(at(tr("More")).bottom < bar.top, "The rail runs into the bar")
                with(density) {
                    val w = screen.width; val h = screen.height; val top = feedTop(w, h, 9f / 16, FEED_FOOT.toPx())
                    // 20.5:9: the video in the very middle.
                    if (size.second / size.first > 2.25f) { assertTrue(top != null && kotlin.math.abs(top + w * 8 / 9 - h / 2) < 1f, "Not in the middle: $top in $w x $h") }
                }
                onNode(hasContentDescription(tr("My list")) and hasClickAction()).performClick(); waitForIdle()
                onNode(hasContentDescription(tr("In my list")) and hasClickAction()).assertExists()
                onNodeWithText(tr("Watch all"), substring = true).performClick(); Thread.sleep(600); waitForIdle()
                assertTrue(pl.feed!!.inside)
                for (tip in listOf(tr("Watch party"), tr("Minimise"))) { val b = at(tip); assertTrue(b.center.x > screen.width * .8f, "$tip isn't in the rail") }
                shot("$name-inside")
                onNode(hasContentDescription(tr("Back to swiping")) and hasClickAction()).performTouchInput { click() }; Thread.sleep(600); waitForIdle()
            }) { store, nav -> SwipeFeed(store, nav) { play = it } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** A short drama opened as any title is (Keep watching, a row on Home), not from Swipe: Swipe's player all the same, as if gone into it; its ‹ leaves the player. */
    /** A short's line of time let go, and a swipe sideways over it: to that very place, not the whole picture before it. */
    @Test fun shortSeeksExactly() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var exact = -1L; var near = -1L
        val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16
            override fun seekTo(ms: Long) { near = ms; o.seekTo(ms) }; override fun seekExactly(ms: Long) { exact = ms; o.seekTo(ms) } }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        val d = t.copy(url = "drama", type = "TvSeries"); val play = Screen.Play(d, eps, 0, 0)
        look("short-seeks-exactly", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(500); waitForIdle()
            val top = onNodeWithText(d.name).getBoundsInRoot().top; val want = p.durationMs * 7 / 10
            fun there() = kotlin.math.abs(exact - want) < p.durationMs / 20
            for (up in 4..60 step 6) { if (there()) break
                onRoot().performTouchInput { val y = (top - up.dp).toPx(); down(androidx.compose.ui.geometry.Offset(width * .3f, y)); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(width * .02f, 0f)) }; up() }
                Thread.sleep(300); waitForIdle() }
            assertTrue(there(), "The line of time went to $exact, not $want (nearest: $near)")
            exact = -1
            onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .3f, height * .4f)); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(width * .02f, 0f)) }; up() }
            Thread.sleep(300); waitForIdle()
            assertTrue(exact > want, "A swipe sideways went to $exact"); assertEquals(-1L, near, "The nearest whole picture was asked for")
        }) { store, nav ->
            var set by remember { mutableStateOf(false) }
            LaunchedEffect(store.ready, store.sources.size) {
                if (!store.ready || store.sources.isEmpty() || set) return@LaunchedEffect
                store.showIn(store.source("P/S")!!, Media.Shorts, true); store.setPrefs { it.copy(media = Media.Shorts) }; store.opened(d, eps[0]); nav.push(play); set = true
            }
            if (set && nav.stack.lastOrNull() === play) PlayerScreen(play, nav)
        }
    }
    @Test fun shortOpenedElsewhere() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        val d = t.copy(url = "drama", type = "TvSeries"); val play = Screen.Play(d, eps, 0, 0)
        look("short-opened-elsewhere", 0, { _, nav ->
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(500); waitForIdle()
            onNodeWithText(tr("Episode {1}", 1)).assertExists()
            onNodeWithText(tr("Ep {1} / {2}", 1, 3), substring = true).assertExists()
            assertTrue(onNodeWithText(d.name).getBoundsInRoot().top > 640.dp, "The bar is over the video")
            assertTrue(onAllNodes(hasContentDescription(tr("Back to swiping"))).fetchSemanticsNodes().isEmpty(), "Back to swiping, not from Swipe")
            onNodeWithText(tr("Episodes"), substring = true).performClick(); Thread.sleep(500); waitForIdle()
            onNode(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).assertExists()
            onAllNodes(hasContentDescription(tr("Close"))).onFirst().performClick(); Thread.sleep(500); waitForIdle()
            onNode(hasContentDescription(tr("Back")) and hasClickAction()).performClick(); waitForIdle()
            assertTrue(nav.stack.isEmpty(), "Its ‹ didn't leave the player")
        }) { store, nav ->
            var set by remember { mutableStateOf(false) }
            LaunchedEffect(store.ready, store.sources.size) {
                if (!store.ready || store.sources.isEmpty() || set) return@LaunchedEffect
                store.showIn(store.source("P/S")!!, Media.Shorts, true); store.setPrefs { it.copy(media = Media.Shorts) }; store.opened(d, eps[0]); nav.push(play); set = true
            }
            if (set && nav.stack.lastOrNull() === play) PlayerScreen(play, nav)
        }
    }
    /** A short drama not from Swipe, its last episode played to its end: the player closes, as any series' does (Du5ht on Discord), going on by itself or not. */
    @Test fun shortOpenedElsewhereEnds() { for (goesOn in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); var over by mutableStateOf(false)
        val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16; override val durationMs = 90_000L; override val ended get() = over }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        val d = t.copy(url = "drama", type = "TvSeries"); val play = Screen.Play(d, eps, eps.lastIndex, 0)
        look("short-opened-elsewhere-ends", 0, { store, nav ->
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(1000); waitForIdle()
            assertEquals(goesOn, store.prefs.autoNext); assertTrue(nav.stack.lastOrNull() === play, "It closed before its end")
            runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { o.still.positionMs = 90_000; over = true } }
            waitUntil(timeoutMillis = 5000) { nav.stack.isEmpty() }
        }) { store, nav ->
            var set by remember { mutableStateOf(false) }
            LaunchedEffect(store.ready, store.sources.size) {
                if (!store.ready || store.sources.isEmpty() || set) return@LaunchedEffect
                store.showIn(store.source("P/S")!!, Media.Shorts, true); store.setPrefs { it.copy(media = Media.Shorts, autoNext = goesOn) }; store.opened(d, eps.last()); nav.push(play); set = true
            }
            if (set && nav.stack.lastOrNull() === play) PlayerScreen(play, nav)
        }
    } }
    /** A short drama never played before, from Home: Swipe's player with one Home for everything (jeckson on Discord had the usual one), and from a source in Movies too, chosen in Shorts. One from Movies has the usual player. */
    @Test fun shortFirstPlayed() { for ((split, movies, now) in listOf(Triple(false, false, Media.Films), Triple(true, true, Media.Shorts), Triple(true, true, Media.Films), Triple(false, true, Media.Films))) runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); val p = object : Player by o { override val shape = Way.Tall; override val ratio = 9f / 16 }
        next = p; phone = true; touch = true; area = 360.dp to 760.dp
        val short = !movies || now == Media.Shorts
        val d = t.copy(url = "drama", type = "TvSeries"); val play = Screen.Play(d, eps, 0, 0)
        look("short-first-played-$split-$movies-$now", 0, { store, _ ->
            waitUntil(timeoutMillis = 8000) { o.opened.size >= 1 && o.showing }; Thread.sleep(500); waitForIdle()
            assertEquals(short, store.playsShort(d), "split $split, in Movies $movies, on $now")
            assertEquals(short, onAllNodesWithText(tr("Ep {1} / {2}", 1, 3), substring = true).fetchSemanticsNodes().isNotEmpty(), "split $split, in Movies $movies, on $now")
        }) { store, nav ->
            var set by remember { mutableStateOf(false) }
            LaunchedEffect(store.ready, store.sources.size) {
                if (!store.ready || store.sources.isEmpty() || set) return@LaunchedEffect
                val s = store.source("P/S")!!; store.showIn(s, Media.Shorts, true); store.showIn(s, Media.Films, movies)
                store.setPrefs { it.copy(categories = split, media = now) }; nav.push(play); set = true
            }
            if (set && nav.stack.lastOrNull() === play) PlayerScreen(play, nav)
        }
    } }
    /** Swipe's episodes with a remote: right into the title, right again opens them with the focus on the one playing, arrows and OK play another, Back closes them. */
    @Test fun swipeEpisodeSheetRemote() = runComposeUiTest {
        mainClock.autoAdvance = true; val o = Opening(0); next = o; windowless = true
        var play: Screen.Play? = null
        look("swipe-episode-sheet-tv", 0, { s, _ ->
            fun shown(n: Int) = waitUntil(timeoutMillis = 8000) { o.opened.size >= n && o.showing }
            waitUntil(timeoutMillis = 8000) { play != null }; val pl = play!!; val f = pl.feed!!
            shown(1); waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            press(androidx.compose.ui.input.key.Key.DirectionRight); assertTrue(f.inside); Thread.sleep(400); waitForIdle()
            press(androidx.compose.ui.input.key.Key.DirectionRight); Thread.sleep(500); waitForIdle()
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasContentDescription(tr("Episode {1}", 1))).fetchSemanticsNodes().isNotEmpty() }
            shot("swipe-sheet-tv")
            press(androidx.compose.ui.input.key.Key.DirectionRight)
            onNode(isFocused() and hasContentDescription(tr("Episode {1}", 2))).assertExists()
            press(androidx.compose.ui.input.key.Key.DirectionCenter); Thread.sleep(500); waitForIdle()
            waitUntil(timeoutMillis = 5000) { pl.index == 1 }; assertEquals("a2", pl.episodes[1].data); shown(2)
            assertTrue(onAllNodes(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).fetchSemanticsNodes().isEmpty(), "The panel stayed")
            // Open again, Back closes it, still in the title.
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            press(androidx.compose.ui.input.key.Key.DirectionRight); Thread.sleep(500); waitForIdle()
            onNode(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).assertExists()
            runOnIdle { (s.platform as Fake).backs.last()() }; Thread.sleep(500); waitForIdle()
            assertTrue(onAllNodes(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).fetchSemanticsNodes().isEmpty(), "Back didn't close it")
            assertTrue(f.inside, "Back went out of the title too")
            // A remote's own Back key, pressed once, closes it too (it only took the focus off the numbers before).
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            press(androidx.compose.ui.input.key.Key.DirectionRight); Thread.sleep(500); waitForIdle()
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasContentDescription(tr("Episode {1}", 2))).fetchSemanticsNodes().isNotEmpty() }
            press(androidx.compose.ui.input.key.Key.Back); Thread.sleep(500); waitForIdle()
            assertTrue(onAllNodes(hasContentDescription(tr("Episode {1}", 3)) and hasClickAction()).fetchSemanticsNodes().isEmpty(), "one Back didn't close it")
            assertTrue(f.inside, "Back went out of the title too")
        }) { store, nav -> SwipeFeed(store, nav) { play = it } }
    }
    /** Swipe's button: in the middle of a phone's tabs and after Home in a window's rail, only while Home is on Shorts, or always with One Home for everything. */
    @Test fun swipeButton() { for (small in listOf(true, false)) runComposeUiTest {
        area = if (small) 390.dp to 800.dp else 1100.dp to 640.dp; phone = small
        look("swipe-button-${if (small) "phone" else "wide"}", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(room = Room.Glass) }; s.useMedia(Media.Films); repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodes(hasContentDescription(tr("Swipe"))).fetchSemanticsNodes().isEmpty(), "Swipe outside Shorts")
            s.useMedia(Media.Shorts); repeat(6) { Thread.sleep(60); waitForIdle() }
            onNode(hasContentDescription(tr("Swipe"))).assertExists()
            // One Home for everything: none without a Shorts source; there with one, whatever Home's source is.
            s.useMedia(Media.Films); s.setPrefs { it.copy(categories = false) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodes(hasContentDescription(tr("Swipe"))).fetchSemanticsNodes().isEmpty(), "Swipe with no Shorts source")
            val shorts = s.homeSources.first { it.id != s.current?.id }
            s.setPrefs { it.showIn(shorts, Media.Shorts, true) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(s.prefs.sourcesIn(s.homeSources, Media.Shorts).isNotEmpty(), "no Shorts source: ${s.homeSources.map { it.name to s.prefs.mediaOf(it) }}")
            onNode(hasContentDescription(tr("Swipe"))).assertExists()
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /** Snow at Christmas: faint flakes over Home on a phone and a computer (not a TV: phone, without touch) from 1 to 25 December; none after, in July, switched off, or on a TV, even with its full look. */
    @Test fun snowAtChristmas() {
        for ((where, day, off) in listOf(Triple("phone", "2026-12-20", false), Triple("wide", "2026-12-25", false), Triple("wide", "2026-12-26", false), Triple("phone", "2026-07-01", false), Triple("phone", "2026-12-24", true), Triple("tv", "2026-12-24", false))) runComposeUiTest {
            val tv = where == "tv"
            if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else if (where == "wide") { area = 1280.dp to 800.dp; phone = true }
            look("snow-$where-$day${if (off) "-off" else ""}", 0, { s, _ ->
                runBlocking { fill(s) }; s.setPrefs { it.copy(snow = !off, graphics = if (tv) Graphics.Full else it.graphics) }; repeat(6) { Thread.sleep(60); waitForIdle() }
                val shows = onAllNodes(hasTestTag("snow")).fetchSemanticsNodes().isNotEmpty()
                assertEquals(!off && !tv && snowSeason(day), shows, "snow on $where, $day, off=$off")
            }) { s, _ -> (s.platform as Fake).day = day; App(s) }
        }
    }
    /** The Christmas films' row and the days to the 25th only in Movies (someone saw them in Audiobooks): Manga's and Anime's Home have neither. */
    @Test fun christmasFilmsOnlyInMovies() {
        val films = List(8) { Title("Film $it", "movie/$it", TMDB, null, type = "Movie") }
        for (m in listOf(Media.Manga, Media.Anime, Media.Films)) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; touch = true
            look("christmas-in-${m.name}", 0, { s, _ ->
                runBlocking { fill(s) }
                s.setPrefs { it.copy(categories = true, hiddenMedia = emptySet()) }
                runOnIdle { s.useMedia(m) }
                s.explore.fixChristmas(films)
                repeat(8) { Thread.sleep(60); waitForIdle() }
                assertEquals(m, s.prefs.mediaNow)
                val movies = m == Media.Films
                assertEquals(movies, onAllNodesWithText(tr("Christmas films")).fetchSemanticsNodes().isNotEmpty(), "the row in ${m.name}")
                assertEquals(movies, onAllNodes(hasContentDescription(tr("{1} days to Christmas", 5))).fetchSemanticsNodes().isNotEmpty(), "the days in ${m.name}")
            }) { s, _ -> (s.platform as Fake).day = "2026-12-20"; App(s) }
        }
    }

    /** Christmas touches, 1 to 25 December: the films' row and the days everywhere (a TV too, still), the lights, hat and look offer only off a TV;
     *  nothing switched off, nor from the 26th. Pressing a look in the offer takes it and keeps the way back. */
    @Test fun christmasTouches() {
        val films = List(8) { Title("Film $it", "movie/$it", TMDB, null, type = "Movie") }
        for ((where, day, off) in listOf(Triple("phone", "2026-12-20", false), Triple("phone", "2026-12-26", false), Triple("phone", "2026-12-20", true), Triple("tv", "2026-12-20", false))) runComposeUiTest {
            val tv = where == "tv"
            if (!tv) { area = 390.dp to 844.dp; phone = true; touch = true }
            look("christmas-$where-$day${if (off) "-off" else ""}", 0, { s, _ ->
                runBlocking { fill(s) }
                s.explore.fixChristmas(films)
                if (off) s.setPrefs { it.copy(christmas = false) }
                if (tv) s.setPrefs { it.copy(graphics = Graphics.Full) }
                repeat(8) { Thread.sleep(60); waitForIdle() }
                val on = !off && day == "2026-12-20"
                assertEquals(on, onAllNodesWithText(tr("Christmas films")).fetchSemanticsNodes().isNotEmpty(), "the row on $where, $day, off=$off")
                assertEquals(on, onAllNodes(hasContentDescription(tr("{1} days to Christmas", 5))).fetchSemanticsNodes().isNotEmpty(), "the days on $where, $day, off=$off")
                assertEquals(on && !tv, onAllNodes(hasTestTag("lights")).fetchSemanticsNodes().isNotEmpty(), "lights on $where, $day, off=$off")
                assertEquals(on && !tv, onAllNodes(hasTestTag("hat")).fetchSemanticsNodes().isNotEmpty(), "the hat on $where, $day, off=$off")
                assertEquals(on && !tv, onAllNodes(hasTestTag("look offer")).fetchSemanticsNodes().isNotEmpty(), "the offer on $where, $day, off=$off")
                if (on && !tv) {
                    onNode(hasTestTag("look " + "Cranberry")).performClick(); waitForIdle()
                    assertEquals(Room.Cranberry, s.prefs.room, "Cranberry taken"); assertEquals(Room.Ink, s.prefs.roomBack, "the way back kept"); assertTrue(s.prefs.christmasOffered)
                    runOnIdle { s.endChristmasLook() }; waitForIdle()
                    assertEquals(Room.Ink, s.prefs.room, "the look from before comes back")
                }
            }) { s, _ -> (s.platform as Fake).day = day; App(s) }
        }
    }

    /** The 25th, off a TV: Merry Christmas once, with the profile's name; Thanks keeps the year, so it is said once. */
    @Test fun christmasGreeting() = runComposeUiTest {
        area = 390.dp to 844.dp; phone = true; touch = true
        look("christmas-greeting", 0, { s, _ ->
            runBlocking { fill(s) }
            s.explore.fixChristmas(List(8) { Title("Film $it", "movie/$it", TMDB, null, type = "Movie") })
            repeat(8) { Thread.sleep(60); waitForIdle() }
            onNode(hasTestTag("greeting")).assertExists()
            assertTrue(onAllNodesWithText(tr("Merry Christmas, {1}!", s.profile.label)).fetchSemanticsNodes().isNotEmpty(), "the greeting with the name")
            onNodeWithText(tr("Thanks")).performClick(); waitForIdle()
            assertEquals(2026, s.prefs.greetedYear)
            repeat(4) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodes(hasTestTag("greeting")).fetchSemanticsNodes().isEmpty(), "said once")
        }) { s, _ -> (s.platform as Fake).day = "2026-12-25"; App(s) }
    }

    /** The languages asked as the app first starts: on a TV, a phone and a small phone on its side, whole in Tamil (long), Chinese and Arabic. */
    @Test fun languageChoice() { try {
        for ((where, w, h) in listOf(Triple("tv", 960.dp, 540.dp), Triple("phone", 390.dp, 844.dp))) for (lang in listOf("en", "ta", "zh", "ar", "my")) runComposeUiTest {
            area = w to h; phone = where == "phone"; touch = phone; unspoken = true; unasked = true
            look("languages-$where-$lang", 0, { s, _ ->
                s.chooseLanguages(Languages(lang, subtitlesFor(lang))); repeat(8) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Choose your language")).assertIsDisplayed(); onNodeWithText(tr("Continue to the app")).assertIsDisplayed()
                onNode(hasText(tr("App language")) and hasText(appLanguages.getValue(lang))).assertIsDisplayed()
            }) { s, _ -> CompositionLocalProvider(LocalWide provides (where == "tv")) { App(s) } }
        }
    } finally { runBlocking { Lang.use("en") } } }
    /** A profile's page and each of its panels, on a phone and in a wide window. */
    @Test fun profileParts() { try {
        for (where in listOf("phone", "wide")) for (lang in listOf("en", "ta", "zh", "ar")) for (p in listOf(null, "Profile picture", "Background", "Lock", "Extensions")) { if (p != null && lang == "ar") continue; runComposeUiTest {
            val small = where == "phone"; area = if (small) 390.dp to 844.dp else 960.dp to 540.dp; phone = small; touch = small
            look("profile-part-$where-$lang-${p ?: "page"}", 0, { s, _ -> family(s); runBlocking { Lang.use(lang) }; repeat(10) { Thread.sleep(60); waitForIdle() }
                if (p == null) { onNodeWithText(tr("App language")).assertIsDisplayed(); onNodeWithText(tr("Save")).assertIsDisplayed() }
                else { (if (p == "Profile picture") onNode(hasContentDescription(tr(p))) else onAllNodesWithText(tr(p))[0]).performClick(); repeat(10) { Thread.sleep(60); waitForIdle() } }
            }) { s, nav -> if (s.profiles.size > 1) CompositionLocalProvider(LocalWide provides !small, androidx.compose.ui.platform.LocalLayoutDirection provides (if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr)) { remember(nav.peek, s.prefs) { Ink.use(nav.peek?.let { (r, a) -> s.prefs.copy(room = r, accent = a) } ?: s.prefs) }; EditProfile(s.profiles[if (p == "Lock") 1 else 2].id, nav) } }
        } }
    } finally { runBlocking { Lang.use("en") }; Ink.use(Prefs()) } }

    /** The same in Pink, a light look, on a phone upright and held sideways: the light at its top without an edge, a profile with no lock, and Delete profile in the middle, in red. */
    @Test fun profilePink() { try {
        for (up in listOf(true, false)) for (p in listOf(null, "Delete profile", "Profile picture", "Background", "Lock")) runComposeUiTest {
            area = if (up) 440.dp to 956.dp else 956.dp to 440.dp; phone = true; touch = true
            look("profile-pink-${if (up) "up" else "side"}-${p ?: "page"}", 0, { s, _ -> family(s); runBlocking { s.saveProfile(null, "Felicia", 30, Room.Pink, Accent.Pink, null, false, false, null, if (p == "Profile picture") s.keepPhoto(choosePhoto(gif(picture(300, 200, java.awt.Color.ORANGE)))!!) else null) }; repeat(10) { Thread.sleep(60); waitForIdle() }
                when (p) {
                    null -> onNodeWithText("Save").assertIsDisplayed()
                    "Delete profile" -> onNodeWithText(p).performScrollTo().assertIsDisplayed()
                    else -> { (if (p == "Profile picture") onNode(hasContentDescription(p)) else onAllNodesWithText(p)[0].performScrollTo()).performClick() }
                }
                repeat(10) { Thread.sleep(60); waitForIdle() }
            }) { s, nav -> if (s.profiles.size > 3) CompositionLocalProvider(LocalWide provides !up) { remember(nav.peek, s.prefs) { Ink.use(nav.peek?.let { (r, a) -> s.prefs.copy(room = r, accent = a) } ?: s.prefs) }; EditProfile(s.profiles.last().id, nav) } }
        }
    } finally { Ink.use(Prefs()) } }

    /** A TV asked which look it is to have, as it starts: in English, Tamil (long) and Chinese, the two cards whole. */
    @Test fun lookChoice() {
        for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            runBlocking { Lang.use(lang) }; unasked = true
            look("look-choice-$lang", 0, { _, _ ->
                runBlocking { Lang.use(lang) }; repeat(6) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("How should Streamlah look on this TV?")).assertIsDisplayed()
                onNodeWithText(tr("Smooth")).assertIsDisplayed(); onNodeWithText(tr("Full look")).assertIsDisplayed()
                onNodeWithText(tr("Recommended")).assertIsDisplayed()
            }) { s, _ -> App(s) }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * A computer's window stopped: StreamLah's own page, not Java's box. Something went wrong (Restart focused, Copy report, Save
     * logs, the report folded until opened) and Updated while open (Restart, Close), in English, Arabic (from the right) and Tamil.
     */
    @Test fun faultPage() {
        val e = IllegalStateException("Expected a list here")
        val stops = listOf(FaultKind.Wrong to Fault(FaultKind.Wrong, faultReport(e, "Streamlah 1.3.0 · Mac OS X 27.2 · aarch64")), FaultKind.Updated to Fault(FaultKind.Updated, "Streamlah 1.3.0"))
        for (lang in listOf("en", "ar", "ta")) for ((kind, f) in stops) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            var restarted = 0; var closed = 0; var copied = 0
            look("fault-${kind.name.lowercase()}-$lang", 0, { _, _ ->
                runBlocking { Lang.use(lang) }; repeat(4) { Thread.sleep(60); waitForIdle() }
                val updated = kind == FaultKind.Updated
                onNodeWithText(if (updated) tr("Streamlah was updated while it was open") else tr("Something went wrong")).assertIsDisplayed()
                onNodeWithTag("restart", true).assertIsFocused()
                // A keyboard's or remote's Right goes to the next button, Left back (the other way round in Arabic, laid out from the right).
                val (on, off) = androidx.compose.ui.input.key.Key.DirectionRight to androidx.compose.ui.input.key.Key.DirectionLeft
                val (next, back) = if (lang == "ar") off to on else on to off
                onNodeWithTag("restart", true).performKeyInput { pressKey(next) }; waitForIdle()
                onNodeWithTag(if (updated) "close" else "copy", true).assertIsFocused()
                onNodeWithTag(if (updated) "close" else "copy", true).performKeyInput { pressKey(back) }; waitForIdle()
                onNodeWithTag("restart", true).assertIsFocused()
                if (updated) { onAllNodesWithTag("copy", true).assertCountEquals(0); onAllNodesWithTag("report", true).assertCountEquals(0) }
                else {
                    onNodeWithText(tr("Copy report")).assertIsDisplayed(); onNodeWithText(tr("Save the log")).assertIsDisplayed()
                    onAllNodesWithTag("report-text", true).assertCountEquals(0)
                    onNodeWithTag("report", true).performClick(); waitForIdle()
                    onNodeWithTag("report-text", true).assertIsDisplayed()
                    onNodeWithTag("copy", true).performClick(); waitForIdle(); assertEquals(1, copied)
                    onNodeWithText(tr("Copied")).assertIsDisplayed()
                }
                onNodeWithTag("restart", true).performClick(); waitForIdle(); assertEquals(1, restarted)
                if (updated) { onNodeWithTag("close", true).performClick(); waitForIdle(); assertEquals(1, closed) }
            }) { _, _ -> FaultPage(f, { restarted++ }, { closed++ }, { copied++; true }, { it() }) }
        }
        runBlocking { Lang.use("en") }
    }
    /** Paused a while, untouched: what is playing over the picture, in place of the controls. */
    @Test fun resting() = runComposeUiTest { mainClock.autoAdvance = true; next = Still(300_000).also { it.playing = false }; look("player-resting", 300_000, { _, _ ->
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Pirate Hunter").assertExists(); onNodeWithText("S1 E2").assertExists()
        if (System.getenv("LOOKS") != null) repeat(10) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps.map { it.copy(plot = "Luffy meets Zoro, a swordsman the navy has tied up in its yard, and asks him to join his crew. Captain Morgan's son has other plans.") }, 1, 0) }, nav) } }
    /** Android's player: not playing a moment while it loads where a seek went, though it is to play. */
    private class Loads(val s: Still) : Player by s { override val going = true; override fun seekExactly(ms: Long) = seekTo(ms); override fun seekTo(ms: Long) { s.seekTo(ms); s.playing = false; Thread { Thread.sleep(300); s.playing = true }.start() } }
    /** A seek with the controls away (left or right) shows the line of time alone and its time, not the controls: while playing (the loading after it brings nothing up) and from the paused screen. */
    @Test fun seekGlance() {
        for (paused in listOf(false, true)) runComposeUiTest {
            mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = !paused }; next = if (paused) still else Loads(still)
            look("player-seek-glance-${if (paused) "paused" else "playing"}", 300_000, { _, _ ->
                fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
                if (paused) waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
                else { waitUntil(timeoutMillis = 8000) { still.showing && onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; repeat(5) { Thread.sleep(100); waitForIdle(); assertFalse(up(), "The controls came up as it began to play") } }
                for (i in 1..2) {
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
                    waitUntil(timeoutMillis = 3000) { onAllNodesWithText("/  23:50", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    repeat(12) { Thread.sleep(100); waitForIdle(); assertFalse(up(), "The controls came up with seek $i"); assertTrue(onAllNodesWithText("You're watching").fetchSemanticsNodes().isEmpty()) }
                    runCatching { waitUntil(timeoutMillis = 3000) { still.positionMs == 300_000L + i * 10_000 } }.onFailure { fail("Seek $i: at ${still.positionMs}") }
                }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
    }
    /**
     * Swiped sideways on a phone, what is there rides over the line's knob (its picture where the player makes them, its time, how far that is),
     * with no box at the top, the controls and the subtitles out of the way; held still it stays, and let go the video goes there and it leaves.
     */
    @Test fun swipeSeekRides() { for (where in listOf("plain", "picture", "upright", "start", "end")) runComposeUiTest {
        mainClock.autoAdvance = true; phone = true; touch = true; area = if (where == "upright") 390.dp to 844.dp else 844.dp to 390.dp
        val at = when (where) { "start" -> 5_000L; "end" -> 1_380_000L; else -> 600_000L }
        val still = Still(at); var hidden = false; var near = -1L; var exact = -1L
        val inner: Player = object : Player by still { @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE") override fun hideSubtitles(off: Boolean) { hidden = off }
            override fun seekTo(ms: Long) { near = ms; still.seekTo(ms) }; override fun seekExactly(ms: Long) { exact = ms; still.seekTo(ms) } }
        val seen = Previewed(at, still)
        val p: Player = if (where == "plain") inner else object : Player by inner, Previews by seen {}; next = p
        look("player-swipe-seek-$where", at, { _, _ ->
            fun said(t: String) = onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
            fun bars() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
            waitUntil(timeoutMillis = 8000) { still.showing }; Thread.sleep(300); waitForIdle()
            // The controls up as it begins: they make way.
            // (Tapped again, not so soon as to be a double tap, where the first came before the player heard it.)
            for (i in 1..8) { if (bars()) break; onRoot().performTouchInput { down(center); up() }; Thread.sleep(500); waitForIdle() }; assertTrue(bars(), "No controls")
            val back = where == "end"; val first = still.positionMs
            onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, height * .4f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(width * if (back) -.02f else .02f, 0f)) } }
            waitUntil(timeoutMillis = 3000) { onAllNodesWithText(if (back) "−0:" else "+0:", substring = true).fetchSemanticsNodes().isNotEmpty() }
            // Held still for longer than the line stays by itself.
            repeat(15) { Thread.sleep(100); waitForIdle() }
            assertTrue(onAllNodesWithText(if (back) "−0:" else "+0:", substring = true).fetchSemanticsNodes().size == 1, "It left while held, or is said twice")
            assertFalse(bars(), "The controls stayed"); assertTrue(hidden, "The subtitles stayed")
            assertFalse(said("Next") || said("Skip intro"), "A button lies over the time")
            assertEquals(first, still.positionMs, "It moved before it was let go")
            if (where != "plain") assertTrue(seen.previewMs >= 0, "No picture asked for")
            assertEquals(where != "end", runCatching { onNodeWithText("23:50").assertIsDisplayed() }.isSuccess, "How long all of it is, but where the time is there")
            shot("player-swipe-seek-$where-held")
            val told = onAllNodesWithText(":", substring = true).fetchSemanticsNodes().flatMap { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }.map { it.text }.single { it != "23:50" && it[0].isDigit() }
            onRoot().performTouchInput { up() }
            waitUntil(timeoutMillis = 3000) { still.positionMs != first }; assertEquals(told, clock(still.positionMs), "Not where it said")
            assertEquals(still.positionMs, exact, "Not asked for exactly"); assertEquals(-1L, near, "The nearest whole picture was asked for")
            waitUntil(timeoutMillis = 3000) { !said("23:50") && onAllNodesWithText("0:2", substring = true).fetchSemanticsNodes().isEmpty() }; assertFalse(hidden, "The subtitles didn't come back"); assertFalse(bars())
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    } }
    /** A phone's double tap, the controls away or up: the line of time alone, how far on its knob, more taps adding to it; the controls gone. A tap brings them back. */
    @Test fun doubleTapGlance() { for (shown in listOf(false, true)) runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(300_000); next = still; phone = true; touch = true; area = 844.dp to 390.dp
        look("player-double-tap-${if (shown) "shown" else "away"}", 300_000, { _, _ ->
            fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
            fun tap(x: Float) = onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width * x, height * .3f)) }
            waitUntil(timeoutMillis = 8000) { still.showing }; Thread.sleep(600); waitForIdle()
            // Brought up and put away once first: drawn the first time they take longer here than a double tap has.
            repeat(2) { val was = up(); tap(.85f); waitUntil(timeoutMillis = 3000) { up() != was }; Thread.sleep(500); mainClock.advanceTimeBy(400); waitForIdle() }
            if (up() != shown) { tap(.85f); waitUntil(timeoutMillis = 3000) { up() == shown } }
            Thread.sleep(1200); mainClock.advanceTimeBy(400); waitForIdle(); assertEquals(shown, up())
            onRoot().performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .85f, height * .3f)) }; waitForIdle()
            onNodeWithText("+10").assertExists(); assertFalse(up(), "The controls are up after a double tap")
            // The test's own clock hardly moves by itself: a tap within 40 ms of the last is taken for a bounce.
            mainClock.advanceTimeBy(100); tap(.85f); waitForIdle(); onNodeWithText("+20").assertExists(); assertFalse(up())
            if (System.getenv("LOOKS") != null) return@look
            waitUntil(timeoutMillis = 4000) { still.positionMs == 320_000L && onAllNodesWithText("+20").fetchSemanticsNodes().isEmpty() }; assertFalse(up())
            onRoot().performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .15f, height * .3f)) }; waitForIdle()
            onNodeWithText("−10").assertExists(); Thread.sleep(1500); waitForIdle(); assertFalse(up())
            tap(.85f); waitUntil(timeoutMillis = 3000) { up() }
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    } }
    /** A wide video on a phone: a thumb resting as the other finger swipes the sound up is no zoom; two fingers pinched apart are. */
    @Test fun pinchOnlyZooms() = runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(300_000); next = still; phone = true; touch = true; area = 844.dp to 390.dp
        look("player-pinch", 300_000, { _, _ ->
            waitUntil(timeoutMillis = 8000) { still.showing }; Thread.sleep(300); waitForIdle()
            fun zoomed() = onAllNodesWithText("Zoom", substring = true).fetchSemanticsNodes().isNotEmpty()
            onRoot().performTouchInput {
                down(0, androidx.compose.ui.geometry.Offset(width * .8f, height * .7f)); moveBy(0, androidx.compose.ui.geometry.Offset(0f, -20f))
                down(1, androidx.compose.ui.geometry.Offset(width * .02f, height * .5f)); repeat(8) { moveBy(0, androidx.compose.ui.geometry.Offset(0f, -20f)) }; up(0); up(1)
            }
            repeat(5) { Thread.sleep(100); waitForIdle(); assertFalse(zoomed(), "Zoomed by a thumb and a swipe") }
            onRoot().performTouchInput { pinch(center - androidx.compose.ui.geometry.Offset(30f, 0f), center - androidx.compose.ui.geometry.Offset(250f, 0f), center + androidx.compose.ui.geometry.Offset(30f, 0f), center + androidx.compose.ui.geometry.Offset(250f, 0f)) }
            waitUntil(timeoutMillis = 3000) { zoomed() }
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** A television's remote, the controls away: pictures are made ready as it plays, and a press shows that of where it goes to. */
    @Test fun remotePreview() = runComposeUiTest { mainClock.autoAdvance = true; val p = Previewed(600_000); next = p; windowless = true; look("player-remote-preview", 600_000, { _, _ ->
        waitUntil(timeoutMillis = 8000) { p.readied }
        assertEquals(-1L, p.previewMs)
        waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
        waitUntil(timeoutMillis = 4000) { p.previewMs > 600_000 }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** Back on a button of a television's bar puts the controls away at the first press, from the button that plays and from others, playing or
     *  paused (Telegram 2364: it took the focus off the button and put it back, press after press); only the next Back is the player's to leave with. */
    @Test fun backFromTheBar() = runComposeUiTest { mainClock.autoAdvance = true; val p = Still(600_000); next = p; windowless = true
        val key = androidx.compose.ui.input.key.Key
        look("player-back-from-bar", 600_000, { s, _ -> val fake = s.platform as Fake
            fun shown() = onAllNodesWithContentDescription("Subtitles").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText("Subtitles").fetchSemanticsNodes().isNotEmpty()
            fun press(k: androidx.compose.ui.input.key.Key) { waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
            for ((along, paused) in listOf(0 to false, 2 to false, 0 to true)) {
                waitUntil(timeoutMillis = 8000) { !shown() }
                val video = onAllNodes(isFocused()).fetchSemanticsNodes().first().id
                press(key.DirectionDown); waitUntil(timeoutMillis = 4000) { shown() && onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.id.let { it != null && it != video } }
                repeat(along) { press(key.DirectionRight) }
                if (paused) { press(key.DirectionCenter); assertFalse(p.playing, "OK on the bar's Play didn't pause") }
                // A quick press, let go before the page draws again: counted as the remote being used, it brought the controls back as they went.
                mainClock.autoAdvance = false; onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(key.Back, 1) }; mainClock.autoAdvance = true; waitForIdle(); Thread.sleep(300); waitForIdle()
                waitUntil("Back left the controls up ($along along, paused $paused)", 1500) { !shown() }
                assertEquals(0, fake.left, "Back from the bar left the player")
                // The keys are the player's again.
                waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.id == video }
            }
            press(key.Back); assertEquals(1, fake.left, "Back with the controls away is for leaving")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** Back in a panel opened from a television's bar closes it at the first press, wherever in it the focus is (as the bar's own, Telegram 2364). */
    @Test fun backFromAPanel() = runComposeUiTest { mainClock.autoAdvance = true; next = Still(600_000); windowless = true
        val key = androidx.compose.ui.input.key.Key
        look("player-back-from-panel", 600_000, { s, _ -> val fake = s.platform as Fake
            fun open() = onAllNodesWithText("Playback speed").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("Audio").fetchSemanticsNodes().isNotEmpty()
            fun press(k: androidx.compose.ui.input.key.Key) { waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
            for (down in listOf(0, 2)) {
                press(key.Menu); waitUntil("The panel didn't open", 4000) { open() }; Thread.sleep(1300); waitForIdle()
                repeat(down) { press(key.DirectionDown) }
                press(key.Back); waitUntil("Back left the panel open ($down down)", 1500) { !open() }
                assertEquals(0, fake.left); Thread.sleep(1300); waitForIdle()
            }
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The mouse over the line of time: a picture of that moment above it, and its time. */
    @Test fun preview() = runComposeUiTest { mainClock.autoAdvance = true; val p = Previewed(600_000); next = p; look("player-preview", 600_000, { s, _ ->
        wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty() }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height - 200f)); for (y in (height - 200)..(height - 40) step 4) moveTo(androidx.compose.ui.geometry.Offset(width * .3f, y.toFloat())) }
        waitUntil(timeoutMillis = 4000) { p.previewMs >= 0 }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height * 463f / 540)) }
        waitUntil(timeoutMillis = 4000) { abs(p.previewMs - 1_430_000 * .3) < 60_000 }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    @Test fun credits() = runComposeUiTest { look("player-credits", 1_300_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The controls over a playing video: each thing to choose by its picture alone in one bar below, then with its name once names are chosen (Settings → Player), on a phone lying down in a long language and a short one, and on a computer. */
    @Test fun playerBar() { for (lang in listOf("en", "ta", "zh", "desk")) runComposeUiTest {
        mainClock.autoAdvance = true
        val desk = lang == "desk"; val l = if (desk) "en" else lang
        runBlocking { Lang.use(l) }; if (!desk) { area = 844.dp to 390.dp; phone = true }
        look("player-bar-$lang", 300_000, { s, _ -> runBlocking { Lang.use(l) }; wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithContentDescription(Panel.Quality.label).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(Panel.Quality.label).assertDoesNotExist(); onNodeWithContentDescription(tr("Subtitles")).assertExists()
            s.setPrefs { it.copy(buttonNames = true) }; wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText(Panel.Quality.label).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Subtitles")).assertExists(); onNodeWithText(tr("Episodes")).assertExists(); onNodeWithText(tr("Time by speech")).assertExists()
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** The controls as each person likes them (Settings → Player → Controls; Fallingsky on Discord): gentle or no shading, the buttons on glass grouped or each on its own,
     *  and the person's own bars, on a phone lying down, a computer and a television; what is on no bar is not drawn, what is on one is. */
    /** The Controls tab's preview lays its top bar out as the player does: the title at the left, the buttons at the right; under the title on a narrow screen. */
    @Test fun controlsPreviewTop() {
        val own = ButtonBars(listOf("Minimise", "Bookmark", "Cast", "Party", "Lock"), listOf("Rewind", "Play", "Ahead"), listOf("Play", "Previous", "Next", "Time", "Subtitles", "Quality", "More", "Full"))
        for ((name, wide) in listOf("controls-preview-wide" to true, "controls-preview-narrow" to false)) runComposeUiTest { area = if (wide) 960.dp to 300.dp else 390.dp to 260.dp
            look(name, 0) { s, _ -> CompositionLocalProvider(LocalWide provides wide) { ControlsPreview(s.prefs.copy(playerBars = own), if (wide) BarsKind.Desk else BarsKind.Touch, true, Modifier.padding(12.dp)) } }
            val title = onNodeWithText(tr("Title")).fetchSemanticsNode().boundsInRoot; val badge = onNodeWithText(tr("Preview")).fetchSemanticsNode().boundsInRoot
            assertTrue(title.left < 120f, "the title at the left"); assertTrue(badge.top > 100f, "the badge clear of the top bar")
        }
    }
    @Test fun playerLooks() {
        val own = Bars(listOf(Ctl.Minimise, Ctl.Lock), listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead), listOf(Ctl.Time, Ctl.Skip, Ctl.Previous, Ctl.Next, Ctl.Clock, Ctl.Subtitles, Ctl.Audio, Ctl.More))
        val tvOwn = Bars(emptyList(), emptyList(), listOf(Ctl.Play, Ctl.Rewind, Ctl.Ahead, Ctl.Time, Ctl.Subtitles, Ctl.Audio, Ctl.More))
        data class Case(val name: String, val where: String, val f: (Prefs) -> Prefs)
        for (c in listOf(
            Case("phone-standard", "phone") { it }, Case("phone-clock", "phone") { it.withClock(true) }, Case("phone-gentle-grouped", "phone") { it.copy(controlShade = Shade.Soft, buttonGround = ButtonGround.Grouped) },
            Case("phone-none-separate", "phone") { it.copy(controlShade = Shade.None, buttonGround = ButtonGround.Separate) },
            Case("phone-own", "phone") { it.copy(controlShade = Shade.Own, shadeLevel = 30, buttonGround = ButtonGround.Grouped).withBars(own, BarsKind.Touch) },
            Case("desk-gentle-grouped", "desk") { it.copy(controlShade = Shade.Soft, buttonGround = ButtonGround.Grouped) },
            Case("desk-none", "desk") { it.copy(controlShade = Shade.None) },
            Case("tv-own-separate", "tv") { it.copy(controlShade = Shade.Soft, buttonGround = ButtonGround.Separate).withBars(tvOwn, BarsKind.Tv) },
        )) runComposeUiTest {
            mainClock.autoAdvance = true
            when (c.where) { "phone" -> { area = 844.dp to 390.dp; phone = true; touch = true }; "tv" -> windowless = true; else -> {} }
            look("player-looks-${c.name}", 300_000, { s, _ ->
                s.setPrefs(c.f)
                when (c.where) {
                    "phone" -> { Thread.sleep(600); waitForIdle(); onRoot().performTouchInput { click(center) } }
                    // A remote: Down brings the controls, and comes to the bar on the button that plays.
                    "tv" -> { waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
                        repeat(2) { onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle(); Thread.sleep(200) } }
                    else -> wake()
                }
                waitUntil(timeoutMillis = 8000) { onAllNodesWithContentDescription(tr("Subtitles")).fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText(tr("Subtitles")).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(300); waitForIdle()
                when (c.name) {
                    "phone-own" -> { onNodeWithContentDescription(tr("Lock")).assertExists(); onNodeWithContentDescription(tr("Watch party")).assertDoesNotExist(); onNodeWithContentDescription(tr("Quality")).assertDoesNotExist(); onNodeWithContentDescription(tr("Previous episode")).assertExists(); onNodeWithContentDescription(tr("{1} seconds ahead", 85)).assertExists() }
                    "tv-own-separate" -> { onNodeWithContentDescription(tr("Watch party")).assertDoesNotExist() }
                    "phone-standard" -> { onNodeWithContentDescription(tr("Watch party")).assertExists(); onNodeWithContentDescription(tr("Quality")).assertExists(); onNodeWithContentDescription(tr("{1} seconds ahead", 85)).assertDoesNotExist() }
                    else -> {}
                }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
    }
    /** Issue 36: the controls drawn bigger on a tablet (130%), Mute put on its top bar, in Tamil (long) and Chinese; and a television's at 130% with Mute on its bar.
     *  Pressed, Mute says Unmute and the player is muted; the Not shown list doesn't put it in More. */
    /** A live stream's player: a channel has no line of time, no seconds back and ahead, no speed; one that can be gone back in has them, and says how far behind it is; pressed, Live is live again. */
    @Test fun liveControls() {
        for ((where, lang, back) in listOf(Triple("phone", "en", false), Triple("phone", "ta", true), Triple("tall", "zh", true), Triple("tall", "en", false), Triple("tv", "en", true), Triple("tv", "ta", false), Triple("desk", "en", true))) runComposeUiTest {
            mainClock.autoAdvance = true; runBlocking { Lang.use(lang) }
            val tv = where == "tv"; val finger = where == "phone" || where == "tall"
            if (tv) windowless = true else if (finger) { area = if (where == "tall") 390.dp to 800.dp else 844.dp to 390.dp; phone = true; touch = true }
            val still = Still(if (back) 3_000_000 else 20_000); var moved = -1L
            next = object : Player by still { override val live = true; override val durationMs = if (back) 3_600_000L else 39_000L; override val liveEdgeMs get() = durationMs - 18_000
                override fun seekTo(ms: Long) { moved = ms; still.positionMs = ms }; override fun seekExactly(ms: Long) = seekTo(ms) }
            look("player-live-$where-$lang-${if (back) "back" else "edge"}", 0, { s, _ ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(400); waitForIdle()
                if (finger) onRoot().performTouchInput { click(center) } else if (tv) { onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) } } else wake()
                waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Live")).fetchSemanticsNodes().isNotEmpty() }
                val lag = "−" + clock(582_000)
                if (back) onNodeWithText(lag, useUnmergedTree = true).assertExists() else onAllNodesWithText("−", substring = true).assertCountEquals(0)
                onAllNodesWithText("/", substring = true).assertCountEquals(0)
                if (!tv) for (tip in listOf(tr("{1} seconds back", s.prefs.step), tr("{1} seconds ahead", s.prefs.step))) onAllNodesWithContentDescription(tip).assertCountEquals(if (back) 1 else 0)
                shot("player-live-$where-$lang-${if (back) "back" else "edge"}-bar")
                if (!back) { if (tv) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.MediaFastForward) }; waitForIdle(); Thread.sleep(900); waitForIdle() }; assertEquals(-1L, moved, "nowhere to go") }
                else if (!tv) { onNodeWithText(tr("Live")).performClick(); waitForIdle(); assertEquals(3_582_000L, moved); waitUntil(timeoutMillis = 4000) { onAllNodesWithText(lag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
                    // Always near its end, a live stream has no next one coming by itself.
                    Thread.sleep(600); waitForIdle(); onAllNodesWithText(tr("Play now")).assertCountEquals(0) }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
        runBlocking { Lang.use("en") }
    }
    @Test fun playerSizedMute() {
        for ((lang, where) in listOf("ta" to "tablet", "zh" to "tablet", "en" to "tablet-100", "en" to "tv")) runComposeUiTest {
            mainClock.autoAdvance = true
            runBlocking { Lang.use(lang) }
            val tv = where == "tv"
            if (tv) windowless = true else { area = 1280.dp to 800.dp; phone = true; touch = true }
            val kind = if (tv) BarsKind.Tv else BarsKind.Touch
            look("player-sized-$lang-$where", 300_000, { s, _ ->
                s.setPrefs { p -> p.copy(turning = p.turning.copy(controlSize = if (where == "tablet-100") 100 else 130)).withBars(barsOf(p, kind, true).moved(Ctl.Mute, if (tv) ControlBar.Bottom else ControlBar.Top), kind) }
                if (tv) { waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
                    repeat(2) { onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle(); Thread.sleep(200) } }
                else { Thread.sleep(600); waitForIdle(); onRoot().performTouchInput { click(center) } }
                waitUntil(timeoutMillis = 8000) { onAllNodesWithContentDescription(tr("Mute")).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(300); waitForIdle()
                if (!tv) {
                    val back = onNodeWithContentDescription(tr("Back")).fetchSemanticsNode().boundsInRoot
                    // Drawn 30% bigger.
                    val dp = back.width / density.density; println("Back $where: $dp dp")
                    assertTrue(if (where == "tablet-100") dp < 56f else dp >= 60f, "Back's size: $dp")
                    onNodeWithContentDescription(tr("Mute")).performClick(); waitForIdle()
                    waitUntil(timeoutMillis = 4000) { onAllNodesWithContentDescription(tr("Unmute")).fetchSemanticsNodes().isNotEmpty() }
                }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
        runBlocking { Lang.use("en") }
    }
    /** On a computer where a click brings the controls (Settings, Player, Mouse and keys; asked on Discord): the mouse moving leaves them away, a click brings them up and another
     *  takes them away, the video playing on throughout; moving over them keeps them. As the mouse moves, they come up as before. */
    @Test fun clickControls() = runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = true }; next = still
        look("player-click-controls", 300_000, { s, _ ->
            fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
            s.setPrefs { it.copy(clickControls = true) }
            wake(); repeat(6) { Thread.sleep(100); waitForIdle(); assertFalse(up(), "The mouse moving brought the controls up") }
            val at = androidx.compose.ui.geometry.Offset(300f, 200f)
            onRoot().performMouseInput { click(at) }
            waitUntil(timeoutMillis = 4000) { up() }; assertTrue(still.playing, "A click paused it")
            // The mouse moving over them for longer than they stay by themselves: still up.
            repeat(10) { i -> onRoot().performMouseInput { moveTo(at + androidx.compose.ui.geometry.Offset(i * 3f, 0f)) }; Thread.sleep(400); waitForIdle() }
            assertTrue(up(), "They went from under a moving mouse")
            Thread.sleep(500); onRoot().performMouseInput { click(at) }
            waitUntil(timeoutMillis = 4000) { !up() }; assertTrue(still.playing, "A click paused it")
            // Paused, the sign in the middle plays it when clicked (a click elsewhere on the picture only brings or hides the controls).
            runOnIdle { still.playing = false }; Thread.sleep(500); onRoot().performMouseInput { click(at) }; waitUntil(timeoutMillis = 4000) { up() }
            onRoot().performMouseInput { click(center) }
            waitUntil(timeoutMillis = 4000) { still.playing }
            s.setPrefs { it.copy(clickControls = false) }; Thread.sleep(500); waitForIdle()
            onRoot().performMouseInput { moveTo(at + androidx.compose.ui.geometry.Offset(40f, 40f)); moveTo(at + androidx.compose.ui.geometry.Offset(44f, 44f)) }
            waitUntil(timeoutMillis = 4000) { up() }
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** A computer's Mouse and keys (Settings, Player): how the controls come up, and every key of the player's, in a long language and a short one. */
    @Test fun mouseAndKeys() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        look("player-mouse-keys-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Mouse and keys")).performClick(); waitForIdle()
            onNodeWithText(tr("Hover or click for the controls")).assertExists(); onNodeWithText(tr("On hover")).assertExists()
            onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Lock or unlock"))); waitForIdle()
        }) { _, nav -> PlayerSettings(nav) }
    }; runBlocking { Lang.use("en") } }
    /** What is in it as a film starts (Settings → Player): one pill of the player's glass, its rating lit, then each kind and how much by three dots, said whole to a screen reader; in a long language and a short one. */
    @Test fun startAdvice() { for (lang in listOf("en", "ta", "zh", "ar")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 844.dp to 390.dp; phone = true
        look("start-advice-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }
            onNodeWithContentDescription("${tr("Age rating")} · PG-13").assertExists()
            onNodeWithContentDescription("${tr("Frightening scenes")} · ${tr("Severe")}").assertExists() }) { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF1A1424)).padding(start = 24.dp, top = 32.dp)) {
            RatingPill("PG-13", listOf("NUDITY" to 1, "VIOLENCE" to 2, "PROFANITY" to 1, "ALCOHOL" to 1, "FRIGHTENING" to 3), Modifier.widthIn(max = 640.dp)) } }
    }; runBlocking { Lang.use("en") } }
    /** The same pill opening: a moment in, the rating and the glass part of the way; the last kinds not yet come. */
    @Test fun startAdviceOpening() = runComposeUiTest {
        area = 844.dp to 200.dp; phone = true
        look("start-advice-opening", 0, { _, _ -> waitForIdle() }) { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF1A1424)).padding(start = 24.dp, top = 32.dp)) {
            RatingPill("PG", listOf("VIOLENCE" to 2, "PROFANITY" to 1, "ALCOHOL" to 1, "FRIGHTENING" to 2), shown = { .35f }) } }
    }
    /** In the player's bar under the title, the same pill (as another app does, the owner): each kind by three dots, said whole to a screen reader; a phone upright wraps it. */
    @Test fun barAdvice() { for (lang in listOf("en", "ta", "zh", "ar")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = if (narrow) 390.dp to 300.dp else 844.dp to 300.dp; phone = true
        look("bar-advice-$lang${if (narrow) "-narrow" else ""}", 0, { _, _ -> runBlocking { Lang.use(lang) }; mainClock.advanceTimeBy(2000); waitForIdle()
            onNodeWithContentDescription("${tr("Frightening scenes")} · ${tr("Severe")}").assertExists()
            onNodeWithContentDescription("${tr("Nudity")} · ${tr("Mild")}").assertExists() }) { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF1A1424)).padding(24.dp)) {
            RatingPill("R", listOf("NUDITY" to 1, "VIOLENCE" to 2, "PROFANITY" to 1, "ALCOHOL" to 1, "FRIGHTENING" to 3)) } }
    }; runBlocking { Lang.use("en") } }
    /** Paused a while on a film: its facts as the controls say them (year, length, what it is), its rating pill, its story, where it is of how long, how much is left and the key that carries on; the rating in its box where there is no pill. In a long language and a short one. */
    @Test fun restingFilm() { for (lang in listOf("en", "ta", "zh")) for (pill in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 1280.dp to 720.dp; phone = true
        val film = Title("Inception", "movie/27205", TMDB, type = "Movie", year = 2010)
        val d = Details(film, "Cobb, a skilled thief who commits corporate espionage by infiltrating the subconscious of his targets, is offered a chance to regain his old life as payment for a task considered to be impossible.", null, emptyList(), 148, "m1", emptyList(), emptyList())
        val advice = if (pill) listOf("VIOLENCE" to 2, "PROFANITY" to 1, "ALCOHOL" to 1, "FRIGHTENING" to 2) else emptyList()
        look("resting-film-$lang${if (pill) "" else "-no-advice"}", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }
            onNodeWithText(tr("You're watching")).assertExists()
            onNodeWithText("2010  ·  2h 28m  ·  ${typeName("Movie")}").assertExists()
            onNodeWithText(leftText(148 * 60_000L - 47 * 60_000L)!!).assertExists()
            onNodeWithText("47:00  /  2:28:00").assertExists()
            onNodeWithText(tr("Press Space to carry on")).assertExists()
            if (pill) onNodeWithContentDescription("${tr("Age rating")} · PG-13").assertExists() else onNodeWithText("PG-13").assertExists()
        }) { _, _ -> CompositionLocalProvider(LocalWide provides true) { Box(Modifier.fillMaxSize().background(Color(0xFF3A3026))) {
            Resting(film, Episode(null, null, null, "m1", null, null, null), d, "PG-13" to null, null, true, advice, 47 * 60_000L, 148 * 60_000L, tr("Press Space to carry on")) } } }
    }; runBlocking { Lang.use("en") } }
    /** A title in Sub and Dub: the two side by side on the bar where there is room, the one playing lit; the other plays the same episode in its dub. */
    @Test fun playerBarDubs() { for (lang in listOf("en", "ta")) runComposeUiTest {
        mainClock.autoAdvance = true; runBlocking { Lang.use(lang) }; dubbed = true
        val play = Screen.Play(t, listOf(Episode("b", 1, 2, "2", null, null, "Subbed")), 0, 0)
        look("player-bar-dubs-$lang", 300_000, { _, _ -> runBlocking { Lang.use(lang) }; wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Dub")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Sub")).assertExists(); onNodeWithText("S").assertExists()
            onNodeWithText(tr("Dub")).performClick(); waitUntil(timeoutMillis = 8000) { play.episodes.getOrNull(play.index)?.dub == "Dubbed" }
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { play }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** A computer's space plays and pauses after a click on the controls left the focus on a button, and after the controls hid with it. */
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun spaceAfterClick() = runComposeUiTest {
        // It begins paused, as the controls stay away when it begins to play.
        mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = false }; next = still; phone = true  // not a television: a computer's mouse and keys
        look("player-space-after-click", 300_000, { pad, _ ->
            fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
            // As the computer's window gives it (Main.kt): to what has the focus, and with nothing focused to the player by itself (Platform.loose).
            fun space() { if (onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()) onAllNodes(isRoot())[0].performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Spacebar) }
                else assertTrue(runOnUiThread { pad.platform.loose!!(androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.Spacebar, androidx.compose.ui.input.key.KeyEventType.KeyDown)) }, "The player didn't take the space") }
            waitUntil(timeoutMillis = 8000) { up() }
            // Played with a click on its button, which keeps the focus; the space pauses, and plays again.
            onNodeWithContentDescription(tr("Play")).performMouseInput { click(center) }; waitForIdle()
            assertTrue(still.playing, "The click didn't play")
            space(); waitForIdle(); assertFalse(still.playing, "Space after a click didn't pause")
            space(); waitForIdle(); assertTrue(still.playing, "Space after a click didn't play")
            // The controls hide as it plays, with the button that had the focus.
            waitUntil(timeoutMillis = 8000) { !up() }
            space(); waitForIdle(); assertFalse(still.playing, "Space with the controls away didn't pause")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /**
     * The light and the sound as they change: a bar at the top in the middle, no words, gone a moment after. A phone held upright has it in the black
     * over the picture; lying down and on a computer it is at the very top, or under the title while the controls show.
     */
    @Test fun levelBar() { for (where in listOf("wide", "upright", "computer", "controls")) runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(60_000); phone = true; val finger = where == "wide" || where == "upright"; touch = finger
        area = when (where) { "wide" -> 844.dp to 390.dp; "upright" -> 390.dp to 760.dp; else -> 960.dp to 540.dp }
        val wide = area.first
        look("player-level-$where-after", 60_000, { s, _ ->
            val fake = s.platform as Fake
            fun bar(of: String) = onAllNodes(hasContentDescription("$of ", substring = true)).fetchSemanticsNodes().filter { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].any { it.endsWith("%") } }
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
            if (where == "controls") wake()
            for ((of, x, now) in if (finger) listOf(Triple(tr("Brightness"), .2f, .72f), Triple(tr("Volume"), .8f, 0f)) else listOf(Triple(tr("Volume"), .5f, .35f), Triple(tr("Volume"), .5f, 1f))) {
                fake.levelNow = now; mainClock.autoAdvance = false
                if (finger) onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * x, height * .7f), androidx.compose.ui.geometry.Offset(width * x, height * .4f), 200) }
                else onRoot().performMouseInput { moveTo(center); scroll(-1f) }
                mainClock.advanceTimeBy(300)
                val at = bar(of).single(); val screen = onRoot().fetchSemanticsNode().boundsInRoot; val b = at.boundsInRoot
                assertEquals(listOf("$of ${(now * 100).toInt()}%"), at.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription])
                assertTrue(kotlin.math.abs(b.center.x - wide.value * density.density / 2) < 3f, "Not in the middle: $b")
                shot("player-level-$where-${(now * 100).toInt()}")
                if (where == "upright") { val picture = (screen.height - screen.width * 9 / 16) / 2; assertTrue(b.bottom <= picture && b.top > picture - 60 * density.density, "Over the picture, or far above it: $b, $picture") }
                else if (where == "controls") { val title = onNodeWithText(t.name).fetchSemanticsNode().boundsInRoot; assertTrue(b.top >= title.bottom, "On the title: $b, $title") }
                else assertTrue(b.bottom < 60 * density.density, "Not at the top: $b of $screen")
                mainClock.autoAdvance = true; mainClock.advanceTimeBy(2000); waitForIdle()
                assertTrue(bar(of).isEmpty(), "It stayed")
                if (where == "controls") wake()
            }
        }) { store, nav -> CompositionLocalProvider(LocalWide provides (where != "upright")) { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    } }
    /** While one opens, with the streams turned off (Settings → Player): the title's card, no streams named nor listed. */
    @Test fun openingBare() = runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(0, loads = false); phone = true; many = 20
        look("player-opening-bare", 0, { s, _ ->
            s.setPrefs { it.copy(openingStreams = false) }; mainClock.advanceTimeBy(1500); waitForIdle()
            assertTrue(onAllNodesWithText("Server 1").fetchSemanticsNodes().isEmpty(), "The streams showed")
            assertTrue(onAllNodesWithText("Server 1", substring = true).fetchSemanticsNodes().isEmpty() && onAllNodesWithText(tr("All {1} streams", 20)).fetchSemanticsNodes().isEmpty(), "The streams were named")
            onNodeWithText(t.name).assertExists()
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** The same with the title's logo known: drawn low on the card, its name not beside it; one that can't be had leaves the name. */
    @Test fun openingLogo() { for (where in listOf("computer", "phone", "none")) runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(0, loads = false); val onPhone = where == "phone"
        phone = true; if (onPhone) { area = 390.dp to 844.dp; touch = true } else area = 960.dp to 540.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        if (where == "none") png.delete() else javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        fun ComposeUiTest.logo() = onAllNodesWithContentDescription(t.name).fetchSemanticsNodes()
        look("player-opening-logo-$where", 0, { s, _ ->
            s.setPrefs { it.copy(openingStreams = false) }
            if (where == "none") { waitUntil(timeoutMillis = 8000) { logo().isEmpty() } }
            else {
                waitUntil(timeoutMillis = 8000) { logo().isNotEmpty() }
                val at = logo().single().boundsInRoot; val screen = onRoot().fetchSemanticsNode().boundsInRoot
                assertTrue(at.top > screen.height * .5f && (!onPhone || kotlin.math.abs(at.center.x - screen.center.x) < 2f), "low on the card: $at")
            }
            // Its picture read, then faded in.
            repeat(10) { Thread.sleep(100); mainClock.advanceTimeBy(260); waitForIdle() }
            assertEquals(where != "none", logo().isNotEmpty()); assertEquals(where == "none", onAllNodesWithText(t.name).fetchSemanticsNodes().isNotEmpty())
            assertTrue(onAllNodesWithText("Server 1").fetchSemanticsNodes().isEmpty(), "The streams showed")
        }) { store, nav -> remember { runBlocking { store.explore.logos.keep(t.key, png.absolutePath) } }
            CompositionLocalProvider(LocalWide provides !onPhone) { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    } }
    /** Many streams while one opens, on a computer: the wheel goes down the list to the last of them, not the sound (as two users asked); so does a finger on a phone. */
    @Test fun openingScrolls() = runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(0, loads = false); phone = true; many = 20
        look("player-opening-scrolled", 0, { s, _ ->
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("All {1} streams", 20)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("All {1} streams", 20)).performClick(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Server 1").fetchSemanticsNodes().isNotEmpty() }; mainClock.advanceTimeBy(400); waitForIdle()
            onNodeWithText("Server 20").assertDoesNotExist()
            // Where the list is, wherever it goes as it scrolls.
            val at = onNodeWithText("Server 2").fetchSemanticsNode().boundsInRoot.center
            fun last() = onAllNodesWithText("Server 20").fetchSemanticsNodes().isNotEmpty()
            repeat(40) { if (!last()) { onAllNodes(isRoot())[0].performMouseInput { moveTo(at); scroll(3f) }; waitForIdle() } }
            assertTrue(last(), "The wheel didn't go down the streams")
            assertTrue(onAllNodes(hasContentDescription(tr("Volume"), substring = true)).fetchSemanticsNodes().isEmpty() && (s.platform as Fake).nudged == 0, "The wheel changed the sound")
            onAllNodes(isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(5f, 5f)) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** The same from the paused screen's details: a click plays (as a user did, on Windows), then the space pauses. */
    @Test fun spaceAfterResting() = runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = false }; next = still; phone = true
        look("player-space-after-resting", 300_000, { _, _ ->
            fun space() = onAllNodes(isRoot())[0].performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Spacebar) }
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(isRoot())[0].performMouseInput { click(center) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            assertTrue(still.playing, "The click didn't play")
            space(); waitForIdle(); assertFalse(still.playing, "Space after the paused screen didn't pause")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** M on a computer silences the player alone: the level kept for the next show stays as it was (it started without sound). */
    @Test fun mutedAlone() = runComposeUiTest {
        mainClock.autoAdvance = true; var hushed = false; val still = Still(300_000); next = object : Player by still { override fun hush(on: Boolean) { hushed = on } }; phone = true
        look("player-muted", 300_000, { s, _ ->
            val pad = s.platform as Fake; pad.kept = 1f; val was = pad.nudged
            fun m() { onAllNodes(isRoot())[0].performKeyInput { pressKey(androidx.compose.ui.input.key.Key.M) }; waitForIdle() }
            m(); assertTrue(hushed, "M didn't silence it"); assertEquals(was, pad.nudged, "M changed the level kept")
            onNode(hasContentDescription(tr("Volume") + " 0%")).assertExists()
            m(); assertFalse(hushed, "M didn't bring the sound back"); assertEquals(was, pad.nudged)
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** One of the cast on a phone: their picture beside their name, born when (and their age) and where, a few lines of their story (More for the rest), then their films and their shows, a row each. */
    @Test fun personPage() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        area = 390.dp to 844.dp; phone = true
        val works = Page((1..4).map { Title("Film $it", "movie/$it", TMDB, null, null, "Movie", 2000 + it, 7.4) } + (1..3).map { Title("Show $it", "tv/$it", TMDB, null, null, "TvSeries", 2010 + it) }, false)
        val story = "Matthew Paige Damon is an American actor, film producer, and screenwriter. Ranked among Forbes' most bankable stars, the films in which they have appeared have collectively earned over \$3.88 billion at the North American box office. ".repeat(3)
        // Filled, it is held at its top a moment more (personOpensAtTop).
        look("person-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(50); waitForIdle() }; mainClock.advanceTimeBy(1500); waitForIdle()
            onNodeWithText(tr("Biography")).assertExists(); onNodeWithText(tr("October"), substring = true).assertExists(); onNodeWithText(tr("More")).assertExists()
            onNodeWithText(said(tr("Movies"))).assertExists(); onNodeWithText("IMDb").assertExists(); onAllNodesWithText("2001  ★ 7.4")[0].assertExists()
            // The shows have a row of their own, beneath the films'.
            onAllNodes(hasScrollToKeyAction())[0].performScrollToKey("shows"); waitForIdle()
            onNodeWithText(said(tr("Shows"))).assertExists(); assertTrue(onAllNodesWithText("Film 1").fetchSemanticsNodes().none { it.boundsInRoot.top > onNodeWithText(said(tr("Shows"))).fetchSemanticsNode().boundsInRoot.top })
        }) { _, n ->
            CompositionLocalProvider(LocalWide provides false) {
                PersonScreen(remember { Screen.PersonOf(Person("Matt Damon", null, null), Pager(CoroutineScope(Dispatchers.Unconfined), works) { works }) { About(null, "Acting", "1970-10-08", null, "Cambridge, Massachusetts, USA", story, "https://www.themoviedb.org/person/1892", "https://www.imdb.com/name/nm0000354/") } }, n)
            }
        }
    }; runBlocking { Lang.use("en") } }
    /**
     * One of the cast opened on a phone's narrow page with keys (a computer's window): it opens at its top, their picture and name, though
     * their first film has the focus and their story and films come in after; touched, it scrolls, and back up to the top.
     */
    @Test fun personOpensAtTop() { for (late in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 700.dp; phone = true
        val works = Page((1..4).map { Title("Film $it", "movie/$it", TMDB, null, null, "Movie", 2000 + it, 7.4) } + (1..3).map { Title("Show $it", "tv/$it", TMDB, null, null, "TvSeries", 2010 + it) }, false)
        val story = "Matthew Paige Damon is an American actor. ".repeat(20)
        look("person-top-${if (late) "story-late" else "films-late"}", 0, { _, _ -> repeat(30) { Thread.sleep(30); mainClock.advanceTimeBy(100); waitForIdle() }
            fun name() = onAllNodesWithText(tr("Biography")).fetchSemanticsNodes().single().boundsInRoot.top
            assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().any { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().any { it.text == "Film 1" } }, "The first film hasn't the focus")
            val top = name(); assertTrue(top in 300f..700f, "It didn't open at its top: Biography at $top")
            onAllNodes(hasScrollToKeyAction())[0].performTouchInput { swipeUp(centerY + 200, centerY - 200) }; waitForIdle()
            assertTrue(name() < top - 100, "Touched, it didn't scroll")
            onAllNodes(hasScrollToKeyAction())[0].performTouchInput { swipeDown(centerY - 250, centerY + 250) }; waitForIdle()
            assertEquals(top, name(), "It didn't go back up to its top")
        }) { _, n ->
            CompositionLocalProvider(LocalWide provides false) {
                PersonScreen(remember { Screen.PersonOf(Person("Matt Damon", null, null), Pager(CoroutineScope(Dispatchers.Default), works) { if (!late) kotlinx.coroutines.delay(400); works }) { if (late) kotlinx.coroutines.delay(400); About(null, "Acting", "1970-10-08", null, "Cambridge", story, "https://www.themoviedb.org/person/1892", "https://www.imdb.com/name/nm0000354/", backdrop = "https://x/b.jpg") } }, n)
            }
        }
    } }
    /**
     * The private space on a phone, in a long language and a short one: its page outside (only what it is, the same for everyone),
     * its box asking for the password again, and its page inside (its own settings).
     */
    @Test fun privateSpace() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("space-outside-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            assertTrue(onAllNodesWithText(tr("Lock it now")).fetchSemanticsNodes().isEmpty())
            onNodeWithText(tr("To open it, hold the source's name at the top of Home for 3 seconds, then type its password. The first time, the password you choose makes it.")).assertExists()
            assertTrue(onAllNodesWithText(tr("Open private space")).fetchSemanticsNodes().isEmpty())
        }) { _, n -> SettingPage(Part.Space, n) }
        // Its line shown in Settings (the logo tapped 7 times): the page opens the box from outside too.
        look("space-outside-shown-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(spaceLine = true) }; waitForIdle()
            onNodeWithText(tr("Open private space")).performClick(); waitForIdle(); assertEquals(false, n.spaceAsk)
        }) { _, n -> SettingPage(Part.Space, n) }
        area = 390.dp to 800.dp; phone = true
        look("space-box-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Type its password, or choose one to make it")).assertExists()
            // Typed, it shows as dots, in the field as it is typed in too (its picture: space-box-*).
            onAllNodes(hasSetTextAction())[0].performClick(); onAllNodes(hasSetTextAction())[0].performTextInput("hunter22"); waitForIdle()
            onNodeWithText("••••••••").assertExists() }) { _, _ -> SpaceBox(false) {} }
        // Use PIN, to everyone alike: the pad, and back to the password (its pictures: space-pin-*).
        area = 390.dp to 800.dp; phone = true
        look("space-pin-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Use PIN")).performClick(); waitForIdle()
            onNodeWithText(tr("Use password")).assertExists(); onNodeWithText("5").assertExists()
        }) { _, _ -> SpaceBox(false) {} }
        look("space-pin-back-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Use PIN")).performClick(); waitForIdle()
            onNodeWithText(tr("Use password")).performClick(); waitForIdle()
            onNodeWithText(tr("Type its password, or choose one to make it")).assertExists()
        }) { _, _ -> SpaceBox(false) {} }
        // Inside: its PIN on this device, off at first.
        area = 390.dp to 760.dp; phone = true
        look("space-pin-line-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertTrue(s.openSpace("hunter22", again = true)) }; waitForIdle()
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("PIN on this device"))); waitForIdle()
            // Pressed as a screen reader does: half in sight at the foot (Tamil), a mouse's press brings it up from under the pointer.
            onNode(hasText(tr("PIN on this device")) and hasClickAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            onNodeWithText(tr("Choose a 4-digit PIN")).assertExists()
        }) { _, n -> SettingPage(Part.Space, n) }
        area = 390.dp to 800.dp; phone = true
        look("space-inside-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertTrue(s.openSpace("hunter22", again = true)) }; waitForIdle()
            onNodeWithText(tr("Lock it now")).assertExists(); onNodeWithText(tr("How it opens")).assertExists()
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Pause when I leave the app"))); onNodeWithText(tr("Pause when I leave the app")).assertExists()
        }) { _, n -> SettingPage(Part.Space, n) }
        // What is its own: normal speed and the DNS of outside until chosen; an address of one's own is written under it.
        area = 390.dp to 1400.dp; phone = true
        look("space-own-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertTrue(s.openSpace("hunter22", again = true)) }; waitForIdle()
            onNodeWithText(tr("Only in this space")).assertExists(); onNodeWithText(tr("Same as outside")).assertExists()
            s.setSpace(own = SpaceOwn(1.25f, Resolver.Custom, "https://dns.example/dns-query")); waitForIdle(); onNodeWithText("1.25x").assertExists(); onNodeWithText("https://dns.example/dns-query").assertExists()
        }) { _, n -> SettingPage(Part.Space, n) }
        // The player's settings: a speed for each type; and the player's card, saying what a speed is kept for.
        look("speed-types-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.setPrefs { it.withSpeed(Media.Films, 1.5f) }; waitForIdle()
            onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(tr("Speed videos start at"))); waitForIdle()
            onNodeWithText(Media.Films.label).assertExists(); onNodeWithText("1.5x").assertExists(); onNodeWithText(tr("Speed videos start at")).assertExists()
        }) { _, n -> SettingPage(Part.Player, n) }
        area = 844.dp to 390.dp
        look("speed-card-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Kept for {1}", Media.Anime.label)).assertExists()
            onNodeWithText("1.5x").performClick(); waitForIdle(); assertEquals(Speeds(anime = 1.5f), s.prefs.speeds)
        }) { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF38506B))) { QuickPanel(Quick.Speed, remember { LiveSpeedTest.Paced() }, Title("Frieren", "https://a/f", "Some source", type = "Anime")) {} } }
        // Settings: its line only while it is open; outside, nothing says it is there.
        area = 390.dp to 1600.dp; phone = true
        look("space-settings-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            assertTrue(onAllNodesWithText(tr("Private space")).fetchSemanticsNodes().isEmpty())
            runBlocking { assertTrue(s.openSpace("hunter22", again = true)) }; waitForIdle(); onNodeWithText(tr("Private space")).assertExists()
        }) { _, n -> SettingsScreen(n) }
        // Its logo tapped 7 times shows the line outside too, counting down from the third; 7 more hide it again. On a phone, as Settings is one column there.
        area = 390.dp to 1600.dp; phone = true
        look("space-logo-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasTestTag("settings logo")); val logo = onNodeWithTag("settings logo")
            repeat(5) { logo.performClick() }; waitForIdle(); assertEquals(tr("{1} more taps to show Private space", 2), s.notice)
            repeat(2) { logo.performClick() }; waitForIdle(); assertTrue(s.prefs.spaceLine)
            onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(0); waitForIdle(); onNodeWithText(tr("Private space")).assertExists()
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasTestTag("settings logo"))
            repeat(7) { logo.performClick() }; waitForIdle(); assertFalse(s.prefs.spaceLine)
            assertTrue(onAllNodesWithText(tr("Private space")).fetchSemanticsNodes().isEmpty())
        }) { _, n -> SettingsScreen(n) }
        // Wide, its page open beside the list: hidden again by the logo, the page goes with its line (the owner saw it stay).
        area = 1280.dp to 1600.dp; phone = false
        // (Graphics at Full: a TV at what suits it shows Settings one page at a time.)
        look("space-logo-wide-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(spaceLine = true, graphics = Graphics.Full) }; n.pane = Part.Space; waitForIdle()
            onNodeWithText(tr("Open private space")).assertExists()
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasTestTag("settings logo")); val logo = onNodeWithTag("settings logo")
            repeat(7) { logo.performClick() }; waitForIdle(); assertFalse(s.prefs.spaceLine); assertEquals(null, n.pane)
            assertTrue(onAllNodesWithText(tr("Open private space")).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodesWithText(tr("Private space")).fetchSemanticsNodes().isEmpty())
        }) { _, n -> SettingsScreen(n) }
        // Its Home with nothing in it yet: its own words, no posters; on a phone and wide.
        for (w in listOf(false, true)) { if (w) area = 1280.dp to 720.dp else { area = 390.dp to 800.dp; phone = true }
            look("space-home-$lang${if (w) "-wide" else ""}", 0, { s, _ -> runBlocking { Lang.use(lang); assertTrue(s.openSpace("hunter22", again = true)) }; waitForIdle()
                onNodeWithText(tr("Your private space")).assertExists(); onNodeWithText(tr("Add NSFW extensions")).assertExists(); onNodeWithText(tr("Lock it when you're done")).assertExists()
            }) { _, n -> CompositionLocalProvider(LocalWide provides w) { HomeScreen(n) } } }
    }; runBlocking { Lang.use("en") } }

    /** What shows under the mouse: on a computer no ring, but a soft light (a line, a chip, a button, a poster with motion off), a poster growing; the ring for the arrow keys there, and as it was on a TV. */
    @Test fun underTheMouse() { for (kind in listOf("line", "chip", "button", "poster", "still poster")) for ((where, keys) in listOf("computer" to false, "computer" to true, "tv" to false)) runComposeUiTest {
        area = 400.dp to 260.dp; phone = where == "computer"; val at = androidx.compose.ui.focus.FocusRequester(); val poster = "poster" in kind
        look("under-$kind-$where-${if (keys) "keys" else "mouse"}", 0, { s, _ ->
            s.setPrefs { it.copy(moves = if (kind == "still poster") Motion.None else null) }; waitForIdle()
            fun seen() = onRoot().captureToImage().toPixelMap().let { m -> buildList { for (x in 0 until m.width) for (y in 0 until m.height) add(m[x, y]) } }
            fun ringed(c: List<Color>) = c.any { it.red > it.green + .2f }
            fun wide(c: List<Color>) = c.count { it.green > .25f }
            val before = seen(); assertFalse(ringed(before))
            if (keys) { (s.platform as Fake).arrows = true; runOnIdle { at.requestFocus() } } else onNodeWithTag("it").performMouseInput { moveTo(center) }
            waitForIdle(); val after = seen(); val name = "$kind, $where, keys=$keys"
            assertTrue(before != after, "$name: nothing shows"); assertEquals(keys || where == "tv", ringed(after), "$name: the ring")
            if (where == "computer" && !keys && kind == "poster") assertTrue(wide(after) > wide(before), "$name: it grows")
            if (where == "computer" && !keys) { onNodeWithTag("it").performMouseInput { exit() }; waitForIdle(); assertEquals(before, seen(), "$name: as it was, the mouse gone") }
        }) { _, _ -> Box(Modifier.padding(40.dp)) { Box(Modifier.testTag("it").focusRequester(at)
            .pressable(14.dp, ring = Color.Red, grows = poster, swells = kind == "button", inside = if (kind == "line") androidx.compose.foundation.shape.RoundedCornerShape(14.dp) else null) {}
            .size(if (poster) 100.dp else 300.dp, if (poster) 150.dp else 60.dp).background(Color(0xFF505050), androidx.compose.foundation.shape.RoundedCornerShape(14.dp))) } }
    } }

    /** A download's card under a computer's mouse, pointed at by its name: its picture rises and nothing is drawn round the words (the owner saw the light spill under them); on a TV, the ring round it all. */
    @Test fun cardLifts() { for (where in listOf("computer", "still", "tv")) for (room in listOf(Room.Ink, Room.Glass, Room.Light)) runComposeUiTest {
        area = 520.dp to 330.dp; phone = where != "tv"
        look("card-$where-$room", 0, { s, _ -> s.setPrefs { it.copy(room = room, moves = if (where == "still") Motion.None else null) }; Ink.use(s.prefs); waitForIdle()
            fun seen() = onRoot().captureToImage().toPixelMap()
            val before = seen(); val box = onAllNodesWithText("Red Harvest", useUnmergedTree = true).onLast(); val words = box.fetchSemanticsNode().boundsInRoot
            box.performMouseInput { moveTo(Offset(10f, 5f)); moveTo(Offset(14f, 7f)) }; waitForIdle(); val after = seen()
            fun changed(xs: IntRange, ys: IntRange) = xs.any { x -> ys.any { y -> val a = before[x, y]; val b = after[x, y]; abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > .1f } }
            assertTrue(changed(170..320, 20..220), "$where, $room: its picture as it was")
            if (where != "tv") assertFalse(changed(170..320, words.top.toInt() + 14..320), "$where, $room: something drawn by its words")
        }) { _, _ -> Box(Modifier.fillMaxSize().ground().padding(30.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (n in listOf("North Pier", "Red Harvest", "Fern Hill")) ReadyTile(listOf(Download(n, Title(n, n, "s", null), "1", 1, 1, n, state = Saved2.Done, bytes = 41_000_000)), false, Modifier.weight(1f), {}) {} } } }
    }; Ink.use(Prefs()) }

    /** A see-through card risen under a computer's mouse (a channel's, on Glass) has its shadow round it, never within it as a second box (the owner saw one). Its poster's kind (grows) and a card's picture (lifted). */
    @Test fun shadeRoundOnly() { for (kind in listOf("poster", "picture")) runComposeUiTest {
        area = 300.dp to 300.dp; phone = true
        look("shade-$kind", 0, { _, _ ->
            fun seen() = onRoot().captureToImage().toPixelMap()
            val before = seen(); onNodeWithTag("it").performMouseInput { moveTo(center) }; waitForIdle(); val after = seen()
            for (x in 105..195 step 5) for (y in 105..195 step 5) assertEquals(before[x, y], after[x, y], "$kind: a box within it at $x, $y")
            assertTrue(after[150, 212].green < before[150, 212].green - .1f, "$kind: no shadow beneath")
        }) { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF6090A0)).padding(90.dp)) { val lift = rememberCardLift(); val see = Color.White.copy(alpha = .11f)
            if (kind == "poster") Box(Modifier.testTag("it").pressable(18.dp, grows = true) {}.size(120.dp).background(see, androidx.compose.foundation.shape.RoundedCornerShape(18.dp)))
            else Box(Modifier.testTag("it").pressable(18.dp, picture = lift) {}.lifted(lift, 18.dp).size(120.dp).background(see, androidx.compose.foundation.shape.RoundedCornerShape(18.dp))) } }
    }; for (room in listOf(Room.Ink, Room.Glass, Room.Light)) runComposeUiTest {
        area = 560.dp to 230.dp; phone = true
        look("shade-channels-$room", 0, { s, _ -> s.setPrefs { it.copy(room = room) }; Ink.use(s.prefs); waitForIdle()
            onRoot().performMouseInput { moveTo(Offset(260f, 90f)); moveTo(Offset(264f, 92f)) }; waitForIdle()
        }) { _, _ -> Box(Modifier.fillMaxSize().ground().padding(30.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (n in listOf("Channel 5", "Celestial Movies", "Channel 8")) ChannelTile(Channel(Title(n, n, "s", null, type = "Live"), feed = "f", from = "x"), 132.dp) {} } } }
    }; Ink.use(Prefs()) }

    /** A box typed into: no ring in the accent on a computer (lighter, a quiet edge), also as the arrows move its cursor; on a phone and a TV the ring as it was. */
    @Test fun typedInto() { for (where in listOf("computer", "phone", "tv")) for (room in listOf(Room.Ink, Room.Glass, Room.Light)) runComposeUiTest {
        area = 420.dp to 120.dp; phone = where != "tv"; touch = where == "phone"; val at = androidx.compose.ui.focus.FocusRequester()
        look("typed-$where-$room", 0, { s, _ -> s.setPrefs { it.copy(room = room) }; Ink.use(s.prefs); waitForIdle()
            fun seen() = onNodeWithTag("box").captureToImage().toPixelMap()
            val before = seen()
            runOnIdle { at.requestFocus() }; if (where == "computer") { (s.platform as Fake).arrows = true }; waitForIdle(); val after = seen()
            // Its edge, halfway along the top.
            val x = after.width / 2; val c = after[x, 1]; assertTrue(c != before[x, 1], "$where, $room: nothing shows")
            val accent = Ink.pandan; assertEquals(where != "computer", abs(c.red - accent.red) + abs(c.green - accent.green) + abs(c.blue - accent.blue) < .1f, "$where, $room: the ring")
        }) { _, _ -> Box(Modifier.fillMaxSize().ground().padding(30.dp)) { Field(androidx.compose.foundation.text.input.rememberTextFieldState("streamlah"), "Search", Modifier.testTag("box").focusRequester(at).width(360.dp), icon = Icons.globe, badge = "Google", onClear = {}) {} } }
    }; Ink.use(Prefs()) }

    /** The logo at Settings' foot, scrolled to the end: little room under it, and never under the notice that counts its taps, on a phone, a narrow window and a wide one, in long languages and a short one. */
    @Test fun settingsFoot() { try { for (lang in listOf("en", "ta", "ru", "id", "zh")) for ((w, h, room) in listOf(Triple(390, 740, 150), Triple(800, 700, 40), Triple(1024, 600, 40))) runComposeUiTest {
        area = w.dp to h.dp; phone = true; touch = w == 390
        look("settings-foot-$lang-$w", 0, { s, _ -> runBlocking { fill(s); Lang.use(lang) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            runOnIdle { s.keptNav!!.second.tab = Tab.Settings }; repeat(12) { Thread.sleep(60); waitForIdle() }
            val list = s.keptNav!!.second.settings; runOnIdle { runBlocking { list.scrollToItem(list.layoutInfo.totalItemsCount - 1) } }; waitForIdle()
            val logo = onNodeWithTag("settings logo"); val at = logo.getUnclippedBoundsInRoot()
            assertTrue(h - at.bottom.value in 20f..room.toFloat(), "$lang $w: ${h - at.bottom.value}dp under the logo")
            repeat(3) { logo.performClick() }; waitForIdle()
            val said = onNodeWithText(tr("{1} more taps to show Private space", 4)).getUnclippedBoundsInRoot()
            // The notice's own edge is 12dp out from its words; the logo's box 8dp out from the logo.
            assertTrue(at.bottom.value - 8 <= said.top.value - 12 || at.top.value >= said.bottom.value + 12, "$lang $w: the notice ($said) over the logo ($at)")
            repeat(4) { logo.performClick() }; waitForIdle(); assertTrue(s.prefs.spaceLine, "$lang $w: taps lost")
            assertEquals(at.bottom.value, onNodeWithTag("settings logo").getUnclippedBoundsInRoot().bottom.value, 1f, "$lang $w: the logo moved")
        }) { s, _ -> App(s) }
    } } finally { runBlocking { Lang.use("en") } } }

    /** An anime of Explore's with what AniList tells of it beyond its story (a user asked on Telegram): on a computer and on a phone, in a long language and a short one. */
    @Test fun exploreAnimeFacts() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }
        if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1280.dp to 1500.dp
        val a = Title("Frieren: Beyond Journey's End", "154587", ANILIST, null, null, "Anime", 2023, 9.1)
        val json = kotlinx.serialization.json.Json.parseToJsonElement("""{"format":"TV","season":"FALL","seasonYear":2023,"status":"FINISHED","startDate":{"year":2023,"month":9,"day":29},"endDate":{"year":2024,"month":3,"day":22},"source":"MANGA","countryOfOrigin":"JP","popularity":507115,"favourites":57867,
            "title":{"romaji":"Sousou no Frieren","native":"葬送のフリーレン"},"synonyms":["Frieren at the Funeral"],"studios":{"edges":[{"isMain":true,"node":{"name":"MADHOUSE"}},{"isMain":false,"node":{"name":"Toho"}},{"isMain":false,"node":{"name":"Aniplex"}}]},
            "staff":{"edges":[{"role":"Original Story","node":{"name":{"full":"Kanehito Yamada"}}},{"role":"Director","node":{"name":{"full":"Keiichirou Saitou"}}}]},"rankings":[{"rank":1,"type":"RATED","allTime":true},{"rank":2,"type":"POPULAR","allTime":false,"year":2023}],
            "tags":[{"name":"Magic","rank":80,"isMediaSpoiler":false}]}""").let { it as kotlinx.serialization.json.JsonObject }
        val d = Details(a, "An elf mage outlives the hero she travelled with.", null, listOf("Adventure", "Drama", "Fantasy"), 24, null, emptyList(), emptyList(),
            listOf(Person("Frieren", null, "Atsumi Tanezaki", voice = "Atsumi Tanezaki")), "Completed", facts = aniFacts(json, false, a.name),
            family = listOf(tr("Original work") to Title("Frieren", "118586", ANILIST, null, null, MangaParts.KIND, 2020), tr("Sequel") to Title("Frieren Season 2", "182255", ANILIST, null, null, "Anime", 2026)))
        look("explore-anime-facts-${if (wide) "wide" else "phone"}-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            onAllNodes(hasScrollToKeyAction())[0].performScrollToKey("facts"); waitForIdle()
            onNodeWithText(tr("Studios")).assertExists(); onNodeWithText("MADHOUSE").assertExists(); onNodeWithText(tr("Fall {1}", 2023)).assertExists()
            if (!wide) return@look
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "explore-anime-facts-wide-top-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onAllNodes(hasScrollToKeyAction())[0].performScrollToKey("family"); waitForIdle()
            onNodeWithText(tr("Related")).assertExists(); onNodeWithText(tr("Sequel")).assertExists()
        }) { _, nav -> val sc = remember { Screen.DetailsOf(a).also { it.details = d } }; CompositionLocalProvider(LocalWide provides wide) { ExploredScreen(sc, nav) } }
    }; runBlocking { Lang.use("en") } }

    /** Explore's search on a phone: what was searched before, then what was found, in a long language and a short one. */
    @Test fun exploreFind() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        val found = Page((1..7).map { Title("Interstellar $it", "movie/$it", TMDB, null, null, "Movie", 2014) }, false)
        look("explore-find-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.searched("frieren"); s.searched("interstellar"); waitForIdle(); onNodeWithText(tr("Searched before")).assertExists(); onNodeWithText("frieren").assertExists() }) { s, n ->
            val f = remember { Screen.ExploreFind(Exploring.Films) }
            ExploreFindScreen(f, n)
        }
        // Wide: the box beside the way back (TMDB a tag at its end), films or shows in one switch, one Filters button and the year in use beside it.
        area = 1280.dp to 720.dp
        look("explore-find-wide-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.searched("frieren"); waitForIdle()
            onNodeWithText(tr("Filters")).assertExists(); onNodeWithText("2019").assertExists(); onNodeWithText("TMDB").assertExists()
            for (gone in listOf("Genre", "Year", "Rating", "Language", "Search")) assertTrue(onAllNodesWithText(tr(gone)).fetchSemanticsNodes().isEmpty(), gone)
        }) { _, n -> ExploreFindScreen(remember { Screen.ExploreFind(Exploring.Films, Seek(year = 2019)) }, n) }
        area = 390.dp to 800.dp; phone = true
        look("explore-found-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); assertTrue(onAllNodesWithText("Interstellar 1").fetchSemanticsNodes().isNotEmpty())
            // Three across, filling the row: no gap beside them, as a user found in Search and Library.
            val at = (1..4).map { onAllNodesWithText("Interstellar $it")[0].getBoundsInRoot() }
            assertTrue(at[0].top == at[2].top && at[3].top > at[0].top && at[2].right >= 390.dp - 20.dp - 1.dp, "$at")
        }) { s, n ->
            val f = remember { Screen.ExploreFind(Exploring.Manga).also { it.query.edit { append("interstellar") }; it.asked = "interstellar"; it.pager = Pager(CoroutineScope(Dispatchers.Unconfined), found) { found } } }
            CompositionLocalProvider(LocalWide provides false) { ExploreFindScreen(f, n) }
        }
    }; runBlocking { Lang.use("en") } }
    /**
     * One search, as people on Discord asked: Search asks Explore beside the sources (its row first, See all its own page), Where in one pill
     * (Explore alone among its choices), and Explore's filters on it; Explore's head on a phone has no search of its own any more.
     */
    @Test fun oneSearch() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        val found = Page((1..7).map { Title("Interstellar $it", "movie/$it", TMDB, null, null, if (it % 2 == 0) "TvSeries" else "Movie", 2014) }, false)
        // As it was before: a row a source, by the person's choice.
        fun ready(s: Store, n: Nav, alone: Boolean) {
            s.setKeys { it.copy(tmdb = "k") }; s.setPrefs { it.copy(orders = it.orders.copy(rowsSearch = true)) }
            n.query.edit { replace(0, length, "interstellar") }; n.searchExplore = alone
            n.searchFind(Exploring.Films).also { it.asked = "interstellar"; it.askedFor = Triple("interstellar", Seek(), null); it.pager = Pager(CoroutineScope(Dispatchers.Unconfined), found) { found } }
            s.finder.run("interstellar", emptyList())
        }
        // Beside the sources: Explore's row first, TMDB's name by it, and See all opening Explore's search page with the same words.
        look("one-search-$lang", 0, { _, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Explore")).assertExists(); onNodeWithText("TMDB").assertExists(); onAllNodesWithText("Interstellar 1")[0].assertExists()
            onNodeWithText(tr("Filters")).assertExists(); onNodeWithText(tr("Shows")).assertExists()
        }) { s, n -> remember { ready(s, n, false) }; CompositionLocalProvider(LocalWide provides false) { SearchScreen(n) } }
        // Where: one pill, and its sheet offers Explore alone and each source.
        area = 390.dp to 800.dp; phone = true
        look("one-search-where-$lang", 0, { st, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            onAllNodesWithText(if (st.prefs.categories) st.prefs.mediaNow.label else tr("Everywhere"))[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            val sheet = assertNotNull(n.sheet); assertEquals(tr("Search where"), sheet.title)
            assertTrue(sheet.actions.any { it.first == tr("Explore only") } && sheet.actions.any { it.first == tr("Everywhere") }, "${sheet.actions.map { it.first }}")
            sheet.actions.first { it.first == tr("Explore only") }.second(); n.sheet = null; waitForIdle()
            assertTrue(n.searchExplore); onNodeWithText(tr("Explore only")).assertExists()
        }) { s, n -> remember { ready(s, n, false) }; CompositionLocalProvider(LocalWide provides false) { SearchScreen(n) } }
        // Explore alone: what it found as a page, three across, and the pill says so.
        area = 390.dp to 800.dp; phone = true
        look("one-search-explore-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            // A press away from the box puts away what it suggests.
            onRoot().performTouchInput { click(bottomCenter - androidx.compose.ui.geometry.Offset(0f, 20f)) }; waitForIdle()
            onNodeWithText(tr("Explore only")).assertExists(); onNodeWithText(tr("Filters")).assertExists()
            val at = (1..4).map { onAllNodesWithText("Interstellar $it")[0].getBoundsInRoot() }
            assertTrue(at[0].top == at[2].top && at[3].top > at[0].top, "$at")
        }) { s, n -> remember { ready(s, n, true) }; CompositionLocalProvider(LocalWide provides false) { SearchScreen(n) } }
        // Shows only: Explore's films go, the filter a chip of its own.
        area = 390.dp to 800.dp; phone = true
        look("one-search-shows-$lang", 0, { _, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            onAllNodes(hasText(tr("Shows")) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            assertEquals("tv", n.searchFind(Exploring.Films).kind)
        }) { s, n -> remember { ready(s, n, true) }; CompositionLocalProvider(LocalWide provides false) { SearchScreen(n) } }
    }; runBlocking { Lang.use("en") } }
    /** On a computer, Search's switch and chips pressed with a mouse leave the box alone: it doesn't take the focus back and open what it suggests. */
    /** On a computer, the searches made before drop down over the page from the box: Where and Filters stay where they are beneath it. */
    @Test fun oneSearchHintsOver() { runComposeUiTest {
        area = 1280.dp to 800.dp; phone = true
        look("one-search-hints-over", 0, { s, _ -> waitForIdle()
            val before = onNode(hasText(tr("Filters")) and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
            onNode(hasSetTextAction()).performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithText("fool in love").assertExists()
            assertEquals(before, onNode(hasText(tr("Filters")) and hasClickAction()).fetchSemanticsNode().boundsInRoot.top)
        }) { s, n -> remember { s.setKeys { it.copy(tmdb = "k") }; listOf("antm", "harry potter", "fool in love").forEach(s::searched) }; SearchScreen(n) }
    } }
    /** The new Search, filled as if its sources had answered: [n] films, the first at three of them and Explore's. */
    private fun foundOnce(s: Store, n: Nav, films: Int = 11, still: Boolean = false, skipped: Int = 0, query: String = "harry potter") {
        val q = query; n.query.edit { replace(0, length, q) }
        val src = listOf("Kisskh", "MovieBox", "Cineby").map { Source(it, "P", "en", iconUrl = null) }
        val names = listOf("Harry Potter and the Philosopher's Stone", "Harry Potter and the Chamber of Secrets", "Harry Potter and the Prisoner of Azkaban", "Harry Potter and the Goblet of Fire") + (5..40).map { "Harry Potter $it" }
        fun film(i: Int, from: String) = Title(names[i], "$from/$i", from, type = "Movie", year = 2001 + i)
        fun answer(x: Source?, l: List<Title>) = SearchAnswer(x, Pager(CoroutineScope(Dispatchers.Unconfined), Page(l, false)) { Page(emptyList(), false) })
        s.titles.find(q, "x", emptyList(), emptyList()); val r = s.titles.run!!
        r.arrivals = listOf(answer(null, (0 until films).map { film(it, TMDB) })) + src.mapIndexed { i, x -> answer(x, (0 until films step i + 1).map { film(it, x.id) } + Title("Popular Drama $i", "p$i", x.id, year = 2024)) }
        r.done += src.map { it.id }; r.total = 12; r.answered = if (still) 5 else 12; r.skipped = List(skipped) { Source("Old $it", "O") }; if (still) r.busy = true
    }
    /** The new Search: each title once, no source by it; on a phone in a long language and a short one, on a computer, a TV and Streamlah TV. */
    @Test fun searchOnce() { for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en", "tv" to "en", "tv" to "ta")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (where == "phone") { area = 390.dp to 800.dp; phone = true } else if (where == "wide") { area = 1280.dp to 800.dp; phone = true } else area = 960.dp to 540.dp
        look("search-once-$where-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            waitUntil(timeoutMillis = 5000) { mainClock.advanceTimeBy(100); onAllNodesWithTag("foundTitle").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasText("Harry Potter and the Philosopher's Stone") and hasClickAction()).assertCountEquals(1)
            assertTrue(onAllNodesWithText("MovieBox").fetchSemanticsNodes().isEmpty() && onAllNodesWithText(counted(3, "source"), substring = true).fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("TMDB").fetchSemanticsNodes().isEmpty(), "a source's name shows")
            if (where != "phone") { onRoot().performTouchInput { click(bottomCenter - androidx.compose.ui.geometry.Offset(0f, 6f)) }; n.stack.clear(); waitForIdle() }
        }) { s, n -> remember { foundOnce(s, n) }; CompositionLocalProvider(LocalWide provides (where != "phone")) { SearchScreen(n) } }
    }; runBlocking { Lang.use("en") } }
    /** Beneath the titles: that more is looked for; who wasn't asked, with a way to; and with nothing found, what to try. */
    @Test fun searchOnceFoot() { for (lang in listOf("en", "ta", "zh")) for (kind in listOf("still", "skipped", "none")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("search-once-$kind-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; mainClock.advanceTimeBy(500); waitForIdle()
            val text = when (kind) { "still" -> tr("Still looking…"); "skipped" -> tr("Ask them too"); else -> tr("Check the spelling, or try its English name.") }
            if (kind == "skipped") { onNode(hasScrollToIndexAction() and hasAnyDescendant(hasTestTag("foundTitle"))).performTouchInput { swipeUp() }; mainClock.advanceTimeBy(500); waitForIdle(); shot("search-once-$kind-$lang-as") }
            waitUntil(timeoutMillis = 5000) { mainClock.advanceTimeBy(100); onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            if (kind == "none") onNodeWithText(tr("Nothing found for “{1}”.", "harry potter")).assertExists()
        }) { s, n -> remember { foundOnce(s, n, films = 4, still = kind == "still", skipped = if (kind == "skipped") 3 else 0); if (kind == "none") s.titles.run!!.arrivals = emptyList() }; CompositionLocalProvider(LocalWide provides false) { SearchScreen(n) } }
    }; runBlocking { Lang.use("en") } }
    /** What the category left out: the button counts what a press shows (not the popular ones sent to any words), shows it, and puts it away again. */
    @Test fun searchOnceLeftOut() { for (tv in listOf(false, true)) runComposeUiTest {
        if (tv) area = 960.dp to 540.dp else { area = 390.dp to 800.dp; phone = true }
        look("search-once-left-out${if (tv) "-tv" else ""}", 0, { s, _ -> waitForIdle(); val tale = "Harry Potter Tales"
            fun until(text: String, there: Boolean = true) = waitUntil(timeoutMillis = 5000) { mainClock.advanceTimeBy(100); onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() == there }
            fun press(text: String) = onNode(hasText(text) and hasClickAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            until(tr("Show {1} left out by filters", 1)); until(tale, false)
            press(tr("Show {1} left out by filters", 1)); until(tale); until("Popular Anime", false); shot("search-once-left-out-shown${if (tv) "-tv" else ""}")
            press(tr("Hide them again")); until(tale, false); until(tr("Show {1} left out by filters", 1))
        }) { s, n -> remember { s.setPrefs { it.copy(categories = true) }; s.useMedia(Media.Films); foundOnce(s, n, films = 4); val r = s.titles.run!!; val x = Source("Kisskh Too", "P", "en", types = listOf("Movie", "TvSeries", "Anime"))
            fun anime(name: String) = Title(name, name, x.id, type = "Anime", year = 2020)
            r.arrivals = r.arrivals + SearchAnswer(x, Pager(CoroutineScope(Dispatchers.Unconfined), Page(listOf(anime("Harry Potter Tales"), anime("Popular Anime"), anime("Popular Anime 2")), false)) { Page(emptyList(), false) }) }
            CompositionLocalProvider(LocalWide provides tv) { SearchScreen(n) } }
    } }
    /** Typed in another language, the film series' card shows too, though its English name is known only once titles are on the page (the owner's iPhone: "didn't show me the universe list"). */
    @Test fun searchOnceSeries() { for (tv in listOf(false, true)) runComposeUiTest {
        if (tv) area = 960.dp to 540.dp else { area = 390.dp to 800.dp; phone = true }
        look("search-once-series${if (tv) "-tv" else ""}", 0, { s, _ -> waitForIdle()
            waitUntil(timeoutMillis = 5000) { mainClock.advanceTimeBy(100); onAllNodesWithTag("foundTitle").fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(500); waitForIdle(); runOnUiThread { s.titles.run!!.english = "fast and furious" }
            waitUntil(timeoutMillis = 8000) { mainClock.advanceTimeBy(100); onAllNodesWithText("The Fast and the Furious Collection").fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(1000); waitForIdle(); onNodeWithText("The Fast and the Furious Collection").assertIsDisplayed()
        }) { s, n -> remember { s.setKeys { it.copy(tmdb = "k") }; foundOnce(s, n, query = "速度与激情") }; CompositionLocalProvider(LocalWide provides tv) { SearchScreen(n) } }
    } }
    /** A film found by its Chinese name opens at a Chinese site, that has it as a show of one episode with a poster of its own: its series is there all the same, and the poster pressed (the owner's iPhone). */
    @Test fun searchOnceOwnFilm() { for (wide in listOf(false, true)) runComposeUiTest {
        if (wide) area = 1280.dp to 1100.dp else { area = 390.dp to 1400.dp; phone = true }
        val x = Source("Kkys", "P", "zh"); val film = Title("Fast Five", "movie/51494", TMDB, "https://image.tmdb.org/t/p/w342/five.jpg", type = "Movie", year = 2011)
        val theirs = Title("速度与激情5", "https://site.example/5", x.id, "https://site.example/5.jpg", mapOf("Referer" to "https://site.example/"), "TvSeries", 2011)
        lateinit var art: TitleArt; val posters = LinkedHashSet<String?>()
        look("search-once-own-film${if (wide) "-wide" else ""}", 0, { s, n -> waitForIdle()
            waitUntil(timeoutMillis = 8000) { mainClock.advanceTimeBy(100); onAllNodesWithText("The Fast and the Furious Collection", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val page = n.stack.last() as Screen.DetailsOf; assertEquals(theirs.key, page.title.key); assertEquals("51494", s.foundFilm(theirs))
            page.places!!.postered(theirs).let { assertEquals(film.poster, it.poster); assertEquals(null, it.posterHeaders); assertEquals(theirs.key, it.key) }
            // The picture at its top too: the poster pressed, then TMDB's wide one, never the site's (which gives its own poster as its background).
            waitUntil(timeoutMillis = 8000) { mainClock.advanceTimeBy(100); art.settled }; assertTrue(art.wide!!.endsWith("/five-wide.jpg"), art.wide); assertEquals(setOf(film.poster), posters)
        }) { s, n -> remember { s.setKeys { it.copy(tmdb = "k") }; s.titles.find("速度与激情", "x", emptyList(), emptyList())
                n.openFound(s, OneTitle(film, listOf(TitleAt(null, film), TitleAt(x, theirs)), setOf(), null), s.titles.run!!)
                (n.stack.last() as Screen.DetailsOf).details = Details(theirs, "Dom.", "https://site.example/5-background.jpg", emptyList(), null, null, listOf(Episode("正片", null, 1, "e1", null, null, null)), emptyList()) }
            CompositionLocalProvider(LocalWide provides wide) { val sc = n.stack.last() as Screen.DetailsOf; art = rememberTitleArt(sc, sc.details, false); SideEffect { posters += art.poster }; DetailsScreen(sc, n) } }
    } }
    /** A title found opens at once; its page says how many sources have it, and the choice of them swaps the page. */
    @Test fun searchOncePlaces() { for (lang in listOf("en", "ta")) for (narrow in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true } else area = 1280.dp to 800.dp
        look("search-once-places-$lang${if (narrow) "-phone" else ""}", 0, { s, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            waitUntil(timeoutMillis = 5000) { mainClock.advanceTimeBy(100); n.stack.isNotEmpty() || onAllNodesWithTag("foundTitle").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("foundTitle")))[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            val page = n.stack.last() as Screen.DetailsOf; assertTrue(page.title.source != TMDB, "opened at Explore, not a source"); assertEquals(3, page.places!!.count)
            val b = onAllNodes(hasText(counted(3, "source")) and hasClickAction()); b[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
            val sheet = assertNotNull(n.sheet); assertEquals(tr("Sources"), sheet.title); assertEquals(0, sheet.chosen); assertEquals(tr("Explore"), sheet.actions[3].first)
            val other = sheet.actions[1].first; sheet.actions[1].second(); waitForIdle(); val now = n.stack.last() as Screen.DetailsOf
            assertEquals(1, n.stack.size, "a page over the page"); assertTrue(now.title.source.endsWith(other) && now.places === page.places)
        }) { s, n -> remember { foundOnce(s, n) }; CompositionLocalProvider(LocalWide provides !narrow) { Box(Modifier.fillMaxSize()) { (n.stack.lastOrNull() as? Screen.DetailsOf)?.let { DetailsScreen(it, n) } ?: SearchScreen(n); n.sheet?.let { SheetPanel(it, n, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /** Search opened from Explore searches Explore only, with the filters chosen there; opened from Home, everywhere again. */
    @Test fun searchFromExplore() { runComposeUiTest {
        look("search-from-explore", 0, { s, n ->
            val w = if (s.prefs.categories) s.prefs.mediaNow.exploring!! else s.prefs.exploring
            n.tab = Tab.Explore; n.seek = Seek(year = 2024, genre = n.seek.genre); n.openSearch(s)
            assertEquals(Tab.Explore, n.tab); assertTrue(n.searchExplore); assertEquals(2024, n.searchFind(w).seek.year)
            n.tab = Tab.Search; n.openSearch(s); assertTrue(n.searchExplore, "already there")
            n.tab = Tab.Home; n.openSearch(s); assertTrue(!n.searchExplore && !n.searchHere)
        }) { _, _ -> }
    } }
    @Test fun oneSearchClicks() { runComposeUiTest {
        area = 1280.dp to 800.dp
        val found = Page((1..7).map { Title("Interstellar $it", "movie/$it", TMDB, null, null, "Movie", 2014) }, false)
        look("one-search-clicks", 0, { _, n -> waitForIdle()
            val hint = tr("Search “{1}”", "interstellar")
            // Put away what it suggests first, as a person would.
            onRoot().performTouchInput { click(bottomCenter - androidx.compose.ui.geometry.Offset(0f, 20f)) }; waitForIdle()
            assertTrue(onAllNodesWithText(hint).fetchSemanticsNodes().isEmpty(), "suggestions still open")
            onAllNodes(hasText(tr("Shows")) and hasClickAction())[0].performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            assertEquals("tv", n.searchFind(Exploring.Films).kind)
            assertTrue(onAllNodesWithText(hint).fetchSemanticsNodes().isEmpty(), "suggestions opened by the switch")
            onAllNodes(hasText(tr("Films")) and hasClickAction())[0].performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            assertTrue(onAllNodesWithText(hint).fetchSemanticsNodes().isEmpty(), "suggestions opened by the switch again")
            onAllNodes(hasText(tr("Filters")) and hasClickAction())[0].performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            assertNotNull(n.filters); n.filters = null; n.closedSheet++; mainClock.advanceTimeBy(500); waitForIdle()
            onNode(hasText(tr("Filters")) and hasClickAction()).assertIsFocused()
            assertTrue(onAllNodesWithText(hint).fetchSemanticsNodes().isEmpty(), "suggestions opened as Filters closed")
        }) { s, n -> remember {
            s.setKeys { it.copy(tmdb = "k") }
            n.query.edit { replace(0, length, "interstellar") }; n.searchExplore = true
            n.searchFind(Exploring.Films).also { it.asked = "interstellar"; it.askedFor = Triple("interstellar", Seek(), null); it.pager = Pager(CoroutineScope(Dispatchers.Unconfined), found) { found } }
        }; SearchScreen(n) }
    }; }
    /** Where, from one source (Home's search) to the category: every source of the category is asked, not the one in use alone. */
    @Test fun oneSearchWhere() { runComposeUiTest {
        area = 1280.dp to 800.dp
        look("one-search-where-category", 0, { s, n ->
            runBlocking { fill(s) }; n.searchHere = true; n.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(2000); waitForIdle()
            assertEquals(1, s.finder.total, "one source")
            val pool = s.sources.filter { s.prefs.mediaNow in s.prefs.mediaOf(it) }.size
            onAllNodes(hasText(s.current!!.name) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            val sheet = assertNotNull(n.sheet)
            val name = if (s.prefs.categories) s.prefs.mediaNow.label else tr("Everywhere")
            sheet.actions.first { it.first == name }.second(); n.sheet = null; n.closedSheet++; mainClock.advanceTimeBy(2000); waitForIdle()
            assertTrue(!n.searchHere, "still one source")
            waitUntil(timeoutMillis = 5000) { s.titles.run != null }; val total = s.titles.run!!.let { it.total + it.skipped.size }
            assertTrue(total > 1 && total >= pool, "asked $total of $pool")
        }) { _, n -> SearchScreen(n) }
        // Where's choices begin with their logos, the source in use right after Explore only.
        look("one-search-where-logos", 0, { s, n ->
            runBlocking { fill(s) }; s.setKeys { it.copy(tmdb = "k") }; waitForIdle()
            onAllNodes(hasText(if (s.prefs.categories) s.prefs.mediaNow.shortLabel else tr("Everywhere")) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            val sheet = assertNotNull(n.sheet); val names = sheet.actions.map { it.first }
            assertEquals(names.indexOf(tr("Explore only")) + 1, names.indexOf(s.current!!.name), "$names")
            assertTrue(names.indices.all { sheet.leads?.invoke(it) != null })
            assertEquals(s.current!!.name, sheet.leads!!(names.indexOf(s.current!!.name))!!.name)
            assertEquals(tr("In use"), sheet.leads!!(names.indexOf(s.current!!.name))!!.tag); onNodeWithText(tr("In use")).assertExists()
        }) { _, n -> Box(Modifier.fillMaxSize()) { SearchScreen(n); n.sheet?.let { SheetPanel(it, n, Modifier) } } }
    } }
    /** A filter a source can't answer (a country): its titles are kept where Explore, asked with the filter, found them by name; its kind and year where it says them. */
    @Test fun oneSearchDeepFilter() {
        val korean = searchNames(listOf(Title("Captain Han", "tv/1", TMDB, null, null, "TvSeries", 2024))) { listOf("Capture Her") }
        fun t(name: String, type: String? = null, year: Int? = null) = Title(name, name, "K/K", null, null, type, year)
        assertTrue(searchFits(t("Capture Her - Captain Han"), null, null, korean))
        assertTrue(searchFits(t("Capture Her"), null, null, korean))
        assertTrue(searchFits(t("Captain Han - Season 1"), null, null, korean))
        assertTrue(searchFits(t("Captain Han (2024)"), null, null, korean))
        assertTrue(!searchFits(t("Captain America: Civil War", "Movie", 2016), null, null, korean))
        assertTrue(!searchFits(t("Marvel's WandaVision - Season 1"), null, null, korean))
        // Without such a filter, its kind and year where it says them; one that says nothing is kept.
        assertTrue(!searchFits(t("A", "Movie"), "tv", null, null)); assertTrue(searchFits(t("A", "TvSeries"), "tv", null, null)); assertTrue(searchFits(t("A"), "tv", 2014, null))
        assertTrue(!searchFits(t("A", null, 2013), null, 2014, null))
    }
    /**
     * Explore's filters in one panel that stays open: a phone's lines open in place to their choices, a computer's show the choices of the
     * one the focus is on beside them; two filters set one after the other without it closing, in a long language and a short one.
     */
    @Test fun filtersPanel() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true } else area = 1280.dp to 800.dp
        look("filters-panel-$lang${if (narrow) "-phone" else ""}", 0, { _, n -> runBlocking { Lang.use(lang) }; waitForIdle()
            // On a computer Filters is on the line of Where and Films | Shows.
            if (!narrow) assertEquals(onNodeWithText(tr("Explore only")).fetchSemanticsNode().boundsInRoot.center.y, onAllNodes(hasText(tr("Filters")) and hasClickAction())[0].fetchSemanticsNode().boundsInRoot.center.y, 2f)
            onAllNodes(hasText(tr("Filters")) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            assertNotNull(n.filters)
            val xf = n.searchFind(Exploring.Films)
            fun press(text: String) = onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            // Origin: South Korea.
            press(tr("Origin")); waitForIdle(); press(countryShown("KR")); waitForIdle()
            assertTrue(countryShown("KR").startsWith("\uD83C\uDDF0\uD83C\uDDF7 "), "its flag first")
            assertEquals("KR", xf.seek.country); assertNotNull(n.filters, "still open")
            // Then the year, without opening it again.
            press(tr("Year")); waitForIdle()
            press("2025"); waitForIdle()
            assertEquals(2025, xf.seek.year); assertEquals("KR", xf.seek.country); assertNotNull(n.filters, "still open")
            // A phone: the line it was set on is closed again, its value at its end.
            if (narrow) onAllNodesWithText(countryShown("KR")).assertCountEquals(2)
        }) { s, n -> remember { s.setKeys { it.copy(tmdb = "k") }; n.searchExplore = true }
            CompositionLocalProvider(LocalWide provides !narrow) { Box(Modifier.fillMaxSize()) { SearchScreen(n); n.filters?.let { FiltersPanel(it, n, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /** Language is among the filters of anime and manga too, in Search and in Explore (someone missed it there); novels, all Japanese on AniList, have none. */
    @Test fun filtersLanguage() { for (explore in listOf(false, true)) for (narrow in listOf(true, false)) runComposeUiTest {
        if (narrow) { area = 390.dp to 800.dp; phone = true } else area = 1280.dp to 800.dp
        look("filters-language${if (explore) "-explore" else ""}${if (narrow) "-phone" else ""}", 0, { s, n -> waitForIdle()
            fun press(text: String) = onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            fun chosen() = if (explore) n.seek.language else n.searchFind(Exploring.Anime).seek.language
            fun panel(k: Exploring) = seekGroups(s, k, Seek(), {}).any { it.name == tr("Language") }
            assertTrue(panel(Exploring.Films) && panel(Exploring.Anime) && panel(Exploring.Manga)); assertTrue(!panel(Exploring.Novels))
            if (explore) runOnUiThread { n.filters = FilterPanel({ seekGroups(s, Exploring.Anime, n.seek, { f -> n.seek = f(n.seek) }) }) { n.seek = Seek() } }
            else onAllNodes(hasText(tr("Filters")) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitForIdle(); press(tr("Language")); waitForIdle(); press(tr("Korean")); waitForIdle(); assertEquals("ko", chosen()); assertNotNull(n.filters, "still open")
            // Taken away with a press of its chip.
            runOnUiThread { n.filters = null }; waitForIdle(); if (explore && narrow) return@look // A phone's Explore has its Filters lit, no chips.
            press(tr("Korean")); waitForIdle(); assertEquals(null, chosen())
        }) { s, n -> remember { s.setPrefs { it.copy(categories = true) }; s.useMedia(Media.Anime); n.searchExplore = true }
            CompositionLocalProvider(LocalWide provides !narrow) { Box(Modifier.fillMaxSize()) { if (explore) ExploreScreen(n) else SearchScreen(n); n.filters?.let { FiltersPanel(it, n, Modifier) } } } }
    } }
    /** Explore on a phone with Manga chosen: its three tabs at the top in a long language and a short one, the search and filters still beside them. */
    @Test fun exploreTabs() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("explore-tabs-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            // The category is chosen on Home's button: no tabs of its own, its filters first.
            assertTrue(onAllNodesWithText(tr("Films & shows")).fetchSemanticsNodes().isEmpty())
            mainClock.advanceTimeBy(2000); waitForIdle()
            val name = onNodeWithText(Media.Manga.label).fetchSemanticsNode().boundsInRoot
            assertTrue(name.left >= 0f, "$name")
        }) { s, n ->
            LaunchedEffect(Unit) { s.useMedia(Media.Manga) }
            CompositionLocalProvider(LocalWide provides false) { ExploreScreen(n) }
        }
    }; runBlocking { Lang.use("en") } }
    /** Without categories, a phone's Explore has its own tabs again as one pill (three didn't fit), beside its search and filters. */
    @Test fun exploreWithoutCategories() { for (lang in listOf("en", "ta")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("explore-old-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); mainClock.advanceTimeBy(2000); waitForIdle()
            onNodeWithText(tr("Films & shows")).assertExists(); assertTrue(onAllNodesWithText(tr("Manga")).fetchSemanticsNodes().isEmpty())
            val pill = onNodeWithText(tr("Films & shows")).fetchSemanticsNode().boundsInRoot; assertTrue(pill.left >= 0f && pill.right <= 390f * density.density, "$pill")
        }) { s, n ->
            LaunchedEffect(Unit) { s.setPrefs { it.copy(categories = false) } }
            CompositionLocalProvider(LocalWide provides false) { ExploreScreen(n) }
        }
    }; runBlocking { Lang.use("en") } }
    /** Explore on a computer or television, without categories and Thai BL chosen: one pill for what it explores, one Filters button and only the two filters in use (each taken away with a press), not twelve chips. */
    @Test fun exploreWide() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 1280.dp to 720.dp
        look("explore-wide-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; waitForIdle(); mainClock.advanceTimeBy(2000); waitForIdle()
            onNodeWithText(tr("Films & shows")).assertExists(); onNodeWithText(tr("Filters")).assertExists()
            for (gone in listOf("Anime", "Manga", "Genre", "Year", "Rating", "Language", "Origin", "Topic", "Reset")) assertTrue(onAllNodesWithText(tr(gone)).fetchSemanticsNodes().isEmpty(), gone)
            onNodeWithText(tr("Boys' love")).assertExists(); val last = onNodeWithText(countryShown("TH")).fetchSemanticsNode().boundsInRoot
            assertTrue(last.right <= 1280f * density.density, "$last")
            onNodeWithText(tr("Boys' love")).performClick(); waitForIdle()
            assertNull(n.seek.topic); assertTrue(onAllNodesWithText(tr("Boys' love")).fetchSemanticsNodes().isEmpty()); assertEquals("TH", s.prefs.exploreCountry)
        }) { s, n ->
            LaunchedEffect(Unit) { s.setPrefs { it.copy(categories = false, exploreCountry = "TH") }; n.seek = Seek(topic = "Boys' love") }
            ExploreScreen(n)
        }
    }; runBlocking { Lang.use("en") } }
    /** A Nuvio collection, cut down: a wide spotlight on a TMDB list, a row of studios each with two searches. */
    private val nuvioFile = """[{"id":"c1","title":"Spotlight","folders":[{"id":"f1","title":"The Headliner","tileShape":"LANDSCAPE","coverImageUrl":"https://art.example/head.png","sources":[{"title":"The Headliner","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"LIST","tmdbId":"8687275"}]}]},
        {"id":"c2","title":"Studios","folders":[{"id":"f2","title":"A24","coverImageUrl":"https://art.example/a24.png","sources":[{"title":"Recent","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COMPANY","tmdbId":41077},{"title":"Best rated","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COMPANY","tmdbId":41077,"sortBy":"vote_average.desc"}]},
        {"id":"f3","title":"Neon","coverImageUrl":"https://art.example/neon.png","sources":[{"title":"Recent","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COMPANY","tmdbId":90733}]}]}]"""
    /** Explore with a Nuvio collection: its rows of folders first, before TMDB's; a folder of one search opens to its titles. On a television and a phone, in a long language and a short one. */
    @Test fun nuvioExplore() { for ((where, lang) in listOf("tv" to "en", "phone" to "ta", "tv" to "zh")) runComposeUiTest {
        if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 960.dp to 540.dp
        try {
            look("nuvio-explore-$where-$lang", 0, { s, n ->
                runBlocking { Lang.use(lang); s.setKeys { it.copy(tmdb = "key") }; assertNotNull(s.importNuvio(nuvioFile)) }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                // Its rows' names as a source's are said: "Spotlight" is Featured, in the person's words.
                onNodeWithText(said("Spotlight")).assertExists(); onNodeWithText("Studios").assertExists()
                // Only the collection's rows.
                assertTrue(onAllNodesWithText(tr("Trending films")).fetchSemanticsNodes().isEmpty())
                // No switch in the head (Nuvio | Add-ons | Explore): the collection is Explore's, TMDB's catalog chosen in Settings.
                assertTrue(onAllNodesWithText("Nuvio").fetchSemanticsNodes().isEmpty()); assertTrue(onAllNodesWithText("Add-ons").fetchSemanticsNodes().isEmpty())
                runOnIdle { n.openFolder(s, s.nuvio[0].folders[0]) }
                assertEquals("The Headliner", (n.stack.last() as Screen.Listing).name)
                // TMDB's catalog chosen: its rows, not the collection's.
                runOnIdle { n.stack.clear(); s.setPrefs { it.copy(exploreFrom = "explore") } }; repeat(3) { Thread.sleep(60); waitForIdle() }
                assertTrue(onAllNodesWithText(said("Spotlight")).fetchSemanticsNodes().isEmpty())
                // The collection turned on beside it in Settings: Nuvio | TMDB in the head, a press going back to the collection.
                runOnIdle { s.setPrefs { it.withCatalog(Catalog.Nuvio, true) } }; repeat(3) { Thread.sleep(60); waitForIdle() }; onNodeWithText("TMDB").assertExists(); repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithText("Nuvio").assertExists().performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
                assertEquals("nuvio", s.prefs.exploreFrom); onNodeWithText(said("Spotlight")).assertExists()
            }) { _, n -> CompositionLocalProvider(LocalWide provides (where != "phone")) { ExploreScreen(n) } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** Explore with add-ons that have catalogs, as it ships: no switch and no Add-ons (their rows are their sources' on Home), only its films and shows, until Settings says otherwise. */
    @Test fun addonsNotInExplore() = runComposeUiTest {
        area = 960.dp to 540.dp
        look("addons-not-in-explore", 0, { s, _ ->
            runBlocking { s.setKeys { it.copy(tmdb = "key") }; s.addAddon("v3-cinemeta.strem.io").join(); assertTrue(s.addAddon("https://pengu.x").await()) }
            repeat(3) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText("Add-ons").fetchSemanticsNodes().isEmpty()); assertTrue(onAllNodesWithText("Pengu Play").fetchSemanticsNodes().isEmpty())
            onNodeWithText(tr("Filters")).assertExists()
            // The add-ons' catalogs chosen in Settings: their rows here, still without the switch.
            runOnIdle { s.setPrefs { it.copy(exploreFrom = "addons") } }; repeat(4) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText("Add-ons").fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodesWithText("Pengu Play").fetchSemanticsNodes().isNotEmpty())
        }) { _, n -> ExploreScreen(n) }
    }
    /** Explore's Add-ons beside the collection, both turned on (on a phone a line of its own, as wide as the screen), a chip for each add-on, its catalogs' rows saying whose; one add-on's chip, its rows alone. */
    @Test fun addonsExplore() { for ((where, lang) in listOf("tv" to "en", "phone" to "ta", "tv" to "zh")) runComposeUiTest {
        if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 960.dp to 540.dp
        var fm: androidx.compose.ui.focus.FocusManager? = null
        try {
            look("addons-explore-$where-$lang", 0, { s, n ->
                runBlocking { Lang.use(lang); s.setKeys { it.copy(tmdb = "key") }; s.setPrefs { it.withCatalog(Catalog.Addons, true) }; s.addAddon("v3-cinemeta.strem.io").join(); assertTrue(s.addAddon("https://pengu.x").await()) }
                repeat(3) { Thread.sleep(60); waitForIdle() }
                // Explore's own until Add-ons is chosen.
                onNodeWithText(tr("Add-ons")).assertExists().performClick(); repeat(4) { Thread.sleep(60); waitForIdle() }
                assertEquals("addons", s.prefs.exploreFrom)
                // Cinemeta's own row once (not again as Pengu Play's), and Pengu Play's series: each saying whose.
                // Its chip and its row's name: Cinemeta's Popular comes first, once.
                assertEquals(2, onAllNodesWithText("Cinemeta").fetchSemanticsNodes().size)
                assertTrue(onAllNodesWithText(tr("Filters")).fetchSemanticsNodes().isEmpty())
                // One add-on's chip: its rows alone, Cinemeta's through it.
                onAllNodesWithText("Pengu Play")[0].performClick(); repeat(4) { Thread.sleep(60); waitForIdle() }
                assertEquals(1, onAllNodesWithText("Cinemeta").fetchSemanticsNodes().size)
                // Its rows, not saying whose (its chip says it): Pengu Play only on its chip.
                assertTrue(onAllNodesWithText(tr("View more")).fetchSemanticsNodes().isNotEmpty()); assertEquals(1, onAllNodesWithText("Pengu Play").fetchSemanticsNodes().size)
                // Left from View more: into its own row, not up to whatever is nearest above it (Search's filters, on the projector).
                if (where == "tv" && lang == "en") {
                    val more = onAllNodes(hasText(tr("View more")) and hasClickAction()).onFirst()
                    more.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                    val at = more.fetchSemanticsNode().boundsInRoot
                    runOnIdle { fm!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Left) }; waitForIdle()
                    val to = onAllNodes(isFocused()).fetchSemanticsNodes().first().boundsInRoot
                    assertTrue(to.top >= at.bottom, "Left from View more went to $to, above its row (it is at $at)")
                }
                // A title opened from them and back (as a user asked): its own page, never Search (the owner), then still that add-on's rows, not all of them again.
                val tab = n.tab; onAllNodes(hasClickAction() and (hasText("A film") or hasContentDescription("A film") or hasAnyDescendant(hasText("A film")))).onFirst().performClick(); repeat(2) { Thread.sleep(60); waitForIdle() }
                assertEquals("A film", (n.stack.last() as Screen.DetailsOf).title.name); assertEquals(tab, n.tab); assertEquals("", n.query.text.toString())
                assertTrue(onAllNodesWithText("Pengu Play").fetchSemanticsNodes().isEmpty())
                runOnIdle { n.pop() }; repeat(4) { Thread.sleep(60); waitForIdle() }
                assertEquals(1, onAllNodesWithText("Cinemeta").fetchSemanticsNodes().size); assertEquals(1, onAllNodesWithText("Pengu Play").fetchSemanticsNodes().size)
            }) { _, n -> fm = androidx.compose.ui.platform.LocalFocusManager.current; CompositionLocalProvider(LocalWide provides (where != "phone")) { if (n.stack.isEmpty()) ExploreScreen(n) } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** Explore's film, its Stremio card in Watch on pressed (asked on Discord): its streams listed over the page at once, not the add-ons' own page first. */
    @Test fun exploreStremioCardLists() = runComposeUiTest {
        area = 390.dp to 844.dp; phone = true; touch = true
        val a = Title("A film", "movie/27205", TMDB, null, null, "Movie", 2026)
        val d = Details(a, "A story.", null, emptyList(), 100, null, emptyList(), emptyList(), emptyList(), null, ids = mapOf("imdb" to "tt1"))
        look("explore-stremio-card", 0, { s, n ->
            runBlocking { assertTrue(s.addAddon("https://pengu.x").await()) }
            repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodes(hasScrollToKeyAction())[0].performScrollToKey("where"); waitForIdle()
            onNodeWithText(STREMIO).performClick(); repeat(4) { Thread.sleep(60); waitForIdle() }
            assertEquals(tr("Which stream?"), n.sheet?.title)
            assertTrue(n.stack.none { it is Screen.DetailsOf })
            assertTrue(n.sheet!!.actions.any { "Pengu Play" in it.first })
        }) { _, nav -> val sc = remember { Screen.DetailsOf(a).also { it.details = d } }; ExploredScreen(sc, nav) }
    }
    /** A folder of several searches: a row of each, its name at the top and where its titles come from; in Settings, the collection's row says how many rows it has. */
    @Test fun nuvioFolder() { for ((where, lang) in listOf("tv" to "en", "phone" to "ta", "tv" to "zh")) runComposeUiTest {
        if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 960.dp to 540.dp
        try {
            val films = (1..8).map { Title("Film $it", "movie/$it", TMDB, type = "Movie") }
            look("nuvio-folder-$where-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithText("A24").assertExists(); onNodeWithText("Recent").assertExists(); onNodeWithText("Best rated").assertExists(); onNodeWithText("TMDB").assertExists()
                // Each row's titles came after it showed: it starts at its first, at the page's edge, not scrolled to where its placeholder was.
                val first = onAllNodesWithText("Film 1")[0].fetchSemanticsNode().boundsInRoot; val edge = (if (where == "phone") 20 else 56) * density.density
                assertTrue(kotlin.math.abs(first.left - edge) < 2 * density.density, "$first")
            }) { s, n ->
                // As a folder's rows are: each asks for its first page once it shows.
                val f = remember { Screen.Folder(parseNuvioCollection(nuvioFile)!![1].folders[0], listOf("Recent", "Best rated").map { FolderRow(it, "TMDB", Pager(s.scope, null) { k -> if (k == 1) { delay(50); Page(films, true) } else Page(emptyList(), false) }) }) }
                CompositionLocalProvider(LocalWide provides (where != "phone")) { NuvioFolderScreen(f, n) }
            }
            if (where == "phone") { area = 390.dp to 844.dp; phone = true }
            look("nuvio-setting-$where-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); s.importNuvio(nuvioFile) }; repeat(3) { Thread.sleep(60); waitForIdle() }
                onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(tr("Import a Nuvio collection"))); waitForIdle()
                onNodeWithText(tr("Import a Nuvio collection")).assertExists(); onNodeWithText(tr("{1} rows", 2)).assertExists()
            }) { _, n -> CompositionLocalProvider(LocalWide provides (where != "phone")) { SettingPage(Part.Backup, n) } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** Settings, Downloads on a computer: which folder they are kept in, its path, and to open it, in a long language and a short one, narrow. */
    @Test fun downloadFolders() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("download-folders-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Keep them in")).assertExists(); onNodeWithText(Folder.Own.label).assertExists(); onNodeWithText("/tmp/none/downloads").assertExists(); onNodeWithText(tr("Open the folder")).assertExists() }) { _, n -> SettingPage(Part.Downloads, n) }
    }; runBlocking { Lang.use("en") } }
    /** Keep watching as posters on a phone: a long badge kept within the poster, where it is and what is left each a line beneath. */
    @Test fun watchPosters() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 430.dp to 360.dp; phone = true
        look("watch-posters-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("{1} min left", 17L)).assertExists(); onNodeWithText(tr("New episode")).assertExists() }) { _, _ ->
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, 1, 3, null), 118.dp, 0, Modifier, {}, {}, posters = true) {}
                WatchCard(Progress(t, "1", "a", 0, 0, 0, 1, 4, null, newEpisode = true), 118.dp, 0, Modifier, {}, {}, posters = true) {}
                WatchCard(Progress(t, "1", "a", 9, 10, 0, 1, 4, null, caughtUp = true), 118.dp, 0, Modifier, {}, {}, posters = true) {}
            }
        }
    }; runBlocking { Lang.use("en") } }
    /** Keep watching wide, with the title's own picture where there is one, else the episode's. */
    @Test fun watchBackdrops() = runComposeUiTest {
        area = 700.dp to 260.dp; phone = true
        look("watch-backdrops", 0) { _, _ ->
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, 1, 3, "still", backdrop = "wide"), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
                WatchCard(Progress(t, "1", "a", 0, 0, 0, 1, 4, "still", newEpisode = true), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
                WatchCard(Progress(t, "1", "a", 9, 10, 0, 1, 4, null, caughtUp = true), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
            }
        }
    }
    /** All of Keep watching on its own page, past Home's 20 (24 with a tracker's): as a grid, how many, Clear all at its top; in a long language and a short one. */
    @Test fun watchingAll() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("watching-all-$lang", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; repeat(30) { s.opened(t.copy(url = "w$it", name = "Show $it"), eps[0]) }; waitForIdle()
            val m = s.prefs.mediaNow
            assertEquals(20, s.watchingIn(m, false).size); assertEquals(30, s.watchingIn(m, true).size)
            onNodeWithText(counted(30, "title")).assertExists(); onNodeWithText(tr("Clear all")).assertExists(); onAllNodesWithText("Show 29").onFirst().assertExists()
        }) { s, n -> WatchingScreen(Screen.Watching(s.prefs.mediaNow), n) }
    }; runBlocking { Lang.use("en") } }
    /** A new version's sheet: its notes in parts, the buttons beneath them; on a phone from the bottom, wide beside the page. */
    @Test fun updateNotes() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
        val md = File("../dist/v0.9.0-beta.6/NOTES.md").takeIf { it.exists() }?.readText() ?: SIX
        look("update-notes-$lang-${if (wide) "wide" else "phone"}", 0, { s, n -> runBlocking { Lang.use(lang) }; n.sheet = updateSheet(s, Release("0.9.0-beta.6", md, "https://x", "https://x/a.apk")); waitForIdle()
            onNodeWithText(tr("Update now")).assertExists(); onNodeWithText(tr("Later")).assertExists(); onNodeWithText(tr("New").uppercase()).assertExists(); onNodeWithText("Your Trakt", substring = true).assertExists() }) { _, n ->
            CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } }
        }
    }; runBlocking { Lang.use("en") } }
    /** The update coming down: how far, how fast, how long; Cancel and Hide, and the pill once it is put away; stopped. In Tamil and Chinese too. */
    @Test fun updateProgress() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
        look("update-progress-$lang-${if (wide) "wide" else "phone"}", 0, { s, _ -> runBlocking { Lang.use(lang) }
            s.selfUpdate.apply { coming = Release("0.9.0", "", "https://x", "https://x/a.zip"); step = UpdateStep.Down; got = 56_400_000; whole = 91_000_000; speed = 4_800_000; open = true }; waitForIdle()
            onNodeWithText(tr("Downloading Streamlah {1}", "0.9.0")).assertExists(); onNodeWithText("61%").assertExists(); onNodeWithText(amountText(56_400_000, 91_000_000)).assertExists()
            onNodeWithText(tr("{1} left", clock(8000))).assertExists(); onNodeWithText(tr("Cancel")).assertExists(); onNodeWithText(tr("Hide")).performClick(); waitForIdle()
            assertFalse(s.selfUpdate.open); onNodeWithText(tr("Updating · {1}%", 61)).assertExists()
            s.selfUpdate.apply { step = UpdateStep.Failed; failed = tr("The connection stopped at {1}%", 48); open = true }; waitForIdle()
            onNodeWithText(tr("The update didn't finish")).assertExists(); onNodeWithText(tr("Try again")).assertExists(); onNodeWithText(tr("Download page")).assertExists()
            s.selfUpdate.apply { step = UpdateStep.Down; failed = null; open = true } }) { s, _ ->
            CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { Slides(s.selfUpdate.takeIf { it.open }) { _, slide -> UpdatePanel(s, slide) }; UpdatePill(s, Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 84.dp)) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** A new version offered in the card at the top, then the same card as it comes down: on a phone and wide, in Tamil and Chinese too. */
    @Test fun updateBanner() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(true, false)) for (down in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 300.dp; phone = true } else area = 960.dp to 200.dp
        val r = Release("1.1.0-beta.7", "", "https://x", "https://x/a.apk", 65_000_000)
        look("update-banner-$lang-${if (wide) "wide" else "phone"}-${if (down) "down" else "offer"}", 0, { s, _ -> runBlocking { Lang.use(lang) }
            if (down) s.selfUpdate.apply { coming = r; step = UpdateStep.Down; got = 59_800_000; whole = 65_000_000 } else s.selfUpdate.offered = r; waitForIdle()
            if (down) onNodeWithText(tr("Downloading {1}%", 92)).assertExists() else { onNodeWithText(tr("What's new")).assertExists(); onNodeWithText(tr("Update")).assertExists() }
            onNodeWithText(r.version, substring = true).assertExists() }) { s, n ->
            CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { UpdateBanner(s, n, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(12.dp)) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** On a TV the card at the top takes the remote as it comes, on Update; once that is chosen the remote is on ⓘ (the way to Cancel), not lost. */
    @Test fun updateBannerRemote() = runComposeUiTest {
        area = 960.dp to 200.dp
        val r = Release("1.1.0-beta.7", "", "https://x", "https://x/a.apk", 65_000_000)
        look("update-banner-tv", 0, { s, _ ->
            s.selfUpdate.offered = r; waitForIdle()
            waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Update"))).fetchSemanticsNodes().isNotEmpty() }
            s.selfUpdate.apply { offered = null; coming = r; step = UpdateStep.Down; got = 30_000_000; whole = 65_000_000 }; waitForIdle()
            waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused() and hasText(tr("Streamlah {1}", r.version), substring = true)).fetchSemanticsNodes().isNotEmpty() }
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; waitForIdle()
            assertTrue(s.selfUpdate.open, "OK on ⓘ didn't open the panel")
        }) { s, n -> Box(Modifier.fillMaxSize()) { UpdateBanner(s, n, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(12.dp)) } }
    }
    /**
     * An iPhone's update, put in place by the app StreamLah was installed with: the card says Get it, and that opens the steps with
     * Download .ipa (on a phone in Tamil and Chinese too), never pretending to install it.
     */
    @Test fun updateSideload() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 760.dp; phone = true
        val r = Release("1.4.0", "", "https://x", null, 92_000_000, sideload = "https://x/streamlah-ios-unsigned-v1.4.0.ipa")
        look("update-sideload-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }
            s.selfUpdate.offered = r; waitForIdle()
            onNodeWithText(tr("Get it")).performClick(); waitForIdle()
            assertEquals(r, s.selfUpdate.sideloading); assertEquals(UpdateStep.Idle, s.selfUpdate.step)
            onNodeWithText(tr("Download .ipa")).assertExists(); onNodeWithText(tr("Install it over this one")).assertExists() }) { s, n ->
            Box(Modifier.fillMaxSize()) { UpdateBanner(s, n, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(12.dp)); Slides(s.selfUpdate.sideloading) { r, slide -> SideloadPanel(s, r, slide) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** Swiped up, the card goes as its ✕ does; swiped while the update comes down, it hides (the pill too) and the download goes on. */
    @Test fun updateBannerSwiped() = runComposeUiTest {
        area = 390.dp to 300.dp; phone = true
        val r = Release("1.4.0", "", "https://x", "https://x/a.apk", 65_000_000)
        look("update-banner-swiped", 0, { s, _ ->
            s.selfUpdate.offered = r; waitForIdle()
            onNodeWithText(tr("Streamlah {1}", r.version)).performTouchInput { swipeUp(centerY, centerY - 300f, 150) }; waitForIdle()
            assertEquals(null, s.selfUpdate.offered, "swiped up, the offer stayed")
            s.selfUpdate.apply { coming = r; step = UpdateStep.Down; got = 30_000_000; whole = 65_000_000 }; waitForIdle()
            onNodeWithText(tr("Streamlah {1}", r.version)).performTouchInput { swipeLeft(centerX, centerX - 600f, 150) }; waitForIdle()
            assertTrue(s.selfUpdate.away, "swiped while downloading, it stayed"); assertEquals(UpdateStep.Down, s.selfUpdate.step, "the swipe stopped the download")
            onAllNodesWithText(tr("Streamlah {1}", r.version)).assertCountEquals(0)
        }) { s, n -> Box(Modifier.fillMaxSize()) { UpdateBanner(s, n, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(12.dp)) } }
    }
    /** Live TV's row and page on a phone; round channels (Settings, Live TV) too, in Tamil and Chinese as well, for their names under the circles. */
    @Test fun liveTv() { for ((lang, round) in listOf("en" to false, "ta" to false, "zh" to false, "en" to true, "ta" to true, "zh" to true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-$lang" + if (round) "-round" else "", 0, { s, _ -> runBlocking { Lang.use(lang); if (round) s.setPrefs { it.copy(liveRound = true) }; assertEquals(counted(6, "channel"), s.live.add("https://tv/list.m3u")); s.live.load(); repeat(20) { if (!s.live.loading) return@repeat; Thread.sleep(50) } }; waitForIdle(); assertEquals(2, onAllNodesWithText(tr("Live TV")).fetchSemanticsNodes().size)
            // The page, worked out away from the screen's thread, has come: the channel in the row and in the grid, and the groups.
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("CNN Headlines").fetchSemanticsNodes().size == 2 }; onNodeWithText("News").assertExists() }) { _, nav ->
            Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
        }
    }; runBlocking { Lang.use("en") } }
    /**
     * Live TV as drawn (Modernise): on a TV or a computer, where the channels come from is a list beside them (All channels with how
     * many, each country with its flag and its count), Free channels by country and Live TV settings under it, the groups saying how
     * many they hold, a heading saying what is shown, and each tile which playlist it is from while they are mixed. A remote goes Left
     * from the channels' first column to the list, Right back to where it was, Up to the chips. A phone, in Tamil and Chinese: one column.
     */
    @Test fun liveModern() { for ((where, lang) in listOf("tv" to "en", "wide" to "en", "tv" to "ta", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; val onPhone = where == "phone"
        area = when (where) { "phone" -> 390.dp to 800.dp; "wide" -> 1280.dp to 800.dp; else -> 960.dp to 540.dp }; phone = onPhone
        look("live-modern-$where-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); for (u in listOf(IPTV_ORG + "sg.m3u", IPTV_ORG + "my.m3u", "https://tv/list.m3u")) s.live.add(u); s.live.load(); for (i in 0 until 400) { if (!s.live.loading && s.live.channels.size == 18) break; Thread.sleep(50) } }
            runOnIdle { s.live.toggleIn(FAVOURITES, s.live.channels[0]); s.live.toggleIn(FAVOURITES, s.live.channels[3]); s.live.newGroup("My fave channels", s.live.channels[1]) }
            waitForIdle()
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(counted(18, "channel")).fetchSemanticsNodes().isNotEmpty() }
            val sg = countryCalled("SG", "Singapore"); fun has(t: String) = hasText(t) or hasAnyDescendant(hasText(t))
            onNodeWithText(counted(18, "channel")).assertExists()
            if (onPhone) { assertTrue(onAllNodes(hasText(tr("Favourites")) and hasText("2")).fetchSemanticsNodes().isNotEmpty()); return@look }
            // The list: All channels (its row and the heading), each country, the ways to more; the tiles say where they are from.
            assertEquals(2, onAllNodesWithText(tr("All channels")).fetchSemanticsNodes().size); onNodeWithText("18").assertExists()
            assertTrue(onAllNodesWithText(sg).fetchSemanticsNodes().size >= 3)
            onNodeWithText(tr("Free channels by country")).assertExists(); onNodeWithText(tr("Live TV settings")).assertExists()
            // Your groups and the playlists' say how many they hold.
            assertTrue(onAllNodesWithText("2").fetchSemanticsNodes().isNotEmpty()); onNodeWithText("News").assertExists()
            // A remote: Left from the first column to the list, Right back to that channel, Up to the chips.
            onAllNodes(has("CH") and hasClickAction()).onFirst().requestFocus(); waitForIdle()
            onNode(isFocused() and has("CH")).assertExists()
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }; waitForIdle()
            onNode(isFocused() and has(tr("All channels"))).assertExists()
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
            onNode(isFocused() and has("CH")).assertExists()
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; waitForIdle()
            onNode(isFocused() and (has(tr("All")) or has("News") or has("Kids") or has("World"))).assertExists()
            // Held: what a channel can do.
            if (where == "tv" && lang == "en") {
                onAllNodesWithText("Bloomberg TV+")[0].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
                onNodeWithText(tr("Add to a group")).assertExists()
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-modern-held.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                n.sheet = null; waitForIdle()
            }
            // A country chosen: its six, called by its name, no longer saying where each is from.
            onAllNodesWithText(sg)[0].performClick(); waitForIdle()
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(counted(6, "channel")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, onAllNodesWithText(sg).fetchSemanticsNodes().size)
            // Back to them all for the picture.
            onAllNodesWithText(tr("All channels"))[0].performClick(); waitForIdle()
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(counted(18, "channel")).fetchSemanticsNodes().isNotEmpty() }
        }) { _, nav -> CompositionLocalProvider(LocalWide provides !onPhone) { Box { LiveScreen(remember { Screen.LiveChannels() }, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /**
     * Live TV's guide (issue 26): a playlist naming its guide, matched by id and by name. The tiles say what is on; Channels | Guide shows
     * the guide: on a TV or a computer a grid (a remote goes down the channels and along the programmes, the top describing the one in focus),
     * on a phone a list. Held, a channel offers today's programmes and choosing its guide; the guide chosen by hand is the one used.
     */
    @Test fun liveGuide() { for ((where, lang) in listOf("tv" to "en", "wide" to "en", "tv" to "ta", "phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; val onPhone = where == "phone"
        area = when (where) { "phone" -> 390.dp to 800.dp; "wide" -> 1280.dp to 800.dp; else -> 960.dp to 540.dp }; phone = onPhone
        look("live-guide-$where-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); s.live.add("https://tv/guided.m3u"); s.live.load(); for (i in 0 until 400) { if (!s.live.loading && !s.live.guide.loading && s.live.channels.firstOrNull { it.title.name == "CNN Headlines" }?.let { s.live.guide.now(it.title.key, System.currentTimeMillis()) } != null) break; Thread.sleep(50) } }
            waitForIdle()
            val now = System.currentTimeMillis()
            val cnn = s.live.channels.first { it.title.name == "CNN Headlines" }
            val nhk = s.live.channels.first { it.title.name.startsWith("NHK") }
            val bloomberg = s.live.channels.first { it.title.name.startsWith("Bloomberg") }
            // Matched by the playlist's id, and by name; NHK has none.
            assertNotNull(s.live.guide.now(cnn.title.key, now)); assertNotNull(s.live.guide.now(bloomberg.title.key, now)); assertNull(s.live.guide.shows[nhk.title.key])
            assertEquals(5, s.live.guide.said["https://tv/guide.xml"]!!.matched)
            val onCnn = s.live.guide.now(cnn.title.key, now)!!.name
            // The tiles say what is on.
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(onCnn).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Guide")).performClick(); waitForIdle(); shot("live-guide-$where-$lang-grid")
            // NHK's row says it has none (below the fold on a TV's small screen).
            if (where != "tv") onNodeWithText(tr("No guide for this channel")).assertExists()
            if (!onPhone) {
                // A remote: down the channels, along the programmes; the top says which.
                val cur = s.live.guide.now(cnn.title.key, now)!!
                onAllNodes(hasClickAction() and hasAnyDescendant(hasText(onCnn)) and hasAnyDescendant(hasText(clockText(cur.start), substring = true)), true).onFirst().requestFocus(); waitForIdle()
                onNode(isFocused() and hasAnyDescendant(hasText(onCnn)), true).assertExists()
                onNode(isFocused(), true).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
                val next = s.live.guide.next(cnn.title.key, now)!!.name
                onNode(isFocused() and hasAnyDescendant(hasText(next)), true).assertExists()
                assertTrue(onAllNodesWithText(next).fetchSemanticsNodes().size >= 2, "the top doesn't describe the one in focus")
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle()
                val two = s.live.channels[1].title.key
                assertTrue(s.live.guide.shows[two]!!.any { p -> onAllNodes(isFocused() and hasAnyDescendant(hasText(p.name)), true).fetchSemanticsNodes().isNotEmpty() }, "Down didn't go to the next channel")
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft); pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; waitForIdle()
            }
            if (where == "tv" && lang == "en") {
                // Held: today's programmes, and choosing its guide, which is then the one used.
                runOnIdle { s.live.held(nhk, n) }; waitForIdle()
                onNodeWithText(tr("Today on {1}", nhk.title.name)).assertDoesNotExist(); onNodeWithText(tr("Choose its guide")).performClick(); waitForIdle()
                val pick = n.stack.last() as Screen.LiveGuidePick; assertSame(nhk, pick.channel)
                runOnIdle { s.live.guide.choose(nhk, "aje") }
                for (i in 0 until 200) { if (s.live.guide.shows[nhk.title.key] != null) break; Thread.sleep(50) }
                assertEquals(s.live.guide.now(s.live.channels.first { it.title.name.startsWith("Al Jazeera") }.title.key, now)?.name, s.live.guide.now(nhk.title.key, now)?.name)
                runOnIdle { n.stack.removeLast(); s.live.held(cnn, n) }; waitForIdle()
                onNodeWithText(tr("Today on {1}", cnn.title.name)).assertExists(); n.sheet = null; waitForIdle()
            }
        }) { _, nav -> CompositionLocalProvider(LocalWide provides !onPhone) { Box { val top = nav.stack.lastOrNull(); if (top is Screen.LiveGuidePick) LiveGuidePickScreen(top, nav) else LiveScreen(remember { Screen.LiveChannels() }, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /** With a guide: what is on under each tile (Channels), and in the player the programme and what comes next, on a phone and on a TV. */
    @Test fun liveGuideTilesAndPlayer() { for (where in listOf("phone", "tv")) runComposeUiTest {
        mainClock.autoAdvance = true; val onPhone = where == "phone"
        area = if (onPhone) 390.dp to 800.dp else 960.dp to 540.dp; phone = onPhone; touch = onPhone
        var playing by mutableStateOf(false)
        look("live-guide-tiles-$where", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/guided.m3u"); s.live.load(); for (i in 0 until 400) { if (!s.live.loading && !s.live.guide.loading && s.live.guide.any) break; Thread.sleep(50) } }
            waitForIdle()
            val cnn = s.live.channels.first { it.title.name == "CNN Headlines" }; val now = System.currentTimeMillis()
            val on = s.live.guide.now(cnn.title.key, now)!!; val next = s.live.guide.next(cnn.title.key, now)!!
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(on.name).fetchSemanticsNodes().isNotEmpty() }
            // NHK, without a guide, says nothing under its tile.
            onNodeWithText(tr("No guide for this channel")).assertDoesNotExist()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "live-guide-tiles-$where-channels.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            playing = true; waitForIdle(); Thread.sleep(600)
            if (onPhone) { waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); onRoot().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); waitForIdle() } else wake()
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(listOfNotNull(on.name, on.episode, programmeTimes(on)).joinToString("  ·  ")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Coming next: {1}", clockText(next.start) + "  " + next.name)).assertExists()
            shot("live-guide-tiles-$where-player")
        }) { store, nav ->
            val c = store.live.channels.firstOrNull { it.title.name == "CNN Headlines" }
            CompositionLocalProvider(LocalWide provides !onPhone) {
                if (playing && c != null) PlayerScreen(remember(c) { Screen.Play(c.title, listOf(Episode(c.title.name, null, null, c.title.url, null, null, null)), 0, 0) }, nav)
                else LiveScreen(remember { Screen.LiveChannels() }, nav)
            }
        }
    } }
    /** Choosing a channel's guide: the guides' channels, those named like it first, and none. */
    @Test fun liveGuidePick() { for (lang in listOf("en", "ta")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-guide-pick-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); s.live.add("https://tv/guided.m3u"); s.live.load(); for (i in 0 until 400) { if (!s.live.loading && !s.live.guide.loading && s.live.guide.channels.isNotEmpty()) break; Thread.sleep(50) } }
            waitForIdle(); onNodeWithText(tr("No guide")).assertExists(); onNodeWithText("CNN HD").assertExists()
        }) { s, nav -> val c = s.live.channels.firstOrNull { it.title.name == "CNN Headlines" }; if (c != null) LiveGuidePickScreen(remember(c) { Screen.LiveGuidePick(c) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** Save to: a new collection's name typed, then Done (not +), makes it, with the title in it. */
    @Test fun saveToDone() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("save-to", 0, { s, n ->
            onNodeWithText(tr("New collection")).performTextInput("Weekend"); onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(listOf(t.key), s.saved.collections.single { it.name == "Weekend" }.items.map { it.key }); assertNull(n.saveTo)
            assertTrue(s.isSaved(t), "My list was ticked by itself, and Done saved it")
        }) { _, nav -> remember { nav.saveTo = t }; Box(Modifier.fillMaxSize()) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } }
    }
    /** Save to keeps its ticks until Done, as anandver found a title saved when the sheet was only opened and closed: closed, nothing changes; ticks change nothing before Done. */
    @Test fun saveToOnlyAtDone() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("save-to-only-at-done", 0, { s, n ->
            var weekend = ""; runOnIdle { weekend = s.newCollection("Weekend") }; waitForIdle()
            assertFalse(s.isSaved(t), "opened, nothing is saved yet")
            // Closed without Done: nothing saved, the collection as it was, the typed name gone.
            onNodeWithText(tr("New collection")).performTextInput("Later")
            runOnIdle { n.saveTo = null }; waitForIdle()
            assertFalse(s.isSaved(t)); assertTrue(s.saved.collections.single { it.id == weekend }.items.isEmpty()); assertTrue(s.saved.collections.none { it.name == "Later" })
            // Again: My list unticked, Weekend ticked, a new one named with +: still nothing until Done.
            runOnIdle { n.saveTo = t }; waitForIdle()
            onNodeWithText(s.prefs.mediaOfTitleAlways(t, s.source(t.source)).label).performClick(); onNodeWithText("Weekend").performClick()
            onNodeWithText(tr("New collection")).performTextInput("Soon"); onNode(hasSetTextAction()).performImeAction(); waitForIdle()
            onNodeWithText("Soon").assertExists()
            assertFalse(s.isSaved(t)); assertTrue(s.saved.collections.single { it.id == weekend }.items.isEmpty())
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertFalse(s.isSaved(t), "unticked, not in My list")
            assertEquals(listOf(t.key), s.saved.collections.single { it.id == weekend }.items.map { it.key })
            assertEquals(listOf(t.key), s.saved.collections.single { it.name == "Soon" }.items.map { it.key }); assertNull(n.saveTo)
            // Opened on a saved one and unticked, then closed: still saved.
            runOnIdle { n.saveTo = t }; waitForIdle()
            onNodeWithText("Weekend").performClick(); runOnIdle { n.saveTo = null }; waitForIdle()
            assertEquals(listOf(t.key), s.saved.collections.single { it.id == weekend }.items.map { it.key })
        }) { _, nav -> remember { nav.saveTo = t }; Box(Modifier.fillMaxSize()) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } }
    }
    /** Issue 53: a title's name as its site has it, and what that says at its poster's corners, both off at first; held, the whole name whatever is set. */
    @Test fun nameTags() { for (where in listOf("tv", "phone", "computer")) runComposeUiTest {
        if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 960.dp to 540.dp
        val whole = "Tantara (2026) Season 1 (P.1 - P.3) NetFlix : Dual-Audio (Hindi-Korean) K-Drama TV Series 480p HD 720p & 1080p WEB-DL x264 | Stream or Download"
        val one = Title("Tantara (2026)", "/t", "P/S", type = "TvSeries", score = 7.8, full = whole)
        val three = Title("Mission: Cross 2 (2026)", "/m", "P/S", type = "Movie", full = "Mission: Cross 2 (2026) NetFlix : Multi-Audio {Hindi-English-Korean} WEB-DL 480p [400MB]")
        val some = Title("The Sacred Jewel {S01E01-6 Added} PrimeVideo : Dual Audio {Hindi-Korean} 720p", "/j", "P/S", type = "TvSeries", quality = "HD")
        look("name-tags-$where", 0, { s, nav ->
            onAllNodesWithText("Tantara (2026)")[0].assertExists(); assertTrue(onAllNodesWithText("HI · KO").fetchSemanticsNodes().isEmpty())
            runOnIdle { s.setPrefs { it.copy(posters = it.posters.copy(siteNames = true, nameTags = true)) } }; repeat(3) { mainClock.advanceTimeBy(300); waitForIdle() }
            assertEquals(2, onAllNodesWithText("HI · KO").fetchSemanticsNodes().size); onNodeWithText("P1–3").assertExists(); onNodeWithText("E1–6").assertExists(); onNodeWithText("MULTI").assertExists()
            onNodeWithText(whole).assertExists()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "name-tags-on-$where.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            if (where == "computer") {
                onNodeWithText("MULTI").performMouseInput { moveTo(center) }; repeat(3) { mainClock.advanceTimeBy(300); waitForIdle() }
                onNodeWithText("Hindi, English, Korean").assertExists()
                System.getenv("LOOKS")?.let { dir -> File(dir, "name-tags-over.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            }
            // Held, with the names tidied again: the whole of it.
            runOnIdle { s.setPrefs { it.copy(posters = it.posters.copy(siteNames = false)) } }; waitForIdle()
            onAllNodesWithText("Tantara (2026)")[0].assertExists()
            runOnIdle { nav.lifter.now = Lift(one, androidx.compose.ui.geometry.Rect(40f, 80f, 240f, 380f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any()) }
            repeat(4) { mainClock.advanceTimeBy(300); waitForIdle() }
            onNodeWithText(whole).assertExists()
        }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone"), LocalLifter provides nav.lifter) { Box(Modifier.fillMaxSize()) {
            Column(Modifier.padding(top = 20.dp)) { TitleRow("Netflix", listOf(one, three, some), if (where == "phone") 112.dp else 150.dp, 16.dp, {}) {} }
            LiftLayer(nav.lifter, nav)
        } } }
    } }
    /** Saved already: a poster wears its ribbon, this one or the same title from another source; others don't. On a television and a phone. */
    @Test fun savedRibbon() { for (where in listOf("tv", "phone")) runComposeUiTest {
        if (where == "phone") { area = 390.dp to 400.dp; phone = true } else area = 960.dp to 420.dp
        val other = Title("One Piece", "/o", "x/Other", type = "Anime", year = 2000); val not = Title("Frieren", "/f", "P/S", type = "Anime", year = 2023)
        val dubbed = Title("Dandadan", "/d", "P/S", type = "Anime", year = 2024, dub = listOf("Dubbed"))
        look("saved-ribbon-$where", 0, { s, _ ->
            runOnIdle { s.toggleSaved(other); s.newCollection("Weekend", dubbed) }; waitForIdle()
            assertEquals(3, onAllNodes(hasContentDescription(tr("In Library")), useUnmergedTree = true).fetchSemanticsNodes().size, "One Piece (saved from another source), Dandadan (in a collection), and the saved one's own card")
        }) { _, _ -> CompositionLocalProvider(LocalWide provides (where == "tv")) { Column(Modifier.padding(top = 20.dp)) {
            TitleRow("Popular", listOf(t, not, dubbed, other), if (where == "tv") 150.dp else 76.dp, 16.dp, {}) {}
        } } }
    } }
    /** A title saved, from another source and on a tracker: its page says In Library, and where beneath; Save to adds nothing more and says so. Long and short languages. */
    @Test fun savedTitlePage() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 844.dp; phone = true
        try {
            look("saved-title-page-$lang", 0, { s, n ->
                runBlocking { Lang.use(lang) }
                runOnIdle { s.toggleSaved(t.copy(url = "/elsewhere", source = "x/Other")); s.newCollection("Weekend", t); s.trackers.lists.all = mapOf(Tracker.Simkl to listOf(Listed(Title("One Piece", "1", TRACKED, type = "Anime", year = 1999), OnList.Planning, ref = "shows:1"))) }
                repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("In Library")).assertExists(); onNodeWithText(tr("My list")).assertExists(); onNodeWithText("Weekend").assertExists()
                onNodeWithText(tr("{1} on {2}", OnList.Planning.label(false), "Simkl")).assertExists()
                // Save to opened from it: nothing added unasked; it says where it is, and its tracker's list.
                runOnIdle { n.saveTo = t }; waitForIdle()
                onNodeWithText(tr("Already saved")).assertExists(); onNodeWithText(tr("On your trackers")).assertExists()
                assertFalse(s.isSaved(t))
                System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "saved-save-to-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                runOnIdle { n.saveTo = null }; waitForIdle()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) {
                val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; DetailsScreen(sc, nav)
                nav.saveTo?.let { SaveToPanel(it, nav, Modifier) }
            } } }
        } finally { runBlocking { Lang.use("en") } }
    } }
    /** Save to names My list's part as the Library's chip does, as the owner found "Series" there beside the Library's Movies & Dramas: a drama's is Movies & Dramas. */
    @Test fun saveToSaysTheCategory() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        val drama = Title("Too Young to Love", "/y", "x/Kisskh", type = "AsianDrama")
        look("save-to-category", 0, { _, _ ->
            onNodeWithText(Media.Films.label).assertExists()
            assertTrue(onAllNodesWithText(tr("Series")).fetchSemanticsNodes().isEmpty())
        }) { _, nav -> remember { nav.saveTo = drama }; Box(Modifier.fillMaxSize()) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } }
    }
    /** Words for streams to play first and last, under Player, Streams: kept as typed, on a phone in a long language and a short one. */
    private fun manySources(n: Int) = (1..n).map { FirstSource((if (it % 3 == 0) "from:" else if (it % 3 == 1) "N:l#" else "A:") + "s$it", listOf("Harbour", "Lantern", "Kite", "Pebble", "Northstar", "Amber", "Anchor", "Reef")[(it - 1) % 8] + if (it > 8) " $it" else "") }
    /** Player → Streams: the sources put first and the size of file, with three chosen and with forty (five, and the way to the rest). */
    @Test fun sourcesFirst() { for (lang in listOf("en", "ta", "zh")) for (n in listOf(0, 3, 40)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("sources-first-$n-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang) }; runOnIdle { s.setPrefs { it.copy(orders = it.orders.copy(first = manySources(n), fileSize = FileSize.Largest)) } }; waitForIdle()
            onNodeWithText(tr("Streams")).performClick(); mainClock.advanceTimeBy(1000); waitForIdle()
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText(tr("File size"))); waitForIdle()
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText(tr("Sources to play first"))); waitForIdle(); onNodeWithText(tr("Sources to play first")).assertExists()
            if (n == 40) onNodeWithText(tr("+{1} more", 35)).assertExists()
            if (n == 3) { onNodeWithContentDescription(tr("Remove {1}", "Lantern")).performClick(); mainClock.advanceTimeBy(1000); waitForIdle(); waitUntil(timeoutMillis = 5000) { s.prefs.orders.first.map { it.name } == listOf("Harbour", "Kite") } }
            onNodeWithText(tr("Add a source")).assertExists()
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { PlayerSettings(nav) } }
        runBlocking { Lang.use("en") }
    } }
    /** All forty on their own page, one held and moved up; and the page to add one, searched and ticked: a phone, and a television. */
    @Test fun sourcesFirstPages() { for (tv in listOf(false, true)) for (page in listOf("all", "add")) runComposeUiTest {
        area = if (tv) 960.dp to 540.dp else 390.dp to 800.dp; phone = !tv
        look("sources-$page-${if (tv) "tv" else "phone"}", 0, { s, _ ->
            if (page == "all") { onNodeWithText("Lantern").performClick(); mainClock.advanceTimeBy(1000); waitForIdle(); onNodeWithContentDescription(tr("Move up")).performClick(); mainClock.advanceTimeBy(1000); waitForIdle()
                // At the top it is still in sight (it went above it), under the page's name.
                shot("sources-moving-${if (tv) "tv" else "phone"}"); val up = onNodeWithText("Lantern").fetchSemanticsNode().boundsInRoot; val under = onNodeWithText("Harbour").fetchSemanticsNode().boundsInRoot
                assertTrue(up.height > 10f && up.top < under.top, "$up over $under")
                onNodeWithText(tr("Done")).performClick(); mainClock.advanceTimeBy(1000); waitForIdle()
                waitUntil(timeoutMillis = 5000) { s.prefs.orders.first.take(3).map { it.name } == listOf("Lantern", "Harbour", "Kite") }; assertEquals(40, s.prefs.orders.first.size) }
            else { waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Amber").fetchSemanticsNodes().isNotEmpty() }
                onNode(hasSetTextAction()).performTextInput("lantern"); waitForIdle(); onNodeWithText("Amber").assertDoesNotExist()
                onNodeWithText("Lantern").performClick(); mainClock.advanceTimeBy(1000); waitForIdle(); waitUntil(timeoutMillis = 5000) { s.prefs.orders.first.size == 39 }; onNodeWithText("Lantern").assertExists()
                onNode(hasSetTextAction()).performTextClearance(); waitForIdle() }
        }) { s, nav -> remember { s.setPrefs { it.copy(orders = it.orders.copy(first = manySources(40))) } }; CompositionLocalProvider(LocalWide provides tv) { if (page == "all") FirstSourcesScreen(nav) else AddSourcesScreen(remember { Screen.AddSources() }, nav) } }
    } }
    /** Which stream? opens in the person's own order, and says so in Filters. */
    @Test fun sourcesFirstList() { runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        val l = listOf("Kite 4K 41 GB" to "Kite", "Lantern 1080p 18.6 GB" to "Lantern", "Harbour 1080p 14.2 GB" to "Harbour", "Harbour 1080p 4.1 GB" to "Harbour", "Northstar 1080p" to "Northstar", "Reef 720p 1.1 GB" to "Reef", "Reef 720p 0.9 GB" to "Reef", "Amber 1080p 2.2 GB" to "Amber")
            .mapIndexed { i, (n, f) -> Stream(n, "https://x/$i", 0, "VIDEO", emptyMap(), false, from = f) }
        look("sources-first-list", 0, { _, _ -> waitForIdle()
            fun top(t: String) = onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top
            assertTrue(top("14.2 GB") < top("4.1 GB") && top("4.1 GB") < top("18.6 GB") && top("18.6 GB") < top("2.2 GB"))
        }) { st, nav -> remember { st.setPrefs { it.copy(orders = it.orders.copy(first = listOf(FirstSource(streamServerKey("Harbour"), "Harbour")), fileSize = FileSize.Largest)) } }
            val sheet = remember { Sheet(tr("Which stream?"), null, l.map { it.name to {} }, streams = true, held = { null }, stream = { l.getOrNull(it) }) }
            nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
    } }
    @Test fun playFirst() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("play-first-$lang", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Streams")).performClick(); waitForIdle()
            onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Such as RD+, 1080p, Vidcloud"))); waitForIdle()
            onNodeWithText(tr("Such as RD+, 1080p, Vidcloud")).performTextInput("RD+, 1080p")
            onNode(hasSetTextAction() and hasText("RD+, 1080p")).performImeAction()
            mainClock.advanceTimeBy(1500); waitForIdle()
            assertEquals("RD+, 1080p", s.prefs.playFirst); assertEquals("", s.prefs.playLast)
        }) { _, nav -> PlayerSettings(nav) }
        runBlocking { Lang.use("en") }
    } }
    /** A favourite its playlist doesn't list and that was never kept: its address its name in Favourites, held and named, then on Home's row. */
    @Test fun liveGone() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-gone-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            runOnIdle { s.setPrefs { it.copy(livePinned = listOf(s.live.channels[0].title.key, "$LIVE|http://tv.example/me/1891")) } }; waitForIdle()
            onNodeWithText(tr("Favourites")).performClick(); waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1891").fetchSemanticsNodes().size == 1 }
            onNodeWithText(tr("Not in its playlist now")).assertExists()
            onNodeWithText("1891").performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(tr("Rename")).performClick(); waitForIdle(); assertNotNull(n.naming?.channel)
            onNode(hasSetTextAction() and hasText("1891")).performTextReplacement("HBO Family"); onNodeWithText(tr("Save")).performClick(); waitForIdle()
            assertNull(n.naming); waitUntil(timeoutMillis = 5000) { onAllNodesWithText("HBO Family").fetchSemanticsNodes().size == 2 }
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-gone-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }) { _, nav ->
            Box { Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
                nav.sheet?.let { SheetPanel(it, nav, Modifier) }; nav.naming?.let { NamePanel(it, nav, Modifier) } }
        }
        runBlocking { Lang.use("en") }
    } }
    /** A source's channel chosen in Live TV (Akshay Sungat): its name while it is asked for, then the player in its place; its page, saying so, where it can't be had. Held, its page is there too. */
    @Test fun liveOpening() { for (where in listOf("phone", "tv")) runComposeUiTest {
        runBlocking { Lang.use("en") }; if (where == "phone") { area = 390.dp to 800.dp; phone = true }
        val t = Title("Colors HD", "tv|colors", "stremio/x", null, null, "Live"); var nav: Nav? = null
        look("live-opening-$where", 0, { s, n -> nav = n
            val addon = parseAddon("https://addon.example", """{"id":"x","name":"Channels","types":["tv"],"resources":["catalog","stream"],"catalogs":[{"type":"tv","id":"all","name":"All"}]}""")!!
            runOnIdle { s.changeForTests { it.copy(addons = listOf(addon)) } }; waitForIdle()
            val src = s.liveSources.first { it.addon == addon.base }; val c = Channel(t.copy(source = src.id), "All", src.id, src.name)
            runOnIdle { s.live.open(c, n) }; assertTrue(n.stack.last() is Screen.Opening || n.stack.last() is Screen.Play)
            waitUntil(timeoutMillis = 8000) { n.stack.lastOrNull() is Screen.Play }
            val p = n.stack.last() as Screen.Play; assertEquals("tv|colors", p.episodes.single().data); assertEquals("Live", p.title.type); assertEquals(1, n.stack.size)
            // Held: its page.
            runOnIdle { n.stack.clear(); s.live.held(c, n) }; waitForIdle(); assertTrue(n.sheet!!.actions.any { it.first == tr("Details") }); runOnIdle { n.sheet = null }
            // Its source gone: its page, saying what went wrong, not asked for twice.
            runOnIdle { n.push(Screen.Opening(t.copy(source = "gone/Gone"))) }
            waitUntil(timeoutMillis = 8000) { n.stack.lastOrNull() is Screen.DetailsOf }; assertNotNull((n.stack.last() as Screen.DetailsOf).failed)
        }) { _, n -> CompositionLocalProvider(LocalWide provides (where == "tv")) { (n.stack.lastOrNull() as? Screen.Opening)?.let { OpeningScreen(it, n) } } }
        assertNotNull(nav)
    } }
    /** The person's own group of channels: on Home's row (called by its name), chosen on the page, and a channel put in groups. */
    @Test fun liveGroups() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-groups-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val by = s.live.channels.associateBy { it.title.name }
            // Nothing in Favourites: the first of them all. An empty group chosen for the row: the same, rather than no row.
            val firsts = s.live.channels.take(6).map { it.title.name }
            assertEquals(firsts, s.live.row().map { it.title.name }); assertEquals(FAVOURITES, s.live.rowGroup().id)
            runOnIdle { val empty = s.live.newGroup("Empty"); s.setPrefs { it.copy(liveRowFrom = empty) } }
            assertEquals(firsts, s.live.row().map { it.title.name }); runOnIdle { s.live.deleteGroup(s.prefs.liveRowFrom) }; assertEquals(FAVOURITES, s.prefs.liveRowFrom)
            // In Favourites: those alone, kept where Home's row was kept before groups (so older versions and sync read them as ever).
            runOnIdle { s.live.toggleIn(FAVOURITES, by["Scripps News"]!!) }
            assertEquals(listOf("Scripps News"), s.live.row().map { it.title.name }); assertEquals(listOf(by["Scripps News"]!!.title.key), s.prefs.livePinned)
            runOnIdle { val id = s.live.newGroup("My fave channels", by["NHK World Japan"]); s.live.toggleIn(id, by["Bloomberg TV+"]!!); s.setPrefs { it.copy(liveRowFrom = id) } }
            waitForIdle()
            // The row: the group's two, in its order, and its name.
            assertEquals(listOf("NHK World Japan", "Bloomberg TV+"), s.live.row().map { it.title.name })
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("My fave channels").fetchSemanticsNodes().size == 2 }
            onNodeWithText(tr("Favourites")).assertExists()
            // Chosen on the page: only its channels there.
            onAllNodesWithText("My fave channels")[1].performClick(); waitForIdle()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("CNN Headlines").fetchSemanticsNodes().isEmpty() }
            assertEquals(2, onAllNodesWithText("NHK World Japan").fetchSemanticsNodes().size)
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-group-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            // Held on the page: Add to a group, and the panel with the group ticked.
            onAllNodesWithText("Bloomberg TV+")[1].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(tr("Add to Favourites")).assertExists(); onNodeWithText(tr("Add to a group")).performClick(); waitForIdle()
            // The panel: Favourites first, then the person's own.
            assertTrue(onAllNodesWithText(tr("Favourites")).fetchSemanticsNodes().size >= 2)
            assertEquals(by["Bloomberg TV+"], n.groupFor)
            // A new name typed, then Done (not +): the group is made, with the channel in it.
            onAllNodesWithText(tr("New group")).filter(hasSetTextAction()).onFirst().performTextInput("News I watch"); onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(listOf(by["Bloomberg TV+"]!!.title.key), s.prefs.liveGroups.single { it.name == "News I watch" }.keys); assertNull(n.groupFor)
        }) { _, nav ->
            Box { Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
                nav.sheet?.let { SheetPanel(it, nav, Modifier) }; nav.groupFor?.let { GroupPanel(it, nav, Modifier) } }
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
    /** A computer's mouse drags a button of the player's along its bar at once, without holding it first, and it is put where it is let go. */
    @Test fun barsMouseDrag() = runComposeUiTest {
        area = 960.dp to 700.dp
        look("bars-mouse-drag", 0, { s, _ ->
            val before = barsOf(s.prefs, BarsKind.Desk, true).bottom
            onNodeWithText(before[0].label(s.prefs.step)).performMouseInput { moveTo(center); press(); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(16f, 0f)) }; release() }
            repeat(4) { Thread.sleep(60); waitForIdle() }
            val after = barsOf(s.prefs, BarsKind.Desk, true).bottom
            assertEquals(before.toSet(), after.toSet()); assertEquals(before[1], after[0]); assertTrue(after.indexOf(before[0]) >= 2, after.toString())
            // Let go, it is put there: nothing left to press Done for, and no bar asked for.
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertDoesNotExist(); assertNull(NavHolder.nav?.sheet)
        }) { s, nav -> androidx.compose.foundation.lazy.LazyColumn { buttonBars(s.prefs, BarsKind.Desk, true, nav) { f -> s.setPrefs(f) } } }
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
    /** Held and dragged on without lifting, as on a phone: the finger carries the channel along (the row doesn't scroll under it), and to the end past the edge. */
    @Test fun liveHoldAndDrag() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-hold-drag", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            onNodeWithText(before[0]).performTouchInput {
                down(androidx.compose.ui.geometry.Offset(centerX, -60f)); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(25f, 0f)) }
                repeat(90) { moveBy(androidx.compose.ui.geometry.Offset(0.01f, 0f), 32) }
                up()
            }
            waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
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
    /** Translation's two, Google and the person's own AI; the AI's panel opened, its address, model and key. */
    @Test fun ownAi() = runComposeUiTest {
        area = 960.dp to 900.dp
        look("services-translation", 0, { _, _ -> onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Your own AI")); waitForIdle() }) { _, nav -> SettingPage(Part.Services, nav) }
        area = 960.dp to 900.dp
        fun ComposeUiTest.open() { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Your own AI")); onNodeWithText("Your own AI").performClick(); waitForIdle() }
        look("services-ai", 0, { _, _ -> open(); onNodeWithText("Pick one, paste its key, and it's ready").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) }
        // One chosen: its key and a model to start with, where its key comes from beside.
        area = 960.dp to 900.dp
        look("services-ai-openai", 0, { _, _ -> open(); onNodeWithText("OpenAI").performClick(); waitForIdle(); onNodeWithText("gpt-4.1-mini").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) }
        area = 960.dp to 900.dp
        look("services-ai-ollama", 0, { _, _ -> open(); onNodeWithText("Ollama").performClick(); waitForIdle(); onNodeWithText("http://localhost:11434").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) }
    }
    @Test fun subtitleServices() = runComposeUiTest { look("services", 0, { _, _ -> onNodeWithText("OpenSubtitles").performClick(); waitForIdle(); onNodeWithText("Save and check").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) } }
    @Test fun trackersPage() = runComposeUiTest { look("trackers", 0, { _, _ -> onNodeWithText("Trakt").performClick(); repeat(6) { Thread.sleep(50); waitForIdle() } }) { _, nav -> TrackersPage(nav) } }
    /** Settings' pages on a phone, in English, Tamil (long) and Chinese: the head with its picture, value pills, Player's groups, and Media servers with two servers added. */
    /**
     * The pages drawn as pictures (Live TV, Watching, the two readers, the private space): on a television, on a computer's
     * wide window, and on a phone in a long language and a short one, whole. A remote goes along Page fit's tiles and OK picks one.
     */
    @Test fun picturedPages() {
        val parts = listOf(Part.Live, Part.Watching, Part.Manga, Part.Novels, Part.Space)
        for ((where, lang) in listOf("tv" to "en", "wide" to "en", "phone" to "ta", "phone" to "zh")) for (part in parts) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            if (where == "phone") { area = 390.dp to 1500.dp; phone = true } else area = if (where == "wide") 1280.dp to 800.dp else 960.dp to 540.dp
            look("pictured-${part.name}-$where-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); if (part == Part.Space) assertTrue(s.openSpace("hunter22", again = true)) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav ->
                CompositionLocalProvider(LocalWide provides (where == "wide")) { SettingPage(part, nav) } }
        }
        runBlocking { Lang.use("en") }
        // On a television: the page opens on Page fit; right chooses the next tile, OK the one after (SettingsKeysTest walks down every page).
        runComposeUiTest { area = 960.dp to 540.dp
            look("pictured-remote", 0, { s, _ ->
                waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
                assertEquals(PageFit.Whole, s.prefs.reader.fit)
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle()
                assertEquals(PageFit.Width, s.prefs.reader.fit)
            }) { _, nav -> SettingPage(Part.Manga, nav) }
        }
    }
    @Test fun settingPagesPhone() { for (lang in listOf("en", "ta", "zh")) {
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("servers-phone-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); s.keepServer(MediaServer("a", ServerKind.Jellyfin, "Living room", "http://192.168.1.10:8096", "sam"), "t"); s.keepServer(MediaServer("b", ServerKind.Smb, "NAS", "smb://192.168.1.20", "sam", path = "Videos"), "p") }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { ServersPage(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("player-settings-phone-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { PlayerSettings(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("services-phone-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SettingPage(Part.Services, nav) } } }
    }; runBlocking { Lang.use("en") } }
    /** Subtitles' letters on a phone: StreamLah's own fonts among them, and the person's own font, its name, the preview in it. */
    @Test fun subtitleFonts() { try { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("subtitle-fonts-phone-$lang", 0, { s, _ ->
            val hand = File("src/commonMain/composeResources/font/hand_400.ttf").readBytes()
            runBlocking { Lang.use(lang); assertNull(s.keepOwnFont(hand)) }
            onNodeWithText(tr("Subtitles")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Font file"))); repeat(3) { Thread.sleep(60); waitForIdle() }
            onNodeWithText(fontFamilyName(hand)!!).assertExists(); onNodeWithText(Letters.Own.label).assertExists()
            // The preview in it, once its file is written and read.
            waitUntil(timeoutMillis = 5000) { s.subFont?.family == fontFamilyName(hand) }; Thread.sleep(300); waitForIdle()
            // Stepping on goes from the person's own back round to Plain; StreamLah's own are between.
            assertEquals(listOf(Letters.Plain, Letters.Serif, Letters.Mono, Letters.Rounded, Letters.Condensed, Letters.Hand, Letters.Pixel, Letters.Own), subtitleLetters(s, s.prefs.font))
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { PlayerSettings(nav) } }
    } } finally { runBlocking { Lang.use("en") }; File("/tmp/none/$SUB_FONT_FILE").delete(); File("/tmp/none/$SUB_FONT_DIR").deleteRecursively() } }
    /** Subtitles' colours as hues and their shades (Fallingsky, Discord): the letters', the edge's and the box's, on a phone in Tamil and Chinese (with a remote: SettingsKeysTest.subtitleColoursFound). */
    @Test fun subtitleColours() { try {
        for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("subtitle-colours-phone-$lang", 0, { s, _ ->
                runBlocking { Lang.use(lang) }; s.setPrefs { it.withText(SubHue.Yellow.shades[6]).copy(edge = Edge.Outline, edgeRgb = SubHue.Blue.shades[3], box = 60).withBox(SubHue.Grey.shades[2]) }
                onNodeWithText(tr("Subtitles")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
                onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Edge opacity"))); repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Edge colour")).assertExists(); onNodeWithText(SubHue.Blue.label(SubHue.Blue.shades[3])).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { PlayerSettings(nav) } }
        }
    } finally { runBlocking { Lang.use("en") } } }
    /** The new pages of Settings in the light room: pills, tiles and cards keep their edges on a light ground. */
    @Test fun settingPagesLight() { Ink.use(Prefs(room = Room.Light)); try {
        runComposeUiTest { look("servers-light", 0, { s, _ -> runBlocking { s.keepServer(MediaServer("a", ServerKind.Jellyfin, "Living room", "http://192.168.1.10:8096", "sam"), "t") }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> ServersPage(nav) } }
        runComposeUiTest { look("player-settings-light", 0) { _, nav -> PlayerSettings(nav) } }
        runComposeUiTest { look("trackers-light", 0, { s, _ -> runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load() }; waitForIdle() }) { _, nav -> TrackersPage(nav) } }
        runComposeUiTest { look("sync-off-light", 0) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-on-light", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> SyncPage(nav) } }
    } finally { Ink.use(Prefs()) } }
    /** Every page of Settings on a phone. */
    @Test fun everySettingPagePhone() { for (part in Part.entries) runComposeUiTest { area = 390.dp to 800.dp; phone = true
        look("part-${part.name}", 0, { _, _ -> repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SettingPage(part, nav) } } } }
    @Test fun trackersOn() = runComposeUiTest { look("trackers-on", 0, { s, _ -> runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load(); s.trackers.choose(Tracker.Trakt, Kindof.Anime).join() }; waitForIdle() }) { _, nav -> TrackersPage(nav) } }
    @Test fun syncPages() {
        runComposeUiTest { look("sync-off", 0) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-pin", 0, { _, _ -> onNodeWithText("Show a PIN").performClick(); waitForIdle(); Thread.sleep(200); waitForIdle() }) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-on", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { area = 390.dp to 800.dp; phone = true; look("sync-on-phone", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        runComposeUiTest { area = 390.dp to 800.dp; phone = true; look("sync-off-phone-pin", 0, { _, _ -> onNodeWithText("Show a PIN").performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
    }
    /** Six digits shown on a device that syncs, for a new one to type; and where the new one types them. On a phone, in English, Tamil (long) and Chinese. */
    @Test fun syncOffer() { for (lang in listOf("en", "ta", "zh")) {
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("sync-offer-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Add a device")).performClick(); repeat(5) { Thread.sleep(60); waitForIdle() }; onNodeWithText("482 913").assertExists(); onNodeWithText(tr("{1} left", "3:00")).assertExists()
                onNode(hasScrollToNodeAction()).performScrollToNode(hasText(tr("Show a QR code"))); onNodeWithText(tr("Show a QR code")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }; onNodeWithText(tr("Hide the QR code")).assertExists() }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("sync-join-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }; onNodeWithText(tr("Code from your other device")).assertExists() }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        // Wide (a computer, a television): the QR code beside the code, at all times.
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 1280.dp to 800.dp
            look("sync-offer-wide-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Add a device")).performClick(); repeat(5) { Thread.sleep(60); waitForIdle() }; onNodeWithText("482 913").assertExists(); onNodeWithText(tr("Show another code")).assertExists() }) { _, nav -> SyncPage(nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun about() { runComposeUiTest { look("settings-end", 0, { _, _ -> onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Licences")); waitForIdle() }) { _, nav -> SettingsScreen(nav) } }
        runComposeUiTest { look("developer", 0) { _, nav -> Box(Modifier.fillMaxSize()) { DeveloperPanel(nav) } } }
        runComposeUiTest { look("link", 0) { _, nav -> Box(Modifier.fillMaxSize()) { LinkPanel("Telegram", "https://t.me/csasian") {} } } } }
    @Test fun settingPages() { for (x in Part.entries) runComposeUiTest { look("settings-${x.name}", 0) { _, nav -> SettingPage(x, nav) } } }
    /** A directory given, as its code leads to one: Discover has its lists (the app names none itself). */
    private fun directory(s: Store) { s.setPrefs { it.copy(directory = "https://dir.example/lists.json") }; s.discovery.reset() }
    private suspend fun fill(s: Store) { s.addRepo("CSasian").join(); s.addRepo("megarepo").join(); s.addRepo("https://x.y/phisher").join(); for (r in s.saved.repos.take(2)) s.toggleInstall(r.plugins[0], r).join(); s.addAddon("stremio://v3-cinemeta.strem.io/manifest.json").join() }
    /** Check sources with one marked not working as it was used: said at the top with Remove them, which asks first; in a long language and a short one, on a phone too. */
    @Test fun checkRemoves() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("check-sources-$lang${if (narrow) "-phone" else ""}", 0, { s, nav ->
            runBlocking { Lang.use(lang) }
            val src = s.checkable.first(); runOnIdle { s.checks[src.id] = Store.SourceCheck(Store.Health.Broken, tr("It failed while in use: {1}", "HTTP 404"), at = s.platform.now()) }; waitForIdle()
            assertTrue(s.resting(src.id))
            onNodeWithText(tr("Remove them")).performClick(); waitForIdle()
            assertEquals(tr("Remove {1}?", src.name), nav.sheet!!.title)
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { SourceCheckScreen(nav) } }
    }; runBlocking { Lang.use("en") } }
    /** Choose several, then all those partly working at once (Discord): each row keeps its dot while chosen, and they go together, asked first. On a phone in a long language and a short one, and wide. */
    @Test fun checkChoosesAll() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("check-sources-choose-$lang${if (narrow) "-phone" else ""}", 0, { s, nav ->
            runBlocking { fill(s); Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }
            val (a, b, c) = s.checkable.take(3)
            runOnIdle { for (x in listOf(a, b)) s.checks[x.id] = Store.SourceCheck(Store.Health.Partly, tr("No links for {1}", "Avengers: Doomsday"), at = s.platform.now()); s.checks[c.id] = Store.SourceCheck(Store.Health.Working, tr("Links found: {1}", 1), at = s.platform.now()) }; waitForIdle()
            onNodeWithText(tr("Choose several")).performClick(); waitForIdle()
            onNodeWithText(tr("Partly working")).performClick(); waitForIdle()
            onNodeWithText(tr("Remove {1}", counted(2, "source"))).performClick(); waitForIdle()
            assertEquals(tr("Remove {1}?", counted(2, "source")), nav.sheet!!.title)
            assertTrue(a.name in nav.sheet!!.note!! && b.name in nav.sheet!!.note!!, nav.sheet!!.note)
            nav.sheet = null; onNodeWithText(tr("Partly working")).performClick(); waitForIdle()
            onNodeWithText(tr("Remove {1}", counted(0, "source"))).assertExists()
            onNodeWithText(tr("Partly working")).performClick(); waitForIdle()
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { SourceCheckScreen(nav) } }
    }; runBlocking { Lang.use("en") } }
    /** How sources' videos come: one quick, one slow and what it needs, in a long language and a short one, on a phone and wide; those slow chosen all at once. */
    @Test fun checkSaysSlow() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("check-sources-slow-$lang${if (narrow) "-phone" else ""}", 0, { s, nav ->
            runBlocking { fill(s); Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }
            val (a, b, c) = s.checkable.take(3); val found = tr("Links found: {1}", 5)
            runOnIdle {
                s.checks[a.id] = Store.SourceCheck(Store.Health.Working, found, at = s.platform.now(), start = 2400, bits = 48_300_000, needs = 4_200_000)
                s.checks[b.id] = Store.SourceCheck(Store.Health.Slow, found, at = s.platform.now(), start = 14_200, bits = 1_900_000, needs = 4_200_000)
                s.checks[c.id] = Store.SourceCheck(Store.Health.Partly, tr("Links found: {1}, but none of those tried sent a video", 3), at = s.platform.now())
            }; waitForIdle()
            onNodeWithText(tr("This video needs {1} Mbps", "4.2"), substring = true).assertExists()
            shot("check-sources-slow-rows-$lang${if (narrow) "-phone" else ""}")
            onNodeWithText(tr("Choose several")).performClick(); waitForIdle()
            onNodeWithText(tr("Working, but slow")).performClick(); waitForIdle()
            onNodeWithText(tr("Remove {1}", counted(1, "source"))).assertExists()
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { SourceCheckScreen(nav) } }
    }; runBlocking { Lang.use("en") } }
    /**
     * Sources, as drawn: the category and how many under the name, counts on the chips, the one in use lit with a filled mark,
     * one not working in a red card, a key for what holding does (not on a television, which is told at the foot); held, its
     * choices in groups with their pictures, Remove it in red. On a computer and a television in English, on a phone in Tamil and Chinese.
     */
    @Test fun sourcesPage() { for ((where, lang) in listOf("computer" to "en", "tv" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }
        when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "computer" -> { area = 1280.dp to 800.dp; phone = true }; else -> area = 1280.dp to 720.dp }
        look("sources-$where-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang); fill(s) }; waitForIdle()
            // One there twice is the one not working: the others stay as they are.
            val src = s.mediaSources.lastOrNull { it.id in s.twins } ?: s.mediaSources.last(); runOnIdle { s.checks[src.id] = Store.SourceCheck(Store.Health.Broken, tr("It failed while in use: {1}", "HTTP 404"), at = s.platform.now()) }; waitForIdle()
            onNodeWithText(tr("Remove them")).assertExists()
            // The other one there twice says the list it came from, so that the one to keep can be told.
            s.mediaSources.firstOrNull { it.id in s.twins && it.id != src.id }?.let { t -> onAllNodesWithText(tr("From {1}", listName(s, s.extensionOf(t)))).onFirst().assertExists() }
            onAllNodesWithText(counted(s.mediaSources.size, "source"), substring = true).onFirst().assertExists()
            if (where == "tv") onNodeWithText(tr("Hold OK on a source for where it shows, its poster size and more")).assertExists()
            else assertTrue(onAllNodesWithContentDescription(tr("More")).fetchSemanticsNodes().isNotEmpty())
            if (where != "tv") {
                // Held: its choices, in their groups.
                s.current?.let { c -> onAllNodesWithText(c.name).onFirst().performTouchInput { longClick() } }; waitForIdle()
                val sheet = nav.sheet!!; assertNotNull(sheet.marks); assertTrue(sheet.actions.any { it.first == tr("Remove it") }); assertTrue(sheet.marks!!.invoke(sheet.actions.lastIndex)!!.danger)
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "sources-held-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                nav.sheet = null; waitForIdle()
            }
        }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Box(Modifier.fillMaxSize()) { SourcePicker(nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /** Sources and Live TV on a phone: scrolled, their tops fold to Back, the search and the chips, and open again at the list's top; with nothing found too. */
    @Test fun topsFold() { for (lang in listOf("en", "ta", "ar")) for (page in listOf("sources", "live")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 700.dp; phone = true; touch = true
        look("fold-$page-$lang", 0, { s, _ ->
            val live = page == "live"
            runBlocking { Lang.use(lang); if (live) { s.live.add("https://tv/guided.m3u"); s.live.add(IPTV_ORG + "sg.m3u"); s.live.add(IPTV_ORG + "my.m3u"); s.live.load(); for (i in 0 until 400) { if (!s.live.loading && !s.live.guide.loading && s.live.channels.size > 12) break; Thread.sleep(50) } } else fill(s) }; waitForIdle()
            if (!live) { val src = s.mediaSources.last(); runOnIdle { s.checks[src.id] = Store.SourceCheck(Store.Health.Broken, tr("It failed while in use: {1}", "HTTP 404"), at = s.platform.now()) }; waitForIdle() }
            else waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(tr("Guide")).fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText(tr("All channels")).fetchSemanticsNodes().isNotEmpty() }
            val name = tr(if (live) "Live TV" else "Sources"); val hint = tr(if (live) "Find a channel" else "Find a source")
            fun search() = onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
            fun back() = onNodeWithContentDescription(tr("Back")).fetchSemanticsNode().boundsInRoot
            fun up() { onRoot().performTouchInput { swipeUp(height * .85f, height * .35f, 300) }; waitForIdle() }
            fun down() { repeat(6) { onRoot().performTouchInput { swipeDown(height * .4f, height * .95f, 150) }; waitForIdle() } }
            repeat(3) { onRoot().performTouchInput { swipeDown(height * .7f, height * .95f, 150) }; waitForIdle() }
            val open = search()
            assertTrue(open.top > back().bottom, "Open, the search is under the name"); onNodeWithText(name).assertIsDisplayed()
            shot("fold-$page-$lang-open")
            onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width / 2f, height * .85f)); moveBy(androidx.compose.ui.geometry.Offset(0f, -viewConfiguration.touchSlop)); moveBy(androidx.compose.ui.geometry.Offset(0f, -60f * density)) }; waitForIdle(); shot("fold-$page-$lang-half")
            onRoot().performTouchInput { this.up() }; waitForIdle()
            up()
            assertTrue(search().center.y - back().center.y in -3f..3f, "Folded, the search is beside Back: ${search()} ${back()}"); assertTrue(search().top < open.top)
            shot("fold-$page-$lang-folded"); onNodeWithText(name).assertIsNotDisplayed()
            // The first line's All (Live TV has another in its second, which folds away), whole.
            assertTrue(onAllNodesWithText(tr("All")).fetchSemanticsNodes().any { it.boundsInRoot.let { b -> b.height > 5f && b.top > search().bottom && b.bottom < search().bottom + 60f } }, "The chips aren't there")
            // Nothing found: folded still, and a pull down opens it.
            onNode(hasSetTextAction()).performTextInput("zzzz"); waitForIdle(); Thread.sleep(200); waitForIdle()
            assertTrue(search().center.y - back().center.y in -3f..3f, "Typing opened it")
            down(); assertEquals(open.top, search().top, 1f, "Found nothing, it doesn't open")
            onNode(hasSetTextAction()).performTextClearance(); waitForIdle(); Thread.sleep(200); waitForIdle()
            up(); assertTrue(search().top < open.top); down()
            assertEquals(open.top, search().top, 1f, "At the top it doesn't open again"); onNodeWithText(name).assertIsDisplayed(); onAllNodesWithText(hint).onFirst().assertExists()
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) { if (page == "live") LiveScreen(remember { Screen.LiveChannels() }, nav) else SourcePicker(nav) } } }
    }; runBlocking { Lang.use("en") } }
    /** Sources added twice (Discord): the switch under Installed's lists, the line it puts above them, and the page that compares the copies: the older ones chosen at once, removed only once asked; in a long language and short ones, on a phone, a computer and a TV. */
    @Test fun sameSourcesPage() { for ((where, lang) in listOf("computer" to "en", "tv" to "en", "phone" to "ta", "phone" to "zh", "phone" to "ar")) runComposeUiTest {
        runBlocking { Lang.use(lang) }
        val narrow = where == "phone"
        when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "computer" -> { area = 1280.dp to 800.dp; phone = true }; else -> area = 960.dp to 540.dp }
        look("same-sources-$where-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang); fill(s) }; waitForIdle()
            val two = s.sameSources(false).first(); val now = s.platform.now(); val (a, b, c) = two.copies
            waitUntil(timeoutMillis = 5000) { !s.dates.asking }; 
            runOnIdle { s.dates.known[a.key] = LastWorked(now - 5 * 86_400_000L, now - 86_400_000L, now); s.dates.known[b.key] = LastWorked(now - 300 * 86_400_000L, now - 86_400_000L, now); s.dates.known[c.key] = LastWorked(0, now - 30 * 86_400_000L, now)
                b.sources.forEach { s.checks[it.id] = Store.SourceCheck(Store.Health.Broken, "HTTP 404", at = now) } }; waitForIdle()
            onAllNodesWithText(tr("Newest")).assertCountEquals(1); onNodeWithText(tr("Last updated {1}", tr("{1} days ago", 300)), substring = true).assertExists()
            onNodeWithText(tr("Choose the older ones")).performClick(); waitForIdle(); shot("same-sources-$where-$lang-chosen")
            onNodeWithText(tr("Remove {1}", counted(2, "extension"))).let { if (narrow) it.performScrollTo() else it }.performClick(); waitForIdle()
            assertEquals(tr("Remove {1}?", counted(2, "extension")), nav.sheet!!.title); assertTrue(listName(s, b) in nav.sheet!!.note!!); assertTrue(s.saved.installed.any { it.key == b.key }, "removed without asking")
        }) { _, nav -> CompositionLocalProvider(LocalWide provides !narrow) { SameSourcesScreen(nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun sameSourcesSwitch() { for ((narrow, lang) in listOf(false to "en", true to "ta")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 1500.dp; phone = true; touch = true } else area = 1280.dp to 1200.dp
        look("same-sources-switch-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang); fill(s) }; waitForIdle()
            // Not turned on: a notice says it, and leads to them; hidden, it is gone and stays so.
            shot("same-sources-notice-$lang"); onNodeWithText(tr("Compare them")).performClick(); waitForIdle(); assertEquals(Screen.SameSources(false), nav.stack.last()); assertFalse(s.prefs.app.twins)
            onNodeWithText(tr("Hide")).performClick(); waitForIdle(); onNodeWithText(tr("Compare them")).assertDoesNotExist()
            // Fewer seen than there are now: said again.
            runOnIdle { s.setPrefs { it.copy(app = it.app.copy(twinsSeen = 0)) } }; waitForIdle(); onNodeWithText(tr("Hide")).assertExists()
            // Turned on: a line that stays, not the notice; turned off, neither.
            onNodeWithText(tr("Find sources added twice")).performScrollTo().performClick(); waitForIdle(); assertTrue(s.prefs.app.twins)
            onNodeWithText(tr("Hide")).assertDoesNotExist(); onNodeWithText(tr("Compare them")).assertExists()
            onNodeWithText(tr("Find sources added twice")).performScrollTo().performClick(); waitForIdle(); onNodeWithText(tr("Compare them")).assertDoesNotExist()
        }) { _, nav -> CompositionLocalProvider(LocalWide provides !narrow) { ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun extensions() = runComposeUiTest { look("extensions", 0, { s, _ -> runBlocking { fill(s) } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } }
    /** Discover, wide and on a phone, in a long language and a short one: the lists read, a card each, Install at hand. */
    @Test fun discover() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("discover-$lang${if (narrow) "-phone" else ""}", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }; waitForIdle()
            // In the app's language and English at first: DramaCool (English) is there, KokoTV (Chinese) isn't, and nothing down.
            assertTrue(onAllNodesWithText("DramaCool").fetchSemanticsNodes().isNotEmpty()); if (lang != "zh") assertTrue(onAllNodesWithText("KokoTV").fetchSemanticsNodes().isEmpty(), lang); assertTrue(onAllNodesWithText("Viki").fetchSemanticsNodes().isEmpty(), "Down ones are left out at first")
            // A directory given: its field stays closed until Change directory.
            assertTrue(onAllNodesWithText(tr("Code or address of a directory")).fetchSemanticsNodes().isEmpty())
            // Rows on its front: Films and series, with See all.
            assertTrue(onAllNodesWithText(Purpose.Films.named).fetchSemanticsNodes().size >= 2); onAllNodesWithText(tr("See all"))[0].assertExists()
            if (narrow) {
                // A phone's Change directory is a button by the page's name, not words floating under the filters over a gap.
                assertTrue(onAllNodesWithText(tr("Change directory")).fetchSemanticsNodes().isEmpty())
                val button = onNodeWithContentDescription(tr("Change directory")).fetchSemanticsNode().boundsInRoot
                val name = onNodeWithText(tr("Extensions")).fetchSemanticsNode().boundsInRoot
                assertTrue(button.left > name.right && button.center.y in name.top..name.bottom, "beside the name: $button, $name")
                // The first row comes soon after the filters and their counts (it was 145 with the button on a line of its own).
                val filters = onAllNodesWithText(tr("Working only")).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
                val row = onAllNodesWithText(Purpose.Films.named).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
                assertTrue(row - filters < 110f, "a gap of ${row - filters}")
                shot("discover-$lang-phone-closed")
                // Pressed, the directory's box opens (a field beside the search); pressed again, it closes.
                assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
                onNodeWithContentDescription(tr("Change directory")).performClick(); waitForIdle()
                assertEquals(2, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size); shot("discover-$lang-phone-changing")
                onNodeWithContentDescription(tr("Change directory")).performClick(); waitForIdle()
                assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
            } else onAllNodesWithText(tr("Change directory"))[0].assertExists()
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { ExtensionsScreen(remember { Screen.Extensions() }, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** While Discover's thousands are read or worked out: the shapes of its rows, said as Reading the lists… to a screen reader, on a phone and wide. */
    @Test fun discoverGhosts() { for (narrow in listOf(false, true)) runComposeUiTest {
        if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("discover-ghosts${if (narrow) "-phone" else ""}", 0, { _, _ ->
            onNodeWithContentDescription(tr("Reading the lists…")).assertExists()
        }) { _, _ -> CompositionLocalProvider(LocalWide provides !narrow) { Column(Modifier.fillMaxSize().background(Ink.base).padding(20.dp)) { GhostShelves() } } }
    } }
    /** A fresh install's Discover: no lists named by the app, only where to give a directory's code or address. */
    @Test fun discoverEmpty() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("discover-empty-$lang", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; waitUntil(timeoutMillis = 5000) { !s.discovery.loading }; waitForIdle()
            assertTrue(s.discovery.offers.isEmpty()); assertTrue(s.discovery.picks.isEmpty()); assertTrue(s.saved.repos.isEmpty(), "repos " + s.saved.repos.map { it.url })
            onNodeWithText(tr("Code or address of a directory")).assertExists()
            // One field only: the search waits until there is something to search.
            assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size); assertTrue(onAllNodesWithText(tr("What do you want to watch or read?")).fetchSemanticsNodes().isEmpty())
            // One's own list by its address: the page's + Add, not a button of Discover's; on a phone its sign alone, by the tabs, so the name keeps one line.
            assertTrue(onAllNodesWithText(tr("Add by address")).fetchSemanticsNodes().isEmpty()); onNodeWithContentDescription(tr("Add")).assertExists()
            assertTrue(onAllNodesWithText(tr("Add")).fetchSemanticsNodes().none { n -> n.boundsInRoot.top < onNodeWithText(tr("Discover")).fetchSemanticsNode().boundsInRoot.top - 4f }, "Add beside the name")
            assertTrue(onAllNodesWithText(tr("The lists didn't answer. Try again in a moment")).fetchSemanticsNodes().isEmpty())
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { ExtensionsScreen(remember { Screen.Extensions() }, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** With a remote: the tab first, then down through the search, the filters and on to a card, which opens with OK. */
    /** With a remote: the Discover tab has the focus as the page opens, and each card and its Install can take it. */
    @Test fun discoverKeys() = runComposeUiTest {
        look("discover-keys", 0, { s, nav ->
            directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            onNode(isFocused()).assert(hasText("Discover", substring = true))
            // The empty search goes from its question to examples, as a ticker; each example finds something.
            onNodeWithText("What do you want to watch or read?").assertExists()
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Try “", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val example = onAllNodesWithText("Try “", substring = true).fetchSemanticsNodes()[0].config[androidx.compose.ui.semantics.SemanticsProperties.Text][0].text.substringAfter("“").substringBefore("”")
            assertTrue(s.discovery.offers.any { matches(it, example) } || example in listOf("Korean", "Japanese", "Indonesian"), example)
            assertTrue(onAllNodes(hasText("DramaCool") and isFocusable()).fetchSemanticsNodes().isNotEmpty()); assertTrue(onAllNodes(hasText("AniWave") and isFocusable()).fetchSemanticsNodes().isNotEmpty())
        }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions() }, nav) }
    }
    /**
     * Discover narrowed: Install all of what the filters show, asked first with how many of each app's (one unticked is left out), a word
     * where they make more than a hundred with those here; then what came of it. By touch on a phone, by a remote on a TV.
     */
    @Test fun discoverInstallAll() { for ((lang, narrow) in listOf("en" to true, "ta" to true, "zh" to true, "en" to false, "ta" to false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true; touch = true } else { area = 960.dp to 540.dp; windowless = true }
        val ext = Screen.Extensions(); val name = "discover-install-all-$lang${if (narrow) "-phone" else ""}"
        look(name, 0, { s, nav ->
            fun press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; Thread.sleep(200); waitForIdle() }
            runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(directory = "https://dir.example/two.json") }; s.discovery.reset()
            waitUntil(timeoutMillis = 20000) { s.discovery.offers.size > 8 && !s.discovery.loading }; waitForIdle()
            val had = s.saved.installed.size
            assertTrue(onAllNodesWithText(tr("Install all")).fetchSemanticsNodes().isEmpty(), "Not while nothing narrows it")
            // The lists: one chosen narrows it, all of them again doesn't.
            runOnIdle { nav.listsFor = ext.find }; waitUntil(timeoutMillis = 20000) { onAllNodesWithText("Nuvio one").fetchSemanticsNodes().isNotEmpty() }; onNodeWithText("Nuvio one").performClick(); waitForIdle(); shot("$name-lists")
            assertEquals(setOf("https://n.b/manifest.json"), ext.find.lists); onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertNull(nav.listsFor); onNodeWithText(tr("Lists: {1}", "Nuvio one")).assertExists()
            runOnIdle { ext.find.lists = emptySet(); ext.find.purpose = Purpose.Films }
            waitUntil(timeoutMillis = 20000) { onAllNodesWithText(tr("Install all")).fetchSemanticsNodes().isNotEmpty() }; waitForIdle(); shot("$name-card")
            val all = s.discovery.gather(shownOf(s.discovery.offers, s.discovery.seen, Narrowing("", Purpose.Films, null, true, null, true, Order.Updated, false, Lang.code)), s.saved).add
            val nuvio = all.count { it.eco == Ecosystem.Nuvio }; assertTrue(nuvio > 0 && all.size > nuvio)
            onNodeWithText(tr("Install all")).let { b -> if (narrow) b.performClick() else { b.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle(); press(androidx.compose.ui.input.key.Key.Enter) } }; waitForIdle(); Thread.sleep(200); waitForIdle(); shot("$name-asked")
            onNodeWithText(tr("Install {1}?", counted(all.size, "extension"))).assertExists(); onNodeWithText(tr("Install {1}", all.size)).assertIsDisplayed()
            assertTrue(onAllNodesWithText(tr("That makes {1} with those you have", ""), substring = true).fetchSemanticsNodes().isEmpty(), "Few: nothing said")
            // Nuvio's unticked: only the others.
            onNode(hasText("Nuvio") and hasAnyAncestor(isRoot()) and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Checkbox)).performClick(); waitForIdle()
            val rest = all.size - nuvio
            onNodeWithText(tr("Install {1}", rest)).let { b -> if (narrow) b.performClick() else { b.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle(); press(androidx.compose.ui.input.key.Key.Enter) } }
            waitUntil(timeoutMillis = 20000) { s.discovery.many.run?.over == true }; Thread.sleep(300); waitForIdle(); shot("$name-over")
            assertNull(nav.installAsk); assertEquals(had + rest, s.saved.installed.size); assertTrue(s.saved.nuvio.isEmpty())
            onNodeWithText(tr("{1} added", counted(rest, "extension"))).assertExists()
            // The remote is on what comes next.
            if (!narrow) try { waitUntil(timeoutMillis = 10000) { onAllNodes(isFocused() and hasText(tr("Check sources"))).fetchSemanticsNodes().isNotEmpty() } }
                catch (_: Throwable) { fail("The remote was lost: " + onAllNodes(isFocused()).fetchSemanticsNodes().map { "${it.config} ${it.boundsInRoot}" }) }
            // Those here and those to come are counted together: a hundred in all is said nothing of, one more is.
            val o = s.discovery.offers.first { it.eco == Ecosystem.CloudStream }; val on = s.extensionsOn; assertEquals(had + rest, on)
            for ((inAll, says) in listOf(100 to false, 101 to true)) {
                runOnIdle { nav.installAsk = InstallAsk(Gathered(List(inAll - on) { n -> o.copy(id = "x$n") }, 3, 2, 1, 1), "x") }; waitForIdle(); Thread.sleep(150); waitForIdle()
                assertEquals(says, onAllNodesWithText(tr("That makes {1} with those you have", counted(inAll, "extension"))).fetchSemanticsNodes().isNotEmpty(), "$inAll"); if (says) shot("$name-many")
                onNodeWithText(tr("Not now")).performClick(); waitForIdle(); assertNull(nav.installAsk)
            }
        }) { _, nav -> CompositionLocalProvider(LocalWide provides !narrow) { Box(Modifier.fillMaxSize()) {
            ExtensionsScreen(ext, nav); nav.installAsk?.let { a -> InstallPanel(a, nav, Modifier) }; nav.listsFor?.let { f -> ListsPanel(f, nav, Modifier) }
        } } }
    }; runBlocking { Lang.use("en") } }
    /** Down from Discover's search goes to what it's for (the chips), then to the filters. */
    @Test fun downFromSearch() = runComposeUiTest {
        val ext = Screen.Extensions()
        look("discover-down", 0, { s, _ ->
            directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; mainClock.advanceTimeBy(1500); waitForIdle()
            onNode(hasSetTextAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
            fun on() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { t -> t.text } + " @" + n.boundsInRoot }
            assertTrue(on().orEmpty().startsWith("What do you want"), on())
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; mainClock.advanceTimeBy(500); waitForIdle()
            assertTrue(on().orEmpty().startsWith("All"), on())
        }) { _, nav -> ExtensionsScreen(ext, nav) }
    }
    /** One's own list from Discover: an address pasted in the search is added as what it is; one word that finds nothing, as a short code. */
    @Test fun addFromDiscover() = runComposeUiTest {
        val ext = Screen.Extensions(); phone = true
        look("discover-address", 0, { s, nav ->
            directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            ext.find.text.edit { replace(0, length, "https://x.y/phisher") }; waitForIdle()
            // Discover's own Add, under its field (the page's + Add at the top opens the Add box).
            onNodeWithText("Add this address").assertExists(); onAllNodesWithText("Add").onLast().performClick()
            waitUntil(timeoutMillis = 5000) { s.saved.repos.any { it.url == "https://lists/phisher" } }; waitForIdle()
            assertEquals("", ext.find.text.text.toString())
            ext.find.text.edit { replace(0, length, "megarepo") }; waitForIdle()
            onNodeWithText("Nothing matches.").assertExists()
            // Pressed as itself: a tap at its place on this test screen lands on what is drawn over it.
            onNodeWithText("Add “megarepo” as a short code").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitUntil(timeoutMillis = 5000) { s.saved.repos.any { it.url == "https://lists/megarepo" } }
            // One app's that has nothing yet says how to have some, and takes the person to its lists.
            ext.find.text.edit { replace(0, length, "") }; ext.find.from = Ecosystem.Nuvio; waitForIdle()
            // Its card's Add by address is the only one (the page's + Add is at the top): it opens the Add box, which reads what
            // is typed as that app's tab does; Discover stays as it was.
            onNodeWithText("No Nuvio extensions yet.").assertExists(); assertEquals(1, onAllNodes(hasText("Add by address") and hasClickAction()).fetchSemanticsNodes().size)
            onNodeWithText("Add by address").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            assertEquals(Kind.Nuvio, nav.adding?.kind); assertEquals(Pane.Discover, ext.tab); nav.adding = null; ext.find.from = null; waitForIdle()
            assertTrue(onAllNodesWithText("Add by address").fetchSemanticsNodes().isEmpty(), "Add by address is still beside the filters")
        }) { _, nav -> ExtensionsScreen(ext, nav) }
    }
    /** Esc in a field that has the focus still reaches the window, which takes it as Back. */
    @Test fun escapeInField() = runComposeUiTest {
        var reached = false
        look("escape", 0, { _, _ ->
            onNode(hasSetTextAction()).performClick(); waitForIdle()
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; waitForIdle()
            assertTrue(reached, "Esc in a field reaches the window")
        }) { _, _ -> val t = remember { androidx.compose.foundation.text.input.TextFieldState() }
            Box(Modifier.fillMaxSize().onKeyEvent { if (it.key == androidx.compose.ui.input.key.Key.Escape && it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) { reached = true; true } else false }) { Field(t, "Find", Modifier.padding(40.dp)) {} } }
    }
    /** From an extension's page to its list, and back again by its back key. */
    @Test fun listAndBack() = runComposeUiTest {
        val ext = Screen.Extensions(); phone = true
        look("list-and-back", 0, { s, nav ->
            directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            val o = s.discovery.offers.first { it.name == "DramaCool" }
            runBlocking { s.discovery.install(o).join() }; s.discovery.done = null
            nav.push(Screen.Offered(o.key)); waitForIdle()
            onNodeWithText("Its list").performClick(); waitForIdle()
            assertTrue(nav.stack.last() is Screen.InList)
            onAllNodes(hasClickAction())[0].performClick(); waitForIdle()
            assertTrue(nav.stack.last() is Screen.Offered, nav.stack.map { it::class.simpleName }.toString())
        }) { _, nav -> when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); is Screen.InList -> ListScreen(top, nav); else -> ExtensionsScreen(ext, nav) } }
    }
    /** One installed from Discover is under Installed, its list with it; its page says what it's for and what one gets. */
    @Test fun discoverInstalls() = runComposeUiTest {
        val ext = Screen.Extensions()
        look("discover-details", 0, { s, nav ->
            directory(s); waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }; waitForIdle()
            val o = s.discovery.offers.first { it.name == "DramaCool" }
            runBlocking { s.discovery.install(o).join() }; waitUntil(timeoutMillis = 5000) { s.saved.installed.size == 2 }
            val list = o.listName; assertEquals(list, s.saved.repos.single().name); assertTrue(s.discovery.installed(o))
            // What now: it says where it went, and Open it goes there, with it chosen on Home.
            waitForIdle(); onNodeWithText("✓ DramaCool is installed").assertExists(); onNodeWithText("Open it").performClick(); waitForIdle()
            assertEquals(Tab.Home, nav.tab); assertTrue(s.current?.plugin == s.discovery.mine(o)?.key, "${s.current}")
            ext.tab = Pane.Installed; waitForIdle(); onNodeWithText(list).assertExists()
            nav.push(Screen.Offered(s.discovery.offers.first { it.name == "AniWave" }.key)); waitForIdle()
            onNodeWithText("What it's for".uppercase()).assertExists(); onNodeWithText("How it works".uppercase()).assertExists(); onNodeWithText("Android, Mac, Windows and iPhone").assertExists()
        }) { _, nav -> when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); else -> ExtensionsScreen(ext, nav) } }
    }
    /** Aniyomi's tab, its chip among the others, on a phone in English, Tamil and Chinese. */
    @Test fun aniyomi() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-aniyomi-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a list of anime extensions made for Aniyomi, then choose the sources you want from it.")).assertExists() }) { s, nav ->
            (s.platform as Fake).hosts = true; ExtensionsScreen(remember { Screen.Extensions(Kind.Aniyomi) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** Mangayomi's tab, its chip among the others, on a phone in English, Tamil and Chinese. */
    @Test fun mangayomi() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-mangayomi-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a Mangayomi list by its index.json (those beside it come too), then choose the sources you want. Those in Dart can't run here.")).assertExists() }) { _, nav ->
            ExtensionsScreen(remember { Screen.Extensions(Kind.Mangayomi) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** The Vega tab with no list yet: what to add, on a phone in English, Tamil and Chinese. */
    @Test fun vega() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-vega-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a list of Vega's providers by its manifest.json, its GitHub repository or its maker's name, then choose the providers you want.")).assertExists() }) { _, nav ->
            ExtensionsScreen(remember { Screen.Extensions(Kind.Vega) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** The Yorin tab with no list yet: what to add, on a phone in English, Tamil and Chinese. */
    @Test fun yorin() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-yorin-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a Yorin list by its index.json or media.json (the other beside it comes too), then choose the sources you want: manga, and anime to play.")).assertExists() }) { _, nav ->
            ExtensionsScreen(remember { Screen.Extensions(Kind.Yorin) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** The Aidoku tab with no list yet: what to add, on a phone in English, Tamil and Chinese. */
    @Test fun aidoku() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-aidoku-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add an Aidoku list by its index.min.json, then choose the manga sources you want from it.")).assertExists() }) { _, nav ->
            ExtensionsScreen(remember { Screen.Extensions(Kind.Aidoku) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** The Kotatsu tab with no plugin yet: what to add, on a phone in English, Tamil and Chinese. */
    @Test fun kotatsu() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-kotatsu-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a Kotatsu plugin by its .jar address or its GitHub repository (UMA's, or another fork's), then choose the manga sources you want from it.")).assertExists() }) { _, nav ->
            ExtensionsScreen(remember { Screen.Extensions(Kind.Kotatsu) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** Extensions as drawn: the switch of tabs, each kind with its mark and count, the lists as one card; a list's page with counts on its chips, a dot where a source was checked and a tick on what is added. On a phone in Tamil and Chinese, and in the light room. */
    @Test fun extensionsModern() {
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "light" to "en")) runComposeUiTest {
            if (where == "light") Ink.use(Prefs(room = Room.Light)) else { area = 390.dp to 900.dp; phone = true }
            try {
                look("extensions-modern-$where-$lang", 0, { s, _ -> runBlocking { fill(s); Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } }
            } finally { runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
        }
        runComposeUiTest {
            look("extensions-modern-list", 0, { s, _ ->
                runBlocking { fill(s) }; waitForIdle()
                val id = s.installedOf(s.saved.repos.first { r -> s.installedOf(r).isNotEmpty() }).first().sources.first().id; runOnIdle { s.checks[id] = Store.SourceCheck(Store.Health.Broken, "HTTP 404", at = s.platform.now()) }; waitForIdle()
                onNodeWithText(tr("Not working"), substring = true).assertExists()
                onNodeWithContentDescription(tr("Remove it")).assertExists()
                onNodeWithText(tr("Remove list")).assertExists()
            }) { s, nav -> if (s.saved.repos.isNotEmpty()) ListScreen(remember { Screen.InList(s.saved.repos.first { r -> s.installedOf(r).isNotEmpty() }.url) }, nav) }
        }
    }
    /** Select on Installed: several extensions ticked and turned off at once, kept installed; websites the same. A phone in Tamil, a wide one in Chinese. */
    @Test fun turnOffSeveral() {
        val site = MediaServer("site-t", ServerKind.Website, "watchsite.example", "https://watchsite.example/", site = SiteMap(search = "https://watchsite.example/?s={q}", works = true))
        for ((where, lang) in listOf("phone" to "ta", "wide" to "zh")) {
            runComposeUiTest {
                if (where == "phone") { area = 390.dp to 900.dp; phone = true }
                try {
                    look("turn-off-$where-$lang", 0, { s, _ ->
                        runBlocking { fill(s); Lang.use(lang) }; waitForIdle()
                        val i = s.saved.repos.flatMap { r -> s.installedOf(r) }.first { it.sources.isNotEmpty() && it.sources.none { x -> x.manga != null || x.sky || x.novel || x.myo || x.vega } && !it.info.anime && !it.info.kotatsu && !it.info.hostNovel }
                        onNodeWithText(tr("Select")).performClick(); waitForIdle()
                        onAllNodesWithText(i.info.name)[0].performClick(); waitForIdle()
                        onNodeWithText(tr("{1} selected", 1)).assertExists()
                        onNodeWithText(tr("Turn off")).performClick(); waitForIdle()
                        assertTrue(s.saved.installed.first { it.key == i.key }.off); assertTrue(s.sources.none { x -> i.sources.any { it.id == x.id } })
                        // Choosing again: it is marked off, and can be turned on.
                        onNodeWithText(tr("Select")).performClick(); waitForIdle(); onAllNodesWithText(i.info.name)[0].performClick(); waitForIdle()
                    }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } }
                } finally { runBlocking { Lang.use("en") } }
            }
            runComposeUiTest {
                if (where == "phone") { area = 390.dp to 900.dp; phone = true }
                try {
                    look("turn-off-sites-$where-$lang", 0, { s, _ ->
                        runBlocking { s.keepServer(site, null); Lang.use(lang) }; waitForIdle()
                        onNodeWithText(tr("Select")).performClick(); waitForIdle()
                        onNodeWithText(tr("Select all")).performClick(); waitForIdle()
                        onNodeWithText(tr("Turn off")).performClick(); waitForIdle()
                        assertTrue(s.websites.all.single().off); assertTrue(s.sources.none { it.server == site.id })
                        onNodeWithText(tr("Off")).assertExists()
                    }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { ExtensionsScreen(remember { Screen.Extensions(Kind.Websites) }, nav) } }
                } finally { runBlocking { Lang.use("en") } }
            }
        }
    }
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
        s.setPrefs { it.copy(autoUpdate = false) }; fake.newest = 2; s.refreshRepos().join(); assertEquals(2, s.updates); s.updateAll(a).join(); assertEquals(1, s.updates)
        s.removeRepo(b, true).join(); assertEquals(1, s.saved.installed.size); s.removeRepo(a, false).join(); assertEquals(1, s.saved.installed.size)
        val film = s.sources.first { it.addon != null }
        val found = s.search(film, "film"); assertNull(found)
    }
    @Test fun playerTabs() { for (x in listOf("Streams", "Sound", "Subtitles", "Skipping")) runComposeUiTest { look("player-tab-$x", 0, { _, _ -> onNodeWithText(x).performClick() }) { _, nav -> PlayerSettings(nav) } } }
    @Test fun choices() = runComposeUiTest { look("player-choice", 0, { _, nav -> onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Left and right move by")); onNodeWithText("Left and right move by").performClick(); waitForIdle(); assertEquals(1, nav.sheet!!.chosen) }) { _, nav -> PlayerSettings(nav); nav.sheet?.let { s -> Box(Modifier.fillMaxSize()) { SheetPanel(s, nav, Modifier) } } } }
    private fun many(n: Int, seasons: Int = 1) = Details(t.copy(type = "TvSeries"), "A plot that says what it is about.", null, listOf("Drama"), 45, null, (1..seasons).flatMap { k -> (1..n).map { Episode("第${it}集 ${if (it % 2 == 0) "The one with a name" else "Another name"}", if (seasons > 1) k else null, it, "$k-$it", null, null, null) } }, emptyList())
    @Test fun episodes() = runComposeUiTest { look("episodes", 0, { _, nav -> onNodeWithText("1–30").performScrollTo(); waitForIdle(); onNodeWithText("1–30").performClick(); waitForIdle(); assertEquals(listOf("1–30", "31–60", "61–78"), nav.sheet!!.actions.map { it.first }); nav.sheet!!.actions[1].second(); nav.sheet = null; waitForIdle(); onNodeWithText("31–60").assertExists() }) { _, nav ->
        val sc = remember { Screen.DetailsOf(t).also { it.details = many(78) } }; DetailsScreen(sc, nav) } }
    /** Share: in a title's line of what can be done and on a held poster; and the question a title's link opens where its extension isn't here, or the picture to scan on a television. */
    @Test fun sharedTitle() {
        fun shot(u: ComposeUiTest, name: String) = System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(u.onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en", "tv" to "ta")) {
            fun size() { runBlocking { Lang.use(lang) }; if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 540.dp }
            val wide = where != "phone"
            runComposeUiTest { size(); look("share-title-$where-$lang", 0, { _, n -> runBlocking { Lang.use(lang) }; waitForIdle()
                if (wide) { onNodeWithText(tr("More")).performClick(); waitForIdle(); assertTrue(tr("Share") in n.sheet!!.actions.map { it.first }) } else onNodeWithText(tr("Share")).assertIsDisplayed() }) { _, nav ->
                val sc = remember { Screen.DetailsOf(t).also { it.details = many(3) } }; CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } } }
            runComposeUiTest { size(); val l = Lifter(); look("share-held-$where-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }
                l.now = Lift(t, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any()); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                onNodeWithText(tr("Share")).performScrollTo().assertIsDisplayed() }) { _, n -> CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } } } }
            val link = TitleLink("Queen of Tears", 2024, "AsianDrama", null, "u", "Kisskh", "https://raw.githubusercontent.com/x/lists/main/repo.json", "Kisskh")
            runComposeUiTest { size(); look("share-ask-$where-$lang", 0, { s, nav -> runBlocking { Lang.use(lang) }; runOnIdle { showLinked(s, nav, link) }; waitForIdle(); mainClock.advanceTimeBy(700); waitForIdle()
                tidy(nav, "a title's link"); onNodeWithText(tr("Install {1} and open it", "Kisskh")).assertIsDisplayed(); onNodeWithText(tr("Search every source")).assertIsDisplayed()
                if (where == "tv") { waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                    onNode(isFocused() and (hasText(tr("Install {1} and open it", "Kisskh")) or hasAnyDescendant(hasText(tr("Install {1} and open it", "Kisskh"))))).assertExists()
                    runOnIdle { nav.sheet = scanTitle("Queen of Tears", "Q6QDH4") }; waitForIdle(); mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText(tr("Scan it with a phone to send it on")).assertIsDisplayed(); shot(this, "share-scan-$where-$lang") }
            }) { _, n -> CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } } } }
        }
        runBlocking { Lang.use("en") }
    }
    /** An episode held: Choose the stream second, its streams listed for that episode (Discord: a server played in another app, any episode). */
    @Test fun episodeHeldChoosesStream() = runComposeUiTest {
        phone = true; touch = true; area = 390.dp to 844.dp
        look("episode-held", 0, { _, nav ->
            onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("The one with a name", substring = true)); waitForIdle()
            onAllNodesWithText("The one with a name", substring = true).onLast().performTouchInput { longClick() }; waitForIdle()
            assertEquals(listOf(tr("Play"), tr("Play on a TV or computer"), tr("Choose the stream"), tr("Download"), tr("Mark as watched"), tr("Mark all up to here as watched")), nav.sheet!!.actions.map { it.first })
            nav.sheet!!.actions[2].second(); waitForIdle()
            assertEquals(tr("Which stream?"), nav.sheet?.title)
        }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(3) } }; CompositionLocalProvider(LocalWide provides false) { DetailsScreen(sc, nav) } }
    }
    /** A held episode's menu: its picture and name on top, the big button first and in focus, the rest in two cards; a manga's chapter; on a phone, a television and a phone on its side, in Tamil, Chinese and Arabic too. */
    @Test fun episodeMenu() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "phone" to "ar", "tv" to "en", "low" to "ta")) for (reads in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; val wide = where != "phone"; var moves: androidx.compose.ui.focus.FocusManager? = null
            when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "low" -> { area = 844.dp to 390.dp; phone = true; touch = true }; else -> area = 960.dp to 540.dp }
            val title = if (reads) t.copy(type = "Manga") else t
            val eps = (1..3).map { Episode(if (it == 2) "The Stockade" else "Episode $it", if (reads) null else 1, it, "e$it", null, if (reads) null else "Both sides want the map, and only one of them has water.", null) }
            look("episode-menu-$where-$lang${if (reads) "-manga" else ""}", 0, { _, nav -> runBlocking { Lang.use(lang) }; waitForIdle()
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("The Stockade", substring = true)); waitForIdle()
                onAllNodesWithText("The Stockade", substring = true).onLast().performTouchInput { longClick() }; waitForIdle()
                val n = nav.sheet!!; assertEquals("The Stockade", n.head!!.title)
                assertEquals(if (reads) tr("Chapter {1}", 2) else tr("Season {1}", 1) + "  ·  " + tr("Episode {1}", 2), n.head!!.over)
                assertEquals(if (reads) tr("Read") else tr("Play"), n.actions[0].first)
                assertEquals(listOf(tr("Download")) + (if (reads) listOf(tr("Mark as read"), tr("Mark all up to here as read")) else listOf(tr("Mark as watched"), tr("Mark all up to here as watched"))), n.actions.takeLast(3).map { it.first })
                if (where == "tv") { waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onNode(isFocused()).assert(hasText(n.actions[0].first) or hasAnyDescendant(hasText(n.actions[0].first)))
                    runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }; waitForIdle()
                    onNode(isFocused()).assert(hasText(n.actions[1].first) or hasAnyDescendant(hasText(n.actions[1].first))) }
            }) { _, nav -> val sc = remember { Screen.DetailsOf(title).also { it.details = Details(title, "A plot.", null, emptyList(), null, null, eps, emptyList()) } }
                moves = androidx.compose.ui.platform.LocalFocusManager.current
                CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav); nav.sheet?.let { Box(Modifier.fillMaxSize()) { SheetPanel(it, nav, Modifier) } } } }
        }
        runBlocking { Lang.use("en") }
    }
    /** A held poster's menu at its fullest (Select, a tracker's list, saved, finished, told For you), each line whole: under the poster on a phone, beside it on a phone on its side, a television and from the right (Arabic). Up and Down walk it. */
    @Test fun posterMenu() {
        val x = Listed(Title("Shameless", "tv/1416", TMDB, null, null, "TvSeries", 2011), OnList.Planning, ref = "shows:1")
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "small" to "en", "low" to "en", "low" to "ar", "tv" to "en", "tv" to "ta")) runComposeUiTest {
            runBlocking { Lang.use(lang) }; val l = Lifter(); var moves: androidx.compose.ui.focus.FocusManager? = null
            when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true }; "small" -> { area = 320.dp to 568.dp; phone = true }; "low" -> { area = 844.dp to 390.dp; phone = true }; else -> area = 960.dp to 540.dp }
            look("poster-menu-$where-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.toggleSaved(x.title)
                l.now = Lift(x.title, androidx.compose.ui.geometry.Rect(20f, 100f, 140f, 280f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any(), Tracker.Simkl to x, pick = {}); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                for (w in listOf("Select", "In my list", "Save to", "Mark as completed", "Not interested")) onNodeWithText(tr(w)).performScrollTo().assertIsDisplayed()
                if (where == "tv") { onNodeWithText(tr("Episodes and details")).performScrollTo(); waitForIdle()
                    val seen = LinkedHashSet<String>(); repeat(8) { runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }; waitForIdle()
                        onNode(isFocused()).fetchSemanticsNode().let { n -> seen += n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().joinToString { it.text } } }
                    assertTrue(seen.size >= 6, "Down goes through every line: $seen") }
                else onNodeWithText(tr("Episodes and details")).performScrollTo(); waitForIdle()
            }) { _, n -> moves = androidx.compose.ui.platform.LocalFocusManager.current; CompositionLocalProvider(LocalWide provides (where != "phone" && where != "small"), androidx.compose.ui.platform.LocalLayoutDirection provides if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) { Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } } }
        }
        runBlocking { Lang.use("en") }
    }
    /** Chapters' dates where the source gives them (Discord, Lims): Yesterday, days ago, then a date; beside a group, alone without. */
    @Test fun episodeDates() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; phone = true; area = 390.dp to 800.dp
        // The page goes by the clock: noon today, so no zone moves a chapter to another day.
        val day = 86_400_000L; val now = System.currentTimeMillis().let { (localDay(it).toLong() * day) - zoneOffsetMs(it) + day / 2 }
        val chapters = (12 downTo 1).map { n -> Episode("Chapter $n", null, n, "c$n", null, if (n % 3 == 0) "Asura Scans" else null, null, if (n == 1) null else now - (12 - n) * day * 2 - day) }
        look("episode-dates-$lang", now, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle() }) { _, nav ->
            val sc = remember { Screen.DetailsOf(t.copy(type = "Manga")).also { it.details = Details(t.copy(type = "Manga"), "A plot.", null, emptyList(), null, null, chapters, emptyList()) } }; CompositionLocalProvider(LocalWide provides false) { DetailsScreen(sc, nav) } }
        val near = tr("Yesterday") + " · Asura Scans"
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(near)); waitForIdle(); shot("episode-dates-$lang-down")
        onNodeWithText(near).assertExists(); onNodeWithText(tr("{1} days ago", 3)).assertExists()
        runBlocking { Lang.use("en") }
    } }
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
    /** A title's page: its trailer is named, on a phone in the line of what can be done with it, wide a button; in a long language and a short one. */
    @Test fun trailerButton() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
        look("trailer-button-$lang${if (wide) "-wide" else ""}", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("My list")).assertExists(); onNodeWithText(tr("Trailer")).assertExists() }) { s, nav ->
            // It has one: the button is there once that is known.
            remember { s.trailerLooks[t.key] = CompletableDeferred(TrailerFound("imdb:vi1", null, null)) }
            val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** Something done with a title from its page's line, by its name there or behind More. */
    private fun ComposeUiTest.act(name: String) {
        if (onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()) { onNodeWithText(tr("More")).performClick(); waitForIdle() }
        onNodeWithText(name).performClick(); waitForIdle()
    }
    /** A film marked watched without playing it: its page says Watched, it leaves Keep watching and is in Completed; taken back (asked first), it is not. On a phone in Tamil and Chinese. */
    @Test fun filmWatched() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 1000.dp; phone = true
        val film = t.copy(type = "Movie")
        look("film-watched-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang) }; s.watched(film, Episode(film.name, null, null, "m1", null, null, null), 60_000, 6_000_000); waitForIdle()
            assertNotNull(s.progress(film)); onNodeWithText(tr("Resume")).assertExists()
            act(tr("Mark as watched"))
            assertTrue(s.filmWatched(film)); assertNull(s.progress(film)); assertNotNull(s.done(film)); onNodeWithText(tr("Play again")).assertExists()
            val pill = tr("Watched · {1}", dayText(localDay(s.done(film)!!.at))); onNodeWithText(pill).assertExists()
            act(tr("Mark as not watched"))
            assertEquals(tr("Mark as not watched?"), nav.sheet?.title); nav.sheet!!.actions[0].second(); nav.sheet = null; waitForIdle()
            assertFalse(s.filmWatched(film)); assertNull(s.done(film)); onNodeWithText(pill).assertDoesNotExist()
            act(tr("Mark as watched"))
        }) { _, nav -> val sc = remember { Screen.DetailsOf(film).also { it.details = Details(film, "A plot.", null, emptyList(), 120, "m1", emptyList(), emptyList()) } }; DetailsScreen(sc, nav) }
    }; runBlocking { Lang.use("en") } }
    /** Colour by media: the categories as tiles and one palette for the one chosen; a tile pressed, its colours shown, a colour pressed is its own. On a phone in Tamil and Chinese, and wide. */
    @Test fun mediaColours() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 520.dp; phone = true } else area = 1280.dp to 400.dp
        look("media-colours-$lang${if (wide) "-wide" else ""}", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(Media.Anime.shortLabel).performClick(); waitForIdle()
            onNodeWithTag("hue ${0xFF3DDC84L.toString(16)}").performClick(); waitForIdle()
            assertEquals(0xFF3DDC84L, s.prefs.mediaTints[Media.Anime.name]); assertEquals(null, s.prefs.mediaTints[Media.Films.name])
            // Its own colour again: nothing of the person's kept for it.
            onNodeWithTag("hue ${Media.Anime.tint.toString(16)}").performClick(); waitForIdle()
            assertEquals(null, s.prefs.mediaTints[Media.Anime.name])
            // One chosen before the palette was trimmed is shown, ringed, until another is chosen.
            s.setPrefs { it.copy(mediaColours = true, mediaTints = mapOf(Media.Anime.name to 0xFF6CB8FFL, Media.Manga.name to 0xFF3DDC84L)) }; waitForIdle()
            onNodeWithTag("hue ${0xFF6CB8FFL.toString(16)}").assertExists()
        }) { s, _ -> val p = s.prefs; Box(Modifier.padding(16.dp)) { MediaColours(p) { m, h -> s.setPrefs { x -> x.copy(mediaTints = if (h == m.tint) x.mediaTints - m.name else x.mediaTints + (m.name to h)) } } } }
    }; runBlocking { Lang.use("en") } }
    /** Roni (Discord): a title with a logo shows it for its name, held still copying the name; a logo that doesn't load, or a light page, shows the name in words. */
    @Test fun titleLogo() { for (explored in listOf(false, true)) for (wide in listOf(false, true)) runComposeUiTest {
        if (!wide) { area = 390.dp to 1000.dp; phone = true } else area = 1280.dp to 800.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        // Explore's own page (a title from TMDB) too: Roni's Dune was one.
        val film = if (explored) Title("Dune: Part Three", "movie/1170608", TMDB, type = "Movie", year = 2026) else t.copy(type = "Movie")
        var logo by mutableStateOf<String?>(png.absolutePath)
        val tag = (if (explored) "-explored" else "") + if (wide) "-wide" else ""
        look("title-logo$tag", 0, { s, _ ->
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription(film.name).fetchSemanticsNodes().isNotEmpty() }
            val named = onAllNodesWithText(film.name).fetchSemanticsNodes().size; shot("title-logo-shown$tag")
            if (!wide) { onNodeWithContentDescription(film.name).performTouchInput { longClick() }; waitForIdle(); assertTrue(s.notice in setOf(tr("Name copied"), tr("This device can't copy"))) }
            logo = png.absolutePath + ".gone"; waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(film.name).fetchSemanticsNodes().size == named + 1 }
            onNodeWithContentDescription(film.name).assertDoesNotExist()
        }) { _, nav -> val sc = remember(logo) { Screen.DetailsOf(film).also { it.details = Details(film, "A plot.", null, emptyList(), 120, "m1", emptyList(), emptyList(), logo = logo) } }; CompositionLocalProvider(LocalWide provides wide) { if (explored) ExploredScreen(sc, nav) else DetailsScreen(sc, nav) } }
    } }
    /** A user on Discord: the title's name scrolled away, its logo (or its name in words) is in the bar with My list beside it, and gone again at the top; pressed, the page goes to its top. Its page and Explore's, on a phone, in Tamil and Chinese, and wide. */
    @Test fun nameInBar() { for (lang in listOf("en", "ta", "zh")) for (explored in listOf(false, true)) for (wide in listOf(false, true)) for (drawn in listOf(true, false)) { if (lang != "en" && (explored || drawn)) continue; runComposeUiTest {
        runBlocking { Lang.use(lang) }; phone = true; touch = !wide; area = if (wide) 1280.dp to 700.dp else 390.dp to 760.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        val art = java.io.File.createTempFile("art", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(1280, 720, java.awt.image.BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0xE0862A), 1280f, 720f, java.awt.Color(0x8A1F3C)); fillRect(0, 0, 1280, 720) } }, "png", art)
        val show = if (explored) Title("Dune: Part Three", "movie/1170608", TMDB, type = "Movie", year = 2026) else t.copy(name = "That Time a Show Had a Very Long Name Indeed, Longer Than Any Bar")
        val tag = "-$lang" + (if (explored) "-explored" else "") + (if (wide) "-wide" else "") + if (drawn) "" else "-words"
        look("name-in-bar$tag", 0, { s, nav ->
            runBlocking { Lang.use(lang) }; waitForIdle()
            fun bars(n: Int) = waitUntil(timeoutMillis = 8_000) { onAllNodesWithTag("bar name").fetchSemanticsNodes().size == n }
            waitUntil(timeoutMillis = 8_000) { (if (drawn) onAllNodesWithContentDescription(show.name) else onAllNodesWithText(show.name)).fetchSemanticsNodes().isNotEmpty() }
            bars(0)
            val page = onAllNodes(hasScrollToIndexAction())[0]
            page.performScrollToIndex(1); bars(1); Thread.sleep(150); waitForIdle()
            val here = hasAnyAncestor(hasTestTag("bar name"))
            onNode(here and if (drawn) hasContentDescription(show.name) else hasText(show.name), useUnmergedTree = true).assertExists()
            repeat(8) { Thread.sleep(80); waitForIdle() }; shot("name-in-bar-shown$tag")
            onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipeUp(startY = height * .7f, endY = height * .5f, durationMillis = 400) }; waitForIdle(); shot("name-in-bar-under$tag")
            if (!explored) {
                // Clear of Back and My list at its sides.
                val name = onNodeWithTag("bar name").fetchSemanticsNode().boundsInRoot; val keep = onNode(hasContentDescription(tr("My list")) and hasClickAction()).fetchSemanticsNode().boundsInRoot
                assertTrue(name.right <= keep.left && name.left >= onNodeWithContentDescription(tr("Back")).fetchSemanticsNode().boundsInRoot.right, "$tag: $name beside $keep")
                onNode(hasContentDescription(tr("My list")) and hasClickAction()).performClick(); waitForIdle(); assertNotNull(nav.saveTo); nav.saveTo = null; waitForIdle()
            }
            onNodeWithTag("bar name").performTouchInput { click() }; bars(0)
        }) { _, nav -> val sc = remember { Screen.DetailsOf(show).also { it.details = (if (explored) Details(show, "A plot. ".repeat(40), null, emptyList(), 120, "m1", emptyList(), emptyList(), facts = (1..14).map { n -> "Fact $n" to "Something" }) else many(40).copy(title = show)).copy(logo = if (drawn) png.absolutePath else null, background = art.absolutePath) } }
            CompositionLocalProvider(LocalWide provides wide) { if (explored) ExploredScreen(sc, nav) else DetailsScreen(sc, nav) } }
    } }; runBlocking { Lang.use("en") } }
    /** Wide, a title with a wide picture and its logo shows no poster beside them (the owner: they show the same), unless the person keeps it;
     *  without a wide picture, or with its name in words, the poster stays. Its page and Explore's. */
    @Test fun sidePosterHidden() { for (explored in listOf(false, true)) runComposeUiTest {
        area = 1280.dp to 800.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        val film = if (explored) Title("Dune: Part Three", "movie/1170608", TMDB, type = "Movie", year = 2026) else t.copy(type = "Movie")
        var logo by mutableStateOf<String?>(png.absolutePath); var art by mutableStateOf<String?>(png.absolutePath)
        fun sees(n: Int) = waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side poster").fetchSemanticsNodes().size == n }
        look("side-poster${if (explored) "-explored" else ""}", 0, { s, _ ->
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription(film.name).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(s.prefs.hideSidePoster); sees(0); shot("side-poster-hidden${if (explored) "-explored" else ""}")
            s.setPrefs { it.copy(hideSidePoster = false) }; sees(1)
            s.setPrefs { it.copy(hideSidePoster = true) }; sees(0)
            // No wide picture, nor one kept from before ([TitleArt]).
            kotlinx.coroutines.runBlocking { s.explore.logos.keepPicture(film.key, "") }; art = null; sees(1); art = png.absolutePath; sees(0)
            logo = png.absolutePath + ".gone"; sees(1)
        }) { _, nav -> val sc = remember(logo, art) { Screen.DetailsOf(film).also { it.details = Details(film, "A plot.", art, emptyList(), 120, "m1", emptyList(), emptyList(), logo = logo) } }; CompositionLocalProvider(LocalWide provides true) { if (explored) ExploredScreen(sc, nav) else DetailsScreen(sc, nav) } }
    } }
    /** Lims: a title's story and its details (other names, studio, who made it) can be chosen and copied, on its page and Explore's; a tap still opens the whole story, and a hold doesn't. */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class) @Test fun storyCopied() { for (explored in listOf(false, true)) for (wide in listOf(false, true)) runComposeUiTest {
        // A phone (fingers, no window), or a computer (not a television, whose remote has nowhere to copy words to).
        phone = true; touch = !wide; windowless = !wide; area = if (wide) 1024.dp to 760.dp else 390.dp to 760.dp
        val film = if (explored) Title("Frieren", "anime/154587", ANILIST, type = "Anime", year = 2023) else t.copy(type = "Movie")
        val plot = (1..30).joinToString(" ") { "A long story about the journey after the end, part $it." }
        val facts = listOf(tr("Studios") to "Madhouse", tr("Also known as") to "Sousou no Frieren\nFrieren at the Funeral")
        // What a copy puts on the clipboard.
        var copied: String? = null
        val board = object : androidx.compose.ui.platform.Clipboard {
            override suspend fun getClipEntry(): androidx.compose.ui.platform.ClipEntry? = null
            override suspend fun setClipEntry(clipEntry: androidx.compose.ui.platform.ClipEntry?) { copied = (clipEntry?.nativeClipEntry as? java.awt.datatransfer.Transferable)?.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String }
            override val nativeClipboard get() = error("none")
        }
        // Chosen with a finger (held) or a mouse (dragged over), then copied with the keys.
        fun choose(on: SemanticsNodeInteraction) {
            if (!wide) on.performTouchInput { longClick(Offset(width * .3f, height * .1f)) }
            else on.performMouseInput { moveTo(Offset(2f, height * .1f)); press(); moveTo(Offset(width * .5f, height * .1f)); moveTo(Offset(width * .6f, height * .1f)); release() }
            waitForIdle()
        }
        // The app's own menu over them: a bar after a hold, a menu at the mouse on a right click (not the system's white box).
        fun menu(on: SemanticsNodeInteraction) {
            if (wide) { on.performMouseInput { rightClick(Offset(width * .3f, height * .1f)) }; waitForIdle() }
            waitUntil(timeoutMillis = 3_000) { onAllNodesWithTag(if (wide) "words-menu" else "words-bar").fetchSemanticsNodes().isNotEmpty() }
        }
        fun press(phone: String, computer: Int) { (if (wide) onNodeWithTag("words-menu-$computer") else onNodeWithTag(phone)).performClick(); waitForIdle(); Thread.sleep(50); waitForIdle() }
        fun copy(on: SemanticsNodeInteraction) { menu(on); press("words-copy", 0); waitUntil(timeoutMillis = 3_000) { copied != null } }
        val tag = (if (explored) "-explored" else "") + if (wide) "-wide" else ""
        var focus: androidx.compose.ui.focus.FocusManager? = null; var store: Store? = null; var navOf: Nav? = null
        // Each window (the page, the menu over it) drawn one over the other.
        fun shotAll(name: String) { System.getenv("LOOKS")?.let { dir -> val roots = onAllNodes(isRoot()).fetchSemanticsNodes(); val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(roots.maxOf { it.boundsInRoot.right.toInt() }, roots.maxOf { it.boundsInRoot.bottom.toInt() }) }
            val c = org.jetbrains.skia.Canvas(bmp); roots.indices.forEach { i -> val n = onAllNodes(isRoot())[i]; val b = n.fetchSemanticsNode(); val img = org.jetbrains.skia.Image.makeFromBitmap(n.captureToImage().asSkiaBitmap()); val at = b.positionOnScreen; c.drawImage(img, at.x - roots[0].positionOnScreen.x, at.y - roots[0].positionOnScreen.y) }
            File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(bmp).encodeToData()!!.bytes) } }
        look("story-copied$tag", 0, { s, n -> store = s; navOf = n
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(plot.take(20), substring = true).fetchSemanticsNodes().isNotEmpty() }
            // Its page settled: Explore's asks the sources as it opens, and its Search comes when they have answered, moving the story down.
            if (explored) waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(tr("Not on your sources")).fetchSemanticsNodes().isNotEmpty() }
            repeat(5) { Thread.sleep(100); waitForIdle() }
            val story = onNodeWithText(plot.take(20), substring = true).performScrollTo(); waitForIdle()
            // Nothing has a phone's focus (this platform lends the computer's keys beneath, and Explore gives its first button the focus where there are keys).
            if (!wide) { runOnIdle { focus?.clearFocus(true) }; waitForIdle() }
            val short = story.fetchSemanticsNode().boundsInRoot.height
            // Some of it chosen and copied; still as short.
            choose(story); menu(story); shotAll("story-menu$tag"); copy(story)
            assertTrue(!copied.isNullOrBlank() && plot.contains(copied!!), "the story's words are copied$tag: $copied"); assertEquals(short, story.fetchSemanticsNode().boundsInRoot.height)
            assertEquals(tr("Copied"), store?.notice); onAllNodesWithTag(if (wide) "words-menu" else "words-bar").assertCountEquals(0)
            // With the keys too, on a computer.
            if (wide) { copied = null; choose(story); story.performKeyInput { withKeyDown(if (System.getProperty("os.name").startsWith("Mac")) androidx.compose.ui.input.key.Key.MetaLeft else androidx.compose.ui.input.key.Key.CtrlLeft) { pressKey(androidx.compose.ui.input.key.Key.C) } }; waitForIdle(); assertTrue(!copied.isNullOrBlank(), "⌘C copies") }
            // A tap: the whole of it.
            if (wide) story.performMouseInput { click(Offset(width * .5f, height * .5f)) } else story.performTouchInput { click(Offset(width * .5f, height * .5f)) }; waitForIdle()
            assertTrue(story.fetchSemanticsNode().boundsInRoot.height > short * 1.5f, "a tap opens the whole story")
            if (explored) {
                copied = null
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Sousou no Frieren", substring = true)); waitForIdle()
                val other = onNodeWithText("Sousou no Frieren", substring = true)
                choose(other); copy(other)
                assertTrue(!copied.isNullOrBlank() && "Sousou no Frieren".contains(copied!!.trim()), "a detail's words are copied$tag: $copied")
                // Searched in every source: the words in Search's box, the clipboard as it was.
                copied = null; choose(other); menu(other); press("words-search", 1)
                waitUntil(timeoutMillis = 3_000) { navOf?.tab == Tab.Search }
                val q = navOf!!.query.text.toString(); assertTrue(q.isNotBlank() && "Sousou no Frieren".contains(q), "searched: $q"); assertNull(copied, "Search leaves the clipboard")
            }
        }) { _, nav ->
            val sc = remember { Screen.DetailsOf(film).also { it.details = Details(film, plot, null, emptyList(), 120, "m1", emptyList(), emptyList(), facts = if (explored) facts else emptyList()) } }
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            CompositionLocalProvider(LocalWide provides wide, LocalNav provides nav, androidx.compose.ui.platform.LocalClipboard provides board) { if (explored) ExploredScreen(sc, nav) else DetailsScreen(sc, nav) }
        }
    } }
    /** A website's title, whose details (and the ids its logo is found by) come seconds after its page opens: its logo, not its name in words for that visit (the owner: words the first time, the logo only the next). */
    @Test fun titleLogoLateDetails() = runComposeUiTest {
        area = 1280.dp to 800.dp
        val png = java.io.File.createTempFile("logo", ".png").apply { deleteOnExit() }
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(400, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = java.awt.Color(0xF0C070); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 84); drawString("LOGO", 0, 88) } }, "png", png)
        val film = Title("Fight Club", "https://site.example/movie/550", "server/site", type = "Movie")
        var d by mutableStateOf<Details?>(null)
        look("title-logo-late", 0, { _, _ ->
            mainClock.autoAdvance = false
            // A site's first title: twelve seconds, as cinezo.st's first is read.
            repeat(120) { mainClock.advanceTimeBy(100) }
            onAllNodesWithText(film.name).assertCountEquals(0)
            d = Details(film, "A plot.", null, emptyList(), 120, "m1", emptyList(), emptyList(), logo = png.absolutePath)
            mainClock.autoAdvance = true
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription(film.name).fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithText(film.name).assertCountEquals(0)
        }) { _, _ -> TitleName(film, d) }
    }
    /** A title whose details failed: its name in words at once, not its place held empty. */
    @Test fun titleNameDetailsFailed() = runComposeUiTest {
        area = 1280.dp to 800.dp
        val film = Title("Fight Club", "https://site.example/movie/550", "server/site", type = "Movie")
        var failed by mutableStateOf(false)
        look("title-name-failed", 0, { _, _ ->
            mainClock.autoAdvance = false
            repeat(20) { mainClock.advanceTimeBy(100) }
            onAllNodesWithText(film.name).assertCountEquals(0)
            failed = true; repeat(10) { mainClock.advanceTimeBy(100) }
            onAllNodesWithText(film.name).assertCountEquals(1)
        }) { _, _ -> TitleName(film, null, failed) }
    }
    /** A show marked completed from its page, asked first: Completed with its episodes, Watch again. On a phone in Tamil and Chinese, and wide. */
    @Test fun showCompleted() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 1000.dp; phone = true } else area = 1280.dp to 800.dp
        look("show-completed-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
            runBlocking { Lang.use(lang) }; waitForIdle()
            act(tr("Mark as completed"))
            assertEquals(tr("Mark as completed?"), nav.sheet?.title); nav.sheet!!.actions[0].second(); nav.sheet = null; waitForIdle()
            assertEquals(12, s.done(t)?.episodes); assertEquals(12, s.marks(t).values.count { it == 1f })
            onNodeWithText(tr("Up to date · {1}", counted(12, "episode")), substring = true).assertExists(); onNodeWithText(tr("Watch again")).assertExists()
        }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav); nav.sheet?.let { x -> Box(Modifier.fillMaxSize()) { SheetPanel(x, nav, Modifier) } } } }
    }; runBlocking { Lang.use("en") } }
    /** The library's Completed: its chip after All, All | Films | Shows, the order chosen, ticks, Up to date and twice; empty, it says how things come. On a phone in Tamil and Chinese, and wide. */
    /** A film's series on its page, as a user asked on Discord: "Part 5 of 10 · The Fast and the Furious Collection" under its scores, opening the series, and its row. A source's film by the TMDB id it was matched to; on a phone in Tamil and Chinese, and wide. */
    @Test fun filmSeries() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 1400.dp; phone = true } else area = 1280.dp to 1100.dp
        val film = Title("Fast Five", "ff", "P/S", type = "Movie", year = 2011)
        look("film-series-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
            runBlocking { Lang.use(lang) }
            val line = tr("Part {1} of {2} · {3}", 5, 10, "The Fast and the Furious Collection")
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
            // The row before More like this: the series in order, each with its part.
            onAllNodes(hasScrollToKeyAction()).onFirst().performScrollToKey("series"); waitForIdle()
            onNodeWithText("The Fast and the Furious Collection").assertExists(); onNodeWithText(tr("Part {1}", 1)).assertExists()
            onAllNodes(hasScrollToKeyAction()).onFirst().performScrollToIndex(0); waitForIdle()
            onNodeWithText(line).performClick(); waitForIdle()
            assertEquals("collection/9485", (nav.stack.last() as Screen.SeriesOf).series.id)
        }) { s, nav -> val sc = remember { s.setKeys { it.copy(tmdb = "k") }; Screen.DetailsOf(film).also { it.details = Details(film, "Dom and his crew plan one last job in Rio.", null, emptyList(), 130, "m1", emptyList(), emptyList(), ids = mapOf("tmdb" to "51494", "imdb" to "tt1596343")) } }
            CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** A series' own page: its films in order with their parts, how many are watched, the next to watch, and all of them into My list (asked before they are taken out). On a phone in Tamil and Chinese, wide, and on a TV. */
    @Test fun seriesPage() { for (lang in listOf("en", "ta", "zh")) for (where in listOf("phone", "wide", "tv")) runComposeUiTest {
        if (lang != "en" && where == "tv") return@runComposeUiTest
        runBlocking { Lang.use(lang) }; when (where) { "phone" -> { area = 390.dp to 1000.dp; phone = true }; "wide" -> area = 1280.dp to 800.dp; else -> area = 960.dp to 540.dp }
        look("series-$where-$lang", 0, { s, nav ->
            runBlocking { Lang.use(lang) }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("{1} of {2} watched", 2, 10)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Watch part {1}", 3)).assertExists(); onNodeWithText(tr("Part {1}", 1)).assertExists()
            onNodeWithText(counted(10, "film") + "  ·  2001–2023").assertExists()
            onNodeWithText(tr("Add all to My list")).performClick(); waitForIdle()
            assertEquals(10, s.saved.library.size); onNodeWithText(tr("All in My list")).assertExists()
            onNodeWithText(tr("All in My list")).performClick(); waitForIdle(); assertEquals(tr("Take them all out of My list?"), nav.sheet?.title); nav.sheet = null
            onNodeWithText(tr("Watch part {1}", 3)).performClick(); waitForIdle()
            assertEquals("movie/51492", (nav.stack.last() as Screen.DetailsOf).title.url)
        }) { s, nav -> val sc = remember {
                s.setKeys { it.copy(tmdb = "k") }
                // The first two seen: one as itself, one as a source's film of its name and year.
                s.setFilmWatched(Title("The Fast and the Furious", "movie/51490", TMDB, type = "Movie", year = 2001), "m0", true)
                s.setFilmWatched(Title("2 Fast 2 Furious", "2f", "P/S", type = "Movie", year = 2003), "m1", true)
                Screen.SeriesOf(FilmSeries("collection/9485", "The Fast and the Furious Collection")) }
            CompositionLocalProvider(LocalWide provides (where != "phone")) { SeriesScreen(sc, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** Searched for, a series comes first: "fast and furious" its collection (not one that only has "fast" in its name), "marvel" the Marvel Cinematic Universe. */
    @Test fun seriesSearched() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 500.dp; phone = true
        look("series-search-$lang", 0, { _, _ ->
            runBlocking { Lang.use(lang) }
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Marvel Cinematic Universe").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("The Fast and the Furious Collection").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithText(tr("Film series")).assertCountEquals(2); onNodeWithText("Fast Getaway Collection").assertDoesNotExist()
            onNodeWithText(counted(10, "film") + "  ·  2001–2023").assertExists()
        }) { s, nav -> remember { s.setKeys { it.copy(tmdb = "k") } }; Column { SeriesFound("fast and furious", 20.dp, nav); SeriesFound("marvel movies", 20.dp, nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun completedShelf() {
        for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 900.dp; phone = true } else area = 1280.dp to 800.dp
            look("completed-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }; nav.shelf = DONE_SHELF; waitForIdle()
                onNodeWithText(tr("Nothing finished yet")).assertExists()
                val films = listOf("Dune: Part Two", "Parasite").map { Title(it, it.lowercase(), "P/S", type = "Movie") }
                for (f in films) s.setFilmWatched(f, "m-" + f.url, true)
                val show = Title("Frieren", "f", "P/S", type = "Anime"); val eps = (1..3).map { Episode("E$it", 1, it, "f$it", null, null, null) }
                s.setCompleted(show, Details(show, null, null, emptyList(), 24, null, eps, emptyList(), status = "Ongoing"), true); waitForIdle()
                onNodeWithText(tr("{1} finished", counted(3, "title"))).assertExists(); onNodeWithText(tr("Up to date")).assertExists()
                onAllNodes(hasText(tr("Shows")) and hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onNodeWithText(tr("{1} finished", counted(1, "title"))).assertExists()
                onAllNodesWithText(tr("All")).onLast().performClick(); waitForIdle()
                onNodeWithText(DoneSort.Newest.label).performClick(); waitForIdle(); assertEquals(DoneSort.Newest.ordinal, nav.sheet?.chosen); nav.sheet!!.actions[DoneSort.Name.ordinal].second(); nav.sheet = null; waitForIdle()
                assertEquals(DoneSort.Name, s.prefs.orders.done); onNodeWithText(DoneSort.Name.label).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { LibraryScreen(nav) } }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * Bookmarks (Lims, Discord): a title's on its page above its episodes, each opening at its place, held for its note; every title's in
     * the Library's Bookmarks, its chip there only once there are any. A phone and a wide screen, in English, Tamil and Chinese.
     */
    @Test fun bookmarksShown() {
        for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) {
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 900.dp; phone = true } else area = 1280.dp to 800.dp
                look("bookmarks-library-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
                    runBlocking { Lang.use(lang) }; waitForIdle()
                    // Every kind's together: One Home for everything (a kind's Library has its own alone: libraryOfAKind).
                    runOnIdle { s.setPrefs { it.copy(categories = false) } }; waitForIdle()
                    assertTrue(onAllNodesWithText(tr("Bookmarks")).fetchSemanticsNodes().isEmpty(), "no chip while there are none")
                    val novel = Title("The Ninth Sword", "n", "P/S", type = NovelParts.KIND)
                    s.toggleBookmark(Bookmark(t, "2", "Pirate Hunter", 1, 2, ms = 1_122_000))
                    s.toggleBookmark(Bookmark(t, "3", "Morgan", 1, 3, ms = 302_000))
                    s.toggleBookmark(Bookmark(novel, "c118", "Chapter 118", null, 118, page = 12, within = .34f, words = "\"We leave tonight,\" Wen said, folding the map so the sect's seal faced inward."))
                    s.noteBookmark(s.bookmarks(t).last().first, "the confession")
                    // A manga page's, with its picture: the part of the page that was on screen (Lims, Discord).
                    val manga = Title("Estate Developer", "m", "P/S", type = MangaParts.KIND)
                    val mark = Bookmark(manga, "c86", "Episode 86 (ch. 86)", null, 86, page = 6, within = .5f)
                    (s.platform as Fake).hosts = true; s.toggleBookmark(mark)
                    runBlocking { assertTrue(BookmarkPictures.ofPage(s.platform, s.bookmarkKeyOf(mark), mangaPage(), .5f)) }
                    waitForIdle(); onNodeWithText(tr("Bookmarks")).performClick(); waitForIdle()
                    onNodeWithText(counted(4, "bookmark") + "  ·  " + counted(3, "title")).assertExists()
                    onNodeWithText(tr("Chapter {1}", 86) + "  ·  " + tr("Page {1}", 7), useUnmergedTree = true).assertExists()
                    onNodeWithText("S1 E2  ·  18:42").assertExists(); onNodeWithText("the confession").assertExists()
                    onNodeWithText("S1 E3  ·  5:02").performClick(); waitForIdle()
                    val p = nav.stack.last() as Screen.Play; assertEquals(302_000, p.startMs); assertEquals("3", p.opening)
                }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { LibraryScreen(nav) } }
            }
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 900.dp; phone = true } else area = 1280.dp to 800.dp
                look("bookmarks-title-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
                    runBlocking { Lang.use(lang) }
                    s.toggleBookmark(Bookmark(t, "2", "Pirate Hunter", 1, 2, ms = 1_122_000)); s.noteBookmark(s.bookmarks(t).single().first, "the confession"); waitForIdle()
                    onNodeWithText(tr("Bookmarks")).assertExists(); onNodeWithText("the confession").assertExists()
                    onNodeWithText("S1 E2  ·  18:42").performTouchInput { longClick() }; waitForIdle()
                    assertEquals(listOf(tr("Open"), tr("Edit note"), tr("Remove bookmark")), nav.sheet!!.actions.map { it.first })
                    nav.sheet!!.actions[2].second(); nav.sheet = null; waitForIdle()
                    assertTrue(s.bookmarks(t).isEmpty()); assertTrue(onAllNodesWithText("the confession").fetchSemanticsNodes().isEmpty())
                    s.toggleBookmark(Bookmark(t, "2", "Pirate Hunter", 1, 2, ms = 1_122_000)); s.noteBookmark(s.bookmarks(t).single().first, "the confession"); waitForIdle()
                }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** A manga page for a bookmark's picture: panels on white, a long one. */
    private fun mangaPage(): String {
        val sf = org.jetbrains.skia.Surface.makeRasterN32Premul(600, 1800); val c = sf.canvas
        c.clear(0xFFFAFAFA.toInt())
        val ink = org.jetbrains.skia.Paint().apply { color = 0xFF222222.toInt(); mode = org.jetbrains.skia.PaintMode.STROKE; strokeWidth = 6f }
        for ((i, top) in listOf(40f, 640f, 1240f).withIndex()) {
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(30f, top, 540f, 520f), org.jetbrains.skia.Paint().apply { color = listOf(0xFFF3D9C4, 0xFFBCD3E6, 0xFFE6C6D9)[i].toInt() })
            c.drawCircle(300f, top + 230f, 110f, org.jetbrains.skia.Paint().apply { color = listOf(0xFFE0A080, 0xFF6A9AD0, 0xFFB06090)[i].toInt() })
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(30f, top, 540f, 520f), ink)
        }
        val f = File.createTempFile("page", ".png").apply { deleteOnExit() }
        f.writeBytes(sf.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes); return f.path
    }
    /** The player's bookmark key, on a phone and a computer: kept a couple of seconds back, lit, its line on the timeline; pressed again, taken away. */
    @Test fun playerBookmark() {
        for (where in listOf("phone", "desk")) runComposeUiTest {
            mainClock.autoAdvance = true
            val still = Still(600_000); next = still
            if (where == "phone") { area = 844.dp to 390.dp; phone = true; touch = true } else area = 1280.dp to 720.dp
            look("player-bookmark-$where", 600_000, { s, _ ->
                if (where == "desk") wake() else { waitUntil(timeoutMillis = 8000) { still.showing }; Thread.sleep(300); waitForIdle(); onRoot().performTouchInput { click(center + androidx.compose.ui.geometry.Offset(120f, 0f)) } }
                waitUntil(timeoutMillis = 4000) { onAllNodesWithContentDescription(tr("Bookmark")).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription(tr("Bookmark")).performClick(); waitForIdle()
                val b = s.bookmarks(t).single().second; assertEquals("2", b.data); assertTrue(b.ms in 595_000..600_000, b.ms.toString())
                onNodeWithContentDescription(tr("Remove bookmark")).performClick(); waitForIdle(); assertTrue(s.bookmarks(t).isEmpty())
                onNodeWithContentDescription(tr("Bookmark")).performClick(); waitForIdle(); onNodeWithContentDescription(tr("Remove bookmark")).assertExists()
                if (where == "desk") { onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .5f, height - 150f)) }; Thread.sleep(200); waitForIdle() }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
    }
    /**
     * My list's order (Last saved, First saved, Title, Year) and its Export or import, as anandver asked on Discord: the order chip
     * puts the posters in it, Export or import offers text, a spreadsheet and a list to import; a collection has it on its strip.
     * A phone and a wide screen, in English, Tamil and Chinese.
     */
    @Test fun libraryOrderAndExport() {
        for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 900.dp; phone = true } else area = 1280.dp to 800.dp
            look("library-order-$lang${if (wide) "-wide" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }
                val films = listOf("Alpha" to 2001, "Beta" to 2020, "Gamma" to 2010).map { (n, y) -> Title(n, "movie/$y", TMDB, type = "Movie", year = y) }
                for (f in films) s.toggleSaved(f)
                s.showMyGrid(MY_PLAN, true); s.setPrefs { it.copy(categories = false) }; nav.shelf = null; waitForIdle()
                fun place(n: String) = onAllNodesWithText(n)[0].fetchSemanticsNode().boundsInRoot.let { it.top * 100000 + it.left }
                // Last saved: the newest first.
                assertTrue(place("Gamma") < place("Beta") && place("Beta") < place("Alpha"))
                // Under ···: Order, Select (c6296af5), then Export or import. A phone's order is beside Planner | All titles, and its ··· has a new collection.
                onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                assertEquals(tr("My list"), nav.sheet!!.title)
                assertEquals(if (wide) listOf(tr("Order"), tr("Select"), tr("Export or import")) else listOf(tr("Select"), tr("New collection"), tr("Export or import")), nav.sheet!!.actions.map { it.first })
                if (wide) nav.sheet!!.actions[0].second() else { nav.sheet = null; waitForIdle(); onNode(hasText(LibrarySort.Saved.label) or hasContentDescription(LibrarySort.Saved.label)).performClick() }; waitForIdle()
                assertEquals(listOf(LibrarySort.Saved, LibrarySort.First, LibrarySort.Name, LibrarySort.Year).map { it.label }, nav.sheet!!.actions.map { it.first })
                nav.sheet!!.actions[3].second(); nav.sheet = null; waitForIdle()
                assertEquals(LibrarySort.Year, s.prefs.librarySort)
                assertTrue(place("Beta") < place("Gamma") && place("Gamma") < place("Alpha"))
                onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                nav.sheet!!.actions.last().second(); waitForIdle()
                assertEquals(tr("My list"), nav.sheet!!.title)
                assertTrue(nav.sheet!!.actions.map { it.first }.containsAll(listOf(tr("Save as a text file"), tr("Save as a spreadsheet (CSV)"), tr("Import a list"))))
                nav.sheet = null
                val id = s.newCollection("Weekend"); nav.shelf = id; waitForIdle()
                if (wide) onNodeWithText(tr("Export or import")).assertExists() else {
                    onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                    assertEquals(listOf(tr("Fill it"), tr("Goal"), tr("Rename"), tr("Export or import"), tr("Hide from All"), tr("New collection"), tr("Delete")), nav.sheet!!.actions.map { it.first }); nav.sheet = null
                }
                nav.shelf = null; waitForIdle()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { LibraryScreen(nav) } }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * A collection's strip beside a page of room shows each of its buttons' words whole, as a tester's TV showed Hide from All as ".."
     * (and Delete out of sight): they go on a line under the name, and on to another where they don't fit. Hide from All has a closed
     * eye, Show in All an open one. A TV and a computer, in English, Tamil and Chinese.
     */
    @Test fun collectionStripWhole() {
        for (lang in listOf("en", "ta", "zh")) for (tv in listOf(true, false)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp
            look("collection-strip-$lang${if (tv) "-tv" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }
                val alpha = Title("Alpha", "movie/1", TMDB, type = "Movie", year = 2001); s.toggleSaved(alpha)
                val id = s.newCollection("Weekend", alpha); nav.shelf = id; waitForIdle()
                fun whole(word: String) {
                    val node = onNodeWithText(word).assertExists().fetchSemanticsNode()
                    val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layout)
                    val l = layout[0]; assertTrue(!l.isLineEllipsized(0) && l.size.width + 1 >= l.multiParagraph.intrinsics.maxIntrinsicWidth, "$word cut short ($lang): ${l.size.width} of ${l.multiParagraph.intrinsics.maxIntrinsicWidth}")
                    assertTrue(node.boundsInRoot.right <= area.first.value * density.density + 1, "$word off the page ($lang)")
                }
                for (w in listOf(tr("Fill it"), tr("Goal"), tr("Rename"), tr("Export or import"), tr("Hide from All"), tr("Delete"))) whole(w)
                onNodeWithText(tr("Hide from All")).performClick(); waitForIdle()
                assertTrue(s.saved.collections.first { it.id == id }.hidden); whole(tr("Show in All"))
                onNodeWithText(tr("Show in All")).performClick(); waitForIdle()
                assertFalse(s.saved.collections.first { it.id == id }.hidden)
            }) { _, nav -> LibraryScreen(nav) }
        }
        runBlocking { Lang.use("en") }
    }
    /** The title page as drawn: its kinds as pills, what can be done with it by name, and Oldest / Newest first as two halves of one switch (a phone's: one round button). */
    @Test fun titleModern() {
        runComposeUiTest { area = 1280.dp to 800.dp
            look("title-modern-wide", 0, { _, _ ->
                waitForIdle()
                onNodeWithText(tr("Watch party")).assertExists()
                onNodeWithText(tr("Newest first")).performClick(); waitForIdle()
                onNodeWithText(tr("Oldest first")).assertExists()
            }) { s, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides true) { DetailsScreen(sc, nav) } }
        }
        for (lang in listOf("ta", "zh")) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = 390.dp to 1100.dp; phone = true
            look("title-modern-phone-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithContentDescription(tr("Oldest first")).assertExists() }) { s, nav ->
                val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides false) { DetailsScreen(sc, nav) } }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * A phone's title page: what can be done with it on one even line, the four most used by name and More, which has the rest in words;
     * Subbed and Dubbed a sliding pill under the count, the order a round button. How far one is runs along Resume.
     */
    @Test fun titlePhoneActions() {
        val dubs = many(12).let { d -> d.copy(tags = listOf("Action", "Comedy"), ids = mapOf("web" to "https://site.example/one-piece"), episodes = d.episodes.map { it.copy(dub = "Subbed") } + d.episodes.map { it.copy(data = it.data + "d", dub = "Dubbed") }) }
        for (lang in listOf("en", "ta", "zh", "ar")) for (more in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = 390.dp to 844.dp; phone = true; touch = true
            look("title-actions-$lang${if (more) "-more" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }; someFriends(s); s.watched(t, dubs.episodes[3], 600_000, 1_440_000); waitForIdle()
                val names = listOf(tr("My list"), tr("Download"), tr("More")); val at = names.map { onNodeWithText(it).assertExists().getBoundsInRoot() }
                assertTrue(at.all { it.top == at[0].top }, "one line ($lang): $at")
                for (n in listOf("Search every source", "Open the site")) onNodeWithText(tr(n)).assertDoesNotExist()
                onNodeWithText(said("Dubbed")).performClick(); waitForIdle(); onNodeWithText(said("Subbed")).assertExists()
                onNodeWithContentDescription(tr("Oldest first")).performClick(); waitForIdle(); onNodeWithContentDescription(tr("Newest first")).performClick(); waitForIdle(); onNodeWithContentDescription(tr("Oldest first")).assertExists()
                s.notice = null
                if (more) { onNodeWithText(tr("More")).performClick(); waitForIdle(); for (n in listOf("Search every source", "Open the site")) onNodeWithText(tr(n)).assertExists() }
                waitForIdle()
            }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = dubs } }; CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) { DetailsScreen(sc, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * The same line beside Play on a computer and a TV: the four most used by name, and More, which opens a small menu at it on a
     * computer (the arrows, Enter and Escape too), the panel on a TV, the remote back on More once that is closed.
     */
    @Test fun titleWideActions() {
        val show = many(12).let { d -> d.copy(tags = listOf("Action", "Comedy"), ids = mapOf("web" to "https://site.example/one-piece")) }
        for (tv in listOf(false, true)) for (lang in listOf("en", "ta", "zh", "ar")) for (more in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = if (tv) 960.dp to 540.dp else 1280.dp to 800.dp; phone = !tv
            val rest = listOf("Mark as completed", "Share", "Send to a friend", "Search every source", "Open the site")
            look("title-wide-$lang${if (tv) "-tv" else ""}${if (more) "-more" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }; someFriends(s); s.watched(t, show.episodes[3], 600_000, 1_440_000); waitForIdle(); mainClock.advanceTimeBy(400); waitForIdle()
                val at = listOf("My list", "Trailer", "Download", "Watch party", "More").map { onNodeWithText(tr(it)).assertExists().getBoundsInRoot() }
                assertTrue(at.all { it.top == at[0].top }, "one line ($lang, tv $tv): $at"); assertTrue(at.all { it.left >= 0.dp && it.right <= area.first }, "$at")
                val play = onNode(hasText(tr("Resume"), substring = true) and hasClickAction()).getBoundsInRoot()
                if (lang == "en" || lang == "zh") assertTrue(at[0].top < play.bottom, "beside Play ($lang, tv $tv): $play $at")
                for (n in rest) onNodeWithText(tr(n)).assertDoesNotExist()
                if (more) {
                    onNodeWithText(tr("More")).performClick(); waitForIdle()
                    for (n in rest) onNodeWithText(tr(n)).assertExists()
                    if (tv) {
                        assertEquals(5, nav.sheet!!.actions.size); nav.sheet = null; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                        onNode(isFocused()).assert(hasText(tr("More"))); onNodeWithText(tr("More")).performClick(); waitForIdle()
                    } else {
                        assertNull(nav.sheet)
                        onNodeWithTag("more-menu").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; waitForIdle(); onNodeWithTag("more-menu").assertDoesNotExist()
                        onNodeWithText(tr("More")).performClick(); waitForIdle(); onNodeWithTag("more-menu").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle()
                        onNodeWithTag("more-menu").assertDoesNotExist(); assertEquals(tr("Mark as completed?"), nav.sheet?.title); nav.sheet = null; waitForIdle()
                        // Its picture: a window of its own, not in the page's.
                        onNodeWithText(tr("More")).performClick(); waitForIdle()
                        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "title-wide-$lang-menu.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onNodeWithTag("more-menu").captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                        onNodeWithTag("more-menu").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; waitForIdle()
                    }
                }
                s.notice = null; waitForIdle()
            }) { s, nav ->
                remember { s.trailerLooks[t.key] = CompletableDeferred(TrailerFound("imdb:vi1", null, null)) }
                val sc = remember { Screen.DetailsOf(t).also { it.details = show } }; CompositionLocalProvider(LocalWide provides true) { Box(Modifier.fillMaxSize()) { DetailsScreen(sc, nav); nav.sheet?.let { SheetPanel(it, nav, Modifier) } } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** Send to a friend: every friend's face side by side, what is done together beneath with pictures of its own; a face pressed closes it. A phone, and a TV with its remote on the first face. */
    @Test fun sendToFriendFaces() {
        for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            runBlocking { Lang.use(lang) }; if (wide) area = 960.dp to 540.dp else { area = 390.dp to 844.dp; phone = true; touch = true }
            look("send-friend-$lang${if (wide) "-tv" else ""}", 0, { s, nav ->
                runBlocking { Lang.use(lang) }; s.friends.change { FriendBook(FriendMe("sam.k"), listOf("jeck", "Mukesh", "Sakura", "Xi", "A very long name indeed", "Dan").mapIndexed { i, n -> Contact("k$i", Bond.Friend, n.lowercase().take(5), n, 20 + i * 3) }) }
                sendToFriend(s, nav, t); waitForIdle(); mainClock.advanceTimeBy(400); waitForIdle()
                for (n in listOf("jeck", "Mukesh", "Sakura", "Xi", "Dan", tr("Plan a watch party"), tr("Watch it along with a friend"))) onNodeWithText(n).assertExists()
                onNodeWithText(tr("Watch it along with a friend")).performClick(); waitForIdle()
                assertEquals(6, nav.sheet!!.actions.size); assertEquals(6, nav.sheet!!.faces!!.size); onNodeWithText("Sakura").performClick(); waitForIdle(); assertNull(nav.sheet)
                sendToFriend(s, nav, t); waitForIdle(); mainClock.advanceTimeBy(400); waitForIdle()
            }) { _, nav -> Box(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalWide provides wide) { nav.sheet?.let { SheetPanel(it, nav, Modifier) } } } }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * Home as Spotlight (Settings › Appearance › Home style): the title in focus fills the top, its buttons there; the rows under it,
     * Down bringing the next into the very place of the one before; Back to the first. A television in English, a computer in English,
     * Tamil and Chinese.
     */
    @Test fun spotlightHome() {
        val films = listOf("Annihilation", "Contact", "Ex Machina", "Gravity", "Moon", "Sunshine").mapIndexed { i, n -> Title(n, "movie/${i + 1}", TMDB, null, type = "Movie", year = 2010 + i) }
        val seen = Title("Interstellar", "movie/157336", TMDB, null, type = "Movie", year = 2014)
        val picks = Picks(films.mapIndexed { i, f -> Suggestion(f, 1.0 - i * .1, listOf("Arrival")) }, listOf("Interstellar" to films.reversed().map { Suggestion(it, .5, listOf("Interstellar")) }),
            films.associate { it.key to 1.0 - films.indexOf(it) * .1 }, listOf("Sci-Fi" to .6, "Drama" to .4)) { it.key == seen.key }
        for ((where, lang) in listOf("tv" to "en", "wide" to "en", "wide" to "ta", "wide" to "zh")) runComposeUiTest {
            var moves: androidx.compose.ui.focus.FocusManager? = null
            runBlocking { Lang.use(lang) }
            area = if (where == "tv") 960.dp to 540.dp else 1280.dp to 800.dp
            try {
                look("spotlight-$where-$lang", 0, { s, _ ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle { s.setPrefs { it.copy(homeStyle = HomeStyle.Spotlight) }; s.watched(t, eps[1], 600_000, 1_400_000); s.forYou.fix(picks) }
                    repeat(6) { Thread.sleep(80); waitForIdle() }
                    // The first row's first card's title at the top, with its buttons.
                    assertTrue(onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty(), "One Piece at the top")
                    onNodeWithText(tr("Resume")).assertExists(); onNodeWithText(tr("Details")).assertExists()
                    val keep = tr("Keep watching"); val forYou = tr("For you")
                    // Where a row's name is on the screen (one gone up out of sight is above it).
                    fun top(name: String) = onAllNodesWithText(name).fetchSemanticsNodes().map { it.boundsInRoot.top }.filter { it >= 0f }.minOrNull() ?: -1f
                    // Once it has settled.
                    var last = -2f; waitUntil(timeoutMillis = 8000) { val y = top(keep); (y > 0f && y == last).also { last = y; Thread.sleep(150); waitForIdle() } }
                    val slot = top(keep)
                    if (where == "tv") {
                        // As the app's arrows do (Platform.onArrow).
                        fun press(d: androidx.compose.ui.focus.FocusDirection) { runOnIdle { moves!!.moveFocus(d) }; repeat(4) { Thread.sleep(120); waitForIdle() } }
                        waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; waitForIdle()
                        press(androidx.compose.ui.focus.FocusDirection.Down)
                        assertEquals(slot, top(keep), 2f, "Keep watching stays in its place")
                        press(androidx.compose.ui.focus.FocusDirection.Down)
                        // For you has come up into Keep watching's place, and the title in focus fills the top.
                        assertEquals(slot, top(forYou), 2f, "For you in the place Keep watching was")
                        repeat(4) { Thread.sleep(150); waitForIdle() }
                        assertTrue(onAllNodesWithText("Annihilation").fetchSemanticsNodes().isNotEmpty(), "The card in focus at the top")
                        // Back: to the first row and the top's buttons.
                        runOnIdle { (s.platform as Fake).backs.last()() }; repeat(10) { Thread.sleep(120); waitForIdle() }
                        assertEquals(slot, top(keep), 2f, "Back to Keep watching")
                        // The last shot: For you in the slot.
                        press(androidx.compose.ui.focus.FocusDirection.Down); press(androidx.compose.ui.focus.FocusDirection.Down); repeat(4) { Thread.sleep(150); waitForIdle() }
                    }
                }) { _, nav -> moves = androidx.compose.ui.platform.LocalFocusManager.current; CompositionLocalProvider(LocalWide provides true) { HomeScreen(nav) } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** For you's on Home (For you, each saying which title it is like; Because you watched), a held one's Not interested, and a title page's More like this in the profile's order: a television, and a phone in Tamil and Chinese. */
    @Test fun forYou() {
        val films = listOf("Annihilation", "Contact", "Ex Machina", "Gravity", "Moon", "Sunshine").mapIndexed { i, n -> Title(n, "movie/${i + 1}", TMDB, null, type = "Movie", year = 2010 + i) }
        val seen = Title("Interstellar", "movie/157336", TMDB, null, type = "Movie", year = 2014)
        val picks = Picks(films.mapIndexed { i, f -> Suggestion(f, 1.0 - i * .1, listOf("Arrival")) }, listOf("Interstellar" to films.reversed().map { Suggestion(it, .5, listOf("Interstellar")) }),
            films.associate { it.key to 1.0 - films.indexOf(it) * .1 }, listOf("Sci-Fi" to .6, "Drama" to .4)) { it.key == seen.key }
        for ((where, lang) in listOf("tv" to "en", "phone" to "ta", "phone" to "zh")) {
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (where == "phone") { area = 390.dp to 1400.dp; phone = true }
                try {
                    look("for-you-home-$where-$lang", 0, { s, _ ->
                        runBlocking { Lang.use(lang) }; mainClock.autoAdvance = false; runOnIdle { s.forYou.fix(picks) }
                        repeat(4) { mainClock.advanceTimeBy(500); Thread.sleep(30); waitForIdle() }
                        assertTrue(onAllNodesWithText(tr("For you")).fetchSemanticsNodes().isNotEmpty(), "For you")
                        assertTrue(onAllNodesWithText(tr("Like {1}", "Arrival")).fetchSemanticsNodes().isNotEmpty(), "Like Arrival")
                        assertTrue(onAllNodesWithText(tr("Because you watched {1}", "Interstellar")).fetchSemanticsNodes().isNotEmpty(), "Because you watched")
                    }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { HomeScreen(nav) } }
                } finally { runBlocking { Lang.use("en") } }
            }
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (where == "phone") { area = 390.dp to 800.dp; phone = true }
                val l = Lifter()
                try {
                    look("for-you-hold-$where-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; l.now = Lift(films[0], androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any()); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                        onNodeWithText(tr("Not interested")).performClick(); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                        assertEquals(false, s.taste(films[0])?.like); assertEquals(tr("For you won't suggest it again"), s.notice) }) { _, n ->
                        CompositionLocalProvider(LocalWide provides (where != "phone")) { Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } }
                    }
                } finally { runBlocking { Lang.use("en") } }
            }
        }
        // More like this: the best first, marked For you; the one seen at the end, ticked.
        runComposeUiTest { area = 390.dp to 1600.dp; phone = true
            val related = listOf(seen, films[3], films[1])
            look("for-you-title-page", 0, { s, _ -> runOnIdle { s.forYou.fix(picks) }; waitForIdle()
                assertTrue(onAllNodesWithText(tr("For you")).fetchSemanticsNodes().size >= 2, "marked For you")
                val x = { n: String -> onAllNodesWithText(n).onFirst().fetchSemanticsNode().boundsInRoot.left }
                assertTrue(x("Contact") < x("Gravity") && x("Gravity") < x("Interstellar"), "the best first, the one seen last")
            }) { _, nav -> val sc = remember { Screen.DetailsOf(films[0]).also { it.details = Details(films[0], "A plot.", null, listOf("Sci-Fi"), 115, "m", emptyList(), related) } }; CompositionLocalProvider(LocalWide provides false) { ExploredScreen(sc, nav) } }
        }
    }
    /** Held: a Keep watching card (its picture with how far, Resume the big button, its page, taking it out in red) and a poster
     *  (its page the big button, what else as round marks with their names), on a phone in Tamil and Chinese and on a computer. */
    @Test fun holdMenus() {
        val show = Title("Dexter: Resurrection", "dx", "Kisskh/Kisskh Asia", null, null, "TvSeries", 2025)
        val p = Progress(show, "e1", null, 20 * 60_000L, 51 * 60_000L, 1, season = 1, number = 1)
        // A phone on its side: wide, and low; its last button scrolled to.
        runComposeUiTest { area = 800.dp to 380.dp
            look("hold-watching-low", 0, { s, n -> n.watchSheet(s, p, null, true); waitForIdle()
                onNodeWithText(tr("Remove from Keep watching")).performScrollTo().assertIsDisplayed() }) { _, n ->
                CompositionLocalProvider(LocalWide provides true) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } } }
        }
        for ((lang, wide) in listOf("en" to true, "ta" to false, "zh" to false)) {
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
                look("hold-watching-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; n.watchSheet(s, p, null, true); waitForIdle()
                    onNodeWithText(tr("Resume {1}", "S1 E1")).assertExists(); onNodeWithText(tr("Episodes and details")).assertExists()
                    onNodeWithText(tr("Remove from Keep watching")).assertExists(); onNodeWithText(tr("{1} min left", 31), substring = true).assertExists() }) { _, n ->
                    CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } }
                }
            }
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
                val l = Lifter()
                look("hold-poster-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; l.now = Lift(show, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any()); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                    onNodeWithText(tr("Episodes and details")).assertExists(); onNodeWithText(tr("My list")).assertExists(); onNodeWithText(tr("Save to")).assertExists() }) { _, n ->
                    CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } }
                }
            }
        }
        // Held up with a remote's OK: the key's repeat and letting go of it press nothing; a press after it does.
        runComposeUiTest {
            val l = Lifter(); var opened = 0
            look("hold-poster-remote", 0, { _, n -> n.okAt = kotlin.time.TimeSource.Monotonic.markNow()
                l.now = Lift(show, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), { opened++ }, true, androidx.compose.ui.focus.FocusRequester(), Any()); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                val ok = androidx.compose.ui.input.key.Key.DirectionCenter
                onNode(isFocused()).performKeyInput { keyDown(ok); keyUp(ok) }; n.okAt = null; waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                assertEquals(0, opened, "letting go of the OK that held it presses nothing")
                onNode(isFocused()).performKeyInput { pressKey(ok) }; waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                assertEquals(1, opened, "a press of its own opens its page") }) { _, n -> Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } }
        }
        runBlocking { Lang.use("en") }
    }
    /** Held on a tracker's shelf in Library: where it is there, under its page; pressed, the lists it can go to and off it. On a phone in a long language and a short one, and with a remote. */
    @Test fun trackedHold() {
        val x = Listed(Title("Shameless", "tv/1416", TMDB, null, null, "TvSeries", 2011), OnList.Planning, ref = "shows:1")
        for (lang in listOf("en", "ta", "zh")) {
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
                val l = Lifter()
                look("tracked-hold-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; l.now = Lift(x.title, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any(), Tracker.Simkl to x); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                    onNodeWithText(tr("{1} on {2}", tr("Plan to watch"), "Simkl")).assertIsDisplayed() }) { _, n ->
                    CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } }
                }
            }
            runComposeUiTest {
                runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
                look("tracked-sheet-$lang", 0, { s, n -> runBlocking { Lang.use(lang) }; n.trackedSheet(s, Tracker.Simkl, x); waitForIdle()
                    for (to in listOf("Watching", "On hold", "Completed", "Dropped")) onNodeWithText(tr("Move to {1}", tr(to))).assertExists()
                    onNodeWithText(tr("Move to {1}", tr("Plan to watch"))).assertDoesNotExist()
                    onNodeWithText(tr("Remove from {1}", "Simkl")).assertExists(); onNodeWithText(tr("In {1} on {2}", tr("Plan to watch"), "Simkl")).assertExists() }) { _, n ->
                    CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } }
                }
            }
        }
        runBlocking { Lang.use("en") }
        // With a remote: it takes the focus, and OK opens the lists.
        runComposeUiTest {
            val l = Lifter(); var nav: Nav? = null
            look("tracked-hold-remote", 0, { _, n -> nav = n
                l.now = Lift(x.title, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any(), Tracker.Simkl to x); waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                onNodeWithText(tr("{1} on {2}", tr("Plan to watch"), "Simkl")).requestFocus(); waitForIdle()
                onNodeWithText(tr("{1} on {2}", tr("Plan to watch"), "Simkl")).assertIsFocused()
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; waitForIdle(); mainClock.advanceTimeBy(1500); waitForIdle()
                assertEquals(x.title.name, nav?.sheet?.title) }) { _, n -> Box(Modifier.fillMaxSize()) { LiftLayer(l, n) } }
        }
    }
    /** Settings, Title page, on a phone in a long language and a short one. */
    @Test fun titlePageSettings() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("title-page-settings-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            fun there(text: String) { onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(text)); waitForIdle(); onNodeWithText(text).assertExists() }
            there(tr("Episode layout")); there(tr("Season posters")); there(tr("Trailer in the picture")); there(tr("Wait before it starts"))
            // Issue 37: the trailer's language (no sound language set: it says where to choose one) and its clips.
            there(tr("Trailer's language")); there(tr("Choose a sound language under Player first")); there(tr("A dubbed clip where there's no trailer")) }) { _, n -> CompositionLocalProvider(LocalWide provides false) { SettingPage(Part.TitlePage, n) } }
    }; runBlocking { Lang.use("en") } }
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
    /** The player's Quality (Sub or Dub, Auto, each quality with where it is from) and Sources (each source, its streams under the one playing), in a long language and in Chinese. */
    @Test fun playerSourcesAndQuality() {
        fun st(name: String, q: Int, from: String) = Stream(name, name, q, "VIDEO", emptyMap(), false, from = from)
        val links = listOf(st("Kwik · Sub", 1080, "Kwik"), st("Kwik · Sub 720", 720, "Kwik"), st("MegaCloud", 2160, "MegaCloud"), st("VidStream", 1080, "VidStream"), st("Server 1", 720, "Server 1"))
        val where = mapOf("Kwik · Sub" to "AnimePahe", "Kwik · Sub 720" to "AnimePahe", "MegaCloud" to "HiAnime", "VidStream" to "HiAnime", "Server 1" to "Kisskh")
        val eps = listOf(Episode("One", 1, 1, "s1", null, null, "Subbed"), Episode("One", 1, 1, "d1", null, null, "Dubbed"))
        val play = Screen.Play(t, eps.take(1), 0, 0)
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        for (lang in listOf("en", "ta", "zh")) for (tab in listOf(Panel.Quality, Panel.Sources)) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            look("player-${tab.name.lowercase()}-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
                if (tab == Panel.Quality) { onNodeWithText(tr("Auto")).assertExists(); onNodeWithText("4K").assertExists(); onNodeWithText(tr("Dub")).assertExists() }
                else { onNodeWithText("HiAnime").assertExists(); onAllNodesWithText(tr("Playing now")).onFirst().assertExists(); onNodeWithText("Sub 720").assertExists() }
            }) { _, _ ->
                Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(tab, {}, play, Still(0), false, true, Streams(links, emptyList()), 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(420.dp),
                        sourceOf = { where.getValue(it.url) }, failed = setOf(4), dubs = eps) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** Sources while its sources are still asked: said while nothing plays, not once it plays (a person read it as the video still being looked for). */
    @Test fun stillFindingQuiet() {
        fun st(name: String) = Stream(name, name, 720, "VIDEO", emptyMap(), false)
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        for (plays in listOf(false, true)) runComposeUiTest {
            look("player-still-finding-$plays", 0, { store, _ ->
                runOnIdle { store.lateAsking = tr("Still finding streams") }; waitForIdle()
                onNodeWithText("B").assertExists()
                assertEquals(!plays, onAllNodesWithText(tr("Still finding streams")).fetchSemanticsNodes().isNotEmpty(), if (plays) "Said while it plays" else "Not said while nothing plays")
            }) { _, _ ->
                PlayerPanel(Panel.Sources, {}, Screen.Play(t, eps, 0, 0), Still(0, loads = plays), false, false, Streams(listOf(st("A"), st("B")), emptyList()), 0, false, 0, null, false, act, Modifier.fillMaxHeight().width(420.dp))
            }
        }
    }
    /**
     * The player's Sources (beside the video, as a phone on its side has them) say of each stream what the list before it plays
     * says: what else its name says, its badges, its size and quality; every line of a Stremio add-on's name where names are as given.
     */
    @Test fun playerSourcesDetailed() {
        val names = listOf("Torrentio\n4k DV | HDR\nThe.Odyssey.2026.2160p.WEB-DL.DV.HDR.HEVC\n👤 120 💾 18.4 GB ⚙️ ThePirateBay\nEnglish / Italian", "Torrentio\n1080p\nThe.Odyssey.2026.1080p.BluRay.x264\n👤 66 💾 2.1 GB ⚙️ YTS")
        val links = names.map { Stream(it, it.take(20) + it.length, 0, "VIDEO", emptyMap(), false, from = "Torrentio") }
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        for (whole in listOf(false, true)) runComposeUiTest {
            area = 844.dp to 390.dp; phone = true; touch = true
            look("player-sources-detailed${if (whole) "-whole" else ""}", 0, { s, _ ->
                s.setPrefs { it.copy(wholeStreamNames = whole) }; waitForIdle()
                if (whole) onNodeWithText(names[0]).assertExists()
                else { onNodeWithText("18.4 GB").assertExists(); onNodeWithText("2.1 GB").assertExists(); onNodeWithText("4K").assertExists(); onNodeWithText("1080p").assertExists(); onAllNodesWithText("ThePirateBay", substring = true).onFirst().assertExists() }
            }) { _, _ ->
                Box(Modifier.fillMaxSize()) { PlayerPanel(Panel.Sources, {}, Screen.Play(t, eps, 0, 0), Still(0), false, false, Streams(links, emptyList()), 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(420.dp)) }
            }
        }
    }
    /** Sources by the list they come from, as Nuvio's player has them: All, each Nuvio list, any other source; a tab shows only its own. */
    @Test fun sourcesByList() = runComposeUiTest { mainClock.autoAdvance = true
        fun st(name: String, from: String) = Stream("$from  $name", "$from-$name", 1080, "VIDEO", emptyMap(), false, from = from)
        val links = listOf(st("a", "Purstream"), st("b", "Vidlink"), st("c", "Webflix"), st("d", "4KHDHub"), st("e", "Kisskh"))
        val lists = mapOf("Purstream" to "PlugX", "Vidlink" to "PlugX", "Webflix" to "Michat88 Repo", "4KHDHub" to "All-in-One-Nuvio")
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        look("player-sources-by-list", 0, { _, _ ->
            for (x in listOf("PlugX", "Michat88 Repo", "All-in-One-Nuvio", "Kisskh")) onAllNodesWithText(x).onFirst().assertExists()
            onNodeWithText("Webflix").assertExists()
            onAllNodesWithText("PlugX").onFirst().performClick(); waitForIdle()
            onNodeWithText("Purstream").assertExists(); onNodeWithText("Vidlink").assertExists(); onNodeWithText("Webflix").assertDoesNotExist()
            onNodeWithText(tr("All")).performClick(); waitForIdle(); onNodeWithText("Webflix").assertExists()
        }) { _, _ ->
            PlayerPanel(Panel.Sources, {}, Screen.Play(t, eps, 0, 0), Still(0), false, false, Streams(links, emptyList()), 0, false, 0, null, false, act, Modifier.fillMaxHeight().width(420.dp), sourceOf = { it.from!! }, listOf = { lists[it] })
        }
    }
    /** The player's panel as drawn: the tabs as one switch with their pictures (in Tamil only the chosen one named), its lines in cards with choice marks, switches, segments, colours as colours, the sources' tags and pills; a phone's sheet in Tamil and Chinese, and beside the video on a computer. */
    @Test fun playerPanelModern() {
        fun st(name: String, q: Int, from: String) = Stream(name, name, q, "VIDEO", emptyMap(), false, from = from)
        val links = listOf(st("Kwik · Sub", 1080, "Kwik"), st("Kwik · Sub 720", 720, "Kwik"), st("MegaCloud", 2160, "MegaCloud"), st("VidStream", 1080, "VidStream"), st("Server 1", 720, "Server 1"))
        val where = mapOf("Kwik · Sub" to "AnimePahe", "Kwik · Sub 720" to "AnimePahe", "MegaCloud" to "HiAnime", "VidStream" to "HiAnime", "Server 1" to "Kisskh")
        val dubs = listOf(Episode("One", 1, 1, "s1", null, null, "Subbed"), Episode("One", 1, 1, "d1", null, null, "Dubbed"))
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        for ((where2, lang) in listOf("phone" to "ta", "phone" to "zh", "wide" to "en")) for (tab in listOf(Panel.Subtitles, Panel.More, Panel.Sources, Panel.Quality)) runComposeUiTest {
            val wide = where2 == "wide"
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true }
            val play = Screen.Play(t, eps, 0, 0)
            look("player-panel-$where2-$lang-${tab.name.lowercase()}", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(sendSkips = true, edge = Edge.Outline) }; waitForIdle()
                when (tab) {
                    Panel.Subtitles -> { onNodeWithText(tr("Find online")).assertExists(); onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Timing"))); onNodeWithText(tr("Timing")).assertExists() }
                    Panel.More -> { onNodeWithText(tr("Speed")).assertExists(); if (wide) onNodeWithText(tr("Picture in picture"), substring = true).let { } }
                    Panel.Sources -> { onNodeWithText(tr("Playing now")).assertExists(); onAllNodesWithText(tr("Didn't play")).assertCountEquals(1); onNodeWithText(tr("Look in other sources")).assertExists() }
                    else -> { onNodeWithText(tr("Auto")).assertExists(); onNodeWithText(tr("Dub")).assertExists() }
                }
                // Every tab is there, by its name or, where names don't fit, by what it says to a reader.
                for (p in Panel.entries - Panel.Effects) assertTrue(onAllNodes(hasText(p.label) or hasContentDescription(p.label)).fetchSemanticsNodes().isNotEmpty(), "No tab ${p.label}")
            }) { _, _ ->
                CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(tab, {}, play, Still(0), false, true, Streams(links, emptyList()), 0, false, 0, null, false, act,
                        if (wide) Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp) else Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.62f),
                        sourceOf = { where.getValue(it.url) }, failed = setOf(4), dubs = dubs.takeIf { tab == Panel.Quality } ?: emptyList()) } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** A player that says how high its own subtitles are put. */
    private class Raised(at: Long, val still: Still = Still(at)) : Player by still { @Volatile var raise = -1; override fun look(prefs: Prefs) { raise = prefs.raise } }
    /**
     * Second subtitles: Chinese chosen in Settings, the Chinese file the source gives is read and drawn under the player's own,
     * which are raised to leave it room; on a phone and wide.
     */
    @Test fun secondSubtitlesShown() {
        val f = File.createTempFile("second", ".srt").apply { writeText("1\n00:00:20,000 --> 00:01:00,000\n你好，我们走吧\n"); deleteOnExit() }
        for (where in listOf("phone", "wide")) runComposeUiTest {
            mainClock.autoAdvance = true
            if (where == "phone") { area = 844.dp to 390.dp; phone = true; touch = true }
            givenSubs = """[{"lang":"English","url":"https://x/en.srt"},{"lang":"Chinese","url":"${f.toURI()}"}]"""
            val p = Raised(30_000); next = p
            look("player-second-subtitles-$where", 30_000, { s, _ ->
                waitUntil(timeoutMillis = 8000) { onAllNodesWithText("你好，我们走吧").fetchSemanticsNodes().isNotEmpty() }
                waitUntil(timeoutMillis = 4000) { p.raise > s.prefs.raise }
                // Not yet said, it isn't there.
                p.still.positionMs = 10_000; waitForIdle(); onNodeWithText("你好，我们走吧").assertDoesNotExist()
                p.still.positionMs = 30_000; waitForIdle(); onAllNodesWithText("你好，我们走吧").onFirst().assertExists()
            }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(subtitleToo = "Chinese") } }; if (store.ready && store.sources.isNotEmpty() && store.prefs.subtitleToo != null) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
    }
    /** The two together, the first as the app draws one (where the player would) raised over the second, which keeps to its lines: none over the other, on a phone and wide, large too. */
    @Test fun secondUnderFirst() {
        // Last, one line where there is room for two (a track inside, or a file of two-line cues): right under the first all the same, as the owner found it a line too far.
        for ((where, size, short) in listOf(Triple("phone", 100, false), Triple("phone", 160, false), Triple("wide", 100, false), Triple("wide", 100, true))) runComposeUiTest {
            if (where == "phone") { area = 844.dp to 390.dp; phone = true }
            val said = if (short) "真不敢相信你大老远跑来" else "真不敢相信你大老远跑来\n就为了见我"
            look("player-second-under-$where-$size" + if (short) "-short" else "", 0, { _, _ ->
                val one = onAllNodesWithText("I can't believe you came all this way", substring = true).onFirst().fetchSemanticsNode().boundsInRoot
                val two = onAllNodesWithText("真不敢相信你大老远跑来", substring = true).onFirst().fetchSemanticsNode().boundsInRoot
                assertTrue(one.bottom <= two.top, "$one over $two")
                val tall = onRoot().fetchSemanticsNode().boundsInRoot.height
                assertTrue(two.top - one.bottom < tall * .04f, "A gap of ${two.top - one.bottom} between $one and $two")
            }) { s, _ ->
                val p = s.prefs.copy(size = size, edge = Edge.Outline)
                val cues = listOf(Cue(0, 1, "a\nb"), Cue(1, 2, "c"))
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38))))) {
                    DrawnSubtitle("I can't believe you came all this way\njust to see me", p.raisedFor(secondRows(cues)), Modifier.matchParentSize())
                    SecondSubtitle(said, p, secondRows(cues), Modifier.matchParentSize())
                }
            }
        }
    }
    /** A player that keeps a second track inside on (mpv's): Chinese, whose line it reads. */
    private class Twin(at: Long, val still: Still = Still(at)) : Player by still {
        @Volatile var second: String? = null
        override fun canBeSecond(t: Track) = !t.on
        override fun selectSecond(id: String?) { second = id }
        override suspend fun secondLine() = if (second == "2") Cue(0, 999_999, "你好，这是里面的") else null
    }
    /** Subtitle 2 in Chinese where the video has it only inside: that track is kept on by the player, its line drawn under Subtitle 1. */
    @Test fun secondFromInside() = runComposeUiTest {
        mainClock.autoAdvance = true
        val p = Twin(30_000); next = p
        look("player-second-inside", 30_000, { _, _ ->
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("你好，这是里面的").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("2", p.second)
        }) { store, nav -> LaunchedEffect(Unit) { store.setPrefs { it.copy(subtitleToo = "Chinese") } }; if (store.ready && store.sources.isNotEmpty() && store.prefs.subtitleToo != null) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** A player whose video brings no subtitles at all. */
    private class Bare(at: Long, val still: Still = Still(at)) : Player by still { override val subtitleTracks = emptyList<Track>() }
    /**
     * Subtitles as two boxes: Subtitle 1 (English) and Subtitle 2 (Off, Translate and Find online under it). Subtitle 2's page lists
     * what the video has (its files and, where the player can, its own tracks; Subtitle 1's not to be picked again); one is taken.
     * Translate goes to the few languages at hand and all of them, found by typing; the one found is translated into.
     * On a phone in a long language and a short one, and wide.
     */
    @Test fun subtitleBoxes() {
        val zh = Subtitle("Chinese", "https://x/zh.srt"); val en = Subtitle("English", "https://x/en.srt")
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "wide" to "en")) runComposeUiTest {
            val wide = where == "wide"
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true }
            var picked: Subtitle? = null; var track: Track? = null; var into: String? = null
            var on by mutableStateOf<Subtitle?>(null)
            look("player-subtitle-boxes-$where-$lang", 0, { s, _ ->
                runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(subtitleToo = "Chinese") }; waitForIdle()
                onNodeWithText(tr("Subtitle 1")).assertExists(); onNodeWithText(tr("Subtitle 2")).assertExists()
                onNodeWithText(tr("Translate into {1}", "简体中文")).assertExists()
                // Subtitle 2's page: Off, the files, the track inside; English is Subtitle 1's.
                onNodeWithText(tr("Subtitle 2")).performClick(); waitForIdle()
                onNodeWithText(tr("This video has")).assertExists()
                onAllNodesWithText(tr("Already Subtitle 1")).assertCountEquals(2)
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("中文 Chinese")); waitForIdle()
                onNodeWithText("中文 Chinese").performClick(); waitForIdle(); assertEquals("2", track?.id)
                onNodeWithText("Chinese").performClick(); waitForIdle(); assertEquals(zh, picked)
                // Translate: the few, then all, found by typing.
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Translate Subtitle 1 into another language")))
                onNodeWithText(tr("Translate Subtitle 1 into another language")).performClick(); waitForIdle()
                onNodeWithText(tr("From {1} (Subtitle 1)", "English")).assertExists()
                onNodeWithText(tr("More languages…")).performClick(); waitForIdle()
                onNode(hasSetTextAction()).performTextInput("swa"); waitForIdle()
                onNodeWithText(tr("Swahili")).performClick(); waitForIdle()
                onNodeWithText(tr("Translate into {1}", "Kiswahili")).performClick(); waitForIdle()
                assertEquals("sw", into)
            }) { _, _ ->
                val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, seconds = listOf(en, zh), secondTracks = listOf(Track("1", "English", "en", true), Track("2", "中文 Chinese", "zh", false)),
                    second = on?.lang, secondUrl = on?.url, onSecond = { picked = it; on = it }, onSecondTrack = { track = it }, onSecondTranslate = { into = it })
                CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.Subtitles, {}, Screen.Play(t, eps, 0, 0), Still(0), false, true, Streams(emptyList(), emptyList()), 0, false, 0, null, false, act,
                        if (wide) Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp) else Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.62f)) } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * Five subtitles, none in the person's language: Off, a line saying so, and Other languages with how many, closed. Opened (by touch, and
     * with a remote's OK) they are under it, one is taken; and one that is on shows while the others are folded.
     */
    @Test fun subtitlesOfOtherLanguages() {
        val names = listOf("中文 (autogenerated)", "Polish", "Portuguese", "Thai", "German")
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "wide" to "en")) for (on in listOf(null, "Thai")) runComposeUiTest {
            val wide = where == "wide"
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true }
            val player = object : Player by Still(0) { override val subtitleTracks = names.map { Track(it, it, null, it == on) } }
            var took: Track? = null
            fun shotAll(name: String) { System.getenv("LOOKS")?.let { dir -> val roots = onAllNodes(isRoot()).fetchSemanticsNodes(); val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(roots.maxOf { it.boundsInRoot.right.toInt() }, roots.maxOf { it.boundsInRoot.bottom.toInt() }) }
            val c = org.jetbrains.skia.Canvas(bmp); roots.indices.forEach { i -> val n = onAllNodes(isRoot())[i]; val b = n.fetchSemanticsNode(); val img = org.jetbrains.skia.Image.makeFromBitmap(n.captureToImage().asSkiaBitmap()); val at = b.positionOnScreen; c.drawImage(img, at.x - roots[0].positionOnScreen.x, at.y - roots[0].positionOnScreen.y) }
            File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(bmp).encodeToData()!!.bytes) } }
            look("player-subtitle-others-$where-$lang${if (on != null) "-on" else ""}", 0, { s, _ ->
                runBlocking { Lang.use(lang) }; s.setPrefs { it.copy(subtitleLang = "English", subtitleToo = null) }; waitForIdle()
                onNodeWithText(tr("Subtitle 1")).performClick(); waitForIdle()
                onNodeWithText(tr("None in {1}. Choose one in another language to read it, or to translate it.", tr("English"))).assertExists()
                onNodeWithText("Polish").assertDoesNotExist()
                if (on != null) onNodeWithText(on).assertExists()
                val line = onNodeWithText(tr("Other languages")); line.assertTextContains(if (on == null) "5" else "4")
                shotAll("player-subtitle-others-closed-$where-$lang${if (on != null) "-on" else ""}")
                if (wide) { line.requestFocus(); waitForIdle(); val k = androidx.compose.ui.input.key.Key.Enter
                    onNode(isFocused()).performKeyInput { keyDown(k) }; waitForIdle(); onNode(isFocused()).performKeyInput { keyUp(k) } } else line.performClick()
                waitForIdle()
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Polish")); waitForIdle()
                onNodeWithText("Polish").performClick(); waitForIdle(); assertEquals("Polish", took?.label)
            }) { _, _ ->
                val act = PanelActions({ took = it }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.Subtitles, {}, Screen.Play(t, eps, 0, 0), player, false, true, Streams(emptyList(), emptyList()), 0, false, 0, null, false, act,
                        if (wide) Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp) else Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.62f)) } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** A video with no subtitles: both boxes say so, Subtitle 1 with Find online and Load a file, Subtitle 2 with Find online, each finding for its own. */
    @Test fun subtitleBoxesNone() {
        for ((where, lang) in listOf("phone" to "ta", "wide" to "en")) runComposeUiTest {
            val wide = where == "wide"
            runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true }
            var file = 0; var found: Subtitle? = null
            look("player-subtitle-boxes-none-$where-$lang", 0, { _, _ ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                onNodeWithText(tr("This video has no subtitles. Find some online, or load a file.")).assertExists()
                onNodeWithText(tr("Find Subtitle 1 first, then translate it here. Or find a second language online.")).assertExists()
                onAllNodesWithText(tr("Find online")).assertCountEquals(2)
                onNodeWithText(tr("Load a file")).performClick(); assertEquals(1, file)
            }) { _, _ ->
                val act = PanelActions({}, { found = it }, { file++ }, {}, {}, {}, {}, {}, {}, {}, {})
                CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.Subtitles, {}, Screen.Play(t, eps, 0, 0), Bare(0), false, true, Streams(emptyList(), emptyList()), 0, false, 0, null, false, act,
                        if (wide) Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp) else Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.62f)) } }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** The two boxes by a TV's remote: Down goes from Subtitle 1 to Subtitle 2, OK opens its page, Down to a file and OK takes it; Back goes back to the boxes. */
    @Test fun subtitleBoxesRemote() {
        fun ComposeUiTest.press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; waitForIdle() }
        fun ComposeUiTest.ok() { onNode(isFocused()).performKeyInput { keyDown(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle(); onNode(isFocused()).performKeyInput { keyUp(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle() }
        fun ComposeUiTest.said() = onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString() }
        val zh = Subtitle("Chinese", "https://x/zh.srt")
        var picked: Subtitle? = null
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, seconds = listOf(zh), onSecond = { picked = it })
        runComposeUiTest {
            area = 960.dp to 540.dp
            look("player-subtitle-boxes-remote", 0, { s, _ ->
                val fake = s.platform as Fake
                onNodeWithText(tr("Subtitle 1")).requestFocus(); waitForIdle()
                var steps = 0
                while (said().none { tr("Subtitle 2") in it } && steps++ < 4) press(androidx.compose.ui.input.key.Key.DirectionDown)
                assertTrue(said().any { tr("Subtitle 2") in it }, "Down didn't come to Subtitle 2: ${said()}")
                ok(); waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("This video has")).fetchSemanticsNodes().isNotEmpty() }
                // The page takes the focus to its way back.
                waitUntil(timeoutMillis = 4000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                steps = 0
                while (said().none { it.startsWith("Chinese") } && steps++ < 6) press(androidx.compose.ui.input.key.Key.DirectionDown)
                ok(); assertEquals(zh, picked, "OK on a file didn't take it")
                runOnIdle { fake.backs.last()() }; waitForIdle()
                waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("Underneath, for a second person")).fetchSemanticsNodes().isNotEmpty() }
            }) { _, _ ->
                Arrows { Box(Modifier.fillMaxSize()) { PlayerPanel(Panel.Subtitles, {}, Screen.Play(t, eps, 0, 0), Still(0), false, true, Streams(emptyList(), emptyList()), 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp)) } }
            }
        }
    }
    /** A picture to see the panel over: a sky and hills, as a video would be. */
    @Composable private fun Behind() = LookPicture(VideoLook.None, Modifier.fillMaxSize())
    /** The player's Video effects: More's line opens them; every tab chosen by a touch, in a long language and a short one on a phone either way up, and wide. */
    @Test fun playerEffects() {
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        runComposeUiTest {
            var opened: Panel? = null
            look("player-effects-more", 0, { _, _ ->
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Video effects"))); onNodeWithText(tr("Video effects")).performClick(); waitForIdle()
                assertEquals(Panel.Effects, opened)
            }) { _, _ -> Box(Modifier.fillMaxSize()) { PlayerPanel(Panel.More, { opened = it }, Screen.Play(t, eps, 0, 0), Still(0), false, true, Streams(emptyList(), emptyList()), 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(430.dp)) } }
        }
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "side" to "en", "side" to "ta", "wide" to "en", "side" to "ar")) for (tab in listOf("Upscaling", "Looks", "Adjust", "Presets")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "side" -> { area = 852.dp to 393.dp; phone = true; touch = true } }
            look("video-effects-$where-$lang-${tab.lowercase()}", 0, { s, _ ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                onNodeWithText(tr(tab)).performClick(); waitForIdle()
                val cards = onNodeWithTag("effectCards")
                when (tab) {
                    "Upscaling" -> {
                        cards.performScrollToNode(hasText(Upscale.C.label)); onNodeWithText(Upscale.C.label).performClick(); waitForIdle()
                        assertEquals(Upscaling(Upscale.C), s.prefs.upscale)
                        onNodeWithText(tr("Best")).performClick(); waitForIdle(); assertTrue(s.prefs.upscale.best)
                        // Not an anime: that it isn't drawn is said, until every video is asked for.
                        onNodeWithText(tr("Only anime and cartoons are upscaled. Turn on Every video for this one too.")).assertExists()
                        onNodeWithTag("everyVideo").performClick(); waitForIdle(); assertTrue(s.prefs.upscaleAll)
                        onNodeWithText(tr("Only anime and cartoons are upscaled. Turn on Every video for this one too.")).assertDoesNotExist()
                        // Off for the lot, and on again, the mode kept.
                        onNodeWithTag("effectsOn").performClick(); waitForIdle(); assertFalse(s.prefs.upscale.drawn); assertEquals(Upscale.C, s.prefs.upscale.mode)
                        onNodeWithTag("effectsOn").performClick(); waitForIdle(); assertTrue(s.prefs.upscale.drawn)
                    }
                    "Looks" -> {
                        cards.performScrollToNode(hasText(VideoLook.Painted.label)); onNodeWithText(VideoLook.Painted.label).performClick(); waitForIdle()
                        assertEquals(VideoLook.Painted, s.prefs.effects.look)
                        onNodeWithContentDescription(tr("Reset")).performClick(); waitForIdle(); assertEquals(VideoEffects(), s.prefs.effects)
                        cards.performScrollToNode(hasText(VideoLook.Anime.label)); onNodeWithText(VideoLook.Anime.label).performClick(); waitForIdle()
                        assertEquals(VideoLook.Anime, s.prefs.effects.look)
                    }
                    "Adjust" -> onNodeWithText(tr("Gamma")).assertIsDisplayed()
                    "Presets" -> {
                        runOnIdle { s.setPrefs { it.copy(effects = VideoEffects(VideoLook.Vivid, contrast = 10), upscale = Upscaling(Upscale.AA)) } }; waitForIdle()
                        onNodeWithText(tr("Save this")).performClick(); waitForIdle()
                        onNode(hasSetTextAction()).performTextReplacement("Old anime"); onNodeWithText(tr("Save")).performClick(); waitForIdle()
                        assertEquals(listOf(VideoPreset("Old anime", VideoLook.Vivid, contrast = 10, upscale = "AA")), s.prefs.effects.saved)
                        runOnIdle { s.setPrefs { it.copy(effects = it.effects.reset(), upscale = Upscaling()) } }; waitForIdle()
                        onNodeWithText("Old anime").performClick(); waitForIdle()
                        assertEquals(VideoLook.Vivid, s.prefs.effects.look); assertEquals(10, s.prefs.effects.contrast); assertEquals(Upscaling(Upscale.AA), s.prefs.upscale)
                        onNodeWithText(tr("Remove")).assertExists()
                    }
                }
            }) { _, _ -> Box(Modifier.fillMaxSize()) { Behind(); VideoEffectsPanel(Still(0), "Movie") {} } }
        }
        runBlocking { Lang.use("en") }
    }
    /** Before and after: the line comes with Compare, follows a finger, and the player hears where it is; the panel is away meanwhile. A dial dragged says where it stands. */
    @Test fun effectsCompared() = runComposeUiTest {
        area = 852.dp to 393.dp; phone = true; touch = true
        val heard = mutableListOf<Compare?>(); val by = mutableListOf<Float>()
        look("video-effects-compare", 0, { s, _ ->
            onNodeWithTag("compareLine").assertDoesNotExist()
            onNodeWithTag("compare").performClick(); waitForIdle()
            onNodeWithTag("compareLine").assertExists(); onNodeWithText(tr("Before")).assertExists()
            assertEquals(.5f, heard.last()!!.video, .02f)
            onNodeWithTag("behind").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .5f, height * .3f)); moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height * .3f)) }; waitForIdle()
            assertTrue(heard.last()!!.video < .35f, "The line didn't follow the finger: ${heard.last()}")
            onNodeWithTag("behind").performTouchInput { up() }; waitForIdle()
            onNodeWithText(Upscale.A.label).performClick(); waitForIdle(); assertEquals(Upscale.A, s.prefs.upscale.mode, "The panel is back, and pressed")
            onNodeWithTag("slide Intensity").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .7f, centerY)); moveBy(androidx.compose.ui.geometry.Offset(-width * .1f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-width * .1f, 0f)); up() }; waitForIdle()
            assertTrue(s.prefs.upscale.strength in 1..99, "Intensity: ${s.prefs.upscale.strength}")
            // A dial held leaves the panel where it is.
            onNodeWithTag("slide Intensity").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .6f, centerY)); moveBy(androidx.compose.ui.geometry.Offset(-width * .2f, 0f)) }; mainClock.advanceTimeBy(600); waitForIdle()
            onNodeWithTag("videoEffects").assertIsDisplayed()
            // Only the picture hears of it until it is let go.
            val kept = s.prefs.upscale.strength; assertTrue(by.last() < kept / 100f - .05f, "The picture wasn't told: $by, $kept"); onNodeWithTag("slide Intensity").performTouchInput { up() }; waitForIdle()
            assertEquals((by.last() * 100 + .5f).toInt(), s.prefs.upscale.strength, "Not kept as let go")
            // Anime4K's mark: in the tab, and on the side drawn with it.
            assertEquals(2, onAllNodes(hasTestTag("anime4k"), true).fetchSemanticsNodes().size)
            // It lies along the bottom of the screen.
            val b = onNodeWithTag("videoEffects").getUnclippedBoundsInRoot(); assertEquals(393f, b.bottom.value, 1f, "A gap under the panel")
            // Hide: the picture and the line alone; dragged, it stays away, and a tap has it back.
            onNodeWithContentDescription(tr("Hide")).performClick(); mainClock.advanceTimeBy(600); waitForIdle()
            onNodeWithTag("videoEffects").assertDoesNotExist(); onNodeWithTag("compare").assertDoesNotExist(); onNodeWithTag("compareLine").assertExists()
            onNodeWithTag("behind").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .3f, height * .8f)); moveTo(androidx.compose.ui.geometry.Offset(width * .5f, height * .8f)); moveTo(androidx.compose.ui.geometry.Offset(width * .6f, height * .8f)); up() }; waitForIdle()
            assertTrue(heard.last()!!.video > .55f, "The line didn't follow, hidden: ${heard.last()}"); onNodeWithTag("videoEffects").assertDoesNotExist(); assertEquals(1, onAllNodes(hasTestTag("anime4k"), true).fetchSemanticsNodes().size)
            shot("video-effects-hidden")
            onNodeWithTag("behind").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .2f, height * .5f)); up() }; mainClock.advanceTimeBy(600); waitForIdle()
            onNodeWithTag("videoEffects").assertIsDisplayed(); assertTrue(heard.last()!!.video > .55f, "The tap moved the line")
        }) { _, _ -> Box(Modifier.fillMaxSize().testTag("behind")) { Behind(); VideoEffectsPanel(remember { object : Player by Still(0) { override fun upscaleBy(strength: Float) { by += strength }; override fun compare(at: Compare?) { heard += at } } }, "Anime") {} } }
    }
    /** An upscaled anime begins: Anime4K's mark in the corner for three seconds, once for each episode; none over a film, nor with the controls up. */
    @Test fun upscaleMarked() {
        for ((type, seen) in listOf("Anime" to true, "Movie" to false)) runComposeUiTest {
            area = 852.dp to 393.dp; phone = true; touch = true; mainClock.autoAdvance = false
            var playing by mutableStateOf(false); var of by mutableStateOf(1); var busy by mutableStateOf(false)
            fun n() = onAllNodes(hasTestTag("anime4k"), true).fetchSemanticsNodes().size
            fun on(ms: Long) { mainClock.advanceTimeBy(ms) }
            look("upscale-mark-$type", 0, { s, _ ->
                runOnIdle { s.setPrefs { it.copy(upscale = Upscaling(Upscale.A)) } }; on(100); assertEquals(0, n(), "Before it plays")
                playing = true; on(700); assertEquals(if (seen) 1 else 0, n(), type); shot("upscale-mark-$type-on")
                on(3600); assertEquals(0, n(), "It stayed")
                playing = false; on(200); playing = true; on(700); assertEquals(0, n(), "Again after a pause")
                of = 2; on(700); assertEquals(if (seen) 1 else 0, n(), "The next episode"); busy = true; on(700); assertEquals(0, n(), "Over the controls")
            }) { _, _ -> Box(Modifier.fillMaxSize()) { Behind(); UpscaleHintCard(rememberUpscaleHint(type, 1080, playing, of), Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(16.dp), busy) } }
        }
    }
    /** Video effects by a TV's remote: the focus comes in on what is chosen, Right goes along the cards, OK takes one, Up comes to the tabs; Compare is turned on and its line moved; a dial turned. */
    @Test fun playerEffectsRemote() {
        var closed = 0
        fun ComposeUiTest.press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; waitForIdle() }
        fun ComposeUiTest.ok() { onNode(isFocused()).performKeyInput { keyDown(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle(); onNode(isFocused()).performKeyInput { keyUp(androidx.compose.ui.input.key.Key.Enter) }; waitForIdle() }
        val heard = mutableListOf<Compare?>()
        runComposeUiTest {
            area = 960.dp to 540.dp
            look("video-effects-remote", 0, { s, _ ->
                fun said() = onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString() }.joinToString()
                fun on(tag: String) = onAllNodes(isFocused() and hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
                waitUntil(timeoutMillis = 4000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                assertTrue(Upscale.Off.label in said(), "Not on what is chosen: ${said()}")
                press(androidx.compose.ui.input.key.Key.DirectionRight); assertTrue(Upscale.A.label in said(), said()); ok()
                assertEquals(Upscale.A, s.prefs.upscale.mode)
                // Up to the tabs, and up again to Compare.
                press(androidx.compose.ui.input.key.Key.DirectionUp); assertTrue(EffectNames.any { tr(it) in said() } || on("slide Intensity"), "Up: ${said()}")
                var n = 0; while (!on("compare") && n++ < 4) press(androidx.compose.ui.input.key.Key.DirectionUp)
                assertTrue(on("compare"), "Up didn't come to Compare: ${said()}"); ok()
                waitUntil(timeoutMillis = 4000) { on("compareLine") }
                val from = heard.last()!!.video
                repeat(3) { press(androidx.compose.ui.input.key.Key.DirectionLeft) }
                assertTrue(heard.last()!!.video < from - .04f, "Left didn't move the line"); assertTrue(on("compareLine"))
                ok(); assertFalse(on("compareLine"), "OK is done with it")
                onNodeWithText(tr("Adjust")).requestFocus(); ok(); onNodeWithTag("slide Brightness").requestFocus(); waitForIdle()
                press(androidx.compose.ui.input.key.Key.DirectionRight); press(androidx.compose.ui.input.key.Key.DirectionRight); press(androidx.compose.ui.input.key.Key.DirectionLeft)
                assertEquals(VideoEffects.STEP, s.prefs.effects.brightness)
                // Hide by keys: the focus on the line's handle or on Show; OK or Back has the panel back, and doesn't close it.
                onNodeWithContentDescription(tr("Hide")).requestFocus(); ok(); mainClock.advanceTimeBy(600); waitForIdle(); assertTrue(on("compareLine"), "Hidden: ${said()}")
                ok(); mainClock.advanceTimeBy(600); waitForIdle(); onNodeWithTag("videoEffects").assertExists(); onNodeWithTag("compare").requestFocus(); ok()
                onNodeWithContentDescription(tr("Hide")).requestFocus(); ok(); mainClock.advanceTimeBy(4000); waitForIdle(); assertTrue(on("showEffects"), "Hidden: ${said()}")
                press(androidx.compose.ui.input.key.Key.Escape); mainClock.advanceTimeBy(600); waitForIdle(); assertEquals(0, closed); onNodeWithTag("videoEffects").assertExists(); assertTrue(on("slide Brightness"), said())
                press(androidx.compose.ui.input.key.Key.Escape); assertEquals(1, closed, "Back closes it the first time")
            }) { _, _ -> Arrows { Box(Modifier.fillMaxSize()) { Behind(); VideoEffectsPanel(remember { object : Player by Still(0) { override fun compare(at: Compare?) { heard += at } } }, "Anime") { closed++ } } } }
        }
    }
    private val EffectNames = listOf("Upscaling", "Looks", "Adjust", "Presets")
    /** As the window does (Main.kt): an arrow nothing took moves the focus. */
    private var arrowFocus: androidx.compose.ui.focus.FocusManager? = null
    @Composable private fun Arrows(content: @Composable () -> Unit) {
        val moves = androidx.compose.ui.platform.LocalFocusManager.current; arrowFocus = moves
        Box(Modifier.fillMaxSize().onKeyEvent { e ->
            if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
            else when (e.key) { androidx.compose.ui.input.key.Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; androidx.compose.ui.input.key.Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; androidx.compose.ui.input.key.Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left; androidx.compose.ui.input.key.Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right; else -> null }
                ?.let { moves.moveFocus(it); true } ?: false
        }) { content() }
    }
    /** The panel by a TV's remote: Menu opens the last tab (Quality), Right goes along the tabs and each shows as it is passed, Down goes into the list; Back leaves Stream info, then closes the panel. */
    @Test fun playerPanelRemote() {
        fun ComposeUiTest.press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; waitForIdle() }
        fun ComposeUiTest.shows(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        runComposeUiTest {
            mainClock.autoAdvance = true
            look("player-panel-remote", 300_000, { s, _ ->
                val fake = s.platform as Fake
                waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
                press(androidx.compose.ui.input.key.Key.Menu)
                waitUntil(timeoutMillis = 4000) { shows(tr("Auto")) }
                // The tab shown takes the remote as the panel opens.
                fun on(p: Panel) = onAllNodes(isFocused() and (hasText(p.label) or hasAnyDescendant(hasText(p.label)))).fetchSemanticsNodes().isNotEmpty()
                waitUntil(timeoutMillis = 4000) { on(Panel.Quality) }
                press(androidx.compose.ui.input.key.Key.DirectionRight)
                waitUntil(timeoutMillis = 4000) { shows(tr("Playing now")) }
                repeat(4) { press(androidx.compose.ui.input.key.Key.DirectionRight) }
                waitUntil(timeoutMillis = 4000) { on(Panel.More) && shows(tr("Software decoding")) }
                val tabs = onNodeWithText(Panel.More.label).fetchSemanticsNode().boundsInRoot
                press(androidx.compose.ui.input.key.Key.DirectionDown)
                assertTrue(onNode(isFocused()).fetchSemanticsNode().boundsInRoot.top > tabs.bottom, "Down didn't go into the list")
                assertTrue(shows(tr("Software decoding")), "Down changed the tab")
                // Down and Up go along its lines, each one in turn.
                fun at() = onNode(isFocused()).fetchSemanticsNode().boundsInRoot.top
                fun which() = onNode(isFocused()).fetchSemanticsNode().id
                val seen = mutableListOf(which())
                repeat(5) { press(androidx.compose.ui.input.key.Key.DirectionDown); seen += which() }
                assertEquals(seen.size, seen.toSet().size, "Down didn't go along More's lines: $seen")
                val down = at(); press(androidx.compose.ui.input.key.Key.DirectionUp)
                assertTrue(at() < down, "Up didn't go back along More's lines")
                // Closed and opened again: it opens on More, and the remote goes from there too.
                runOnIdle { fake.backs.last()() }; waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                waitUntil(timeoutMillis = 4000) { !shows(tr("Software decoding")) }
                waitUntil(timeoutMillis = 4000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                press(androidx.compose.ui.input.key.Key.Menu)
                waitUntil(timeoutMillis = 4000) { on(Panel.More) && shows(tr("Software decoding")) }
                // The focus gone from the panel (on a computer a click leaves it behind, or nowhere): an arrow brings it back to the panel's tab, not to what is behind it.
                for (k in listOf(androidx.compose.ui.input.key.Key.DirectionUp, androidx.compose.ui.input.key.Key.DirectionLeft)) {
                    runOnIdle { arrowFocus!!.clearFocus(force = true) }; waitForIdle()
                    if (onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) runOnIdle { assertTrue(PanelArrows.take?.invoke() == true, "An arrow with the focus gone didn't go to the panel") }
                    else press(k)
                    waitUntil(timeoutMillis = 2000) { on(Panel.More) }
                }
                runOnIdle { assertEquals(false, PanelArrows.take?.invoke(), "An arrow in the panel was taken from it") }
                val head = at(); press(androidx.compose.ui.input.key.Key.DirectionDown)
                assertTrue(at() > head, "Opened on More, Down didn't go into its lines")
                press(androidx.compose.ui.input.key.Key.DirectionUp); press(androidx.compose.ui.input.key.Key.DirectionLeft)
                assertTrue(on(Panel.Audio), "Opened on More, Left didn't go to Audio")
                repeat(4) { press(androidx.compose.ui.input.key.Key.DirectionRight) }
                onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Stream info"))); waitForIdle()
                onNodeWithText(tr("Stream info")).performClick(); waitForIdle()
                waitUntil(timeoutMillis = 4000) { shows(tr("Copy report")) }
                runOnIdle { fake.backs.last()() }; waitForIdle()
                assertFalse(shows(tr("Copy report")), "Back didn't leave Stream info"); assertTrue(shows(tr("Software decoding")) || shows(tr("Stream info")), "Back closed the panel from Stream info")
                runOnIdle { fake.backs.last()() }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                waitUntil(timeoutMillis = 4000) { !shows(tr("Stream info")) && !shows(tr("Software decoding")) }
            }) { store, nav -> Arrows { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
        }
    }
    /** A panel opened from the bar by a remote (Subtitles, Audio) and closed with Back: the remote is on the button that opened it again, not lost. */
    @Test fun panelBackToItsButton() {
        fun ComposeUiTest.press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; waitForIdle() }
        // A button of the bar, not the player around it all.
        fun ComposeUiTest.on(label: String) = onAllNodes(isFocused() and (hasText(label) or hasContentDescription(label) or hasAnyDescendant(hasText(label) or hasContentDescription(label)))).fetchSemanticsNodes().any { it.boundsInRoot.height < 100 }
        fun ComposeUiTest.at() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        runComposeUiTest {
            mainClock.autoAdvance = true; windowless = true
            look("player-panel-back", 300_000, { s, _ ->
                val fake = s.platform as Fake
                waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
                press(androidx.compose.ui.input.key.Key.DirectionDown)
                for (p in listOf(Panel.Subtitles, Panel.Audio)) {
                    var n = 0; while (!on(p.label) && n++ < 16) press(androidx.compose.ui.input.key.Key.DirectionRight)
                    assertTrue(on(p.label), "Right along the bar didn't come to ${p.label}")
                    val button = at()
                    press(androidx.compose.ui.input.key.Key.DirectionCenter)
                    waitUntil(timeoutMillis = 4000) { at() != button }
                    runOnIdle { fake.backs.last()() }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                    val back = runCatching { waitUntil(timeoutMillis = 4000) { at() == button && on(p.label) } }.isSuccess
                    assertTrue(back, "Closed, ${p.label} didn't have the remote again: ${onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let { it.config.toString() + it.boundsInRoot }} for $button")
                }
            }) { store, nav -> Arrows { if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
        }
    }
    /** Episodes with TMDB's pictures: a drama's numbered episodes on its page, and a pack's in the player (pictures fetched only with LOOKS). */
    private val stills = listOf("lzzYcJD84iycMmHNimJCsNmvHNI", "qsf9RRhR3G3YsiE8tPwvvxuyupU", "o8MoUtaLAGvVjCRSwhQQW9V9qDX", "vXOcRm4emzk2G1fz4mxp9tVNr3i", "ev5PLgm0GYT0oBZ6q0yM8yHYcEN").map { "https://image.tmdb.org/t/p/w300/$it.jpg" }
    private fun ComposeUiTest.pictures() { if (System.getenv("LOOKS") != null) repeat(50) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() } }
    @Test fun episodePictures() = runComposeUiTest {
        val d = many(16).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        val looks = Store.Looks(1, (1..16).associate { (1 to it) to EpisodeLook(if (it % 3 == 0) "A name of its own" else null, stills[it % stills.size].takeIf { _ -> it != 4 }, "What happens in it.") })
        look("episode-pictures", 0, { store, _ -> pictures(); onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("A name of its own", substring = true)); waitForIdle(); onAllNodesWithText("A name of its own", substring = true).onFirst().assertExists() }) { store, nav ->
            val sc = remember { store.putLooks(t, looks); Screen.DetailsOf(t).also { it.details = d } }; DetailsScreen(sc, nav) }
    }
    /** Episodes as a list, cards or numbers (Discord, jeckson), by the button on the page, on a phone, a computer and a TV; the season's row and Continue to keep working in each. */
    @Test fun episodeLayouts() {
        for ((lang, wide, now) in listOf(Triple("en", false, EpisodeLayout.Cards), Triple("ta", false, EpisodeLayout.Cards), Triple("zh", false, EpisodeLayout.List), Triple("en", false, EpisodeLayout.Numbers), Triple("en", true, EpisodeLayout.Cards))) runComposeUiTest {
            runBlocking { Lang.use(lang) }; if (!wide) { phone = true; area = 390.dp to 800.dp }
            val d = many(78).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
            val looks = Store.Looks(1, (1..78).associate { (1 to it) to EpisodeLook(if (it % 3 == 0) "A name of its own $it" else null, stills[it % stills.size].takeIf { _ -> it != 2 }, "What happens in it, and what comes of it for everyone who was there that night.") })
            look("episode-layout-$lang-${if (wide) "wide" else "phone"}-$now", 0, { store, nav ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                fun page() = onAllNodes(hasScrollToIndexAction()).onFirst()
                page().performScrollToNode(hasContentDescription(tr("Episode layout"))); waitForIdle()
                onNodeWithContentDescription(tr("Episode layout")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                assertEquals(listOf(tr("Automatic"), tr("List"), tr("Cards"), tr("Numbers")), nav.sheet!!.actions.map { it.first }); assertEquals(0, nav.sheet!!.chosen)
                nav.sheet!!.actions[now.ordinal].second(); nav.sheet = null; waitForIdle()
                assertEquals(now, store.prefs.posters.episodes)
                val second = if (now == EpisodeLayout.Numbers) hasText("2") else hasText(tr("Episode {1}", "2"), substring = true)
                page().performScrollToNode(second); waitForIdle(); pictures(); shot("episode-layout-$lang-${if (wide) "wide" else "phone"}-$now-page")
                if (now == EpisodeLayout.Cards) {
                    // One row along, not a line each: its last is come to in it, and the next range follows straight after.
                    val row = onAllNodes(hasScrollToIndexAction() and hasAnyDescendant(hasText(tr("Episode {1}", "").trim(), substring = true))).onLast()
                    row.performScrollToNode(hasText(tr("Episode {1}", "30"), substring = true)); waitForIdle()
                    page().performScrollToNode(hasText(tr("Continue to {1}", "31–60"))); waitForIdle()
                    onNodeWithText(tr("Continue to {1}", "31–60")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                    onAllNodesWithText(tr("Episode {1}", "31"), substring = true).onFirst().assertExists()
                }
            }) { store, nav ->
                val sc = remember { store.putLooks(t, looks); Screen.DetailsOf(t).also { it.details = d } }
                CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } }
            runBlocking { Lang.use("en") }
        }
    }
    /** A remote: Down comes to the cards, Right goes along them, OK plays; no download buttons to stop at. */
    @Test fun episodeCardsRemote() = runComposeUiTest {
        val d = many(20).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        look("episode-cards-tv", 0, { store, nav ->
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            fun on(n: Int) = onAllNodes(isFocused() and hasText(tr("Episode {1}", n.toString()), substring = true)).fetchSemanticsNodes().isNotEmpty()
            store.setPrefs { it.copy(posters = it.posters.copy(episodes = EpisodeLayout.Cards)) }; waitForIdle()
            onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasContentDescription(tr("Episode layout"))); waitForIdle()
            onNodeWithContentDescription(tr("Episode layout")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
            press(androidx.compose.ui.input.key.Key.DirectionDown); repeat(4) { if (!(1..20).any(::on)) press(androidx.compose.ui.input.key.Key.DirectionDown) }
            val at = (1..20).firstOrNull(::on) ?: fail("Down didn't come to the cards")
            press(androidx.compose.ui.input.key.Key.DirectionRight); assertTrue(on(at + 1), "Right didn't go from $at to the next card"); shot("episode-cards-tv-focused")
        }) { store, nav ->
            val sc = remember { store.putLooks(t, Store.Looks(1, (1..20).associate { (1 to it) to EpisodeLook(null, stills[it % stills.size], "What happens in it.") })); Screen.DetailsOf(t).also { it.details = d } }
            CompositionLocalProvider(LocalWide provides true) { Arrows { DetailsScreen(sc, nav) } }
        }
    }
    /** Eight seasons, one without a poster of its own: a row of posters all the same, at the season being watched, and no list to choose from. */
    @Test fun seasonPostersMany() = runComposeUiTest {
        val d = many(3, seasons = 8)
        look("season-posters-many", 0, { _, _ ->
            onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season {1}", 1))); waitForIdle()
            onAllNodes(hasScrollToIndexAction() and hasAnyDescendant(hasText("Season ", substring = true))).onLast().performScrollToNode(hasText(tr("Season {1}", 8))); waitForIdle()
            onAllNodesWithText(tr("Season {1}", 8)).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
        }) { store, nav ->
            val sc = remember { store.putLooks(t, Store.Looks(1, (1..8).associate { (it to 1) to EpisodeLook(null, null, null) }, posters = (1..7).associateWith { stills[it % stills.size] })); Screen.DetailsOf(t.copy(poster = stills[0])).also { it.details = d } }
            CompositionLocalProvider(LocalWide provides false) { DetailsScreen(sc, nav) } }
    }
    /** Discord, genome: seasons as posters or in words, by the switch over them, kept; a phone in English, Tamil and Chinese, and a remote's Up and Down between the switch and the seasons. */
    @Test fun seasonsAsText() {
        val d = many(10, seasons = 4)
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            val wide = where == "wide"
            if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1100.dp to 800.dp
            look("season-text-$where-$lang", 0, { store, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); pictures()
                fun height() = onAllNodes(hasClickAction() and hasText(tr("Season {1}", 1), substring = true)).onFirst().fetchSemanticsNode().size.height
                fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle() }
                fun on(text: String) = onAllNodes(isFocused() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Posters"))); waitForIdle()
                // Out from under the bar at the top.
                onAllNodes(hasScrollToIndexAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, -90f) }; waitForIdle()
                val tall = height(); shot("season-text-$where-$lang-posters")
                onNodeWithText(tr("Text")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                assertFalse(store.prefs.posters.seasons); assertTrue(height() < tall / 2, "The seasons are still posters"); shot("season-text-$where-$lang-words")
                if (wide) for (words in listOf(true, false)) {
                    if (!words) { onNodeWithText(tr("Posters")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle() }
                    onAllNodes(hasClickAction() and hasText(tr("Season {1}", 1), substring = true)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                    press(androidx.compose.ui.input.key.Key.DirectionUp); assertTrue(on(tr("Posters")) || on(tr("Text")), "Up from the seasons (words: $words) didn't come to the switch")
                    press(androidx.compose.ui.input.key.Key.DirectionDown); assertTrue(on("Season "), "Down from the switch didn't come to the seasons (words: $words)")
                } else { onNodeWithText(tr("Posters")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle() }
                mainClock.advanceTimeBy(600); waitForIdle(); shot("season-text-$where-$lang-back")
                assertTrue(store.prefs.posters.seasons); assertEquals(tall, height())
            }) { store, nav ->
                val sc = remember { store.putLooks(t, Store.Looks(1, (1..4).associate { (it to 1) to EpisodeLook(null, null, null) }, posters = (1..4).associateWith { stills[it % stills.size] })); Screen.DetailsOf(t).also { it.details = d } }
                CompositionLocalProvider(LocalWide provides wide) { if (wide) Arrows { DetailsScreen(sc, nav) } else DetailsScreen(sc, nav) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    @Test fun seasonPosterStandIn() {
        assertEquals(listOf("a", "b", "show"), seasonPosters(listOf(1, 2, 4), mapOf(1 to "a", 2 to "b"), "show"))
        assertNull(seasonPosters(listOf(1, 2, 3), mapOf(1 to "a"), "show"), "mostly one picture over and over")
        assertNull(seasonPosters(listOf(1, 2), mapOf(1 to "a"), null)); assertNull(seasonPosters(listOf(1, 2), emptyMap(), "show"))
    }
    /** IMDb's episodes for [episodeScores] and [panelScores]: scores from 6.4 to 9.9, each with what it is about. */
    private fun imdbSeasons(seasons: Int, n: Int) = (1..seasons).flatMap { k -> (1..n).map { (k to it) to ImdbEpisode(6.4 + ((k * 7 + it * 5) % 36) / 10.0, 500, "Walt and Jesse are cornered in the RV as Hank closes in on the junkyard, and nobody leaves the way they came in.", 2007 + k) } }.toMap()
    /**
     * Roni (Discord): each episode's score beside its number in its colour, and what it is about under its name; each season's
     * average on its chip; the season map, opened from the tools, a cell pressed opening that episode's choices. A phone in a short
     * language, a long one and Chinese; wide in English and Arabic (from the right).
     */
    @Test fun episodeScores() {
        val d = many(10, seasons = 3)
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en", "wide" to "ar")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            val wide = where == "wide"
            if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1100.dp to 800.dp
            look("episode-scores-$where-$lang", 0, { store, nav -> runBlocking { Lang.use(lang) }; waitForIdle()
                // Season 1's average on its chip, then the first episode's score and what it is about.
                onNodeWithText(tr("Season {1}", 1)).assertExists()
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("Walt and Jesse", substring = true)); waitForIdle()
                assertTrue(onAllNodes(hasContentDescription("IMDb ", substring = true), true).fetchSemanticsNodes().isNotEmpty(), "No episode has its score")
                shot("episode-scores-$where-$lang-tiles")
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season map"))); waitForIdle()
                onNodeWithText(tr("Season map")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season map"))); waitForIdle()
                shot("episode-scores-$where-$lang-map")
                // A cell pressed: that episode's choices, what it is about above them.
                onAllNodes(hasContentDescription("S2 E3", substring = true), true).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                assertTrue(nav.sheet?.title?.contains("S2 E3") == true, "The season map's cell didn't open its episode: ${nav.sheet?.title}")
                assertTrue(nav.sheet?.note?.contains("Walt and Jesse") == true)
                nav.sheet = null; waitForIdle()
            }) { store, nav ->
                // The first seen, the second the one to play: its play button on its picture, the first's tick.
                val sc = remember { val ds = d.copy(episodes = d.episodes.map { e -> e.copy(name = null) }); store.setWatched(t, ds.episodes.take(1), true, ds); store.opened(t, ds.episodes[1]); putEpisodeScores(t, "tt0903747", imdbSeasons(3, 10)); store.putLooks(t, Store.Looks(1, (1..3).flatMap { k -> (1..10).map { (k to it) to EpisodeLook(if (it % 3 == 0) "A name of its own" else null, stills[it % stills.size], null) } }.toMap())); Screen.DetailsOf(t).also { it.details = d.copy(episodes = d.episodes.map { e -> e.copy(name = null) }) } }
                CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * Roni (Discord, after Nuvio): each season as its poster, its average score at its corner and its name in the middle under it, the chosen one ringed;
     * pressed, its episodes. Pills where a season has none. A phone in English, Tamil and Chinese, wide in English.
     */
    @Test fun seasonPosters() {
        val d = many(10, seasons = 3)
        val posters = (1..3).associateWith { "https://image.tmdb.org/t/p/w342/" + listOf("1BP4xYv9ZG4ZVHkL7ocOziBbSYH", "e3oGYpoTUhOFK0BJfloru5ZmGV", "ffP8Q8ew048YofHRnFVM18B2fPG")[it - 1] + ".jpg" }
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            val wide = where == "wide"
            if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1100.dp to 800.dp
            var sc: Screen.DetailsOf? = null
            look("season-posters-$where-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); pictures()
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("{1} episodes", 10))); waitForIdle()
                shot("season-posters-$where-$lang-row")
                assertTrue(onAllNodesWithText("★ ", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2, "The seasons' scores aren't on their posters")
                val names = (1..2).map { onNodeWithText(tr("Season {1}", it), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }
                assertEquals(names[0], names[1], .5f, "The chosen season's name isn't in line with the others")
                onNodeWithText(tr("Season {1}", 2)).assertExists()
                onAllNodes(hasClickAction() and hasText(tr("Season {1}", 2), substring = true)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                assertEquals(Pair<Int?, String?>(2, null), sc!!.group, "Season 2's poster didn't open its episodes")
            }) { store, nav ->
                sc = remember { putEpisodeScores(t, "tt0903747", imdbSeasons(3, 10)); store.putLooks(t, Store.Looks(1, (1..3).flatMap { k -> (1..10).map { (k to it) to EpisodeLook(null, stills[it % stills.size], null) } }.toMap(), posters = posters)); Screen.DetailsOf(t).also { it.details = d } }
                CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc!!, nav) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /**
     * Roni (Discord): an anime's filler, mixed and recap episodes. A pill after each one's score on its tile, its cell on the season
     * map striped (half for mixed, a dot for a recap) and its kind said under the map; a phone in English, Tamil and Chinese, wide.
     */
    @Test fun fillerMarks() {
        val d = many(10, seasons = 2)
        val marks = mapOf(2 to EpisodeKind.Filler, 3 to EpisodeKind.Mixed, 4 to EpisodeKind.Recap, 6 to EpisodeKind.Filler)
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            val wide = where == "wide"
            if (!wide) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1100.dp to 800.dp
            look("filler-marks-$where-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(EpisodeKind.Mixed.label)); waitForIdle()
                onAllNodesWithText(EpisodeKind.Filler.label).onFirst().assertExists()
                shot("filler-marks-$where-$lang-tiles")
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season map"))); waitForIdle()
                onNodeWithText(tr("Season map")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                assertTrue(onAllNodes(hasContentDescription("S1 E2", substring = true), true).fetchSemanticsNodes().first().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first().contains(EpisodeKind.Filler.label))
                onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season map"))); waitForIdle()
                shot("filler-marks-$where-$lang-map")
            }) { store, nav ->
                val sc = remember { val ds = d.copy(episodes = d.episodes.map { e -> e.copy(name = null) }); putEpisodeScores(t, "tt0388629", imdbSeasons(2, 10)); putFiller(t, marks); Screen.DetailsOf(t).also { it.details = ds } }
                CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** animefillerlist.com's rows read, its page's name made from a title's, and Skip filler going past filler and recaps but not mixed. */
    @Test fun fillerFound() = runBlocking<Unit> {
        val html = """<tr class="manga_canon odd"><td class="Number">1</td></tr><tr class="filler even"><td class="Number">2</td></tr>
            <tr class="mixed_canon/filler odd"><td class="Number">3</td></tr><tr class="anime_canon even"><td class="Number">4</td></tr><tr class="filler odd"><td class="Number">5</td></tr>"""
        assertEquals(mapOf(1 to null, 2 to EpisodeKind.Filler, 3 to EpisodeKind.Mixed, 4 to null, 5 to EpisodeKind.Filler), parseFillerList(html))
        assertEquals("naruto-shippuden", fillerSlug("Naruto Shippuden (Dub)"))
        assertEquals("jojos-bizarre-adventure", fillerSlug("JoJo's Bizarre Adventure"))
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val show = t.copy(url = "filler", type = "Anime")
        val e = (1..8).map { Episode(null, null, it, "e$it", null, null, null) }
        putFiller(show, mapOf(2 to EpisodeKind.Filler, 3 to EpisodeKind.Recap, 5 to EpisodeKind.Mixed, 7 to EpisodeKind.Filler, 8 to EpisodeKind.Filler))
        assertEquals(EpisodeKind.Recap, episodeKind(show, e[2])); assertEquals(null, episodeKind(show, e[0]))
        // Off: the next, filler or not.
        assertEquals(1, s.nextPastFiller(show, e, 0))
        s.setPrefs { it.copy(skipFiller = true) }
        assertEquals(3, s.nextPastFiller(show, e, 0))
        // Mixed is played.
        assertEquals(4, s.nextPastFiller(show, e, 3))
        // Nothing but filler after: the next all the same.
        assertEquals(6, s.nextPastFiller(show, e, 5))
    }
    /** Episodes with nothing but their names (no pictures, scores or words): three to a line in a window under 1250 wide, as before. */
    @Test fun plainEpisodesThree() = runComposeUiTest {
        area = 1100.dp to 700.dp
        val d = many(12).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        look("plain-episodes", 0, { _, _ ->
            onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Episode {1}", 3))); waitForIdle()
            val top = { n: Int -> onNodeWithText(tr("Episode {1}", n)).fetchSemanticsNode().boundsInRoot.top }
            assertEquals(top(1), top(3), 1f, "Episodes 1 and 3 aren't on one line")
        }) { store, nav -> val sc = remember { Screen.DetailsOf(t.copy(url = "plain")).also { it.details = d } }; CompositionLocalProvider(LocalWide provides true) { DetailsScreen(sc, nav) } }
    }
    /** The season map on a television: the remote goes cell by cell, the one it is on said beneath, OK opens its choices. */
    @Test fun seasonMapRemote() = runComposeUiTest {
        val d = many(10, seasons = 3).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        look("season-map-tv", 0, { store, nav ->
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
            onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(tr("Season map"))); waitForIdle()
            onNodeWithText(tr("Season map")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            onAllNodes(hasContentDescription("S1 E1", substring = true), true).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
            press(androidx.compose.ui.input.key.Key.DirectionRight); press(androidx.compose.ui.input.key.Key.DirectionDown)
            assertTrue(onAllNodes(isFocused() and hasContentDescription("S2 E2", substring = true), true).fetchSemanticsNodes().isNotEmpty(), "Right, then Down didn't come to S2 E2: ${onAllNodes(isFocused(), true).fetchSemanticsNodes().firstOrNull()?.config}")
            onNodeWithText("S2 E2", substring = true).assertExists()
            shot("season-map-tv-focused")
            press(androidx.compose.ui.input.key.Key.DirectionCenter); mainClock.advanceTimeBy(400); waitForIdle()
            assertTrue(nav.sheet?.title?.startsWith("S2 E2") == true, "OK didn't open S2 E2's choices: ${nav.sheet?.title}")
            nav.sheet = null; waitForIdle()
        }) { store, nav ->
            val sc = remember { putEpisodeScores(t, "tt0903747", imdbSeasons(3, 10)); Screen.DetailsOf(t).also { it.details = d } }
            Arrows { DetailsScreen(sc, nav) }
        }
    }
    /** IMDb's score where enough gave one, else TMDB's; the average of a season only where most of it has one. */
    @Test fun episodeScoreChosen() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val show = t.copy(url = "scored", type = "TvSeries")
        val e = (1..4).map { Episode(null, 1, it, "s$it", null, null, null) }
        putEpisodeScores(show, "tt9", mapOf((1 to 1) to ImdbEpisode(9.1, 800, "On IMDb.", 2020), (1 to 2) to ImdbEpisode(9.9, 3, null, 2020)))
        s.putLooks(show, Store.Looks(1, mapOf((1 to 2) to EpisodeLook(null, null, "On TMDB.", 7.84, 40), (1 to 3) to EpisodeLook(null, null, null, 8.0, 2))))
        assertEquals(EpisodeScore(9.1, Rater.Imdb), s.episodeScore(show, e[0]))
        // Three votes on IMDb say little: TMDB's.
        assertEquals(EpisodeScore(7.84, Rater.Tmdb), s.episodeScore(show, e[1]))
        assertEquals(null, s.episodeScore(show, e[2])); assertEquals(null, s.episodeScore(show, e[3]))
        assertEquals("7.8", shownScore(7.84)); assertEquals("10", shownScore(9.97)); assertEquals("9.0", shownScore(9.0))
        assertEquals("On TMDB.", s.episodePlot(show, e[1])); assertEquals("On IMDb.", s.episodePlot(show, e[0]))
        // Two of four have one: their average; one of three, none.
        assertEquals(8.47, s.averageScore(show, e)!!, 0.01); assertEquals(null, s.averageScore(show, e.drop(1)))
    }
    /** The player's Episodes: each one's score and what it is about, each season's average on its chip. */
    @Test fun panelScores() {
        val e = (1..2).flatMap { k -> (1..8).map { Episode(null, k, it, "$k-$it", null, null, null) } }
        val play = Screen.Play(t.copy(url = "panel", type = "TvSeries"), e, 2, 0)
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, { play.index = it }, {}, {}, {})
        for (lang in listOf("en", "ta")) runComposeUiTest { runBlocking { Lang.use(lang) }
            look("panel-scores-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onAllNodesWithText("Walt and Jesse", substring = true).onFirst().assertExists() }) { store, _ ->
                remember { putEpisodeScores(play.title, "tt1", imdbSeasons(2, 8)) }
                Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.Episodes, {}, play, Still(0), false, false, null, 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(440.dp)) }
            }
        }
        runBlocking { Lang.use("en") }
    }
    /** More, Stream info: what plays and how, in a long language and a short one; the server's name shows, never its link. */
    @Test fun streamInfo() {
        val play = Screen.Play(t, eps, 0, 0)
        val stream = Stream("HdHub · 4K", "https://627377acb8894c8504c5f1d9a0b6008b.r2.cloudflarestorage.com/a/film.mkv?token=secret", 2160, "VIDEO", emptyMap(), false, from = "HdHub")
        val player = object : Player by Still(0) {
            override suspend fun facts() = Facts("mpv", "mediacodec", false, "HEVC", 3840, 1608, 29_000_000, 23.976f, "Dolby Vision 8", "E-AC-3", 6, 48_000, listOf("HDR10", "HLG", "HDR10+"), 4_210, 2)
        }
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            runBlocking { Lang.use(lang) }
            look("stream-info-$lang", 0, { store, _ ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText(tr("Stream info"))); waitForIdle()
                onNodeWithText(tr("Stream info")).performClick(); waitForIdle()
                onNodeWithText("627377acb8894c8504c5f1d9a0b6008b.r2.cloudflarestorage.com").assertExists()
                System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "stream-info-$lang-top.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText("mediacodec · " + tr("Hardware"))); waitForIdle()
                onNodeWithText("mediacodec · " + tr("Hardware")).assertExists()
                onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(tr("{1} kHz", "48"))); waitForIdle()
                for (fact in listOf("3840 × 1608 (4K)", "Dolby Vision 8 · HEVC", tr("{1} Mbps", "29.0"), tr("{1} kHz", "48"))) { onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(fact)); waitForIdle(); onNodeWithText(fact).assertExists() }
                // The link and its token are nowhere on it.
                onAllNodesWithText("secret", substring = true).assertCountEquals(0)
            }) { _, _ ->
                Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.More, {}, play, player, false, false, Streams(listOf(stream), emptyList()), 0, false, 0, null, true, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(440.dp)) }
            }
        }
        runBlocking { Lang.use("en") }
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
        s.watched(t, eps[0], 600_000, 1_430_000); s.opened(t.copy(url = "other", name = "Another"), eps[0]); s.opened(t, eps[0])
        assertEquals(600_000, s.progress(t)!!.positionMs); assertEquals(listOf("t", "other"), s.keepWatching().map { it.title.url })
        s.opened(t, eps[1]); assertEquals(2, s.progress(t)!!.number); assertEquals(0, s.progress(t)!!.positionMs); assertEquals(2, s.keepWatching().size)
        s.setPrefs { it.copy(history = false) }; s.opened(t.copy(url = "third"), eps[0]); assertEquals(2, s.keepWatching().size)
    }
    /** Played from Explore through a source whose own pictures fail (Cinemeta's for a new show): Keep watching shows Explore's. */
    @Test fun lentArt() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val c = Title("Reborn at 18", "series|tt1", "stremio/Cinemeta", "https://metahub/poster"); val e = Episode("Episode 1", 1, 1, "series|tt1:1:1", null, null, null)
        s.lend(c, "https://tmdb/poster", "https://tmdb/back")
        s.opened(c, e); assertEquals("https://tmdb/back", s.progress(c)!!.art); assertEquals("https://tmdb/poster", s.progress(c)!!.title.poster)
        s.watched(c, e, 60_000, 200_000); assertEquals("https://tmdb/back", s.progress(c)!!.backdrop); assertEquals("https://tmdb/poster", s.progress(c)!!.title.poster)
    }
    /** Clear all on a category's Keep watching (or Keep reading) page clears that category's alone: the others' places stay. */
    @Test fun clearOneCategory() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val a = t.copy(url = "anime-x", source = "Nowhere/x", type = "Movie"); val f = t.copy(url = "film-y", source = "Nowhere/x", type = "Movie")
        s.startIn(a, Media.Anime); s.opened(a, eps[0]); s.opened(f, eps[0])
        assertEquals(Media.Anime, s.mediaOf(a)); assertEquals(Media.Films, s.mediaOf(f))
        s.clearWatching(Media.Anime)
        assertTrue(s.saved.history.none { it.title.key == a.key }); assertTrue(s.saved.history.any { it.title.key == f.key })
        s.clearWatching(Media.Films); assertTrue(s.saved.history.isEmpty())
    }
    /** Chosen in Explore while in a category, it stays in that one's Keep watching whatever its source; and on, played from there. */
    @Test fun startedIn() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val f = t.copy(url = "film-x", source = "Nowhere/x", type = "Movie"); val g = t.copy(url = "film-y", source = "Nowhere/x", type = "Movie")
        s.startIn(f, Media.Anime); s.opened(f, eps[0]); s.opened(g, eps[0])
        assertEquals(Media.Anime, s.mediaOf(f)); assertEquals(Media.Films, s.mediaOf(g))
        assertTrue(s.watchingIn(Media.Anime, true).any { it.first.title.key == f.key }); assertTrue(s.watchingIn(Media.Films, true).none { it.first.title.key == f.key })
        s.watched(f, eps[0], 60_000, 200_000); assertEquals("Anime", s.progress(f)!!.media)
        // Watched in Anime from Movies: the note says so.
        s.leftPlayer(f); assertEquals(Media.Anime, s.elsewhere?.second); s.elsewhere = null
        // Where Anime is put away, it is where its source is.
        s.hideMedia(Media.Anime, true); assertEquals(Media.Films, s.mediaOf(f)); s.hideMedia(Media.Anime, false)
    }
    /** A source shown in Movies and in Shorts (WatchDrama, on Discord): a drama played in Shorts is in Shorts' Keep watching, not Movies'; one played in Movies in Movies'. */
    @Test fun playedInShorts() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val src = s.source("P/S")!!; s.showIn(src, Media.Shorts, true); assertTrue(Media.Films in s.prefs.mediaOf(src) && Media.Shorts in s.prefs.mediaOf(src))
        val d = t.copy(url = "drama", type = "TvSeries"); val f = t.copy(url = "film", type = "TvSeries")
        s.setPrefs { it.copy(media = Media.Shorts) }; s.opened(d, eps[0]); s.watched(d, eps[0], 60_000, 200_000)
        s.setPrefs { it.copy(media = Media.Films) }; s.opened(f, eps[0]); s.opened(d, eps[0])
        assertEquals(Media.Shorts, s.mediaOf(d)); assertEquals(Media.Films, s.mediaOf(f))
        assertTrue(s.watchingIn(Media.Shorts, true).any { it.first.title.key == d.key }); assertTrue(s.watchingIn(Media.Films, true).none { it.first.title.key == d.key })
        // An anime of it played in Movies goes by what it is.
        val a = t.copy(url = "anime", type = "Anime"); s.showIn(src, Media.Anime, true); s.opened(a, eps[0]); assertEquals(Media.Anime, s.mediaOf(a))
    }
    /** An anime watched while in Movies: the note says where it waits, once; going there turns Home to Anime. A film says nothing. */
    @Test fun elsewhere() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val a = t.copy(url = "away", source = "Nowhere/x"); val f = t.copy(url = "film", source = "Nowhere/x", type = "Movie")
        assertEquals(Media.Films, s.prefs.mediaNow)
        s.opened(f, eps[0]); s.leftPlayer(f); assertNull(s.elsewhere)
        s.opened(a, eps[0]); s.leftPlayer(a); assertEquals(Media.Anime, s.elsewhere?.second); assertEquals("away", s.elsewhere?.first?.title?.url)
        // Once a title.
        s.elsewhere = null; s.leftPlayer(a); assertNull(s.elsewhere)
        // Not to a category put away.
        s.hideMedia(Media.Anime, true); s.opened(a.copy(url = "away2"), eps[0]); s.leftPlayer(a.copy(url = "away2")); assertNull(s.elsewhere); s.hideMedia(Media.Anime, false)
        // Nor where the person turned it off (Appearance, Cards).
        s.setPrefs { it.copy(sayElsewhere = false) }; s.opened(a.copy(url = "away3"), eps[0]); s.leftPlayer(a.copy(url = "away3")); assertNull(s.elsewhere)
        s.setPrefs { it.copy(sayElsewhere = true) }; s.leftPlayer(a.copy(url = "away3")); assertEquals("away3", s.elsewhere?.first?.title?.url); s.elsewhere = null
        val nav = Nav(); nav.push(Screen.DetailsOf(a)); s.elsewhere = s.keepWatching()[0] to Media.Anime
        nav.goTo(s, Media.Anime, a); assertEquals(Media.Anime, s.prefs.mediaNow); assertTrue(nav.stack.isEmpty()); assertEquals(Tab.Home, nav.tab); assertNull(s.elsewhere)
    }
    /** The note for a title that waits in another category, on a phone, in a long language and a short one. */
    /** A home screen Continue widget's choices (Widgets.kt), on a phone in a long language and a short one: the pill slides, the switches flip, Done says them. */
    @Test fun widgetOptions() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 560.dp; phone = true; touch = true
        var said: Triple<WidgetShows, Boolean, Boolean>? = null
        look("widget-options-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Reading")).performClick(); onNodeWithText(tr("Hide posters")).performClick(); waitForIdle()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(Triple(WidgetShows.Reading, false, false), said) }) { _, _ -> WidgetOptions(WidgetShows.All, true, false) { a, b, c -> said = Triple(a, b, c) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun elsewhereLooks() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 420.dp; phone = true
        val p = Progress(t.copy(name = "Frieren"), "1", "a", 400_000, 1_430_000, 0, 1, 4, null)
        look("elsewhere-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.elsewhere = p to Media.Anime; waitForIdle()
            onNodeWithText(tr("Continues in {1}", Media.Anime.label)).assertExists() }) { s, n ->
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { WatchCard(p, 190.dp, 0, Modifier, {}, {}) {} }
                Elsewhere(s, n, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
            }
        }
    }; runBlocking { Lang.use("en") } }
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
    @Test fun earlyOnPagesNotOnTv() = runBlocking<Unit> {
        // A title's page only looked at asks for its streams on a phone or a computer, not on a TV; the next episode's are asked for on both.
        for (tv in listOf(true, false)) {
            var asked = 0
            val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0), tv = tv)
            val s = Store(object : Platform by real { override suspend fun engine(request: String): String { if ("loadLinks" in request) asked++; return real.engine(request) } }, scope); s.start().join()
            s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
            assertEquals(!tv, s.earlyOnPages)
            s.prepare(t, "1", onPage = true)
            if (tv) { delay(300); assertEquals(0, asked) } else withTimeout(5000) { while (asked < 1) delay(5) }
            s.prepare(t, "2"); withTimeout(5000) { while (asked < (if (tv) 1 else 2)) delay(5) }
        }
    }
    @Test fun colours() { for (r in Room.entries) runComposeUiTest { look("room-${r.name}", 0, { s, _ -> s.setPrefs { it.copy(room = r, accent = Accent.entries[r.ordinal % Accent.entries.size]) } }) { s, nav -> remember(s.prefs) { Ink.use(s.prefs) }; Box(Modifier.fillMaxSize().background(Ink.base)) { SettingsScreen(nav) } } }; Ink.use(Prefs()) }
    @Test fun profiles() = runBlocking<Unit> {
        val files = HashMap<String, String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        fun kept() = object : Platform by real { override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }
        suspend fun settle(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        val s = Store(kept(), scope); s.start().join(); s.languagesChosen()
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
    /** A profile that has watched: My list of three kinds, one in Keep watching, an episode seen to the end, and time. */
    private fun watchedSome(s: Store) {
        for (x in listOf(t, Title("Queen of Tears", "q", "P/S", type = "AsianDrama"), Title("Dune: Part Two", "d", "P/S", type = "Movie"), Title("Frieren", "f", "P/S", type = "Anime"))) s.toggleSaved(x)
        s.watched(t, Episode("The Man Who Will Be King", 1, 3, "e3", null, null, null), 600_000, 1_440_000)
        s.setWatched(t, listOf(Episode("Romance Dawn", 1, 1, "e1", null, null, null)), true)
        s.addWatched(142 * 3_600_000L + 120_000)
        // A collection, a novel being read, and music played lately and a playlist.
        s.newCollection("Weekend", Title("Frieren", "f", "P/S", type = "Anime"))
        s.watched(Title("Lord of the Mysteries", "n", "P/S", type = NovelParts.KIND), Episode("Chapter 12", null, 12, "c12", null, null, null), 5, 10, .4f)
        s.changeMusic { it.copy(recent = listOf(Song("1", "Ocean Eyes", "a", "Billie"), Song("2", "Lovers Rock", "a", "TV Girl")), lists = listOf(OwnPlaylist("p", "Late night", listOf(Song("1", "Ocean Eyes", "a"))))) }
    }
    /** A profile with friends: one, a request that came, one sent, one blocked; its handle and words. */
    private fun someFriends(s: Store) {
        val day = 86_400_000L
        s.friends.change { FriendBook(FriendMe("sam.k", "anime at 2am"), listOf(Contact("k1", Bond.Friend, "dan.k", "Dan", 30, "nothing dubbed pls", since = 1_764_633_600_000, frame = "phoenix"), Contact("k2", Bond.Received, "mei", "Mei", 40, at = 3 * day),
            Contact("k3", Bond.Sent, "kai", at = 2 * day), Contact("k4", Bond.Blocked, "eve", "Eve", 12))) }
    }
    private var navHere: Nav? = null
    /** The profile's friends: on a phone and in a wide window, in a long language and a short one; adding at the top. What friends see on its own page. */
    @Test fun friendsPage() {
        fun ComposeUiTest.wait() { repeat(10) { Thread.sleep(60); waitForIdle() } }
        for (code in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 1500.dp; phone = true } else area = 1100.dp to 1300.dp
            look("friends-page-$code-${if (wide) "wide" else "phone"}", 0, { s, nav ->
                runBlocking { Lang.use(code) }; someFriends(s); wait()
                onNodeWithText("Dan").assertExists(); onNodeWithText(tr("Friend requests")).assertExists()
                // One field for a handle or a code, this profile's handle above it, its code a press away.
                onNodeWithText(tr("Handle or 6-digit code")).assertExists(); onNodeWithText("@sam.k").assertExists(); onNodeWithText(tr("Show my code")).assertExists()
                // Declining asks first, and offers to block.
                onNodeWithContentDescription(tr("Decline")).performClick(); wait()
                assertEquals(tr("Decline the request from {1}?", "Mei"), nav.sheet?.title); assertEquals(listOf(tr("Keep"), tr("Block"), tr("Decline")), nav.sheet!!.actions.map { it.first })
                nav.sheet!!.actions[2].second(); wait(); assertTrue(s.friends.book().received.isEmpty()); onNodeWithText(tr("Request declined")).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { FriendsPage(nav) } }
        }
        // Further down: the handle, the words, what friends see, those blocked.
        for (code in listOf("en", "ta")) runComposeUiTest {
            area = 390.dp to 1500.dp; phone = true
            look("friends-me-$code-phone", 0, { s, _ ->
                runBlocking { Lang.use(code) }; someFriends(s); wait()
                onNodeWithText(tr("What friends see")).assertExists(); onNodeWithText("@sam.k").assertExists(); onAllNodesWithText("anime at 2am").assertCountEquals(2) // the card, and the field
                onNodeWithText(tr("@{1} is yours. Your friends can find you with it.", "sam.k")).assertExists(); onNodeWithText("12/190").assertExists()
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Eve")); wait(); onNodeWithText(tr("Unblock")).assertExists()
            }) { _, nav -> FriendsMePage(nav) }
        }
        // A request as it comes: Accept, and a round key to decline.
        runComposeUiTest { area = 390.dp to 700.dp; phone = true
            look("friends-request", 0, { s, _ -> someFriends(s); wait(); onNodeWithContentDescription(tr("Decline")).assertExists()
                // A friend here, watching: a green dot, and what plays.
                s.friends.heard("k1", Friends.Presence(true, "One Piece · S1 E3", s.platform.now())); wait()
                onNodeWithText(tr("Watching {1}", "One Piece · S1 E3")).assertExists(); onNodeWithContentDescription(tr("Online now")).assertExists()
            }) { _, nav -> FriendsPage(nav) }
        }
        // On Home: friends here now, by their faces and what they watch; none here, no row. A face opens their page.
        for (code in listOf("en", "ta")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 360.dp; phone = true } else area = 1100.dp to 360.dp
            look("friends-online-$code-${if (wide) "wide" else "phone"}", 0, { s, nav ->
                runBlocking { Lang.use(code) }; someFriends(s)
                // Frames big and small, and none: each face the same circle, a frame only a ring of its colour (none reaches over a name).
                s.friends.change { it.copy(contacts = it.contacts + Contact("k5", Bond.Friend, "ann", "Ann", 50, frame = "mythic") + Contact("k6", Bond.Friend, "kai.x")) }; wait()
                for (k in frameKinds) if (!k.picture) assertTrue(frameTint(k.id).let { it != null && it != androidx.compose.ui.graphics.Color(0xCCFFFFFF) }, "${k.id}: a colour of its own")
                onNodeWithText(tr("Friends online")).assertDoesNotExist()
                s.friends.heard("k1", Friends.Presence(true, "One Piece · S1 E3", s.platform.now())); s.friends.heard("k5", Friends.Presence(true, null, s.platform.now()))
                // Gone quiet long ago, or away: not here.
                s.friends.heard("k6", Friends.Presence(true, null, s.platform.now() - QUIET - 1)); wait()
                onNodeWithText(tr("Friends online")).assertExists(); onNodeWithText("One Piece").assertExists(); onNodeWithText(tr("Online")).assertExists(); onNodeWithText("kai", substring = true).assertDoesNotExist()
                // A face opens their page.
                onNodeWithText("Dan").performClick(); wait(); assertEquals(Screen.Friend("k1"), nav.stack.lastOrNull())
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { Column(Modifier.padding(top = 20.dp)) { FriendsOnline(nav, if (wide) 28.dp else 20.dp) } } }
        }
        // An ask into a friend's watch party floats over the app: over the tabs on a phone, at the top right in a window; it stays until put aside.
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 700.dp
            look("friends-invite-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                someFriends(s); s.friends.invited("k1", "ABC234", "One Piece"); wait()
                onNodeWithText(tr("{1} invites you to watch {2}", "Dan", "One Piece")).assertExists(); onNodeWithText(tr("Join")).assertExists()
                val card = onNodeWithText(tr("{1} invites you to watch {2}", "Dan", "One Piece")).fetchSemanticsNode().boundsInRoot; val root = onRoot().fetchSemanticsNode().boundsInRoot
                if (wide) assertTrue(card.center.x > root.width * .6f && card.center.y < root.height * .3f, "top right: $card") else assertTrue(card.center.y > root.height * .7f, "over the tabs: $card")
                // With a remote: Join has the focus as it comes; right is Not now, and OK on it puts it aside.
                if (wide) { waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasText(tr("Join"))).fetchSemanticsNodes().isNotEmpty() }; wait(); wait()
                    runOnIdle { s.platform.onArrow!!(androidx.compose.ui.focus.FocusDirection.Right) }; wait()
                    onNodeWithContentDescription(tr("Not now")).assertIsFocused()
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; wait()
                    onNodeWithText(tr("{1} invites you to watch {2}", "Dan", "One Piece")).assertDoesNotExist(); assertTrue(s.friends.invites().isEmpty()) }
            }) { s, _ -> App(s) }
        }
        // A friend's page: their card, here and in a party of their own (ask to be let in), what they chose to show; nothing shown, a line saying so.
        for (code in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 1500.dp; phone = true } else area = 1100.dp to 1300.dp
            look("friend-page-$code-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                runBlocking { Lang.use(code) }; someFriends(s); wait()
                onNodeWithText(tr("{1} hasn't shared more yet.", "Dan")).assertExists(); onNodeWithText(tr("Start a watch party")).assertExists(); onNodeWithText(tr("Ask to join")).assertDoesNotExist()
                s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(shown = Shown("v1", 412, 88, listOf(ShownKind("Anime", .52f), ShownKind("Comedy", .21f), ShownKind("Drama", .12f)),
                    listOf(ShownTitle("Frieren", null, "Anime"), ShownTitle("Dandadan", null, "Anime"), ShownTitle("The Bear", null, "TV")), 14)) }) }
                s.friends.heard("k1", Friends.Presence(true, "One Piece · S1 E3", s.platform.now(), partyTag("XYZ789"))); wait()
                onNodeWithText(tr("Watching {1}", "One Piece · S1 E3")).assertExists(); onNodeWithText(tr("Ask to join")).assertExists()
                onNodeWithText("412").assertExists(); onNodeWithText(tr("Shared with friends").uppercase()).assertExists()
                // Further down, their list.
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Frieren")); wait(); onNodeWithText(tr("{1} titles", 14)).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { FriendPage(nav, "k1") } }
            // Its end: the list, and the friend's own lines (nickname, remove, block).
            look("friend-page-$code-${if (wide) "wide" else "phone"}-end", 0, { s, _ -> runBlocking { Lang.use(code) }; someFriends(s)
                s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(shown = Shown("v1", 412, 88, null, listOf(ShownTitle("Frieren", null, "Anime"), ShownTitle("Dandadan", null, "Anime")), 14)) }) }; wait(); onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(tr("Block"))); wait() }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { FriendPage(nav, "k1") } }
        }
        // A friend's line with a remote: right goes to its Message key, which is inside it; left back to the line.
        runComposeUiTest { area = 960.dp to 1400.dp; phone = false
            look("friends-message-key", 0, { s, _ -> someFriends(s); repeat(6) { Thread.sleep(60); waitForIdle() }
                val line = onAllNodes(hasClickAction() and hasText("Dan", substring = true))[0]
                line.requestFocus(); waitForIdle(); line.assertIsFocused()
                line.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
                val message = onAllNodesWithContentDescription(tr("Message"))[0]; message.assertIsFocused()
                message.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }; waitForIdle()
                onAllNodes(hasClickAction() and hasText("Dan", substring = true))[0].assertIsFocused()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides true) { FriendsPage(nav) } }
        }
        // This profile in a frame, under a computer's mouse: the ring round its line clear of the frame, and the line still in line with the card's others.
        runComposeUiTest { area = 1000.dp to 600.dp; phone = false
            look("friends-me-ring", 0, { s, _ -> someFriends(s); s.frames.earn(); s.frames.wear("phoenix"); repeat(6) { Thread.sleep(60); waitForIdle() }
                onNodeWithText("@sam.k").performMouseInput { moveTo(center) }; repeat(4) { Thread.sleep(50); mainClock.advanceTimeBy(100); waitForIdle() }
            }) { _, nav -> CompositionLocalProvider(LocalWide provides true) { FriendsPage(nav) } }
        }
        // A friend in a frame: on their page it stands free of the tile, whole, and moves (two moments differ).
        runComposeUiTest { mainClock.autoAdvance = false; area = 390.dp to 800.dp; phone = true
            var first: ImageBitmap? = null
            look("friend-page-framed", 0, { s, _ -> someFriends(s); s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(frame = "phoenix", picture = "cat") }) }
                repeat(4) { Thread.sleep(50); mainClock.advanceTimeBy(100); waitForIdle() }; first = onRoot().captureToImage()
                repeat(4) { Thread.sleep(50); mainClock.advanceTimeBy(250); waitForIdle() }
            }) { _, nav -> FriendPage(nav, "k1") }
            assertFalse(first!!.toPixelMap().let { a -> val b = onRoot().captureToImage().toPixelMap(); (0 until a.width step 3).all { x -> (0 until 260 step 3).all { y -> a[x, y] == b[x, y] } } }, "The friend's frame stood still")
        }
        // A frame is drawn whole there, as on the profile's own page, the room above and below as far as it reaches: the team's wings
        // spread to the card's sides (a phone's card is wide enough for their full form), none reaches the name below it.
        for (f in listOf("gold", "mythic", "founder", "moderator")) runComposeUiTest { area = 390.dp to 560.dp; phone = true
            look("friend-page-frame-$f", 0, { s, _ -> someFriends(s); s.keepTeam(mapOf("k1" to f), s.saved.profile, "me"); s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(frame = f) }) }; waitForIdle()
                val card = 390.dp - 40.dp; val d = cardFace(f, card)
                assertTrue(d * (1 + 2 * frameSpread(f, d).side) <= card - 16.dp + 0.5.dp, f)
                if (f in setOf("founder", "moderator")) assertTrue(d >= COMPACT_BELOW, "$f's wings were left off")
            }) { _, nav -> FriendPage(nav, "k1") }
        }
        // Nothing shared yet: the shape of it, faint.
        for (code in listOf("en", "ta")) runComposeUiTest { area = 390.dp to 800.dp; phone = true
            look("friend-page-empty-$code", 0, { s, _ -> runBlocking { Lang.use(code) }; someFriends(s); wait()
                onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(tr("Block"))); wait()
                onNodeWithText(tr("{1} hasn't shared more yet.", "Dan")).assertExists(); onNodeWithText(tr("Remove friend")).assertExists()
            }) { _, nav -> FriendPage(nav, "k1") }
        }
        // A chat: theirs on the left, this profile's on the right, a title as a card; none yet, a word to start.
        for (code in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 800.dp
            look("friend-chat-$code-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                runBlocking { Lang.use(code) }; someFriends(s); wait()
                onNodeWithText(tr("Say hi to {1}", "Dan")).assertExists()
                val now = s.platform.now(); val h = 3_600_000L
                s.friends.change { b -> b.copy(chats = mapOf("k1" to Chat(listOf(ChatLine("a", false, now - 26 * h, "you seen frieren yet??"), ChatLine("b", true, now - 26 * h + 60_000, "not yet, any good?"),
                    ChatLine("c", false, now - 2 * h, "so good. start tonight", SentTitle("Frieren: Beyond Journey's End", type = "Anime", year = 2023)), ChatLine("d", false, now - 2 * h + 30_000, "ep 1 hits hard"),
                    ChatLine("e", true, now - 60_000, "ok ok, party at 9?")), read = now - 2 * h))) }
                s.friends.heard("k1", Friends.Presence(true, null, now)); wait()
                onNodeWithText("ok ok, party at 9?").assertExists(); onNodeWithText("Frieren: Beyond Journey's End").assertExists(); onNodeWithText(tr("Online now")).assertExists()
                assertEquals(0, s.friends.book().unread, "read while open")
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ChatPage(nav, "k1") } }
        }
        // A chat with more: a moment, a reply, reactions, read; a party planned, to answer.
        for (code in listOf("en", "ta")) runComposeUiTest { area = 390.dp to 900.dp; phone = true
            look("friend-chat-more-$code", 0, { s, _ ->
                runBlocking { Lang.use(code) }; someFriends(s); val now = s.platform.now(); val h = 3_600_000L
                val plan = Plan("p1", "k1", SentTitle("Dandadan", type = "Anime"), now + 5 * h, listOf("me", "k5"), mapOf("k5" to Rsvp.Going))
                s.friends.change { b -> b.copy(contacts = b.contacts + Contact("k5", Bond.Friend, "ann", "Ann", 50), plans = mapOf("p1" to plan), chats = mapOf("k1" to Chat(listOf(
                    ChatLine("a", false, now - 3 * h, "the fight at this part", SentTitle("Frieren", type = "Anime"), moment = Moment(1, 3, null, "d", 754_000), myReact = "🔥"),
                    ChatLine("b", true, now - 3 * h + 60_000, "STOP no spoilers", reply = "a", theirReact = "😂"),
                    ChatLine("c", false, now - h, "", SentTitle("Dandadan", type = "Anime"), plan = "p1")), read = now, seen = now - 3 * h + 60_000))) }; wait()
                onNodeWithText(tr("Watch from here")).assertExists(); onNodeWithText(tr("Seen")).assertExists(); onNodeWithText(tr("Going")).assertExists(); onNodeWithText(tr("{1} going", 1)).assertExists()
            }) { _, nav -> ChatPage(nav, "k1") }
        }
        // Planning one: what, when, who.
        for (code in listOf("en", "zh")) runComposeUiTest { area = 390.dp to 1300.dp; phone = true
            look("friend-plan-$code", 0, { s, _ -> runBlocking { Lang.use(code) }; someFriends(s); s.toggleSaved(Title("Frieren", "u", "s", type = "Anime")); wait()
                onNodeWithText(tr("Plan a watch party")).assertExists(); onNodeWithText(tr("Ask {1} friends", 1)).assertExists(); onNodeWithText("Frieren").assertExists()
            }) { _, nav -> PlanPartyPage(nav, null, "k1") }
        }
        // On Home: planned, and what friends like.
        runComposeUiTest { area = 390.dp to 760.dp; phone = true
            look("friends-home-rows", 0, { s, _ -> someFriends(s); val now = s.platform.now()
                s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(shown = Shown("v", list = listOf(ShownTitle("Frieren"), ShownTitle("Dandadan")))) } + Contact("k5", Bond.Friend, "ann", "Ann", 50, shown = Shown("w", list = listOf(ShownTitle("Frieren"), ShownTitle("The Bear")))),
                    plans = mapOf("p1" to Plan("p1", "", SentTitle("Frieren"), now + 2 * 3_600_000, listOf("k1", "k5"), mapOf("k1" to Rsvp.Going)),
                    "p2" to Plan("p2", "k1", SentTitle("Daughter of the Emperor Who Was Reborn as a Villain (2025)"), now + 26 * 3_600_000, listOf("me")))) }; wait()
                onNodeWithText(tr("Watch parties planned")).assertExists(); onNodeWithText(tr("Your friends like")).assertExists(); onNodeWithText(tr("{1} and {2} more", "Ann", 1)).assertExists()
                // Side by side, the same height, whatever their titles.
                assertEquals(onNodeWithText(tr("Call off")).fetchSemanticsNode().boundsInRoot.bottom, onNodeWithText(tr("Going")).fetchSemanticsNode().boundsInRoot.bottom, .5f)
                // A remote reaches Call off (it takes the focus), and OK on it asks first.
                onNodeWithText(tr("Call off")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); wait()
                onNodeWithText(tr("Call off")).assertIsFocused()
                onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }; wait()
                assertEquals(tr("Call off {1}?", "Frieren"), navHere!!.sheet?.title)
            }) { _, nav -> navHere = nav; Column(Modifier.padding(top = 20.dp)) { PlansRow(nav, 20.dp); FriendPicks(nav, 20.dp) } }
        }
        // Which friend rows Home has: planned parties only at first; one turned on, moved up.
        runComposeUiTest { area = 390.dp to 900.dp; phone = true
            look("friends-home-choose", 0, { s, _ -> someFriends(s); wait()
                assertEquals(listOf(FriendRow.Plans), s.friends.book().me.rows())
                onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(tr("Where on Home"))); wait()
                onNodeWithText(tr("Friends on Home")).assertExists(); onNodeWithText(tr("Your friends like")).assertExists()
                onNodeWithText(tr("Home's other rows are put in order in Settings, Appearance, Home rows")).assertExists()
                onNodeWithText(tr("Your friends like")).performClick(); wait()
                onAllNodesWithContentDescription(tr("Move up"))[2].performClick(); wait()
                assertEquals(listOf(FriendRow.Plans, FriendRow.Picks), s.friends.book().me.rows())
                onNodeWithText(tr("Where on Home")).performClick(); wait()
                assertEquals(RowsAt.entries.size, navHere!!.sheet?.actions?.size)
            }) { _, nav -> navHere = nav; FriendsMePage(nav) }
        }
        // On a title's page: watched along with a friend, who is ahead.
        runComposeUiTest { area = 390.dp to 200.dp; phone = true
            look("friends-along", 0, { s, _ -> someFriends(s); s.friends.change { b -> b.copy(alongs = WatchAlong("k1", SentTitle("Frieren"), "S1 E2", "S1 E5", 1, 5).let { mapOf(it.id to it) }) }; wait()
                onNodeWithText(tr("Watching along with {1}", "Dan")).assertExists(); onNodeWithContentDescription(tr("Watch together")).assertExists()
            }) { _, nav -> AlongBand(nav, Title("Frieren", "u", "s"), Modifier.padding(16.dp)) }
        }
        // What friends watched lately, on Home; and on a friend's page, with a key to their chat.
        runComposeUiTest { area = 390.dp to 420.dp; phone = true
            look("friends-watched-phone", 0, { s, _ -> someFriends(s)
                s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(shown = Shown("v", // One Piece twice, as watched from two sources (an app before this sends it so): once on the row, no crash of keys.
                recent = listOf(ShownWatch("One Piece", null, "Anime", "S1 E3", s.platform.now() - 3_600_000), ShownWatch("One Piece", null, "Anime", "S1 E2", s.platform.now() - 2 * 3_600_000), ShownWatch("The Bear", null, "TV", "S2 E1", s.platform.now() - 30 * 3_600_000)))) }) }; wait()
                onNodeWithText(tr("Friends watched lately")).assertExists(); onNodeWithText("Dan · S1 E3").assertExists(); onNodeWithText("Dan · S1 E2").assertDoesNotExist()
            }) { _, nav -> Column(Modifier.padding(top = 20.dp)) { FriendsWatched(nav, 20.dp) } }
        }
        runComposeUiTest { area = 390.dp to 800.dp; phone = true
            look("friend-page-recent-phone", 0, { s, _ -> someFriends(s)
                s.friends.change { b -> b.copy(contacts = b.contacts.map { c -> if (c.key != "k1") c else c.copy(shown = Shown("v", recent = listOf(ShownWatch("One Piece", null, "Anime", "S1 E3", s.platform.now() - 3_600_000)))) },
                    chats = mapOf("k1" to Chat(listOf(ChatLine("a", false, s.platform.now(), "hey"))))) }; wait()
                onNodeWithText(tr("Message") + " · 1").assertExists(); onNodeWithText(tr("Watched lately")).assertExists(); onNodeWithText("S1 E3 · " + tr("{1} h ago", 1)).assertExists()
            }) { _, nav -> FriendPage(nav, "k1") }
        }
        // A friend asking to be let into this profile's party floats like an ask in: Let in, or not now.
        runComposeUiTest { area = 390.dp to 800.dp; phone = true
            look("friends-knock-phone", 0, { s, _ ->
                someFriends(s); s.party.enter("ABCD2345", "Sam", 20); s.friends.knocked("k1"); wait()
                onNodeWithText(tr("{1} wants to join your watch party", "Dan")).assertExists(); onNodeWithText(tr("Let in")).assertExists()
                onNodeWithContentDescription(tr("Not now")).performClick(); wait()
                onNodeWithText(tr("{1} wants to join your watch party", "Dan")).assertDoesNotExist(); assertTrue(s.friends.knocks().isEmpty())
            }) { s, _ -> App(s) }
        }
        // A request waiting: a dot on the profile's picture at the top, wherever the app is; none once there is none.
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 700.dp
            look("friends-dot-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                someFriends(s); wait(); onNodeWithContentDescription(tr("Friend requests")).assertExists()
                // Messages not read too: how many on it, and said so.
                s.friends.change { it.copy(chats = mapOf("k1" to Chat((1..3).map { i -> ChatLine("m$i", false, s.platform.now() + i, "hi") }))) }; wait()
                onNodeWithContentDescription(tr("{1} unread messages", 3) + ", " + tr("Friend requests")).assertExists()
                s.friends.change { it.copy(contacts = it.contacts.filter { c -> c.bond != Bond.Received }) }; wait()
                onNodeWithContentDescription(tr("{1} unread messages", 3)).assertExists()
                s.friends.change { it.copy(chats = emptyMap()) }; wait()
                onNodeWithContentDescription(tr("Friend requests")).assertDoesNotExist(); onNodeWithContentDescription(tr("{1} unread messages", 3)).assertDoesNotExist()
            }) { s, _ -> App(s) }
        }
        // How many, on the picture: messages not read and a request.
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 300.dp; phone = true } else area = 1100.dp to 300.dp
            look("friends-dot-count-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                someFriends(s); s.friends.change { it.copy(chats = mapOf("k1" to Chat((1..3).map { i -> ChatLine("m$i", false, s.platform.now() + i, "hi") }))) }; wait()
                onNodeWithContentDescription(tr("{1} unread messages", 3) + ", " + tr("Friend requests")).assertExists()
            }) { s, _ -> App(s) }
        }
        // Its top: the card as friends see it.
        for (code in listOf("en", "zh", "ta")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("friends-me-$code-top", 0, { s, _ -> runBlocking { Lang.use(code) }; someFriends(s); wait(); onNodeWithText(tr("Your handle")).assertExists() }) { _, nav -> FriendsMePage(nav) }
        }
        runBlocking { Lang.use("en") }
    }
    /** The profile's own page on a phone and in a wide window, in a long language and a short one; what the picture at the top offers, both ways. */
    @Test fun profilePage() {
        fun ComposeUiTest.wait() { repeat(12) { Thread.sleep(60); waitForIdle() } }
        for (code in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 2600.dp; phone = true } else area = 1100.dp to 2000.dp
            look("profile-page-$code-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                runBlocking { Lang.use(code) }; family(s); watchedSome(s); wait()
                assertEquals(142 * 3_600_000L + 120_000, s.watchedMs(s.profile.id))
                onNodeWithText(if (wide) tr("{1} h {2} min", 142, 2) else "142").assertExists(); onNodeWithText(if (wide) tr("Time watched") else tr("Hours watched")).assertExists(); onNodeWithText(tr("Completed")).assertExists()
                // Settings and the other profiles as icons at the top, the picture changes this one, friends under the name.
                onNodeWithContentDescription(tr("Switch profile")).assertExists(); onNodeWithContentDescription(tr("Settings")).assertExists(); onNodeWithContentDescription(tr("Edit profile")).assertExists()
                onNodeWithText(tr("Friends") + " · 0").assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ProfilePage(nav) } }
        }
        // Further down: the collections, what is read, the music.
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 700.dp
            look("profile-page-en-${if (wide) "wide" else "phone"}-down", 0, { s, _ ->
                family(s); watchedSome(s); wait(); onRoot().performMouseInput { moveTo(center); scroll(if (wide) 60f else 80f) }; wait()
                assertEquals(if (wide) 2 else 1, onAllNodesWithText("Weekend").fetchSemanticsNodes().size, "its row, and its card in Lists; on a phone the card alone"); onNodeWithText("Reading").assertExists(); onNodeWithText("Played lately").assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ProfilePage(nav) } }
        }
        // At the end: what it leans to, its lists as cards, and the trackers by their marks, those not signed in to together.
        for (code in listOf("en", "ta")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 900.dp
            look("profile-page-$code-${if (wide) "wide" else "phone"}-panels", 0, { s, _ ->
                runBlocking { Lang.use(code) }; family(s); watchedSome(s); wait()
                onNodeWithText(tr("{1} more to connect", Tracker.entries.size)).performScrollTo(); wait()
                onNodeWithText(tr("Connected").uppercase()).assertExists(); onNodeWithText(Tracker.entries.joinToString(", ") { it.label }).assertExists()
                // A list's card with the focus: its ring whole, not cut by the row that scrolls.
                onNodeWithContentDescription(tr("My list")).requestFocus(); wait()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ProfilePage(nav) } }
        }
        // Back from a page opened from it (Trackers), it is where it was, not at the top again.
        runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("profile-page-back", 0, { s, _ ->
                family(s); watchedSome(s); wait(); val nav = shownNav!!; nav.push(Screen.Me); wait()
                onNodeWithText(tr("{1} more to connect", Tracker.entries.size)).performScrollTo(); wait()
                val at = onNodeWithText(tr("{1} more to connect", Tracker.entries.size)).fetchSemanticsNode().boundsInRoot.top
                onNodeWithText(tr("{1} more to connect", Tracker.entries.size)).performClick(); wait()
                assertEquals(Part.Trackers, (nav.stack.last() as Screen.Setting).page); nav.pop(); wait()
                assertEquals(at, onNodeWithText(tr("{1} more to connect", Tracker.entries.size)).fetchSemanticsNode().boundsInRoot.top, 1f)
            }) { s, _ -> App(s) }
        }
        // Settings from the profile's gear, with no fade between pages (light graphics): its own ground, nothing of the page beneath
        // showing through (Discord: Mahdi); and in Arabic its name on one line, the titles' letters not drawn closer there.
        for (code in listOf("en", "ar")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; beneath = Color.Magenta
            look("profile-settings-$code", 0, { s, _ ->
                runBlocking { Lang.use(code) }; family(s); s.setPrefs { it.copy(graphics = Graphics.Light) }; wait()
                val nav = shownNav!!; nav.push(Screen.Me); wait()
                onNodeWithContentDescription(Tab.Settings.label).performClick(); wait()
                assertEquals(Screen.AllSettings, nav.stack.last())
                val img = onRoot().captureToImage().asSkiaBitmap()
                assertNotEquals(Color.Magenta.toArgb(), img.getColor(3, 3), "Settings over the profile paints its own ground")
                val name = onNodeWithText(tr("Settings")).fetchSemanticsNode().boundsInRoot.height
                assertTrue(name < with(density) { 40.sp.toPx() } * 1.5f, "\"${tr("Settings")}\" on one line")
                val at = if (code == "en") null else androidx.compose.ui.text.intl.LocaleList(code)
                assertEquals(if (code == "ar") 0f else -0.8f, Type(androidx.compose.ui.text.font.FontFamily.Default, androidx.compose.ui.text.font.FontFamily.Default, Color.White, Color.Gray, at).hero.letterSpacing.value)
            }) { s, _ -> App(s) }
        }
        runBlocking { Lang.use("en") }
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 640.dp
            look("profile-menu-${if (wide) "wide" else "phone"}", 0, { s, _ -> family(s); s.enter(s.profile.id); wait(); shownNav!!.openProfile(s); wait()
                onNodeWithText("View my profile").assertExists(); onNodeWithText("Switch profile").assertExists(); onNodeWithText("Kids").assertExists()
            }) { s, _ -> App(s) }
        }
    }
    @Test fun profilePages() {
        fun ComposeUiTest.wait() { repeat(12) { Thread.sleep(60); waitForIdle() } }
        runComposeUiTest { look("profiles", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) } }
        runComposeUiTest { look("profiles-pin", 0, { s, _ -> family(s); wait(); onNodeWithText("Ann").assertExists(); onAllNodes(hasClickAction())[1].performClick(); wait(); onNodeWithText("1").performClick(); onNodeWithText("2").performClick(); wait() }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // A wrong PIN: said in the card every error has, in the room kept for it (the keys don't move).
        runComposeUiTest { look("profiles-pin-wrong", 0, { s, _ -> family(s); wait(); onAllNodes(hasClickAction())[1].performClick(); wait()
            val before = onNodeWithText("1").fetchSemanticsNode().boundsInRoot
            for (k in listOf("9", "9", "9", "9")) onNodeWithText(k).performClick(); wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed(); assertEquals(before, onNodeWithText("1").fetchSemanticsNode().boundsInRoot)
        }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // Typed on a keyboard (a computer's, a remote's numbers): each digit counts, as pressed.
        runComposeUiTest { look("profiles-pin-keys", 0, { s, _ -> family(s); wait(); onAllNodes(hasClickAction())[1].performClick(); wait()
            assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().all { n -> n.boundsInRoot.top > 230 }, "the focus is still on the profile pressed, not in the pad")
            onRoot().performKeyInput { repeat(4) { pressKey(androidx.compose.ui.input.key.Key.Nine) } }; wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed()
        }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // From the profile menu: a locked profile's PIN, typed on a keyboard (the menu kept the focus from the pad).
        runComposeUiTest { look("profile-menu-pin", 0, { s, _ -> family(s); s.enter(s.profiles[0].id); wait(); NavHolder.nav!!.profileMenu = Unit; wait()
            onNodeWithText("Ann").performClick(); wait()
            onRoot().performKeyInput { repeat(4) { pressKey(androidx.compose.ui.input.key.Key.Nine) } }; wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed()
        }) { s, _ -> App(s) } }
        runComposeUiTest { look("profile-edit", 0, { s, _ -> family(s); wait() }) { s, nav -> if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) } }
        runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); look("profiles-pink", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { look("profiles-whole", 0, { s, _ -> family(s); wait() }) { s, _ -> App(s) } }
    }
    private fun ComposeUiTest.party(name: String, host: Boolean, media: Boolean, at: Long = 60_000, link: Boolean = false, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) = look(name, at, { s, nav ->
        s.party.enter("ABCD2345", "Sam", 20)
        val fake = s.platform as Fake; val now = System.currentTimeMillis()
        val m = if (media) ""","media":${s.partyMedia(t.copy(source = s.sources[0].id), Episode("Pilot", 1, 2, "2", null, null, null), false)!!.json()}""" else ""
        fake.hear("""{"t":"room","you":"a","host":"${if (host) "a" else "b"}","everyone":false,"hostIdle":false,"m":1,"playing":true,"pos":60,"at":$now,"waiting":${if (media) "[\"c\"]" else "[]"},"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true},{"id":"c","name":"Lee","avatar":45,"ready":false,"watching":true,"slow":true}]$m${if (link) ""","link":{"m":1,"name":"Server 1","url":"https://cdn.example/v.m3u8"}""" else ""}}""")
        fake.hear("""{"t":"chats","list":[{"n":1,"from":"b","name":"Ann","avatar":30,"x":"Ready when you are","at":$now},{"n":2,"from":"a","name":"Sam","avatar":20,"x":"Popcorn first, one minute","at":$now}]}""")
        repeat(4) { Thread.sleep(60); waitForIdle() }
        more(s, nav)
    }, content)
    /**
     * A TVBox link, from the box it is pasted in to its titles: said to be one, its services looked at, named by the link and
     * renamed there, then its folder with its filters and a title's page. Its services are a server of this test's own.
     */
    @Test fun tvBoxPages() {
        val http = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); val o = "http://127.0.0.1:${http.address.port}"
        fun vod(i: Int) = """{"vod_id":$i,"vod_name":"${listOf("庆余年 第二季", "玫瑰的故事", "繁花", "狐妖小红娘")[i % 4]}${if (i < 4) "" else " $i"}","type_name":"国产剧","vod_year":"2024","vod_douban_score":"8.1","vod_time":"2026-12-24 10:00:$i","vod_remarks":"更新至第12集","vod_actor":"张若昀,李沁","vod_content":"范闲假死之后回到京都。","vod_play_from":"m3u8","vod_play_url":"${(1..12).joinToString("#") { "第${it}集\$$o/v/$i/$it.m3u8" }}"}"""
        http.createContext("/") { x ->
            val q = java.net.URLDecoder.decode(x.requestURI.rawQuery.orEmpty(), "UTF-8")
            val text = if (x.requestURI.path == "/tv") """{"sites":[{"key":"a","name":"豪华","type":1,"api":"$o/api.php/provide/vod/"},{"key":"j","name":"程序","type":3,"api":"csp_X"},]}"""
                else if ("ac=list" in q) """{"total":900,"class":[{"type_id":1,"type_pid":0,"type_name":"电视剧"},{"type_id":2,"type_pid":1,"type_name":"国产剧"},{"type_id":3,"type_pid":1,"type_name":"韩剧"}],"list":[]}"""
                else (if ("wd=" in q) listOf(0) else if ("ids=" in q) listOf(q.substringAfter("ids=").toInt()) else (0 until 20).toList()).let { l -> """{"page":1,"pagecount":3,"total":${if ("year=" in q) 40 else 900},"list":[${l.joinToString(",") { vod(it) }}]}""" }
            val b = text.encodeToByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) }
        }
        http.executor = java.util.concurrent.Executors.newFixedThreadPool(4); http.start()
        try { for (way in listOf("words", "en-tv", "ta-phone", "zh-phone")) {
            val lang = way.substringBefore('-'); val small = way.endsWith("phone")
            fun use() = runBlocking { if (lang == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(lang) }
            fun sized() { if (small) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 540.dp }
            val all = TreeSetOf()
            fun ComposeUiTest.gather() { if (lang == "words") onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (Regex("TVBox link|services answer").containsMatchIn(x.text) && !x.text.contains("«")) all += x.text } }
            use(); sized()
            runComposeUiTest { look("tvbox-box-$way", 0, { _, _ -> use(); waitForIdle(); waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(tr("Add as a source")).fetchSemanticsNodes().isNotEmpty() }; onNodeWithText(tr("TVBox link")).assertExists(); assertTrue(onAllNodesWithText(tr("Films")).fetchSemanticsNodes().isEmpty()); assertTrue(onAllNodesWithText(tr("Look at this site")).fetchSemanticsNodes().isEmpty()); gather() }) { _, nav ->
                CompositionLocalProvider(LocalWide provides !small) { Box(Modifier.fillMaxSize()) { AddPanel(remember { Adding(link = "$o/tv") }, nav, Modifier) } } } }
            sized()
            runComposeUiTest { look("tvbox-looked-$way", 0, { s, _ -> use(); assertNull(s.websites.look("$o/tv"))
                waitUntil(timeoutMillis = 20_000) { s.websites.looking?.map != null }; waitForIdle(); gather()
                val l = s.websites.looking!!; assertTrue(l.map!!.works); assertEquals("TVBox 127.0.0.1", l.name.text.toString())
            }) { _, nav -> CompositionLocalProvider(LocalWide provides !small) { ExtensionsScreen(remember { Screen.Extensions(Kind.Websites) }, nav) } } }
            val site = MediaServer("site-tv", ServerKind.Website, "TVBox anbox118", "$o/tv", site = SiteMap(works = true, rows = TvBox.rows("$o/tv"), api = TvBox.API, boxes = listOf(BoxService("豪华", "$o/api.php/provide/vod/", true, 900))))
            for (page in listOf("folder", "title")) { sized()
                runComposeUiTest { var folder by mutableStateOf<Category?>(null); var d by mutableStateOf<Details?>(null)
                    look("tvbox-$page-$way", 0, { s, _ -> use(); runBlocking { s.keepServer(site, null); val shelf = s.library.shelf(s.sources.first { it.server == site.id }); folder = shelf.categories().first(); d = shelf.details(shelf.search("庆余年").first()) }
                        waitForIdle(); waitUntil(timeoutMillis = 15_000) { onAllNodes(hasText("庆余年", substring = true)).fetchSemanticsNodes().isNotEmpty() }; repeat(4) { Thread.sleep(80); waitForIdle() } }) { s, nav ->
                        val f = folder; val x = d
                        if (f != null && x != null) CompositionLocalProvider(LocalWide provides !small) { if (page == "folder") CategoryScreen(remember { Screen.InCategory(s.sources.first { it.server == site.id }, f) }, nav) else DetailsScreen(remember { Screen.DetailsOf(x.title).also { it.details = x } }, nav) } } }
            }
            assertEquals(emptySet(), all, "Not in the languages")
        } } finally { http.stop(0); Lang.words = emptyMap(); runBlocking { Lang.use("en") } }
    }
    /** What isn't in the languages yet stands out: only names may be without their marks. */
    @Test fun unsaid() {
        Lang.words = spoken.associateWith { "«$it»" }
        try {
            val all = TreeSetOf()
            fun ComposeUiTest.gather() { onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) } }
            val parts = Part.entries; val kinds = Kind.entries
            // Frames move: their clock is held, or the screen is never still.
            for (c in 0 until 12 + parts.size + kinds.size + 9) runComposeUiTest { if (c == 17 + parts.size + kinds.size) mainClock.autoAdvance = false; look("unsaid", 0, { _, _ -> gather() }) { s, n ->
                when {
                    c == 0 -> SettingsScreen(n); c == 1 -> PlayerSettings(n); c == 2 -> SyncPage(n); c == 3 -> TrackersPage(n); c == 4 -> App(s); c == 5 -> ProfilesScreen(n); c == 6 -> EditProfile(null, n)
                    c == 7 -> ExploreScreen(n); c == 8 -> LibraryScreen(n); c == 9 -> SearchScreen(n); c == 10 -> SourcePicker(n); c == 11 -> ExploreFindScreen(remember { Screen.ExploreFind(Exploring.Films) }, n)
                    c < 12 + parts.size -> SettingPage(parts[c - 12], n)
                    c < 12 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions(kinds[c - 12 - parts.size]) }, n)
                    c == 12 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions() }, n)
                    c == 13 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions().also { it.tab = Pane.Updates } }, n)
                    c == 14 + parts.size + kinds.size -> { LaunchedEffect(Unit) { family(s); watchedSome(s) }; ProfilePage(n) }
                    c == 15 + parts.size + kinds.size -> { LaunchedEffect(Unit) { someFriends(s) }; FriendsPage(n) }
                    c == 16 + parts.size + kinds.size -> { LaunchedEffect(Unit) { someFriends(s) }; FriendsMePage(n) }
                    c == 17 + parts.size + kinds.size -> { LaunchedEffect(Unit) { framed(s) }; Box { FramesPage(n); NewFrameCard(n) } }
                    // A computer's window stopped (Fault.kt): both pages.
                    c == 19 + parts.size + kinds.size -> FaultPage(Fault(FaultKind.Wrong, "report"), {}, {}, { true }, {})
                    c == 20 + parts.size + kinds.size -> FaultPage(Fault(FaultKind.Updated, "report"), {}, {}, { true }, {})
                    else -> { LaunchedEffect(Unit) { s.discovery.open() }; s.discovery.offers.firstOrNull()?.let { OfferScreen(remember { Screen.Offered(it.key) }, n) } }
                }
            } }
            val names = "1x 4K 1080p Aa NSFW AniList Apache-2.0 Vega Yorin Discord C L LNReader smbj Cinemeta CloudStream Emby FFmpeg Jellyfin Plex WebDAV Subsonic Audius LRCLIB MusicBrainz GPL-3.0 LGPL-2.1 MPL-2.0 TorrServer anacrolix/torrent mpv LGPL OpenJDK libffi MIT AGPL-3.0 Mangayomi Media3 MyAnimeList NewPipeExtractor NextLib Nuvio OpenSubtitles P S Simkl SkyStream Stremio SubDL SubSource TMDB Trakt".split(" ") + listOf("A", "D", "K", "N", "O", /* a media server's initial */ "J", "E", "KokoTV", /* keys, as on a keyboard */ "F", "M", /* debrid services, by their names and initials */ "Real-Debrid", "AllDebrid", "TorBox", "R", "T", /* resolvers, by their names, and where one of one's own is written */ "AdGuard", "Cloudflare", "Google", "Quad9", "OpenDNS", "https://…/dns-query", "DramaCool", "AniWave", "NetMirror", "OneTouch", "Bilibili", "AsiaFlix", "EN", "ZH", "HI", "TH", "Repos-db.json list", "Repo.json list", "1", "Bouncy Castle", "cheerio, htmlparser2, dayjs, noble-ciphers", "edge-tts (its Read aloud stamp, ported)", "Yorin's media prelude", "LGPL-3.0", "Anime titles and pictures", "Compose and Compose Multiplatform", "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools", "SkyStream's CloudStream engine, by Akash", "This product uses the TMDB API but is not endorsed or certified by TMDB", /* Trakt's, as it asks for it word for word */ "Streamlah uses Trakt but is not endorsed or certified by Trakt", "simkl.com", "myanimelist.net", /* where downloads are kept, as the system writes it */ "/tmp/none/downloads")
            // The profile page's: the person's name and their titles'.
            val theirs = listOf("Dan", "Mei", "Eve", "@dan.k", "@mei", "@kai", "@eve", "@sam.k", /* the trackers not signed in to, by name */ "Trakt, Simkl, AniList, MyAnimeList, TMDB", "anime at 2am", "nothing dubbed pls", "Sam", "One Piece", "Queen of Tears", "Dune: Part Two", "Frieren", "Weekend", "Lord of the Mysteries", "Ocean Eyes", "Lovers Rock", "Billie", "TV Girl", "Late night")
            // Languages by their own names ("English", "日本語"), as the Browser's Translate pages into says the one chosen.
            val tongues = googleLanguages.map { it.own } + appLanguages.values
            // The built-in collection's rows and folders, by its own names: on Explore only where it was read before the page was looked at.
            val collected = runBlocking { unpackNuvio(com.streamlah.res.Res.readBytes("files/nuvio/collection.txt").decodeToString()) }.orEmpty().flatMap { row -> listOf(row.name) + row.folders.map { it.name } }
            assertTrue(collected.isNotEmpty())
            assertEquals(emptySet(), all - names.toSet() - theirs.toSet() - tongues.toSet() - collected.toSet(), "Not in the languages: put these in tr()")
        } finally { Lang.words = emptyMap() }
    }
    private fun TreeSetOf() = java.util.TreeSet<String>()

    /**
     * The import's page (Mihon's, Kototoro's): what the backup holds (sources to install, one not found, its NSFW titles and what becomes of
     * them), the import under way, and what it did; every word in the languages, and in Tamil and Chinese on a phone for their length.
     */
    @Test fun mihonImportPage() {
        fun ComposeUiTest.unsaidNow() = onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().flatMap { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text }.filter { x -> "«" !in x && x.any { c -> c.isLetter() } } }
        fun manga(t: String, src: String, read: Int, cat: List<String> = emptyList()) = MihonBackup.Manga(src, "/$t", t, null, true, 0, (1..read).map { MihonBackup.Chapter("/$t/$it", "Chapter $it", true, 0, it.toFloat()) }, cat, emptyMap())
        val b = MihonBackup(listOf(manga("Solo", "9", 12, listOf("Reading")), manga("Tower", "9", 30, listOf("Reading", "Later")), manga("Gone", "77", 2)), listOf("Reading", "Later"), mapOf("9" to "Asura Scans", "77" to "Bato.to"), emptyList())
        val nsfw = MihonBackup(listOf(manga("Night", "5", 4)), b.categories, mapOf("5" to "Hentai Source"), emptyList())
        val plan = Store.MihonPlan(b, listOf(Repo("k", "Keiyoushi", manga = true) to PluginInfo("asura", "Tachiyomi: Asura Scans", "a.apk")), 0, nsfw, listOf("Bato.to"))
        // Kototoro's: every kind, how far instead of chapters, and a title of a source only it has.
        val k = MihonBackup(b.manga + manga("Frieren", "ANIYOMI_5", 3) + manga("Light", "TSUNDOKU_7", 0) + manga("Drama", "CLOUDSTREAM_a_Kisskh", 0) + manga("Own", "READMANGA_RU", 0).copy(place = KotoPlace(1, 0, .5f, 4)),
            b.categories, b.sources + mapOf("ANIYOMI_5" to "AniSite", "TSUNDOKU_7" to "Novel Site", "CLOUDSTREAM_a_Kisskh" to "Kisskh", "READMANGA_RU" to "ReadManga"), emptyList(), app = "Kototoro")
        val koto = Store.MihonPlan(k, plan.install, 0, nsfw, listOf("Bato.to"))
        for (way in listOf("words", "en", "ta-phone", "zh-phone")) for (phase in listOf("review", "kototoro", "working", "done")) runComposeUiTest {
            val lang = way.substringBefore("-phone")
            fun use() = runBlocking { if (lang == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(lang) }
            // Tall enough for the whole page to be drawn, every word of it there to be found.
            use(); if (way.endsWith("phone")) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 1500.dp
            val m = MihonImport(if (phase == "kototoro") koto else plan, true)
            when (phase) {
                "working" -> { m.phase = MihonPhase.Working; m.installed = listOf("Asura Scans"); m.counts.library = true; m.counts.mine = 2; m.counts.opening = 1 to 2; m.kept = 1 }
                "done" -> { m.phase = MihonPhase.Done; m.kept = 1; with(m.counts) { library = true; done = true; mine = 2; lists = 3; reading = 2; chapters = 42; missing = listOf("Bato.to"); unopened = 1 } }
            }
            val all = TreeSetOf()
            look("mihon-$phase-$way", 0, { st, _ -> use(); runOnIdle { st.mihon = m }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { st, n ->
                CompositionLocalProvider(LocalWide provides !way.endsWith("phone")) { if (st.mihon != null) MihonImportPage(n) } }
            try {
                if (phase == "kototoro") {
                    if (lang == "words") all.addAll(unsaidNow())
                    onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("ReadManga", substring = true)); waitForIdle(); shot("mihon-kototoro-$way-2")
                }
                if (lang == "words") {
                    all.addAll(unsaidNow())
                    assertEquals(emptySet(), all - setOf("Asura Scans", "Bato.to", "ReadManga"), "Not in the languages: put these in tr()")
                } else if (way == "en") when (phase) {
                    "kototoro" -> { onNodeWithText("1 titles that Streamlah can't open").assertExists(); onNodeWithText("Keep them in my library").assertExists(); onNodeWithText("From sources only the other app has: ReadManga").assertExists() }
                    "review" -> { onNodeWithText("Install 1 and import").assertExists(); onNodeWithText("1 NSFW titles").assertExists(); onNodeWithText("Keep them for my private space").assertExists(); onNodeWithText("Bato.to").assertExists() }
                    "working" -> { onNodeWithText("Opening your titles at their sources, 1 of 2").assertExists(); onNodeWithText("Kept for your private space").assertExists() }
                    else -> { onNodeWithText("Your library is here").assertExists(); onNodeWithText("Open My list").assertExists(); onNodeWithText("42").assertExists() }
                }
            } finally { Lang.words = emptyMap() }
        }
    }

    /**
     * Share setup (its two tabs), a kind's panel and a part of the settings', only a category's sources, only the theme, and a shared
     * set opened, with settings and taken: a set's list here already says so, a new one is ticked, one this device can't run isn't; every word in the languages. In Tamil, for its length (a remote's walk through them is
     * SettingsKeysTest.sharedSetsWalked).
     */
    @Test fun sharedSets() {
        val set = Pack("Family", lists = listOf(PackItem("r", "R", "CloudStream", listOf(PackName("P", "P"))), PackItem("https://x.example/repo.json", "Asian", "CloudStream", listOf(PackName("Kisskh", "Kisskh"), PackName("Dramacool", "Dramacool"))),
            PackItem("https://m.example/index.min.json", "Keiyoushi", "Manga", listOf(PackName("mangadex", "MangaDex")))), addons = listOf(PackItem("https://v3-cinemeta.strem.io/manifest.json", "Cinemeta")),
            live = listOf(PackItem("https://iptv-org.github.io/iptv/index.m3u", "iptv-org")))
        val his = Prefs().copy(room = Room.Custom, theme = OwnTheme("t", "Sakura", 0x1A1016, 0xFF7AB6), speeds = Speeds(films = 1.5f))
        for (way in listOf("words", "en", "ta", "ta-phone", "zh-phone")) for (page in listOf("share", "open", "panel", "set-panel", "category", "theme", "take", "take-panel", "taken")) runComposeUiTest {
            val lang = way.substringBefore("-phone")
            fun use() = runBlocking { if (lang == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(lang) }
            use(); if (way.endsWith("phone")) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 540.dp
            val take = Screen.TakePack("Q6QDH4").also { it.pack = set }
            if (page in setOf("take", "taken")) take.pack = set.copy(settings = setupOf(his))
            val all = TreeSetOf(); var store: Store? = null; val ready = mutableStateOf(false)
            look("pack-$page-$way", 0, { st, _ -> use(); store = st
                // Here: the list R with P from it, an add-on whose address holds a key, and a playlist.
                runOnIdle { st.changeForTests { it.copy(repos = listOf(Repo("r", "R", plugins = listOf(PluginInfo("P", "P", "u"), PluginInfo("S", "ShortMax", "u", tvTypes = listOf("Shorts"))))), installed = if (page == "category") listOf(Installed(PluginInfo("P", "P", "u", tvTypes = listOf("Movie")), "/p", repo = "r"), Installed(PluginInfo("S", "ShortMax", "u", tvTypes = listOf("Shorts")), "/s", repo = "r")) else it.installed, addons = listOf(Addon("https://torrentio.strem.fun/realdebrid=KEY", "Torrentio")), playlists = listOf(Playlist("https://iptv-org.github.io/iptv/index.m3u", "iptv-org"))) }; ready.value = true }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                // The other tab, or the panel of lists, opened as a person would.
                when (page) {
                    "open" -> { onNodeWithText(tr("Open a set")).performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }
                    "panel", "take-panel" -> { onNode(hasScrollToNodeAction()).performScrollToNode(hasText(tr("Lists and extensions"))); waitForIdle(); onAllNodesWithText(tr("Lists and extensions"))[0].performScrollTo().performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }
                    "set-panel" -> { onNode(hasScrollToNodeAction()).performScrollToNode(hasText(tr("Player and subtitles"))); waitForIdle(); onNodeWithText(tr("Player and subtitles")).performScrollTo().performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }
                    "taken" -> { runBlocking { take.done = st.takePack(Pack(settings = setupOf(his), code = "Q6QDH4")) }; repeat(4) { Thread.sleep(60); waitForIdle() } }
                }
            }) { _, n -> CompositionLocalProvider(LocalWide provides !way.endsWith("phone")) { if (!ready.value) Unit else if (page in setOf("share", "open", "panel", "set-panel", "category", "theme")) { remember { n.sharing = when (page) { "category" -> ShareFrom.Category(Media.Shorts); "theme" -> ShareFrom.Theme; else -> null } }; SharePackPage(n) } else TakePackPage(take, n) } }
            try {
                if (lang == "words") {
                    onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) }
                    assertEquals(emptySet(), all - setOf("R", "P", "Family", "Asian", "Kisskh", "Dramacool", "Keiyoushi", "MangaDex", "Cinemeta", "iptv-org", "Torrentio", "Sakura", "ShortMax", "Q6Q DH4", "x.example", "m.example", "r"), "Not in the languages: put these in tr()")
                    return@runComposeUiTest
                }
                if (way == "en") when (page) {
                    "share" -> { onNodeWithText("Make a link").assertExists(); onNodeWithText("Everything").assertExists(); onNodeWithText("App language").assertExists(); onNodeWithText("Torrentio", substring = true).assertExists() }
                    "open" -> { onNodeWithText("Open a shared set").assertExists(); onNodeWithText("Enter its code").assertExists() }
                    "set-panel" -> { onNodeWithText("How subtitles look").assertExists(); onNodeWithText("4 of 4").assertExists(); onNodeWithText("Playing and skipping").performClick(); waitForIdle(); assertTrue(onAllNodesWithText("3 of 4").fetchSemanticsNodes().isNotEmpty()) }
                    "category" -> {
                        // Only its sources, with their list, and nothing of the settings; what is of another category isn't shown.
                        onNodeWithText("ShortMax").assertExists(); onNodeWithText("Shorts  ·  R").assertExists(); assertTrue(onAllNodesWithText("P").fetchSemanticsNodes().isEmpty()); onNodeWithText("1 list, 1 extension").assertExists()
                    }
                    "theme" -> { onNodeWithText("Dark", substring = true).assertExists(); onNodeWithText("Make a link").assertExists(); assertTrue(onAllNodesWithText("Choose something to share first").fetchSemanticsNodes().isEmpty()) }
                    "taken" -> { onNodeWithText("Put my settings back").performScrollTo().performClick(); waitForIdle(); onNodeWithText("Your settings are back. The extensions stay").assertExists(); assertEquals(1f, store!!.prefs.speeds.films) }
                    "panel" -> { onNodeWithText("Choose none").assertExists(); onNodeWithText("R").assertExists() }
                    "take" -> {
                        // The playlist is here; the manga list can't be run here (a test's device reads no manga): what is left is chosen.
                        onNodeWithText("Add to my Streamlah").assertExists(); assertTrue(onAllNodesWithText("Replaces yours").fetchSemanticsNodes().isNotEmpty())
                        onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Live TV playlists")); onNodeWithText("Added").assertExists()
                        assertEquals(setOf(packListKey("https://x.example/repo.json"), packExtensionKey("https://x.example/repo.json", "Kisskh"), packExtensionKey("https://x.example/repo.json", "Dramacool"), packAddonKey("https://v3-cinemeta.strem.io/manifest.json")), take.chosen.orEmpty().filterTo(HashSet()) { !it.startsWith("set|") } - store!!.packHas(set))
                    }
                    "take-panel" -> {
                        // R is here; the manga list is not on this device. Choose none leaves only the add-on, of another kind.
                        assertTrue(onAllNodesWithText("Added").fetchSemanticsNodes().isNotEmpty()); onNodeWithText("Not on this device").assertExists()
                        onNodeWithText("Choose none").performClick(); waitForIdle()
                        assertEquals(setOf(packAddonKey("https://v3-cinemeta.strem.io/manifest.json")), take.chosen.orEmpty() - store!!.packHas(set))
                        // A list opens to its extensions; one chosen takes its list with it.
                        onNodeWithText("Asian").performClick(); waitForIdle()
                        repeat(2) { if (packExtensionKey("https://x.example/repo.json", "Kisskh") !in take.chosen.orEmpty()) { mainClock.advanceTimeBy(800); onNodeWithText("Kisskh").performClick(); waitForIdle(); mainClock.advanceTimeBy(400); waitForIdle() } }
                        assertTrue(packListKey("https://x.example/repo.json") in take.chosen.orEmpty(), "an extension chosen takes its list with it")
                    }
                }
            } finally { Lang.words = emptyMap(); runBlocking { Lang.use("en") } }
        }
    }
    /**
     * A device removed from sync on another says so before anything else: what it has kept, or cleared once more asked. With a remote
     * the focus is on keeping it; in every language's words, in Tamil for its length, on a phone.
     */
    @Test fun removedFromSync() { for (way in listOf("words", "en", "ta-phone", "zh-phone", "tv")) for (sure in listOf(false, true)) runComposeUiTest {
        val lang = if (way == "tv") "en" else way.substringBefore("-phone")
        fun use() = runBlocking { if (lang == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(lang) }
        use(); if (way.endsWith("phone")) { area = 390.dp to 844.dp; phone = true; touch = true } else area = 960.dp to 540.dp
        val all = TreeSetOf()
        look("removed-${if (sure) "sure-" else ""}$way", 0, { _, _ -> use(); repeat(3) { Thread.sleep(60); waitForIdle() }; if (sure) { onNodeWithText(tr("Start fresh")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() } } }) { _, n -> CompositionLocalProvider(LocalWide provides !way.endsWith("phone")) { RemovedScreen(n) } }
        try {
            if (lang == "words") {
                onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«")) all.add(x.text) }
                assertEquals(emptySet(), all, "Not in the languages: put these in tr()")
            } else if (sure) { onNodeWithText(tr("Start fresh on this device?")).assertExists(); onNodeWithText(tr("Go back")).performClick(); waitForIdle(); onNodeWithText(tr("Keep what's here")).assertExists() }
            else { onNodeWithText(tr("This device was removed from sync")).assertExists(); onNodeWithText(tr("Keep what's here")).assertExists() }
        } finally { Lang.words = emptyMap(); runBlocking { Lang.use("en") } }
    } }
    /**
     * A title's scores under its line, each service's mark and its score as that service writes it; every one said by its name.
     * IMDb's, Rotten Tomatoes' (fresh and rotten, the audience's popcorn upright and tipped) and Metacritic's come first; a score
     * with a page opens it.
     */
    @Test fun scores() = runComposeUiTest {
        val all = listOf(Score(Rater.Imdb, "7.5/10", page = "https://www.imdb.com/title/tt1375666/"), Score(Rater.Tomatoes, "82%", page = "https://www.rottentomatoes.com/m/x"),
            Score(Rater.Popcorn, "80%", page = "https://www.rottentomatoes.com/m/x/reviews?type=user"), Score(Rater.Metacritic, "74", page = "https://www.metacritic.com/movie/x"),
            Score(Rater.Tomatoes, "31%", false), Score(Rater.Popcorn, "44%", false), Score(Rater.Metacritic, "52", false),
            Score(Rater.Tmdb, "81%"), Score(Rater.Trakt, "86%"), Score(Rater.AniList, "90%"), Score(Rater.Mal, "9.24"))
        var opened: Score? = null
        look("scores", 0, { _, _ ->
            for (s in all) assertTrue(onAllNodesWithContentDescription("${s.by.label} ${s.shown}").fetchSemanticsNodes().isNotEmpty(), s.by.label)
            opened = null; onNodeWithContentDescription("Rotten Tomatoes 82%").performClick(); waitForIdle()
            assertEquals("https://www.rottentomatoes.com/m/x", opened?.page)
        }) { _, _ ->
            Column(Modifier.padding(40.dp)) { Txt(t.name, LocalType.current.hero); Meta(t.copy(score = null), 24, Modifier.padding(top = 12.dp), "TV-14"); Scores(all, Modifier.padding(top = 10.dp)) { opened = it } }
        }
    }
    /**
     * Scores that come late (Rotten Tomatoes' after IMDb's and TMDB's) come in softly: a moment in, the Tomatometer's place is only
     * part of its width and TMDB's has slid only part of the way along; then it is whole, and TMDB's where it belongs.
     */
    @Test fun scoresArrive() = runComposeUiTest {
        val early = listOf(Score(Rater.Imdb, "7.5/10"), Score(Rater.Tmdb, "81%"))
        val late = listOf(Score(Rater.Imdb, "7.5/10"), Score(Rater.Tomatoes, "82%"), Score(Rater.Popcorn, "80%"), Score(Rater.Tmdb, "81%"))
        val now = mutableStateOf(early)
        look("scores-arrive", 0, { store, _ ->
            // Full graphics: on a television (as this one is) or a light device they come at once.
            store.setPrefs { it.copy(graphics = Graphics.Full) }; waitForIdle()
            fun left(d: String) = onNodeWithContentDescription(d).fetchSemanticsNode().boundsInRoot.left
            val tmdbBefore = left("TMDB 81%")
            mainClock.autoAdvance = false
            now.value = late; mainClock.advanceTimeByFrame(); mainClock.advanceTimeBy(120)
            val tmdbMid = left("TMDB 81%")
            assertTrue(tmdbMid > tmdbBefore, "TMDB's has begun to slide along")
            System.getenv("LOOKS")?.let { dir -> File(dir, "scores-arrive-mid.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            mainClock.advanceTimeBy(1000); waitForIdle()
            val tmdbEnd = left("TMDB 81%")
            assertTrue(tmdbMid < tmdbEnd - 20, "a moment in it had slid only part of the way: $tmdbBefore, $tmdbMid, $tmdbEnd")
            mainClock.autoAdvance = true
        }) { _, _ ->
            Column(Modifier.padding(40.dp)) { Txt(t.name, LocalType.current.hero); Scores(now.value, Modifier.padding(top = 10.dp)) }
        }
    }
    /** Still watching? (the owner: not in the way of one still watching; reachable by a remote): asked small in a corner after the profile's number of
     *  episodes that played on by themselves; nobody answering for a minute, paused, the remote's focus on Resume and OK pressing it. In Tamil and Chinese too. */
    @Test fun stillWatching() {
        for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            mainClock.autoAdvance = false; runBlocking { Lang.use(lang) }; area = 960.dp to 540.dp
            var paused = 0; var goneOn = 0; var w: StillWatching? = null
            look("still-watching-$lang", 0, { _, _ ->
                runBlocking { Lang.use(lang) }
                val x = w!!
                // Two in a row: nothing asked yet; the third: asked, the video going on.
                repeat(2) { x.playedOn() }; mainClock.advanceTimeBy(500); assertFalse(x.asking)
                x.playedOn(); mainClock.advanceTimeBy(500); assertTrue(x.asking); assertEquals(0, paused)
                mainClock.advanceTimeBy(18_000); waitForIdle(); assertEquals(42, x.left)
                System.getenv("LOOKS")?.let { dir -> File(dir, "still-watching-$lang-asking.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                // Answered: the count starts again.
                assertTrue(x.answered()); assertFalse(x.asking); assertEquals(0, x.inARow); mainClock.advanceTimeBy(500)
                // Asked again, and nobody answers: paused after the minute, the remote's focus on Resume, OK pressing it.
                repeat(3) { x.playedOn() }; mainClock.advanceTimeBy(500); assertTrue(x.asking)
                mainClock.advanceTimeBy(61_000); waitForIdle()
                assertFalse(x.asking); assertTrue(x.paused); assertEquals(1, paused)
                mainClock.advanceTimeBy(200); waitForIdle()
                onNodeWithText(tr("Resume")).assertIsFocused()
                System.getenv("LOOKS")?.let { dir -> File(dir, "still-watching-$lang-paused.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; waitForIdle()
                assertEquals(1, goneOn); assertFalse(x.paused)
                // Off: never asked.
                assertFalse(StillWatching().apply { repeat(9) { playedOn() } }.asking)
            }) { _, _ ->
                val x = rememberStillWatching(3, true) { paused++ }.also { w = it }
                Box(Modifier.fillMaxSize().background(Color(0xFF2B2140))) {
                    StillAskingCard(x, Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 40.dp, bottom = 56.dp))
                    StillPausedCard(x, Modifier.align(androidx.compose.ui.Alignment.Center), { goneOn++; x.goneOn() }) {}
                }
            }
            runBlocking { Lang.use("en") }
        }
    }
    /** A profile with frames: 214 hours, 62 days, three parties hosted, eleven sources, Hari Raya 2028 (the server's day); told of all but Gold. */
    private fun framed(s: Store) {
        s.tally { it.copy(baseMs = 214 * 3_600_000L, days = (1..62).toSet(), hosted = setOf("a", "b", "c"), sources = (1..11).map { n -> "s$n" }.toSet(), read = true) }
        s.frames.seasons(java.time.LocalDate.of(2028, 2, 27).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        s.frames.earn(); s.frames.told(s.frames.untold.map { it.id }.filter { it != "gold" })
    }
    /**
     * Frames: every one, the profile's and the rest, how far along each is, on a phone (English, Tamil, Chinese, Arabic) and a computer;
     * a frame's details; the card that tells of one got (a rank, put on by itself); and the party, where each wears theirs and the room says who got one.
     */
    @Test fun frames() {
        fun ComposeUiTest.wait() { repeat(6) { Thread.sleep(50); mainClock.advanceTimeBy(100); waitForIdle() } }
        for ((code, wide) in listOf("en" to false, "ta" to false, "zh" to false, "ar" to false, "en" to true)) runComposeUiTest {
            mainClock.autoAdvance = false
            if (!wide) { area = 390.dp to 2400.dp; phone = true } else area = 1100.dp to 1700.dp
            look("frames-$code-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                runBlocking { Lang.use(code) }; framed(s); wait()
                assertEquals(setOf("bronze", "silver", "gold", "raya", "robot", "cat", "slime"), s.frames.look().earned.keys); onNodeWithText(tr("{1} of {2}", 7, earnableKinds.size)).assertExists()
                onNodeWithText(tr("Wearing {1}", tr("Gold"))).assertExists()
                onNodeWithText(tr("{1} / {2} h", 214, "500")).assertExists(); onNodeWithText(tr("Got in {1}", 2028)).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { FramesPage(nav) } }
        }
        for (code in listOf("en", "ta")) runComposeUiTest {
            mainClock.autoAdvance = false; area = 390.dp to 844.dp; phone = true
            look("frames-detail-$code", 0, { s, _ ->
                runBlocking { Lang.use(code) }; framed(s); wait()
                // Scrolled by a finger, as performScrollTo waits on a clock the moving frames never let rest.
                repeat(12) { onNodeWithText(tr("Phoenix")).fetchSemanticsNode().boundsInRoot.let { if (it.top > 150f && it.bottom < 700f) return@repeat }; onRoot().performTouchInput { down(Offset(centerX, bottom - 120f)); repeat(10) { moveBy(Offset(0f, -30f)) }; repeat(5) { advanceEventTime(100); moveBy(Offset(0f, 0f)) }; up() }; wait() }
                onNodeWithText(tr("Phoenix")).performClick(); wait()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { FramesPage(nav) } }
            onNodeWithText(tr("Your progress")).assertExists(); assertTrue(onAllNodesWithText(tr("{1} of {2}", 62, 100)).fetchSemanticsNodes().isNotEmpty()); onNodeWithText(tr("Any day counts. No streak needed")).assertExists()
        }
        for (code in listOf("en", "ta")) runComposeUiTest {
            mainClock.autoAdvance = false; area = 390.dp to 844.dp; phone = true
            look("frames-card-$code", 0, { s, _ ->
                runBlocking { Lang.use(code) }; framed(s); wait()
                assertEquals(listOf("gold"), s.frames.untold.map { it.id }); onNodeWithText(tr("Gold")).assertExists(); onNodeWithText(tr("You're now wearing it.")).assertExists()
            }) { _, nav -> Box(Modifier.fillMaxSize().background(Color(0xFF38506B))) { NewFrameCard(nav) } }
            onNodeWithText(tr("Nice")).performClick(); wait(); onNodeWithText(tr("You're now wearing it.")).assertDoesNotExist()
        }
        val drawer: @Composable (Store, Nav) -> Unit = { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyDrawer(nav, PartyView.Chat) } }
        runComposeUiTest {
            mainClock.autoAdvance = false
            party("party-frames", false, true, more = { s, _ ->
                val fake = s.platform as Fake; val now = System.currentTimeMillis()
                fake.hear("""{"t":"room","you":"a","host":"b","everyone":false,"hostIdle":false,"m":1,"playing":true,"pos":60,"at":$now,"waiting":[],"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true,"look":{"f":"gold"}},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true,"look":{"f":"phoenix","p":"cat"}},{"id":"c","name":"Lee","avatar":45,"ready":true,"watching":true,"look":{"f":"bogus!"}}]}""")
                fake.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"look":{"f":"phoenix","p":"cat"},"k":"frame","x":"phoenix","at":$now}""")
                repeat(4) { Thread.sleep(60); mainClock.advanceTimeBy(100); waitForIdle() }
                val r = s.party.room!!; assertEquals(PartyLook("gold"), r.members[0].look); assertEquals(PartyLook("phoenix", "cat"), r.members[1].look); assertEquals(PartyLook(), r.members[2].look)
                onNodeWithText(tr("{1} got the {2} frame", "Ann", tr("Phoenix"))).assertExists()
            }, content = drawer)
        }
    }
    /** Founder and Moderator: given by the team list, put on with a card; in a party's chat, FOUNDER and MOD by the name. */
    @Test fun teamFrames() {
        fun ComposeUiTest.wait() { repeat(6) { Thread.sleep(50); mainClock.advanceTimeBy(100); waitForIdle() } }
        for (code in listOf("en", "ta")) runComposeUiTest {
            mainClock.autoAdvance = false; area = 390.dp to 844.dp; phone = true
            look("frames-founder-card-$code", 0, { s, _ ->
                runBlocking { Lang.use(code) }; s.keepTeam(mapOf("K1" to "founder"), s.profile.id, "K1"); s.frames.earn(); wait()
                assertEquals("founder", s.frames.look().shownFrame); assertEquals("founder", s.frames.untold.first().id)
                onNodeWithText(tr("Founder")).assertExists(); onNodeWithText(tr("You're now wearing it.")).assertExists()
            }) { _, nav -> Box(Modifier.fillMaxSize().background(Color(0xFF38506B))) { NewFrameCard(nav) } }
        }
        // Worn, big: on the Frames page and the profile's page, on a phone and wide, its wings whole and clear of the words.
        for ((wide, page) in listOf(false to "frames", true to "frames", false to "profile", true to "profile")) runComposeUiTest {
            mainClock.autoAdvance = false; if (!wide) { area = 390.dp to 844.dp; phone = true } else area = 1100.dp to 760.dp
            look("team-$page-${if (wide) "wide" else "phone"}", 0, { s, _ -> s.keepTeam(mapOf("K1" to "founder"), s.profile.id, "K1"); s.frames.earn(); s.frames.told(listOf("founder")); wait()
                assertEquals("founder", s.frames.look().shownFrame) }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { if (page == "frames") FramesPage(nav) else ProfilePage(nav) } }
        }
        // Founder worn with Slime: Slime's card is Slime alone, not Founder's card over again (it showed the frame worn).
        runComposeUiTest {
            mainClock.autoAdvance = false; area = 1100.dp to 760.dp
            look("team-with-picture", 0, { s, _ -> s.keepTeam(mapOf("K1" to "founder"), s.profile.id, "K1"); s.frames.earn(); s.frames.told(listOf("founder"))
                s.look { it.copy(earned = it.earned + ("slime" to 1L)) }; s.frames.wearPicture("slime"); wait()
                onNodeWithText(tr("Moving pictures")).performClick(); wait()
                assertEquals("slime", s.frames.look().shownPicture) }) { _, nav -> CompositionLocalProvider(LocalWide provides true) { FramesPage(nav) } }
        }
        val drawer: @Composable (Store, Nav) -> Unit = { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyDrawer(nav, PartyView.Chat) } }
        runComposeUiTest {
            mainClock.autoAdvance = false
            party("party-team", false, true, more = { s, _ ->
                val fake = s.platform as Fake; val now = System.currentTimeMillis()
                fake.hear("""{"t":"chat","n":3,"from":"b","name":"Latrix","avatar":30,"look":{"f":"founder"},"x":"Starting in 2 minutes, grab snacks","at":$now}""")
                fake.hear("""{"t":"chat","n":4,"from":"c","name":"Danii","avatar":45,"look":{"f":"moderator"},"x":"Please keep spoilers out of the chat","at":$now}""")
                repeat(4) { Thread.sleep(60); mainClock.advanceTimeBy(100); waitForIdle() }
                onNodeWithText(tr("Founder").uppercase()).assertExists(); onNodeWithText(tr("Mod").uppercase()).assertExists()
            }, content = drawer)
        }
    }
    /** The party's panel as drawn (Modernise, page 8): grouped cards with counts, switches and segments, Kick a red pill; on a phone in Tamil and Chinese, wide in English, scrolled to its end, and the chat as bubbles. */
    @Test fun partyModern() {
        val inBox: (PartyView, Boolean) -> @Composable (Store, Nav) -> Unit = { v, narrow -> { _, nav -> CompositionLocalProvider(LocalWide provides !narrow) { Box(Modifier.fillMaxSize().background(Color(0xFF38506B))) { PartyDrawer(nav, v) } } } }
        for (lang in listOf("ta", "zh")) runComposeUiTest {
            area = 390.dp to 900.dp; phone = true
            try { party("party-modern-phone-$lang", true, true, more = { s, _ -> someFriends(s); runBlocking { Lang.use(lang) }; repeat(4) { Thread.sleep(60); waitForIdle() }
                onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText(tr("Kick"))); repeat(3) { Thread.sleep(60); waitForIdle() } }, content = inBox(PartyView.Room, true))
                onAllNodesWithText(tr("Kick"))[0].assertIsDisplayed(); onAllNodesWithText(tr("Hide messages"))[0].assertIsDisplayed()
            } finally { runBlocking { Lang.use("en") }; phone = false }
        }
        runComposeUiTest { area = 1280.dp to 720.dp; party("party-modern-wide", true, true, more = { s, _ -> someFriends(s); repeat(3) { Thread.sleep(60); waitForIdle() } }, content = inBox(PartyView.Room, false))
            onNodeWithText(tr("In the party")).assertExists(); onNodeWithText(tr("Copy invite")).assertExists()
            // An arrow with the focus elsewhere (the player behind it, or nothing) goes into the panel, and one in it stays its own.
            runOnIdle { assertTrue(PanelArrows.take?.invoke() == true, "An arrow didn't go into the watch party") }; waitForIdle()
            assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(), "Nothing in the watch party took the focus")
            runOnIdle { assertEquals(false, PanelArrows.take?.invoke(), "An arrow in the watch party was taken from it") } }
        runComposeUiTest { area = 1280.dp to 720.dp; party("party-modern-end", true, true, more = { s, _ -> someFriends(s); repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText(tr("Leave the party"))); repeat(3) { Thread.sleep(60); waitForIdle() } }, content = inBox(PartyView.Room, false))
            onNodeWithText(tr("Over the video")).assertIsDisplayed(); onNodeWithText(tr("Their speed")).assertIsDisplayed(); onNodeWithText(tr("Everyone can control playback")).assertExists(); onNodeWithText(tr("Share my stream link")).assertExists()
            // Playback's lines push Invite friends above what is composed at the end: scrolled back to, it is there.
            onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText(tr("Invite friends"))); waitForIdle(); onNodeWithText(tr("Invite friends")).assertIsDisplayed() }
        runComposeUiTest { area = 1280.dp to 720.dp; party("party-modern-chat", true, true, content = inBox(PartyView.Chat, false)); onNodeWithText("Popcorn first, one minute").assertIsDisplayed() }
    }
    @Test fun parties() {
        val drawer: (PartyView) -> @Composable (Store, Nav) -> Unit = { v -> { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyDrawer(nav, v) } } }
        runComposeUiTest { look("party-start", 0, content = drawer(PartyView.Room)) }
        // Start pressed while the server takes its time: the button says so and shows dots, rather than a line under it.
        for (lang in listOf("en", "ta")) runComposeUiTest { look("party-starting-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; (s.platform as Fake).roomsWait = 60_000; waitForIdle()
            onNodeWithText(tr("Start a watch party")).performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room))
            onNodeWithText(tr("Starting the party…")).assertIsDisplayed(); onNodeWithText(tr("One moment")).assertDoesNotExist() }
        runBlocking { Lang.use("en") }
        runComposeUiTest { party("party-host", true, false, content = drawer(PartyView.Room)) }
        runComposeUiTest { party("party-guest", false, true, content = drawer(PartyView.Room)) }
        // The host lends their link: a guest chooses it or their own (a sliding pill), in a long language and a short one, on a phone too.
        for (lang in listOf("en", "ta", "zh")) for (phone in listOf(false, true)) runComposeUiTest { if (phone) area = 390.dp to 800.dp
            party("party-link-$lang${if (phone) "-phone" else ""}", false, true, link = true, more = { s, _ -> runBlocking { Lang.use(lang) }; s.party.useHostsLink(true); repeat(3) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room))
            onNodeWithText(tr("Host's link")).assertExists(); onNodeWithText(tr("My sources")).assertExists(); onNodeWithText(tr("Playing the link the host shared. If it doesn't play here, your own sources take over.")).assertExists() }
        runBlocking { Lang.use("en") }
        runComposeUiTest { party("party-lend", true, true, more = { s, _ -> s.party.lend(true); repeat(3) { Thread.sleep(60); waitForIdle() }
                onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(tr("Share my stream link"))); repeat(3) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room))
            onNodeWithText(tr("Share my stream link")).assertIsDisplayed(); onNodeWithText(tr("Host's link")).assertDoesNotExist() }
        // Announce on Discord, and what it says, in a long language and a short one.
        for (lang in listOf("ta", "zh")) runComposeUiTest { party("party-guest-$lang", false, true, more = { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room)); onNodeWithText(tr("Announce on Discord")).assertExists(); onNodeWithText(tr("Copy invite")).assertExists(); assertNotEquals("Announce on Discord", tr("Announce on Discord")) }
        runBlocking { Lang.use("en") }
        // Someone joined, then someone left: a card sliding down from the top, one at a time; in a long language too.
        for (lang in listOf("en", "ta")) runComposeUiTest { party("party-toast-$lang", false, true, more = { s, _ ->
            runBlocking { Lang.use(lang) }; s.party.comings.tryEmit(PartyComing("Danii", 30, true)); s.party.comings.tryEmit(PartyComing("Lee", 40, false)); repeat(6) { Thread.sleep(80); waitForIdle() }
        }) { _, _ -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyToasts() } }; onNodeWithText(tr("{1} joined the party", "Danii")).assertIsDisplayed()
            // Then the next, and then neither: each flashes and goes.
            waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("{1} left the party", "Lee")).fetchSemanticsNodes().isNotEmpty() }; onNodeWithText(tr("{1} joined the party", "Danii")).assertDoesNotExist()
            waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("{1} left the party", "Lee")).fetchSemanticsNodes().isEmpty() } }
        runBlocking { Lang.use("en") }
        // What came of Announce on Discord: a card of its own (here the server isn't the Assistant, so it couldn't be).
        runComposeUiTest { party("party-said", true, true, more = { _, _ -> onNodeWithText(tr("Announce on Discord")).performClick(); repeat(5) { Thread.sleep(80); waitForIdle() } }, content = drawer(PartyView.Room)); onNodeWithText(tr("Discord can't be reached. Try again")).assertExists() }
        // The host's extension isn't here, and the room says where it comes from: one press installs it and plays along.
        for (lang in listOf("en", "ta")) runComposeUiTest { party("party-install-$lang", false, true, more = { s, _ ->
            runBlocking { Lang.use(lang) }
            val m = s.party.room!!.media!!.copy(source = "AniKoto CS", repo = "https://raw.githubusercontent.com/Me/cs-ext/builds/repo.json", plugin = "AniKotoProvider")
            (s.platform as Fake).hear("""{"t":"room","you":"a","host":"b","everyone":false,"hostIdle":false,"m":2,"playing":true,"pos":60,"at":${System.currentTimeMillis()},"waiting":[],"media":${m.json()},"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true}]}""")
            repeat(3) { Thread.sleep(60); waitForIdle() }; s.party.notFound(s.party.room!!.media!!); repeat(3) { Thread.sleep(60); waitForIdle() }
        }, content = drawer(PartyView.Room)); onNodeWithText(tr("Install {1} and watch", "AniKoto CS")).assertExists(); onNodeWithText(tr("Watch")).assertDoesNotExist() }
        runBlocking { Lang.use("en") }
        runComposeUiTest { party("party-chat", true, true, content = drawer(PartyView.Chat)) }
        // A long chat: past the 50 kept, each new one is still brought into sight, to its end.
        runComposeUiTest { party("party-chat-long", true, true, more = { s, _ -> val f = s.platform as Fake
            for (i in 3..62) { f.hear("""{"t":"chat","n":$i,"from":"b","name":"Ann","avatar":30,"x":"Message $i","at":1}"""); if (i % 10 == 0) repeat(2) { Thread.sleep(40); waitForIdle() } }
            repeat(4) { Thread.sleep(60); waitForIdle() }
            f.hear("""{"t":"chat","n":63,"from":"b","name":"Ann","avatar":30,"x":"The newest one, a long message that goes over more than one line so that its end must be in sight too","at":1}"""); repeat(4) { Thread.sleep(60); waitForIdle() }
        }, content = drawer(PartyView.Chat)); onNodeWithText("The newest one", substring = true).assertIsDisplayed(); onNodeWithText("Message 62").assertIsDisplayed() }
        runComposeUiTest { party("party-over", false, true, more = { s, _ -> mainClock.autoAdvance = false; val f = s.platform as Fake; f.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"x":"That twist!","at":1}"""); f.hear("""{"t":"chat","n":4,"from":"a","name":"Sam","avatar":20,"x":"Knew it","at":1}"""); f.hear("""{"t":"react","from":"c","e":"${reactions[0]}"}"""); mainClock.advanceTimeBy(1600) }) { s, _ -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyOverlay() } } }
        runComposeUiTest { party("party-over-panel", false, true, more = { s, _ -> mainClock.autoAdvance = false; val f = s.platform as Fake; f.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"x":"That twist!","at":1}"""); f.hear("""{"t":"chat","n":4,"from":"a","name":"Sam","avatar":20,"x":"Knew it","at":1}"""); f.hear("""{"t":"react","from":"c","e":"${reactions[0]}"}"""); mainClock.advanceTimeBy(3500) }) { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyOverlay(panel = true); PartyDrawer(nav, PartyView.Chat) } }
        // The panel open beside the video: what crosses the video stops at its edge, not under it (it showed through). The chat's own "That twist!" is in the panel, 64 in.
        run { val edge = with(density) { (960.dp - 392.dp).toPx() }; onAllNodesWithText("That twist!").fetchSemanticsNodes().forEach { n -> val b = n.boundsInRoot; if (b.left < edge + 50) assertTrue(b.right <= edge + 1, "crosses under the panel: $b") } } }
        runComposeUiTest { party("party-lobby", false, false) { s, _ -> App(s) } }
        // Kick, asked over the party's panel (it was under it, seen only once the panel closed): seen there, and pressed there, it is done.
        runComposeUiTest { party("party-kick", true, false, more = { _, _ -> NavHolder.nav!!.party = PartyView.Room; repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick"))[0].performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
        }) { s, _ -> App(s) }; onNodeWithText(tr("Kick {1} out of the party?", "Ann")).assertIsDisplayed() }
        runComposeUiTest { party("party-kicked", true, false, more = { s, _ -> NavHolder.nav!!.party = PartyView.Room; repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick"))[0].performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick")).onLast().performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
            assertTrue((s.platform as Fake).told.any { "\"kick\"" in it }, "the kick wasn't sent")
        }) { s, _ -> App(s) } }
    }
    @Test fun updates() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join(); fill(s)
        val v = s.saved.installed[0].info.version; fake.newest = v + 1
        // At every start, not again meanwhile; and in a list as it is opened.
        s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version); assertTrue("pdated" in s.notice!!)
        fake.newest = v + 2; s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version)
        s.look(s.saved.repos[0]); assertEquals(v + 2, s.saved.installed[0].info.version); assertEquals(v + 1, s.saved.installed[1].info.version)
        s.setPrefs { it.copy(autoUpdate = false) }; s.look(s.saved.repos[1]); assertEquals(v + 1, s.saved.installed[1].info.version); assertEquals(1, s.updates)
        // Checked by hand (or as the extensions' page opens), what is newer is brought too, not only counted; two checks at once bring it once.
        s.setPrefs { it.copy(autoUpdate = true) }; fake.newest = v + 3; s.refreshRepos().join(); assertEquals(listOf(v + 3, v + 3), s.saved.installed.map { it.info.version }); assertEquals(0, s.updates)
    }
    @Test fun reset() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join(); fill(s)
        s.opened(t, eps[0]); s.toggleSaved(t); s.setPrefs { it.copy(room = Room.Plum) }
        s.reset(true).join(); assertTrue(s.saved.history.isEmpty() && s.saved.library.isEmpty()); assertEquals(Prefs(), s.prefs); assertEquals(3, s.saved.repos.size); assertEquals(2, s.saved.installed.size); assertEquals(1, s.saved.addons.size)
        s.reset(false).join(); assertEquals(Saved(), s.saved.copy(currentSource = null))
    }
    @Test fun tags() = runComposeUiTest { look("tags", 0) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { PosterCard(t.copy(quality = "HD", dub = listOf("Dubbed", "Subbed")), 112.dp) {}; PosterCard(t.copy(quality = "FourK"), 112.dp) {}; PosterCard(t.copy(quality = "CamRip"), 112.dp) {}; PosterCard(t.copy(quality = "BlueRay", dub = listOf("Subbed")), 112.dp) {}; PosterCard(t, 112.dp) {} } } }
    /** A source's score at a poster's top right (★ 8.0) with its quality and DUB at the top left, as sites that show both do; none where it gives none or 0; beside the ribbon of one saved; a TV's and a phone's. */
    @Test fun posterScores() = runComposeUiTest {
        look("poster-scores", 0) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
            PosterCard(t.copy(quality = "WebRip", score = 8.04), 112.dp) {}; PosterCard(t.copy(quality = "HD", dub = listOf("Dubbed", "Subbed"), score = 6.75), 112.dp) {}
            PosterCard(t.copy(score = 10.0), 112.dp) {}; PosterCard(t.copy(quality = "CamRip", score = 0.0), 112.dp) {}; PosterCard(t.copy(score = 7.3), 112.dp, done = true) {}
            PosterCard(t.copy(quality = "BlueRay", dub = listOf("Subbed"), score = 9.1), 112.dp) {}
        } }
        // Its quality and DUB · SUB both whole at the top left, beside the score.
        for (w in listOf("HD", "DUB · SUB", "SUB", "BLURAY", "★ 6.8", "★ 9.1")) onAllNodesWithText(w).fetchSemanticsNodes().forEach { assertTrue(it.size.width > 20, "$w squeezed: ${it.size}") }
        onAllNodesWithText("★ 8.0").assertCountEquals(1); onAllNodesWithText("★ 6.8").assertCountEquals(1); onAllNodesWithText("★ 10.0").assertCountEquals(1)
        onAllNodesWithText("★ 0.0").assertCountEquals(0); onAllNodesWithText("★ 7.3").assertCountEquals(0)
    }
    /** A collection's Part 12 and the score never on each other (Discord, anandver: the number hidden behind ★ 7.1 on a phone's four across): under it on a narrow card, beside it on a wide one. */
    @Test fun partBadgeBesideScore() = runComposeUiTest {
        look("poster-part-score", 0) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
            PosterCard(t.copy(score = 7.1), 92.dp, badge = "Part 12") {}; PosterCard(t.copy(score = 6.3), 112.dp, badge = "Part 2") {}; PosterCard(t.copy(score = 8.1), 180.dp, badge = "Part 6") {}
        } }
        for ((part, star) in listOf("Part 12" to "★ 7.1", "Part 2" to "★ 6.3", "Part 6" to "★ 8.1")) {
            val p = onNodeWithText(part, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot; val s = onNodeWithText(star, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(!p.overlaps(s), "$part under $star: $p $s")
        }
        // The wide one has room for both along its top.
        val p = onNodeWithText("Part 6", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot; val s = onNodeWithText("★ 8.1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(s.top < p.bottom, "★ 8.1 under Part 6 though it fits: $p $s")
    }
    /** Streams to pick from, grouped by height, the bigger first: each name whole, however long, its size beside the others' and what it is picked out. */
    @Test fun streamSheet() {
        val names = listOf(
            "🐧 PenguPlay ❄️ 4K • 2Peckle 🍿 The Odyssey (2026) 🎞️ 4K • HLS • BluRay • HEVC • HDR • ~8.2 GB • 🇬🇧 English",
            "🐧 PenguPlay ❄️ 4K • 4KHDHub · R2 🍿 The Odyssey (2026) 🎞️ 4K • MKV • REMUX • HDR10+ • DV • 💾 68.4 GiB",
            "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 👤 120 💾 2,1 GB",
            "Server 2",
        )
        assertEquals(StreamFace("PenguPlay", "8.2 GB", listOf("4K", "HDR", "HEVC", "HLS", "BluRay"), listOf("2Peckle", "The Odyssey (2026)", "English"), 2160), streamFace(names[0]).copy(given = ""))
        assertEquals(StreamFace("PenguPlay", "68.4 GB", listOf("4K", "DV", "HDR10+", "MKV", "REMUX"), listOf("4KHDHub", "R2", "The Odyssey (2026)"), 2160), streamFace(names[1]).copy(given = ""))
        assertEquals(StreamFace("Torrentio", "2.1 GB", listOf("1080p", "H.264"), listOf("The.Odyssey.2026.1080p.WEB-DL.x264", "👤 120"), 1080), streamFace(names[2]).copy(given = ""))
        assertEquals(StreamFace("Server 2", null, emptyList(), emptyList()), streamFace(names[3]).copy(given = ""))
        // CineStream's names, in mathematical bold: read as the letters they are, not as marks.
        assertEquals("Torrentio", streamFace("𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼 🧲 | 👤 266 ⬆️ | IMAX 🏟️ | HEVC ⚡ | 𝟭𝟬𝟴𝟬p").head)
        assertEquals("MoviesDrive [Hub-Cloud[FSL Server]]", streamFace("𝗠𝗼𝘃𝗶𝗲𝘀𝗗𝗿𝗶𝘃𝗲 [Hub-Cloud[FSL Server]]\nWEB-DL ☁️ | HEVC ⚡ | Dolby Atmos 🌌").head)
        assertEquals(1080, streamFace("𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼 | 𝟭𝟬𝟴𝟬p").height)
        for (room in listOf(Room.Ink, Room.Light)) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = room))
            look("stream-sheet${if (room.light) "-light" else ""}", 0) { _, nav -> val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
            onNodeWithText("68.4 GB").assertExists(); onNodeWithText("4KHDHub  ·  R2  ·  The Odyssey (2026)").assertExists(); onNodeWithText("Quality not given").assertExists(); onNodeWithText("2 streams").assertExists()
        }
        // Names as given, as a person can choose: each whole, its emojis and all, its size still beside it.
        runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
            look("stream-sheet-whole", 0, { store, _ -> store.setPrefs { it.copy(wholeStreamNames = true) }; waitForIdle(); onNodeWithText(names[0]).assertExists(); onNodeWithText("68.4 GB").assertExists(); onNodeWithText("4KHDHub  ·  R2  ·  The Odyssey (2026)").assertDoesNotExist() }) { _, nav ->
                val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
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
    /** The dark behind a card goes on under the keyboard, though its page ends above it. */
    @Test fun dimsUnderTheKeyboard() = runComposeUiTest {
        setContent { Box(Modifier.size(100.dp).background(Color.White).testTag("all")) { Box(Modifier.fillMaxSize().padding(bottom = 40.dp)) { Box(Modifier.fillMaxSize().dimsPage(WindowInsets(bottom = 40.dp))) } } }
        val p = onNodeWithTag("all").captureToImage().toPixelMap()
        assertEquals(p[5, 5], p[5, p.height - 3]); assertTrue(p[5, 5].red < .5f)
    }
    /** Which, how large and whether it fits, in one panel: the next 5 chosen, each size with an episode's size, the total against the room left; where it won't fit, what would make it; a manga's chapters with no sizes to choose; a TV's beside the page; Tamil's and Chinese too. */
    @Test fun downloadPanel() {
        val eps = (4..10).map { Episode("Episode $it", 2, it, "e$it", null, null, null) }
        val sizes = mapOf(0 to 2_900_000_000L, 1080 to 1_400_000_000L, 720 to 640_000_000L, 480 to 310_000_000L)
        fun ask(free: Long, reading: Boolean = false) = DownloadAsk(t, listOf("S2 E4" to eps.take(1), tr("Next 5") to eps.take(5), (if (reading) tr("Not read ({1})", 7) else tr("Not watched ({1})", 7)) to eps), 1, false, null, reading, tr("To download just one, hold it on the title's page"), true, known = if (reading) mapOf(0 to 14_000_000L) else sizes, knownFree = free)
        try { for (code in listOf("en", "ta", "zh")) for ((name, a) in listOf("fits" to { ask(112_000_000_000) }, "short" to { ask(3_200_000_000) }, "manga" to { ask(112_000_000_000, true) })) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            look("download-panel-$name-$code", 0, { s, nav -> runBlocking { Lang.use(code) }; s.setPrefs { it.copy(downloadSize = 1080) }; nav.downloadAsk = a(); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            if (code == "en") when (name) {
                "fits" -> onNodeWithText("Download 5 episodes  ·  7.0 GB").assertExists()
                "short" -> { onNodeWithText("7.0 GB won't fit. A smaller size does").assertExists(); onNodeWithText("Only the first 2").assertExists(); onNodeWithText("Download anyway").assertExists() }
                else -> { onNodeWithText("Download 5 chapters  ·  70 MB").assertExists(); onNodeWithText("1080p").assertDoesNotExist() }
            }
        } } finally { runBlocking { Lang.use("en") } }
        // A source of 2160p alone in two files (4K HD's Tantara): Smaller file or Larger file, every size leading to the one file chosen.
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            fun uhd(name: String) = Stream(name, "https://x.example/$name", 2160, "VIDEO", emptyMap(), false)
            val atmos = uhd("[ATMOS] [8.42 GB] [2160p]"); val ddp = uhd("[DDP5.1] [3.01 GB] [2160p]")
            val ask = DownloadAsk(t, listOf("Tantara" to eps.take(1)), 0, true, null, false, known = mapOf(0 to 3_010_000_000L, 1080 to 3_010_000_000L, 720 to 3_010_000_000L, 480 to 3_010_000_000L),
                knownFree = 112_000_000_000, knownFrom = mapOf(0 to ddp, 1080 to ddp, 720 to ddp, 480 to ddp, 2160 to atmos), knownInside = listOf("English", "Korean"))
            look("download-panel-one-file-$code", 0, { s, nav -> runBlocking { Lang.use(code) }; s.setPrefs { it.copy(downloadSize = 720, downloadSubs = listOf("Chinese", "English")) }; nav.downloadAsk = ask; waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            if (code == "en") {
                onNodeWithText("Smaller file").assertExists(); onNodeWithText("Larger file").assertExists(); onNodeWithText("1080p").assertDoesNotExist(); onNodeWithText("4K").assertExists(); onNodeWithText("Chinese, English").assertExists()
                onNodeWithText("720p").assertDoesNotExist(); onNodeWithText("480p").assertDoesNotExist()
                onAllNodesWithText("3.0 GB").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        // One list of streams with its sizes inside (Kisskh's HLS): every size keeps its row, as it is said.
        runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            val hls = Stream("Kisskh", "https://x.example/list.m3u8", 1080, "M3U8", emptyMap(), false)
            look("download-panel-hls", 0, { s, nav -> s.setPrefs { it.copy(downloadSize = 720) }; nav.downloadAsk = DownloadAsk(t, listOf("S1 E1" to eps.take(1)), 0, false, null, false, known = sizes, knownFree = 112_000_000_000, knownFrom = sizes.keys.associateWith { hls }); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            for (n in listOf("1080p", "720p", "480p")) onNodeWithText(n).assertExists(); onNodeWithText("Smaller file").assertDoesNotExist()
        }
        // A list read: only what is inside it. One picture alone is one row (奈飞工厂's showed four of 150 MB), by its source's word where it has one; 1080 and 720 are two.
        for ((name, quality, heights, shown) in listOf(listOf("one", 0, listOf(0), listOf("Best")), listOf("one-said", 1080, listOf(0), listOf("1080p")), listOf("two", 0, listOf(1080, 720), listOf("1080p", "720p")), listOf("wide", 0, listOf(816), listOf("Best")))) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            @Suppress("UNCHECKED_CAST") val inside = mapOf("https://x.example/list.m3u8" to heights as List<Int>)
            val hls = Stream("A", "https://x.example/list.m3u8", quality as Int, "M3U8", emptyMap(), false)
            look("download-panel-hls-$name", 0, { s, nav -> s.setPrefs { it.copy(downloadSize = 480) }; nav.downloadAsk = DownloadAsk(t, listOf("S1 E1" to eps.take(1)), 0, false, null, false, known = sizes.mapValues { 150_000_000L }, knownFree = 112_000_000_000, knownFrom = sizes.keys.associateWith { hls }, knownHeights = inside); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            for (n in listOf("Best", "1080p", "720p", "480p")) onNodeWithText(n).let { if (n in shown as List<*>) it.assertExists() else it.assertDoesNotExist() }
        }
        // Choose…: each one in or out, those downloaded dimmed, those watched with a line; Tamil's and Chinese too.
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            val pool = (1..24).map { Episode("Episode $it", 2, it, "e$it", null, null, null) }
            look("download-panel-choose-$code", 0, { s, nav ->
                runBlocking { Lang.use(code) }; s.setPrefs { it.copy(downloadSize = 1080) }
                nav.downloadAsk = DownloadAsk(t, listOf(tr("Next 5") to pool.subList(3, 8)), 0, false, null, false, null, false, pool, known = sizes, knownFree = 112_000_000_000); waitForIdle()
                onNodeWithText(tr("Choose…")).performClick(); waitForIdle()
                onNodeWithText("12").performClick(); waitForIdle()
                onNodeWithText(counted(6, "episode")).assertExists()
            }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            if (code == "en") { onNodeWithText("Done").performClick(); waitForIdle(); onNodeWithText("Download 6 episodes  ·  8.4 GB").assertExists() }
        } } finally { runBlocking { Lang.use("en") } }
        // Two qualities, 4K by its name and 1080p; a wide picture, one episode: its stream can be chosen, and Choose… answers again once chosen.
        runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            fun of(q: Int) = Stream("S $q", "https://x.example/$q", q, "VIDEO", emptyMap(), false)
            look("download-panel-two", 0, { s, nav -> s.setPrefs { it.copy(downloadSize = 0) }
                nav.downloadAsk = DownloadAsk(t, listOf("S2 E4" to eps.take(1), tr("Next 5") to eps.take(5)), 0, false, "https://x.example/wide.jpg", false, tr("To download just one, hold it on the title's page"), false, eps, known = sizes, knownFree = 112_000_000_000, knownFrom = mapOf(0 to of(2160), 1080 to of(1080), 720 to of(1080), 480 to of(1080))); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            onNodeWithText("4K").assertExists(); onNodeWithText("1080p").assertExists(); onNodeWithText("720p").assertDoesNotExist(); onNodeWithText("Picked for you").assertExists()
            onNodeWithText("Download S2 E4  ·  2.9 GB").assertExists(); onNodeWithText("1080p").performClick(); waitForIdle(); onNodeWithText("Download S2 E4  ·  1.4 GB").assertExists()
            onNodeWithText("Choose…").performClick(); waitForIdle(); onNodeWithText("To download just one, hold it on the title's page").assertExists(); onNodeWithText("Done").performClick(); waitForIdle()
            onNodeWithText("Choose…").performClick(); waitForIdle(); onNodeWithText("Choose episodes").assertExists()
        }
        runComposeUiTest {
            Ink.use(Prefs())
            look("download-panel-tv", 0, { s, nav -> s.setPrefs { it.copy(downloadSize = 1080) }; nav.downloadAsk = ask(112_000_000_000); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
        }
        Ink.use(Prefs())
    }
    /**
     * The subtitles a download keeps: a line in the panel, opened to choose their languages (this source here has none, so they are looked for online,
     * and translating one not found can be turned on); a downloaded one's line of them (kept, in the picture, none); and its own page, on a phone,
     * a television and in a window; Tamil's and Chinese too. Every word on them is in the languages.
     */
    @Test fun downloadSubtitles() {
        val sizes = mapOf(0 to 2_900_000_000L, 1080 to 1_400_000_000L, 720 to 640_000_000L, 480 to 310_000_000L)
        val ep = Episode("Episode 1", 1, 1, "e1", null, null, null)
        fun kept(n: Int, texts: List<SavedText>, from: String = "Server 1") = Download("d$n", t, "Episode $n", 1, n, "e$n", state = Saved2.Done, path = "/tmp/none/v$n.mkv", bytes = 1_200_000_000, total = 1_200_000_000, part = 1f, from = from, texts = texts)
        val here = File.createTempFile("subs", "").also { it.delete(); it.mkdirs(); it.deleteOnExit() }
        fun file(n: String) = File(here, n).also { it.writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n") }.path
        val texts = listOf(SavedText("English", file("v.0.English.srt"), "srt", "S"), SavedText("Malay", file("v.0.Malay.srt"), "srt", "S", "English", "Google Translate"))
        val rows = listOf(kept(1, texts).copy(inside = listOf("Korean")), kept(2, emptyList(), "Re:ANIME Hardsub (319 MB)"), kept(3, emptyList()), kept(4, emptyList()).copy(inside = listOf("English", "Korean")), kept(5, texts).copy(langs = listOf("English", "Malay", "Tamil"), missing = listOf("Tamil")))
        val all = java.util.TreeSet<String>()
        fun ComposeUiTest.gather() { onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) } }
        try { for (code in listOf("en", "ta", "zh", "words")) {
            fun use() = runBlocking { if (code == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(code) }
            runComposeUiTest {
                area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
                look("download-subtitles-line-$code", 0, { s, nav -> use(); s.setPrefs { it.copy(downloadSize = 1080, subtitleLang = "Malay") }; nav.downloadAsk = DownloadAsk(t, listOf("S1 E1" to listOf(ep)), 0, false, null, false, known = sizes, knownFree = 112_000_000_000); waitForIdle()
                    if (code == "words") gather() else if (code == "en") onNodeWithText("Malay, English").assertExists() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            }
            runComposeUiTest {
                area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
                look("download-subtitles-choose-$code", 0, { s, nav -> use(); s.setPrefs { it.copy(downloadSize = 1080, subtitleLang = "Malay", downloadTranslate = true) }; nav.downloadAsk = DownloadAsk(t, listOf("S1 E1" to listOf(ep)), 0, false, null, false, known = sizes, knownFree = 112_000_000_000); waitForIdle()
                    onNodeWithText(tr("Subtitles")).performClick(); waitForIdle()
                    if (code == "words") gather() else if (code == "en") { onAllNodesWithText("Search online").fetchSemanticsNodes().let { assertEquals(2, it.size) }; onNodeWithText("Translate if not found").assertExists() } }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
                if (code == "en") {
                    // Malay taken off, then Done: the line says English alone, and it is remembered.
                    onNodeWithText("Malay").performClick(); waitForIdle(); onNodeWithText("Done").performClick(); waitForIdle()
                    onNodeWithText("English").assertExists(); onNodeWithText("Malay").assertDoesNotExist()
                }
            }
            // Many languages from the source (as Kisskh's): those chosen listed, Tamil and Hindi to be translated from English, or from Malay chosen; the rest to add.
            runComposeUiTest {
                area = 390.dp to 1000.dp; phone = true; Ink.use(Prefs())
                val many = listOf("English", "Arabic", "Indonesian", "Malay", "Chinese", "Thai", "Vietnamese", "Spanish", "French", "Korean", "Japanese")
                var kept: Store? = null; var panel: Nav? = null
                look("download-subtitles-many-$code", 0, { s, nav -> use(); kept = s; panel = nav; s.setPrefs { it.copy(downloadSize = 1080, downloadSubs = listOf("Tamil", "English", "Hindi"), downloadTranslate = true) }; nav.downloadAsk = DownloadAsk(t, listOf("S1 E1" to listOf(ep)), 0, false, null, false, known = sizes, knownFree = 112_000_000_000, knownInside = many); waitForIdle()
                    onNodeWithText(tr("Subtitles")).performClick(); waitForIdle()
                    if (code == "words") gather() else if (code == "en") { onAllNodesWithText("Search online").fetchSemanticsNodes().let { assertEquals(2, it.size) }; onNodeWithText("In the video").assertExists(); onNodeWithText("More languages").assertExists(); onNodeWithText("Translate from").assertExists() } }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
                if (code == "en") {
                    // Arabic to translate from, out of the list its line opens; then English unticked, and Arabic, kept for translating though not ticked, says so.
                    onNodeWithText("Translate from").performClick(); waitForIdle(); val n = panel!!
                    runOnIdle { val sheet = n.sheet!!; assertEquals("Translate from", sheet.title); assertEquals("English", sheet.actions[sheet.chosen].first); n.sheet = null; sheet.actions.first { it.first == "Arabic" }.second() }; waitForIdle()
                    onNodeWithText("To translate from").assertExists()
                    onAllNodesWithText("English")[0].performClick(); waitForIdle(); onNodeWithText("In the video").assertDoesNotExist(); onAllNodesWithText("English").assertCountEquals(1)
                    // More languages: its source's others first, each saying so, then any other; one picked is ticked with the person's own.
                    onNodeWithText("More languages").performClick(); waitForIdle()
                    runOnIdle { val sheet = n.sheet!!; assertNotNull(sheet.aside!!(0)); assertTrue(sheet.actions.none { it.first == "Tamil" }); val k = sheet.actions.indexOfFirst { it.first == "German" }; assertNull(sheet.aside!!(k)); n.sheet = null; sheet.actions[k].second() }; waitForIdle()
                    onNodeWithText("German").assertExists(); onAllNodesWithText("Search online").assertCountEquals(3)
                    onNodeWithText("Done").performClick(); waitForIdle(); assertEquals("Arabic", kept!!.prefs.downloadTranslateFrom); assertEquals(listOf("Tamil", "Hindi", "German"), kept!!.prefs.downloadSubs)
                }
            }
            runComposeUiTest {
                area = 390.dp to 600.dp; phone = true; Ink.use(Prefs())
                look("download-subtitles-rows-$code", 0, { _, _ -> use(); waitForIdle(); if (code == "words") gather() else if (code == "en") { onNodeWithText("English  ·  Malay  ·  Korean").assertExists(); onNodeWithText("English  ·  Korean").assertExists(); onNodeWithText("English  ·  Malay  ·  Tamil not found").assertExists(); onNodeWithText("Subtitles in the picture").assertExists(); onNodeWithText("No subtitles").assertExists() } }) { _, nav ->
                    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(10.dp)) { for (d in rows) DownloadRow(d, false, nav) {} }
                }
            }
            for (where in if (code == "en") listOf("phone", "tv", "wide") else listOf("phone")) runComposeUiTest {
                when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "wide" -> { area = 1280.dp to 800.dp; phone = true }; else -> area = 960.dp to 540.dp }
                Ink.use(Prefs())
                look("download-subtitles-page-$where-$code", 0, { s, _ -> use(); s.setPrefs { it.copy(translateTo = "id") }; s.downloads.seed(rows); waitForIdle(); Thread.sleep(300); waitForIdle()
                    if (code == "words") gather() else if (code == "en") { onNodeWithText("On this device").assertExists(); onNodeWithText("In the video").assertExists(); onNodeWithText("Inside the video file").assertExists(); onNodeWithText("Translated from English, with Google Translate").assertExists(); onNodeWithText("Search subtitles online").assertExists(); onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Translate into Indonesian")); onNodeWithText("Translate into Indonesian").assertExists(); onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("In the video")) } }) { _, nav ->
                    DownloadSubtitlesScreen(remember { Screen.DownloadSubtitles("d1") }, nav)
                }
            }
        } } finally { runBlocking { Lang.use("en") }; Lang.words = emptyMap() }
        assertEquals(emptySet(), all - setOf("S", "Google Translate", "OpenSubtitles", "EN", "MS", "1.2 GB", "1.4 GB", "2.9 GB", "310 MB", "640 MB", "1080p", "720p", "480p", "One Piece", "One Piece  ·  S1 E1  ·  Episode 1", "S1 E1  ·  Episode 1", "S1 E2  ·  Episode 2", "S1 E3  ·  Episode 3", "S1 E4  ·  Episode 4", "S1 E5  ·  Episode 5", "KO", "TA", "HI"), "Not in the languages: put these in tr()")
        Ink.use(Prefs())
    }
    /** A download on its way shows how far it has come: a bar under its row (the accent running, quiet paused or waiting, chili stopped), and a ring round a film's button and an episode's mark. */
    @Test fun downloadProgress() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
        fun of(n: Int, state: Saved2, part: Float, bytes: Long, total: Long, why: String? = null) = Download("d$n", t, "Episode $n", 1, n, "e$n", state = state, part = part, bytes = bytes, total = total, why = why)
        val rows = listOf(of(4, Saved2.Running, .64f, 980_000_000, 1_500_000_000), of(5, Saved2.Paused, .3f, 420_000_000, 1_400_000_000), of(6, Saved2.Waiting, 0f, 0, -1), of(7, Saved2.Failed, .41f, 600_000_000, 1_450_000_000, "The server refused it (403)"))
        look("download-progress", 0) { _, nav ->
            Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(10.dp)) {
                for (d in rows) DownloadRow(d, true, nav) {}
                Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(18.dp), androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).downloadRing(Saved2.Running, .64f), androidx.compose.ui.Alignment.Center) { Icon(Icons.download, 20.dp, Ink.pandan) }
                    Box(Modifier.size(48.dp).background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).downloadRing(Saved2.Paused, .3f), androidx.compose.ui.Alignment.Center) { Icon(Icons.download, 20.dp, Ink.ivory) }
                    Box(Modifier.size(22.dp).downloadRing(Saved2.Running, .64f, 2.5.dp), androidx.compose.ui.Alignment.Center) { Icon(Icons.download, 10.dp, Ink.pandan) }
                    Box(Modifier.size(22.dp).downloadRing(Saved2.Paused, .3f, 2.5.dp), androidx.compose.ui.Alignment.Center) { Icon(Icons.pause, 10.dp, Ink.mute) }
                }
            }
        }
        onNodeWithText("64%  ·  980 MB / 1.5 GB").assertExists(); onNodeWithText("The server refused it (403)").assertExists()
    }
    /**
     * Chapters translated as they download: the panel's Translate them too, on, with the reader's language and translator as chips (a novel's, a
     * manga's slower); and Downloads' rows of them, translating page by page, translated, and some pages that couldn't be. Tamil's and Chinese too.
     */
    @Test fun downloadTranslated() {
        val novel = Title("Martial Peak", "/n/peak", "P/S", type = NovelParts.KIND)
        val manga = Title("Solo Leveling", "/m/solo", "P/S", type = MangaParts.KIND)
        fun ask(x: Title) = DownloadAsk(x, listOf("Chapter 12" to listOf(Episode("Chapter 12", null, 12, "c12", null, null, null))), 0, false, null, true, known = mapOf(0 to 36_000L), knownFree = 112_000_000_000)
        try { for (code in listOf("en", "ta", "zh")) for ((name, x) in listOf("novel" to novel, "manga" to manga)) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; Ink.use(Prefs())
            var reads = true
            look("download-translated-$name-$code", 0, { s, nav -> reads = s.platform.readsPictures; runBlocking { Lang.use(code) }; s.setPrefs { it.copy(novelTranslate = true, mangaTranslate = true, translateTo = "fr", turning = it.turning.copy(readDownloads = true)) }; nav.downloadAsk = ask(x); waitForIdle() }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.downloadAsk?.let { DownloadPanel(it, nav, Modifier) } } }
            if (code == "en") {
                if (name == "novel" || reads) { onNodeWithText("Translate them too").assertExists(); onNodeWithText("Français").assertExists(); onNodeWithText("Google Translate").assertExists() }
            }
        } } finally { runBlocking { Lang.use("en") } }
        fun of(n: Int, x: Title, f: (Download) -> Download) = f(Download("t$n", x, "Chapter $n", null, n, "c$n", state = Saved2.Done, bytes = 9_000_000, total = 9_000_000, part = 1f, readIn = "fr"))
        val rows = listOf(of(41, manga) { it.copy(toTurn = 18, turned = 6) }, of(12, novel) { it.copy(saidIn = "fr", toTurn = 1, turned = 1, bytes = 36_000, total = 36_000) }, of(8, manga) { it.copy(saidIn = "fr", toTurn = 18, turned = 18, unsaid = 3) }, of(13, novel) { it.copy(saidIn = "fr", toTurn = 1, turned = 1, unsaid = 1) })
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
            look("download-translated-rows-$code", 0, { _, _ -> runBlocking { Lang.use(code) }; waitForIdle() }) { _, nav ->
                Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(10.dp)) { for (d in rows) DownloadRow(d, true, nav) {} }
            }
            if (code == "en") {
                for (w in listOf("Translating page 7 of 18", "Translated into Français", "3 pages couldn't be translated", "Only part of it could be translated")) onNodeWithText(w, substring = true).assertExists()
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** Downloads' page: what they take by kind and what was watched, against the room left, with what was watched to free; one that stopped, with another stream to try; Tamil's and Chinese too. */
    @Test fun downloadsPage() {
        val film = Title("Green Hours", "f", "P/S", type = "Movie")
        fun of(n: Int, state: Saved2, bytes: Long, title: Title = t, film: Boolean = false, from: String? = null) = Download("d$n", title, "Episode $n", 1, n, "e$n", state = state, bytes = bytes, total = bytes, film = film, from = from, part = if (state == Saved2.Done) 1f else .41f, why = if (state == Saved2.Failed) "The server refused it (403)" else null)
        val list = listOf(of(1, Saved2.Done, 1_400_000_000), of(2, Saved2.Done, 1_300_000_000), of(3, Saved2.Done, 1_500_000_000), of(4, Saved2.Done, 2_100_000_000, film, true), of(5, Saved2.Failed, 600_000_000, from = "Server 2"))
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
            look("downloads-page-$code", 0, { s, _ -> runBlocking { Lang.use(code) }; s.setWatched(t, listOf(Episode("Episode 1", 1, 1, "e1", null, null, null), Episode("Episode 2", 1, 2, "e2", null, null, null)), true); waitForIdle()
                if (code == "en") { onNodeWithText("Frees 2.7 GB").assertExists(); onNodeWithText("Try another stream").assertExists() } }) { s, nav ->
                Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    StorageBar(s, nav, list, 112_000_000_000)
                    DownloadRow(list[4], true, nav) {}
                }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A title's downloads (issue 39): Show in folder beside Remove all, its title's folder in the folder of its kind; a phone in a long language and a short one. */
    @Test fun downloadedFolder() {
        val top = File.createTempFile("kept", "").also { it.delete() }.resolve("Shows/" + t.name).also { it.mkdirs() }
        val list = (1..3).map { n -> top.resolve("${t.name} S01E0$n.mp4").writeText("v"); Download("k$n", t, "Episode $n", 1, n, "e$n", state = Saved2.Done, dir = "$top/S01E0$n", path = "$top/${t.name} S01E0$n.mp4", bytes = 1_000_000_000, total = 1_000_000_000, part = 1f, loose = true) }
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("downloaded-folder-$code", 0, { s, _ -> runBlocking { Lang.use(code); s.downloads.seed(list) }; waitForIdle(); onNodeWithText(tr("Show in folder")).assertExists(); onNodeWithText(tr("Remove all {1}", 3)).assertExists() }) { _, nav -> DownloadedScreen(Screen.Downloaded(t), nav) }
        } } finally { runBlocking { Lang.use("en") }; top.parentFile.parentFile.deleteRecursively() }
    }
    /** Downloads' page as drawn: what is coming and, as posters, what is ready, with automatic downloads; side by side on a computer or a TV, one after the other on a phone; Tamil's and Chinese too. */
    @Test fun downloadsLayout() {
        val film = Title("Green Hours", "f", "P/S", type = "Movie"); val other = Title("Night Market", "n", "P/S", type = "TvSeries")
        fun of(n: Int, state: Saved2, bytes: Long, title: Title = t, film: Boolean = false) = Download("d$n${title.name}", title, "Episode $n", 1, n, "e$n", state = state, bytes = bytes, total = if (state == Saved2.Done) bytes else 1_500_000_000, film = film, part = if (state == Saved2.Done) 1f else .41f, from = "Server 1", why = if (state == Saved2.Failed) "The server refused it (403)" else null)
        val list = listOf(of(1, Saved2.Done, 1_400_000_000), of(2, Saved2.Done, 1_300_000_000), of(3, Saved2.Running, 600_000_000), of(4, Saved2.Waiting, 0), of(1, Saved2.Done, 2_100_000_000, film, true),
            of(1, Saved2.Done, 1_200_000_000, other), of(2, Saved2.Done, 1_250_000_000, other), of(3, Saved2.Failed, 300_000_000, other))
        try { for ((where, code) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "wide" to "en", "wide" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 1400.dp; phone = true; touch = true } else area = 1280.dp to 800.dp
            Ink.use(Prefs())
            look("downloads-layout-$where-$code", 0, { s, _ -> runBlocking { Lang.use(code); s.downloads.seed(list) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
                if (code == "en") { if (where == "wide") onNodeWithText("Automatic downloads").assertExists(); onNodeWithText("Green Hours").assertExists(); onNodeWithText("Downloading").assertExists(); onAllNodesWithText("Night Market").onFirst().assertExists() } }) { _, nav ->
                CompositionLocalProvider(LocalWide provides (where == "wide")) { Box(Modifier.fillMaxSize().padding(top = 20.dp)) { if (where == "wide") DownloadsList(nav, 28.dp, Modifier) else DownloadsScreen(nav) } }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** Downloads found in their folder: the button for it on an empty page, what is known by its folder's name alone among them, and the page that says which title it is, chosen with a remote too. */
    @Test fun foundDownloads() {
        val plain = Title("Found Show", "file:///x/Found Show/E01/v.mkv", DIRECT, type = "Anime")
        val list = (1..2).map { n -> Download("f$n", plain, "Episode $n", null, n, "file:///x/Found Show/E0$n/v.mkv", state = Saved2.Done, dir = "/x/Found Show/E0$n/.found-f$n", path = "/x/Found Show/E0$n/v.mkv", bytes = 900_000_000, total = 900_000_000, part = 1f, loose = true, found = true) }
        try { for (code in listOf("en", "ta", "zh")) for (where in listOf("empty", "episodes", "which")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; touch = true
            look("found-downloads-$where-$code", 0, { s, nav -> runBlocking { Lang.use(code); if (where != "empty") s.downloads.seed(list); s.toggleSaved(t.copy(name = "Found Show", url = "own", source = s.sources[0].id)) }; waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                when (where) {
                    "empty" -> onNodeWithText(tr("Find my downloads")).assertExists()
                    "episodes" -> { onNodeWithText(tr("Details")).assertDoesNotExist(); onNodeWithText(tr("Which title is it?")).performClick(); waitForIdle(); assertIs<Screen.WhichTitle>(nav.stack.last()) }
                    else -> { onNodeWithText(tr("In Library")).assertExists() }
                }
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { when (where) { "empty" -> DownloadsScreen(nav); "episodes" -> DownloadedScreen(Screen.Downloaded(plain), nav); else -> WhichTitlePage(remember { Screen.WhichTitle(plain) }, nav) } } }
        } } finally { runBlocking { Lang.use("en") } }
        // A television's remote: from the field down to the person's own title, which all of them become.
        runComposeUiTest { area = 960.dp to 540.dp; phone = false; touch = false; var moves: androidx.compose.ui.focus.FocusManager? = null
            look("found-downloads-tv", 0, { s, nav -> runBlocking { s.toggleSaved(t.copy(name = "Found Show", url = "own", source = s.sources[0].id)) }; s.downloads.seed(list); nav.push(Screen.WhichTitle(plain)); waitForIdle(); mainClock.advanceTimeBy(800); waitForIdle()
                val own = isFocused() and hasText("Found Show", substring = true) and !hasSetTextAction(); var downs = 0
                while (onAllNodes(own).fetchSemanticsNodes().isEmpty() && downs++ < 6) { runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }; waitForIdle() }
                onNode(own).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }; waitForIdle()
                assertTrue(s.downloads.all.all { it.title.url == "own" }, "chosen with the remote")
            }) { _, nav -> moves = androidx.compose.ui.platform.LocalFocusManager.current; WhichTitlePage(remember { Screen.WhichTitle(plain) }, nav) }
        }
    }
    /** A menu of what can be done with something is drawn as every other: a name on top, a sign to every line, what takes away last and in red. */
    private fun tidy(nav: Nav, what: String): Sheet { val n = nav.sheet ?: fail("$what has no menu"); val marks = assertNotNull(n.marks, "$what has no signs"); assertNotNull(n.head, "$what has no top")
        val all = n.actions.indices.map { marks(it) ?: fail("$what: ${n.actions[it].first} has no sign") }
        assertEquals(all.map { it.danger }.sorted(), all.map { it.danger }, "$what: what takes away comes last (${n.actions.map { it.first }})"); return n }
    /**
     * The menus of a download (a film, an episode coming, a title's), a collection, My list, a song, a channel, a bookmark, a title on a tracker, a list to take
     * out, a question whether to take away, Save to and a goal: on a phone, a television and a phone on its side; in long languages, a short one and from the right.
     * Up and Down walk each on a television, from its first line to its last.
     */
    @Test fun tidyMenus() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "phone" to "ar", "phone" to "light", "tv" to "en", "tv" to "ta", "low" to "ta")) runComposeUiTest {
            val code = if (lang == "light") "en" else lang; runBlocking { Lang.use(code) }; if (lang == "light") Ink.use(Prefs(room = Room.Light)); var moves: androidx.compose.ui.focus.FocusManager? = null
            when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true; touch = true }; "low" -> { area = 844.dp to 390.dp; phone = true; touch = true }; else -> area = 960.dp to 540.dp }
            val film = Title("The Taste of Tea", "f", "P/S", type = "Movie", year = 2004)
            fun of(n: Int, title: Title, state: Saved2 = Saved2.Done, film: Boolean = false) = Download("d$n${title.name}", title, "Episode $n", 1, n, "e$n", state = state, bytes = 1_000_000_000, total = 1_500_000_000, film = film, part = if (state == Saved2.Done) 1f else .41f)
            val list = listOf(of(1, film, film = true), of(1, t), of(2, t, Saved2.Running), of(3, t, Saved2.Failed))
            val song = Song("1", "Ocean Eyes", "a", "Billie Eilish", artistId = "x", album = "dont smile at me", albumId = "y")
            val shows = listOf("Queen of Tears", "Moving", "Lovely Runner", "Signal").mapIndexed { i, x -> Title(x, "/$i", "x/Kisskh", type = "AsianDrama") }
            try { look("menu-$where-$lang", 0, { s, nav -> runBlocking { Lang.use(code) }
                var id = ""; runOnIdle { s.downloads.seed(list); shows.forEach { s.toggleSaved(it) }; id = s.newCollection("Korean dramas", shows[0]); shows.drop(1).forEach { s.toggleIn(id, it) } }
                fun shot(name: String) { waitForIdle(); mainClock.advanceTimeBy(700); waitForIdle(); repeat(3) { Thread.sleep(20); waitForIdle() }; System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "menu-$where-$lang-$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
                fun menu(name: String, asks: Boolean = false, open: () -> Unit) { runOnIdle { nav.sheet = null }; waitForIdle(); runOnIdle(open); waitForIdle(); if (!asks) tidy(nav, name)
                    shot(name)
                    if (where == "tv" && !asks) { val n = nav.sheet!!; waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                        fun on(i: Int) = onAllNodes(isFocused() and (hasText(n.actions[i].first) or hasAnyDescendant(hasText(n.actions[i].first)))).fetchSemanticsNodes().isNotEmpty()
                        assertTrue(on(0), "$name: the first line has the focus"); repeat(n.actions.size + 1) { runOnIdle { moves!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }; waitForIdle() }
                        assertTrue(on(n.actions.lastIndex), "$name: Down comes to the last line") } }
                menu("film") { titleSheet(s, nav, film, listOf(list[0].id)) }
                assertEquals(tr("Play"), nav.sheet!!.actions.first().first); assertEquals(tr("Remove it"), nav.sheet!!.actions.last().first)
                menu("coming") { downloadSheet(s, nav, list[2]) }; assertEquals(tr("Pause"), nav.sheet!!.actions.first().first)
                menu("failed") { downloadSheet(s, nav, list[3]) }; assertEquals(tr("Try again"), nav.sheet!!.actions.first().first)
                menu("title") { titleSheet(s, nav, t, list.drop(1).map { it.id }) }
                menu("song") { songSheet(s, nav, song, "p" to 0) }
                assertEquals(tr("Remove from this playlist"), nav.sheet!!.actions.last().first)
                menu("playlists") { addToSheet(s, nav, listOf(song)) }
                menu("bookmark") { bookmarkSheet(s, nav, "k", Bookmark(t, "2", "Pirate Hunter", 1, 2, ms = 1_122_000, note = "the confession", at = s.platform.now())) }
                menu("tracked") { nav.trackedSheet(s, Tracker.Simkl, Listed(film, OnList.Planning, ref = "movies:1")) }
                menu("export") { exportSheet(s, nav, "Korean dramas", shows, id) }
                menu("remove", asks = true) { nav.sheet = Sheet(tr("Remove {1}?", "Kisskh"), null, listOf(tr("Keep it") to {}, tr("Remove it") to {})) }
                runOnIdle { nav.sheet = null; nav.saveTo = shows[1] }; shot("save-to"); runOnIdle { nav.saveTo = null; nav.goalFor = id }; shot("goal"); runOnIdle { nav.goalFor = null }; waitForIdle()
                // A collection's own, and My list's, from the page.
                if (where == "phone") { runOnIdle { nav.shelf = id }; waitForIdle(); repeat(3) { Thread.sleep(40); waitForIdle() }
                    onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); tidy(nav, "collection"); shot("collection")
                    assertEquals(tr("Delete"), nav.sheet!!.actions.last().first); runOnIdle { nav.sheet = null; nav.shelf = null }; waitForIdle()
                    onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); tidy(nav, "library"); shot("library") }
            }) { _, nav -> moves = androidx.compose.ui.platform.LocalFocusManager.current
                CompositionLocalProvider(LocalWide provides (where != "phone"), androidx.compose.ui.platform.LocalLayoutDirection provides (if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr)) { Box(Modifier.fillMaxSize()) {
                    if (where == "phone") LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder())
                    nav.sheet?.let { key(it) { SheetPanel(it, nav, Modifier) } }; nav.saveTo?.let { SaveToPanel(it, nav, Modifier) }; nav.goalFor?.let { GoalPanel(it, nav, Modifier) } } } }
            } finally { runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
        }
    }
    /** The menus opened from their own pages are drawn so too: a server's, a website's, an extension's whose list went, a chat's message with its reactions, a channel's and a group's, and Automatic downloads. */
    @Test fun tidyMenusOfPages() {
        val site = MediaServer("site-t", ServerKind.Website, "watchsite.example", "https://watchsite.example/", site = SiteMap(search = "https://watchsite.example/?s={q}", works = true))
        for ((what, lang) in listOf("server", "website", "extension", "chat", "channel", "group", "auto").flatMap { listOf(it to "en", it to "ta") }) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = 390.dp to 844.dp; phone = true; touch = true
            try { look("menu-page-$what-$lang", 0, { s, nav -> runBlocking { Lang.use(lang) }; val opens = SemanticsMatcher("can be pressed") { it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
                when (what) {
                    "server" -> { runBlocking { s.keepServer(MediaServer("a", ServerKind.Smb, "Living room", "smb://192.168.1.10", "sam", path = "Videos"), "t") }; repeat(3) { Thread.sleep(40); waitForIdle() }; onAllNodes(hasText("Living room") and opens).onLast().performClick() }
                    "website" -> { runBlocking { s.keepServer(site, null) }; repeat(3) { Thread.sleep(40); waitForIdle() }; onAllNodes(hasText("watchsite.example") and opens).onFirst().performClick() }
                    "extension" -> { runBlocking { fill(s) }; val i = s.saved.installed.first { it.sources.isNotEmpty() }; runOnIdle { s.changeForTests { it.copy(repos = emptyList()) } }; waitForIdle(); onAllNodes(hasText(i.info.name) and opens).onFirst().performScrollTo().performClick() }
                    "chat" -> { someFriends(s); val now = s.platform.now(); s.friends.change { b -> b.copy(chats = mapOf("k1" to Chat(listOf(ChatLine("a", false, now - 60_000, "you seen frieren yet??", myReact = REACTS[1])), read = now))) }
                        repeat(8) { Thread.sleep(60); waitForIdle() }; onNodeWithText("you seen frieren yet??").performTouchInput { longClick() } }
                    "channel" -> runOnIdle { s.live.held(Channel(t.copy(name = "Bloomberg TV", poster = null, type = "Live", source = LIVE), "News", "f", "My playlist"), nav) }
                    "group" -> runOnIdle { s.live.heldGroup(LiveGroup("g", "News I watch", listOf("a", "b")), nav) }
                    else -> runOnIdle { nav.autoDownloads = Unit }
                }
                waitForIdle(); mainClock.advanceTimeBy(700); waitForIdle(); if (what != "auto") tidy(nav, what)
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) {
                when (what) { "server" -> ServersPage(nav); "website" -> ExtensionsScreen(remember { Screen.Extensions(Kind.Websites) }, nav); "extension" -> ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav); "chat" -> ChatPage(nav, "k1") }
                nav.sheet?.let { SheetPanel(it, nav, Modifier) }; nav.autoDownloads?.let { AutoPanel(nav, Modifier) } } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** All that are still downloading removed at once from a phone's ···, last in it, asked first; what is downloaded stays. */
    @Test fun removeAllComing() = runComposeUiTest {
        fun of(n: Int, state: Saved2) = Download("d$n", t, "Episode $n", 1, n, "e$n", state = state, bytes = 1_000_000, total = 2_000_000, part = if (state == Saved2.Done) 1f else .5f)
        area = 390.dp to 800.dp; phone = true; touch = true
        look("downloads-remove-all", 0, { s, nav -> s.downloads.seed(listOf(of(1, Saved2.Done), of(2, Saved2.Paused), of(3, Saved2.Waiting), of(4, Saved2.Failed))); waitForIdle()
            onNodeWithContentDescription("More options").performClick(); waitForIdle()
            assertEquals(listOf("Open a file", "Play a link", "Open a torrent file", "Find my downloads", "Automatic downloads", "Remove all still downloading (3)"), nav.sheet!!.actions.map { it.first })
            nav.sheet!!.actions.last().second(); waitForIdle()
            val sheet = nav.sheet!!; assertEquals("Remove all 3", sheet.title); assertEquals(listOf("Keep them", "Remove them"), sheet.actions.map { it.first })
            sheet.actions[1].second(); waitForIdle(); assertEquals(listOf("d1"), s.downloads.all.map { it.id })
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { DownloadsScreen(nav) } }
    }
    /** Downloads' rows of chips (what is downloaded by kind, automatic downloads' how many) keep a ring whole at their ends, where a scrolled row cut it: the last kind's on its right, Off's on its left; and the page in the light room. */
    @Test fun downloadsRingsWhole() {
        val manga = Title("Blue Lock", "m", "P/S", type = "Manga"); val film = Title("Green Hours", "f", "P/S", type = "Movie")
        fun of(n: Int, title: Title, state: Saved2 = Saved2.Done, film: Boolean = false) = Download("d$n${title.name}", title, "Episode $n", 1, n, "e$n", state = state, bytes = 1_000_000_000, total = 1_500_000_000, film = film, part = if (state == Saved2.Done) 1f else .41f)
        val list = listOf(of(1, t), of(2, t, Saved2.Running), of(1, film, film = true), of(1, manga))
        for ((chip, right) in listOf("Manga" to true, "Off" to false)) runComposeUiTest {
            area = 1280.dp to 1400.dp
            look("downloads-ring-$chip", 0, { s, _ -> runBlocking { s.downloads.seed(list) }; waitForIdle()
                onNodeWithText(chip).performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
                val b = onNodeWithText(chip).fetchSemanticsNode().boundsInRoot
                val img = onRoot().captureToImage().asSkiaBitmap()
                // The middle of the ring's line beside the chip: a TV's, 3dp out and 3dp thick.
                val side = (3 + 1.5f) * density.density
                val x = (if (right) b.right + side else b.left - side).toInt(); val y = b.center.y.toInt()
                val c = img.getColor(x, y); val g = (c shr 8) and 0xFF; val bl = c and 0xFF
                assertTrue(g > 50 && g > bl + 25, "No ring beside $chip at $x,$y: ${Integer.toHexString(c)}")
            }) { _, nav -> CompositionLocalProvider(LocalWide provides true) { DownloadsList(nav, 28.dp, Modifier) } }
        }
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 1400.dp; phone = true; touch = true; Ink.use(Prefs(room = Room.Light))
            look("downloads-light-$code", 0, { s, _ -> runBlocking { Lang.use(code); s.downloads.seed(list) }; waitForIdle() }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { DownloadsScreen(nav) } }
        } } finally { runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    }
    /** What is downloading, over the tabs on a phone: what it is, how far, how fast and how long it has to go; several at once; Tamil's and Chinese too. */
    @Test fun downloadsBar() {
        fun of(n: Int, state: Saved2, part: Float, bytes: Long, total: Long) = Download("d$n", t, "Episode $n", 1, n, "e$n", state = state, part = part, bytes = bytes, total = total)
        val one = listOf(of(4, Saved2.Running, .64f, 980_000_000, 1_500_000_000))
        val many = one + of(5, Saved2.Running, .2f, 280_000_000, 1_400_000_000) + of(6, Saved2.Waiting, 0f, 0, -1)
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
            look("downloads-bar-$code", 0, { _, _ -> runBlocking { Lang.use(code) }; waitForIdle(); onNodeWithText(tr("{1} downloads", 3)).assertExists() }) { _, _ ->
                Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.spacedBy(14.dp, androidx.compose.ui.Alignment.Bottom)) {
                    DownloadsBar(one, 8_420_000, Modifier, {}) {}
                    DownloadsBar(many, 14_600_000, Modifier, {}) {}
                    DownloadsBar(listOf(of(6, Saved2.Waiting, 0f, 0, -1)), 0, Modifier, {}) {}
                    Spacer(Modifier.height(74.dp))
                }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A stream's size where its name doesn't say, in Which stream? as a download is chosen; Tamil's and Chinese too. */
    @Test fun downloadSizes() {
        try { for (code in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = Room.Light))
            look("download-size-stream-$code", 0, { _, _ -> runBlocking { Lang.use(code) }; waitForIdle(); onNodeWithText("245 MB").assertExists(); onNodeWithText("2.1 GB").assertExists() }) { _, nav ->
                val sheet = Sheet(tr("Which stream?"), null, listOf("Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 💾 2,1 GB", "Server 2", "Server 3").map { it to {} }, streams = true, aside = { listOf(null, "245 MB", null)[it] })
                Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A stream held, or its dots pressed: its own actions in the list's place, then all it is; Tamil's and Chinese too. */
    /**
     * Issue 31, on a computer: each stream's link, download and other app as buttons at its row's end, said under the mouse; Right from a
     * row to them and Left back; Plays in above them, VLC chosen there being where it plays. Tamil's and Chinese's too.
     */
    @Test fun streamRowsOnComputer() {
        val names = listOf("MoviesDrive [Hub-Cloud[FSL Server]]\n720p WEB-DL Hindi English DUBBED x264 5.1 💾 519 MB", "MoviesDrive [Hub-Cloud[Pixeldrain]]\n720p WEB-DL Hindi English x264 💾 519 MB",
            "4KHDHub [HubCloud] 2160p HDR10 HEVC Hindi English German DDP 5.1 💾 2.9 GB", "FSL Server 1080p Hindi AAC 💾 1.4 GB")
        val links = names.mapIndexed { k, n -> Stream(n, "https://x.example/$k.mkv", 0, "VIDEO", emptyMap(), false) }
        val episode = Episode("Secrets", 1, 1, "e1", null, null, null)
        try { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 1280.dp to 800.dp; phone = true; givenPlayers = listOf("vlc" to "VLC", "potplayer" to "PotPlayer")
            look("stream-rows-computer-$lang", 0, { store, _ ->
                runBlocking { Lang.use(lang) }; waitForIdle()
                // Named as the list was made, in English before the language was changed.
                if (lang == "en") for (said in listOf("Copy the link", "Download this stream", "Play in another app")) assertEquals(4, onAllNodesWithContentDescription(said, useUnmergedTree = true).fetchSemanticsNodes().size, said)
                onNodeWithText(tr("Plays in")).assertExists(); onNodeWithText("Streamlah").assertExists()
                if (lang == "en") {
                    // Right from the row the keys are on: its first button; Left: the row again.
                    waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                    onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
                    onNode(isFocused()).assert(hasContentDescription("Copy the link"))
                    onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }; waitForIdle()
                    onNode(isFocused()).assert(hasContentDescription("Copy the link").not())
                    // The mouse over one: what it does, said.
                    onAllNodesWithContentDescription("Download this stream", useUnmergedTree = true)[1].performMouseInput { moveTo(center) }; waitForIdle()
                    onAllNodesWithText("Download this stream").onFirst().assertExists()
                    onNodeWithText("VLC").performClick(); waitForIdle()
                    assertEquals("vlc", store.prefs.player)
                    onAllNodesWithContentDescription("Download this stream", useUnmergedTree = true)[1].performMouseInput { moveTo(Offset(-200f, -200f)) }
                }
            }) { store, nav ->
                val scope = rememberCoroutineScope()
                val sheet = remember { Sheet(tr("Which stream?"), null, links.map { it.name to {} }, streams = true, held = { i -> links.getOrNull(i)?.let { heldStream(store, scope, t, episode, it, emptyList(), download = true) } }, stream = { links.getOrNull(it) }, about = t, aboutNote = "S1 · E1") }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        // A television, a phone: only another app's at each row's end (one tap, Discord), the row held for the rest; no Plays in.
        // Tamil's (long) and Chinese's phone too.
        try { for ((tv, lang) in listOf(true to "en", false to "en", false to "ta", false to "zh")) runComposeUiTest {
            if (!tv) { area = 390.dp to 844.dp; phone = true; touch = true }
            givenPlayers = listOf("vlc" to "VLC")
            look("stream-rows-${if (tv) "tv" else "phone"}${if (lang == "en") "" else "-$lang"}", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
                assertTrue(onAllNodesWithContentDescription("Copy the link", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()); onNodeWithText("Plays in").assertDoesNotExist()
                assertEquals(4, onAllNodesWithContentDescription("Play in another app", useUnmergedTree = true).fetchSemanticsNodes().size)
                if (tv) {
                    // Right from the row: its button; Left: the row again.
                    waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
                    onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle()
                    onNode(isFocused()).assert(hasContentDescription("Play in another app"))
                    onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionLeft) }; waitForIdle()
                    onNode(isFocused()).assert(hasContentDescription("Play in another app").not())
                }
            }) { store, nav ->
                val scope = rememberCoroutineScope()
                // A phone here is an Android's, as Play in another app is.
                (store.platform as Fake).android = !tv
                val sheet = remember { Sheet("Which stream?", null, links.map { it.name to {} }, streams = true, held = { i -> links.getOrNull(i)?.let { heldStream(store, scope, t, episode, it, emptyList(), download = true) } }, stream = { links.getOrNull(it) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
    }

    /** What plays now at the top of the player's Sources (issue 31): its eight facts, the stream's link and download at its rows' end on a computer; Tamil's and Chinese's too. */
    @Test fun playingNowInSources() {
        fun st(name: String, from: String) = Stream(name, "https://x.example/" + name.length, 720, "VIDEO", emptyMap(), false, from = from)
        val links = listOf(st("Hub-Cloud [FSL Server] 720p Hindi 💾 519 MB", "MoviesDrive"), st("Hub-Cloud [Pixeldrain] 720p 💾 519 MB", "MoviesDrive"), st("HubCloud [Download] 2160p 💾 2.9 GB", "4KHDHub"))
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        try { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
            area = 1280.dp to 800.dp; phone = true
            val playing = object : Player by Still(0) {
                override val audioTracks = listOf(Track("3", "Hindi", "hin", true))
                override suspend fun facts() = Facts("mpv", codec = "H.264", width = 1280, height = 720, bitrate = 2_100_000, fps = 23.976f, audioCodec = "EAC3", channels = 6, sampleRate = 48000)
            }
            look("player-playing-now-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; Thread.sleep(1200); waitForIdle()
                onNodeWithText("1280×720").assertExists(); onNodeWithText("23.976").assertExists(); onNodeWithText(tr("{1} Mbps", "2.1")).assertExists(); onNodeWithText("EAC3").assertExists()
                onNodeWithText("5.1").assertExists(); onNodeWithText(tr("{1} kHz", "48")).assertExists(); onNodeWithText(tr("Hindi")).assertExists(); onNodeWithText(tr("All details")).assertExists()
                // Named as the list was made, in English before the language was changed.
                if (lang == "en") assertEquals(2, onAllNodesWithContentDescription("Copy the link", useUnmergedTree = true).fetchSemanticsNodes().size)
            }) { _, _ ->
                Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                    PlayerPanel(Panel.Sources, {}, Screen.Play(t, eps.take(1), 0, 0), playing, false, false, Streams(links, emptyList()), 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(440.dp), sourceOf = { it.from!! }) }
            }
        } } finally { runBlocking { Lang.use("en") } }
    }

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
    /**
     * A long list of streams from several sources: what gave them as tabs with their counts, the quality switch and the
     * Filters button; one quality chosen with filters set, each shown to take away; and the panel of filters. Tamil's and
     * Chinese too, and a television's.
     */
    /** The streams wanted in Settings: only they in Which stream?, the tag above saying which and how many aren't shown; tapped, all of them. */
    @Test fun streamsWanted() {
        val all = listOf(
            "🐧 PenguPlay 4K • 4KHDHub · R2 • MKV • REMUX • HDR10+ • DV • 💾 68.4 GB • 🇬🇧 English", "🐧 PenguPlay 4K • 2Peckle • BluRay • HEVC • HDR • 💾 22.0 GB • Hindi",
            "CNCVerse 4K • WEB-DL • HDR10 • DV • Multi • 💾 8.4 GB", "CNCVerse 1080p • WEB-DL • x264 • Multi • DDP5.1 • 💾 2.6 GB",
            "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264.AAC 👤 120 💾 2.1 GB 🇬🇧", "Torrentio 720p The.Odyssey.2026.720p.WEB.x264 👤 44 💾 1.1 GB 🇮🇹",
            "🐧 PenguPlay 1080p • HubCloud • WEB-DL • Hindi • 💾 1.6 GB", "Knaben 1080p The.Odyssey.2026.1080p.BluRay.x265 💾 4.2 GB",
        )
        val streams = all.mapIndexed { i, name -> Stream(name, "https://x/$i", 0, "VIDEO", emptyMap(), false, from = name.substringBefore(' ').let { if (it == "🐧") "PenguPlay" else it }) }
        for (code in listOf("en", "ta", "zh")) for (step in listOf("mine", "all")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("streams-wanted-$code-$step", 0, { _, _ ->
                runBlocking { Lang.use(code) }; waitForIdle()
                val label = Mine(setOf("English"), setOf(2160, 1080), true).label
                onNodeWithText(tr("Your streams: {1}", label)).assertExists(); onNodeWithText(tr("{1} hidden", 5)).assertExists()
                onNodeWithText("68.4 GB").assertExists(); onNodeWithText("22.0 GB").assertDoesNotExist()
                if (step == "all") {
                    onNodeWithText(tr("Your streams: {1}", label)).performClick(); waitForIdle()
                    onNodeWithText(tr("Only your streams")).assertExists(); onNodeWithText("22.0 GB").assertExists()
                }
            }) { st, nav ->
                remember { st.setPrefs { it.copy(streamLangs = listOf("English"), streamQualities = listOf(2160, 1080)) } }
                val actions = remember { streams.map { it.name to {} } }
                val sheet = remember { Sheet(tr("Which stream?"), null, actions, streams = true, held = { null }, stream = { streams.getOrNull(it) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
            runBlocking { Lang.use("en") }
        }
    }
    @Test fun streamBar() {
        val all = listOf(
            "PenguPlay" to "🐧 PenguPlay 4K • 4KHDHub · R2 • MKV • REMUX • HDR10+ • DV • 💾 68.4 GB • 🇬🇧 English",
            "PenguPlay" to "🐧 PenguPlay 4K • 2Peckle • BluRay • HEVC • HDR • 💾 22.0 GB • Hindi",
            "CNCVerse · Main" to "CNCVerse 4K • WEB-DL • HDR10 • DV • Multi • 💾 8.4 GB",
            "CNCVerse · Main" to "CNCVerse 1080p • WEB-DL • x264 • Multi • 💾 2.6 GB",
            "Torrentio" to "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 👤 120 💾 2.1 GB 🇬🇧",
            "Torrentio" to "Torrentio 720p The.Odyssey.2026.720p.WEB.x264 👤 44 💾 1.1 GB 🇮🇹",
            "PenguPlay" to "🐧 PenguPlay 1080p • HubCloud • WEB-DL • Hindi • 💾 1.6 GB",
            "Knaben" to "Knaben 1080p The.Odyssey.2026.1080p.BluRay.x265 💾 4.2 GB",
        )
        val streams = all.mapIndexed { i, (from, name) -> Stream(name, "https://x/$i", 0, if (from == "Torrentio") TORRENT else "VIDEO", emptyMap(), false, from = from) }
        try { for (code in listOf("en", "ta", "zh", "tv")) for (step in listOf("bar", "chosen", "filters")) runComposeUiTest {
            val tv = code == "tv"
            if (!tv) { area = 390.dp to 800.dp; phone = true }
            Ink.use(Prefs(room = if (code == "en" || tv) Room.Ink else Room.Light))
            look("stream-bar-$code-$step", 0, { _, _ ->
                runBlocking { Lang.use(if (tv) "en" else code) }; waitForIdle()
                assertTrue(onAllNodesWithText("Torrentio").fetchSemanticsNodes().isNotEmpty()); onNodeWithContentDescription(tr("Filters")).assertExists()
                if (step == "chosen") {
                    onAllNodesWithText("4K")[0].performClick(); waitForIdle()
                    onNodeWithContentDescription(tr("Filters")).performClick(); waitForIdle()
                    // Each row opened, one at a time, and a choice made in it.
                    for ((row, w) in listOf(tr("Sort") to tr("Biggest first"), tr("Language") to tr("Multi-language"), tr("Picture") to "Dolby Vision")) {
                        onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(row)); onNodeWithText(row).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(w)); onNodeWithText(w).performClick(); waitForIdle()
                    }
                    onNodeWithText(tr("Show streams ({1})", 1)).assertExists().performClick(); waitForIdle()
                    onNodeWithText(tr("Streams shown: {1} of {2}", 1, 8)).assertExists(); onNodeWithText(tr("Clear all")).assertExists()
                    onNodeWithText("8.4 GB").assertExists(); onNodeWithText("68.4 GB").assertDoesNotExist()
                }
                if (step == "filters") { onNodeWithContentDescription(tr("Filters")).performClick(); waitForIdle(); onNodeWithText(tr("Release type")).assertExists(); onNodeWithText(tr("2 to 10 GB")).assertDoesNotExist(); onNodeWithText(tr("Size")).performClick(); waitForIdle(); onNodeWithText(tr("2 to 10 GB")).assertExists(); onNodeWithText(tr("Size")).performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle(); onNodeWithText(tr("Show streams ({1})", 8)).assertExists() }
            }) { _, nav ->
                val actions = remember { streams.map { it.name to {} } }
                val sheet = remember { Sheet(tr("Which stream?"), null, actions, streams = true, held = { null }, stream = { streams.getOrNull(it) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** Streams still being asked for: the blob beside the words, the two found so far beneath, already narrowed. */
    @Test fun streamAsking() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
        val streams = listOf(Stream("PenguPlay 1080p 💾 2.3 GB", "https://x/1", 0, "VIDEO", emptyMap(), false, from = "PenguPlay"), Stream("Torrentio 720p 💾 1.2 GB", "https://x/2", 0, TORRENT, emptyMap(), false, from = "Torrentio"))
        look("stream-asking", 0, { _, _ ->
            onNodeWithText(tr("{1} found, still asking", 2)).assertExists(); onNodeWithContentDescription("Filters").assertExists(); onNodeWithText("Torrentio").assertExists()
            // A quality under the mouse: a soft light over it and no ring (LooksTest.underTheMouse), which was once cut where the row scrolls.
            val q = onAllNodesWithText("1080p")[0]; val b = q.fetchSemanticsNode().boundsInRoot
            // The option, 34dp high: beside its word, and along its top edge where the ring was.
            val by = (b.left + 6 * density.density).toInt() to b.center.y.toInt()
            fun at(x: Int, y: Int) = Color(onRoot().captureToImage().asSkiaBitmap().getColor(x, y))
            val before = at(by.first, by.second)
            q.performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
            val lit = at(by.first, by.second); assertTrue(lit.red > before.red && lit.blue > before.blue, "No light on 1080p under the mouse: $before, $lit")
            val top = at(b.center.x.toInt(), (b.center.y - (17 - 1.5f) * density.density).toInt()); assertTrue(top.green < top.blue + .1f, "A ring round 1080p under the mouse: $top")
        }) { _, nav ->
            val actions = remember { streams.map { it.name to {} } }
            val sheet = remember { Sheet("Which stream?", "Asking for its streams", actions, coming = { true }, streams = true, held = { null }, stream = { streams.getOrNull(it) }) }
            nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
        }
        Ink.use(Prefs())
    }
    /** A phone's tabs in each way, on Dark and on Glass; Adaptive once more after the page went down. */
    /** Glass over a phone's pages (LiquidGlass.kt): Home's buttons, a sheet, a menu of a held poster and the profile's menu, dark and light. */
    @Test fun liquidGlass() { for (light in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; touch = true; val how = if (light) "light" else "dark"
        look("glass-$how-profile", 0, { s, _ ->
            val nav = NavHolder.nav!!
            runBlocking { fill(s) }; s.setPrefs { if (light) it.copy(room = Room.Light, glassy = true) else it.copy(room = Room.Glass) }; waitForIdle()
            onRoot().performTouchInput { swipeUp(bottom * .8f, bottom * .4f) }; waitForIdle(); Thread.sleep(300); waitForIdle(); shot("glass-$how-home")
            runOnIdle { nav.sheet = Sheet("Remove from My list?", "It leaves every collection too", listOf("Keep it" to {}, "Remove" to {})) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle(); shot("glass-$how-sheet")
            runOnIdle { nav.sheet = null; s.notice = null }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            runOnIdle { nav.lifter.now = Lift(t, androidx.compose.ui.geometry.Rect(20f, 300f, 140f, 480f), {}, true, androidx.compose.ui.focus.FocusRequester(), Any()) }; waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle(); shot("glass-$how-lift")
            runOnIdle { nav.lifter.now = null; nav.mediaOpen = true }; waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle(); shot("glass-$how-categories")
            runOnIdle { nav.mediaOpen = false; nav.profileMenu = Unit }; waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle()
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    @Test fun docks() { for (d in Dock.entries) for (glass in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-${d.name}${if (glass) "-glass" else ""}", 0, { s, _ ->
            // Islands: its tour had already (it has a test of its own).
            runBlocking { fill(s); s.platform.write("islands-tour.txt", "1"); s.platform.write("wheel-hint.txt", "1") }; s.setPrefs { it.copy(dock = d, room = if (glass) Room.Glass else Room.Ink) }; waitForIdle()
            // Wheel: turned the other way round, to Settings, the last tab.
            if (d == Dock.Wheel) { onNodeWithTag("wheel").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX - 50.dp.toPx(), centerY)) }; waitForIdle(); Thread.sleep(500); waitForIdle() } else
            // Islands: its tabs opened first, from the middle of the three.
            if (d == Dock.Islands) { onNodeWithTag("islandTabs").performClick(); waitForIdle(); Thread.sleep(400); waitForIdle() }
            // To Settings, the last tab: a long page that goes under the tabs.
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset((if (d == Dock.Expanded) 335 else if (d == Dock.Islands) 324 else 299).dp.toPx(), 725.dp.toPx())) }; waitForIdle()
            onRoot().performTouchInput { swipeUp(bottom * .8f, bottom * .45f) }; waitForIdle()
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /**
     * Islands on a phone's Home: the source, the tabs folded and the profile at the bottom, Home's top empty; the middle pressed opens
     * the tabs (the others pushed out), the page scrolled folds them again. The first time, its tour: the source, the tabs, the profile.
     * In a long language and a short one.
     */
    @Test fun islands() {
        for (code in listOf("en", "ta", "zh")) for (state in listOf("tour-source", "tour-tabs", "tour-profile", "folded", "open", "outside")) {
            if (code != "en" && state !in setOf("folded", "open", "tour-source")) continue
            runComposeUiTest {
                area = 390.dp to 800.dp; phone = true; touch = true
                look("islands-$code-$state", 0, { s, _ ->
                    runBlocking { fill(s); Lang.use(code); if (!state.startsWith("tour")) s.platform.write("islands-tour.txt", "1") }
                    s.setPrefs { it.copy(dock = Dock.Islands, room = Room.Glass) }; waitForIdle()
                    when (state) {
                        "tour-source" -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Your source: tap to change it")).fetchSemanticsNodes().isNotEmpty() }
                        "tour-tabs" -> { waitUntil(timeoutMillis = 12000) { onAllNodesWithText(tr("Your tabs are in here")).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(1200) }
                        "tour-profile" -> waitUntil(timeoutMillis = 16000) { onAllNodesWithText(tr("Tap for your profile")).fetchSemanticsNodes().isNotEmpty() }
                        else -> {
                            // Its name beside the logo a moment, then the logo alone; no tour, had before.
                            Thread.sleep(2500); waitForIdle()
                            assertTrue(onAllNodesWithText(tr("Skip")).fetchSemanticsNodes().isEmpty(), "The tour only once")
                            assertTrue(onAllNodesWithTag("islandSource").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithTag("islandProfile").fetchSemanticsNodes().isNotEmpty(), "Islands' source and profile at the bottom")
                            if (state != "folded") { onNodeWithTag("islandTabs").performClick(); waitForIdle(); Thread.sleep(500); waitForIdle()
                                assertTrue(onAllNodesWithTag("islandTabs").fetchSemanticsNodes().isEmpty(), "The tabs open in the middle") }
                            // A touch on the page, outside the bar: folded again, the source and the profile back.
                            if (state == "outside") { onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(200.dp.toPx(), 400.dp.toPx())) }; waitForIdle(); Thread.sleep(600); waitForIdle()
                                assertTrue(onAllNodesWithTag("islandTabs").fetchSemanticsNodes().isNotEmpty(), "Touched outside, the tabs fold again") }
                        }
                    }
                }) { s, _ -> App(s) }
            }
        }
        runBlocking { Lang.use("en") }; Ink.use(Prefs())
    }
    /**
     * Search at the top of Home (Settings › Appearance › Search on Home): not there at first; turned on, it searches the source in use alone,
     * on a phone with every kind of tabs, on a TV and in a window; Search among the tabs still looks everywhere.
     */
    @Test fun homeSearch() {
        val kinds = listOf(Dock.Classic, Dock.Islands, Dock.Wheel).map { "phone-$it" } + listOf("tv", "window", "spotlight")
        for (kind in kinds) for (code in if (kind == "phone-Classic") listOf("en", "ta", "zh", "ar") else listOf("en")) runComposeUiTest {
            val onPhone = kind.startsWith("phone")
            area = if (onPhone) 360.dp to 760.dp else if (kind == "tv") 960.dp to 540.dp else 1280.dp to 800.dp; phone = onPhone; touch = onPhone
            look("home-search-$kind-$code", 0, { s, n ->
                runBlocking { fill(s); Lang.use(code); s.platform.write("islands-tour.txt", "1"); s.platform.write("wheel-hint.txt", "1") }
                s.setPrefs { it.copy(dock = Dock.entries.firstOrNull { d -> kind.endsWith("-$d") } ?: it.dock, homeStyle = if (kind == "spotlight") HomeStyle.Spotlight else HomeStyle.Standard) }
                Thread.sleep(1500); waitForIdle()
                assertTrue(onAllNodesWithTag("homeSearch").fetchSemanticsNodes().isEmpty(), "$kind: there before it was asked for")
                s.setPrefs { it.copy(orders = it.orders.copy(homeSearch = true)) }; waitForIdle(); Thread.sleep(500); waitForIdle()
                val at = onNodeWithTag("homeSearch").fetchSemanticsNode().boundsInRoot
                assertTrue(at.left >= 0f && at.right <= area.first.value * density.density && at.top >= 0f, "$kind: off the screen: $at")
            }) { s, _ -> App(s) }
        }
        runBlocking { Lang.use("en") }; Ink.use(Prefs())
    }
    /** Streamlah TV's Home ([TvHome]): the still top describing the card in focus, the category pill, rows under it; Right moves the top along. */
    @Test fun tvHome() = runComposeUiTest {
        area = 960.dp to 540.dp
        try {
            Lite.on = true
            look("tv-home", 0, { s, _ ->
                (s.platform as Fake).homeRows = true
                runBlocking { fill(s) }; runOnIdle { s.showHome() }; waitUntil(timeoutMillis = 15_000) { s.rows.isNotEmpty() }; Thread.sleep(1500); waitForIdle()
                val first = s.rows.first().items.first()
                waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; waitForIdle()
                assertTrue(onAllNodesWithText(first.name).fetchSemanticsNodes().size >= 2, "the top doesn't name the first card")
                shot("tv-home-start")
                assertTrue(onAllNodesWithText(Media.Manga.label).fetchSemanticsNodes().isEmpty(), "Manga offered on Streamlah TV")
                repeat(2) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; waitForIdle() }
                Thread.sleep(800); waitForIdle()
                val third = s.rows.first().items[2]
                assertTrue(onAllNodesWithText(third.name).fetchSemanticsNodes().size >= 2, "the top didn't follow the focus")
                // Shorts: Keep watching's cards stand as the shows' posters (upright videos), not wide.
                val films = s.current?.id
                val shorts = s.homeSources.first { it.id != films }; s.setPrefs { it.showIn(shorts, Media.Shorts, true) }
                s.useMedia(Media.Shorts); Thread.sleep(500); waitForIdle(); runOnIdle { s.showHome() }
                waitUntil(timeoutMillis = 15_000) { s.current?.id != films && s.rowsOf == s.current?.id && s.rows.isNotEmpty() && !s.homeLoading }; waitForIdle()
                runOnIdle { val t = s.rows.first().items.first(); val e = Episode("1", null, 1, t.url + "/1", null, null, null); s.opened(t, e); s.watched(t, e, 30_000, 120_000); assertEquals(Media.Shorts, s.mediaOf(t), "not a short: ${t.source}") }
                Thread.sleep(1500); waitForIdle()
                assertTrue(s.watchingIn(Media.Shorts, false).isNotEmpty(), "not in Shorts' Keep watching: ${s.saved.history.map { it.title.name to s.mediaOf(it) }}, ${s.keepWatching().size}")
                waitUntil(timeoutMillis = 8000) { onAllNodesWithText(keepWord(Media.Shorts)).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(800); waitForIdle()
                waitUntil(timeoutMillis = 8000) { onAllNodesWithTag("tvWatch").fetchSemanticsNodes().isNotEmpty() }
                shot("tv-home-shorts")
                val card = onAllNodesWithTag("tvWatch").onFirst().fetchSemanticsNode().size
                assertTrue(card.height > card.width, "Shorts' Keep watching card isn't upright: $card")
                // Its menu closed with Back: the remote is on the card again.
                onAllNodesWithTag("tvWatch").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Menu) }; Thread.sleep(700); waitForIdle()
                assertNotNull(NavHolder.nav!!.sheet, "no menu for Keep watching's card"); runOnIdle { (s.platform as Fake).backs.last()() }; Thread.sleep(900); waitForIdle()
                assertNull(NavHolder.nav!!.sheet); onNode(isFocused() and hasTestTag("tvWatch")).assertExists()
            }) { s, _ -> App(s) }
        } finally { Lite.on = false }
    }
    /** Streamlah TV's Home as Settings has it (testers of 1.5.0): Live TV's row, search and a private space's lock in its top line, the categories away, bigger posters, no banner, a poster's menu by holding OK or by the remote's Menu key. */
    @Test fun tvHomeAsSet() = runComposeUiTest {
        area = 960.dp to 540.dp
        try {
            Lite.on = true
            look("tv-home-set", 0, { s, _ ->
                (s.platform as Fake).homeRows = true
                runBlocking { fill(s); s.live.add("https://tv/list.m3u"); s.live.load() }
                s.setPrefs { it.copy(categories = true, tvClock = true) }; s.useMedia(Media.Films); runOnIdle { s.showHome() }
                waitUntil(timeoutMillis = 15_000) { s.rows.isNotEmpty() && s.live.channels.isNotEmpty() }; Thread.sleep(1500); waitForIdle()
                fun n(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes()
                fun pill() = onAllNodes(hasText(Media.Shorts.label) and hasClickAction()).fetchSemanticsNodes().size
                waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Bloomberg TV+").fetchSemanticsNodes().isNotEmpty() }; shot("tv-home-set-live")
                waitUntil("the first channel in focus", 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.let { it.left < 260 * density.density && it.top > 200 * density.density } == true }
                waitUntil(timeoutMillis = 3000) { onAllNodesWithText("CNN Headlines").fetchSemanticsNodes().size == 2 }; shot("tv-home-set-channel")
                // The categories aren't there until asked for.
                assertEquals(0, pill()); assertEquals(0, n("homeSearch").size)
                runOnIdle { s.setPrefs { it.copy(orders = it.orders.copy(homeKinds = true)) } }; Thread.sleep(500); waitForIdle(); assertEquals(1, pill())
                // Live TV hidden in Home rows: its row goes.
                runOnIdle { s.setPrefs { it.copy(homeOff = it.homeOff + HomePart.Live, orders = it.orders.copy(homeSearch = true, homeKinds = false)) } }; Thread.sleep(500); waitForIdle()
                assertTrue(onAllNodesWithText("Bloomberg TV+").fetchSemanticsNodes().isEmpty()); assertEquals(0, pill()); assertEquals(1, n("homeSearch").size)
                // Held: what can be done with it, not its page; and by the Menu key.
                val nav = NavHolder.nav!!
                onAllNodesWithTag("tvPoster").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                onAllNodes(isFocused()).onFirst().performKeyInput { keyDown(androidx.compose.ui.input.key.Key.DirectionCenter); advanceEventTime(1200); keyUp(androidx.compose.ui.input.key.Key.DirectionCenter) }
                Thread.sleep(900); waitForIdle(); shot("tv-home-set-held")
                assertTrue(nav.stack.isEmpty(), "holding a poster opened its page"); val lifted = onAllNodes(isRoot() or hasClickAction()).fetchSemanticsNodes().size
                runOnIdle { (s.platform as Fake).backs.last()() }; Thread.sleep(900); waitForIdle()
                assertTrue(onAllNodes(isRoot() or hasClickAction()).fetchSemanticsNodes().size != lifted, "the menu didn't go")
                onAllNodesWithTag("tvPoster").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Menu) }; Thread.sleep(900); waitForIdle(); shot("tv-home-set-menukey")
                assertTrue(nav.stack.isEmpty()); assertEquals(lifted, onAllNodes(isRoot() or hasClickAction()).fetchSemanticsNodes().size, "the Menu key didn't open the same")
                runOnIdle { (s.platform as Fake).backs.last()() }; Thread.sleep(900); waitForIdle()
                // Again, as the first press was let go over its menu.
                onAllNodesWithTag("tvPoster").onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
                onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Menu) }; Thread.sleep(900); waitForIdle()
                assertEquals(lifted, onAllNodes(isRoot() or hasClickAction()).fetchSemanticsNodes().size, "the Menu key worked only once")
                runOnIdle { (s.platform as Fake).backs.last()() }; Thread.sleep(900); waitForIdle()
                // Bigger posters; the top gives way.
                val was = n("tvPoster").first().size.width; val top = n("tvTop").single().size.height
                runOnIdle { s.setPrefs { it.withPosterSize(s.platform, 160) } }; Thread.sleep(500); waitForIdle(); shot("tv-home-set-160")
                assertTrue(n("tvPoster").first().size.width > was * 1.5f); assertTrue(n("tvTop").firstOrNull()?.let { it.size.height < top } ?: true)
                runOnIdle { s.setPrefs { it.withPosterSize(s.platform, 100).copy(banner = false) } }; Thread.sleep(500); waitForIdle(); assertEquals(0, n("tvTop").size); shot("tv-home-set-nobanner")
                // A private space: locked from the top line.
                runOnIdle { s.setPrefs { it.copy(banner = true) } }; runBlocking { assertTrue(s.openSpace("hunter22", again = true)); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join() }; runOnIdle { s.showHome() }; Thread.sleep(2500); waitForIdle(); shot("tv-home-set-space")
                val shut = onAllNodes(hasContentDescription(tr("Lock the private space"))).fetchSemanticsNodes(); if (shut.isNotEmpty()) onAllNodes(hasContentDescription(tr("Lock the private space"))).onFirst().performClick() else runOnIdle { leaveSpace(s, nav) }
                waitUntil(timeoutMillis = 8000) { s.space == null }
                assertTrue(shut.isNotEmpty(), "no lock in the top line")
            }) { s, _ -> App(s) }
        } finally { Lite.on = false }
    }
    /** Home rows on Streamlah TV lists what its Home has; put in another order, the ones it hasn't keep their places. */
    @Test fun liteRowsOrder() {
        val all = Prefs().homeLines("s", listOf("A", "B")); val some = all.filter(::onLiteHome)
        assertEquals(listOf(HomeLine.Part(HomePart.Live), HomeLine.Part(HomePart.Watching), HomeLine.Of("A"), HomeLine.Of("B")).map { it.key }, some.map { it.key })
        val now = all.withOrder(some.reversed()); assertEquals(some.reversed(), now.filter(::onLiteHome))
        assertEquals(all.map { onLiteHome(it) }, now.map { onLiteHome(it) }); assertEquals(all.filterNot(::onLiteHome), now.filterNot(::onLiteHome))
        assertEquals(all, all.withOrder(some))
    }
    /** Times of day to 24 hours or with AM and PM: midnight, noon and an ordinary one. */
    @Test fun clockWays() {
        try {
            assertEquals(listOf("0:05", "12:00", "21:05"), listOf(5L, 720, 1265).map { dayTime(it) })
            ClockHours.twelve = true; assertEquals(listOf("12:05 AM", "12:00 PM", "9:05 PM"), listOf(5L, 720, 1265).map { dayTime(it) })
            assertTrue(ClockWay.Device.twelve(true)); assertFalse(ClockWay.Device.twelve(false)); assertTrue(ClockWay.Twelve.twelve(false)); assertFalse(ClockWay.Day.twelve(true))
        } finally { ClockHours.twelve = false }
    }
    /** Streamlah TV's Search without its keys ("Keys on the Search page" off): the box alone, the categories still there. */
    @Test fun tvSearchNoKeys() = runComposeUiTest {
        area = 960.dp to 540.dp
        try {
            Lite.on = true
            look("tv-search-nokeys", 0, { s, _ ->
                runBlocking { fill(s) }; s.setPrefs { it.copy(categories = true, orders = it.orders.copy(tvKeys = false)) }; Thread.sleep(800); waitForIdle()
                runOnIdle { NavHolder.nav!!.tab = Tab.Search }; Thread.sleep(1000); waitForIdle()
                assertTrue(onAllNodesWithTag("tvKey").fetchSemanticsNodes().isEmpty()); assertTrue(onAllNodes(hasText(Media.Anime.label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
            }) { s, _ -> App(s) }
        } finally { Lite.on = false }
    }
    /** The player's picture in its settings stays in sight above the lines as they go by, on a phone, a TV and a computer; not on a phone on its side. */
    @Test fun playerPreviewStays() {
        for ((name, size) in listOf("phone" to (390.dp to 844.dp), "side" to (844.dp to 390.dp), "tv" to (960.dp to 540.dp))) runComposeUiTest {
            area = size; phone = name != "tv"; if (name != "tv") touch = true
            look("player-preview-stays-$name", 0, { s, n ->
                runBlocking { fill(s) }; Thread.sleep(800); waitForIdle(); shot("player-preview-stays-$name-top")
                onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(12); Thread.sleep(500); waitForIdle()
            }) { _, nav -> SettingPage(Part.Player, nav) }
        }
    }
    /** Streamlah TV's top line: the clock beside the category pill, on none of it, in long words too; with one Home for everything, no pill on Home, in Library or Search. */
    @Test fun tvHomeTopLine() {
        for (code in listOf("en", "ta")) runComposeUiTest {
            area = 960.dp to 540.dp
            try {
                Lite.on = true
                look("tv-home-top-$code", 0, { s, _ ->
                    runBlocking { Lang.use(code) }
                    (s.platform as Fake).homeRows = true
                    runBlocking { fill(s) }; s.setPrefs { it.copy(tvClock = true, categories = true, orders = it.orders.copy(homeKinds = true)) }; s.useMedia(Media.Films); runOnIdle { s.showHome() }
                    waitUntil(timeoutMillis = 15_000) { s.rows.isNotEmpty() }; Thread.sleep(1200); waitForIdle()
                    val time = Regex("\\d{1,2}:\\d{2}")
                    val clock = SemanticsMatcher("the clock") { n -> (if (androidx.compose.ui.semantics.SemanticsProperties.Text in n.config) n.config[androidx.compose.ui.semantics.SemanticsProperties.Text] else null)?.any { time.matches(it.text) } == true }
                    fun pill(m: Media) = onAllNodes(hasText(m.label) and hasClickAction()).fetchSemanticsNodes()
                    shot("tv-home-top-$code-on")
                    val at = onAllNodes(clock).fetchSemanticsNodes().single().boundsInRoot
                    assertTrue(at.width > 0f && at.right <= 960f * density.density, "the clock is off the screen: $at")
                    for (m in s.prefs.mediaShown()) { val b = pill(m).single().boundsInRoot; assertTrue(b.width > 30f && b.right <= at.left, "${m.label} under the clock: $b, $at") }
                    // One Home for everything: nothing to choose.
                    runOnIdle { s.setPrefs { it.copy(categories = false) } }; Thread.sleep(800); waitForIdle()
                    val n = NavHolder.nav!!
                    for (tab in listOf(Tab.Home, Tab.Library, Tab.Search)) {
                        runOnIdle { n.tab = tab }; Thread.sleep(600); waitForIdle()
                        assertTrue(pill(Media.Shorts).isEmpty(), "the categories offered on $tab with one Home")
                    }
                    runOnIdle { n.tab = Tab.Home }; Thread.sleep(600); waitForIdle()
                    onAllNodes(clock).fetchSemanticsNodes().single()
                }) { s, _ -> App(s) }
            } finally { Lite.on = false; runBlocking { Lang.use("en") } }
        }
    }
    /** A frame or moving picture just got is told of over the page on a phone, never on a TV; the TV leaves it untold, for the phone to tell. */
    @Test fun frameCardNotOnTv() {
        for (tv in listOf(true, false)) runComposeUiTest {
            mainClock.autoAdvance = false
            if (tv) area = 960.dp to 540.dp else { area = 390.dp to 844.dp; phone = true }
            look("frame-card-${if (tv) "tv" else "phone"}", 0, { s, _ ->
                assertEquals(tv, s.platform.isTv)
                runBlocking { fill(s) }; framed(s); repeat(10) { Thread.sleep(50); mainClock.advanceTimeBy(100); waitForIdle() }
                assertEquals(listOf("gold"), s.frames.untold.map { it.id })
                assertEquals(if (tv) 0 else 1, onAllNodesWithText(tr("You're now wearing it.")).fetchSemanticsNodes().size)
            }) { s, _ -> App(s) }
        }
    }
    /** Streamlah TV's Search: the remote's own keys on the left type into the box, and it searches as typing rests; Delete takes a letter away. */
    @Test fun tvSearch() = runComposeUiTest {
        area = 960.dp to 540.dp
        var fm: androidx.compose.ui.focus.FocusManager? = null
        try {
            Lite.on = true
            look("tv-search", 0, { s, _ ->
                runBlocking { fill(s) }; Thread.sleep(800); waitForIdle()
                val n = NavHolder.nav!!
                runOnIdle { n.query.edit { replace(0, length, "") }; n.tab = Tab.Search }; Thread.sleep(800); waitForIdle()
                waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused() and hasContentDescription("a")).fetchSemanticsNodes().isNotEmpty() }
                assertTrue(onAllNodesWithText("a").fetchSemanticsNodes().isEmpty(), "a key's letter is read as words to translate")
                fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; waitForIdle() }
                // a → s (three down) → t; t → n (up) → r (four along).
                repeat(3) { press(androidx.compose.ui.input.key.Key.DirectionDown) }; press(androidx.compose.ui.input.key.Key.DirectionRight)
                onNode(isFocused() and hasContentDescription("t")).assertExists(); press(androidx.compose.ui.input.key.Key.DirectionCenter)
                press(androidx.compose.ui.input.key.Key.DirectionUp); repeat(4) { press(androidx.compose.ui.input.key.Key.DirectionRight) }
                onNode(isFocused() and hasContentDescription("r")).assertExists(); press(androidx.compose.ui.input.key.Key.DirectionCenter)
                assertEquals("tr", n.query.text.toString())
                waitUntil(timeoutMillis = 8000) { s.titles.run?.query == "tr" }; Thread.sleep(800); waitForIdle()
                shot("tv-search-typed")
                // Past the keys' edge into what is found, and back: the remote lands where it was on each side, not on what is nearest.
                fun focused() = onAllNodes(isFocused()).fetchSemanticsNodes().first()
                // (Past an edge a key lets the press go: Compose's own search, which a test's key presses don't run, takes it there.)
                fun move(d: androidx.compose.ui.focus.FocusDirection) { press(if (d == androidx.compose.ui.focus.FocusDirection.Right) androidx.compose.ui.input.key.Key.DirectionRight else androidx.compose.ui.input.key.Key.DirectionLeft); runOnIdle { fm!!.moveFocus(d) }; waitForIdle() }
                move(androidx.compose.ui.focus.FocusDirection.Right)
                val found = focused(); assertTrue(!found.config.contains(androidx.compose.ui.semantics.SemanticsProperties.TestTag) || found.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] != "tvKey", "Right stayed on the keys")
                // Along what is found, then back: the keys give back r, and the next Right comes back to the same place.
                runOnIdle { fm!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Right) }; waitForIdle()
                move(androidx.compose.ui.focus.FocusDirection.Left); val along = focused()
                assertTrue(along.boundsInRoot.left > 420f, "Left left what is found too soon")
                move(androidx.compose.ui.focus.FocusDirection.Left)
                onNode(isFocused() and hasContentDescription("r")).assertExists()
                move(androidx.compose.ui.focus.FocusDirection.Right)
                assertEquals(along.id, focused().id, "Right from the keys went somewhere new")
                runOnIdle { fm!!.moveFocus(androidx.compose.ui.focus.FocusDirection.Left) }; waitForIdle()
                onNode(hasContentDescription(tr("Space bar"))).assertExists()
                onNode(hasContentDescription(tr("Delete"))).performClick(); waitForIdle()
                assertEquals("t", n.query.text.toString())
                onNode(hasContentDescription(tr("Clear"))).performClick(); waitForIdle()
                assertEquals("", n.query.text.toString())
            }) { s, _ -> fm = androidx.compose.ui.platform.LocalFocusManager.current; App(s) }
        } finally { Lite.on = false }
    }
    /** Streamlah TV's Library has the category at its top, as Home; its Settings neither lists nor finds the readers' pages or the Browser's. */
    @Test fun tvLibraryAndSettings() = runComposeUiTest {
        area = 960.dp to 540.dp
        try {
            Lite.on = true
            look("tv-library", 0, { s, _ ->
                runBlocking { fill(s) }; s.useMedia(Media.Films); Thread.sleep(800); waitForIdle()
                val n = NavHolder.nav!!
                runOnIdle { n.tab = Tab.Library }; Thread.sleep(800); waitForIdle()
                shot("tv-library")
                val kinds = s.prefs.mediaShown()
                assertTrue(kinds.size > 1 && Media.Manga !in kinds, "kinds: $kinds")
                onNode(hasText(Media.Anime.label) and hasClickAction()).performClick(); waitForIdle(); Thread.sleep(300); waitForIdle()
                assertEquals(Media.Anime, s.prefs.mediaNow, "the pill didn't change the kind")
                runOnIdle { n.tab = Tab.Settings }; Thread.sleep(800); waitForIdle()
                for (gone in listOf("Manga reader", "Novel reader", "Browser")) assertTrue(onAllNodesWithText(tr(gone)).fetchSemanticsNodes().isEmpty(), "$gone listed")
                onNodeWithText(tr("Search settings")).assertExists()
                runOnIdle { n.settingsFind.edit { replace(0, length, "reader") } }; Thread.sleep(400); waitForIdle()
                assertTrue(onAllNodesWithText(tr("Manga reader")).fetchSemanticsNodes().isEmpty() && onAllNodesWithText(tr("Novel reader")).fetchSemanticsNodes().isEmpty(), "found by search")
                runOnIdle { n.settingsFind.edit { replace(0, length, "") } }
            }) { s, _ -> App(s) }
        } finally { Lite.on = false }
    }
    /** Pressed, Home's own Search opens Search at the source in use; from the tabs it looks everywhere again. */
    @Test fun homeSearchPressed() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; touch = true
        look("home-search-pressed", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(orders = it.orders.copy(homeSearch = true)) }; Thread.sleep(1500); waitForIdle()
            val n = NavHolder.nav!!
            onNodeWithTag("homeSearch").performClick(); waitForIdle(); Thread.sleep(600); waitForIdle()
            assertEquals(Tab.Search, n.tab); assertTrue(n.searchHere && n.searchOne == null && !n.searchExplore, "not the source in use alone")
            assertTrue(onAllNodesWithText(s.current!!.name, substring = true).fetchSemanticsNodes().isNotEmpty(), "Search doesn't say which source")
            runOnIdle { n.tab = Tab.Home; n.openSearch(s) }; assertFalse(n.searchHere, "the tabs' Search looks everywhere")
        }) { s, _ -> App(s) }
    }
    /**
     * The Wheel on a phone (design board wheel-bar-plan): the tabs on a wheel between two buttons of each tab's own. Turned by a finger
     * sideways, or a neighbour tapped, the next tab opens and its buttons come; held, all the tabs; the first time, its hint. On Home the
     * source and the profile (no top bar), on Explore the category and Filters (not at its top), on Search Where and Filters (not its chips),
     * on Library Select and More, on Settings the profile and About. In a long language and a short one.
     */
    @Test fun wheel() {
        for (code in listOf("en", "ta", "zh")) for (state in listOf("home", "turned", "search", "library", "settings", "open", "hint", "back", "shorts", "middle")) {
            if (code != "en" && state !in setOf("home", "search", "settings", "open")) continue
            runComposeUiTest {
                area = 390.dp to 800.dp; phone = true; touch = true
                look("wheel-$code-$state", 0, { s, _ ->
                    runBlocking { fill(s); Lang.use(code); if (state != "hint") s.platform.write("wheel-hint.txt", "1") }
                    s.setPrefs { it.copy(dock = Dock.Wheel, room = Room.Glass) }; waitForIdle()
                    fun said() = onNodeWithTag("wheel").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
                    fun side(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.config?.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.joinToString()
                    fun settle() { waitForIdle(); Thread.sleep(600); waitForIdle() }
                    // A neighbour tapped, one after another, until the tab named is in the middle.
                    fun turnTo(t: Tab) { repeat(9) { if (said().endsWith(t.label)) return; onNodeWithTag("wheel").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX + 50.dp.toPx(), centerY)) }; settle() }; fail("Never came to ${t.label}: ${said()}") }
                    if (state != "hint") { Thread.sleep(2500); settle() }
                    when (state) {
                        "home" -> {
                            assertTrue(onAllNodesWithTag("islandSource").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithTag("islandProfile").fetchSemanticsNodes().isNotEmpty(), "Home's source and profile beside the wheel")
                            assertTrue(onAllNodesWithText(tr("Swipe for your tabs")).fetchSemanticsNodes().isEmpty(), "The hint only once")
                        }
                        // On Shorts, Swipe is a stop after Home: turned, the wheel passes over it either way (it caught the wheel, the owner found).
                        "shorts" -> {
                            s.useMedia(Media.Shorts); settle()
                            onNodeWithTag("wheel").performTouchInput { swipeLeft(centerX + 30.dp.toPx(), centerX - 10.dp.toPx(), 400) }; settle()
                            assertTrue(said().endsWith(Tab.Explore.label), "Past Swipe to Explore: ${said()}")
                            onNodeWithTag("wheel").performTouchInput { swipeRight(centerX - 30.dp.toPx(), centerX + 10.dp.toPx(), 400) }; settle()
                            assertTrue(said().endsWith(tabLabel0(s, Tab.Home)), "Back past Swipe to Home: ${said()}")
                        }
                        // The middle tapped on another tab isn't Home's button: no categories open over Explore.
                        "middle" -> {
                            onNodeWithTag("wheel").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX + 50.dp.toPx(), centerY)) }; settle()
                            assertTrue(said().endsWith(Tab.Explore.label), said())
                            onNodeWithTag("wheel").performTouchInput { click(center) }; settle()
                            assertTrue(said().endsWith(Tab.Explore.label), "Still on Explore: ${said()}")
                            assertTrue(onAllNodesWithText(tr("Categories")).fetchSemanticsNodes().isEmpty(), "No categories over Explore")
                        }
                        "turned" -> {
                            // A finger pulling the wheel to the left: the next tab, and its buttons.
                            onNodeWithTag("wheel").performTouchInput { swipeLeft(centerX + 30.dp.toPx(), centerX - 10.dp.toPx(), 400) }; settle()
                            assertTrue(said().endsWith(Tab.Explore.label), said())
                            assertEquals(tr("Filters"), side("wheelRight"))
                            assertTrue(onAllNodesWithTag("islandSource").fetchSemanticsNodes().isEmpty(), "Home's source gone with Home")
                        }
                        "search" -> { turnTo(Tab.Search); assertEquals(tr("Search where"), side("wheelLeft")); assertEquals(tr("Filters"), side("wheelRight"))
                            assertTrue(onAllNodesWithText(tr("Everywhere")).fetchSemanticsNodes().isEmpty(), "Where isn't a chip too") }
                        "library" -> { turnTo(Tab.Library); assertEquals(tr("More options"), side("wheelRight")) }
                        "settings" -> { turnTo(Tab.Settings); assertEquals(tr("About"), side("wheelRight")); assertEquals(tr("Profile"), side("wheelLeft")) }
                        "open" -> {
                            onNodeWithTag("wheel").performTouchInput { longClick(center) }; settle()
                            assertTrue(onAllNodesWithTag("wheel").fetchSemanticsNodes().isEmpty(), "Held, all the tabs instead of the wheel")
                        }
                        "hint" -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Swipe for your tabs")).fetchSemanticsNodes().isNotEmpty() }
                        // The other way round from Home: the last tab, Settings.
                        "back" -> { onNodeWithTag("wheel").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX - 50.dp.toPx(), centerY)) }; settle(); assertTrue(said().endsWith(Tab.Settings.label), said()) }
                    }
                }) { s, _ -> App(s) }
            }
        }
        runBlocking { Lang.use("en") }; Ink.use(Prefs())
    }
    /** A tab's name as the wheel says it: Home's is the category in use (as [tabLabel]). */
    private fun tabLabel0(s: Store, t: Tab) = if (t == Tab.Home && s.prefs.categories) s.prefs.mediaNow.shortLabel else t.label
    /** A phone on its side: its tabs in a bar at the bottom, in the middle, one button while the page is scrolled down, whole again as it comes back or is touched; the profile's picture at the top's far end. A tablet keeps its rail. */
    @Test fun sidewaysTabs() { for (kind in listOf("Classic-en", "Adaptive-ta", "Wheel-ar", "tablet-en")) runComposeUiTest(testTimeout = kotlin.time.Duration.parse("5m")) {
        val tablet = kind.startsWith("tablet"); val code = kind.substringAfter('-')
        area = if (tablet) 1180.dp to 820.dp else 852.dp to 393.dp; phone = true; touch = true
        look("sideways-tabs-$kind", 0, { s, _ ->
            (s.platform as Fake).homeRows = true
            runBlocking { fill(s); Lang.use(code); s.platform.write("wheel-hint.txt", "1") }
            s.setPrefs { it.copy(dock = Dock.entries.firstOrNull { d -> kind.startsWith(d.name) } ?: Dock.Classic, language = code) }
            mainClock.autoAdvance = false; runOnIdle { s.showHome() }
            val n = shownNav!!
            fun rest() { repeat(14) { mainClock.advanceTimeBy(100); Thread.sleep(25) } }
            rest(); rest()
            if (tablet) { onNodeWithTag("tabs").assertDoesNotExist(); return@look }
            fun bar() = onNodeWithTag("tabs").fetchSemanticsNode().boundsInRoot
            val dp = density.density; val w = 852 * dp; val h = 393 * dp
            val whole = bar(); assertTrue(whole.width > 200 * dp, "$kind: ${whole.width}"); assertEquals(w / 2, whole.center.x, 2f, kind)
            assertTrue(whole.top > h * .75f && whole.bottom <= h, "$kind: $whole")
            shot("sideways-tabs-$kind-top")
            fun swipe(by: Float) { onAllNodes(isRoot())[0].performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .6f, if (by < 0) height * .72f else height * .2f)); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, by * dp / 8)) }; up() }; rest() }
            swipe(-170f); val small = bar(); assertTrue(small.width < 70 * dp, "$kind small: ${small.width}"); assertEquals(w / 2, small.center.x, 2f, kind)
            shot("sideways-tabs-$kind-small")
            // Touched, it opens and goes nowhere.
            onAllNodes(isRoot())[0].performTouchInput { click(small.center) }; rest()
            assertEquals(Tab.Home, n.tab); assertTrue(!n.mediaOpen); assertEquals(whole.width, bar().width, 2f, "$kind touched")
            swipe(-120f); assertTrue(bar().width < 70 * dp, "$kind small again"); swipe(60f); assertEquals(whole.width, bar().width, 2f, "$kind back up")
            // The categories come up from the bar, inside the window.
            runOnIdle { n.mediaOpen = true }; rest()
            onNodeWithText(Media.Novels.label).fetchSemanticsNode().boundsInRoot.let { assertTrue(it.top >= 0f && it.bottom <= h, "$kind categories: $it") }; shot("sideways-tabs-$kind-media"); runOnIdle { n.mediaOpen = false }; rest()
            runOnIdle { n.profileMenu = Unit }; rest()
            onNodeWithText(tr("Manage profiles")).fetchSemanticsNode().boundsInRoot.let { assertTrue(it.bottom <= h && if (code == "ar") it.right < w / 2 else it.left > w / 2, "$kind profiles: $it") }; shot("sideways-tabs-$kind-profile"); runOnIdle { n.profileMenu = null }; rest()
            runOnIdle { n.tab = Tab.Settings }; rest(); assertEquals(Tab.Settings, n.tab); shot("sideways-tabs-$kind-settings"); assertEquals(w / 2, bar().center.x, 2f, "$kind settings")
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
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
        look("profile-${if (new) "new" else "edit"}-$code", 0, { s, _ -> family(s); runBlocking { Lang.use(code) }; repeat(12) { Thread.sleep(60); waitForIdle() }; onRoot().performMouseInput { moveTo(center); scroll(12f) }; repeat(4) { Thread.sleep(60); waitForIdle() } }) { s, nav -> CompositionLocalProvider(LocalWide provides false) { if (new) EditProfile(null, nav) else if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** A profile with a GIF of its own: among the others, and where it is chosen, in a long language and a short one. */
    @Test fun profilePhoto() { for (code in listOf("en", "ta", "zh")) for (page in 0..1) runComposeUiTest {
        area = 390.dp to 760.dp; phone = true
        look("profile-photo-$code-$page", 0, { s, _ ->
            family(s); val ann = s.profiles.first { it.name == "Ann" }; val (r, c) = s.lookOf(ann)
            runBlocking { Lang.use(code); s.saveProfile(ann, ann.name, ann.avatar, r, c, null, true, false, null, s.keepPhoto(choosePhoto(gif(picture(300, 200, java.awt.Color.ORANGE), picture(300, 200, java.awt.Color.MAGENTA)))!!)) }
            repeat(12) { Thread.sleep(60); waitForIdle() }
            if (page == 1) { onRoot().performMouseInput { moveTo(center); scroll(80f) }; repeat(6) { Thread.sleep(60); waitForIdle() } }
        }) { s, nav -> s.profiles.firstOrNull { it.photo != null }?.let { if (page == 0) ProfilesScreen(nav) else EditProfile(it.id, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** A wide window's tabs in their column, on Dark, Glass and Light, with the mouse over one that isn't open. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    /** The name of the one under the mouse beside the column, in a long language and one from the right. */
    @Test fun rail() { for ((room, code) in listOf(Room.Ink to "en", Room.Glass to "en", Room.Light to "en", Room.Ink to "ta", Room.Ink to "ar")) runComposeUiTest {
        area = 1100.dp to 640.dp
        look("rail-${room.name}-$code", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(room = room, language = code) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            // Down the rail until Explore's tab is under the mouse (where it lies depends on how many tabs there are).
            for (y in 200..460 step 8) {
                onAllNodes(isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(if (code == "ar") width - 38.dp.toPx() else 38.dp.toPx(), y.dp.toPx())) }; repeat(4) { Thread.sleep(40); waitForIdle() }
                if (onAllNodesWithText(Tab.Explore.label).fetchSemanticsNodes().isNotEmpty()) break
            }
            onNodeWithText(Tab.Explore.label).assertExists()
            // The name is a window of its own: drawn onto the page where it lies, then the mouse goes so the page is one again.
            System.getenv("LOOKS")?.let { dir ->
                val roots = onAllNodes(isRoot()).fetchSemanticsNodes(); val all = onAllNodes(isRoot())
                val page = all[0].captureToImage().asSkiaBitmap(); val tip = all[1].captureToImage().asSkiaBitmap(); val at = roots[1].boundsInRoot
                val out = java.awt.image.BufferedImage(page.width, page.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                fun java.awt.image.BufferedImage.put(b: org.jetbrains.skia.Bitmap, dx: Int, dy: Int) { val g = createGraphics(); g.drawImage(javax.imageio.ImageIO.read(org.jetbrains.skia.Image.makeFromBitmap(b).encodeToData()!!.bytes.inputStream()), dx, dy, null); g.dispose() }
                out.put(page, 0, 0); out.put(tip, at.left.toInt(), at.top.toInt())
                File(dir).mkdirs(); javax.imageio.ImageIO.write(out, "png", File(dir, "rail-${room.name}-$code-name.png"))
            }
            onAllNodes(isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(500.dp.toPx(), 600.dp.toPx())) }; repeat(6) { Thread.sleep(60); waitForIdle() }
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** The categories over Home: on a phone above its tabs, in a long language too, and beside the rail in a window; Home's button says the one in use. */
    @Test fun mediaSwitcher() { for ((small, code) in listOf(true to "en", true to "ta", false to "en")) runComposeUiTest {
        area = if (small) 390.dp to 800.dp else 1100.dp to 640.dp; phone = small
        look("media-${if (small) "phone" else "wide"}-$code", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle()
            if (small) onNodeWithText(Media.Films.shortLabel).assertExists()
            shownNav!!.mediaOpen = true; repeat(12) { Thread.sleep(80); waitForIdle() }
            onNodeWithText(Media.Anime.label).assertExists(); onNodeWithText(Media.Novels.label).assertExists()
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** A narrow phone (360 wide): the six categories in one row in English; in two rows of three in Tamil and German, where their names wouldn't fit side by side. */
    @Test fun mediaSwitcherNarrow() { for ((code, two) in listOf("en" to false, "ta" to true, "de" to true)) runComposeUiTest {
        area = 360.dp to 740.dp; phone = true
        look("media-360-$code", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle()
            shownNav!!.mediaOpen = true; repeat(12) { Thread.sleep(80); waitForIdle() }
            fun top(m: Media) = onNodeWithText(m.shortLabel).fetchSemanticsNode().boundsInRoot.top
            assertEquals(two, top(Media.Manga) > top(Media.Shorts) + 20, code); assertEquals(top(Media.Shorts), top(Media.Anime), absoluteTolerance = 1f)
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** Seven categories, Audiobooks among them once a source is in it: a phone, a narrow one in English and Tamil, and a window. */
    @Test fun mediaSwitcherBooks() { val was = Books.here; Books.here = { true }; try { for ((size, code) in listOf((390.dp to 800.dp) to "en", (360.dp to 740.dp) to "en", (360.dp to 740.dp) to "ta", (1100.dp to 640.dp) to "en")) runComposeUiTest {
        area = size; phone = size.first < 600.dp
        look("media-books-${size.first.value.toInt()}-$code", 0, { s, _ ->
            // As a store says once a source is in Audiobooks (each store says it as it starts).
            Books.here = { true }
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle()
            shownNav!!.mediaOpen = true; repeat(12) { Thread.sleep(80); waitForIdle() }
            onNodeWithText(Media.Audiobooks.shortLabel, substring = true).assertExists()
        }) { s, _ -> App(s) }
    } } finally { Books.here = was }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** In Music the bar has no Explore, which has nothing of music; in another category it is back. */
    @Test fun noExploreInMusic() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("music-bar", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded) }; s.useMedia(Media.Music); repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText(Tab.Explore.label).fetchSemanticsNodes().isEmpty())
            s.useMedia(Media.Anime); repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText(Tab.Explore.label).fetchSemanticsNodes().isNotEmpty())
        }) { s, _ -> App(s) }
    }
    /** My list opens on the category in use, anime alone in Anime; All shows the rest beside it. */
    /**
     * The library as Mihon's, where it holds manga: each poster with its unread count, Update, Unread, Downloaded and Started,
     * and the order, in one row a remote goes along; Unread leaves out what is read; Updates lists the new chapters by day.
     * A phone in Tamil and Chinese, a television and a computer in English.
     */
    @Test fun mangaLibrary() {
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "tv" to "en", "wide" to "en")) for (updates in listOf(false, true)) runComposeUiTest {
            when (where) { "phone" -> { area = 390.dp to 844.dp; phone = true }; "tv" -> area = 960.dp to 540.dp; else -> area = 1280.dp to 800.dp }
            try {
                look("manga-library-$where-$lang${if (updates) "-updates" else ""}", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    // In Manga's Home: its Library holds manga alone (GitHub issue 43).
                    runOnIdle { s.setPrefs { it.copy(media = Media.Manga) } }; waitForIdle()
                    runOnIdle {
                        (s.platform as Fake).hosts = true
                        val now = s.platform.now()
                        val names = listOf("Solo Leveling" to 12, "Omniscient Reader" to 7, "Tower of God" to 0)
                        val titles = names.mapIndexed { i, (x, _) -> Title(x, "/m$i", "P/S", type = MangaParts.KIND) }
                        titles.forEach { s.toggleSaved(it) }
                        // Each with 20 chapters, all but its unread ones read.
                        names.forEachIndexed { i, (_, unread) -> s.setWatched(titles[i], (1..20 - unread).map { Episode("Chapter $it", null, it, "c$it", null, null, null) }, true) }
                        s.chapterLog = ChapterLog(titles.associate { it.key to Shelved((1..20).map { k -> "1:$k" }, now, now - 3_600_000) },
                            listOf(NewChapter(titles[0].key, "1:20", "Chapter 20", null, 20, "c20", now - 3_600_000), NewChapter(titles[1].key, "1:19", "Chapter 19", null, 19, "c19", now - 2 * 86_400_000L)), now - 3 * 3_600_000L)
                        n.shelf = if (updates) UPDATES_SHELF else "media:" + Media.Manga.name
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    if (updates) {
                        onNodeWithText("Chapter 20").assertExists(); onNodeWithText("Chapter 19").assertExists()
                        onNodeWithText(tr("Update now")).assertExists()
                    } else {
                        onNodeWithText("12").assertExists(); onNodeWithText("7").assertExists()
                        onNodeWithText(tr("Update now")).assertExists()
                        // The order at the row's end: in sight where there is room, along the row on a phone.
                        if (where != "phone") onNodeWithText(LibrarySort.Saved.label).assertExists()
                        onNodeWithText(LibraryOnly.Unread.label).performClick(); waitForIdle()
                        assertEquals(setOf(LibraryOnly.Unread), s.prefs.libraryOnly)
                        onNodeWithText("Tower of God").assertDoesNotExist(); assertTrue(onAllNodesWithText("Solo Leveling").fetchSemanticsNodes().isNotEmpty())
                        s.setPrefs { it.copy(librarySort = LibrarySort.Unread) }; waitForIdle()
                        if (where != "phone") onNodeWithText(LibrarySort.Unread.label).assertExists()
                    }
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { LibraryScreen(nav) } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    @Test fun libraryByCategory() = runComposeUiTest {
        look("library-anime", 0, { s, _ ->
            fun seen(name: String) = onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
            assertTrue(seen("Frieren")); assertFalse(seen("Moonlit Harbour"))
            // Anime's alone there (GitHub issue 43): no All; with One Home for everything, All has the rest.
            assertFalse(seen(tr("All"))); assertFalse(seen(Media.Films.label))
            runOnIdle { s.setPrefs { it.copy(categories = false) } }; repeat(3) { Thread.sleep(60); waitForIdle() }
            onNodeWithText(tr("All")).performClick(); waitForIdle(); assertTrue(seen("Moonlit Harbour"))
        }) { s, n ->
            LaunchedEffect(Unit) {
                s.toggleSaved(Title("Moonlit Harbour", "/m", "x/Kisskh", type = "AsianDrama")); s.toggleSaved(Title("Frieren", "/f", "x/HiAnime", type = "Anime"))
                s.setPrefs { it.copy(media = Media.Anime) }
            }
            if (s.prefs.media == Media.Anime) LibraryScreen(n)
        }
    }
    /**
     * Novels' Library with nothing of novels saved, a drama in a collection chosen in Movies (GitHub issue 29, Wisso2278): it opens on Novels,
     * empty, the drama and its collection not there; All still holds everything, and Movies' Library has them both again.
     */
    @Test fun libraryOfAKind() = runComposeUiTest {
        look("library-novels-empty", 0, { s, n ->
            fun seen(name: String) = onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
            // Novels' Library is Novels' alone (GitHub issues 29 and 43): its chip, no All and no other kind's; not the drama, its collection,
            // nor the empty one made in Movies; only the novel's bookmark.
            assertTrue(seen(Media.Novels.label)); assertTrue(seen(tr("Titles you save show up here.")))
            assertFalse(seen("Perfect Crown")); assertFalse(seen("Korean")); assertFalse(seen("Empty one")); assertFalse(seen(tr("All"))); assertFalse(seen(Media.Films.label))
            onNodeWithText(tr("Bookmarks")).performClick(); waitForIdle(); shot("library-novels-own")
            onNodeWithText(counted(1, "bookmark") + "  ·  " + counted(1, "title")).assertExists(); assertFalse(seen("Perfect Crown"))
            // One made here is Novels' even while empty.
            runOnIdle { s.newCollection("To read", null) }; waitForIdle(); assertTrue(seen("To read"))
            runOnIdle { s.setPrefs { it.copy(media = Media.Films) } }; repeat(3) { Thread.sleep(60); waitForIdle() }
            assertTrue(seen("Perfect Crown")); assertTrue(seen("Korean")); assertTrue(seen("Empty one")); assertTrue(seen(Media.Films.label))
            assertFalse(seen(Media.Novels.label)); assertFalse(seen("To read")); assertFalse(seen(tr("All")))
            onNodeWithText(tr("Bookmarks")).performClick(); waitForIdle(); onNodeWithText(counted(1, "bookmark") + "  ·  " + counted(1, "title")).assertExists()
            // With One Home for everything, All and every kind as before.
            runOnIdle { s.setPrefs { it.copy(categories = false) } }; repeat(3) { Thread.sleep(60); waitForIdle() }
            onNodeWithText(counted(2, "bookmark") + "  ·  " + counted(2, "title")).assertExists()
            onNodeWithText(tr("All")).performClick(); waitForIdle(); assertTrue(seen("To read")); assertTrue(seen("Korean")); assertTrue(seen(Media.Films.label))
        }) { s, n ->
            var ready by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                s.setPrefs { it.copy(media = Media.Films) }
                val t = Title("Perfect Crown", "/p", "x/Kisskh", type = "AsianDrama")
                s.toggleSaved(t); n.shelf = s.newCollection("Korean", t); s.newCollection("Empty one", null)
                s.toggleBookmark(Bookmark(t, "2", "Episode 2", 1, 2, ms = 60_000))
                s.toggleBookmark(Bookmark(Title("The Ninth Sword", "n", "P/S", type = NovelParts.KIND), "c1", "Chapter 1", null, 1, page = 2))
                s.setPrefs { it.copy(media = Media.Novels) }; ready = true
            }
            if (ready) LibraryScreen(n)
        }
    }
    /**
     * Library as drawn: the switch saying how many each half holds, chips with their category's tile, trackers with their letter and how many each holds,
     * a collection chosen with its strip (Rename and Delete), and an empty one saying how to fill it; a phone in Tamil and Chinese, a computer in English.
     */
    @Test fun libraryModern() {
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "wide" to "en", "empty" to "en")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1200.dp to 760.dp
            try {
                look("library-modern-$where-$lang", 0, { s, n ->
                    runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load(); Lang.use(lang) }
                    runOnIdle {
                        val names = listOf("Harbour Lights", "Red Season", "Green Hollow", "Golden Hour", "Violet Code", "Deep Blue")
                        // Movies' Library, which holds Movies' alone (GitHub issue 43): its dramas.
                        val titles = names.mapIndexed { i, x -> Title(x, "/$i", "x/Kisskh", type = "AsianDrama") }
                        titles.forEach { s.toggleSaved(it) }
                        val late = s.newCollection("Late nights", titles[0]); titles.drop(1).take(3).forEach { s.toggleIn(late, it) }
                        val mum = s.newCollection("With Mum", null)
                        n.shelf = if (where == "empty") mum else late
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    // A phone's collection has its tools under ···, and how many it holds there and beside its name.
                    if (where == "phone") {
                        onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                        assertTrue(n.sheet!!.actions.any { it.first == tr("Rename") }); assertEquals(counted(4, "title"), n.sheet!!.head!!.under); n.sheet = null; waitForIdle()
                        onNode(hasText("Late nights") and hasText("4")).assertExists()
                    } else assertTrue(onAllNodes(hasText(tr("Rename")) or hasContentDescription(tr("Rename")), true).fetchSemanticsNodes().isNotEmpty())
                    if (where == "empty") onNodeWithText(tr("Hold a poster anywhere and choose Save to.")).assertExists()
                    else if (where == "wide") onNodeWithText(counted(4, "title")).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /**
     * A collection opened as a planner: Next to watch in the person's order (one where it was left, the rest not started, then
     * + Add titles), and This week's new episodes, today lit; a computer in English, a phone in Tamil and Chinese.
     */
    /**
     * Library less busy, as the owner chose (design A): My list | Downloads beside the page's name where there is room, ··· beside them (My list's order and Export or import),
     * the shelves in quiet words with only the chosen one's count, Completed only once something is finished, + for a new collection, Planner | All titles at the chips' end
     * on a computer; Next to watch without a word on its order and This week without one on where it comes from. A computer in English, a phone in Tamil and Chinese.
     */
    @Test fun libraryTidy() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("library-tidy-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        listOf("Queen of Tears", "Moving", "Lovely Runner").forEachIndexed { i, x -> s.toggleSaved(Title(x, "/$i", "x/Kisskh", type = "AsianDrama")) }
                        s.toggleSaved(Title("Frieren", "/f", "x/HiAnime", type = "Anime"))
                        s.newCollection("Korean dramas", null)
                        s.setPrefs { it.copy(categories = false) }; s.showMyGrid(MY_PLAN, false); n.shelf = null
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithContentDescription(tr("More options")).assertExists()
                    if (where == "wide") onNodeWithContentDescription(tr("New collection")).assertExists()
                    assertTrue(onAllNodesWithText(tr("Completed")).fetchSemanticsNodes().isEmpty(), "Completed waits until something is finished")
                    assertTrue(onAllNodesWithText(tr("New episodes from AniList and TMDB")).fetchSemanticsNodes().isEmpty())
                    assertTrue(onAllNodesWithText(tr("Your order: hold one to move it")).fetchSemanticsNodes().isEmpty())
                    // All, chosen, says how many; Movies & Dramas, not chosen, doesn't.
                    onNode(hasText(tr("All")) and hasText("4")).assertExists(); onNode(hasText(tr("Anime"))).assertExists(); assertTrue(onAllNodes(hasText(tr("Anime")) and hasText("1")).fetchSemanticsNodes().isEmpty())
                    onNodeWithText(tr("Next to watch")).assertExists()
                    onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                    assertEquals(if (where == "wide") listOf(tr("Export or import")) else listOf(tr("New collection"), tr("Export or import")), n.sheet!!.actions.map { it.first }, "a planner's posters have no order to choose"); n.sheet = null; waitForIdle()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /**
     * A phone's Library (the owner's, Spotlight): the first of Next to watch big, its button going on where it was left and the rest behind it; the week as days, one
     * pressed alone; Downloads behind its icon, and Back or its arrow the way out of it. In English, Tamil, Chinese and Arabic, and light.
     */
    @Test fun libraryPhone() {
        for (lang in listOf("en", "ta", "zh", "ar", "light")) runComposeUiTest {
            area = 390.dp to 1300.dp; phone = true; touch = true
            if (lang == "light") Ink.use(Prefs(room = Room.Light))
            try {
                look("library-phone-$lang", 0, { s, n ->
                    runBlocking { Lang.use(if (lang == "light") "en" else lang) }
                    val shows = listOf("Queen of Tears", "Moving", "Lovely Runner", "Signal").mapIndexed { i, x -> Title(x, "/$i", "x/Kisskh", type = "AsianDrama") }
                    runOnIdle {
                        shows.asReversed().forEach { s.toggleSaved(it) }; s.newCollection("Korean dramas", null)
                        s.watched(shows[0], Episode("Episode 10", 1, 10, "e10", null, null, null), 600_000, 3_600_000)
                        val now = s.platform.now(); val day = dayNow(now)
                        s.airing = mapOf(shows[0].key to AiringOf(now, listOf(Aired(11, 1, day * DAY_MS))), shows[2].key to AiringOf(now, listOf(Aired(5, 1, (day + 2) * DAY_MS))))
                        s.downloads.seed(listOf(Download("d1", shows[1], "Episode 1", 1, 1, "m1", state = Saved2.Done, bytes = 1_000_000_000, total = 1_000_000_000, part = 1f)))
                        s.showMyGrid("$MY_PLAN:Films", false)
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Next to watch")).assertExists(); onNodeWithText(tr("Then")).assertExists(); toWeek(); onNodeWithText(tr("This week")).assertExists()
                    // Another day alone, and all of them again.
                    val later = tr("{1} {2}", dayWord(dayNow(s.platform.now()) + 2), today((dayNow(s.platform.now()) + 2) * DAY_MS)[2])
                    onNodeWithText(later).assertExists(); onNodeWithText(tr("Today")).assertExists()
                    val date = today((dayNow(s.platform.now()) + 2) * DAY_MS)[2].toString()
                    onNode(hasClickAction() and hasText(date)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onNodeWithText(tr("Today")).assertDoesNotExist(); onNodeWithText(later).assertExists()
                    onNode(hasClickAction() and hasText(date)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onNodeWithText(tr("Today")).assertExists()
                    onNode(hasScrollToNodeAction() and SemanticsMatcher("goes up and down") { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) }).performScrollToIndex(0); waitForIdle()
                    // The button plays; the picture beside it is the title's page.
                    onNodeWithText(tr("Resume")).performClick(); waitForIdle()
                    assertEquals("e10", assertIs<Screen.Play>(n.stack.last()).let { it.episodes[it.index].data }); n.stack.clear(); waitForIdle()
                    onNodeWithText(tr("Next to watch")).performClick(); waitForIdle(); assertIs<Screen.DetailsOf>(n.stack.last()); n.stack.clear(); waitForIdle()
                    // Held, the big one can be taken off the list.
                    onNodeWithText(tr("Next to watch")).performTouchInput { longClick() }; waitForIdle()
                    assertTrue(n.sheet!!.actions.any { it.first == tr("Remove from {1}", tr("My list")) }); n.sheet = null; waitForIdle()
                    // Downloads, a page of its own (its key went up with the top as the week was sought).
                    onNodeWithContentDescription(tr("Downloads")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
                    assertTrue(n.downloadsPart); onNodeWithText("Moving").assertExists()
                    onNodeWithContentDescription(tr("Back")).performClick(); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle(); assertFalse(n.downloadsPart)
                    // All titles, and back.
                    onNodeWithText(tr("All titles")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); assertTrue(s.myPlan("$MY_PLAN:Films").grid); onNodeWithText(tr("Next to watch")).assertDoesNotExist()
                    onNodeWithText(tr("Planner")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onNodeWithText(tr("Next to watch")).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides false, androidx.compose.ui.platform.LocalLayoutDirection provides if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } }
            } finally { runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
        }
    }
    /** A phone's novels (their planner once chosen, All titles until then) and audiobooks: whole covers, Next to read and Next to listen, new chapters for one and no week for the other. */
    @Test fun libraryPhoneBooks() {
        for ((kind, lang) in listOf(Media.Novels to "en", Media.Novels to "ta", Media.Audiobooks to "en", Media.Audiobooks to "zh")) runComposeUiTest {
            area = 390.dp to 1000.dp; phone = true; touch = true; val novels = kind == Media.Novels
            try {
                look("library-phone-${kind.name.lowercase()}-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    (s.platform as Fake).hosts = true
                    val source = if (novels) "x/NovelBin" else s.sources[0].id
                    val books = listOf("Under the Pines", "The Moon Keeper", "White Pass").mapIndexed { i, x -> Title(x, "/$i", source, type = if (novels) NovelParts.KIND else "TvSeries") }
                    runOnIdle {
                        s.setPrefs { it.copy(media = kind, placed = if (novels) it.placed else it.placed + (source to listOf(Media.Audiobooks.name))) }
                        books.asReversed().forEach { s.toggleSaved(it) }
                        s.watched(books[0], Episode("Chapter 7", null, 7, "c7", null, null, null), 600_000, 1_320_000)
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    // Nobody's Library changes by itself: it opens on its posters.
                    onNodeWithText(tr("Next to read")).assertDoesNotExist(); onNodeWithText(tr("Next to listen")).assertDoesNotExist()
                    onNodeWithText(tr("Planner")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr(if (novels) "Next to read" else "Next to listen")).assertExists()
                    onNodeWithText(tr(if (novels) "Read" else "Listen")).assertExists()
                    onNodeWithText(tr("This week")).assertDoesNotExist()
                    if (novels) onNodeWithText(tr("New chapters")).assertExists() else onNodeWithText(tr("New chapters")).assertDoesNotExist()
                    assertTrue(onAllNodesWithText("White Pass").fetchSemanticsNodes().isNotEmpty())
                }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A phone's pages with nothing on them yet: the Library, a collection (what is saved put in by its plus), everything watched, and Downloads with the next episode ready to be asked for. */
    @Test fun libraryPhoneEmpty() {
        for (lang in listOf("en", "ta", "zh")) for (where in listOf("library", "collection", "caught", "downloads")) runComposeUiTest {
            area = 390.dp to 844.dp; phone = true; touch = true
            try {
                lateinit var id: String
                val show = Title("Harbour Lights", "/h", "x/Kisskh", type = "AsianDrama")
                look("library-phone-empty-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        if (where != "library") s.toggleSaved(show)
                        when (where) {
                            "collection" -> { id = s.newCollection("Weekend", null); n.shelf = id }
                            "caught" -> { s.setWatched(show, listOf(Episode("Episode 1", 1, 1, "e1", null, null, null)), true); s.showMyGrid("$MY_PLAN:Films", false) }
                            "downloads" -> { s.watched(show, Episode("Episode 10", 1, 10, "e10", null, null, null), 600_000, 3_600_000); n.downloadsPart = true }
                        }
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    when (where) {
                        "library" -> { onNodeWithText(tr("Your list starts here")).assertExists(); onNodeWithText(tr("Import a list")).assertExists(); onNodeWithText(tr("Planner")).assertDoesNotExist()
                            onNodeWithText(tr("Find something")).performClick(); waitForIdle(); assertEquals(Tab.Search, n.tab) }
                        "collection" -> { onNodeWithText(tr("{1} is empty", "Weekend")).assertExists(); onNodeWithText(tr("Fill it")).assertExists()
                            onNodeWithContentDescription(tr("Add to {1}", "Weekend")).performClick(); waitForIdle(); assertEquals(listOf("/h"), s.saved.collections.single { it.id == id }.items.map { it.url }) }
                        "caught" -> { onNodeWithText(tr("All caught up")).assertExists(); onNodeWithText(tr("Next to watch")).assertDoesNotExist() }
                        else -> { onNodeWithText(tr("Nothing downloaded yet")).assertExists(); onNodeWithText(tr("Next in your list")).assertExists()
                            onNodeWithContentDescription(tr("Download")).performClick(); waitForIdle(); assertEquals("e10", n.downloadAsk!!.choices.single().second.single().data); n.downloadAsk = null
                            onNodeWithText(tr("Choose from my list")).performClick(); waitForIdle(); assertFalse(n.downloadsPart) }
                    }
                }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** Downloads › On device: folders and what was left partway, every way of having nothing, a folder, search, a video's menu and its question; on a phone, a window and a TV, with no word unsaid. */
    /** On a TV, in the whole app, with a remote: a folder opened has the focus on its first video, Back is on the folder again, a video's menu closed on that video, a question on Keep it. */
    @Test fun deviceVideosByRemote() = runComposeUiTest {
        fun v(p: String, n: Int) = FakeVideos.video("/s/$p", at = 1_766_000_000_000L - n * 90_000_000L)
        val many = FakeVideos.of(v("Camera/a.mp4", 0), v("Movies/One.mp4", 1), v("Movies/Two.mp4", 2), v("Lectures/c.mp4", 3)); val files = FakeVideos(many)
        area = 960.dp to 540.dp
        look("device-videos-remote", 0, { s, _ -> val n = s.keptNav!!.second
            fun settle() { repeat(6) { Thread.sleep(50); mainClock.advanceTimeBy(150); waitForIdle() } }
            fun press(k: androidx.compose.ui.input.key.Key) { onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(k) }; settle() }
            // As the window gives the app its arrows.
            fun right() { runOnIdle { s.platform.onArrow!!(androidx.compose.ui.focus.FocusDirection.Right) }; settle() }
            fun all(y: androidx.compose.ui.semantics.SemanticsNode): List<String> = y.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text } + y.children.flatMap { all(it) }
            fun here(): List<String> = onAllNodes(isFocused(), true).fetchSemanticsNodes().flatMap { all(it) }
            fun on(what: String, why: String) { settle(); assertTrue(what in here(), "$why: on ${here()}, not $what") }
            fun back() { runOnIdle { if (n.sheet != null) { n.sheet = null; n.closedSheet++ } else n.pop() } }
            (s.platform as Fake).ownVideos = files; runOnIdle { s.deviceVideos.open(true); n.showDownloads() }; settle(); waitUntil(timeoutMillis = 5_000) { s.deviceVideos.list != null }; settle()
            // Into the page, as from the rail: its first folder.
            onAllNodes(hasText("Camera") and hasClickAction()).onFirst().requestFocus(); on("Camera", "come to"); right(); on("Movies", "to the right")
            press(androidx.compose.ui.input.key.Key.DirectionCenter); on("One.mp4", "a folder opened")
            right(); on("Two.mp4", "to the right")
            onAllNodes(hasText("Two.mp4") and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick); settle(); assertNotNull(n.sheet); back(); on("Two.mp4", "the menu closed")
            runOnIdle { deleteSheet(s, n, many.videos[2]) }; on("Keep it", "the question"); back(); on("Two.mp4", "kept")
            back(); on("Movies", "back from the folder")
            onAllNodes(hasText("Lectures") and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick); settle(); assertNotNull(n.sheet); back(); on("Lectures", "a folder's menu closed")
        }) { s, _ -> App(s) }
    }
    @Test fun deviceVideos() = deviceVideos(listOf("shelves", "folder", "find", "menu", "delete").flatMap { c -> listOf("phone-en", "phone-ta", "phone-ar", "wide-en", "tv-en", "phone-words").map { c to it } })
    @Test fun deviceVideosNone() = deviceVideos(listOf("first", "refused", "none", "add", "hidden", "away", "nothing").flatMap { c -> listOf("phone-en", "phone-ta", "wide-zh", "tv-en", "phone-words").map { c to it } })
    private fun deviceVideos(cases: List<Pair<String, String>>) {
        val at = 1_766_000_000_000L; fun own(p: String, mb: Long, m: Long, n: Int) = FakeVideos.video("/s/$p", mb, at - n * 90_000_000L, m)
        val many = FakeVideos.of(own("Camera/VID_20261224_181502.mp4", 412, 3, 0), own("Camera/VID_20261223_090811.mp4", 96, 1, 1), own("Movies/Harbour Lights (2024).mkv", 4200, 118, 2), own("Movies/The Long Way Round.mp4", 2100, 96, 3), own("Lectures/Week 2.mp4", 700, 52, 4), own("Lectures/Week 10.mp4", 690, 50, 5), own("WhatsApp Video/VID-20261220-WA0003.mp4", 14, 1, 6))
        for ((case, way) in cases) runComposeUiTest {
            val lang = way.substringAfter('-'); val where = way.substringBefore('-')
            fun use() = runBlocking { if (lang == "words") { Lang.use("en"); Lang.words = spoken.associateWith { "«$it»" } } else Lang.use(lang) }
            if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else if (where == "wide") { area = 1280.dp to 820.dp; phone = true } else area = 960.dp to 540.dp
            use()
            val files = when (case) { "first" -> FakeVideos(many, asks = true); "refused" -> FakeVideos(many, asks = true).apply { allows = false }; "none" -> FakeVideos(DeviceList(emptyList(), emptyList())); "add" -> FakeVideos(DeviceList(emptyList(), emptyList()), all = false, adds = true)
                "away" -> FakeVideos(DeviceList(listOf(VideoFolder("/usb/Films", "Films", there = false, own = true)), emptyList()), all = false, adds = true); else -> FakeVideos(many, all = where != "wide", adds = where == "wide", bins = where == "wide") }
            try {
                look("device-videos-$case-$way", 0, { s, n ->
                    use(); (s.platform as Fake).ownVideos = files; val d = s.deviceVideos
                    runOnIdle { d.open(true); n.showDownloads() }
                    fun settle() { repeat(5) { Thread.sleep(50); waitForIdle() }; mainClock.advanceTimeBy(700); waitForIdle() }
                    settle(); if (!files.asks) waitUntil(timeoutMillis = 5_000) { d.list != null }
                    if (case == "refused") { runOnIdle { d.allow() }; settle(); assertTrue(d.kept.refused) }
                    if (case == "hidden") { runOnIdle { d.folders().forEach { d.hide(it.id) } }; settle() }
                    if (case in setOf("shelves", "folder", "menu", "delete")) { runOnIdle { d.watched(d.play(many.videos[2]).episodes[0], 1_500_000, 118 * 60_000L); d.watched(d.play(many.videos[4]).episodes[0], 600_000, 52 * 60_000L) }; settle() }
                    val film = many.videos[2]
                    when (case) {
                        "folder" -> runOnIdle { n.push(Screen.DeviceFolder("/s/Movies", "Movies")) }
                        "away" -> runOnIdle { n.push(Screen.DeviceFolder("/usb/Films", "Films")) }
                        "find", "nothing" -> { runOnIdle { n.push(Screen.DeviceFind) }; settle(); onAllNodes(hasSetTextAction()).onFirst().performTextInput(if (case == "find") "week" else "zzz") }
                        "menu" -> { runOnIdle { videoSheet(s, n, film) }; settle(); tidy(n, "a video") }
                        "delete" -> { runOnIdle { deleteSheet(s, n, film) }; settle(); val q = n.sheet!!; assertEquals(listOf(tr("Keep it"), tr("Delete")), q.actions.map { it.first }); runOnIdle { q.actions[0].second() }; settle(); assertEquals(emptyList(), files.deleted) }
                    }
                    settle()
                    if (case == "folder") { onNodeWithText("The Long Way Round.mp4").assertExists() }
                    if (case == "find") onNodeWithText("Week 10.mp4").assertExists()
                    if (lang == "words") {
                        val said = onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().flatMap { x -> x.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text } }
                        val bare = said.filter { x -> '«' !in x && x.any { it.isLetter() } && many.videos.none { v -> v.name == x } && many.folders.none { f -> f.name == x } && x !in setOf("Films", "week", "zzz") && !Regex("[\\d.,]+ [MG]B(  ·  [\\d:]+)?").matches(x) }
                        assertEquals(emptyList(), bare, "$case: not in tr()")
                    }
                }) { _, n -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Box(Modifier.fillMaxSize()) {
                    when (val p = n.stack.lastOrNull()) { is Screen.DeviceFolder -> DeviceFolderPage(p, n); Screen.DeviceFind -> DeviceFindPage(n)
                        else -> if (where == "phone") LibraryAndDownloads(n, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) else DownloadsScreen(n) }
                    n.sheet?.let { SheetPanel(it, n, Modifier) }
                } } }
            } finally { Lang.words = emptyMap(); runBlocking { Lang.use("en") } }
        }
    }
    /** A phone's Downloads: the ring round each one coming is its button, a stopped one's another stream; a row pressed has the rest, Remove among it; Automatic downloads from ···. */
    @Test fun downloadsPhone() = runComposeUiTest {
        area = 390.dp to 1000.dp; phone = true; touch = true
        val film = Title("Green Hours", "f", "P/S", type = "Movie")
        fun of(n: Int, state: Saved2, title: Title = t, film: Boolean = false) = Download("d$n", title, "Episode $n", 1, n, "e$n", state = state, bytes = 600_000_000, total = 1_500_000_000, film = film, part = if (state == Saved2.Done) 1f else .4f, from = "Server 1")
        look("downloads-phone", 0, { s, n -> s.downloads.seed(listOf(of(1, Saved2.Done), of(2, Saved2.Paused), of(3, Saved2.Failed), of(4, Saved2.Done, film, true))); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithContentDescription("Go on").assertExists(); onNodeWithContentDescription("Try another stream").assertExists(); onNodeWithText("Go on with all").assertExists()
            onAllNodes(hasClickAction() and hasText("E2", substring = true)).onFirst().performClick(); waitForIdle()
            assertTrue(n.sheet!!.actions.map { it.first }.containsAll(listOf("Go on", "Remove it"))); n.sheet = null; waitForIdle()
            onNodeWithContentDescription("More options").performClick(); waitForIdle(); n.sheet!!.actions.first { it.first == "Automatic downloads" }.second(); n.sheet = null; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
            assertNotNull(n.autoDownloads); onNodeWithText("3").performClick(); waitForIdle(); assertEquals(3, s.prefs.downloadsAhead)
            onNodeWithText("Done").performClick(); waitForIdle(); assertNull(n.autoDownloads)
        }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { Box(Modifier.fillMaxSize()) { DownloadsScreen(nav); Slides(nav.autoDownloads) { _, slide -> AutoPanel(nav, slide) } } } }
    }
    /** The Library's Select (Discord, anandver): posters chosen many at once from ···, then moved, marked or removed together; Back stops it. */
    @Test fun librarySelect() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                lateinit var store: Store; lateinit var k: String; lateinit var nav: Nav
                val titles = listOf("Queen of Tears", "Moving", "Lovely Runner", "Signal").mapIndexed { i, x -> Title(x, "/$i", "x/Kisskh", type = "AsianDrama") }
                look("library-select-$where-$lang", 0, { s, n ->
                    store = s; nav = n
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        titles.forEach { s.toggleSaved(it) }
                        k = s.newCollection("Korean dramas", null)
                        s.setPrefs { it.copy(categories = false) }; s.showMyGrid(MY_PLAN, true); n.shelf = null
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                    n.sheet!!.actions.first { it.first == tr("Select") }.second(); n.sheet = null; waitForIdle()
                    onNodeWithText(tr("Choose titles")).assertExists()
                    onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).assertCountEquals(4)
                    // Pressed, chosen (not opened); pressed again, let go.
                    for (x in listOf("Moving", "Signal", "Lovely Runner", "Lovely Runner")) { onNode(hasText(x) and hasClickAction()).performClick(); waitForIdle() }
                    onNodeWithText(tr("{1} selected", 2)).assertExists()
                    assertTrue(n.stack.none { it is Screen.DetailsOf }, "pressed while choosing, a poster isn't opened")
                    onAllNodes(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true)).assertCountEquals(2)
                    onNodeWithText(tr("Select all")).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
                // Moved to the collection: only there, and choosing stops.
                onNodeWithText(tr("Move to")).performClick(); waitForIdle()
                assertEquals(listOf(tr("My list"), "Korean dramas", tr("New collection")), nav.sheet!!.actions.map { it.first })
                nav.sheet!!.actions[1].second(); nav.sheet = null; waitForIdle()
                assertEquals(setOf("/1", "/3"), store.saved.collections.first { it.id == k }.items.map { it.url }.toSet())
                assertEquals(setOf("/0", "/2"), store.saved.library.map { it.url }.toSet())
                assertTrue(onAllNodesWithText(tr("{1} selected", 2)).fetchSemanticsNodes().isEmpty())
                onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).assertCountEquals(0)
                // Again, all of them, then out of the whole Library.
                onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                nav.sheet!!.actions.first { it.first == tr("Select") }.second(); nav.sheet = null; waitForIdle()
                onNodeWithText(tr("Select all")).performClick(); waitForIdle(); onNodeWithText(tr("{1} selected", 4)).assertExists(); onNodeWithText(tr("Select none")).assertExists()
                onNodeWithText(tr("Remove")).performClick(); waitForIdle()
                assertEquals(listOf(tr("Keep them"), tr("Remove from {1}", tr("My list")), tr("Remove from the Library")), nav.sheet!!.actions.map { it.first })
                nav.sheet!!.actions[2].second(); nav.sheet = null; waitForIdle()
                assertTrue(store.saved.library.isEmpty()); assertTrue(store.saved.collections.first { it.id == k }.items.isEmpty())
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /**
     * Manga chosen many at once (Discord, anandver: on manga's updates too): in Updates, Select, a line pressed or a day's heading
     * chooses chapters, Mark as read marks them all and choosing stops; on Manga's shelf the Select bar marks titles read, not watched.
     */
    @Test fun updatesSelect() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                lateinit var store: Store; lateinit var nav: Nav; lateinit var titles: List<Title>
                look("updates-select-$where-$lang", 0, { s, n ->
                    store = s; nav = n
                    runBlocking { Lang.use(lang) }
                    runOnIdle { s.setPrefs { it.copy(media = Media.Manga) } }; waitForIdle()
                    runOnIdle {
                        val now = s.platform.now()
                        (s.platform as Fake).hosts = true
                        titles = listOf("Solo Leveling", "Omniscient Reader").mapIndexed { i, x -> Title(x, "/m$i", "P/S", type = MangaParts.KIND) }
                        titles.forEach { s.toggleSaved(it) }
                        s.chapterLog = ChapterLog(titles.associate { it.key to Shelved((1..20).map { k -> "1:$k" }, now, now) },
                            listOf(NewChapter(titles[0].key, "1:20", "Chapter 20", null, 20, "c20", now - 60_000), NewChapter(titles[0].key, "1:19", "Chapter 19", null, 19, "c19", now - 120_000),
                                NewChapter(titles[1].key, "1:18", "Chapter 18", null, 18, "c18", now - 2 * 86_400_000L)), now)
                        n.shelf = UPDATES_SHELF
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNode(hasText(tr("Select")) and hasClickAction()).performClick(); waitForIdle()
                    onNodeWithText(tr("Choose chapters")).assertExists()
                    // Pressed, chosen (not opened); a day's heading chooses all of that day's.
                    onNode(hasText("Chapter 20") and hasClickAction()).performClick(); waitForIdle()
                    assertTrue(n.stack.none { it is Screen.Read }, "pressed while choosing, a chapter isn't opened")
                    onNodeWithText(tr("{1} selected", 1)).assertExists()
                    onNode(hasText(dayText(localDay(s.platform.now() - 2 * 86_400_000L))) and hasClickAction()).performClick(); waitForIdle()
                    onNodeWithText(tr("{1} selected", 2)).assertExists()
                    // Neither is read yet: Mark as not read does nothing.
                    onNode(hasText(tr("Mark as not read")) and hasClickAction()).performClick(); waitForIdle(); onNodeWithText(tr("{1} selected", 2)).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { LibraryScreen(nav) } }
                onNodeWithText(tr("Mark as read")).performClick(); waitForIdle()
                assertEquals(1f, store.marks(titles[0])["1:20"]); assertEquals(1f, store.marks(titles[1])["1:18"]); assertNull(store.marks(titles[0])["1:19"])
                assertTrue(onAllNodesWithText(tr("Choose chapters")).fetchSemanticsNodes().isEmpty())
                // Manga's own shelf: its Select bar marks read.
                runOnIdle { nav.shelf = "media:" + Media.Manga.name }; repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithContentDescription(tr("More options")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
                nav.sheet!!.actions.first { it.first == tr("Select") }.second(); nav.sheet = null; waitForIdle()
                onNodeWithText(tr("Mark as watched")).assertDoesNotExist()
                // Solo Leveling's new chapters are read, not the rest of its 20: both have chapters to mark.
                onNodeWithText(tr("Select all")).performClick(); waitForIdle()
                onNodeWithText(tr("Mark as read")).performClick(); waitForIdle()
                assertEquals(tr("Marking {1} as read", counted(2, "title")), store.notice)
                assertTrue(onAllNodesWithText(tr("Choose titles")).fetchSemanticsNodes().isEmpty())
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A switch's light slides to the one chosen (Planner, then All titles): halfway there partway through, all there after. */
    @Test fun slidingChoice() = runComposeUiTest {
        area = 420.dp to 120.dp
        var chosen by mutableStateOf(0)
        look("sliding-choice-before", 0) { _, _ -> Box(Modifier.padding(24.dp)) { PlanSwitch(chosen == 1) { chosen = if (it) 1 else 0 } } }
        mainClock.autoAdvance = false
        onNodeWithText(tr("All titles")).performClick(); mainClock.advanceTimeByFrame(); mainClock.advanceTimeBy(120)
        val shot = { name: String -> System.getenv("LOOKS")?.let { dir -> File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
        assertEquals(1, chosen); shot("sliding-choice-mid")
        mainClock.advanceTimeBy(400); shot("sliding-choice-after")
    }
    @Test fun planner() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("planner-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        val qot = Title("Queen of Tears", "/q", "x/Kisskh", type = "AsianDrama"); val moving = Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")
                        val runner = Title("Lovely Runner", "/l", "x/Kisskh", type = "AsianDrama"); val frieren = Title("Frieren", "/f", "x/HiAnime", type = "Anime")
                        val id = s.newCollection("Korean dramas", qot); listOf(moving, runner, frieren).forEach { s.toggleIn(id, it) }
                        s.moveIn(id, frieren, -1)
                        s.watched(qot, Episode("Episode 9", 1, 9, "e9", null, null, null), 600_000, 3_600_000)
                        val now = s.platform.now(); val day = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
                        val ninePm = day * DAY_MS + 21 * 3_600_000L - zoneOffsetMs(day * DAY_MS)
                        s.airing = mapOf(
                            qot.key to AiringOf(now, listOf(Aired(10, 1, day * DAY_MS), Aired(11, 1, (day + 5) * DAY_MS))),
                            runner.key to AiringOf(now, listOf(Aired(12, 1, (day - 1) * DAY_MS), Aired(13, 1, (day + 1) * DAY_MS))),
                            moving.key to AiringOf(now, listOf(Aired(4, 1, (day + 3) * DAY_MS), Aired(5, 1, (day + 3) * DAY_MS))),
                            frieren.key to AiringOf(now, listOf(Aired(7, null, ninePm + 2 * DAY_MS, timed = true))),
                        )
                        n.shelf = id
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Next to watch")).assertExists(); if (where == "phone") toWeek(); onNodeWithText(tr("This week")).assertExists()
                    if (where == "wide") assertTrue(onAllNodesWithText(tr("Not started")).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(onAllNodesWithText("Moving").fetchSemanticsNodes().size >= 2, "Moving in Next to watch and in its day")
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A collection of manga as a planner (Discord #general, Dan's "Planning" from Mihon): Next to read, tall covers as Keep reading's, no week of episodes; See all the same. */
    @Test fun readingPlanner() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                lateinit var id: String
                look("reading-planner-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle { s.setPrefs { it.copy(media = Media.Manga) } }; waitForIdle()
                    runOnIdle {
                        val manga = listOf("The God of High School", "Tower of God", "Bitten Contract").map { Title(it, "/" + it.take(3), "x/Asura", type = MangaParts.KIND) }
                        (s.platform as Fake).hosts = true
                        id = s.newCollection("Planning", manga[0]); manga.drop(1).forEach { s.toggleIn(id, it) }
                        // The library's update found a chapter of one of them, and one of a manga outside it.
                        s.chapterLog = ChapterLog(news = listOf(NewChapter(manga[1].key, "c40", "Chapter 40", null, 40, "/c40", s.platform.now()),
                            NewChapter(Title("Lookism", "/l", "x/Asura", type = MangaParts.KIND).key, "c9", "Chapter 9", null, 9, "/c9", s.platform.now())))
                        n.shelf = id
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Next to read")).assertExists(); onNodeWithText(tr("Next to watch")).assertDoesNotExist()
                    if (where == "wide") onNodeWithText(counted(3, "title"), substring = true).assertExists() else { onNode(hasText("Planning") and hasText("3")).assertExists(); onNodeWithText(tr("Then")).assertExists() }
                    onNodeWithText(tr("This week")).assertDoesNotExist()
                    // Its new chapters in place of the week: its own only, Update for them.
                    onNodeWithText(tr("New chapters")).assertExists(); onNodeWithText(tr("Update now")).assertExists()
                    assertTrue(onAllNodesWithText("Chapter 40", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(onAllNodesWithText("Chapter 9", substring = true).fetchSemanticsNodes().isEmpty())
                    // Its card's picture (the poster, which says its name) is a tall cover, as Keep reading's on Manga's Home.
                    val cover = onAllNodesWithText(if (where == "wide") "Tower of God" else "Bitten Contract")[0].fetchSemanticsNode().boundsInRoot
                    assertTrue(cover.height > cover.width * 1.4f, "a tall cover: $cover")
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A planner's Next to watch arranged as Home's Live TV row is: held and dragged on in one go, it takes the places it passes; Done keeps that order. On a phone, and on a computer with a mouse. */
    @Test fun plannerDrag() {
        for (where in listOf("phone", "wide")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 700.dp; phone = true; touch = true } else area = 1280.dp to 820.dp
            var id = ""
            look("planner-drag-$where", 0, { s, n ->
                runOnIdle {
                    val l = listOf("One", "Two", "Three", "Four").map { Title(it, "/" + it, "x/Kisskh", type = "AsianDrama") }
                    id = s.newCollection("Weekend", l[0]); l.drop(1).forEach { s.toggleIn(id, it) }
                    // As saved, the first saved first: One, Two, Three, Four.
                    s.arrangeIn(id, l.map { it.key }); s.showGrid(id, false); n.shelf = id
                }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                fun order() = s.saved.collections.single { it.id == id }.planned.map { it.name }
                assertEquals(listOf("One", "Two", "Three", "Four"), order())
                // Held, and dragged on without letting go: two places along. On a phone the first is the big picture, and those after it the row.
                onAllNodesWithText(if (where == "phone") "Two" else "One")[0].performTouchInput {
                    val step = (if (where == "phone") 132.dp else 294.dp).toPx()
                    down(center); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                    repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(step * 2.1f / 20, 0f)) }
                    up()
                }
                waitForIdle()
                onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "planner-arranging-$where.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNodeWithText(tr("Done")).performClick(); waitForIdle()
                onNodeWithText(tr("Drag it into place, or use the arrows")).assertDoesNotExist()
                assertEquals(if (where == "phone") listOf("One", "Three", "Four", "Two") else listOf("Two", "Three", "One", "Four"), order())
            }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
        }
    }
    /** A long Next to watch: its row has the first 20 and "+5 more"; its own page has them all, one dragged anywhere in the grid (down a line, then back along), and a remote's Down a line. */
    @Test fun planAll() {
        for (where in listOf("phone", "wide")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1280.dp to 820.dp
            var id = ""
            val names = (1..25).map { "Show $it" }
            look("plan-all-row-$where", 0, { s, n ->
                runOnIdle {
                    val l = names.map { Title(it, "/" + it, "x/Kisskh", type = "AsianDrama") }
                    id = s.newCollection("Weekend", l[0]); l.drop(1).forEach { s.toggleIn(id, it) }
                    s.arrangeIn(id, l.map { it.key }); s.showGrid(id, false); n.shelf = id
                }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("See all"), useUnmergedTree = true).assertExists()
                // Along the row, to its end: the first 20, then the rest's card.
                onAllNodes(hasScrollToIndexAction() and hasAnyDescendant(hasText(if (where == "phone") "Show 2" else "Show 1"))).let { it[it.fetchSemanticsNodes().lastIndex] }.performScrollToIndex(20); waitForIdle()
                onNodeWithText(tr("+{1} more", if (where == "phone") 4 else 5), useUnmergedTree = true).assertExists()
                assertTrue(onAllNodesWithText(if (where == "phone") "Show 22" else "Show 21").fetchSemanticsNodes().isEmpty(), "the 21st is on its own page")
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "plan-all-more-$where.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
        }
        for (where in listOf("phone", "wide")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1280.dp to 820.dp
            var id = ""
            val names = (1..25).map { "Show $it" }
            look("plan-all-$where", 0, { s, n ->
                runOnIdle {
                    val l = names.map { Title(it, "/" + it, "x/Kisskh", type = "AsianDrama") }
                    id = s.newCollection("Weekend", l[0]); l.drop(1).forEach { s.toggleIn(id, it) }
                    s.arrangeIn(id, l.map { it.key }); n.push(Screen.PlanAll(id))
                }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                fun order() = s.saved.collections.single { it.id == id }.planned.map { it.name }
                val one = onAllNodesWithText("Show 1")[0]; val b1 = one.fetchSemanticsNode().boundsInRoot
                val b2 = onAllNodesWithText("Show 2")[0].fetchSemanticsNode().boundsInRoot
                val cols = onAllNodesWithText("Show", substring = true).fetchSemanticsNodes().map { it.boundsInRoot.top }.count { abs(it - b1.top) < 2f }
                val across = b2.left - b1.left
                // A line below: its own lines' height, from the first of the next.
                val below = onAllNodesWithText("Show ${cols + 1}")[0].fetchSemanticsNode().boundsInRoot.top - b1.top
                // Held, and dragged down a line and one along, without letting go.
                one.performTouchInput {
                    down(center); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                    repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(across / 20f, below / 20f)) }
                    up()
                }
                waitForIdle()
                onNodeWithText(tr("Drag it anywhere, or use the arrows")).assertExists()
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "plan-all-arranging-$where.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNodeWithText(tr("Done")).performClick(); waitForIdle()
                assertEquals("Show 1", order()[cols + 1], order().take(cols + 3).toString())
                // A remote (a television's, or a computer's keys; not a phone's fingers): held, Down a line, Done keeps it.
                if (where == "wide") {
                    onAllNodesWithText("Show 1")[0].performTouchInput { longClick() }; waitForIdle()
                    // The remote is on it, as it was when OK was held.
                    onNode(hasClickAction() and hasText("Show 1")).requestFocus(); waitForIdle()
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle()
                    onNodeWithText(tr("Done")).performClick(); waitForIdle()
                    assertEquals("Show 1", order()[2 * cols + 1], order().take(2 * cols + 3).toString())
                }
            }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { nav.stack.lastOrNull()?.let { (it as? Screen.PlanAll)?.let { p -> PlanAllScreen(p, nav) } } } }
        }
    }
    /** Next to watch's Sort on its own page: the button beside the line on its order, the sheet of sorts (chosen marked), A to Z kept; reached by a remote. On a phone in Tamil and Chinese, and wide. */
    @Test fun planSort() {
        for ((where, lang) in listOf("phone" to "ta", "phone" to "zh", "wide" to "en")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true; touch = true } else area = 1280.dp to 820.dp
            var id = ""
            look("plan-sort-$where-$lang", 0, { s, n ->
                runBlocking { Lang.use(lang) }
                runOnIdle {
                    val l = listOf("Mouse", "Alchemy of Souls", "The Glory", "Crash Landing on You", "Beef").map { Title(it, "/" + it, "x/Kisskh", type = "AsianDrama") }
                    id = s.newCollection("Weekend", l[0]); l.drop(1).forEach { s.toggleIn(id, it) }
                    n.push(Screen.PlanAll(id))
                }
                repeat(4) { Thread.sleep(60); waitForIdle() }
                val chip = onNodeWithText(tr("Sort: {1}", tr("Your own order")), useUnmergedTree = true).assertExists()
                val b = chip.fetchSemanticsNode().boundsInRoot; assertTrue(b.right <= onRoot().fetchSemanticsNode().boundsInRoot.right + 1f, "the button fits: $b")
                onNode(hasClickAction() and hasText(tr("Sort: {1}", tr("Your own order")))).performClick(); waitForIdle()
                val sheet = n.sheet!!; assertEquals(tr("Sort"), sheet.title); assertEquals(0, sheet.chosen); assertEquals(PlanSort.entries.size + 1, sheet.actions.size)
                sheet.actions.first { it.first == PlanSort.Az.label }.second(); n.sheet = null
                repeat(3) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Sort: {1}", PlanSort.Az.label), useUnmergedTree = true).assertExists()
                onNodeWithText(tr("Kept sorted: hold one to move it")).assertExists()
                val tops = listOf("Alchemy of Souls", "Beef", "Crash Landing on You").map { onAllNodesWithText(it)[0].fetchSemanticsNode().boundsInRoot.let { r -> r.top to r.left } }
                assertEquals(tops.sortedWith(compareBy({ it.first }, { it.second })), tops, "A to Z on the page")
                System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "plan-sort-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                // A remote: Up from the first title comes to the button.
                if (where == "wide") {
                    onNode(hasClickAction() and hasText("Alchemy of Souls")).requestFocus(); waitForIdle()
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; waitForIdle()
                    onNode(isFocused() and hasText(tr("Sort: {1}", PlanSort.Az.label))).assertExists()
                }
            }) { _, nav -> Arrows { CompositionLocalProvider(LocalWide provides (where != "phone")) { nav.stack.lastOrNull()?.let { (it as? Screen.PlanAll)?.let { p -> PlanAllScreen(p, nav) } } } } }
        }
        runBlocking { Lang.use("en") }
    }
    /** A collection with a goal: how this week stands and the day to finish by, above Next to watch. On a computer and a phone, in Tamil and Chinese. */
    @Test fun goalPlanner() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("goal-planner-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        val qot = Title("Queen of Tears", "/q", "x/Kisskh", type = "AsianDrama"); val moving = Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")
                        val id = s.newCollection("Weekend", qot); s.toggleIn(id, moving)
                        s.setGoal(id, 7, s.thisDay() + 9)
                        listOf(1, 2).forEach { s.watched(qot, Episode("Episode $it", 1, it, "e$it", null, null, null), 3_600_000, 3_600_000) }
                        s.showGrid(id, false); n.shelf = id
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("This week: {1} of {2} episodes", 2, 7)).assertExists()
                    onNodeWithText(tr("Watch it all by {1}", dayText((s.thisDay() + 9).toInt()))).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A goal in a collection of manga: chapters read to the end count, said as chapters and read; its panel asks chapters a week. On a computer, and a phone in Tamil and Chinese. */
    @Test fun readingGoal() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("reading-goal-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle { s.setPrefs { it.copy(media = Media.Manga) } }; waitForIdle()
                    runOnIdle {
                        (s.platform as Fake).hosts = true
                        val tog = Title("Tower of God", "/t", "x/Asura", type = MangaParts.KIND); val solo = Title("Solo Leveling", "/s", "x/Asura", type = MangaParts.KIND)
                        val id = s.newCollection("Planning", tog); s.toggleIn(id, solo)
                        s.setGoal(id, 10, s.thisDay() + 9)
                        // Two chapters read to their last page, one halfway.
                        listOf(1, 2).forEach { s.watched(tog, Episode("Chapter $it", null, it, "c$it", null, null, null), 20, 20) }
                        s.watched(tog, Episode("Chapter 3", null, 3, "c3", null, null, null), 10, 20)
                        s.showGrid(id, false); n.shelf = id
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("This week: {1} of {2} chapters", 2, 10)).assertExists()
                    onNodeWithText(tr("Read it all by {1}", dayText((s.thisDay() + 9).toInt()))).assertExists()
                    onNodeWithText(tr("This week: {1} of {2} episodes", 2, 10)).assertDoesNotExist()
                    runOnIdle { n.goalFor = n.shelf }; repeat(3) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Chapters a week")).assertExists(); onNodeWithText(tr("Read it all by")).assertExists(); onNodeWithText("70").assertExists()
                    shot("reading-goal-panel-$where-$lang")
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Box(Modifier.fillMaxSize()) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) }; nav.goalFor?.let { GoalPanel(it, nav, Modifier) } } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** My list's Novels opens on its titles, not a planner: that leaves out what is read, and showed Next to watch empty. A phone offers one beside them; a wide screen has none. */
    @Test fun novelsNoPlanner() { for (wide in listOf(false, true)) runComposeUiTest {
        if (wide) area = 1280.dp to 820.dp else { area = 390.dp to 844.dp; phone = true }
        look(if (wide) "novels-no-planner-wide" else "novels-no-planner", 0, { s, n ->
            runOnIdle { s.setPrefs { it.copy(media = Media.Novels) } }; waitForIdle()
            runOnIdle {
                (s.platform as Fake).hosts = true
                listOf("Lord of the Mysteries", "Shadow Slave").forEach { s.toggleSaved(Title(it, "/" + it, "x/NovelBin", type = NovelParts.KIND)) }
                s.toggleSaved(Title("Moving", "/m", "x/Kisskh", type = "AsianDrama"))
                n.shelf = "media:" + Media.Novels.name
            }
            repeat(3) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText("Shadow Slave").fetchSemanticsNodes().isNotEmpty())
            onNodeWithText(tr("Planner")).let { if (wide) it.assertDoesNotExist() else it.assertExists() }; onNodeWithText(tr("Next to watch")).assertDoesNotExist()
        }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
    } }
    /** A collection's goal: episodes a week and a day to finish by, each a sliding choice. On a computer, and a phone in Tamil. */
    @Test fun goalPanel() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            var id = ""
            try {
                look("goal-panel-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle { id = s.newCollection("Weekend"); s.setGoal(id, 5, 0); n.goalFor = id }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Episodes a week")).assertExists(); onNodeWithText(tr("This Sunday")).assertExists()
                    onNodeWithText("10").performClick(); waitForIdle()
                    assertEquals(10, s.saved.collections.single { it.id == id }.goal!!.perWeek)
                    onNodeWithText(tr("In two weeks")).performClick(); waitForIdle()
                    assertEquals(s.thisDay() + 14, s.saved.collections.single { it.id == id }.goal!!.by)
                    mainClock.advanceTimeBy(500); waitForIdle()
                }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.goalFor?.let { GoalPanel(it, nav, Modifier) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** Add titles: what is saved and not in it yet, and typed, those of them by that name (and Explore's). On a computer and a phone. */
    @Test fun addPicker() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("add-picker-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        listOf("Moving", "Lovely Runner", "Vincenzo").forEach { s.toggleSaved(Title(it, "/" + it, "x/Kisskh", type = "AsianDrama")) }
                        n.addingTo = s.newCollection("Weekend")
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("From what you've saved")).assertExists(); onNodeWithText("Vincenzo").assertExists()
                    onNodeWithText("Moving").performClick(); waitForIdle()
                    assertEquals(listOf("Moving"), s.saved.collections.single().items.map { it.name })
                }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.addingTo?.let { AddToPanel(it, nav, Modifier) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** Add titles to a collection of manga: Next to read, a search of manga, and of what is saved only what is read (no drama offered). On a computer, and a phone in Tamil. */
    @Test fun addPickerReading() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("add-picker-reading-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle {
                        (s.platform as Fake).hosts = true
                        val manga = listOf("Tower of God", "Solo Leveling", "Omniscient Reader").map { Title(it, "/" + it, "x/Asura", type = MangaParts.KIND) }
                        manga.forEach { s.toggleSaved(it) }; s.toggleSaved(Title("Moving", "/m", "x/Kisskh", type = "AsianDrama"))
                        n.addingTo = s.newCollection("Planning", manga[0])
                    }
                    repeat(4) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Goes to the end of Next to read")).assertExists(); onNodeWithText(tr("Name of a manga")).assertExists()
                    onNodeWithText("Solo Leveling").assertExists(); onNodeWithText("Moving").assertDoesNotExist()
                }) { _, nav -> Box(Modifier.fillMaxSize()) { nav.addingTo?.let { AddToPanel(it, nav, Modifier) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** My list opens on its posters; Planner beside All titles makes it a planner: what is partway first, the week of its shows. On a computer and a phone. */
    @Test fun myListPlanner() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("mylist-planner-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    val qot = Title("Queen of Tears", "/q", "x/Kisskh", type = "AsianDrama"); val moving = Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")
                    runOnIdle {
                        listOf(moving, qot).forEach { s.toggleSaved(it) }
                        s.watched(qot, Episode("Episode 9", 1, 9, "e9", null, null, null), 600_000, 3_600_000)
                        val now = s.platform.now(); val day = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
                        s.airing = mapOf(moving.key to AiringOf(now, listOf(Aired(4, 1, (day + 2) * DAY_MS))))
                        n.shelf = null
                    }
                    repeat(3) { Thread.sleep(60); waitForIdle() }
                    // Its posters first: no planner till it is chosen.
                    onNodeWithText(tr("All titles")).assertExists(); onNodeWithText(tr("Next to watch")).assertDoesNotExist()
                    onNodeWithText(tr("Planner")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Next to watch")).assertExists(); if (where == "phone") toWeek(); onNodeWithText(tr("This week")).assertExists()
                    // Movies' own (its Library is its kind's alone).
                    assertFalse(s.myPlan("$MY_PLAN:${Media.Films.name}").grid)
                    if (where == "wide") assertTrue(onAllNodesWithText("Moving").fetchSemanticsNodes().size >= 2, "Moving in Next to watch and in its day")
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** A tracker's list as a planner: what is watched there, then planned, its line under each; no moving, no Add. On a computer and a phone. */
    @Test fun trackerPlanner() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "zh")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("tracker-planner-$where-$lang", 0, { s, _ ->
                    runBlocking { Lang.use(lang) }
                    val frieren = Title("Frieren", "154587", ANILIST, type = "Anime"); val dan = Title("Dandadan", "171018", ANILIST, type = "Anime")
                    runOnIdle {
                        s.trackers.lists.all = mapOf(Tracker.AniList to listOf(Listed(frieren, OnList.Watching, number = 8, seen = 7, total = 28, at = 2), Listed(dan, OnList.Planning, at = 1)))
                        val now = s.platform.now(); val day = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
                        s.airing = mapOf(frieren.key to AiringOf(now, listOf(Aired(8, null, day * DAY_MS + 12 * 3_600_000L, timed = true))))
                    }
                    repeat(3) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Next to watch")).assertExists(); onNodeWithText(tr("In {1}'s order", "AniList")).assertExists()
                    onNodeWithText(tr("{1} of {2}", 7, 28)).assertExists(); onNodeWithText(tr("Add titles")).assertDoesNotExist()
                    assertTrue(onAllNodesWithText("Frieren").fetchSemanticsNodes().size >= 2, "Frieren in Next to watch and in its day")
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { TrackerPlanner(nav, Tracker.AniList, 28.dp) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** Home's new episodes: the banner's first slide out today, Keep watching's out today first (New · E10), Just out for you and Coming this week; on a computer and a phone. */
    @Test fun homeNewEpisodes() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 800.dp
            try {
                look("home-new-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    // The banner turns by the clock: stepped here, not run on for ever.
                    mainClock.autoAdvance = false
                    val qot = Title("Queen of Tears", "/q", "x/Kisskh", type = "AsianDrama"); val runner = Title("Lovely Runner", "/l", "x/Kisskh", type = "AsianDrama")
                    val moving = Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")
                    runOnIdle {
                        listOf(moving, runner, qot).forEach { s.toggleSaved(it) }
                        s.watched(qot, Episode("Episode 10", 1, 10, "e10", null, null, null), 600_000, 3_600_000)
                        val now = s.platform.now(); val day = dayNow(now)
                        s.airing = mapOf(
                            // Dated today by this device's day: a dated one's day is its UTC date, so "an hour ago" was yesterday east of UTC early in the morning (before 8 am at UTC+8).
                            qot.key to AiringOf(now, listOf(Aired(10, 1, day * DAY_MS))),
                            runner.key to AiringOf(now, listOf(Aired(13, 1, day * DAY_MS))),
                            moving.key to AiringOf(now, listOf(Aired(4, 1, (day + 2) * DAY_MS), Aired(5, 1, (day + 2) * DAY_MS))),
                        )
                    }
                    repeat(6) { mainClock.advanceTimeBy(500); Thread.sleep(40); waitForIdle() }
                    onNodeWithText(tr("Out today · from your Library").uppercase()).assertExists()
                    onAllNodesWithText(tr("New · {1}", "E10")).onFirst().assertExists()
                    assertTrue(onAllNodesWithText(tr("Just out for you")).fetchSemanticsNodes().isNotEmpty(), "Just out for you")
                    // See them (the message's): down to Just out for you, Coming this week under it.
                    runOnIdle { s.arrivals.seeing++ }
                    repeat(10) { mainClock.advanceTimeBy(400); Thread.sleep(30); waitForIdle() }
                    assertTrue(onAllNodesWithText(tr("Coming this week")).fetchSemanticsNodes().isNotEmpty(), "Coming this week")
                    // Clear on each card: the episode on Just out's (New · E13, Out today), the day on Coming's (its date, Episodes 4–5).
                    onNodeWithText(tr("New · {1}", "E13")).assertExists(); onNodeWithText(tr("Out today") + " · " + tr("My list")).assertExists()
                    val day = dayNow(s.platform.now())
                    onNodeWithText(dayDate(day + 2, day)).assertExists(); onNodeWithText(tr("Episodes {1}–{2}", 4, 5) + " · " + tr("My list")).assertExists()
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { HomeScreen(nav) } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** Home rows: the banner's Out today is a switch of its own above the rows; Just out for you and Coming this week are rows, after Keep watching. */
    @Test fun homeRowsNewEpisodes() = runComposeUiTest {
        area = 1280.dp to 900.dp
        look("home-rows-new", 0, { s, _ ->
            onNodeWithText(tr("Out today in the banner")).assertExists()
            onNodeWithText(tr("Just out for you")).assertExists(); onNodeWithText(tr("Coming this week")).assertExists()
            val lines = s.prefs.homeLines(s.current?.id, emptyList()).filterIsInstance<HomeLine.Part>().map { it.part }
            assertFalse(HomePart.Banner in lines); assertEquals(lines.indexOf(HomePart.Watching) + 1, lines.indexOf(HomePart.JustOut))
            onNodeWithText(tr("Out today in the banner")).performClick(); waitForIdle(); assertTrue(HomePart.Banner in s.prefs.homeOff)
        }) { _, n -> SettingPage(Part.HomeRows, n) }
    }
    /** For you turned off in Home rows: its two rows greyed, saying so, and Home shows neither; on again, they come back. On a phone in Tamil and Chinese too. */
    @Test fun forYouOff() {
        val films = listOf("Annihilation", "Contact", "Ex Machina", "Gravity", "Moon", "Sunshine").mapIndexed { i, n -> Title(n, "movie/${i + 1}", TMDB, null, type = "Movie", year = 2010 + i) }
        val picks = Picks(films.map { Suggestion(it, .9, listOf("Arrival")) }, emptyList(), emptyMap(), emptyList()) { false }
        for ((where, lang) in listOf("tv" to "en", "phone" to "ta", "phone" to "zh")) runComposeUiTest {
            runBlocking { Lang.use(lang) }; area = if (where == "phone") { phone = true; 390.dp to 1500.dp } else 1280.dp to 1100.dp
            try {
                look("for-you-off-$where-$lang", 0, { s, _ ->
                    runBlocking { Lang.use(lang) }; runOnIdle { s.forYou.fix(picks) }; waitForIdle()
                    assertTrue(onAllNodesWithText(tr("For you is off")).fetchSemanticsNodes().isEmpty())
                    onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Suggest titles for me"))); waitForIdle()
                    onNodeWithText(tr("Suggest titles for me")).performClick(); waitForIdle()
                    assertFalse(s.forYouOn); assertSame(Picks.None, s.forYou.of(false))
                    onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("What it learned is kept: turned on again, it starts where it left off"))); waitForIdle()
                    onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Keep watching"))); waitForIdle()
                    assertEquals(2, onAllNodesWithText(tr("For you is off")).fetchSemanticsNodes().size)
                    onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(tr("Suggest titles for me"))); waitForIdle()
                }) { _, n -> SettingPage(Part.HomeRows, n) }
            } finally { runBlocking { Lang.use("en") } }
        }
        runComposeUiTest { area = 390.dp to 1400.dp; phone = true
            look("for-you-off-home", 0, { s, _ ->
                mainClock.autoAdvance = false; runOnIdle { s.forYou.fix(picks); s.setForYou(false) }
                repeat(4) { mainClock.advanceTimeBy(500); Thread.sleep(30); waitForIdle() }
                assertTrue(onAllNodesWithText(tr("Like {1}", "Arrival")).fetchSemanticsNodes().isEmpty(), "For you shown while off")
                runOnIdle { s.setForYou(true) }; repeat(4) { mainClock.advanceTimeBy(500); Thread.sleep(30); waitForIdle() }
                assertTrue(onAllNodesWithText(tr("Like {1}", "Arrival")).fetchSemanticsNodes().isNotEmpty(), "For you not back")
            }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { HomeScreen(nav) } }
        }
    }
    /** Home rows with a remote: Right from a row goes to its Shown or Hidden, OK there shows or hides it, Left goes back to the row. */
    @Test fun homeRowsShownByRemote() = runComposeUiTest {
        area = 1280.dp to 900.dp
        fun press(k: androidx.compose.ui.input.key.Key) { onNode(isFocused()).performKeyInput { pressKey(k) }; waitForIdle() }
        fun pill() = onAllNodes(isFocused() and (hasText(tr("Shown")) or hasText(tr("Hidden")))).fetchSemanticsNodes().isNotEmpty()
        look("home-rows-remote", 0, { s, _ ->
            waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; waitForIdle()
            val row = onAllNodes(isFocused()).fetchSemanticsNodes().first().boundsInRoot
            assertFalse(pill())
            press(androidx.compose.ui.input.key.Key.DirectionRight)
            assertTrue(pill(), "Right from a row didn't come to its Shown or Hidden")
            val before = s.prefs.homeOff to s.prefs.rowsOff
            press(androidx.compose.ui.input.key.Key.DirectionCenter)
            assertNotEquals(before, s.prefs.homeOff to s.prefs.rowsOff, "OK on Shown didn't hide the row")
            press(androidx.compose.ui.input.key.Key.DirectionLeft)
            assertFalse(pill()); assertEquals(row, onAllNodes(isFocused()).fetchSemanticsNodes().first().boundsInRoot)
        }) { _, n -> SettingPage(Part.HomeRows, n) }
    }
    /** As the app opens: New since you were last here, the shows' names and See them, which goes to Home's Just out for you; it waits while it isn't quiet. In a long language too. */
    @Test fun newSinceMessage() { for (lang in listOf("en", "ta")) runComposeUiTest {
        area = 390.dp to 844.dp; phone = true
        var quiet by mutableStateOf(false)
        try { look("new-since-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang) }
            val now = s.platform.now()
            runOnIdle { s.arrivals.since = listOf(Fresh(Title("Queen of Tears", "/q", "x/K"), Aired(10, 1, now - 3_600_000)), Fresh(Title("Dandadan", "/d", "x/K"), Aired(9, 1, now - 7_200_000)), Fresh(Title("Lovely Runner", "/l", "x/K"), Aired(13, 1, now - 9_000_000))) }
            waitForIdle(); onNodeWithText(tr("See them")).assertDoesNotExist()
            quiet = true; waitForIdle()
            onNodeWithText(tr("New since you were last here: {1}", counted(3, "episode"))).assertExists(); onNodeWithText("Queen of Tears, Dandadan, Lovely Runner").assertExists()
            if (lang == "en") { onNodeWithText(tr("See them")).performClick(); waitForIdle(); assertEquals(1, s.arrivals.seeing); assertTrue(s.arrivals.since.isEmpty()); assertEquals(Tab.Home, n.tab) }
        }) { s, n -> Box(Modifier.fillMaxSize()) { NewSince(s, n, quiet, Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) } } } finally { runBlocking { Lang.use("en") } }
    } }
    /** Sort what you've saved?: offered once on My list, for what there are three or more of; Make them makes the collection, filled, and saying so. On a computer, and a phone in Tamil. */
    @Test fun fillOffer() {
        for ((where, lang) in listOf("wide" to "en", "phone" to "ta")) runComposeUiTest {
            if (where == "phone") { area = 390.dp to 844.dp; phone = true } else area = 1280.dp to 820.dp
            try {
                look("fill-offer-$where-$lang", 0, { s, n ->
                    runBlocking { Lang.use(lang) }
                    runOnIdle { s.setPrefs { it.copy(media = Media.Anime) } }; waitForIdle()
                    runOnIdle { listOf("Frieren", "Dandadan", "Solo Leveling", "Blue Lock").forEachIndexed { i, x -> s.toggleSaved(Title(x, "/a$i", "x/HiAnime", type = "Anime")) }; s.toggleSaved(Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")) }
                    repeat(3) { Thread.sleep(60); waitForIdle() }
                    onNodeWithText(tr("Sort what you've saved?")).assertExists(); assertTrue(onAllNodesWithText(tr("Anime")).fetchSemanticsNodes().size >= 2, "Anime offered")
                    if (where == "wide") {
                        onNodeWithText(tr("Make them")).performClick(); repeat(3) { Thread.sleep(80); waitForIdle() }
                        val c = s.saved.collections.single(); assertEquals(FILL_ANIME, c.fill); assertEquals(4, c.items.size); assertTrue(s.prefs.fillOffered)
                        onNodeWithText(tr("Sort what you've saved?")).assertDoesNotExist()
                        runOnIdle { n.shelf = c.id }; repeat(3) { Thread.sleep(60); waitForIdle() }
                        onNodeWithText(tr("{1}, filling itself with {2}", counted(4, "title"), tr("Anime"))).assertExists(); onNodeWithText(tr("Fill it")).assertExists()
                    }
                }) { _, nav -> CompositionLocalProvider(LocalWide provides (where != "phone")) { Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
            } finally { runBlocking { Lang.use("en") } }
        }
    }
    /** On a phone My list's posters fill the row, three across, as a user found two with a gap beside them and names running past their posters. */
    @Test fun libraryFillsAPhone() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        val names = listOf("One", "Two", "Three", "Four")
        look("library-phone", 0, { s, _ ->
            runOnIdle { s.setPrefs { it.copy(names = Names.Below) }; names.forEachIndexed { i, x -> s.toggleSaved(Title(x, "/$i", "x/Kisskh", type = "AsianDrama")) } }; waitForIdle()
            val at = names.map { onAllNodesWithText(it)[0].getBoundsInRoot() }
            val first = at.filter { it.top == at.minOf { r -> r.top } }
            assertEquals(3, first.size, "three across: $at")
            assertTrue(first.maxOf { it.right } >= 390.dp - 20.dp - 1.dp, "the row reaches its end: $at")
        }) { _, n -> CompositionLocalProvider(LocalWide provides false) { LibraryScreen(n) } }
    }
    /** One's own themes: the maker (in the theme it makes, Advanced open), and Appearance's tiles and fonts. */
    @Test fun ownThemes() {
        val t = OwnTheme("t1", "Sakura", 0x2A1030, 0xFF7EB6, mute = 0x3A2040)
        val pale = OwnTheme("t2", "Paper", 0xF1F6E9, 0x0B7A57)
        for ((name, theme, code) in listOf(Triple("dark", t, "en"), Triple("light", pale, "ta"))) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true
            look("own-maker-$name-$code", 0, { s, n -> s.setPrefs { it.copy(room = Room.Custom, theme = theme, themes = listOf(t, pale), glassy = name == "dark", language = code) }; runBlocking { Lang.use(code) }; n.push(Screen.MakeTheme(theme.id)); waitForIdle() }) { s, n ->
                val look = n.draft ?: s.prefs
                remember(look) { Ink.use(look) }
                (n.stack.lastOrNull() as? Screen.MakeTheme)?.let { CompositionLocalProvider(LocalType provides rememberType()) { ThemeMaker(it, n) } }
            }
            System.getenv("LOOKS")?.let { dir -> onNode(hasScrollToIndexAction()).performScrollToIndex(7); waitForIdle()
                File(dir, "own-maker-$name-$code-low.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }
        runComposeUiTest {
            area = 390.dp to 900.dp; phone = true
            look("own-tiles", 0, { s, _ -> s.setPrefs { it.copy(room = Room.Custom, theme = t, themes = listOf(t, pale), glassy = true) }; Ink.use(s.prefs); waitForIdle() }) { s, n ->
                Column(Modifier.fillMaxSize().ground().padding(16.dp), Arrangement.spacedBy(14.dp)) { OwnThemeTiles(s.prefs, n); FontTiles(AppLetters.Rounded) {} }
            }
        }
        runBlocking { Lang.use("en") }; Ink.use(Prefs())
    }
    /** A finger along the hues or over the square leaves the colour where it let go (Discord #general: it went on flickering between two); a code typed is still taken. */
    @Test fun colourSwiped() = runComposeUiTest {
        var rgb by mutableStateOf(0x2F4A99L); var given = 0
        look("colour-swiped", 0, { _, _ ->
            mainClock.autoAdvance = false
            for (down in listOf(150.dp, 250.dp)) { // the square, the strip
                val before = rgb
                onRoot().performTouchInput { down(Offset(60.dp.toPx(), down.toPx())) }
                onRoot().performTouchInput { repeat(12) { moveBy(Offset(9.dp.toPx(), 0f)) } } // in one go: a move each frame
                onRoot().performTouchInput { up() }; repeat(5) { mainClock.advanceTimeByFrame() }
                assertTrue(rgb != before, "swiped at $down"); val left = rgb; val times = given
                repeat(30) { mainClock.advanceTimeByFrame() }
                assertEquals(left, rgb); assertEquals(times, given, "still changing after the finger went")
                onNode(hasSetTextAction()).assertTextContains(hexOf(left))
            }
            mainClock.autoAdvance = true
            onNode(hasSetTextAction()).performTextReplacement("#12AB34"); waitForIdle(); assertEquals(0x12AB34L, rgb)
        }) { _, _ -> Column(Modifier.width(360.dp)) { ColourPicker("Background", rgb, listOf(0x0B0C0FL)) { given++; rgb = it } } }
    }
    /** The app icons to choose from (Settings › Appearance › Theme): each drawn, the one in use ringed, a long language and a short one, a phone and wide. */
    @Test fun appIcons() {
        for ((code, wide) in listOf("en" to false, "ta" to false, "zh" to true)) runComposeUiTest {
            area = (if (wide) 900.dp else 360.dp) to 320.dp; phone = !wide
            look("app-icons-$code${if (wide) "-wide" else ""}", 0, { s, _ -> s.setPrefs { it.copy(app = it.app.copy(icon = AppIcon.Sunset), language = code) }; runBlocking { Lang.use(code) }; waitForIdle() }) { s, _ ->
                Column(Modifier.fillMaxSize().ground().padding(16.dp)) { AppIconTiles(s.prefs.appIcon) { x -> s.setPrefs { it.copy(app = it.app.copy(icon = x)) } } }
            }
            onNodeWithText(AppIcon.Ocean.label).performClick(); waitForIdle()
            onNode(hasText(AppIcon.Ocean.label).and(isSelected()), useUnmergedTree = false).assertExists()
        }
        runBlocking { Lang.use("en") }
    }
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
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CategoryTile("Movies") {}; CategoryTile("电视剧") {}; Chip("All", true) {}; Chip("Korean", false) {}; Button("Watch", Icons.play, Look.Primary) {}; Button("My list", Icons.plus) {} }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { PosterCard(t, 112.dp) {}; WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, null, 3, null), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 0, 0, 0, null, 4, null, newEpisode = true), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 9, 10, 0, null, 4, null, caughtUp = true), 206.dp, 0, Modifier, {}, {}) {} } } } } }
        Ink.use(Prefs()) }
    /** Categories: each with the picture of what it is about beside its name, in one row. */
    @Test fun categoryTiles() = runComposeUiTest { look("categories", 0) { _, _ -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (n in listOf("Asian Dramas", "Movies", "Anime", "Hollywood", "Short dramas")) CategoryTile(n) {} }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (n in listOf("Romance", "Horror", "Trending", "Documentaries", "综艺", "A-Z")) CategoryTile(n) {} }
    } } }
    @Test fun themes() { assertEquals(Room.Ink, Room.System.resolved(true)); assertEquals(Room.Light, Room.System.resolved(false)); Ink.use(Prefs(room = Room.Pink), night = true); assertFalse(Ink.light); Ink.use(Prefs(room = Room.Pink)); assertTrue(Ink.light); Ink.use(Prefs()) }
    @Test fun nuvioScreens() { runComposeUiTest { look("extensions-nuvio", 0, { s, _ -> runBlocking { fill(s); s.addNuvio("nuvio://n.b").join() } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.Nuvio) }, nav) } }
        runComposeUiTest { look("nuvio-list", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) NuvioScreen(remember { Screen.InNuvio(s.saved.nuvio[0].url) }, nav) } }
        runComposeUiTest { look("nuvio-scraper", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) ScraperScreen(remember { Screen.InScraper(s.saved.nuvio[0].url, "b") }, nav) } } }
    /** A Nuvio list's scrapers on a phone, one under another: held, one is dragged down and the arrows over it go up and down, not along. */
    @Test fun nuvioArrangePhone() = runComposeUiTest {
        area = 390.dp to 700.dp; phone = true; touch = true
        look("nuvio-arrange-phone", 0, { s, _ ->
            runBlocking { s.addNuvio("n.b").join() }
            repeat(4) { Thread.sleep(60); waitForIdle() }
            fun order() = s.saved.nuvio[0].pinned
            val a = onAllNodesWithText("AllAnime")[0]; val b1 = a.fetchSemanticsNode().boundsInRoot
            val below = onAllNodesWithText("UHDMovies")[0].fetchSemanticsNode().boundsInRoot.top - b1.top
            a.performTouchInput {
                down(center); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, below * 2.1f / 20)) }
                up()
            }
            waitForIdle()
            onNodeWithText(tr("Drag it anywhere, or use the arrows")).assertExists()
            onNodeWithContentDescription(tr("Move up")).assertExists()
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "nuvio-arranging-phone.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals("a", order().last(), order().toString())
            // The arrow up takes it back a place.
            onAllNodesWithText("AllAnime")[0].performTouchInput { longClick() }; waitForIdle()
            onNodeWithContentDescription(tr("Move up")).performClick(); waitForIdle()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(1, order().indexOf("a"), order().toString())
            // Held and let go, then dragged down in a touch of its own: it moves, the page doesn't scroll.
            onAllNodesWithText("AllAnime")[0].performTouchInput { longClick() }; waitForIdle()
            onAllNodesWithText("AllAnime")[0].performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, below * 1.1f / 20)) }; up() }; waitForIdle()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(2, order().indexOf("a"), order().toString())
        }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) CompositionLocalProvider(LocalWide provides false) { NuvioScreen(remember { Screen.InNuvio(s.saved.nuvio[0].url) }, nav) } }
    }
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
    /** Scrapers are asked best first, as they have done here; those the person put first before them; a stream held puts what gave it first or last. */
    @Test fun scrapersBestFirst() = runBlocking<Unit> {
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real { override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String =
            if (id == "c") """{"streams":[]}""" else """{"streams":[{"url":"https://h/$id.m3u8","quality":"1080p"}]}""" }, scope); s.start().join()
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join(); s.turnAll(s.saved.nuvio[0], true)
        val film = s.homeSources.first { it.addon != null }
        // Never asked: as the list has them.
        fun order() = runBlocking { s.scraperOrder(s.saved.nuvio[0].scrapers.map { s.saved.nuvio[0] to it }, "movie").map { it.second.id } }
        assertEquals(listOf("a", "b", "c"), order())
        repeat(2) { s.stopScrapers(); s.linksAsFound(Title("A film", "movie|tt1", film.id, type = "Movie"), "movie|tt1") { _, _ -> } }
        // "Off one" found nothing twice, UHDMovies streams twice: one never asked (AllAnime, for series alone) goes between them.
        var waited = 0; while (order() != listOf("b", "a", "c") && waited++ < 50) delay(40)
        assertEquals(listOf("b", "a", "c"), order())
        val t = s.scraperTallies(s.saved.nuvio[0]); assertEquals(2, t["c"]?.asked); assertEquals(0, t["c"]?.gave); assertEquals(2, t["b"]?.gave); assertNull(t["a"])
        // One of its streams played: counted, as most of all.
        s.streamPlayed(Stream("x", "https://h/b.m3u8", 1080, "M3U8", emptyMap(), false, from = "UHDMovies"), "Movie")
        waited = 0; while (s.scraperTallies(s.saved.nuvio[0])["b"]?.played != 1 && waited++ < 50) delay(40)
        assertEquals(1, s.scraperTallies(s.saved.nuvio[0])["b"]?.played)
        // Arranged: "Off one" moved to the top is the person's; the rest go as they have done.
        val l = s.saved.nuvio[0]; s.pinScrapers(l, listOf("b", "a", "c"), listOf("c", "b", "a"))
        assertEquals(listOf("c"), s.saved.nuvio[0].pinned); assertEquals(listOf("c", "b", "a"), order())
        // A refreshed list keeps them; back to the smart order, none.
        s.addNuvio("n.b").join(); assertEquals(listOf("c"), s.saved.nuvio[0].pinned)
        s.unpinScrapers(s.saved.nuvio[0]); assertEquals(listOf("b", "a", "c"), order())
        // Held, a stream puts what gave it first, or last; never both; and back.
        s.setPrefs { it.copy(playFirst = "RD+") }
        s.playFirst("UHDMovies", true); assertEquals("RD+, UHDMovies", s.prefs.playFirst); assertTrue(s.says("uhdmovies"))
        s.playFirst("UHDMovies", true, last = true); assertEquals("RD+", s.prefs.playFirst); assertEquals("UHDMovies", s.prefs.playLast); assertTrue(s.says("UHDMovies", last = true))
        s.playFirst("UHDMovies", false, last = true); assertEquals("", s.prefs.playLast); assertFalse(s.says("UHDMovies"))
        assertEquals(listOf(tr("Play {1} first", "UHDMovies"), tr("Play {1} last", "UHDMovies")), whose(s, Stream("x", "u", 0, "VIDEO", emptyMap(), false, from = "UHDMovies")).map { it.first })
        assertTrue(whose(s, Stream("x", "u", 0, "VIDEO", emptyMap(), false)).isEmpty())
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
        // The scrapers that are on are asked beside the add-ons, as Nuvio asks its own; to play, Nuvio's first, the add-ons' joining after.
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join(); s.addAddon("s.b").join(); asked.clear()
        val film = s.homeSources.first { it.addon != null && "Cinemeta" in it.name }; val m = Title("A film", "movie|tt1", film.id)
        val b = s.streams(m, "movie|tt1"); assertEquals(listOf("https://h/b.m3u8"), b.links.map { it.url }); assertFalse(b.more); assertEquals(listOf("nuvio"), asked)
        assertEquals(listOf("https://h/addon.mp4"), s.lateScrapers?.second?.links?.map { it.url })
        // Stremio put before Nuvio in Watch on: the add-ons' play, the scrapers' joining after.
        s.setPrefs { it.copy(watchOrder = listOf(STREMIO_ID, NUVIO_ID)) }
        assertEquals(listOf("https://h/addon.mp4"), s.streams(m, "movie|tt1").links.map { it.url }); assertEquals(listOf("https://h/b.m3u8"), s.lateScrapers?.second?.links?.map { it.url })
        s.setPrefs { it.copy(watchOrder = emptyList()) }; s.stopScrapers()
        // Which stream? hears each as it answers, a scraper's under its own name.
        val heard = ArrayList<Stream>(); s.linksAsFound(m, "movie|tt1") { l, _ -> l?.let { heard += it } }
        assertEquals(setOf("https://h/addon.mp4", "https://h/b.m3u8"), heard.map { it.url }.toSet()); assertTrue(heard.any { it.from == s.saved.nuvio[0].scrapers.first { x -> x.id == "b" }.name })
        // Watch on's Stremio lists the add-ons' alone, its Nuvio the scrapers' alone; Nuvio is first in it.
        val mf = m.copy(type = "Movie"); val (stremio, viaS) = assertNotNull(s.viaAddons(mf, "tt1")); val (nuvio, viaN) = assertNotNull(s.viaNuvio(mf, "tt1", "27205"))
        assertEquals(STREMIO_ID, stremio.id); assertEquals(NUVIO_ID, nuvio.id)
        assertEquals(listOf("https://h/addon.mp4"), s.linksAsFound(viaS, viaS.url) { _, _ -> }.links.map { it.url })
        assertEquals(listOf("https://h/b.m3u8"), s.linksAsFound(viaN, viaN.url) { _, _ -> }.links.map { it.url })
        assertEquals(listOf(NUVIO_ID, STREMIO_ID, "P/A"), s.inWatchOrder(listOf("P/A", STREMIO_ID, NUVIO_ID)) { it })
        // Arranged on one title's page: the person's order everywhere, the others they arranged before after it.
        s.arrangeWatch(listOf("P/A", STREMIO_ID)); assertEquals(listOf("P/A", STREMIO_ID, NUVIO_ID), s.inWatchOrder(listOf(NUVIO_ID, STREMIO_ID, "P/A")) { it })
        s.arrangeWatch(listOf(NUVIO_ID, "P/B")); assertEquals(listOf(NUVIO_ID, "P/B", "P/A", STREMIO_ID), s.prefs.watchOrder)
        // No scraper on: no Nuvio.
        s.turnAll(s.saved.nuvio[0], false); assertNull(s.viaNuvio(mf, "tt1", null))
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
        // Episode 1 played from B: B is remembered, and asked for episode 2 by itself; its own source isn't one to ask so.
        s.pickedFor(here, got.links[0], "P/B"); assertEquals("P/B", s.picked(here)?.from); asked.clear()
        assertEquals(listOf("B-link"), s.stillFrom(here, null, eps[1], false, "P/B")?.links?.map { it.url }); assertEquals(listOf("B"), asked)
        assertNull(s.stillFrom(here, null, eps[1], false, "P/A")); assertNull(s.stillFrom(here, null, eps[1], false, "P/Gone"))
        // One of its own played after: nothing to go back to.
        s.pickedFor(here, Stream("Own", "own-link", 720, "M3U8", emptyMap(), false), "P/A"); assertNull(s.picked(here)?.from)
        // What another source played by itself is asked first for the next episode; not for a website's title, whose own page comes first again...
        val web = MediaServer("site-w", ServerKind.Website, "films.example", "https://films.example/", site = SiteMap(works = true)); s.keepServer(web, null)
        val other = here.copy(name = "Another", url = "another"); val page = here.copy(url = "https://films.example/op", source = s.sources.first { it.server == "site-w" }.id)
        s.pickedFor(other, got.links[0], "P/B", chosen = false); assertEquals("P/B", s.pickedFrom(other))
        s.pickedFor(page, got.links[0], "P/B", chosen = false); assertEquals("P/B", s.picked(page)?.from); assertNull(s.pickedFrom(page))
        // ...unless the person picked that very stream; playing by itself after, it is still their pick.
        s.pickedFor(page, got.links[0], "P/B"); assertEquals("P/B", s.pickedFrom(page))
        s.pickedFor(page, got.links[0], "P/B", chosen = false); assertEquals("P/B", s.pickedFrom(page))
    }
    /**
     * Another source that tells its links at once but goes on looking long after (JustPlay, Telegram: Runner from Xperience found nothing
     * there): what it told by the time it is given is its answer, and it is told to stop.
     */
    @Test fun inOtherSourcesStillLooking() = runBlocking<Unit> {
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val stopped = ArrayList<String>()
        val s = Store(object : Platform by real { override suspend fun engine(request: String): String { val who = Regex("\"provider\":\"(\\w+)\"").find(request)?.groupValues?.get(1)
            return when {
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"A","hasMainPage":true,"sections":[],"lang":"en"},{"name":"B","hasMainPage":true,"sections":[],"lang":"en"}]}}"""
                "\"search\"" in request -> """{"id":1,"result":{"items":[{"name":"One Piece (1999)","url":"$who-op","type":"Anime","year":1999}]}}"""
                "stopLinks" in request -> { synchronized(stopped) { stopped += Regex("\"tell\":\"(\\w+)\"").find(request)!!.groupValues[1] }; """{"id":1,"result":{}}""" }
                "loadLinks" in request -> { val tell = Regex("\"tell\":\"(\\w+)\"").find(request)?.groupValues?.get(1)
                    if (tell != null) EngineEvents.onLink?.invoke(kotlinx.serialization.json.Json.parseToJsonElement("""{"tell":"$tell","link":{"name":"VidPlay","url":"$who-link","quality":720,"type":"M3U8"}}""") as kotlinx.serialization.json.JsonObject)
                    awaitCancellation() }
                "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"x","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"}]}}"""
                else -> real.engine(request) } } }, scope); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        s.lookInMs = 1_500
        val here = t.copy(source = "P/A")
        val got = s.elsewhere(here, null, eps[1], false); assertEquals(listOf("B-link"), got.links.map { it.url }); assertEquals("B  VidPlay", got.links[0].name)
        assertEquals(listOf("B-link"), s.stillFrom(here, null, eps[1], false, "P/B")?.links?.map { it.url })
        withTimeout(5_000) { while (synchronized(stopped) { stopped.size } < 2) delay(50) }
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
        }) { _, _ -> list = androidx.compose.foundation.lazy.rememberLazyListState()
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().scrollBar(list), list) { items(100) { Txt("Row $it", LocalType.current.body, Modifier.padding(16.dp)) } }
        } }
    /** In a wide window every page's scroll bar is at the window's right edge, not at the side of a column in the middle. */
    @Test fun scrollBarsAtTheEdge() {
        val pages: List<Pair<String, @Composable (Nav) -> Unit>> = listOf<Pair<String, @Composable (Nav) -> Unit>>(
            // Settings in one column; on a wide screen its list is at the side, its bar on the line between it and the page (whose bar is at the edge: each page below).
            "Settings" to { SettingsScreen(it, back = true) }, "Search" to { SearchScreen(it) }, "Home" to { HomeScreen(it) }, "Library" to { LibraryScreen(it) },
            "Downloads" to { DownloadsScreen(it) }, "Explore" to { ExploreScreen(it) }, "Extensions" to { ExtensionsScreen(Screen.Extensions(), it) },
            "Check sources" to { SourceCheckScreen(it) }, "Pick a source" to { SourcePicker(it) }, "Play a link" to { PlayLinkPage(it) }, "Which title" to { WhichTitlePage(remember { Screen.WhichTitle(t) }, it) }, "Me" to { ProfilePage(it) }, "Friends" to { FriendsPage(it) }, "What friends see" to { FriendsMePage(it) },
            "Edit profile" to { EditProfile(null, it) }, "Countries" to { LiveCountriesScreen(Screen.LiveCountries(), it) },
        ) + Part.entries.map { part -> part.word to @Composable { nav: Nav -> SettingPage(part, nav) } }
        val wrong = ArrayList<String>(); val checked = LinkedHashSet<String>()
        for ((name, page) in pages) runComposeUiTest { mainClock.autoAdvance = true
            val seen = HashMap<Any, Pair<androidx.compose.ui.layout.LayoutCoordinates, androidx.compose.foundation.gestures.ScrollableState>>(); scrollBarsAt = seen
            area = 1400.dp to 280.dp
            try { look("edge-" + name, 0, { s, _ -> runBlocking { fill(s) }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
                val across = onRoot().fetchSemanticsNode().size.width
                for ((c, st) in seen.values) if (c.isAttached && reachOf(st) != null) { checked += name; val r = c.boundsInWindow(); if (r.right < across - 1) wrong += "$name: ends at ${r.right} of $across" }
            }) { _, nav -> page(nav) } } finally { scrollBarsAt = null }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n")); println("scroll bars checked on: " + checked.joinToString())
    }
    /** A page that scrolls has one too, and it stays in sight where the person chose. */
    @Test fun scrollBarOfPage() = runComposeUiTest { mainClock.autoAdvance = true; lateinit var page: androidx.compose.foundation.ScrollState
        look("scrollbar-page", 0, { s, _ ->
            s.setPrefs { it.copy(scrollBars = true) }; waitForIdle()
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, 20f)); press(); moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .5f)); release() }; waitForIdle()
            assertTrue(page.value > page.maxValue / 4, "dragged to ${page.value} of ${page.maxValue}")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width / 2f, height / 2f)) }; mainClock.advanceTimeBy(3000); waitForIdle()
            // At rest: the thumb's line at the right edge, lighter than the ground, only while it is chosen.
            fun seen(): Boolean { val img = onRoot().captureToImage().asSkiaBitmap(); val x = img.width - (4.5f * density.density).toInt()
                return (0 until img.height).any { y -> ((img.getColor(x, y) shr 16) and 0xFF) > ((img.getColor(x - 30, y) shr 16) and 0xFF) + 20 } }
            assertTrue(seen(), "always shown")
            s.setPrefs { it.copy(scrollBars = false) }; mainClock.advanceTimeBy(3000); waitForIdle(); assertFalse(seen(), "hidden at rest")
            s.setPrefs { it.copy(scrollBars = true) }; mainClock.advanceTimeBy(3000); waitForIdle()
        }) { _, _ -> page = androidx.compose.foundation.rememberScrollState()
            Column(Modifier.fillMaxSize().scrolls(page)) { repeat(100) { Txt("Line $it", LocalType.current.body, Modifier.padding(16.dp)) } }
        } }
    /** A computer's Enter in the search: the search is made, and what was suggested goes and stays gone (it came back as the window gave the box its focus again). */
    @Test fun enterSearches() = runComposeUiTest { phone = true; area = 960.dp to 540.dp; look("search-enter", 0, { s, nav ->
        runBlocking { fill(s) }; s.searched("Teachers")
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        onNode(isFocused()).performTextInput("teach"); mainClock.advanceTimeBy(700); waitForIdle()
        onNodeWithText("Teachers").assertExists()
        onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        repeat(30) { mainClock.advanceTimeBy(100); waitForIdle() }
        assertEquals("teach", s.titles.run?.query)
        onNodeWithText("Teachers").assertDoesNotExist()
        // The box keeps the focus, so the window has nothing to give back to it; typing on brings the card back.
        onNode(hasSetTextAction() and isFocused()).assertExists()
        onNode(isFocused()).performTextInput("er"); mainClock.advanceTimeBy(700); waitForIdle()
        onNodeWithText("Teachers").assertExists()
    }) { _, nav -> SearchScreen(nav) } }
    @Test fun search() { runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); oneThread = true; look("search-pink", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { oneThread = true; look("search-empty", 0, { s, _ -> runBlocking { fill(s) }; for (x in listOf("庆余年", "Squid Game", "Teach You a Lesson")) s.searched(x) }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { oneThread = true; look("search-typed", 0, { s, nav -> runBlocking { fill(s) }; s.searched("teacher of the year"); s.opened(t.copy(name = "Teach Me Tonight"), eps[0]); nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teach You a Lesson").assertExists(); onNodeWithText("Keep watching").assertExists(); onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { oneThread = true; look("search-made", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teachers").performClick(); waitForIdle(); assertEquals("Teachers", nav.query.text.toString()); assertEquals("Teachers", s.saved.searches.first()); assertEquals("Teachers", s.titles.run?.query); onNodeWithText("Teacher's Pet").assertDoesNotExist() }) { _, nav -> SearchScreen(nav) } } }
}

/** TMDB as a film's series asks it: Fast Five in The Fast and the Furious Collection (ten films, listed newest first), and the Marvel keyword's films. */
private fun seriesTmdb(url: String): String {
    val films = listOf("The Fast and the Furious" to 2001, "2 Fast 2 Furious" to 2003, "The Fast and the Furious: Tokyo Drift" to 2006, "Fast & Furious" to 2009, "Fast Five" to 2011,
        "Fast & Furious 6" to 2013, "Furious 7" to 2015, "The Fate of the Furious" to 2017, "F9" to 2021, "Fast X" to 2023)
    fun part(i: Int) = """{"id":${51490 + i},"title":"${films[i].first}","release_date":"${films[i].second}-05-01","poster_path":"/f$i.jpg","vote_count":100}"""
    val marvel = listOf("Iron Man" to 2008, "Thor" to 2011, "The Avengers" to 2012)
    return when {
        "/movie/51494" in url -> """{"id":51494,"title":"Fast Five","backdrop_path":"/five-wide.jpg","vote_average":7.3,"vote_count":9000,"belongs_to_collection":{"id":9485,"name":"The Fast and the Furious Collection","poster_path":"/c.jpg","backdrop_path":"/cb.jpg"},"keywords":{"keywords":[{"id":1}]}}"""
        "/collection/9485" in url -> """{"id":9485,"name":"The Fast and the Furious Collection","poster_path":"/c.jpg","backdrop_path":"/cb.jpg","parts":[${films.indices.reversed().joinToString(",") { part(it) }}]}"""
        "/search/collection" in url -> """{"results":[{"id":9485,"name":"The Fast and the Furious Collection","poster_path":"/c.jpg"},{"id":1,"name":"Fast Getaway Collection","poster_path":"/g.jpg"}]}"""
        "/discover/movie" in url && "with_keywords=180547" in url -> """{"total_pages":1,"results":[${marvel.withIndex().joinToString(",") { (i, m) -> """{"id":${100 + i},"title":"${m.first}","release_date":"${m.second}-04-30","poster_path":"/m$i.jpg"}""" }}]}"""
        else -> "{}"
    }
}

/** A guide (XMLTV) of the guided playlist's channels, from three hours ago for a day, its programmes named by the channel and the hour. */
private fun guideXml(): String {
    val from = System.currentTimeMillis() / 1_800_000L * 1_800_000L - 3 * 3_600_000L
    fun at(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC))
    val shows = mapOf("cnn" to listOf("Newsroom", "World Report", "Inside Politics"), "bloomberg" to listOf("Markets Today", "Bloomberg Surveillance"), "stars" to listOf("Space Cadets", "Bedtime Tales", "Tiny Farm"),
        "scripps" to listOf("Morning Rush", "Evening Edition"), "aje" to listOf("Inside Story", "The Stream", "Witness"))
    return buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
        append("<channel id=\"cnn\"><display-name>CNN HD</display-name></channel><channel id=\"bloomberg\"><display-name>Bloomberg TV+ HD</display-name></channel>")
        append("<channel id=\"stars\"><display-name>Little Stars</display-name></channel><channel id=\"scripps\"><display-name>Scripps</display-name></channel><channel id=\"aje\"><display-name>Al Jazeera</display-name></channel>\n")
        for ((id, names) in shows) { var t = from; var i = 0
            while (t < from + 27 * 3_600_000L) { val len = if (i % 3 == 0) 3_600_000L else 1_800_000L
                append("<programme start=\"${at(t)}\" stop=\"${at(t + len)}\" channel=\"$id\"><title>${names[i % names.size]}</title>${if (i % 2 == 0) "<sub-title>Episode ${i + 1}</sub-title>" else ""}<desc>What happens in ${names[i % names.size]}, part ${i + 1}: the day's stories, then the weather.</desc></programme>\n")
                t += len; i++ } }
        append("</tv>\n")
    }
}

/** Down a phone's planner to its week, below the fold on a small one. */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.toWeek() {
    onNode(hasScrollToNodeAction() and SemanticsMatcher("goes up and down") { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) }).performScrollToNode(hasText(tr("This week")))
    waitForIdle()
}

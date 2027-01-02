package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The whole app as on a computer, unseen: DESK=<source> [FIND=<title>] plays it and leaves pictures in /tmp/looks. */
@OptIn(ExperimentalTestApi::class)
class DesktopLive {
    /** A real website looked at as it is added, in the Mac's browser out of sight: SITE=https://… prints each step and what was found. */
    @Test fun looksAtSite() {
        val address = System.getenv("SITE") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slsite"), File("../engine-desktop/lib").canonicalFile, scope)
        val map = runBlocking(Dispatchers.Main) { lookAtSite(platform, platform.dom!!, address, { emptyList() }) { step, s -> println("SITE ${step.word}: ${s.state} ${s.note.orEmpty()}") } }
        println("SITE map signIn=${map.signIn} works=${map.works} walled=${map.walled} rows=${map.rows.size} search=${map.search} kind=${map.kind}"); map.rows.forEach { println("SITE row ${it.name} ${it.url} ${it.choices.size}") }
        // Atsumaru's API: its rows, a title's chapters (SITETITLE, else its first row's first), a chapter's pages and the first's first bytes.
        if (map.api == AtsuSite.API) runBlocking(Dispatchers.Main) {
            val shelf = AtsuShelf(platform, MediaServer("live", ServerKind.Website, "live", address, site = map))
            val rows = shelf.rows(); rows.forEach { r -> println("SITE got ${r.name}: ${r.items.size} ${r.items.take(3).map { it.name }}") }
            println("SITE search: ${shelf.search("solo leveling").take(5).map { it.name }}")
            val t = System.getenv("SITETITLE")?.let { Title("?", it, "live") } ?: rows.first().items.first()
            val d = shelf.details(t)
            println("SITE details ${d.title.name} status=${d.status} chapters=${d.episodes.size} groups=${d.episodes.mapNotNull { it.dub }.distinct()} first=${d.episodes.firstOrNull()?.label} last=${d.episodes.lastOrNull()?.label} ids=${d.ids}")
            val pages = shelf.chapterPages(d.episodes.last().data)
            val a = runCatching { platform.send(pages.first().url, mapOf("Referer" to "$address"), null, "GET") }.getOrNull()
            println("SITE pages ${pages.size} first ${pages.first().url} -> ${a?.code} ${a?.type} ${a?.bytes?.size}")
        }
        // Read through its API: a row of each kind, a series' and a film's details, and their files (their first bytes asked for).
        if (map.api == TrpcSite.API) runBlocking(Dispatchers.Main) {
            val shelf = TrpcShelf(platform, MediaServer("live", ServerKind.Website, "live", address, site = map)) { Streams(emptyList(), emptyList()) }
            shelf.rows().forEach { r -> println("SITE got ${r.name}: ${r.items.size} ${r.items.take(3).map { it.name + " " + it.url }}") }
            shelf.categories().forEach { c -> println("SITE category ${c.name}: ${c.filters.first().options.size} first ${shelf.categoryPage(c, emptyMap(), "", 1).items.size}") }
            println("SITE search: ${shelf.search("time").map { it.name + " " + it.type }}")
            val series = shelf.rows().first().items.first(); val film = shelf.page(map.rows.first { it.url.endsWith("/movies") }.url, 1).items.first()
            for (t in listOf(series, film)) {
                val d = shelf.details(t)
                println("SITE details ${d.title.name} ${d.title.type} status=${d.status} episodes=${d.episodes.size} first=${d.episodes.firstOrNull()?.let { it.label + " " + it.data }} plot=${d.plot?.take(40)}")
                for (s in shelf.streams(d.episodes.firstOrNull()?.data ?: d.movieData!!).links) {
                    val a = runCatching { platform.send(s.url, s.headers + ("Range" to "bytes=0-1023"), null, "GET") }.getOrNull()
                    println("SITE stream ${s.name} q${s.quality} ${s.type} ${s.url.take(120)} -> ${a?.code} ${a?.type} ${a?.bytes?.size}")
                }
            }
        }
    }
    /** One page of a website as it comes and as it is after its scripts (SITEPAGE=https://…): the titles read from each; the pages kept in /tmp/sitepage-*.html. */
    @Test fun sitePage() {
        val url = System.getenv("SITEPAGE") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slsite"), File("../engine-desktop/lib").canonicalFile, scope)
        for (loaded in listOf(false, true)) {
            val t = System.currentTimeMillis(); val html = runBlocking(Dispatchers.Main) { readPage(platform, url, loaded) }
            File("/tmp/sitepage-${hostIn(url)}-$loaded.html").writeText(html.orEmpty())
            println("SITEPAGE loaded=$loaded ${html?.length} in ${System.currentTimeMillis() - t} ms walled=${SiteWalls.has(url)}")
            if (html != null) { println("SITEPAGE groups ${SiteReader.groups(platform.dom!!, html, url).map { "${it.heading}:${it.cards.size}" }}"); println("SITEPAGE titles ${SiteReader.titlesIn(platform.dom!!, html, url, few = true).take(6).map { it.name + " " + it.url }}") }
        }
        scope.cancel()
    }
    /** A website's title read as the app reads it (SITETITLE=https://… page, SITE=its site): its episodes printed, and the first's streams. */
    @Test fun siteTitle() {
        val page = System.getenv("SITETITLE") ?: return
        val address = System.getenv("SITE") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slsite"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) { store.start().join() }
        val map = runBlocking(Dispatchers.Main) { lookAtSite(platform, platform.dom!!, address, { emptyList() }) { _, _ -> } }
        val shelf = if (map.api == AnimeZoneSite.API) AnimeZoneShelf(platform, MediaServer("live", ServerKind.Website, "live", address, site = map), store.websites::playersOn) else WebsiteShelf(platform, MediaServer("live", ServerKind.Website, "live", address, site = map), platform.dom!!) { url -> store.websites.streamsOn(url) }
        val d = runBlocking(Dispatchers.Main) { shelf.details(Title("?", page, "live")) }
        println("SITETITLE ${d.title.name} type=${d.title.type} episodes=${d.episodes.size} movie=${d.movieData}")
        d.episodes.forEach { println("SITETITLE ep s${it.season} e${it.number} ${it.label} ${it.data}") }
        (d.episodes.firstOrNull()?.data ?: d.movieData)?.let { u -> runBlocking(Dispatchers.Main) { runCatching { shelf.streams(u) } }.let { r ->
            r.exceptionOrNull()?.let { println("SITETITLE streams failed: ${it.message}") }
            r.getOrNull()?.links?.forEach { println("SITETITLE stream ${it.name} q${it.quality} ${it.url.take(140)}") } } }
        scope.cancel()
    }
    /** A website's title page asked for its videos as it is played (SITEPLAY=https://…): each stream printed, and whether it answers. */
    @Test fun sitePlays() {
        val address = System.getenv("SITEPLAY") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slsite"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) { store.start().join() }
        val got = runBlocking(Dispatchers.Main) { runCatching { store.websites.streamsOn(address) } }
        got.exceptionOrNull()?.let { println("SITEPLAY failed: ${it::class.simpleName} ${it.message}") }
        for (s in got.getOrNull()?.links.orEmpty()) {
            val answer = runBlocking { runCatching { platform.send(s.url, s.headers, null, "GET") }.getOrNull() }
            println("SITEPLAY ${s.name} q${s.quality} ${s.type} ${s.url.take(160)} headers=${s.headers.keys} -> ${answer?.code} ${answer?.text?.take(80)?.replace('\n', ' ')}")
            // A playlist followed to its first piece: the video itself comes, not only its list.
            var at = s.url; var text = answer?.text.orEmpty()
            for (n in 1..3) {
                if (!text.startsWith("#EXTM3U")) break
                at = resolveAddress(at, text.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: break) ?: break
                val a = runBlocking { runCatching { platform.send(at, s.headers, null, "GET") }.getOrNull() }
                val list = a?.bytes?.take(7)?.toByteArray()?.decodeToString() == "#EXTM3U"; text = if (list) a!!.text else ""
                println("SITEPLAY   leads to ${a?.code} ${a?.bytes?.size} bytes ${if (list) "a list of ${text.lines().count { it.startsWith("#EXTINF") }} pieces" else "a piece, first bytes ${a?.bytes?.take(4)}"}")
            }
        }
        scope.cancel()
    }
    /** One player's page caught on out of sight (CATCHON=https://… [CATCHREF=its site's page]): what was caught. */
    @Test fun catchesOn() {
        val address = System.getenv("CATCHON") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slsite"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) { store.start().join() }
        val got = runBlocking(Dispatchers.Main) { store.websites.catchOn(address, System.getenv("CATCHREF"), 20_000) }
        println("CATCHON ${got.size} caught")
        got.forEach { println("CATCHON q${it.quality} ${it.url.take(180)} headers=${it.headers.keys}") }
        scope.cancel()
    }
    /**
     * Live TV's channels gone through as a television's, in the real player: SURF=<a folder with a saved.json that has a playlist> [SURFTO=<its .m3u's
     * lines to go by, 8>]. Each change says how long until the picture, the longest the window's thread was held up, and what it cost.
     */
    @Test fun surfs() {
        val dir = File(System.getenv("SURF") ?: return); val times = System.getenv("SURFTO")?.toInt() ?: 8
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join(); store.setPrefs { it.copy(lookAsked = true, orders = it.orders.copy(surfDesk = true)) }; store.languagesChosen(); store.live.start() }
        for (i in 0 until 600) { if (!store.live.loading && store.live.channels.isNotEmpty()) break; Thread.sleep(100) }
        println("SURF ${store.live.channels.size} channels")
        val worst = java.util.concurrent.atomic.AtomicLong(); var on = true
        Thread { while (on) { val t = System.nanoTime(); javax.swing.SwingUtilities.invokeLater { val l = (System.nanoTime() - t) / 1_000_000; worst.accumulateAndGet(l, ::maxOf) }; Thread.sleep(15) } }.apply { isDaemon = true }.start()
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        runComposeUiTest {
            val nav = Nav(); val list = store.live.channels.take(40)
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) { PlayerLayer(nav, true) } } }
            mainClock.autoAdvance = false
            fun run(ms: Int, until: () -> Boolean = { false }): Boolean { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { if (until()) return true; mainClock.advanceTimeByFrame(); Thread.sleep(16) }; return false }
            fun shot(n: String) = runCatching { File(dir, "looks").mkdirs(); javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "looks/$n.png")) }
            runOnIdle { store.live.open(list[0], nav, list) }
            run(150); shot("surf0-opening"); run(500); shot("surf0-0.6s")
            run(8000) { platform.shownNow()?.showing == true }; run(3000)
            for (i in 1..times) {
                worst.set(0); val cpu = os.processCpuTime; val t = System.currentTimeMillis(); val old = platform.shownNow()
                onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }
                run(250); shot("surf$i-opening"); run(350); shot("surf$i-0.6s")
                val shown = run(9000) { platform.shownNow().let { it !== old && it?.showing == true } }; val took = System.currentTimeMillis() - t; val held = worst.get(); val spent = (os.processCpuTime - cpu) / 1_000_000
                worst.set(0); val c2 = os.processCpuTime; run(2500); shot("surf$i-after")
                println("SURF $i ${(nav.stack.last() as Screen.Play).episodes[0].data.substringAfterLast('/').take(16)}: ${if (shown) "picture after $took ms" else "no picture"}, held up $held ms, cpu $spent ms; then in 2.5 s held up ${worst.get()} ms, cpu ${(os.processCpuTime - c2) / 1_000_000} ms")
            }
            platform.shownNow()?.release()
        }
        on = false; scope.cancel()
    }
    @Test fun plays() {
        val plugin = System.getenv("DESK") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sldesk")
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        if (store.saved.installed.none { it.info.internalName == plugin }) { main { store.accept(parseLink("streamlah://install?repo=https%3A%2F%2Fraw.githubusercontent.com%2FLatrixz%2Fcloudstream-asian%2Fmain%2Frepo.json&plugin=$plugin")!!) }; val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 60_000) Thread.sleep(200) }
        println("DESK installed ${store.saved.installed.map { it.info.internalName }} notice ${store.notice}")
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
        val t = main { (store.search(src, System.getenv("FIND") ?: "love")?.items ?: error("nothing")).first() }
        val d = main { store.details(t) }; println("DESK ${t.name} episodes ${d.episodes.size}")
        val play = if (d.episodes.isEmpty()) Screen.Play(t, listOf(Episode(t.name, null, null, d.movieData!!, null, null, null)), 0, 0, d.background) else Screen.Play(t, queue(d.episodes, d.episodes[0]), 0, 60_000, d.background)
        runComposeUiTest {
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) { PlayerScreen(play, nav) } } }
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/$n.png")) }
            mainClock.autoAdvance = false
            val from = System.currentTimeMillis(); var shown = 0L; var last = ""
            fun player() = platform.shownNow()
            for (i in 0 until 600) { mainClock.advanceTimeByFrame(); Thread.sleep(50); val p = player(); if (shown == 0L && p?.showing == true) { shown = System.currentTimeMillis() - from; println("DESK showing after $shown ms") }; val now = "${p?.failure} ${p?.subtitleTracks?.map { it.label + it.on }}"; if (now != last) { last = now; println("DESK $now dead ${p?.deadSubtitles}") }; if (i == 100) shot("desk0"); if (shown > 0 && System.currentTimeMillis() - from > shown + 6000) break }
            shot("desk1"); player()?.let { println("DESK at ${it.positionMs} of ${it.durationMs} going ${it.going} h ${it.height} heights ${it.heights} shape ${it.shape}"); it.frame?.let { f -> File("/tmp/looks/deskframe.png").writeBytes(f.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) } }
            onRoot().performMouseInput { moveTo(center); moveBy(androidx.compose.ui.geometry.Offset(5f, 5f)) }
            repeat(10) { mainClock.advanceTimeByFrame(); Thread.sleep(30) }; shot("desk2")
            fun run(ms: Int) { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(20) } }
            val p = player()!!; fun state(n: String) = println("DESK $n: going ${p.going} playing ${p.playing} at ${p.positionMs} sound ${platform.sound} full ${platform.full}")
            fun key(k: androidx.compose.ui.input.key.Key, n: String, ms: Int = 1200) { onRoot().performKeyInput { pressKey(k) }; run(ms); state(n) }
            state("before"); key(androidx.compose.ui.input.key.Key.Spacebar, "space"); key(androidx.compose.ui.input.key.Key.Spacebar, "space"); key(androidx.compose.ui.input.key.Key.DirectionRight, "right", 2500); key(androidx.compose.ui.input.key.Key.M, "m"); key(androidx.compose.ui.input.key.Key.M, "m"); key(androidx.compose.ui.input.key.Key.DirectionDown, "down"); key(androidx.compose.ui.input.key.Key.F, "f"); key(androidx.compose.ui.input.key.Key.F, "f")
            onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("click"); onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("click")
            onRoot().performMouseInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("double"); run(5000); shot("desk3")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(300f, 300f)); scroll(-3f) }; run(700); state("wheel"); shot("desk4")
            // Another size, where there are several.
            if (p.heights.isNotEmpty()) { p.selectHeight(p.heights.last()); run(5000); println("DESK size ${p.height} of ${p.heights} at ${p.positionMs}") }
            player()?.release()
        }
        scope.cancel()
    }

    /** PARTYHOST=<file>: plays a KissKH title with a party open, its code and place written to the file; does what PARTYHOST.do says. */
    @Test fun hosts() {
        val out = File(System.getenv("PARTYHOST") ?: return); val todo = File(out.path + ".do"); todo.delete()
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/sldesk"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == "Kisskh" && s in it.sources } }
        val t = main { store.search(src, System.getenv("FIND") ?: "Ang Mutya ng Section E - The Muse")!!.items.first() }
        val d = main { store.details(t) }
        main { store.party.start("Mac", 20) }
        val play = Screen.Play(t, queue(d.episodes, d.episodes[0]), 0, 60_000, d.background)
        runComposeUiTest {
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) { Box(Modifier.size(1000.dp, 700.dp).background(Ink.base)) { PlayerScreen(play, nav) } } }
            mainClock.autoAdvance = false
            val end = System.currentTimeMillis() + 280_000; var tell = 0L
            while (System.currentTimeMillis() < end) {
                mainClock.advanceTimeByFrame(); Thread.sleep(16)
                if (todo.exists()) { val w = todo.readText().trim(); todo.delete(); val p = platform.shownNow(); when { w == "end" -> break; w == "right" -> onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; w == "pause" -> p?.pause(); w == "play" -> if (p?.going == false) p.toggle(); w.startsWith("seek") -> p?.seekTo(w.substringAfter(' ').toLong()); w.startsWith("say") -> store.party.say(w.substringAfter(' ')) } }
                if (System.currentTimeMillis() - tell > 500) { tell = System.currentTimeMillis(); val p = platform.shownNow(); out.writeText("${store.party.code} at ${p?.positionMs} going ${p?.going} t ${System.currentTimeMillis()} media ${store.party.room?.media?.label} members ${store.party.room?.members?.map { it.name + " " + it.watching + " " + it.ready }} chat ${store.party.log.map { it.toString() }}") }
            }
            main { store.party.leave() }; platform.shownNow()?.release()
        }
        scope.cancel()
    }

    /** OWN=<an extension's file>: its own settings, as they are drawn and pressed. */
    @Test fun ownSettings() {
        val file = System.getenv("OWN") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slown"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun ask(m: String, p: String) = runBlocking { platform.engine("""{"id":1,"method":"$m","params":$p}""") }
        println("OWN " + ask("loadPlugin", """{"path":"$file"}""").take(400)); println("OWN " + ask("openSettings", """{"path":"$file"}""").take(200))
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) { Box(Modifier.size(1000.dp, 700.dp).background(Ink.base)) { platform.own.shown?.let { OwnScreen(platform.own, it, Modifier) } } } }
            fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            fun shot(x: String) = javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/own-$x.png"))
            fun tree(x: String) = File("/tmp/looks/own-$x.json").writeText(platform.own.shown?.windows?.lastOrNull().toString())
            run(2500); println("OWN tree ${platform.own.shown?.windows?.lastOrNull().toString().take(3000)}"); shot("1"); tree("1")
            System.getenv("OWNPRESS")?.split('|')?.forEachIndexed { i, w -> if (w.startsWith("<wait:")) run(w.removePrefix("<wait:").removeSuffix(">").toInt()) else if (w.startsWith("<off:")) { platform.own.act(switchBy(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w.removePrefix("<off:").removeSuffix(">"))!!, "check", kotlinx.serialization.json.JsonPrimitive(false)) } else if (w.startsWith("<type:")) { val root = platform.own.shown!!.windows.last()["root"].toString(); val id = Regex("\\{\"id\":(\\d+),\"kind\":\"field\"").find(root)!!.groupValues[1].toInt(); platform.own.act(id, "text", kotlinx.serialization.json.JsonPrimitive(w.removePrefix("<type:").removeSuffix(">"))) } else if (w == "<back>") platform.own.close() else runCatching { platform.own.act(pressable(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w)!!, "click") }.onFailure { println("OWN no $w") }; run(1500); shot("${i + 2}"); tree("${i + 2}"); println("OWN after $w: ${platform.own.shown?.windows?.size} ${store.notice}") }
            platform.own.close(); run(3500); println("OWN closed ${platform.own.shown == null}")
        }
        scope.cancel()
    }

    /**
     * PREFS=<extension file> [PREFSPRESS=a|b, what to press to reach a switch] [PREFSSAVE=what saves]: its settings as sync
     * sets them while the engine runs. The first switch of its own screen is turned, which says in what store and key it keeps it; that is set back as sync does (setExtensionPrefs, then
     * reloadPlugin), and the screen opened again shows it so.
     */
    @Test fun syncedPrefs() {
        val file = System.getenv("PREFS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/slprefs").apply { deleteRecursively() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun ask(m: String, p: String) = runBlocking { platform.engine("""{"id":1,"method":"$m","params":$p}""") }
        fun all(x: kotlinx.serialization.json.JsonObject): List<kotlinx.serialization.json.JsonObject> = listOf(x) + (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().flatMap { all(it as kotlinx.serialization.json.JsonObject) }
        fun switches() = platform.own.shown?.windows.orEmpty().flatMap { all(it["root"] as kotlinx.serialization.json.JsonObject) }.filter { (it["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.content in setOf("switch", "checkbox") }
        fun checked(o: kotlinx.serialization.json.JsonObject) = (o["checked"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        fun id(o: kotlinx.serialization.json.JsonObject) = (o["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt()
        println("PREFS " + ask("loadPlugin", """{"path":"$file"}""").take(200))
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true)) { Box(Modifier.size(1000.dp, 700.dp)) { platform.own.shown?.let { OwnScreen(platform.own, it, Modifier) } } } }
            fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            fun press(w: String) { var t = 0; while (t++ < 200 && platform.own.shown?.windows?.lastOrNull()?.let { pressable(it["root"] as kotlinx.serialization.json.JsonObject, w) } == null) run(50); platform.own.act(pressable(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w)!!, "click"); run(1500) }
            fun open() { println("PREFS " + ask("openSettings", """{"path":"$file"}""").take(120)); run(1500); System.getenv("PREFSPRESS")?.split('|')?.forEach(::press); var t = 0; while (t++ < 300 && switches().isEmpty()) run(50); File("/tmp/looks").mkdirs(); File("/tmp/looks/prefs-tree.json").writeText(platform.own.shown?.windows.toString()) }
            open()
            val first = switches().first(); val was = checked(first)
            val before = runBlocking { platform.extensionPrefs() }!!
            platform.own.act(id(first), "check", kotlinx.serialization.json.JsonPrimitive(!was)); run(1500)
            println("PREFS turned: ${checked(switches().first())}")
            System.getenv("PREFSSAVE")?.let { while ((platform.own.shown?.windows?.size ?: 0) > 1 && platform.own.shown?.windows?.last()?.let { w -> pressable(w["root"] as kotlinx.serialization.json.JsonObject, it) } == null) { platform.own.close(); run(1200) }; press(it) }
            platform.own.close(); run(2500)
            val after = runBlocking { platform.extensionPrefs() }!!
            val changed = after.flatMap { (store, m) -> m.filter { (k, v) -> before[store]?.get(k) != v }.map { (k, v) -> Triple(store, k, v) } }
            println("PREFS switch was $was; changed $changed")
            // A screen may save all it shows at once: the switch is the one that now holds the other value.
            val (store, key, _) = changed.single { it.third == "b:${!was}" }
            val back = "b:$was"
            assertTrue(runBlocking { platform.setExtensionPrefs(store, mapOf(key to back)) }, "the running engine took it")
            assertEquals(back, runBlocking { platform.extensionPrefs() }!![store]?.get(key))
            assertFalse(File(dir, "engine-prefs-waiting.json").let { it.exists() && it.readText().isNotEmpty() }, "nothing waits for a start")
            println("PREFS reload " + ask("reloadPlugin", """{"path":"$file"}""").take(120))
            open()
            val now = checked(switches().first())
            println("PREFS reopened: switch $now")
            assertEquals(was, now)
            platform.own.close(); run(1500)
        }
        scope.cancel()
    }

    /** The switch in the smallest part that holds [words] and a switch. */
    private fun switchBy(o: kotlinx.serialization.json.JsonObject, words: String): Int? {
        fun kids(x: kotlinx.serialization.json.JsonObject) = (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { it as kotlinx.serialization.json.JsonObject }
        fun all(x: kotlinx.serialization.json.JsonObject): List<kotlinx.serialization.json.JsonObject> = listOf(x) + kids(x).flatMap(::all)
        fun kind(x: kotlinx.serialization.json.JsonObject) = (x["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        fun find(x: kotlinx.serialization.json.JsonObject): Int? {
            kids(x).forEach { c -> find(c)?.let { return it } }
            val below = all(x)
            val sw = below.firstOrNull { kind(it) in setOf("switch", "checkbox") } ?: return null
            return if (below.any { (it["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content == words }) (sw["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt() else null
        }
        return find(o)
    }

    /** The first node one presses for [words]: one that can be tapped, with them in or under it. */
    private fun pressable(o: kotlinx.serialization.json.JsonObject, words: String): Int? {
        fun has(x: kotlinx.serialization.json.JsonObject): Boolean = listOf("text", "label").any { (x[it] as? kotlinx.serialization.json.JsonPrimitive)?.content?.contains(words) == true } || (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().any { has(it as kotlinx.serialization.json.JsonObject) }
        fun find(x: kotlinx.serialization.json.JsonObject): Int? {
            (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { c -> find(c as kotlinx.serialization.json.JsonObject)?.let { return it } }
            return if ((x["tappable"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" && has(x)) (x["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt() else null
        }
        return find(o)
    }

    /** RACE=<source installed> FIND=<title>: how long until its first stream shows by itself, and with the soonest taking over ([race]), in the player. */
    @Test fun raced() {
        val plugin = System.getenv("RACE") ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); val platform = DesktopPlatform(File("/tmp/sldesk"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        runBlocking(Dispatchers.Main) {
            store.start().join()
            val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
            val t = store.search(src, System.getenv("FIND"))!!.items.let { a -> a.firstOrNull { it.name == System.getenv("FIND") } ?: a.first() }; val d = store.details(t)
            val all = ArrayList<Stream>()
            store.linksAsFound(t, if (d.episodes.isEmpty()) d.movieData!! else d.episodes[0].data) { l, _ -> if (l != null) all += l }
            val asked = RaceFor(1080, host = store.worked::hostRecord); val list = ranked(all, 1080)
            for ((n, first) in list.distinctBy(::serverOf).take(12).withIndex()) for (with in listOf(false, true)) {
                val links = listOf(first) + list.filter { it !== first }
                val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/sldesk/check"), 0, false, relay = { u, h, o, a -> engineRelay(platform::engine, u, h, o, a) }); p.size(1280, 720); p.look(Prefs(volume = 0))
                val from = System.currentTimeMillis(); fun ms() = System.currentTimeMillis() - from
                var on = 0; val out = HashSet<Int>(); p.open(first, emptyList(), 0, false, 1080, links); var said = ""
                if (with) repeat(RACE_TURNS) { race(platform, on, out, asked, RACE_SWITCH_MS, { links }, p)?.let { to -> out += on; on = to; said += " → ${links[to].name} at ${ms()}"; p.open(links[to], emptyList(), 0, false, 1080, links) } }
                while (ms() < 30_000 && !p.showing && p.failure == null) kotlinx.coroutines.delay(50)
                println("RACE $n ${if (with) "raced" else "alone"} ${first.name}: ${if (p.showing) "shows" else "nothing (${p.failure})"} at ${ms()} ms$said")
                p.release(); kotlinx.coroutines.delay(400)
            }
        }
        scope.cancel()
    }

    /** LINKS=<source> FIND=a|b [LINKSREPO=<its repo.json>, to install it from]: what its links are, when each came, and what their servers say. */
    @Test fun links() {
        val plugin = System.getenv("LINKS") ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); val platform = DesktopPlatform(File("/tmp/sldesk"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) {
            store.start().join()
            System.getenv("LINKSREPO")?.takeIf { store.saved.installed.none { it.info.internalName == plugin } }?.let { repo ->
                store.accept(parseLink("streamlah://install?repo=${java.net.URLEncoder.encode(repo, "UTF-8")}&plugin=$plugin")!!)
                val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 120_000) kotlinx.coroutines.delay(200)
            }
            val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
            for (q in System.getenv("FIND").split('|')) runCatching {
                val t = store.search(src, q)!!.items.let { a -> a.firstOrNull { it.name == q } ?: a.first() }; val d = store.details(t); println("LINKS == ${t.name} ${d.episodes.size} ${t.url} ${d.episodes.map { e -> "${e.number}:${e.name}" }.let { l -> l.take(12) + "…" + l.drop(96).take(6) + "…" + l.drop(264).take(6) + "…" + l.takeLast(6) }}")
                val t0 = System.currentTimeMillis(); var heard = 0
                val got = store.linksAsFound(t, if (d.episodes.isEmpty()) d.movieData!! else d.episodes[0].data) { l, _ -> if (l != null) println("LINKS heard ${++heard} at ${System.currentTimeMillis() - t0} ms: ${l.name}") }
                println("LINKS took ${System.currentTimeMillis() - t0}, ${got.links.size} links")
                for (l in got.links) { println("LINKS ${l.name} ${l.quality} ${l.type} ${l.url} ${l.headers} ${platform.reach(l)}") }
                for (x in got.subtitles) println("LINKS subtitle ${x.lang} ${x.kind} ${x.url} ${x.headers} of=${x.of}")
                // LINKSHEAD=1: as the download panel finds them, too.
                if (System.getenv("LINKSHEAD") != null) {
                    val e0 = if (d.episodes.isEmpty()) d.movieData!! else d.episodes[0].data
                    val soon = store.linksSoon(t, e0); println("LINKS panel soon ${soon.links.size} links, ${soon.subtitles.size} subtitles")
                    for (w in listOf(0, 1080, 720, 480)) { val s = ranked(soon.links.filter { it.type == "VIDEO" && !it.torrent && it.url.startsWith("http") }, w, sound = soundsOf(store.prefs), files = -1).firstOrNull()
                        println("LINKS panel $w -> ${s?.name} ${s?.type} inside ${s?.let { kotlinx.coroutines.withTimeoutOrNull(20_000) { platform.streamHead(it, 2_000_000) } }?.let(::mkvSubtitles)}") }
                }
                // LINKSHEAD=1: the subtitles inside each, from its first 2 MB, as the download panel reads them.
                if (System.getenv("LINKSHEAD") != null) for (l in got.links) { val t1 = System.currentTimeMillis(); val h = platform.streamHead(l, 2_000_000); println("LINKS head ${l.name}: ${h?.size} bytes in ${System.currentTimeMillis() - t1} ms, inside ${h?.let(::mkvSubtitles)}") }
                // LINKSPLAY=1: each played in the desktop's player, how long it took to show and what it said.
                if (System.getenv("LINKSPLAY") != null) {
                    System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
                    for (l in got.links) {
                        val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/sldesk/check"), 0, false, relay = { u, h, o, a -> engineRelay(platform::engine, u, h, o, a) }); p.size(1280, 720); p.look(Prefs(volume = 0))
                        val from = System.currentTimeMillis(); p.open(l, emptyList(), 0, false, 0, got.links)
                        var known = 0L
                        while (System.currentTimeMillis() - from < 60_000 && !p.showing && p.failure == null) { kotlinx.coroutines.delay(100); if (known == 0L && (p.durationMs > 0 || p.bufferedMs > 0)) known = System.currentTimeMillis() - from }
                        println("PLAY ${l.name} | ${if (p.showing) "shows" else if (p.failure != null) "fails ${p.failure}" else "nothing"} after ${System.currentTimeMillis() - from} ms, length known at $known ms")
                        p.release(); kotlinx.coroutines.delay(500)
                    }
                }
            }.onFailure { println("LINKS failed $q $it") }
        }
        scope.cancel()
    }

    /** A TVBox link's titles (BOXPLAY=https://… FIND=title,title): how long each is looked for, and each service's stream takes to show in the desktop's player. */
    @Test fun boxPlays() {
        val at = System.getenv("BOXPLAY") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); val dir = File("/tmp/slbox").also { it.mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
        runBlocking(Dispatchers.Main) {
            fun shelf(boxes: List<BoxService>) = TvBoxShelf(platform, MediaServer("site-t", ServerKind.Website, "TVBox", at, site = SiteMap(works = true, api = TvBox.API, rows = TvBox.rows(at), boxes = boxes)))
            val boxes = TvBox.at(platform, at)!!; val s = shelf(boxes)
            suspend fun <T> timed(what: String, f: suspend () -> T): T { val t = System.currentTimeMillis(); return f().also { println("BOX $what ${System.currentTimeMillis() - t} ms") } }
            for (q in (System.getenv("FIND") ?: "愤怒的小鸟3").split(',')) {
                val t = timed("search $q") { s.search(q) }.first(); val d = timed("details ${t.name}") { s.details(t) }.also { kotlinx.coroutines.delay(4000) }
                val links = timed("streams") { s.streams(d.movieData ?: d.episodes.first().data) }.links.filter { l -> System.getenv("ONLY")?.let { l.name == it } != false }
                for (l in links) {
                    val reached = System.currentTimeMillis().let { a -> platform.reach(l); System.currentTimeMillis() - a }
                    val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/slbox/check"), 0, false, relay = { u, h, o, a -> engineRelay(platform::engine, u, h, o, a) }); p.size(1280, 720); p.look(Prefs(volume = 0))
                    val from = System.currentTimeMillis(); p.open(l, emptyList(), 0, false, 0, links)
                    while (System.currentTimeMillis() - from < 20_000 && !p.showing && p.failure == null) kotlinx.coroutines.delay(50)
                    println("BOX PLAY ${l.waits} ${l.name} ${hostOf(l.url)} | ${if (p.showing) "shows" else "no ${p.failure}"} after ${System.currentTimeMillis() - from} ms, reach $reached ms, ${p.durationMs / 60000} min")
                    p.release()
                }
            }
        }
        scope.cancel()
    }

    /** CARD=1: CS Asian's card, on a phone and in a window. */
    @Test fun card() {
        if (System.getenv("CARD") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slown"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        for ((n, w, h) in listOf(Triple("phone", 402, 874), Triple("small", 360, 780), Triple("low", 800, 380), Triple("wide", 1100, 720))) runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides (n != "phone")) { Box(Modifier.size(w.dp, h.dp).background(Ink.base)) { SupportCard { } } } }
            mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < 4000) { mainClock.advanceTimeByFrame(); Thread.sleep(16) }
            javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/card-$n.png"))
        }
        scope.cancel()
    }

    /** DESKLOOK=1: the first screen, and moving about a home with the arrows. */
    @Test fun looks() {
        if (System.getenv("DESKLOOK") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        coil3.SingletonImageLoader.setSafe { c -> coil3.ImageLoader.Builder(c).build() }
        for ((n, dir) in listOf("new" to File("/tmp/sldesk-new").also { it.deleteRecursively() }, "home" to File("/tmp/sldesk"))) {
            val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
            runBlocking(Dispatchers.Main) { store.start().join() }
            runComposeUiTest {
                setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1.4f)) { Box(Modifier.size(1230.dp, 720.dp)) { App(store) } } }
                fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
                fun shot(x: String) = javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/mac-$n-$x.png"))
                fun focused() = onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { it.boundsInRoot.toString() }
                run(9000); shot("0"); println("LOOK $n ${focused()}")
                platform.keyed = true
                for ((k, d) in listOf("down" to androidx.compose.ui.focus.FocusDirection.Down, "down" to androidx.compose.ui.focus.FocusDirection.Down, "right" to androidx.compose.ui.focus.FocusDirection.Right, "left" to androidx.compose.ui.focus.FocusDirection.Left, "left" to androidx.compose.ui.focus.FocusDirection.Left, "down" to androidx.compose.ui.focus.FocusDirection.Down)) { runOnIdle { platform.onArrow?.invoke(d) }; run(500); println("LOOK $n $k ${focused()}") }
                shot("1")
            }
        }
        scope.cancel()
    }
}

package com.streamlah

import androidx.compose.foundation.text.input.TextFieldState
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.test.*

/**
 * The phone as a remote (Remote.kt): a phone and a TV on one line, what one asks and the other does.
 * REMOTE_E2E=http://127.0.0.1:8798 (npx wrangler dev --port 8798 --local in remote/) has them talk over the real relay; otherwise over one like it.
 */
class RemoteTest {
    private val scope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }.asCoroutineDispatcher())
    @AfterTest fun over() { scope.cancel() }

    /** As worker.js: passes on what is sealed, and says who comes, goes and is near. */
    private class Relay {
        class On(val line: String, val role: String, val id: String, val net: String, val text: (String) -> Unit, val end: (Int) -> Unit)
        var deaf = false; val all = ArrayList<On>(); val passed = ArrayList<String>()
        @Synchronized fun join(url: String, net: String, text: (String) -> Unit, end: (Int) -> Unit): Socket {
            val (line, role, id) = Regex("/v1/lines/([0-9a-f]{32})/ws\\?as=(screen|phone)&me=([A-Za-z0-9._-]{4,80})$").find(url)!!.destructured
            val me = On(line, role, id, net, text, end)
            all.removeAll { it.line == line && it.role == role && it.id == id }
            others(me).forEach { o -> text(sees(o, me)); o.text(sees(me, o)) }; all += me
            return object : Socket {
                override fun send(text: String) { synchronized(this@Relay) {
                    if (text == ".") { me.text("."); return }
                    val m = Json.parseToJsonElement(text).jsonObject; passed += text
                    if (deaf) return; others(me).filter { it.id == m.word("to") }.forEach { it.text(buildJsonObject { put("t", "m"); put("from", id); put("near", it.net == net); put("b", m.word("b")) }.toString()) }
                } }
                override fun close() { synchronized(this@Relay) { if (all.remove(me)) others(me).forEach { it.text("""{"t":"out","id":"$id"}""") } } }
            }
        }
        private fun others(me: On) = all.filter { it.line == me.line && it.role != me.role }
        private fun sees(who: On, by: On) = """{"t":"in","id":"${who.id}","near":${who.net == by.net}}"""
    }
    private inner class Device(real: Platform, val relay: Relay, override val isTv: Boolean, var net: String) : Platform by real {
        val files = HashMap<String, String>(); val pressed = ArrayList<RemoteKey>(); var level = .5f
        override val hasWindow = false; override val hasTouch = !isTv; override val deviceName = if (isTv) "Android TV · Streamlah · Bravia" else "Pixel 9"
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override fun nudgeVolume(by: Float): Float { level = (level + by).coerceIn(0f, 1f); return level }
        override fun press(key: RemoteKey) { pressed += key }
        /** Only where a test wants it: both are this one computer, so any phone could come to it. */
        var doors = false
        override fun openDoor(answer: suspend (String) -> String?) = if (doors) openNearDoor(answer) else null
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = if (E2E != null) real.socket(url, onText, onEnd) else relay.join(url, net, onText, onEnd)
        private val real = real
        /** The web: one list, with one extension. */
        override suspend fun fetch(url: String): String = when (url) { "https://l/repo.json" -> """{"name":"L","pluginLists":["https://l/plugins.json"]}"""; "https://l/plugins.json" -> """[{"internalName":"Kisskh","name":"Kisskh","url":"https://l/k.cs3","version":1,"status":1,"language":"en"}]"""; else -> throw Exception("HTTP 404") }
        override suspend fun follow(url: String) = url to fetch(url)
        override suspend fun download(url: String, name: String) = "/disk/plugins/$name"
        override suspend fun engine(request: String) = """{"id":1,"result":{"providers":[{"name":"Kisskh Asia","hasMainPage":true,"sections":[]}]}}"""
        override fun fileThere(path: String) = true
    }
    private class Video : Player {
        override var positionMs = 0L; override val durationMs = 1_400_000L; override val bufferedMs = 0L; override var playing = true; override val buffering = false
        override var ended = false; override val failure: Failure? = null; override val height = 1080; override var showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() { playing = !playing }; override fun pause() { playing = false }; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = listOf(Track("1", "English", "en", true), Track("2", "Bahasa Melayu", "ms", false)); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override suspend fun subtitleFile(): String? = null
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private class Page(override val shown: Screen.Play) : RemotePlayer {
        override val its = Video(); override val offered: Streams? = null; override val chosen = 0; override val failed: String? = null; override val loading = false
        var sub: String? = "none"; var wentTo = -1; var two: String? = null; var into: String? = null
        override val seconds get() = listOf(Triple("f1", "Korean", two == "f1")); override val second get() = if (two == "f1") "Korean" else null; override fun subtitleTwo(id: String?) { two = id }
        override val translates get() = !shown.unkept; override val translating get() = if (into != null) .4f else null; override fun translateTwo(to: String) { into = to }
        override fun turn() = its.toggle(); override fun moveTo(ms: Long) = its.seekTo(ms); override fun episode(i: Int) { wentTo = i }; override fun chooseStream(i: Int) {}; override fun subtitle(id: String?) { sub = id }; override fun audio(id: String) {}
    }
    /** The TV's window: what is put on opens a page with a video at once, as the player's does. */
    private class Stage(val host: RemoteHost) : RemoteStage {
        val opened = ArrayList<Screen.Play>(); var page: Page? = null; var asked: Triple<String, () -> Unit, () -> Unit>? = null; var homes = 0
        override fun play(s: Screen.Play) { page?.let(host::detach); opened += s; page = Page(s).also(host::attach) }
        override fun stop() { page?.let(host::detach); page = null }
        override fun home() { homes++ }; override fun search() {}
        override var canBack = false
        override fun ask(title: String, note: String, yes: () -> Unit, no: () -> Unit): () -> Unit { val a = Triple(title, yes, no); asked = a; return { if (asked === a) asked = null } }
    }
    private fun show(name: String, n: Int = 3) = Title(name, "https://k/$name", "src", null, null, "TvSeries", 2024).let { t -> t to (1..n).map { Episode("Part $it", 1, it, "$name-$it", null, null, null) } }
    private inner class Two(near: Boolean = true) {
        val relay = Relay(); val desk = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val tvd = Device(desk, relay, true, "home"); val phd = Device(desk, relay, false, if (near) "home" else "away")
        val tv = Store(tvd, scope); val ph = Store(phd, scope)
        val host = RemoteHost(tv, E2E ?: REMOTE_SERVER); val hand = RemoteControl(ph, E2E ?: REMOTE_SERVER); val stage = Stage(host)
        init { host.stage = stage }
    }
    private suspend fun <T> on(f: suspend () -> T): T = withContext(scope.coroutineContext) { f() }
    private suspend fun until(what: String, ms: Long = 8000, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!on { f() }) { if (System.currentTimeMillis() > end) fail("not: $what"); delay(20) } }
    /** A phone let in by the code on the TV, as scanned. */
    private suspend fun Two.joined(secret: Boolean = true): RemoteLive {
        on { host.shown(true); host.pair() }; val o = on { host.offer!! }
        if (secret) assertNull(on { hand.add(o.first, o.second) })
        on { hand.look() }
        until("the TV is here") { hand.live.isNotEmpty() }
        return on { hand.live.values.single() }
    }
    private fun ask(ph: Store, name: String, i: Int = 0, at: Long = 0, hushed: Boolean = false): RemoteAsk { val (t, e) = show(name)
        return RemoteAsk(Screen.Play(t, e, i, at), PartyMedia(name, "Kisskh", t.url, token(e[i].data), 2024, season = 1, episode = i + 1), hushed) }

    @Test fun links() {
        val l = parseLink(remoteLink("123456", "abc")); assertEquals(Gives.Remote, l?.gives); assertNull(parseLink("streamlah://remote?code=12&k=x"))
        val code = "k1-secret"; assertEquals(32, syncRoom(code).length); assertEquals(32, syncRemoteKey(code).size)
        assertNotEquals(syncRoom(code), sha256("streamlah-remote-key|$code").take(32)); assertNotEquals(pairRoom("123456"), pairRoom("123457"))
    }
    @Test fun kept() {
        val s = RemoteScreen("a".repeat(32), "me", newRemoteKey(), "Bravia", true, 5); val all = mapOf(s.room to s)
        val sent = remoteEntries(all).mapValues { it.value.toString() }
        assertEquals(all, remotesWith(emptyMap(), sent)); assertEquals(all, remotesWith(all, remoteEntries(mapOf(s.room to s.copy(name = "Old", at = 4)))))
        assertEquals("Den", remotesWith(all, remoteEntries(mapOf(s.room to s.copy(name = "Den", at = 6)))).values.single().name)
        assertTrue(remotesWith(all, mapOf(remoteKey(s.room) to "")).isEmpty()); assertTrue(remotesWith(emptyMap(), mapOf(remoteKey(s.room) to "{}", "SLR|x" to "no")).isEmpty())
    }
    /** Scanned: in at once; the digits alone: someone at the TV says yes; wrong digits: nothing there. What the relay passes on tells nothing. */
    @Test fun lettingIn() = runBlocking<Unit> { with(Two()) {
        val l = joined(); assertEquals("Bravia", l.name); assertTrue(l.tv); assertTrue(l.near)
        until("the code goes") { host.offer == null }
        assertEquals(1, on { host.kept.phones.size }); assertEquals(1, on { ph.saved.remotes.size }); assertTrue(relay.passed.none { "Bravia" in it || "Pixel" in it })
        on { host.pair() }; val o = on { host.offer!! }
        val adding = scope.async { hand.add(o.first) }
        until("the TV asks") { stage.asked != null }; on { stage.asked!!.third() }
        assertEquals("It wasn't let in on that screen", adding.await()); assertEquals(1, on { host.kept.phones.size })
        // The phone gives up: its question leaves the TV, the code stays for another try.
        on { stage.asked = null }; val again = scope.async { hand.add(o.first) }
        until("the TV asks again") { stage.asked != null }; again.cancel(); until("the question goes") { stage.asked == null }; assertNotNull(on { host.offer })
        // Removed on the TV: off the phone's list of what is here, and it can't come back.
        on { host.remove(host.kept.phones.single()) }; until("gone") { hand.live.isEmpty() }
        assertTrue(on { host.kept.phones.isEmpty() })
    } }
    @Test fun controls() = runBlocking<Unit> { with(Two()) {
        val l = joined(); on { stage.play(show("Frieren").let { (t, e) -> Screen.Play(t, e, 1, 0) }); hand.take(l.key) }
        until("what plays is told") { hand.now?.title == "Frieren" && hand.now?.going == true }
        assertEquals(1_400_000L, on { hand.now!!.dur }); assertEquals(3, on { hand.now!!.words("eps").size })
        val page = on { stage.page!! }
        on { hand.say("toggle") }; until("paused") { !page.its.playing && hand.now?.going == false }
        on { hand.say("seek") { put("ms", 600_000) } }; until("moved") { page.its.positionMs == 600_000L && abs(hand.now!!.position(ph.platform.now()) - 600_000) < 1000 }
        on { hand.say("sub") { put("id", "") } }; until("subtitles off") { page.sub == null }
        // Subtitle 2: what it can be, picked, off, and Subtitle 1 translated for it into a language there is.
        until("Subtitle 2 is told of") { hand.now!!.tracks("subs2").singleOrNull()?.second == "Korean" }; assertNull(on { hand.now!!.play!!.word("sub2") })
        on { hand.say("sub2") { put("id", "f1") } }; until("Subtitle 2 on") { page.two == "f1" && hand.now?.play?.word("sub2") == "Korean" }
        on { hand.say("sub2") { put("id", "") } }; until("Subtitle 2 off") { page.two == null }
        on { hand.say("into") { put("to", "nonsense") } }; on { hand.say("into") { put("to", "ms") } }; until("translating") { page.into == "ms" && hand.now?.play?.real("into") == .4 }
        // The episodes, asked for: their numbers and names.
        on { hand.askEpisodes(-1) }; until("episodes") { hand.episodes?.list?.size == 3 }
        on { hand.episodes!! }.let { e -> assertEquals("Frieren", e.title); assertEquals(listOf("1", "2", "3"), e.list.map { it.number }); assertEquals("Part 2", e.list[1].name) }
        on { hand.say("go") { put("i", 2) } }; until("the next") { page.wentTo == 2 }; on { hand.say("go") { put("i", 99) } }
        on { hand.say("volume") { put("v", .8f) } }; until("louder") { abs(tvd.level - .8f) < .02f }
        on { hand.press(RemoteKey.Down); hand.press(RemoteKey.Ok); hand.press(RemoteKey.Back) }; until("keys") { tvd.pressed.size >= 2 }; delay(200)
        assertEquals(listOf(RemoteKey.Down, RemoteKey.Ok), on { tvd.pressed.toList() }, "Back at the first page would close the app"); assertEquals(2, on { page.wentTo })
        on { hand.press(RemoteKey.Home) }; until("home") { stage.homes == 1 }
        // The Menu key, told of by a screen that knows it.
        assertTrue(on { hand.now!!.menu }); on { hand.press(RemoteKey.Menu) }; until("its menu") { tvd.pressed.last() == RemoteKey.Menu }
        // Pressed faster than the screen answers, each goes on from the one before; silenced, and as loud again.
        on { hand.volume(.5f); hand.louder(.05f); hand.louder(.05f); hand.louder(.05f) }; until("three steps louder") { abs(tvd.level - .65f) < .02f }
        until("its own word again") { hand.loud == null && abs((hand.now?.volume ?: 0f) - .65f) < .02f }
        on { hand.mute() }; until("silent") { tvd.level == 0f }; on { hand.mute() }; until("as loud again") { abs(tvd.level - .65f) < .02f }
        on { repeat(30) { hand.louder(.05f) } }; until("no louder than all") { tvd.level == 1f }
        try {
            on { RemoteTyping.tv = TextFieldState("fri") }; until("a field is there") { hand.now?.typing == "fri" }
            on { hand.say("text") { put("text", "frieren") } }; until("typed") { RemoteTyping.tv!!.text.toString() == "frieren" }
        } finally { on { RemoteTyping.tv = null } }
        // Turned off on the TV: nobody controls it.
        on { host.allow(false) }; until("off") { hand.live.isEmpty() }; on { hand.say("toggle") }; delay(200); assertFalse(page.its.playing)
        // On again: found again by itself.
        on { host.allow(true) }; until("back") { hand.now != null }
    } }
    /** A long show of two seasons, with much said of each episode: a page at a time, each small enough for the relay (remote/rules.js, MAX_MESSAGE). */
    @Test fun episodePages() { val two = Two(); val s = two.tv
        val t = Title("Black Clover", "https://k/b", "src", null, null, "TvSeries", 2017); val all = (1..170).map { Episode("பிசாசின் இதயம் $it", if (it <= 102) 1 else 2, if (it <= 102) it else it - 102, "d$it", null, null, null) }
        s.putLooks(t, Store.Looks(1, all.associate { (it.season!! to it.number!!) to EpisodeLook(it.name, "https://image.tmdb.org/t/p/w300/${"x".repeat(27)}$it.jpg", "ஒரு நீண்ட கதை ".repeat(40)) }))
        val pages = episodePages(all); assertEquals(listOf(50, 52, 50, 18).sum(), pages.sumOf { it.size }); assertTrue(pages.all { p -> p.map { all[it].season }.distinct().size == 1 })
        for (p in pages.indices) { val o = s.remoteEpisodes(Screen.Play(t, all, 120, 0), pages, p); assertTrue(sealWith(ByteArray(32), o.toString()).length < 46 * 1024, "page $p")
            val got = remotePagesOf(o); assertEquals(pages[p], got.list.map { it.at }); assertTrue(got.several); assertTrue(got.list.all { it.picture != null && it.name != null }) } }
    /** Said once: what the relay (or one listening) kept and says again does nothing. */
    @Test fun saidAgain() = runBlocking<Unit> { if (E2E != null) return@runBlocking; with(Two()) {
        val l = joined(); on { stage.play(show("Frieren").let { (t, e) -> Screen.Play(t, e, 0, 0) }); hand.take(l.key) }; until("plays") { hand.now?.play != null }
        relay.passed.clear(); on { hand.say("toggle") }; until("paused") { !stage.page!!.its.playing }
        val kept = relay.passed.first { it.contains("screen") }; val from = relay.all.first { it.role == "phone" }
        relay.all.first { it.role == "screen" && it.line == from.line }.text(buildJsonObject { put("t", "m"); put("from", from.id); put("near", true); put("b", Json.parseToJsonElement(kept).jsonObject.word("b")) }.toString())
        delay(300); assertFalse(stage.page!!.its.playing)
    } }
    /** What is chosen plays, asks first where the TV says so, or waits for the end; without a source it says so. */
    @Test fun choosing() = runBlocking<Unit> { with(Two()) {
        val l = joined()
        on { hand.play(ask(ph, "Alone"), l.key) }; assertEquals(RemoteStep.Finding, on { hand.now!!.step }); until("nowhere") { hand.now?.step == RemoteStep.Missing }; assertTrue(stage.opened.isEmpty())
        on { stage.play(show("Frieren").let { (t, e) -> Screen.Play(t, e, 0, 0) }) }
        on { hand.play(ask(ph, "Later"), l.key, later = true) }; until("waits") { host.next?.media?.title == "Later" && hand.now?.next?.startsWith("Later") == true }; assertEquals("Frieren", stage.page!!.shown.title.name)
        on { hand.say("unqueue") }; until("not next") { host.next == null }; assertFalse(on { host.ended() })
        on { host.askFirst(true); hand.play(ask(ph, "Now"), l.key) }; until("asks") { stage.asked != null && hand.now?.step == RemoteStep.Asking }
        on { stage.asked!!.third() }; until("no") { hand.now?.step == RemoteStep.Declined }; assertEquals("Frieren", stage.page!!.shown.title.name)
        on { hand.stop() }; until("stopped") { stage.page == null && hand.now?.play == null }
    } }
    /** Its extension isn't on the TV: added from the phone's list, then it plays; one for later is added while the other plays. Not where the TV says no, nor for a private title. */
    @Test fun addsTheSource() = runBlocking<Unit> {
        fun Two.theirs(name: String, hushed: Boolean = false) = ask(ph, name, hushed = hushed).let { RemoteAsk(it.play, it.media.copy(source = "Kisskh Asia", repo = "https://l/repo.json", plugin = "Kisskh"), hushed) }
        with(Two()) { val l = joined(); on { hand.play(theirs("Reply"), l.key) }; until("added and played") { stage.opened.singleOrNull()?.title?.name == "Reply" }; assertEquals(listOf("Kisskh"), on { tv.saved.installed.map { it.info.internalName } }) }
        with(Two()) { val l = joined(); on { stage.play(show("Frieren").let { (t, e) -> Screen.Play(t, e, 0, 0) }); hand.play(theirs("Reply"), l.key, later = true) }
            until("added while it waits") { tv.sources.any { it.name == "Kisskh Asia" } }; assertEquals(1, stage.opened.size); assertTrue(on { host.ended() }); until("its turn") { stage.opened.last().title.name == "Reply" } }
        with(Two()) { val l = joined(); on { host.addMissing(false); hand.play(theirs("Reply"), l.key) }; until("missing") { hand.now?.step == RemoteStep.Missing }; assertTrue(on { tv.saved.installed.isEmpty() }) }
    }
    /** The TV's line drops just as a title is chosen: it is said again once it is back, and only once. */
    @Test fun saidWhileGone() = runBlocking<Unit> { if (E2E != null) return@runBlocking; with(Two()) {
        val l = joined(); on { stage.play(show("Frieren").let { (t, e) -> Screen.Play(t, e, 0, 0) }) }; relay.deaf = true
        on { hand.play(ask(ph, "Later"), l.key, later = true) }; delay(200); assertNull(host.next)
        on { host.shown(false) }; relay.deaf = false; on { host.shown(true) }
        until("heard after all") { host.next?.media?.title == "Later" }; until("told") { hand.now?.next != null }
        on { hand.say("unqueue") }; until("not next") { host.next == null }; on { host.shown(false); host.shown(true) }; until("back") { hand.now?.play != null }; delay(300); assertNull(host.next)
    } }
    /** The controller closed, then another title chosen, while the line is still open: the screen knows the phone again (it said bye). */
    @Test fun againAfterLeaving() = runBlocking<Unit> { with(Two()) {
        val l = joined(); on { hand.play(ask(ph, "First"), l.key) }; until("answered") { (hand.now?.step ?: RemoteStep.Finding) != RemoteStep.Finding }
        repeat(2) { on { hand.leave() }; delay(300); assertTrue(on { host.here.isEmpty() }, "it said bye"); assertTrue(on { hand.live.isNotEmpty() }, "its line is open")
            on { hand.play(ask(ph, "Again"), l.key) }; until("answered again") { hand.now?.step == RemoteStep.Missing }; assertEquals(1, on { host.here.size }) }
        // The same by the remote alone, without a title.
        on { hand.leave() }; delay(300); on { hand.take(l.key) }; until("known again") { host.here.size == 1 }; on { hand.press(RemoteKey.Down) }; until("its keys are heard") { tvd.pressed.isNotEmpty() }
    } }
    /** A screen taken off the phone's list takes the phone off its own; one that isn't open then, once it is. */
    @Test fun leavesTheScreen() = runBlocking<Unit> { with(Two()) {
        joined(); assertEquals(1, on { host.list.size })
        on { hand.remove(hand.rows.single()) }; until("off the TV's list") { host.kept.phones.isEmpty() }; until("known to be") { ph.remoteHost.kept.leaving.isEmpty() }
        assertTrue(on { hand.rows.isEmpty() }); assertTrue(on { ph.saved.remotes.isEmpty() })
        val l = joined(); on { hand.take(l.key); host.shown(false) }; until("the TV is closed") { hand.live.isEmpty() }
        on { hand.remove(hand.rows.single()) }; delay(300); assertEquals(1, on { host.kept.phones.size }); assertEquals(1, on { ph.remoteHost.kept.leaving.size })
        on { host.shown(true) }; until("told once it opens") { host.kept.phones.isEmpty() && ph.remoteHost.kept.leaving.isEmpty() }
    } }
    /** Added again without being removed first: once on the TV, and still its remote. */
    @Test fun addedAgain() = runBlocking<Unit> { with(Two()) {
        joined(); on { ph.keepRemote(ph.saved.remotes.values.single().copy(called = "Den")) }; val was = on { host.kept.phones.single().id }
        joined(); until("the first goes") { host.kept.phones.size == 1 && host.kept.phones.single().id != was }
        until("still here") { hand.rows.singleOrNull()?.live != null }; assertEquals("Den", on { hand.rows.single().name })
        on { hand.take(hand.rows.single().key!!); hand.press(RemoteKey.Down) }; until("its keys are heard") { tvd.pressed.isNotEmpty() }
    } }
    /** Each may be called something else on the other, and stays so when it comes back; empty: its own name again. */
    @Test fun calledOtherwise() = runBlocking<Unit> { with(Two()) {
        val l = joined(); val p = on { host.kept.phones.single() }; assertEquals("Pixel 9", on { host.nameOf(p) })
        on { host.rename(p.id, " Mum's phone ") }; on { hand.take(l.key); hand.leave(); hand.take(l.key) }; until("here by it") { host.here == listOf("Mum's phone") }
        assertEquals("Mum's phone", on { host.nameOf(host.kept.phones.single()) }); on { host.rename(p.id, "") }; assertEquals("Pixel 9", on { host.nameOf(host.kept.phones.single()) })
        on { ph.keepRemote(ph.saved.remotes.values.single().copy(called = "Den")) }; assertEquals("Den", on { hand.rows.single().name }); assertEquals("Den", on { hand.now!!.name }); assertEquals("Bravia", on { hand.now!!.said })
    } }
    /** On one sync: by the names given there, at once; added with a code too, one phone and one screen; removed on the phone, gone from the TV till let in with a code. */
    @Test fun onOneSync() = runBlocking<Unit> { if (E2E != null) return@runBlocking; with(Two()) {
        synced(Profile("markmark12", "Mark", createdAt = 1)); there(); val me = on { ph.sync.state.device }; val its = on { tv.sync.state.device }
        assertEquals(listOf(me), on { host.list.map { it.id } }); on { tv.sync.rename(me, "Mark's iPhone"); ph.sync.rename(its, "Mark's Laptop") }
        assertEquals("Mark's iPhone", on { host.nameOf(host.list.single()) }); assertEquals("Mark's Laptop", on { hand.rows.single().name })
        on { host.pair() }; val o = on { host.offer!! }; assertNull(on { hand.add(o.first, o.second) }); until("over both") { hand.live.size == 2 && host.kept.phones.single().dev.isNotEmpty() }
        assertEquals("Mark's iPhone", on { host.nameOf(host.list.single()) }); assertEquals(1, on { hand.rows.size }); assertEquals("Mark's Laptop", on { hand.rows.single().name }); assertTrue(on { hand.mine(hand.rows.single().key!!) })
        on { hand.remove(hand.rows.single()) }; until("gone from both") { host.list.isEmpty() && hand.rows.isEmpty() }; assertEquals(setOf(me), on { host.kept.away })
        on { host.pair() }; val again = on { host.offer!! }; assertNull(on { hand.add(again.first, again.second) }); until("let in again") { hand.rows.singleOrNull()?.live != null && host.list.size == 1 }; assertTrue(on { host.kept.away.isEmpty() })
        // Taken off the sync: off the list with it.
        on { hand.leave() }; val n = on { host.kept.seen.size }; on { host.stillSynced(emptySet()) }; assertEquals(n, on { host.kept.seen.size }, "the server gave no answer"); on { host.stillSynced(setOf(its)) }; assertTrue(on { host.kept.seen.isEmpty() })
    } }
    /** The screen forgot the phone without a word: greeted again, and told again. */
    @Test fun forgotten() = runBlocking<Unit> { if (E2E != null) return@runBlocking; with(Two()) {
        val l = joined(); relay.deaf = true; on { hand.play(ask(ph, "Lost"), l.key) }; delay(500); relay.deaf = false
        until("told again", 12_000) { hand.now?.step == RemoteStep.Missing }
    } }
    /** What plays on the TV, gone on with on a phone that is open and controls nothing: asked there first, its extension added, the TV playing on until the phone does. */
    @Test fun toThePhone() = runBlocking<Unit> { with(Two()) {
        joined(); on { hand.listen(true); hand.unlook(); hand.look(); hand.unlook() }
        val (t, e) = show("Frieren"); val play = Screen.Play(t, e, 1, 0); on { stage.play(play) }; val page = on { stage.page!! }; on { page.its.positionMs = 600_000 }
        val m = PartyMedia("Frieren", "Kisskh Asia", t.url, token(e[1].data), 2024, season = 1, episode = 2, repo = "https://l/repo.json", plugin = "Kisskh"); val ask = RemoteAsk(play, m, false)
        until("a phone is there") { host.takers.any { it.key != null } }; assertTrue(on { host.sends }); val k = on { host.takers.single().key!! }
        // Not now: the TV plays on, and the phone's question is gone.
        on { host.handOver(k, ask) }; until("asked") { hand.taking != null }; assertEquals("Bravia", on { hand.taking!!.from }); assertEquals("Frieren", on { hand.taking!!.media!!.title }); assertNull(on { hand.taking!!.step })
        on { hand.leaveThere() }; until("not now") { host.handing == null }; assertNotNull(on { stage.page }); assertNull(on { hand.taking })
        // Kept here after all: the question goes from the phone.
        on { host.handOver(k, ask) }; until("asked again") { hand.taking != null }; on { host.keepHere() }; until("taken back") { hand.taking == null }
        // Yes: found there from its list, opened at the same second; the TV goes on until it plays there.
        val opened = ArrayList<Screen.Play>()
        on { host.handOver(k, ask) }; until("asked a third time") { hand.taking != null }; on { hand.takeHere { opened += it } }
        until("opened on the phone", 15_000) { opened.isNotEmpty() }; assertTrue(on { host.handing!!.taken }); assertEquals(listOf("Kisskh"), on { ph.saved.installed.map { it.info.internalName } })
        assertTrue(opened.single().startMs in 600_000..640_000, "${opened.single().startMs}"); delay(500); assertNotNull(on { stage.page }, "stopped before it plays on the phone")
        val here = Page(opened.single()); on { ph.remoteHost.attach(here) }; until("the TV stops") { stage.page == null && host.handing == null }; assertNull(on { hand.taking })
    } }
    /** The phone can't play it: it says so, and the TV plays on. One that is closed can't be chosen, and one that takes nothing is not in the list. */
    @Test fun notOnThePhone() = runBlocking<Unit> { with(Two()) {
        joined(); on { hand.listen(true) }; val (t, e) = show("Frieren"); val play = Screen.Play(t, e, 0, 0); on { stage.play(play) }
        val ask = RemoteAsk(play, PartyMedia("Frieren", "Nowhere", t.url, token(e[0].data), 2024, season = 1, episode = 1), false)
        until("there") { host.takers.any { it.key != null } }; val k = on { host.takers.single().key!! }
        on { host.handOver(k, ask) }; until("asked") { hand.taking != null }; on { hand.takeHere { fail("opened") } }
        until("none here", 15_000) { hand.taking?.step == RemoteStep.Missing }; until("the TV knows") { host.handing == null }; assertNotNull(on { stage.page }); assertTrue(on { tv.notice!! }.contains("has no source with it"))
        // Private: only to the phone it came from, which this isn't.
        on { stage.play(Screen.Play(t, e, 0, 0).also { it.whose = Whose(MAIN, REMOTE_SPACE) }) }; assertTrue(on { host.takers.isEmpty() })
        on { stage.play(play) }; on { hand.unlook(); hand.listen(false) }; if (E2E == null) { until("closed", 25_000) { host.takers.all { it.key == null } }; assertEquals(1, on { host.takers.size }) }
    } }
    /** What plays on this phone or computer, moved to a screen: it goes on here until it plays there; where it won't, it stays. */
    @Test fun toTheScreen() = runBlocking<Unit> { with(Two()) {
        val l = joined(); var gone = 0
        on { hand.move(ask(ph, "Alone", at = 60_000), l.key) { gone++ } }; assertNotNull(on { hand.moving }); until("not there") { hand.moving == null }; assertEquals(0, gone); assertNull(on { hand.on }); assertTrue(on { ph.notice!! }.contains("has no source with it"))
        val m = ask(ph, "Reply", at = 60_000).let { RemoteAsk(it.play, it.media.copy(source = "Kisskh Asia", repo = "https://l/repo.json", plugin = "Kisskh"), false) }
        on { hand.move(m, l.key) { gone++ } }; until("plays there", 15_000) { stage.opened.isNotEmpty() }; until("left here") { gone == 1 && hand.moving == null }; assertEquals(60_000L, stage.opened.single().startMs); assertEquals(l.key, on { hand.on })
    } }
    /** The very stream goes along, both ways and with "Watch here": played at once by the other, by its address out there where it was an extension's own server's, whether it has the title's source or not. */
    @Test fun sameStream() = runBlocking<Unit> { with(Two()) {
        val l = joined(); var gone = 0; val a = ask(ph, "Alone", 1, at = 60_000); val (t, e) = show("Alone")
        val local = Stream("VidBolt", "http://127.0.0.1:5000/g/a", 1080, "M3U8", mapOf("Referer" to "https://v/"), false)
        on { ph.playedWith(t, e[1].data, local, listOf(Subtitle("English", "https://x/en.srt"), Subtitle("Malay", "http://127.0.0.1:5000/ms.vtt"))) }; delay(300)
        assertNull(on { ph.linkToHand(t, e[1]) }, "only on this device")
        on { ph.lastLinks.standsFor("src|" + e[1].data, local.url, OutThere("https://far.example/a.m3u8")) }
        on { hand.move(a, l.key) { gone++ } }; until("plays there", 15_000) { stage.opened.isNotEmpty() }; until("left here") { gone == 1 }
        val s = on { stage.opened.single() }; assertEquals(60_000L, s.startMs); assertEquals(e[1].data, s.episodes[s.index].data)
        val got = on { tv.lastLink(s.title, e[1].data) }!!; assertEquals("https://far.example/a.m3u8", got.links.single().url); assertEquals("https://v/", got.links.single().headers["Referer"]); assertEquals(listOf("English"), got.subtitles.map { it.lang })
        // It didn't play there: looked for as ever.
        on { tv.lastLinkFailed(s.title, e[1].data) }; until("let go") { runBlocking { tv.lastLink(s.title, e[1].data) } == null }
        // Another plays there since: the phone goes on with that one.
        val (u, f) = show("Reply"); val far = Stream("Castle", "https://c.example/r.mkv", 1080, "VIDEO", emptyMap(), false)
        on { tv.playedWith(u, f[0].data, far, emptyList()); stage.play(Screen.Play(u, f, 0, 0)) }; delay(300)
        // Of this person's only: this phone was let in with a code, and so gets only what may be lent.
        assertNotNull(on { tv.linkToHand(u, f[0], mine = false) }); assertNull(HandedLink.of(HandedLink(u, f[0].data, link = KeptLink(far.copy(url = "http://127.0.0.1/x"), at = 0)).json(), PartyMedia("Reply", "S", u.url, token(f[0].data))))
    } }
    /** Too many subtitles for the relay: they are left out, not the stream. */
    @Test fun handedFits() {
        val (t, e) = show("Long"); val m = PartyMedia("Long", "S", t.url, token(e[0].data))
        val h = HandedLink(t, e[0].data, link = KeptLink(Stream("A", "https://a/a", 0, "VIDEO", emptyMap(), false), List(900) { Subtitle("English", "https://a/very/long/address/of/a/subtitle/$it.srt") }, 1))
        val j = h.json()!!; assertTrue(j.toString().length <= 18_000); val back = HandedLink.of(j, m)!!; assertEquals("https://a/a", back.link.stream.url); assertTrue(back.link.subtitles.size in 50..400)
        assertNull(HandedLink.of(j, m.copy(itemUrl = "https://k/Other"))); assertNull(HandedLink.of(j, null)); assertNull(HandedLink.of(JsonPrimitive("x"), m))
    }
    /** One comes by IPv4 and the other by IPv6, so the relay takes them for two homes: the phone comes to the screen's own door, and is near on both sides. Without the line's key nobody is. */
    @Test fun sameHomeByItsDoor() = runBlocking<Unit> { if (E2E != null) return@runBlocking; with(Two(near = false)) {
        tvd.doors = true; on { host.shown(true); host.pair() }; val o = on { host.offer!! }; assertNull(on { hand.add(o.first, o.second) }); on { hand.look() }
        until("near after all") { hand.live.values.singleOrNull()?.near == true }; val l = on { hand.live.values.single() }
        on { stage.play(show("Hidden").let { (t, e) -> Screen.Play(t, e, 0, 0).also { it.whose = Whose(MAIN, REMOTE_SPACE) } }); hand.take(l.key) }; until("told") { hand.now?.hush == true }
        on { hand.say("toggle") }; until("heard as near") { !stage.page!!.its.playing }; assertTrue(on { hand.now!!.near })
        val door = openNearDoor { null }!!; try { assertEquals(404, desk.send("http://${door.address}/", emptyMap(), "{}").code) } finally { door.close() }
    } }
    /** Both on one sync, as its file says, with Cheryl's profile on the TV and Mark's on both; the phone is in Mark's. */
    private suspend fun Two.synced(mark: Profile, code: String? = "k1-secret") {
        val cheryl = Profile("cheryl1234", "Cheryl", createdAt = 2)
        for ((d, s, who) in listOf(Triple(tvd, tv, cheryl.id), Triple(phd, ph, mark.id))) {
            d.files[SAVED] = Json.encodeToString(Saved.serializer(), Saved(profiles = listOf(Profile(MAIN, "Home"), mark, cheryl), profile = who))
            if (s === ph || code != null) d.files[SYNC_FILE] = Json.encodeToString(SyncState.serializer(), SyncState(code = code ?: "k1-other", device = if (s === tv) "tvtv" else "phph"))
            on { s.start() }.join(); on { s.languagesChosen(); s.enter(who) }; until("in") { s.entered && s.saved.profile == who }
        }
    }
    /** The TV of the phone's own sync: there without a code. */
    private suspend fun Two.there(): RemoteLive { on { host.shown(true); hand.look() }; until("the TV is here") { hand.live.isNotEmpty() }; return on { hand.live.values.single() } }
    private fun theirs(ph: Store, name: String, hushed: Boolean = false) = ask(ph, name, hushed = hushed).let { RemoteAsk(it.play, it.media.copy(source = "Kisskh Asia", repo = "https://l/repo.json", plugin = "Kisskh"), hushed) }
    /** Chosen on a phone in Mark's profile, with Cheryl's open on the TV: it plays as Mark's, and the TV stays on Mark's. */
    @Test fun asThePhonesProfile() = runBlocking<Unit> { if (E2E != null) return@runBlocking
        val mark = Profile("markmark12", "Mark", createdAt = 1)
        with(Two()) { synced(mark); val l = there()
            // Not found: nothing on the TV changes, what plays there goes on.
            on { stage.play(show("Hers").let { (t, e) -> Screen.Play(t, e, 0, 0) }); hand.play(ask(ph, "Alone"), l.key) }; until("nowhere") { hand.now?.step == RemoteStep.Missing }
            assertEquals("cheryl1234", tv.saved.profile); assertEquals("Hers", stage.page!!.shown.title.name)
            // For later: hers until its turn.
            on { hand.play(theirs(ph, "Later"), l.key, later = true) }; until("waits") { host.next != null }; delay(300); assertEquals("cheryl1234", tv.saved.profile)
            assertTrue(on { host.ended() }); until("plays as his") { stage.opened.last().title.name == "Later" }
            assertEquals(mark.id, tv.saved.profile); assertEquals(Whose(mark.id, null), stage.page!!.shown.whose); assertTrue(tv.entered); assertFalse(on { tv.keepsNothing(stage.page!!.shown) })
        }
        // Let in with a code, and of another sync: its profiles aren't this TV's, whatever they are called.
        with(Two()) { synced(mark, code = null); val l = joined(); on { hand.play(theirs(ph, "Guest"), l.key) }; until("plays") { stage.opened.singleOrNull()?.title?.name == "Guest" }
            assertEquals("cheryl1234", tv.saved.profile); assertNull(stage.page!!.shown.whose) }
    }
    /** Mark's is locked: its PIN is asked on the TV first. Cancelled there or on the phone, Cheryl's stays open and what plays goes on. */
    @Test fun itsPinFirst() = runBlocking<Unit> { if (E2E != null) return@runBlocking
        val mark = Profile("markmark12", "Mark", createdAt = 1, pin = pinHash("markmark12", "1234"))
        with(Two()) { synced(mark); val l = there(); on { stage.play(show("Hers").let { (t, e) -> Screen.Play(t, e, 0, 0) }); hand.play(theirs(ph, "Mine"), l.key) }
            until("asks its PIN") { host.lock?.profile?.id == mark.id && hand.now?.step == RemoteStep.Locked }
            assertEquals("Hers", stage.page!!.shown.title.name); assertEquals("cheryl1234", tv.saved.profile)
            on { host.lock!!.answer(false) }; until("no") { hand.now?.step == RemoteStep.Declined }; assertNull(host.lock); assertEquals("Hers", stage.page!!.shown.title.name); assertEquals("cheryl1234", tv.saved.profile)
            on { hand.play(theirs(ph, "Mine"), l.key) }; until("asks again") { host.lock != null }; on { hand.stop() }; until("the question goes") { host.lock == null }; assertEquals("cheryl1234", tv.saved.profile)
            on { hand.play(theirs(ph, "Mine"), l.key) }; until("asks once more") { host.lock != null }; on { host.lock!!.answer(true) }; until("plays") { stage.opened.last().title.name == "Mine" }; assertEquals(mark.id, tv.saved.profile); assertNull(host.lock)
        }
    }
    /** The app's window is made anew for the other profile: the phone's line stays up meanwhile, and falls if the app was left just then. */
    @Test fun windowMadeAnew() = runBlocking<Unit> { if (E2E != null) return@runBlocking
        val mark = Profile("markmark12", "Mark", createdAt = 1)
        for (left in listOf(false, true)) with(Two()) { synced(mark); val l = there(); val old = object : RemoteStage by stage { override val profile = "cheryl1234" }; host.stage = old
            on { hand.play(theirs(ph, "Mine"), l.key) }; until("turned") { tv.saved.profile == mark.id }; assertTrue(stage.opened.isEmpty())
            on { host.shown(false); host.stage = null }; assertNotNull(on { hand.now }); if (!left) on { host.shown(true) }
            on { host.stage = object : RemoteStage by stage { override val profile = mark.id } }
            until("plays in the new one") { stage.opened.singleOrNull()?.title?.name == "Mine" }
            if (left) until("gone") { hand.now == null } else { delay(200); assertNotNull(on { hand.now }) } }
    }
    /** Private: never on a screen added with a code, nor from another network. */
    @Test fun privately() = runBlocking<Unit> {
        with(Two()) { val l = joined(); assertFalse(on { hand.mine(l.key) }); on { hand.play(ask(ph, "Hidden", hushed = true), l.key) }; until("refused") { hand.now?.step == RemoteStep.Away }; assertTrue(stage.opened.isEmpty())
            // What plays privately is told by no name, only that it does.
            on { stage.play(show("Hidden").let { (t, e) -> Screen.Play(t, e, 0, 0).also { it.whose = Whose(MAIN, REMOTE_SPACE) } }) }; until("told") { hand.now?.hush == true }
            assertFalse("Hidden" in on { hand.now!!.state.toString() }); assertTrue(on { tv.keepsNothing(stage.page!!.shown) })
        }
        if (E2E == null) with(Two(near = false)) { val l = joined(); assertFalse(l.near)
            on { stage.play(show("Hidden").let { (t, e) -> Screen.Play(t, e, 0, 0).also { it.whose = Whose(MAIN, REMOTE_SPACE) } }); hand.take(l.key) }; until("told") { hand.now?.hush == true }
            assertTrue(on { hand.now!!.tracks("subs").isEmpty() }); on { hand.say("toggle") }; delay(300); assertTrue(stage.page!!.its.playing)
            // Stopping it is always let.
            on { hand.stop() }; until("stopped") { stage.page == null } }
    }
    /**
     * This computer as the phone of a real TV: REMOTE_E2E=<relay> REMOTE_TV=<the code it shows; someone there presses Allow> REMOTE_MEDIA="A film,its add-on,movie|tt123".
     * What is chosen plays there, is paused, moved and stopped, and what is asked for next waits.
     */
    @Test fun realTv() = runBlocking<Unit> {
        val digits = System.getenv("REMOTE_TV") ?: return@runBlocking; val media = System.getenv("REMOTE_MEDIA").split(",").let { (name, source, id) -> PartyMedia(name, source, id, token(id), movie = true, byId = true) }
        val ph = Store(Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Relay(), false, "home"), scope); val hand = RemoteControl(ph, E2E!!)
        fun say(x: String) = println("TV " + (System.currentTimeMillis() / 100 % 100000) / 10.0 + " " + x)
        assertNull(on { hand.add(digits) }); say("let in"); on { hand.look() }; until("it is here", 20_000) { hand.live.isNotEmpty() }
        val l = on { hand.live.values.single() }; say("${l.name} near=${l.near} tv=${l.tv}")
        val e = Episode(media.title, null, null, "d", null, null, null); val ask = RemoteAsk(Screen.Play(Title(media.title, media.itemUrl, "s"), listOf(e), 0, 30_000), media, false)
        on { hand.play(ask, l.key) }; var steps = ""; val watch = scope.launch { var was = ""; while (true) { val x = hand.now?.state?.let { "${it.word("step")} play=${it["play"] != null}" } ?: "gone"; if (x != was) { was = x; say(x) }; delay(50) } }; until("it plays", 60_000) { hand.now?.step?.name?.let { if (!steps.endsWith(it)) steps += " $it" }; hand.now?.play != null && hand.now?.going == true && hand.now!!.dur > 0 && !hand.now!!.waits }; say("plays after$steps: ${on { hand.now!!.state }}")
        on { hand.say("toggle") }; until("paused") { hand.now?.going == false }; say("paused")
        on { hand.say("seek") { put("ms", 120_000) } }; until("moved", 15_000) { abs(hand.now!!.position(ph.platform.now()) - 120_000) < 12_000 }; say("moved"); on { hand.say("toggle") }; until("goes on", 15_000) { hand.now?.going == true && !hand.now!!.waits }
        on { hand.play(ask, l.key, later = true) }; until("waits its turn") { hand.now?.next != null }; say("next: ${on { hand.now!!.next }}")
        on { hand.say("seek") { put("ms", hand.now!!.dur - 9000) } }; delay(4000); say("near its end"); until("the next began", 40_000) { hand.now?.next == null && hand.now?.play != null && hand.now!!.position(ph.platform.now()) in 25_000..60_000 }; say("the next began")
        on { hand.stop() }; until("stopped", 15_000) { hand.now?.play == null }; say("stopped")
        for (k in listOf(RemoteKey.Home, RemoteKey.Down, RemoteKey.Down, RemoteKey.Right)) { on { hand.press(k) }; delay(700) }; say("keys pressed"); watch.cancel()
    }
    private fun Store.keepsNothing(s: Screen.Play): Boolean { var ran = false; keepsFor(s.whose, "x") { ran = true }; return !ran }
    companion object { val E2E: String? = System.getenv("REMOTE_E2E") }
}

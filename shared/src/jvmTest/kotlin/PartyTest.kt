package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.put
import java.io.File
import kotlin.math.abs
import kotlin.test.*

class PartyTest {
    @Test fun codes() {
        assertEquals("ABC234", partyCode(" abc-234 ")); assertEquals("ABC234", partyCode(partyLink("ABC234"))); assertNull(partyCode("ABC123O")); assertNull(partyCode("ABCO23")); assertEquals("ABC 234", prettyParty("ABC234"))
        // StreamLah's invite: its page opens the app in the party; the app takes it as the code, opened or pasted.
        assertEquals("https://streamlah-assistant.airroom.workers.dev/party/ABC234", partyInvite("ABC234")); assertEquals("ABC234", partyCode(partyInvite("ABC234"))); assertEquals("ABC234", partyCode(partyInvite("ABC234") + "/"))
        assertEquals(Link(Gives.Party, "ABC234"), parseLink(partyInvite("ABC234"))); assertEquals(Link(Gives.Party, "ABC234"), parseLink("streamlah://party?code=ABC234")); assertNull(parseLink("$ASSISTANT/party/ABC10O"))
        // The rooms' old address, links to which are still about: the same code.
        assertEquals(Link(Gives.Party, "ABC234"), parseLink("$OLD_PARTY_SERVER/p#ABC234")); assertEquals(Link(Gives.Party, "ABC234"), parseLink("$PARTY_SERVER/p#ABC234"))
        val m = PartyMedia("The Show (2024)", "Kisskh Asia", "https://k/1", "cs3data:x", 2024, season = null, episode = 3)
        assertEquals("theshow|1x3", m.key); assertEquals(m, PartyMedia.of(m.json())); assertEquals("theshow|movie", m.copy(movie = true).key)
        // Where its extension comes from, for one who hasn't it: only an address of the web, and only both together.
        val r = m.copy(repo = "https://raw.githubusercontent.com/Me/cs-ext/builds/repo.json", plugin = "AniKotoProvider")
        assertEquals(r, PartyMedia.of(r.json())); assertTrue(r.installable); assertEquals(m.key, r.key); assertFalse(m.installable)
        assertNull(PartyMedia.of(r.copy(repo = "file:///etc/repo.json").json())!!.repo); assertFalse("repo" in m.copy(repo = "https://x/r.json").json())
        assertEquals("github.com/Me/cs-ext", listPlace(r.repo!!)); assertEquals("github.com/Me/ext", listPlace("https://cdn.jsdelivr.net/gh/Me/ext@main/repo.json")); assertEquals("ext.example.com", listPlace("https://ext.example.com/repo.json"))
        // Nuvio's and the add-ons' by their ids, which others find on theirs; only in that form.
        val n = PartyMedia("The Odyssey", "Nuvio", "movie|tt33764258", token("movie|tt33764258"), 2026, movie = true, byId = true)
        assertEquals(n, PartyMedia.of(n.json())); assertEquals("theodyssey|movie", n.key); assertFalse("ids" in m.json())
        assertTrue(PartyMedia.of(n.copy(itemUrl = "series|kitsu:12").json())!!.byId); assertFalse(PartyMedia.of(n.copy(itemUrl = "https://k/1").json())!!.byId)
        // An add-on's catalogue by TMDB's id: its IMDb id too, for the others' add-ons and Nuvio; only an IMDb id, only by id, not its own again.
        val t = n.copy(itemUrl = "movie|tmdb:1153714", videoUrl = token("movie|tmdb:1153714"), imdb = "tt30953759")
        assertEquals(t, PartyMedia.of(t.json())); assertEquals(t.key, n.key)
        assertNull(PartyMedia.of(t.copy(imdb = "tt1/x").json())!!.imdb); assertNull(PartyMedia.of(t.copy(byId = false).json())!!.imdb); assertNull(PartyMedia.of(n.copy(imdb = "tt33764258").json())!!.imdb)
        // Another's word for a file on this device is refused, and one is never sent.
        fun said(k: String, v: String) = PartyMedia.of(kotlinx.serialization.json.JsonObject(m.json() + (k to kotlinx.serialization.json.JsonPrimitive(v))))
        for (bad in listOf("file:///sdcard/a", "/etc/x", "magnet:?x", "content://x", "C:\\a")) { assertNull(said("itemUrl", bad)); assertNull(said("videoUrl", bad)); if (bad != "/etc/x") assertNull(PartyMedia.of(m.copy(itemUrl = bad).json())) }
        // A place on the source's own site (Aniyomi's, Vega's titles) goes sealed, and comes out as it was.
        val p = m.copy(itemUrl = "/anime/naruto"); assertFalse("\"/anime" in p.json().toString()); assertEquals(p, PartyMedia.of(p.json()))
    }
    /** Zaidu Baidu, Discord: Naruto from 4KHDHub (Vega's) "can't be shared with the party", as its titles are named by their place on its site. */
    @Test fun placesOnASite() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val dir = File("/tmp/sl-party-places").apply { deleteRecursively(); mkdirs() }
        val desk = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
        // A provider that knows its own places alone.
        fun provider(name: String, at: String): Installed {
            val modules = mapOf(
                "catalog" to "exports.catalog = [];",
                "posts" to """exports.getPosts = async function () { return []; }; exports.getSearchPosts = async function (a) { return a.page > 1 ? [] : [{ title: "Naruto", link: "$at", image: "" }]; };""",
                "meta" to """exports.getMeta = async function (a) { if (a.link !== "$at") throw new Error("no such page"); return { title: "Naruto", type: "series", image: "", synopsis: "", imdbId: "",
                    linkList: [{ title: "Season 1", directLinks: [{ title: "Episode 10", link: "$at#10" }, { title: "Episode 11", link: "$at#11" }] }] }; };""",
                "stream" to "exports.getStream = async function () { return []; };")
            val file = File(dir, "$name.json").apply { writeText(kotlinx.serialization.json.JsonObject(modules.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString()) }
            val info = PluginInfo("vega-$name", "4KHDHub", "https://l/$name", 1, 1, null, "en", null, listOf("Movie", "TvSeries"), false)
            return Installed(info, file.path, listOf(VegaParts.source(info, "vega-$name")), "https://l/manifest.json", "vega-$name")
        }
        val theirs = provider("4khdhub", "/naruto-series-12/"); val other = provider("other", "https://other.example/naruto/")
        fun device(vararg has: Installed): Store {
            val files = java.util.concurrent.ConcurrentHashMap<String, String>()
            val s = Store(object : Platform by desk { override suspend fun read(name: String): String? = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }, scope)
            runBlocking { s.start().join() }; s.changeForTests { it.copy(installed = has.toList()) }; return s
        }
        val host = device(theirs); val t = Title("Naruto", "/naruto-series-12/", host.sources.first { it.vega }.id, null, null, "TvSeries")
        val e = host.details(t).episodes.first { it.number == 11 }
        val m = assertNotNull(PartyMedia.of(assertNotNull(host.partyMedia(t, e, false), "can be shared").json()))
        assertEquals("/naruto-series-12/", m.itemUrl); assertTrue(m.installable)
        // The same extension, though another of its name comes first; and with only that other, the title by its name there.
        val same = assertNotNull(device(other, theirs).findForParty(m)); assertEquals("/naruto-series-12/", same.title.url); assertEquals(e.data, same.episodes[same.index].data)
        val by = assertNotNull(device(other).findForParty(m)); assertEquals("https://other.example/naruto/", by.title.url); assertEquals(11, by.episodes[by.index].number); assertTrue("other.example" in by.episodes[by.index].data)
        // A file of this device's is still nobody else's.
        assertNull(host.partyMedia(Title("Mine", "file:///sdcard/a.mkv", DIRECT, null, null, "Movie"), Episode("Mine", null, null, "file:///sdcard/a.mkv", null, null, null), true))
        scope.cancel()
    }
    /** Announced on Discord through the Assistant: who and what plays, no source or address of the video; and why not, in words. */
    @Test fun announces() = runBlocking<Unit> {
        val m = PartyMedia("Frieren", "Kisskh Asia", "https://k/1", "cs3data:x", 2023, "https://image.tmdb.org/t/p/w342/f.jpg", season = 1, episode = 3)
        val o = kotlinx.serialization.json.Json.parseToJsonElement(PartyClient.announcement("ABC234", "Sam", m)).let { it as kotlinx.serialization.json.JsonObject }.mapValues { it.value.toString().trim('"') }
        assertEquals(mapOf("code" to "ABC234", "name" to "Sam", "title" to "Frieren", "episode" to "E3", "poster" to "https://image.tmdb.org/t/p/w342/f.jpg"), o)
        assertFalse("episode" in PartyClient.announcement("ABC234", "Sam", m.copy(movie = true))); assertEquals("""{"code":"ABC234","name":"Sam"}""", PartyClient.announcement("ABC234", "Sam", null))
        var answer = Answer(200, "{\"ok\":true}".encodeToByteArray()); val sent = ArrayList<String>()
        val net = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { sent += "$url ${headers["content-type"]}"; return answer } }
        assertNull(PartyClient.announce(net, "ABC234", "Sam", m)); assertEquals("$ASSISTANT/party application/json", sent.single())
        answer = Answer(429, "{\"error\":\"soon\"}".encodeToByteArray()); assertEquals("This party was announced a few minutes ago", PartyClient.announce(net, "ABC234", "Sam", m))
        answer = Answer(404, "{\"error\":\"gone\"}".encodeToByteArray()); assertEquals(PartyProblem.Over.words, PartyClient.announce(net, "ABC234", "Sam", m))
        answer = Answer(200, "Streamlah Assistant".encodeToByteArray()); assertEquals("Discord can't be reached. Try again", PartyClient.announce(net, "ABC234", "Sam", m))
        answer = Answer(502, "<html>".encodeToByteArray()); assertEquals("Discord can't be reached. Try again", PartyClient.announce(net, "ABC234", "Sam", m))
    }
    /** What may be lent to a party: no torrent, debrid service's, add-on with the host's own settings, local address or sign-in. */
    @Test fun lends() {
        fun s(url: String, name: String = "Server 1", type: String = "hls", headers: Map<String, String> = emptyMap()) = Stream(name, url, 1080, type, headers, false)
        val key = "ABCDEF1234567890"; val conf = listOf("https://aio.example/stremio/u-123/")
        fun ok(st: Stream) = lendable(st, listOf(key), conf)
        assertTrue(ok(s("https://cdn.example/v.m3u8", headers = mapOf("Referer" to "https://site/"))))
        assertFalse(ok(s("magnet:?xt=urn:btih:abc", type = TORRENT))); assertFalse(ok(s("https://cdn.example/x.torrent", type = TORRENT)))
        assertFalse(ok(s("https://12.download.real-debrid.com/d/X/v.mkv"))); assertFalse(ok(s("https://torrentio.strem.fun/realdebrid/$key/abc/1/v.mkv")))
        assertFalse(ok(s("https://cdn.example/v.mkv", "[RD+] Torrentio 1080p"))); assertFalse(ok(s("https://cdn.example/p/$key/v.mkv")))
        assertFalse(ok(s("https://aio.example/stremio/u-123/playback/v.mkv"))); assertTrue(ok(s("https://aio.example/other/v.mkv")))
        for (u in listOf("http://127.0.0.1:8090/stream/v.mkv", "http://192.168.1.4/v.mp4", "http://localhost/x", "file:///sdcard/v.mp4")) assertFalse(ok(s(u)), u)
        assertFalse(ok(s("https://cdn.example/v.m3u8", headers = mapOf("Authorization" to "Bearer x"))))
        // As the room passes it on: for what plays now alone.
        val l = PartyLink(3, "Server 1", "https://cdn.example/v.m3u8", "hls", 1080, mapOf("Referer" to "https://site/"), listOf(Subtitle("English", "https://subs.example/en.vtt")))
        val sent = kotlinx.serialization.json.buildJsonObject { l.json().forEach { (k, v) -> put(k, v) }; put("m", 3) }
        assertEquals(l, PartyLink.of(sent, 3)); assertNull(PartyLink.of(sent, 4))
        assertNull(PartyLink.of(kotlinx.serialization.json.buildJsonObject { put("m", 3); put("url", "http://10.0.0.2/v.mp4") }, 3))
    }
    @Test fun follows() {
        val f = PartyFollow(); fun s(at: Double, target: Double, running: Boolean = true, playing: Boolean = true, speed: Float = 1f, now: Long, loading: Boolean = false) = f.step(PartyLocal(at, playing, loading, speed = speed), target, running, now)
        assertEquals(PartyStep.none, s(10.0, 10.1, now = 0)); assertEquals(PartyStep.none, s(10.0, 10.0, loading = true, now = 1))
        // A little behind for a while: a touch faster, then even again.
        repeat(2) { assertEquals(PartyStep.none, s(10.0, 11.0, now = 10)) }; assertEquals(PartyFollow.FASTER, s(10.0, 11.0, now = 20).speed); assertEquals(PartyStep.none, s(10.5, 11.0, speed = 1.0800000429f, now = 30)); assertEquals(1f, s(10.9, 11.0, speed = 1.08f, now = 40).speed)
        // Far behind it jumps, a little further than it must, and then rests; ahead it waits.
        val j = s(10.0, 60.0, now = 100); assertTrue(j.seekTo!! > 60); assertNull(s(11.0, 60.0, now = 2000).seekTo); assertNotNull(s(11.0, 60.0, now = 8000).seekTo)
        assertEquals(false, s(65.0, 60.0, now = 20_000).play); assertNull(s(62.0, 61.0, playing = false, now = 21_000).play); assertEquals(true, s(62.0, 62.0, playing = false, now = 22_000).play)
        // Held: on the same picture.
        assertEquals(false, s(62.0, 62.0, running = false, now = 23_000).play); assertEquals(70.0, s(62.0, 70.0, running = false, playing = false, now = 40_000).seekTo)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    /** A player with a clock of its own. */
    private class Sim(var m: PartyMedia?, var length: Double = 1400.0, val now: () -> Long) : PartyPlayer {
        var at = 0.0; var on = true; var since = now(); var rate = 1f; var loadingUntil = 0L; var opened = ArrayList<PartyMedia>(); var tries = 0; var others = ArrayList<Double>(); var fg = true; lateinit var party: Party; var jumps = 0
        fun pos(): Double { val t = now(); if (on && t > loadingUntil) at += (t - maxOf(since, loadingUntil)) / 1000.0 * rate; since = t; return at }
        override val media get() = m
        override val local: PartyLocal get() { val p = pos(); return PartyLocal(p, on, now() < loadingUntil, speed = rate) }
        override val foreground get() = fg
        override val cut get() = PartyCut("s", length)
        override fun attempt(wanted: PartyCut): Boolean { tries++; if (others.isEmpty()) return false; length = others.removeAt(0); loadingUntil = now() + 300; return true }
        override fun play(on: Boolean) { pos(); this.on = on; party.playingChanged(on) }
        override fun seek(seconds: Double) { pos(); at = seconds; jumps++; loadingUntil = now() + 200; party.seekBegan(seconds) }
        override fun speed(to: Float) { pos(); rate = to }
        override fun open(m: PartyMedia): Boolean { if (normalTitle(m.title) != normalTitle(this.m!!.title)) return false; opened += m; this.m = m; pos(); at = 0.0; loadingUntil = now() + 300; party.mediaChanged(); return true }
        fun viewer(f: () -> Unit) = f()
        var url: String? = "https://own.example/v.m3u8"; var lendable = true; val used = ArrayList<String?>()
        override val link get() = url?.takeIf { lendable }?.let { PartyLink(0, "Server", it) }
        override val playingUrl get() = url
        override fun useLink(l: PartyLink?) { used += l?.url; url = l?.url ?: "https://own.example/b.m3u8"; loadingUntil = now() + 200 }
    }
    /** PARTY_E2E=http://127.0.0.1:8799 with the room service running there (npx wrangler dev --port 8799 --local in party/). */
    @Test fun room() = runBlocking<Unit> {
        val server = System.getenv("PARTY_E2E") ?: return@runBlocking
        val files = HashMap<String, String>()
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val p = object : Platform by real { override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }
        suspend fun <T> on(f: suspend () -> T) = withContext(scope.coroutineContext) { f() }
        suspend fun until(what: String, ms: Long = 8000, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!on { f() }) { if (System.currentTimeMillis() > end) fail("not: $what"); delay(50) } }
        val m1 = PartyMedia("Show", "Kisskh Asia", "https://k/1", token("1"), episode = 1); val m2 = m1.copy(videoUrl = token("2"), episode = 2)
        val a = Party(p, scope, server); val b = Party(p, scope, server); val c = Party(p, scope, server)
        val pa = Sim(m1, now = p::now); val pb = Sim(m1.copy(source = "Other", videoUrl = token("o1")), 1401.0, now = p::now); pa.party = a; pb.party = b
        assertEquals(PartyProblem.Unknown.words, on { b.join("ZZZZZZ", "Bo", 2) })
        assertNull(on { a.start("Ann", 20) }); on { pa.at = 100.0; a.attach(pa); a.playingChanged(true) }
        until("the room has it") { a.room?.media?.key == m1.key && a.room?.isHost == true }
        // Joins from another source, catches up, and isn't waited for.
        var asked: PartyMedia? = null; on { b.opener = { asked = it; b.attach(pb); b.playingChanged(true) } }
        assertNull(on { b.join(prettyParty(a.code!!), "Bo", 33) }); until("asked to open") { asked?.key == m1.key }
        until("in step") { abs(pa.local.position - pb.local.position) < .6 && pb.on && b.room?.me?.ready == true }
        assertTrue(on { b.followsOnly }); assertEquals(setOf("Ann", "Bo"), on { a.room!!.members.map { it.name }.toSet() }); assertEquals(33, on { a.room!!.members.first { it.name == "Bo" }.avatar })
        // The host pauses, jumps and plays; a guest's own pause is undone.
        on { pa.play(false) }; until("paused") { !pb.on }; on { pa.seek(500.0) }; until("jumped") { abs(pb.local.position - 500) < 1 }; on { pa.play(true) }; until("plays") { pb.on && abs(pa.local.position - pb.local.position) < .7 }
        on { pb.play(false) }; until("undone") { pb.on }; on { assertTrue(pa.on) }
        // Given the controls, a guest has them.
        on { a.everyone(true) }; until("given") { !b.followsOnly }; delay(2500); on { pb.play(false) }; until("theirs") { !pa.on }; on { pb.play(true) }; until("plays again") { pa.on && pb.on }; on { a.everyone(false) }; until("taken") { b.followsOnly }
        // One stalls: the other waits, and both go on together.
        delay(1500); on { pb.loadingUntil = p.now() + 7000 }; until("waits", 7000) { a.room!!.waiting.isNotEmpty() && !pa.on }; until("goes on", 9000) { pa.on && pb.on && a.room!!.waiting.isEmpty() }; until("together") { abs(pa.local.position - pb.local.position) < .8 }
        // The next episode, for all.
        on { pa.m = m2; pa.at = 0.0; pa.loadingUntil = p.now() + 300; a.mediaChanged() }; until("followed") { pb.opened.any { it.key == m2.key } }; until("both on it") { abs(pa.local.position - pb.local.position) < .8 && b.room?.me?.ready == true }
        // Words and faces.
        val got = ArrayList<String>(); val faces = ArrayList<String>(); val j1 = scope.launch { b.chats.collect { got += it.text } }; val j2 = scope.launch { b.reacted.collect { faces += it.second } }
        on { a.say("  好看 so good  "); a.react("🔥"); a.react("🍕") }; until("heard") { "好看 so good" in got && "🔥" in faces }; assertEquals(listOf("🔥"), faces.toList())
        on { b.mute(b.room!!.host!!, true) }; assertTrue(on { b.log.isEmpty() }); on { b.mute(b.room!!.host!!, false) }; assertEquals(1, on { b.log.size })
        // The host lends their link: nothing until asked for; a guest who chose it plays it, and their own again when they choose so.
        assertTrue(on { a.lending }, "on from the start")
        on { pa.url = "https://host.example/a.m3u8" }; until("lent") { b.room?.link?.url == "https://host.example/a.m3u8" }; assertTrue(on { pb.used.isEmpty() })
        on { b.useHostsLink(true) }; until("plays the host's") { pb.url == "https://host.example/a.m3u8" }
        on { b.useHostsLink(false) }; until("back to its own") { pb.used.lastOrNull() == null && pb.url == "https://own.example/b.m3u8" }
        // One that can't be lent is taken back, and the host told.
        on { pa.lendable = false }; until("taken back") { b.room?.link == null && a.unlendable }; on { a.lend(false); pa.lendable = true }
        // Late, and to someone else's hands when the host goes.
        val told = java.util.Collections.synchronizedList(ArrayList<PartyComing>()); val toasts = scope.launch { b.comings.collect { told += it } }
        // The three share one file store here: c is a device of its own, so it doesn't come with b's secret for this room.
        files.remove("party-secrets.json")
        on { c.opener = {} }; assertNull(on { c.join(a.code!!, "", 0) }); until("told joined") { told.any { it.joined && it.name.startsWith("Guest") } }; until("late chat") { c.log.size == 1 }; until("named") { c.room?.members?.any { it.name.startsWith("Guest") } == true }
        // A different version: other links are tried, then told.
        on { pa.length = 1500.0 }; on { pb.others = arrayListOf(1300.0, 1500.5) }; until("found the same", 15_000) { pb.length == 1500.5 }; until("settled") { !b.matching && b.otherCut == null }
        on { pa.length = 1700.0 }; until("another version", 12_000) { b.otherCut != null }
        // Away from the player nobody waits, and the rest have the controls.
        on { a.detach(pa) }; until("idle") { b.room!!.hostIdle && !b.followsOnly }; on { a.attach(pa) }; until("back") { !b.room!!.hostIdle }
        assertNotNull(on { a.recall() })
        // The host puts someone out: they are told and not tried again, the others see them gone, and the code doesn't let them back.
        val cid = on { c.room!!.you }; on { a.kick(cid) }
        until("removed") { c.problem == PartyProblem.Removed && !c.active }; until("gone for the others") { b.room?.members?.none { it.id == cid } == true }
        until("told left", BACK_MS + 4000) { told.any { !it.joined && it.name.startsWith("Guest") } }; toasts.cancel()
        on { c.join(a.code!!, "", 0) }; until("refused again") { c.problem == PartyProblem.Removed && !c.active }
        on { a.leave() }; until("another host", 70_000) { b.room?.isHost == true || c.room?.isHost == true }
        on { b.leave(); c.leave() }; delay(300); assertNull(on { b.recall() }); j1.cancel(); j2.cancel()
        println("PARTY ok, jumps a=${pa.jumps} b=${pb.jumps}")
    }
}

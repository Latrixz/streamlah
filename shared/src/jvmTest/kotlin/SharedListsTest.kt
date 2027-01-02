package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.*

/** Playlists friends fill together (SharedLists.kt), against the sync server itself (sync/local.mjs, run with node). */
class SharedListsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun song(n: String, source: String = Audius.ID) = Song(n, "Song $n", source, "Artist $n", ms = 200_000)
    private fun list(vararg n: String) = n.map { song(it) }

    // What is the person's doing, and what the others'

    private fun shared(vararg n: String, owner: String = "me", by: String = "me", arrange: Boolean = true): SharedList {
        val l = SharedList("list00001", "k", owner, arrange, name = "L"); val songs = n.mapIndexed { i, x -> SharedSong(songId("k", song(x).key), song(x), by, 1, i + 1.0) }
        return l.copy(songs = songs, shown = songs.map { it.id })
    }
    private fun own(vararg n: String, name: String = "L") = OwnPlaylist("list00001", name, list(*n), shared = true)
    /** [l] once the server took [e]. */
    private fun SharedList.after(e: SharedEdits, me: String = "me") = copy(songs = songs.filter { it.id !in e.gone }.map { s -> e.move.firstOrNull { it.first == s.id }?.let { s.copy(pos = it.second) } ?: s } + e.add.map { (id, s, pos) -> SharedSong(id, s, me, 2, pos) })
    private fun SharedList.said() = order.joinToString("") { it.song.id }

    @Test fun nothingDone() { assertTrue(shared("a", "b", "c").edits(own("a", "b", "c"), "me").none) }
    @Test fun putInTakenOutAndMoved() {
        val l = shared("a", "b", "c", "d")
        for (now in listOf("abcde", "eabcd", "abecd", "dabc", "bacd", "dcba", "ac", "xaybzc", "", "cxa")) {
            val e = l.edits(own(*now.map { "$it" }.toTypedArray()), "me")
            assertEquals(now, l.after(e).said(), now)
        }
        // One moved is one change, not the whole list again.
        assertEquals(1, l.edits(own("d", "a", "b", "c"), "me").move.size)
        assertEquals("N", l.edits(own("a", "b", "c", "d", name = "N"), "me").name)
    }
    @Test fun othersMeanwhileStay() {
        // Shown a b c here; since then another put x in after a and took b out.
        val was = shared("a", "b", "c"); val now = was.copy(songs = was.songs.filter { it.song.id != "b" } + SharedSong(songId("k", song("x").key), song("x"), "them", 2, 1.5))
        assertTrue(now.edits(own("a", "b", "c"), "me").none, "what came isn't taken for the person's doing")
        assertEquals("cxad", now.after(now.edits(own("c", "b", "a", "d"), "me")).said())
        assertEquals("xc", now.after(now.edits(own("b", "c"), "me")).said())
    }
    /** Renamed by another, the name it had here isn't put back. */
    @Test fun anothersName() {
        val now = shared("a").copy(name = "Far away", called = "L")
        assertNull(now.edits(own("a", name = "L"), "me").name); assertEquals("Mine", now.edits(own("a", name = "Mine"), "me").name)
    }
    @Test fun onlyWhatOneMay() {
        val l = shared("a", "b", "c", owner = "them", by = "them", arrange = false)
        val e = l.edits(own("c", "a", "z", name = "Mine"), "me")
        assertEquals(listOf("z"), e.add.map { it.second.id }); assertTrue(e.gone.isEmpty() && e.move.isEmpty() && e.name == null)
        assertTrue(l.copy(arrange = true).edits(own("c", "a"), "me").gone.isEmpty(), "another's song isn't theirs to take out")
    }
    @Test fun noRoomBetween() {
        var l = shared("a", "b")
        repeat(80) { i -> val ids = l.order.map { it.song.id }; val next = listOf(ids[0], "n$i") + ids.drop(1)
            l = l.after(l.copy(shown = l.order.map { it.id }).edits(own(*next.toTypedArray()), "me")); assertEquals(next, l.order.map { it.song.id }, "$i") }
    }

    @Test fun toldWithoutWhatIsTheirs() = runBlocking<Unit> {
        val s = Store(Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), ""), scope)
        val own = Song("7", "Song", "subsonic:ab", "Artist", art = "https://me:pw@home.example/rest/getCoverArt?t=token", ms = 5, page = "https://x/y")
        val (t, from) = s.tellable(own)
        assertEquals(FriendSongs.ID, t.source); assertNull(t.art); assertNull(t.page); assertNull(from); assertFalse("token" in songSaid(t, from).toString())
        assertEquals(FriendSongs.ID, s.tellable(Song("/Users/me/a.mp3", "A", OWN_SONGS)).first.source)
        assertNull(s.tellable(song("a").copy(art = "http://192.168.1.4/a.jpg")).first.art)
        // Nor taken from another: a place on this device, or a server of this person's.
        for (bad in listOf(own, Song("/etc/x", "A", Audius.ID), Song("1", "A", OWN_SONGS), Song("1", "", Audius.ID))) assertNull(songHeard(songSaid(bad, null)))
        assertNull(songHeard(songSaid(song("a"), SongFrom("X", "file:///x", "y")))!!.second)
        assertEquals(song("a"), songHeard(songSaid(song("a"), null))!!.first)
    }

    // Two and three people, by the server as it is

    private class Device(val real: Platform, val address: String) : Platform by real {
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); var down = false; var kept: String? = null
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun secret(name: String) = secrets[name]
        override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket = throw java.io.IOException("no wires")
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            // The Assistant, as bot/playlist.js keeps a copy.
            if (url == "$ASSISTANT/playlist") { kept = Json.parseToJsonElement(body!!).jsonObject["sealed"]!!.jsonPrimitive.content; return Answer(200, """{"code":"ABC234"}""".toByteArray()) }
            if (url == "$ASSISTANT/playlist/ABC234.json") return if (kept == null) Answer(404, ByteArray(0)) else Answer(200, """{"sealed":"$kept"}""".toByteArray())
            if (down || !url.startsWith(SYNC_SERVER)) throw java.io.IOException("offline")
            return withContext(Dispatchers.IO) {
                val c = URI(address + url.removePrefix(SYNC_SERVER)).toURL().openConnection() as HttpURLConnection
                headers.forEach(c::setRequestProperty); if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
                val code = c.responseCode; Answer(code, (if (code < 400) c.inputStream else c.errorStream)?.readBytes() ?: ByteArray(0))
            }
        }
    }
    private suspend fun person(address: String, name: String): Pair<Store, Device> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), address); val s = Store(d, scope); s.start().join(); s.languagesChosen()
        val p = s.profile; val (r, c) = s.lookOf(p); s.saveProfile(p, name, 5, r, c, null, false, false, null, null)
        withTimeout(3000) { while (s.profile.name != name) delay(5) }
        s.friends.identity(make = true); return s to d
    }
    private suspend fun befriend(a: Store, b: Store) { a.friends.request(Someone(b.friends.identity()!!.key, null, null)); b.friends.take(); b.friends.accept(b.friends.book().contacts.first { it.key == a.friends.identity()!!.key }); a.friends.take() }
    private fun Store.said(id: String) = saved.music.lists.firstOrNull { it.id == id }?.songs?.joinToString("") { it.id }
    private suspend fun eventually(why: String, each: suspend () -> Unit = {}, f: () -> Boolean) { val end = System.currentTimeMillis() + 15_000; while (!f()) { if (System.currentTimeMillis() > end) fail(why); each(); delay(100) } }
    private fun served(f: suspend CoroutineScope.(String) -> Unit) {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "sync/local.mjs") }.first { it.exists() }
        val node = runCatching { ProcessBuilder("node", dir.path).redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull() ?: return println("no node: not run")
        try { val at = node.inputStream.bufferedReader().readLine() ?: fail("the server didn't start"); runBlocking { f(at) } } finally { node.destroy() }
    }

    @Test fun filledTogether() = served { at ->
        val (amy, da) = person(at, "Amy"); val (ben, db) = person(at, "Ben"); befriend(amy, ben)
        var id = amy.music.newList("Road trip", list("a", "b") + Song("7", "Home", "subsonic:x", "Me", ms = 9))
        assertNull(amy.music.shared.share(id, amy.friends.book().friends) { id = it })
        ben.friends.take(); eventually("Ben is asked") { ben.music.shared.asks.isNotEmpty() }
        val ask = ben.music.shared.asks.single(); assertEquals("Road trip", ask.name); assertEquals(3, ask.songs)
        assertNull(ben.music.shared.answer(ask, true))
        assertEquals("ab", ben.said(id)!!.take(2)); assertEquals("Home", ben.saved.music.lists.first { it.id == id }.songs[2].title)
        assertEquals(FriendSongs.ID, ben.saved.music.lists.first { it.id == id }.songs[2].source); assertEquals("subsonic:x", amy.saved.music.lists.first { it.id == id }.songs[2].source, "her own stays as it is here")
        assertTrue(ben.music.shared.fresh(id).isEmpty(), "what was in it as he came isn't new")
        // Both put one in at once; neither loses the other's.
        ben.music.addTo(id, list("c")); amy.music.addTo(id, list("d"))
        suspend fun both() { amy.friends.take(); ben.friends.take() }
        fun titles(s: Store) = s.saved.music.lists.first { it.id == id }.songs.map { it.title }
        eventually("both have both", ::both) { "c" in amy.said(id)!! && "d" in ben.said(id)!! && titles(amy) == titles(ben) }
        assertEquals(setOf(song("c").key), amy.music.shared.fresh(id)); amy.music.shared.saw(id); assertTrue(amy.music.shared.fresh(id).isEmpty())
        // Ben's out of reach: what he did goes once he is back.
        db.down = true; ben.music.addTo(id, list("e")); delay(2_000); assertFalse("e" in amy.said(id)!!)
        db.down = false; ben.music.shared.changed(); eventually("sent once back", ::both) { "e" in amy.said(id)!! }
        // A renamed list, and one taken out by who made it.
        amy.music.rename(id, "Far away"); amy.music.removeFrom(id, 0)
        eventually("renamed and a gone", ::both) { ben.saved.music.lists.first { it.id == id }.let { it.name == "Far away" && it.songs.none { s -> s.id == "a" } } }
        // Nothing of it in the person's own sync, nor the key in an open file.
        assertTrue(musicEntries("p", amy.saved.music).keys.none { it.startsWith("SLmP") || it.startsWith("SLmS") })
        // Restarted, it is as it was.
        val again = Store(da, scope); again.start().join(); assertEquals(amy.said(id), again.said(id)); assertNotNull(again.music.shared.of(id))
        // Ended: Ben keeps a copy, his own.
        assertNull(amy.music.shared.leave(id, copy = false)); assertNull(amy.said(id))
        ben.friends.take(); eventually("Ben's own now") { ben.music.shared.of(id) == null }
        assertFalse(ben.saved.music.lists.first { it.id == id }.shared); assertTrue("e" in ben.said(id)!!)
    }

    /** By an invite link: strangers to each other fill one playlist, until the link is off. */
    @Test fun byLink() = served { at ->
        val (amy, da) = person(at, "Amy"); val (ben, _) = person(at, "Ben"); val (cat, _) = person(at, "Cat"); val s = amy.music.shared
        var id = amy.music.newList("Road trip", list("a", "b")); assertNull(s.share(id, emptyList()) { id = it }); assertNull(s.of(id)!!.door)
        assertNull(s.openDoor(id)); val link = PlaylistLinks.invite(s.of(id)!!)!!; val l = parseLink(link)!!; assertEquals(Gives.Fill, l.gives)
        val (lid, key, door) = l.address.split('.')
        val (a, why) = ben.music.shared.peek(lid, key, door); assertNull(why); assertEquals("Road trip", a!!.name); assertEquals(2, a.songs); assertEquals(1, a.people); assertNull(ben.music.shared.of(id))
        assertNull(ben.music.shared.join(a, door)); assertEquals("ab", ben.said(id)); assertNull(ben.music.shared.of(id)!!.door, "the link is its maker's")
        // No friends of each other, yet each sees who is in it, and adds.
        ben.music.addTo(id, list("c")); eventually("Ben's song", { amy.friends.take() }) { amy.said(id) == "abc" }
        assertEquals("Ben", s.of(id)!!.people.single { it.key != s.me }.let(s::nameOf))
        // The same link on her other device.
        val (amy2, db) = person(at, "Amy"); db.secrets[friendSecret(amy2.saved.profile)] = da.secrets[friendSecret(amy.saved.profile)]!!; amy2.music.shared.refresh(); assertEquals(link, PlaylistLinks.invite(amy2.music.shared.of(id)!!))
        // Taken out, it lets nobody in again; a new one does, until it is off.
        assertNull(s.putOut(id, ben.friends.identity()!!.key)); assertNull(s.of(id)!!.door)
        ben.music.shared.refresh(); assertNull(ben.music.shared.of(id)); assertNotNull(ben.music.shared.join(a, door)); assertNotNull(cat.music.shared.peek(lid, key, door).second)
        assertNull(s.openDoor(id)); val next = s.of(id)!!.door!!; assertNotEquals(door, next); assertNull(cat.music.shared.join(a, next)); assertEquals("abc", cat.said(id))
        assertNull(s.shutDoor(id)); assertNull(s.of(id)!!.door); assertNotNull(ben.music.shared.peek(lid, key, next).second); assertNotNull(cat.music.shared.of(id), "those in it stay")
    }

    /** A copy sent: read by who has the link, with nothing of the sender's own in it, nor readable where it is kept. */
    @Test fun copySent() = runBlocking<Unit> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), ""); val s = Store(d, scope); s.start().join()
        val own = Song("7", "Home", "subsonic:ab", "Me", art = "https://me:pw@home.example/c?t=token", ms = 9)
        val (at, why) = PlaylistLinks.make(s, "Road trip", list("a", "b") + own); assertNull(why)
        val link = PlaylistLinks.link(at!!); val l = parseLink(link)!!; assertEquals(Link(Gives.Playlist, at), l); assertEquals(l, parseLink("streamlah://playlist?code=ABC234&k=${at.substringAfter('.')}"))
        assertFalse("Road" in d.kept!!)
        val c = PlaylistLinks.read(d, l.address).first!!; assertEquals("Road trip", c.name); assertEquals(list("a", "b"), c.songs.take(2).map { it.first })
        assertEquals("Home" to FriendSongs.ID, c.songs[2].first.let { it.title to it.source }); assertNull(c.songs[2].first.art)
        assertNotNull(PlaylistLinks.read(d, "ABC234." + b64u(ByteArray(32))).second, "another key"); d.kept = null; assertNotNull(PlaylistLinks.read(d, l.address).second)
        // A very long one still goes, each song by its name.
        val long = (0 until 1000).map { Song("id$it" + "x".repeat(200), "Song $it", Audius.ID, "Artist", art = "https://a.example/" + "y".repeat(400), ms = 1) }
        val text = PlaylistLinks.said(s, "Long", long); assertTrue(text.encodeToByteArray().size <= 290 * 1024, "${text.length}"); assertEquals(1000, PlaylistLinks.heard(text)!!.songs.size)
        // Where a source is had goes with its songs.
        val x = Song("1", "A", "plugin:t", "B"); val from = SongFrom("Tunes", "https://t.example/l.json", "t", 1)
        val told = buildJsonObject { put("n", "P"); put("f", JsonArray(listOf(songSaid(x, from)["f"]!!))); put("s", JsonArray(listOf(JsonObject(songSaid(x, null) + ("i" to JsonPrimitive(0))), songSaid(x.copy(id = "2"), null)))) }
        assertEquals(listOf(from, null), PlaylistLinks.heard(told.toString())!!.songs.map { it.second })
        for (bad in listOf("", "{}", """{"n":"x","s":[]}""", """{"n":"x","s":[{"s":{"id":"/etc/x","title":"A","source":"audius"}}]}""")) assertNull(PlaylistLinks.heard(bad))
    }

    /** A second device of the same person: it has the list by itself, and what was left stays left. */
    @Test fun twoDevices() = served { at ->
        val (amy, da) = person(at, "Amy"); val (ben, _) = person(at, "Ben"); befriend(amy, ben)
        var id = amy.music.newList("Ours", list("a", "b")); amy.music.shared.share(id, amy.friends.book().friends) { id = it }
        ben.friends.take(); eventually("asked") { ben.music.shared.asks.isNotEmpty() }; ben.music.shared.answer(ben.music.shared.asks.single(), true)
        val (amy2, db) = person(at, "Amy"); db.secrets.putAll(da.secrets); amy2.music.shared.refresh()
        // Its profile has an id of its own here: the same key under it.
        db.secrets[friendSecret(amy2.saved.profile)] = da.secrets[friendSecret(amy.saved.profile)]!!; amy2.music.shared.refresh()
        assertEquals("ab", amy2.said(id))
        amy2.music.addTo(id, list("c")); eventually("from the second", { amy.friends.take() }) { amy.said(id) == "abc" }
        assertEquals(amy.friends.identity()!!.key, amy.music.shared.of(id)!!.songs.first { it.song.id == "c" }.by)
        // Ben leaves without a copy: on his other devices it goes too.
        val was = ben.saved.music; assertNull(ben.music.shared.leave(id, copy = false))
        val other = was.taking(musicChanges("p", was, ben.saved.music)); assertTrue(other.lists.none { it.id == id })
        assertEquals("abc", amy.said(id))
    }

    /** The person's own sync and backups, beside a shared playlist. */
    @Test fun besideSyncAndBackup() {
        val m = MusicSaved(lists = listOf(own("a", "b"), OwnPlaylist("pl2", "Mine", list("c"))), sharedSeen = mapOf("list00001" to 5L))
        val out = musicEntries("p", m); assertEquals(setOf("SLmP|p|pl2"), out.keys.filter { it.startsWith("SLmP") }.toSet())
        // Shared now: what the person's sync said of it goes, and takes nothing away where it is shared already.
        val before = m.copy(lists = m.lists.map { it.copy(shared = false) })
        assertEquals("ab", m.taking(musicChanges("p", before, m)).lists.first { it.id == "list00001" }.songs.joinToString("") { it.id })
        assertEquals(9L, m.taking(mapOf("SLmH|p|list00001" to "9")).sharedSeen["list00001"]); assertEquals(5L, m.taking(mapOf("SLmH|p|list00001" to "2")).sharedSeen["list00001"])
        // A backup doesn't bring back what the others took out; restored where it isn't, it is the person's own.
        val old = MusicSaved(lists = listOf(own("a", "b", "gone")))
        assertEquals(2, m.merged(old).lists.first { it.id == "list00001" }.songs.size); assertFalse(MusicSaved().merged(old).lists.single().shared)
    }
}

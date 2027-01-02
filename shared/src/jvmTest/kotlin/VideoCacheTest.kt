package com.streamlah

import kotlinx.coroutines.*
import java.util.concurrent.Executors
import kotlin.test.*

/** What is streamed is kept while it is watched, and gone once it is finished: every way that can come about ([VideoCache]). */
class VideoCacheTest {
    /** A disk: what is on it stays as the app is closed (a new [VideoCache] with the same one). */
    private class Disk : VideoShelf {
        val kept: MutableMap<String, Long> = java.util.concurrent.ConcurrentHashMap(); @Volatile var list = emptySet<String>(); @Volatile var limit = -1L; @Volatile var left = 50_000_000_000L
        override val there get() = kept.isNotEmpty()
        override fun owners() = kept.toMap()
        override fun drop(owners: Set<String>) { owners.forEach(kept::remove) }
        /** What [drop] of a part was asked. */
        val parts: MutableList<Pair<String, Long>> = java.util.concurrent.CopyOnWriteArrayList()
        override fun drop(owner: String, before: Long) { parts += owner to before }
        override fun used() = kept.size * 1000L
        override fun most(bytes: Long) { limit = bytes }
        override fun free() = left
        override fun finished() = list
        override fun finished(owners: Set<String>) { list = owners }
    }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val clock = 10L * 24 * 3_600_000
    private val disk = Disk()
    private fun cache(on: CoroutineScope = scope) = VideoCache(disk, on, Dispatchers.IO.limitedParallelism(1), { clock }, 20)
    @AfterTest fun over() { scope.cancel(); main.close() }
    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking { withContext(main) { block() } }
    private suspend fun until(what: String, ok: () -> Boolean) { withTimeoutOrNull(5000) { while (!ok()) delay(5) } ?: fail(what) }
    private suspend fun VideoCache.started() = also { it.limit(500_000_000); until("it is on") { it.on } }

    @Test fun finishedGoesOnceLeft() = run {
        val c = cache().started(); c.open("a"); disk.kept["a"] = clock; disk.kept["b"] = clock
        // At nine tenths it is still watched: kept until it is left.
        c.finish("a"); delay(200); assertTrue("a" in disk.kept); until("it is written down") { disk.list == setOf("a") }
        c.letGo("a", true); until("finished, it is gone") { "a" !in disk.kept }
        assertTrue("b" in disk.kept, "another's stays"); until("nothing is left to delete") { disk.list.isEmpty() }
    }
    @Test fun nextEpisodeDeletesTheOneBefore() = run {
        val c = cache().started(); c.open("e1"); disk.kept["e1"] = clock
        c.open("e2"); disk.kept["e2"] = clock; c.letGo("e1", true)
        until("the one before is gone") { "e1" !in disk.kept }; assertTrue("e2" in disk.kept)
    }
    /** Another stream of the episode plays: what was kept of the one before goes, and not before it does. */
    @Test fun anotherStreamDeletesTheOneBefore() = run {
        var t = clock; val c = VideoCache(disk, scope, Dispatchers.IO.limitedParallelism(1), { t }, 20).started()
        fun to(url: String) { c.open("a", url); if (t > clock) c.letGo("a", false); t += 1000 }
        to("http://a/1"); c.shown("a"); c.shown("a")
        // One that doesn't play: back to the first, nothing gone.
        to("http://a/2"); to("http://a/1"); c.shown("a"); delay(50); assertEquals(emptyList(), disk.parts.toList())
        val at = t; to("http://a/3"); delay(50); assertEquals(emptyList(), disk.parts.toList(), "not until it plays")
        c.shown("a"); until("what was used before it was opened") { disk.parts.toList() == listOf("a" to at) }
        c.shown("a"); delay(50); assertEquals(1, disk.parts.size, "once")
    }
    /** An episode left for another of its title goes, wherever it was left; gone back into, it stays. */
    @Test fun anotherEpisodeDeletesTheOneBefore() = run {
        fun dir() = java.io.File.createTempFile("video", "").let { it.delete(); it.mkdirs(); it }
        val real = DesktopPlatform(dir(), dir(), scope); val c = cache().started()
        val s = Store(object : Platform by real { override val videoCache get() = c }, scope)
        val t = Title("T", "/t", "S", type = "TvSeries"); val (e1, e2) = listOf(1, 2).map { Episode("E$it", 1, it, "/e$it", null, null, null) }
        val (o1, o2) = listOf(videoOwner(t, "/e1"), videoOwner(t, "/e2"))
        for (history in listOf(true, false)) {
            s.setPrefs { it.copy(history = history) }
            c.open(o1); disk.kept[o1] = clock; disk.kept["other"] = clock; s.opened(t, e1); c.letGo(o1, false); delay(150); assertTrue(o1 in disk.kept, "half watched, it can be gone on with")
            c.open(o2); disk.kept[o2] = clock; s.opened(t, e2); until("the first is gone, history $history") { o1 !in disk.kept }
            assertTrue(o2 in disk.kept && "other" in disk.kept); c.letGo(o2, false); delay(150); assertTrue(o2 in disk.kept)
            // The first waits in a player of its own (a swipe away), and is gone back into: unfinished again.
            c.open(o1); disk.kept[o1] = clock; s.opened(t, e1); until("the second") { o2 !in disk.kept }
            c.open(o2); s.opened(t, e2); s.opened(t, e1); c.letGo(o1, false); delay(150); assertTrue(o1 in disk.kept); c.letGo(o2, false)
        }
    }
    @Test fun endedGoesAtOnce() = run {
        val c = cache().started(); c.open("a"); disk.kept["a"] = clock
        c.ended("a"); until("it is gone though its player is still there") { "a" !in disk.kept }
        // Gone back into: what that brings goes as it is left, wherever it was.
        disk.kept["a"] = clock; c.letGo("a", false); until("and again") { "a" !in disk.kept }
    }
    @Test fun lastPieceWrittenLateGoesToo() = run {
        val c = cache().started(); c.open("a"); disk.kept["a"] = clock; c.letGo("a", true)
        until("gone") { "a" !in disk.kept }; disk.kept["a"] = clock; until("the late piece too") { "a" !in disk.kept }
    }
    @Test fun closedBeforeItWentGoesAtTheNextStart() = run {
        val run1 = CoroutineScope(SupervisorJob() + main)
        val c = cache(run1).started(); c.open("a"); disk.kept["a"] = clock; disk.kept["half"] = clock; c.finish("a")
        until("it is written down") { disk.list == setOf("a") }; run1.cancel(); assertTrue("a" in disk.kept)
        cache().started(); assertTrue("a" !in disk.kept, "gone before anything is kept again"); assertTrue("half" in disk.kept, "the unfinished one can be gone on with")
    }
    @Test fun unfinishedStaysThreeDays() = run {
        val c = cache().started(); c.open("a"); disk.kept["a"] = clock; c.letGo("a", false); delay(200); assertTrue("a" in disk.kept)
        disk.kept["old"] = clock - VIDEO_KEPT_MS - 1; c.open("a"); until("the old one is gone") { "old" !in disk.kept }; assertTrue("a" in disk.kept)
    }
    /** As long as the link it last played with, and never under three days. */
    @Test fun unfinishedStaysAsItsLink() = run {
        val day = 24 * 3_600_000L
        for ((hours, days) in listOf(6 to 3, 24 to 3, 72 to 3, 168 to 7)) assertEquals(days * day, Prefs(reuseHours = hours).videoKeptMs())
        assertEquals(3 * day, Prefs(reuseLinks = false, reuseHours = 168).videoKeptMs())
        disk.kept["five"] = clock - 5 * day; disk.kept["eight"] = clock - 8 * day
        val c = cache(); c.limit(500_000_000, 7 * day); until("past seven days") { "eight" !in disk.kept && c.on }; assertTrue("five" in disk.kept)
        // Changed back to less: what is past it goes, the size the same.
        c.limit(500_000_000, 3 * day); until("past three") { "five" !in disk.kept }
    }
    @Test fun markedByHand() = run {
        val c = cache().started(); disk.kept["a"] = clock; disk.kept["b"] = clock; disk.kept["c"] = clock; c.finish(listOf("a", "b"))
        until("both are gone") { disk.kept.keys == setOf("c") }
    }
    @Test fun watchedAgainIsUnfinished() = run {
        val c = cache().started(); c.open("a"); c.finish("a"); c.letGo("a", true); c.open("a"); disk.kept["a"] = clock
        delay(200); assertTrue("a" in disk.kept, "not deleted under the one watching"); c.letGo("a", false); delay(200); assertTrue("a" in disk.kept)
        // Another quality of the one playing: the player that has it now says whether it is finished.
        c.open("a"); c.open("a"); c.letGo("a", true); delay(200); assertTrue("a" in disk.kept)
    }
    @Test fun offDeletesAll() = run {
        val c = cache().started(); disk.kept["a"] = clock; c.limit(0); assertFalse(c.on); until("all is gone") { disk.kept.isEmpty() }
        c.open("b"); c.letGo("b", true); delay(100); assertFalse(c.on)
    }
    @Test fun roomIsLeft() = run {
        assertEquals(500, videoRoom(500, VIDEO_ROOM_LEFT + 9000)); assertEquals(300, videoRoom(500, VIDEO_ROOM_LEFT + 300)); assertEquals(0, videoRoom(500, 1000))
        disk.left = 1_000_000_000; val c = cache(); c.limit(500_000_000); until("it was looked") { disk.limit == 0L }; delay(50); assertFalse(c.on)
    }
    @Test fun onlyWhatIsSaidToBe() = run {
        val c = cache(); c.belongs("http://a/v.mp4", "a"); assertEquals("a", c.ownerOf("http://a/v.mp4")); assertNull(c.ownerOf("http://b/v.mp4"))
        // Not to be kept after all: no longer.
        c.belongs("http://a/v.mp4", null); assertNull(c.ownerOf("http://a/v.mp4"))
    }
    /** A private space's: kept while it is open, half watched too, and gone as it locks; the profile's stays. */
    @Test fun hiddenGoesAsItLocks() = run {
        val c = cache().started(); val h = c.hiddenOwner("a"); assertNotEquals("a", h); assertNotEquals(h, cache().hiddenOwner("a"))
        c.belongsHidden("http://a/v.mp4", h); assertEquals(h, c.ownerOf("http://a/v.mp4")); until("written down first") { disk.list == setOf(h) }
        c.open(h); disk.kept[h] = clock; disk.kept["b"] = clock; c.letGo(h, false)
        c.open("b"); c.letGo("b", false); delay(200); assertTrue(h in disk.kept, "half watched, it stays while the space is open")
        c.forgetHidden(); assertNull(c.ownerOf("http://a/v.mp4")); until("gone") { h !in disk.kept }
        disk.kept[h] = clock; until("a late piece too") { h !in disk.kept }
        until("nothing is left to delete") { disk.list.isEmpty() }; assertTrue("b" in disk.kept)
    }
    @Test fun hiddenGoesUnderItsPlayer() = run {
        val c = cache().started(); val h = c.hiddenOwner("a"); c.belongsHidden("http://a/v.mp4", h); c.open(h); disk.kept[h] = clock
        c.forgetHidden(); until("gone though a player still has it") { h !in disk.kept }
        disk.kept[h] = clock; c.letGo(h, false); until("and what that wrote since") { h !in disk.kept }
    }
    @Test fun hiddenFinishedGoes() = run {
        val c = cache().started(); val h = c.hiddenOwner("a"); c.belongsHidden("http://a/v.mp4", h); c.open(h); disk.kept[h] = clock
        c.ended(h); until("ended, it is gone with the space still open") { h !in disk.kept }; c.letGo(h, true)
    }
    @Test fun hiddenLeftOpenGoesAtTheNextStart() = run {
        val run1 = CoroutineScope(SupervisorJob() + main); val c = cache(run1).started(); val h = c.hiddenOwner("a")
        c.belongsHidden("http://a/v.mp4", h); c.open(h); disk.kept[h] = clock; until("written down") { h in disk.list }; run1.cancel()
        cache().started(); assertTrue(h !in disk.kept)
    }
    /** The store's own: a space's video is kept under a name of its own, and locking deletes it. */
    @Test fun spaceKeepsUntilLocked() = run {
        fun dir() = java.io.File.createTempFile("video", "").let { it.delete(); it.mkdirs(); it }
        val real = DesktopPlatform(dir(), dir(), scope); val c = cache().started()
        val s = Store(object : Platform by real { override val videoCache get() = c }, scope)
        val t = Title("T", "/t", "S", type = "TvSeries"); val url = "https://cdn.example/v.m3u8"; val st = Stream("A", url, 720, "VIDEO", emptyMap(), false)
        assertTrue(s.openSpace("hunter22", again = true)); s.cached(t, "/e1", st)
        val h = assertNotNull(c.ownerOf(url)); assertNotEquals(videoOwner(t, "/e1"), h); disk.kept[h] = clock; disk.kept["b"] = clock
        s.lockSpace(); assertNull(s.space); until("gone") { h !in disk.kept }; assertTrue("b" in disk.kept)
        s.cached(t, "/e1", st); assertEquals(videoOwner(t, "/e1"), c.ownerOf(url))
    }
    @Test fun localServersOnlyThisRun() {
        val far = "http://cdn.example/1.ts"; val near = "http://127.0.0.1:41233/s/1.ts"
        assertEquals(videoPiece("a", far, 1), videoPiece("a", far, 2)); assertEquals(videoPiece("a", near, 1), videoPiece("a", near, 1))
        assertNotEquals(videoPiece("a", near, 1), videoPiece("a", near, 2)); assertNotEquals(videoPiece("a", far, 1), videoPiece("b", far, 1))
    }
    /** What the app says is to be kept, by what gives it. */
    @Test fun whichAreKept() = run {
        val real = DesktopPlatform(java.io.File.createTempFile("video", "").let { it.delete(); it.mkdirs(); it }, java.io.File.createTempFile("video", "").let { it.delete(); it.mkdirs(); it }, scope)
        val c = cache(); val s = Store(object : Platform by real { override val videoCache get() = c }, scope)
        fun kept(url: String, source: String = "S", type: String = "TvSeries", torrent: Boolean = false): Boolean {
            val st = Stream("A", url, 720, "VIDEO", emptyMap(), false).let { if (torrent) it.copy(url = "magnet:?xt=urn:btih:" + "a".repeat(40)) else it }
            s.cached(Title("T", "/t", source, type = type), "/e1", st); return c.ownerOf(st.url) != null }
        assertTrue(kept("https://cdn.example/v.m3u8")); assertTrue(kept("http://127.0.0.1:41233/v.mp4"), "an extension's own server")
        assertFalse(kept("https://cdn.example/l.m3u8", type = "Live")); assertFalse(kept("https://cdn.example/d.mp4", source = DIRECT)); assertFalse(kept("https://cdn.example/x.mp4", source = LIVE))
        assertFalse(kept("file:///a.mp4")); assertFalse(kept("", torrent = true))
    }
    @Test fun wholeLengths() {
        assertEquals(900, wholeLength(mapOf("content-range" to listOf("bytes 100-199/900")), 100, -1)); assertEquals(900, wholeLength(emptyMap(), 100, 800))
        assertEquals(-1, wholeLength(mapOf("Content-Range" to listOf("bytes 0-1/*")), 0, -1))
    }
    /** Not chosen: the most there is to choose, but on a television; what was chosen stays, Off too. */
    @Test fun theMostUntilChosen() {
        assertEquals(VIDEO_CACHES.last(), Prefs().videoCacheMb(false)); assertEquals(0, Prefs().videoCacheMb(true))
        for (tv in listOf(false, true)) for (mb in listOf(0, 1000)) assertEquals(mb, Prefs(turning = Turning(videoCache = mb)).videoCacheMb(tv))
        // By the room there is, 2 GB left free: all of it, a part, none.
        val most = VIDEO_CACHES.last() * 1_000_000L
        assertEquals(most, videoRoom(most, 40_000_000_000)); assertEquals(1_500_000_000, videoRoom(most, 3_500_000_000)); assertEquals(0, videoRoom(most, 1_000_000_000))
    }
}

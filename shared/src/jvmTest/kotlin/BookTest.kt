package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Audiobooks heard in Music's player: from where it was left, at the person's speed, the next part after, its place kept, the sleep timer. */
class BookTest {
    /** Sound as a device would play it, what it was told written down. */
    private class Out : AudioOut {
        override var events: AudioEvents? = null
        val opened = mutableListOf<Pair<String, Long>>(); val headers = mutableListOf<Map<String, String>>(); val followed = mutableListOf<String?>(); val speeds = mutableListOf<Float>()
        @Volatile var pos = 0L; @Volatile var dur = 0L; @Volatile var going = false
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { opened += s.url to startMs; headers += s.headers; pos = startMs; going = true }
        override fun follow(s: MusicStream?, about: NowPlaying?) { followed += s?.url }
        override fun play() { going = true }; override fun pause() { going = false }; override fun seek(ms: Long) { pos = ms }; override fun stop() { going = false }
        override val positionMs get() = pos; override val durationMs get() = dur; override val playing get() = going; override val buffering = false
        override fun show(n: NowPlaying?) {}
        override fun speed(x: Float) { speeds += x }
    }
    private class P(real: Platform, val out: Out) : Platform by real {
        override fun audio(): AudioOut = out
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
    }

    private fun until(what: String, f: () -> Boolean) { val t = System.currentTimeMillis(); while (!runBlocking(Dispatchers.Main) { f() }) { if (System.currentTimeMillis() - t > 5_000) fail("waited for $what"); Thread.sleep(50) } }

    @Test fun heardAsMusic() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val out = Out()
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), out), scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val p = store.music.player
        val t = Title("Anthony Horowitz – Becoming Sherlock Audiobook", "/b", "GoldenAudiobooks/GoldenAudiobooks", "https://x/cover.jpg")
        val parts = (1..3).map { Episode("Part $it", 1, it, "https://ipaudio.club/0$it.mp3", null, null, null) }
        main {
            store.setPrefs { it.copy(listenSpeed = 1.5f) }
            store.books.linksOf = { _, d -> listOf(Stream("Golden", d, 0, "VIDEO", mapOf("Referer" to "https://goldenaudiobooks.com/"), false)) }
            store.books.play(t, parts, 1, 40_000, null, partial = false)
        }
        // From where it was left, with its source's headers, at the person's speed; its player open.
        until("it opens") { out.opened.isNotEmpty() }
        assertEquals("https://ipaudio.club/02.mp3" to 40_000L, out.opened.single()); assertEquals(mapOf("Referer" to "https://goldenaudiobooks.com/"), out.headers.single())
        assertEquals(1.5f, out.speeds.last()); assertTrue(p.open)
        main { assertEquals("Part 2", p.now?.title); assertEquals("Anthony Horowitz – Becoming Sherlock", p.now?.album) }
        // The next part readied to follow it.
        until("the next follows") { out.followed.lastOrNull() == "https://ipaudio.club/03.mp3" }
        // Where it is goes to Keep watching, as a video's does.
        out.dur = 600_000; out.pos = 95_000; Thread.sleep(400); main { store.books.save() }
        main { store.progress(t)!!.let { assertEquals(parts[1].data, it.data); assertEquals(95_000, it.positionMs); assertEquals(600_000, it.durationMs) } }
        // On and back half a minute.
        main { store.books.skip(30_000) }; assertEquals(125_000, out.pos)
        main { store.books.skip(-200_000) }; assertEquals(0, out.pos)
        // Faster: at once, and kept as the person's.
        main { store.books.speed(2f) }; assertEquals(2f, out.speeds.last()); main { assertEquals(2f, store.prefs.listenSpeed) }
        // A song is heard as it is.
        assertEquals(1f, p.rateOf(Song("s", "A song", Audius.ID)))
        // The sleep timer at the end of the part: nothing follows; at its end it waits at the next one's start, which Play starts.
        main { store.books.sleep(0) }
        until("nothing follows") { out.followed.last() == null }
        main { out.events!!.ended() }
        until("it waits") { !p.playing && p.now?.id == parts[2].data }
        assertEquals(1, out.opened.size)
        main { p.resume() }
        until("the next part starts") { out.opened.size == 2 }
        assertEquals("https://ipaudio.club/03.mp3" to 0L, out.opened.last()); assertFalse(p.holdAfter)
        // A timer of minutes pauses it then.
        main { store.books.sleep(15) }; main { assertNotNull(store.books.sleepAt); store.books.sleep(null); assertNull(store.books.sleepAt) }
        // Stopped, its place is kept.
        out.pos = 30_000; Thread.sleep(400); main { p.stop() }
        main { store.progress(t)!!.let { assertEquals(parts[2].data, it.data); assertEquals(30_000, it.positionMs) } }
        scope.cancel()
    }

    /** A book's name without "Audiobook" as its sites end it; a part that is only a number is a chapter. */
    @Test fun names() {
        assertEquals("Anthony Horowitz – Becoming Sherlock – The Red Circle", bookName("Anthony Horowitz – Becoming Sherlock – The Red Circle Audiobook"))
        assertEquals("Dune", bookName("Dune (Unabridged Audiobook)")); assertEquals("Audiobook", bookName("Audiobook")); assertEquals("Emma", bookName("Emma"))
        assertEquals("Part 2", partName(Episode("Part 2", 1, 2, "d", null, null, null), 1))
        assertEquals("Chapter 7", partName(Episode("7", null, null, "d", null, null, null), 6))
        assertEquals("Chapter 3", partName(Episode(null, null, null, "d", null, null, null), 2))
    }
}

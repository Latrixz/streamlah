package com.streamlah

import kotlinx.coroutines.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.*

/** The pictures over the line of time ([MpvThumbs]), with an mpv that does as the test has it: a video of 1000 seconds, a whole picture each [gap] seconds. */
class MpvThumbsTest {
    private class Core(val gap: Int = 5, /** Black to here, in seconds. */ val black: Int = 0) : MpvCore {
        val said = LinkedBlockingQueue<MpvCore.Heard>(); val opened = CopyOnWriteArrayList<String>(); val seeks = CopyOnWriteArrayList<Double>()
        /** The server turns away each seek of what is open, as mpv has it then: at the end, black. */
        @Volatile var refuses = false
        /** So many more openings fail. */
        @Volatile var closed = 0
        /** So many seeks after each opening go to the end, as some MKVs do. */
        @Volatile var slow = 0
        @Volatile private var slowLeft = 0
        @Volatile private var lost = false; @Volatile private var at = 0.0; @Volatile private var start = 0.0; @Volatile private var fresh = false
        private var wake: () -> Unit = {}
        override fun option(name: String, value: String) {}
        override fun get(name: String): String? = when (name) { "time-pos" -> "$at"; "duration" -> "1000"; else -> null }
        val asks = CopyOnWriteArrayList<String>(); /** What each opening was said to be. */ val formats = CopyOnWriteArrayList<String>()
        override fun set(name: String, value: String) { if (name == "demuxer-lavf-format") formats += value; if (name == "stream-lavf-o") asks += value; if (name == "start") start = value.toDoubleOrNull() ?: 0.0 }
        override fun command(vararg a: String): Int {
            when (a[0]) {
                "loadfile" -> { opened += a[1]; if (closed > 0) { closed--; said.put(MpvCore.Heard(7, reason = 4)) } else { slowLeft = slow; lost = slow > 0; go(start) } }
                "seek" -> { seeks += a[1].toDouble(); if (refuses) lost = true else if (slow > 0) lost = --slowLeft > 0; go(a[1].toDouble()) }
            }
            return 0
        }
        private fun go(to: Double) { at = if (lost) 1000.0 else (to / gap).toInt() * gap.toDouble(); fresh = true; said.put(MpvCore.Heard(21)); wake() }
        override fun start(onPicture: () -> Unit): Boolean { wake = onPicture; return true }
        override fun startSound() {}
        override fun wait(seconds: Double) = said.poll((seconds * 1000).toLong(), TimeUnit.MILLISECONDS) ?: MpvCore.Heard(0)
        override fun wakeup() {}
        override fun goOn(hook: Long) {}
        override fun fresh() = fresh.also { fresh = false }
        override fun picture(w: Int, h: Int): org.jetbrains.skia.Image = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h).use { s ->
            s.canvas.clear(if (lost || at < black) 0xFF000000.toInt() else 0xFF80A0C0.toInt()); s.makeImageSnapshot() }
        override fun stopPictures() {}
        override fun end() {}
    }
    private val source = MpvThumbs.Source("https://a.example/f.mkv", "test", "", emptyList(), file = true)
    private fun with(core: Core, leads: suspend (MpvThumbs.Source) -> String? = { null }, f: suspend (MpvThumbs) -> Unit) = runBlocking(Dispatchers.Main) {
        val t = MpvThumbs(core, leads); t.shape(16f / 9)
        try { f(t) } finally { t.end() }
    }
    private suspend fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!ok()) { assertTrue(System.currentTimeMillis() < end, what); delay(10) } }

    /** Bleach from a file host on a Mac: the seeks were turned away, and each picture after was the end's, black. Opened again instead, and the end's never shown. */
    @Test fun openedAgainWhenTurnedAway() = with(Core()) { t ->
        val core = coreOf(t); t.open(source, 100_000); until("the first") { t.apply { want(100_000) }.exact }
        core.refuses = true; t.want(400_000)
        until("opened again") { core.opened.size >= 2 }
        core.refuses = false
        until("its picture") { assertTrue(t.pictureMs < 990_000, "the end's picture"); t.exact }
        assertTrue(abs(t.pictureMs - 400_000) <= 10_000)
        // What was made before is kept.
        t.want(100_000); assertTrue(t.exact)
    }
    /** Files that go where they are told only at the third time aren't opened again and again for it. */
    @Test fun goesAtTheThird() = with(Core().apply { slow = 3 }) { t ->
        val core = coreOf(t); t.open(source, 400_000); t.want(400_000); until("its picture") { t.exact }
        assertEquals(1, core.opened.size); assertTrue(abs(t.pictureMs - 400_000) <= 10_000)
    }
    /** An opening that fails is tried again, a few times and no more. */
    @Test fun openingFails() = with(Core()) { t ->
        val core = coreOf(t); core.closed = 2; t.open(source, 200_000); t.want(200_000)
        until("its picture") { t.exact }; assertEquals(3, core.opened.size)
    }
    /** The black a film begins with isn't shown in place of other moments, only at its own. */
    @Test fun blackOnlyAtItsOwn() = with(Core(black = 5)) { t ->
        t.open(source, 0); t.want(0); until("its own") { t.exact }
        assertNotNull(t.picture); t.want(500_000); assertNull(t.picture)
        until("another") { t.exact }; t.want(300_000); assertNotNull(t.picture)
    }
    /** Whole pictures a minute apart: the one before a moment is its picture, not asked for again and again. */
    @Test fun farApart() = with(Core(gap = 60)) { t ->
        val core = coreOf(t); t.open(source, 0); t.want(0); until("the first") { t.exact }
        t.want(355_000); until("its picture") { t.exact }; assertEquals(300_000, t.pictureMs)
        val n = core.seeks.size; t.want(340_000); delay(200); assertTrue(t.exact); assertEquals(n, core.seeks.size)
    }
    /** Looked along, they are made all along it, those by the mouse first; none while the video has nothing to spare. */
    @Test fun filledAlong() = with(Core()) { t ->
        val core = coreOf(t); var spare = false
        t.open(source, 0); t.want(600_000); t.fill(1_000_000) { spare }; until("its own") { t.exact }
        delay(300); val n = core.seeks.size; assertTrue(n <= 2, "$n without anything to spare")
        spare = true; until("filled") { core.seeks.size >= n + 40 }
        assertTrue(core.seeks.drop(n).take(4).all { abs(it - 600) <= 60 }, "${core.seeks.drop(n).take(4)}")
        delay(300); for (s in 0..990) { t.want(s * 1000L); assertTrue(abs(t.pictureMs - s * 1000L) <= 15_000, "at $s s that of ${t.pictureMs}") }
    }
    /** A file is opened where its address leads, and by the one given where that fails. */
    @Test fun openedWhereItLeads() = with(Core(), { "https://b.example/real.mkv" }) { t ->
        val core = coreOf(t); core.closed = 3; t.open(source, 0); t.want(0); until("its picture") { t.exact }
        // In parts over one connection at first, and as ever once that failed.
        assertEquals(listOf(true, false, false, false), core.asks.map { "multiple_requests=1" in it })
        assertEquals(listOf("https://b.example/real.mkv", "https://b.example/real.mkv", "https://b.example/real.mkv", source.url), core.opened.toList())
    }
    /** A list named as a picture (playlist.jpg) is said to be HLS, or mpv opens a photo; what is opened after it isn't. */
    @Test fun listNamedAsAPicture() = with(Core()) { t ->
        val core = coreOf(t); t.open(MpvThumbs.Source("https://a.example/720p/playlist.jpg", "test", "", emptyList(), list = true), 0); t.want(0); until("its picture") { t.exact }
        t.open(source, 0); t.want(0); until("the file's") { t.exact }
        assertEquals(listOf("hls", ""), core.formats.toList())
    }
    private fun coreOf(t: MpvThumbs) = MpvThumbs::class.java.getDeclaredField("mpv").apply { isAccessible = true }.get(t) as Core
}

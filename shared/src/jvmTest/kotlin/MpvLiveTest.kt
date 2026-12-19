package com.streamlah

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** mpv's player (Mac, Windows, iPhone) with a live channel: broken off while it plays, it is opened again at its edge, as a TV channel carries on. */
class MpvLiveTest {
    /** mpv as far as the player sees it: what it is told to open, and what it says, as the test says it. */
    private class Core : MpvCore {
        val said = LinkedBlockingQueue<MpvCore.Heard>()
        val opened = CopyOnWriteArrayList<String>()
        /** What it was set to, as mpv 0.41 (iPhone's) keeps it: its shadow colour is its back colour. */
        val props = java.util.concurrent.ConcurrentHashMap<String, String>()
        /** What it says when asked. */
        val says = java.util.concurrent.ConcurrentHashMap<String, String>()
        val commands = CopyOnWriteArrayList<List<String>>()
        override fun option(name: String, value: String) {}
        override fun get(name: String): String? = says[name]
        /** The names it was set, in turn. */
        val sets = CopyOnWriteArrayList<String>()
        override fun set(name: String, value: String) { sets += name; props[if (name == "sub-shadow-color") "sub-back-color" else name] = value }
        override fun command(vararg a: String): Int { commands += a.toList(); if (a.firstOrNull() == "loadfile") opened += a[1]; return 0 }
        override fun start(onPicture: () -> Unit) = true
        override fun startSound() {}
        override fun wait(seconds: Double) = said.poll((seconds * 1000).toLong(), TimeUnit.MILLISECONDS) ?: MpvCore.Heard(0)
        override fun wakeup() {}
        override fun goOn(hook: Long) {}
        override fun fresh() = false
        override fun picture(w: Int, h: Int): org.jetbrains.skia.Image? = null
        override fun stopPictures() {}
        override fun end() {}
    }
    private object Host : MpvHost {
        override val agent = "test"
        override fun now() = System.currentTimeMillis()
        override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? = null
        override fun resolve(base: String, url: String) = url
        override fun keep(name: String, text: String) = name
        override fun path(url: String) = url
        override fun local(url: String) = ByteArray(0)
        override fun text(bytes: ByteArray, encoding: String?) = ""
        override fun language(code: String) = code
    }
    private fun until(what: String, ms: Long = 5000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { assertTrue(System.currentTimeMillis() < end, what); Thread.sleep(20) } }
    /** Opened, begun and showing a picture. */
    private fun playing(type: String): Pair<Core, MpvVideo> {
        val core = Core(); val video = MpvVideo(Host, core, 64, false)
        video.open(Stream("Channel 8", "https://tv.example/ch8", 0, type, emptyMap(), false), emptyList(), 0, false, 0, emptyList())
        until("opened") { core.opened.size == 1 }
        core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
        until("showing") { video.showing }
        return core to video
    }

    /** A subtitle background asked for is a box behind them on iPhone's mpv too (a user saw none); without one the shadow keeps its colour. */
    @Test fun subtitleBox() {
        val (core, video) = playing("MP4")
        try {
            video.look(Prefs(box = 100, edge = Edge.Outline))
            until("boxed") { core.props["sub-border-style"] == "background-box" }
            assertEquals("#ff000000", core.props["sub-back-color"]?.lowercase())
            video.look(Prefs(box = 0, edge = Edge.Shadow))
            until("not boxed") { core.props["sub-border-style"] == "outline-and-shadow" }
            assertEquals("#E6000000", core.props["sub-back-color"]); assertEquals("2", core.props["sub-shadow-offset"])
        } finally { video.release() }
    }

    /**
     * Settings saved that aren't the subtitles' or the picture's (a speed chosen) give mpv nothing again: they gave it every one, and the video
     * stuttered a moment on a computer. What did change is still given, and the shadow's colour after the box's (one on mpv 0.40).
     */
    @Test fun lookGivesOnlyWhatChanged() {
        val (core, video) = playing("MP4")
        try {
            video.look(Prefs()); until("looked") { "panscan" in core.sets }
            Thread.sleep(200); core.sets.clear()
            video.look(Prefs(speed = 1.75f)); Thread.sleep(300)
            assertEquals(listOf("volume"), core.sets.toList())
            video.look(Prefs(speed = 1.75f, fit = Fit.Zoom)); until("zoomed") { core.props["panscan"] == "1" }
            assertFalse("sub-font" in core.sets)
            for (round in 1..2) {
                video.look(Prefs(box = 100, edge = Edge.Shadow)); until("boxed $round") { core.props["sub-border-style"] == "background-box" }
                video.look(Prefs(box = 0, edge = Edge.Shadow)); until("shadow again $round") { core.props["sub-back-color"] == "#E6000000" }
            }
        } finally { video.release() }
    }

    /** Subtitle 2 from inside the video: mpv's secondary track, kept hidden (the app draws it under Subtitle 1), its line read as it plays; off again with none. */
    @Test fun secondFromInside() {
        val (core, video) = playing("MP4")
        try {
            video.selectSecond("m2")
            until("second") { core.props["secondary-sid"] == "2" }
            assertEquals("no", core.props["secondary-sub-visibility"])
            core.says["secondary-sub-text"] = "你好"; core.says["secondary-sub-start"] = "1.5"; core.says["secondary-sub-end"] = "3.25"
            assertEquals(Cue(1500, 3250, "你好"), kotlinx.coroutines.runBlocking { video.secondLine() })
            core.says["secondary-sub-text"] = ""
            assertNull(kotlinx.coroutines.runBlocking { video.secondLine() })
            video.selectSecond(null)
            until("off") { core.props["secondary-sid"] == "no" }
        } finally { video.release() }
    }

    /** A font file's letters: its folder given to libass once (it reads every font again each time), its family asked for; the three every device has without one. */
    @Test fun subtitleFont() {
        val (core, video) = playing("MP4")
        try {
            video.subFont(SubFont("Patrick Hand", "/d/subfonts/hand_400.ttf", "/d/subfonts/hand_400.ttf", "/d/subfonts")); video.look(Prefs(font = Letters.Hand))
            until("lettered") { core.props["sub-font"] == "Patrick Hand" }
            assertEquals("/d/subfonts", core.props["sub-fonts-dir"])
            video.look(Prefs(font = Letters.Hand, size = 120)); until("bigger") { core.props["sub-font-size"] == "48" }
            video.subFont(null); video.look(Prefs(font = Letters.Serif)); until("serif") { core.props["sub-font"] == "Georgia" }
        } finally { video.release() }
        assertEquals(1, core.sets.count { it == "sub-fonts-dir" })
    }
    @Test fun liveCarriesOn() {
        val (core, video) = playing("M3U8")
        try {
            // Its server broke off (an error), then it ran out (an end): opened again each time, the same address, never a failure.
            core.said.put(MpvCore.Heard(7, reason = 4))
            until("opened again after an error") { core.opened.size == 2 }
            assertNull(video.failure); assertFalse(video.ended); assertEquals(core.opened[0], core.opened[1])
            core.said.put(MpvCore.Heard(7, reason = 0))
            until("opened again after an end") { core.opened.size == 3 }
            assertNull(video.failure); assertFalse(video.ended)
        } finally { video.release() }
    }

    /**
     * HLS at an address that doesn't say so (as the iPhone's FFmpeg turns away): mpv reads it as a list of files and fails each in
     * turn. The first failure goes to the relay; mpv is stopped and what it still says is let go until the relay's address is opened.
     */
    @Test fun relayOutlastsTheFailures() {
        val core = Core()
        val video = MpvVideo(Host, core, 64, false) { _, _, _, always -> if (!always) null else { kotlinx.coroutines.delay(600); "http://127.0.0.1:1/w/ch8?u=x" } }
        try {
            video.open(Stream("Channel 8", "https://tv.example/ch8", 0, "M3U8", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            // The list read as files: each begins and fails, faster than the relay answers.
            repeat(4) { core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(7, reason = 4)) }
            until("the relay's address opened") { core.opened.size == 2 }
            assertNull(video.failure); assertEquals("http://127.0.0.1:1/w/ch8?u=x", core.opened[1])
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
            until("showing") { video.showing }
            assertNull(video.failure)
        } finally { video.release() }
    }

    /**
     * A file whose connection is slower than it plays (Google's downloads draw a slow one at random, a user's seek loaded for ever): asked
     * for again from where it is, on a new connection. Never where the server is this device's own (TorrServer, the relay).
     */
    @Test fun aSlowConnectionIsRedialled() {
        for (url in listOf("https://video-downloads.example/film.mkv", "http://127.0.0.1:8090/stream/film.mkv?play")) {
            val clock = object : MpvHost by Host { @Volatile var at = 1_000_000L; override fun now() = at }
            val core = Core(); val video = MpvVideo(clock, core, 64, false)
            try {
                video.open(Stream("Film", url, 2160, "VIDEO", emptyMap(), false), emptyList(), 1_500_000, false, 0, emptyList())
                until("opened") { core.opened.size == 1 }
                core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
                until("showing") { video.showing }
                // 1 GB in 1000 seconds: 1 MB/s to play, 0.4 coming, a second ahead, waiting for it.
                core.says += mapOf("time-pos" to "1500.0", "duration" to "1000.0", "file-size" to "1000000000", "cache-speed" to "400000", "demuxer-cache-time" to "1501.0", "paused-for-cache" to "yes", "pause" to "no", "seeking" to "no")
                fun redialled() = core.commands.any { it.firstOrNull() == "drop-buffers" }
                // Under 5 seconds: not yet.
                repeat(12) { clock.at += 300; Thread.sleep(60) }
                assertFalse(redialled(), url)
                repeat(20) { clock.at += 300; Thread.sleep(60) }
                if (url.contains("127.0.0.1")) { assertFalse(redialled(), url); continue }
                until("redialled") { redialled() }
                val i = core.commands.indexOfFirst { it.firstOrNull() == "drop-buffers" }
                assertEquals(listOf("seek", "1500.0", "absolute+exact"), core.commands.getOrNull(i + 1))
                // Fast enough again: no more.
                core.says["cache-speed"] = "15000000"; val n = core.commands.size
                repeat(25) { clock.at += 300; Thread.sleep(60) }
                assertTrue(core.commands.drop(n).none { it.firstOrNull() == "drop-buffers" })
            } finally { video.release() }
        }
    }

    /**
     * Another sound track chosen while a file plays: read again from where it is, as mpv doesn't for a file it holds unseekable (Google's
     * downloads), and the new sound began only minutes on. Not where the server sends only the whole file: that seek would land minutes on.
     */
    @Test fun anotherSoundIsReadFromHere() {
        for (parts in listOf(true, false)) {
            val host = object : MpvHost by Host { override suspend fun ranges(url: String, headers: Map<String, String>) = parts }
            val core = Core(); val video = MpvVideo(host, core, 64, false)
            try {
                video.open(Stream("Film", "https://video-downloads.example/film.mkv", 2160, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
                until("opened") { core.opened.size == 1 }
                core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
                until("showing") { video.showing }
                Thread.sleep(200)
                core.says += mapOf("time-pos" to "61.5", "seeking" to "no")
                video.selectAudio("3")
                until("chosen") { core.props["aid"] == "3" }
                Thread.sleep(200)
                val after = core.commands.dropWhile { it.firstOrNull() != "drop-buffers" }
                if (parts) assertEquals(listOf("seek", "61.5", "absolute+exact"), after.getOrNull(1)) else assertTrue(after.isEmpty(), "no seek where it can't jump")
            } finally { video.release() }
        }
    }

    @Test fun aRecordingStillFails() {
        val (core, video) = playing("VIDEO")
        try {
            core.said.put(MpvCore.Heard(7, reason = 4))
            until("failed") { video.failure != null }
            assertEquals(Failure.Other, video.failure); assertEquals(1, core.opened.size)
        } finally { video.release() }
    }

    /**
     * Another sound in HLS (MovieBox's ten-second pieces) is sought exactly from where it is, a piece before read: mpv's own going back
     * for it lost pieces of the picture, shown in blocks. Even while mpv says it is seeking (its own going back); not a live channel.
     */
    @Test fun hlsSoundIsSoughtExactly() {
        for (length in listOf("2700", "0")) {
            val core = Core(); val video = MpvVideo(Host, core, 64, false)
            try {
                video.open(Stream("Show", "https://img.example/hls/1080/index.m3u8", 1080, "M3U8", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
                until("opened") { core.opened.size == 1 }
                assertEquals("$HLS_BACK", core.props["hr-seek-demuxer-offset"])
                core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
                until("showing") { video.showing }
                Thread.sleep(200)
                core.says += mapOf("time-pos" to "125.2", "seeking" to "yes", "duration" to length)
                video.selectAudio("3")
                until("chosen") { core.props["aid"] == "3" }
                Thread.sleep(200)
                assertTrue(core.commands.none { it.firstOrNull() == "drop-buffers" })
                val seek = core.commands.lastOrNull { it.firstOrNull() == "seek" }
                if (length != "0") assertEquals(listOf("seek", "125.2", "absolute+exact"), seek) else assertNull(seek, "a live channel isn't sought")
            } finally { video.release() }
        }
        val core = Core(); val video = MpvVideo(Host, core, 64, false)
        try {
            video.open(Stream("Film", "https://video.example/film.mkv", 1080, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            assertEquals("0", core.props["hr-seek-demuxer-offset"], "a file seeks back to its whole picture itself")
        } finally { video.release() }
    }

    /** An HLS stream's sounds that mpv gives without languages are named as its first piece says (Korean, English, Hindi, Tamil, not Audio 1 to 4). */
    @Test fun hlsSoundsNamedByTheirPiece() {
        val list = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.4,\n0000.jpg\n#EXTINF:10.4,\n0001.jpg\n#EXT-X-ENDLIST\n"
        val asked = CopyOnWriteArrayList<String>()
        val host = object : MpvHost by Host {
            override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? { asked += url; return url to when {
                url.endsWith("index.m3u8") -> list.encodeToByteArray()
                url.endsWith("0000.jpg") -> TsLanguagesTest.piece(listOf(0x0f to "kor", 0x0f to "eng", 0x0f to null))
                else -> return null
            } }
            override fun resolve(base: String, url: String) = base.substringBeforeLast('/') + "/" + url
        }
        val core = Core(); val video = MpvVideo(host, core, 64, false)
        try {
            video.open(Stream("Show", "https://img.example/hls/1080/index.m3u8", 1080, "M3U8", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            core.says["track-list"] = """[{"id":1,"type":"video","selected":true},{"id":1,"type":"audio","selected":true,"ff-index":1},{"id":2,"type":"audio","ff-index":2},{"id":3,"type":"audio","ff-index":3}]"""
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
            until("showing") { video.showing }
            until("named") { video.audioTracks.map { it.label } == listOf("kor", "eng", "Audio") }
            assertEquals(listOf("kor", "eng", null), video.audioTracks.map { it.lang })
            assertEquals(listOf("https://img.example/hls/1080/index.m3u8", "https://img.example/hls/1080/0000.jpg"), asked.distinct())
        } finally { video.release() }
    }
}

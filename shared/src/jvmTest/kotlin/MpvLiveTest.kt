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
        /** Its tracks as it would list them now, where the test gives them so. */
        @Volatile var trackList: (() -> String)? = null
        override fun get(name: String): String? = if (name == "track-list") trackList?.invoke() ?: says[name] else says[name]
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
        @Volatile var back: (String?) -> Unit = {}
        override fun pictureBack(f: (String?) -> Unit) { back = f }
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
    private fun playing(type: String, host: MpvHost = Host): Pair<Core, MpvVideo> {
        val core = Core(); val video = MpvVideo(host, core, 64, false)
        video.open(Stream("Channel 8", "https://tv.example/ch8", 0, type, emptyMap(), false), emptyList(), 0, false, 0, emptyList())
        until("opened") { core.opened.size == 1 }
        core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
        until("showing") { video.showing }
        return core to video
    }

    /** The sound moved against the picture, on top of a delay the person's own mpv.conf sets, which is there again at none. */
    @Test fun movesTheSound() {
        val (core, video) = playing("VIDEO"); core.says["audio-delay"] = "0.100000"
        video.delaySound(150); until("later") { core.props["audio-delay"] == "0.25" }
        core.says["audio-delay"] = "0.250000"
        video.delaySound(-50); until("earlier") { core.props["audio-delay"] == "0.05" }
        video.delaySound(0); until("as it was") { core.props["audio-delay"] == "0.1" }
    }

    /** An HLS list with no length (FFmpeg gives a live one none) says it is live, for it to play at 1x; one with a length (an episode) and a file don't. */
    @Test fun saysLive() {
        val (core, video) = playing("M3U8")
        Thread.sleep(250); core.said.put(MpvCore.Heard(17))
        until("live") { video.live }
        val (core2, episode) = playing("M3U8").also { it.first.says["duration"] = "1440.0" }
        Thread.sleep(250); core2.said.put(MpvCore.Heard(17)); until("its length read") { episode.durationMs > 0 }
        assertFalse(episode.live)
        val (core3, file) = playing("VIDEO")
        Thread.sleep(250); core3.said.put(MpvCore.Heard(17)); Thread.sleep(300)
        assertFalse(file.live)
        listOf(video, episode, file).forEach { it.release() }
    }

    /** All of it loaded at once (its last minute, or from the video cache): a DASH list says itself whether it is a recording, whose length is there at once; a live one's isn't. */
    @Test fun dashSaysWhich() {
        for (type in listOf("static", "dynamic")) {
            val host = object : MpvHost by Host { override suspend fun load(url: String, headers: Map<String, String>, most: Int) = url to "<?xml version=\"1.0\"?><MPD type=\"$type\"><Period/></MPD>".toByteArray() }
            val (core, video) = playing("DASH", host).also { (c, _) -> c.says["file-format"] = "dash"; c.says["duration"] = "90.0"; c.says["demuxer-cache-time"] = "90.0" }
            if (type == "static") { until("its length", 2000) { video.durationMs == 90_000L }; assertFalse(video.live) }
            else { Thread.sleep(500); assertEquals(0, video.durationMs); core.says["duration"] = "98.0"; core.says["demuxer-cache-time"] = "98.0"; until("live") { video.live } }
            video.release()
        }
    }
    /** HLS too, by its list's end: a list of pieces, a list of sizes, and one with subtitles in it, whose pieces' list is read beside what plays. Without its end it may be a channel. */
    @Test fun hlsSaysWhich() {
        val sizes = "#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720"
        for (top in listOf("", "#EXTM3U\n$sizes\nlow.m3u8\n", "#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"English\",URI=\"en.m3u8\"\n$sizes,SUBTITLES=\"s\"\nlow.m3u8\n")) for (whole in listOf(true, false)) {
            val pieces = "#EXTM3U\n#EXTINF:4,\none.ts\n" + if (whole) "#EXT-X-ENDLIST\n" else ""
            val host = object : MpvHost by Host { override suspend fun load(url: String, headers: Map<String, String>, most: Int) = url to (if (top.isEmpty() || url == "low.m3u8") pieces else top).toByteArray() }
            val (core, video) = playing("M3U8", host).also { (c, _) -> c.says["file-format"] = "hls"; c.says["duration"] = "90.0"; c.says["demuxer-cache-time"] = "90.0" }
            if (whole) { until("its length", 2000) { video.durationMs == 90_000L }; assertFalse(video.live) }
            else { Thread.sleep(500); assertEquals(0, video.durationMs); core.says["duration"] = "98.0"; core.says["demuxer-cache-time"] = "98.0"; until("live") { video.live } }
            video.release()
        }
    }
    /** What mpv really says of a live stream (measured of Channel U and CNA Originals): a "duration" as far as it has loaded, growing. It is live and has no length; a recording's is there at once and stays. */
    @Test fun lengthThatGrows() {
        for (format in listOf("hls", "dash", "mpegts")) {
            val (core, video) = playing(if (format == "hls") "M3U8" else "VIDEO").also { (c, _) -> c.says["file-format"] = format; c.says["duration"] = "15.98"; c.says["demuxer-cache-time"] = "15.9" }
            Thread.sleep(500); assertEquals(0, video.durationMs, "$format: not a length yet"); assertFalse(video.live && format != "hls")
            core.says["duration"] = "23.98"; core.says["demuxer-cache-time"] = "23.8"; until("$format live") { video.live }
            core.says["duration"] = "39.98"; core.says["demuxer-cache-time"] = "39.8"; Thread.sleep(500); assertEquals(0, video.durationMs); assertTrue(video.live)
            assertEquals(LiveKind.Edge, video.liveKind(Title("A match", "https://a/m", "Some source", type = "Movie")))
            video.release()
            // A short episode, all of it loaded soon after: its length stays.
            val (c2, short) = playing("M3U8").also { (c, _) -> c.says["file-format"] = format; c.says["duration"] = "90.0"; c.says["demuxer-cache-time"] = "4.0" }
            until("$format length") { short.durationMs == 90_000L }; c2.says["demuxer-cache-time"] = "90.0"; Thread.sleep(500)
            assertEquals(90_000, short.durationMs); assertFalse(short.live); short.release()
        }
        // Taken for a recording at first (a DASH channel whose sound came well before its picture), and grown after.
        val (core, late) = playing("DASH").also { (c, _) -> c.says["file-format"] = "dash"; c.says["duration"] = "6.0"; c.says["demuxer-cache-time"] = "2.0" }
        until("a length") { late.durationMs == 6_000L }; core.says["duration"] = "14.0"; core.says["demuxer-cache-time"] = "5.0"
        until("live after all") { late.live && late.durationMs == 0L }; late.release()
        // An episode whose last piece runs over its list's length stays a recording.
        val (c3, over) = playing("M3U8").also { (c, _) -> c.says["file-format"] = "hls"; c.says["duration"] = "1440.0"; c.says["demuxer-cache-time"] = "30.0" }
        until("its length") { over.durationMs == 1_440_000L }; c3.says["duration"] = "1446.0"; c3.says["demuxer-cache-time"] = "1446.0"; Thread.sleep(500)
        assertFalse(over.live); assertEquals(1_446_000, over.durationMs); over.release()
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
            video.look(Prefs(speeds = Speeds(films = 1.75f))); Thread.sleep(300)
            assertEquals(listOf("volume"), core.sets.toList())
            video.look(Prefs(speeds = Speeds(films = 1.75f), fit = Fit.Zoom)); until("zoomed") { core.props["panscan"] == "1" }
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

    /** A site's file behind Cloudflare with its pass (x6.sokuja.uk): mpv's TLS is turned away with it, so it comes through the app's client. */
    @Test fun cloudflarePassComesThroughTheRelay() {
        val core = Core(); val asked = mutableListOf<Boolean>()
        val video = MpvVideo(Host, core, 64, false) { u, _, _, always -> synchronized(asked) { asked += always }; if (always) "http://127.0.0.1:1/w/ep.mp4?u=x" else null }
        try {
            video.open(Stream("Episode 12", "https://storages.example/ep.mp4", 0, "VIDEO", mapOf("Referer" to "https://site.example/", "Cookie" to "_ga=1; cf_clearance=abc"), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            assertEquals("http://127.0.0.1:1/w/ep.mp4?u=x", core.opened[0]); assertEquals(listOf(true), synchronized(asked) { asked.toList() })
            // Without a pass, as before: only where the source changes its requests.
            video.open(Stream("Episode 13", "https://storages.example/ep13.mp4", 0, "VIDEO", mapOf("Cookie" to "_ga=1"), false), emptyList(), 0, false, 0, emptyList())
            until("opened again") { core.opened.size == 2 }
            assertEquals("https://storages.example/ep13.mp4", core.opened[1]); assertEquals(listOf(true, false), synchronized(asked) { asked.toList() })
        } finally { video.release() }
    }

    /** Android's mpv, whose every stream comes through the app's relay: one to be kept goes through the cache by its own address (the relay's is another at each start), and by the relay where that fails or it isn't kept. */
    @Test fun keptByItsOwnAddress() {
        val shelf = object : VideoShelf { override val there = false; override fun owners() = emptyMap<String, Long>(); override fun drop(owners: Set<String>) {}; override fun drop(owner: String, before: Long) {}; override fun used() = 0L; override fun most(bytes: Long) {}
            override fun free() = 1L shl 40; override fun finished() = emptySet<String>(); override fun finished(owners: Set<String>) {} }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val rules = VideoCache(shelf, scope, kotlinx.coroutines.Dispatchers.Default, System::currentTimeMillis)
        val keep = object : VideoKeep { override val rules = rules; override val asApp = true; override val others = kotlinx.coroutines.flow.MutableSharedFlow<String>(); override val stale = kotlinx.coroutines.flow.MutableSharedFlow<String>()
            override suspend fun list(url: String, owner: String, headers: Map<String, String>, called: String, most: Int): Pair<String, ByteArray>? = null
            override fun told(owner: String): String? = null; override fun forget(owner: String) {}
            override fun through(url: String, owner: String, list: Boolean, called: String, looked: Boolean, dash: Boolean) = "kept:$owner:$called" }
        val core = Core(); val video = MpvVideo(Host, core, 64, false) { u, _, _, _ -> "http://127.0.0.1:1/w/" + u.substringAfterLast('/') }; video.keeps = keep
        fun open(url: String, n: Int): String { video.open(Stream("Episode", url, 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList()); until("opened") { core.opened.size == n }; return core.opened.last() }
        try {
            rules.limit(500_000_000); until("on") { rules.on }
            rules.belongs("https://a.example/1.mp4", "own")
            assertEquals("kept:own:https://a.example/1.mp4", open("https://a.example/1.mp4", 1))
            // Nothing came of it that way: by the relay, once.
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(7, 4, -13)); until("by the relay") { core.opened.size == 2 }; assertEquals("http://127.0.0.1:1/w/1.mp4", core.opened[1])
            // Another's (a trailer, a private space): never through the cache.
            assertEquals("http://127.0.0.1:1/w/2.mp4", open("https://a.example/2.mp4", 3))
        } finally { video.release() }
    }

    /**
     * The same site's file from an extension, which gives no pass with it (Sokuja's on an iPhone): mpv is turned away, the app's client isn't,
     * and it comes through that; the site's next at once. One that is gone, or that fails there too, is a failure as before.
     */
    @Test fun aRecordingsListIsReadOnce() {
        val lists = mapOf("https://a.example/1/index.m3u8" to "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"enc.key\",IV=0x01\n#EXTINF:10,\nhttps://b.example/0.ts\n#EXTINF:9,\n1.ts\n#EXT-X-ENDLIST\n",
            "https://a.example/sizes.m3u8" to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=1920x1080\nv/index.m3u8\n", "https://a.example/v/index.m3u8" to "#EXTM3U\n#EXTINF:10,\n0.ts\n#EXT-X-ENDLIST\n",
            "https://a.example/live.m3u8" to "#EXTM3U\n#EXTINF:10,\n0.ts\n")
        val asked = CopyOnWriteArrayList<String>(); val kept = java.util.concurrent.ConcurrentHashMap<String, String>()
        val host = object : MpvHost by Host {
            override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? { asked += url; return if (url.endsWith("enc.key")) url to ByteArray(16) { 7 } else lists[url]?.let { url to it.encodeToByteArray() } }
            override fun resolve(base: String, url: String) = java.net.URI(base).resolve(url).toString()
            override fun keep(name: String, text: String): String { kept[name] = text; return name }
        }
        val core = Core(); val video = MpvVideo(host, core, 64, false)
        fun open(url: String, whole: Boolean = true): String { val n = core.opened.size; video.open(Stream("红牛", url, 0, "M3U8", emptyMap(), false, wholeList = whole), emptyList(), 0, false, 0, emptyList()); until("opened") { core.opened.size == n + 1 }; return core.opened.last() }
        try {
            val a = open("https://a.example/1/index.m3u8")
            assertEquals("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"data:application/octet-stream;base64,BwcHBwcHBwcHBwcHBwcHBw==\",IV=0x01\n#EXTINF:10,\nhttps://b.example/0.ts\n#EXTINF:9,\nhttps://a.example/1/1.ts\n#EXT-X-ENDLIST\n", kept[a])
            assertEquals(listOf("https://a.example/1/index.m3u8", "https://a.example/1/enc.key"), asked.toList())
            // Of a list of sizes, the one that fits.
            assertTrue("https://a.example/v/0.ts" in kept[open("https://a.example/sizes.m3u8")]!!)
            // A live one, and one of another source: by its address, as before.
            assertEquals("https://a.example/live.m3u8", open("https://a.example/live.m3u8")); assertEquals("https://a.example/1/index.m3u8", open("https://a.example/1/index.m3u8", false))
        } finally { video.release() }
    }
    /** NetMirror's six languages: their lists and first pieces are had at once and kept here; one that doesn't come, or is locked, is read by its address. */
    @Test fun manySoundsAreHadAtOnce() {
        val pieces = "#EXTM3U\n#EXTINF:10,\n0.js\n#EXTINF:9,\n1.js\n#EXT-X-ENDLIST\n"
        fun master(n: Int) = "#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"t\",LANGUAGE=\"en\",NAME=\"English\",URI=\"t/en.m3u8\"\n" + (0 until n).joinToString("") { "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"l$it\",NAME=\"$it\",URI=\"s$it/a.m3u8\"\n" } +
            "#EXT-X-STREAM-INF:BANDWIDTH=2000,RESOLUTION=1280x720,AUDIO=\"a\",SUBTITLES=\"t\"\nv/720.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=854x480,AUDIO=\"a\",SUBTITLES=\"t\"\nv/480.m3u8\n"
        val asked = CopyOnWriteArrayList<String>(); val kept = java.util.concurrent.ConcurrentHashMap<String, String>(); val bytes = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val now = java.util.concurrent.atomic.AtomicInteger(); val most = java.util.concurrent.atomic.AtomicInteger()
        val host = object : MpvHost by Host {
            override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? {
                asked += url
                if ("sizes" in url) return url to master(url.substringAfter("sizes").substringBefore('.').toInt()).encodeToByteArray()
                assertEquals("https://net.example", headers["Referer"])
                val s = url.substringAfter("a.example/")
                if (s.startsWith("v/")) return url to pieces.encodeToByteArray()
                // Not answered for long, and not to be stopped, as a blocking request isn't.
                if (s == "s3/a.m3u8") return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Thread.sleep(12_000); null }
                if (s == "s4/a.m3u8") return url to pieces.replace("#EXTINF:10", "#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:10").encodeToByteArray()
                most(1); kotlinx.coroutines.delay(100); most(-1)
                return url to (if (s.endsWith("0.js")) ByteArray(300) else pieces.encodeToByteArray())
            }
            fun most(by: Int) { val n = now.addAndGet(by); most.accumulateAndGet(n, ::maxOf) }
            override fun resolve(base: String, url: String) = java.net.URI(base).resolve(url).toString()
            override fun keep(name: String, text: String): String { kept[name] = text; return "/kept/$name" }
            override fun keep(name: String, bytes: ByteArray): String? { bytes_(name, bytes.size); return "/kept/$name" }
            fun bytes_(name: String, n: Int) { bytes[name] = n }
        }
        val core = Core(); val video = MpvVideo(host, core, 64, false)
        fun open(url: String): String { val n = core.opened.size; video.open(Stream("Pushpa", url, 0, "M3U8", mapOf("Referer" to "https://net.example"), false), emptyList(), 0, false, 0, emptyList()); until("opened", 9000) { core.opened.size == n + 1 }; return kept[core.opened.last().removePrefix("/kept/")]!! }
        fun sounds(list: String) = Regex("AUDIO,.*URI=\"([^\"]*)\"").findAll(list).map { it.groupValues[1] }.toList()
        try {
            val list = open("https://a.example/sizes6.m3u8")
            val s = sounds(list)
            assertEquals(6, s.size, "every language is there to choose"); assertEquals("https://a.example/v/720.m3u8", list.trim().lines().last())
            for (i in listOf(0, 1, 2, 5)) {
                assertTrue(s[i].endsWith("-heard$i.m3u8") && '/' !in s[i], s[i])
                val own = kept[s[i]]!!.lines()
                assertEquals(s[i].replace(".m3u8", ".ts"), own[2]); assertEquals(300, bytes[own[2]])
                assertEquals("https://a.example/s$i/1.js", own[4]); assertTrue("#EXT-X-ENDLIST" in own)
            }
            assertEquals(listOf("https://a.example/s3/a.m3u8", "https://a.example/s4/a.m3u8"), s.slice(3..4))
            assertTrue(most.get() >= 4, "at once, not one after another: ${most.get()}")
            // Another size of it: the same sounds, not fetched again.
            asked.clear(); val n = core.opened.size; video.selectHeight(480); until("the other size", 9000) { core.opened.size == n + 1 }
            assertEquals(s.slice(0..2), sounds(kept[core.opened.last().removePrefix("/kept/")]!!).slice(0..2)); assertTrue(asked.none { it.endsWith("0.js") }, "$asked")
            // Two sounds open soon enough as they are.
            asked.clear(); assertEquals(listOf("https://a.example/s0/a.m3u8", "https://a.example/s1/a.m3u8"), sounds(open("https://a.example/sizes2.m3u8"))); assertTrue(asked.none { it.endsWith("0.js") })
        } finally { video.release() }
    }
    /** A DASH list sent on to another address (JioTV's, with a pass in it) is opened there, where its pieces are; one that isn't, at its own. */
    @Test fun dashOpensWhereItIsSentOnTo() {
        val asked = CopyOnWriteArrayList<String>(); var pass = 1
        val host = object : MpvHost by Host { override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray> { asked += url; return (if ("/jio/" in url) "https://cdn.example/live/index.mpd?pass=${pass++}" else url) to ByteArray(0) } }
        val core = Core(); val video = MpvVideo(host, core, 64, false)
        fun open(url: String, type: String): String { val n = core.opened.size; video.open(Stream("Channel", url, 0, type, emptyMap(), false), emptyList(), 0, false, 0, emptyList()); until("opened") { core.opened.size == n + 1 }; return core.opened.last() }
        try {
            assertEquals("https://cdn.example/live/index.mpd?pass=1", open("https://list.example/jio/1/manifest.mpd", "DASH"))
            assertEquals("https://a.example/x.mpd", open("https://a.example/x.mpd", "DASH"))
            asked.clear(); assertEquals("https://list.example/jio/1.mp4", open("https://list.example/jio/1.mp4", "VIDEO")); assertTrue(asked.isEmpty(), "only a DASH list")
        } finally { video.release() }
    }
    @Test fun refusedFileComesThroughTheRelay() {
        relayHosts = emptySet()
        var code = 206
        val host = object : MpvHost by Host { override suspend fun status(url: String, headers: Map<String, String>) = code }
        val core = Core(); val asked = CopyOnWriteArrayList<Boolean>()
        val video = MpvVideo(host, core, 64, false) { u, _, _, always -> asked += always; if (always) "http://127.0.0.1:1/w/x.mp4?u=$u" else null }
        fun open(url: String) = video.open(Stream("Sokuja", url, 1080, "VIDEO", mapOf("Referer" to "https://site.example/"), false), emptyList(), 0, false, 0, emptyList())
        fun refuse() { core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(7, reason = 4)) }
        try {
            // Gone: not asked for again.
            code = 404; open("https://refuses.example/gone.mp4"); until("opened") { core.opened.size == 1 }
            refuse(); until("failed") { video.failure != null }; assertEquals(1, core.opened.size)
            // Refused to mpv alone, and the relay fails as well: once, then a failure, and the site isn't kept.
            code = 206; open("https://refuses.example/broken.mp4"); until("opened again") { core.opened.size == 2 }
            refuse(); until("through the relay") { core.opened.size == 3 }; assertNull(video.failure)
            refuse(); until("failed there too") { video.failure != null }; assertEquals(3, core.opened.size); assertTrue(relayHosts.isEmpty())
            // Through the relay it shows, and the site's next goes that way from the first.
            open("https://refuses.example/1.mp4"); until("the next opened") { core.opened.size == 4 }
            assertEquals("https://refuses.example/1.mp4", core.opened[3])
            refuse(); until("through the relay") { core.opened.size == 5 }
            assertEquals("http://127.0.0.1:1/w/x.mp4?u=https://refuses.example/1.mp4", core.opened[4])
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21)); until("showing") { video.showing }; assertNull(video.failure)
            asked.clear(); open("https://refuses.example/2.mp4"); until("at once") { core.opened.size == 6 }
            assertEquals("http://127.0.0.1:1/w/x.mp4?u=https://refuses.example/2.mp4", core.opened[5]); assertEquals(listOf(true), asked.toList())
        } finally { video.release(); relayHosts = emptySet() }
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
                // 2 GB in 2000 seconds: 1 MB/s to play, 0.4 coming, a second ahead, waiting for it.
                core.says += mapOf("time-pos" to "1500.0", "duration" to "2000.0", "file-size" to "2000000000", "cache-speed" to "400000", "demuxer-cache-time" to "1501.0", "paused-for-cache" to "yes", "pause" to "no", "seeking" to "no")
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

    /** A server's limit for each person (PixelDrain's): not asked again for ever, as each time lets go of what is loaded; nor where it keeps up. Once it runs out it loads more before it goes on; the next video doesn't. */
    @Test fun aLimitedServerIsLetBe() {
        // What comes (1 MB/s to play), how often it is asked again in a minute.
        for ((speed, times) in listOf("1040000" to 0, "780000" to 1, "300000" to 3)) {
            val clock = object : MpvHost by Host { @Volatile var at = 1_000_000L; override fun now() = at }
            val core = Core(); val video = MpvVideo(clock, core, 64, false)
            try {
                video.open(Stream("Film", "https://pixeldrain.example/api/file/a", 1080, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
                until("opened") { core.opened.size == 1 }
                core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
                until("showing") { video.showing }
                core.says += mapOf("time-pos" to "1500.0", "duration" to "2000.0", "file-size" to "2000000000", "cache-speed" to speed, "demuxer-cache-time" to "1501.0", "paused-for-cache" to "yes", "pause" to "no", "seeking" to "no")
                fun asked() = core.commands.toList().count { it.firstOrNull() == "drop-buffers" }
                until("asked $times times at $speed", 15_000) { clock.at += 300; Thread.sleep(20); times == 0 || asked() == times }
                repeat(60) { clock.at += 600; Thread.sleep(50) }
                assertEquals(times, asked(), speed)
                assertEquals(if (times == 0) null else "10", core.props["cache-pause-wait"], speed)
                if (times == 0) continue
                // As slow as that no more, but far slower: a new connection may help again.
                core.says["cache-speed"] = "100000"; until("asked again at another speed", 15_000) { clock.at += 300; Thread.sleep(20); asked() > times }
                video.open(Stream("Next", "https://fast.example/b", 1080, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
                until("the next as ever") { core.props["cache-pause-wait"] == "1" }
            } finally { video.release() }
        }
    }

    /** 20 MB read ahead, full, is 8 seconds of a large film: not a slow connection, though it comes no faster than it plays; nearly empty, it is. */
    @Test fun aSmallReadAheadIsntRedialledWhenFull() {
        val clock = object : MpvHost by Host { @Volatile var at = 1_000_000L; override fun now() = at }
        val core = Core(); val video = MpvVideo(clock, core, 20, false)
        try {
            video.open(Stream("Film", "https://video-downloads.example/film.mkv", 2160, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
            until("showing") { video.showing }
            // 5 GB in 2000 seconds: 2.5 MB/s to play, a little less coming.
            core.says += mapOf("time-pos" to "100.0", "duration" to "2000.0", "file-size" to "5000000000", "cache-speed" to "2300000", "demuxer-cache-time" to "108.0", "paused-for-cache" to "no", "pause" to "no", "seeking" to "no")
            repeat(40) { clock.at += 300; Thread.sleep(60) }
            assertTrue(core.commands.none { it.firstOrNull() == "drop-buffers" })
            core.says += mapOf("demuxer-cache-time" to "101.0", "cache-speed" to "400000")
            until("asked again") { clock.at += 300; core.commands.any { it.firstOrNull() == "drop-buffers" } }
        } finally { video.release() }
    }

    /** Its last seconds, read to the end: nothing comes (no speed) and little is ahead, yet it isn't asked for again (the sound stopped a moment before the end). */
    @Test fun theEndIsntRedialled() {
        val clock = object : MpvHost by Host { @Volatile var at = 1_000_000L; override fun now() = at }
        val core = Core(); val video = MpvVideo(clock, core, 64, false)
        try {
            video.open(Stream("Episode", "https://video-downloads.example/ep.mp4", 1080, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
            until("showing") { video.showing }
            // 100 MB in 120 seconds, 8 seconds left, all of it read.
            core.says += mapOf("time-pos" to "112.0", "duration" to "120.0", "file-size" to "100000000", "cache-speed" to "0", "demuxer-cache-time" to "119.96", "paused-for-cache" to "no", "pause" to "no", "seeking" to "no")
            repeat(40) { clock.at += 300; Thread.sleep(60) }
            assertTrue(core.commands.none { it.firstOrNull() == "drop-buffers" })
        } finally { video.release() }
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

    /**
     * A sound mpv can't decode (Windows' TrueHD, a user's Harry Potter films: the picture in silence) gives way to the next it can,
     * each tried once; one turned off ("aid" no: muted by its track, the quiet player) is left off.
     */
    @Test fun soundNotDecodedTakesTheNext() {
        // As mpv lists them: the one asked for ("auto": the default) chosen, with its decoder, where it can be decoded here; let go of where not.
        fun Core.decodes(vararg can: String) { trackList = {
            val asked = props["aid"]?.takeIf { it != "auto" } ?: "1"
            """[{"id":1,"type":"video","selected":true},""" + listOf("1" to "truehd", "2" to "eac3", "3" to "aac").joinToString(",") { (id, c) ->
                """{"id":$id,"type":"audio","codec":"$c","default":${id == "1"},"selected":${id == asked && c in can}${if (id == asked && c in can) ",\"decoder-desc\":\"$c\"" else ""}}""" } + "]"
        } }
        val (core, video) = playing("VIDEO")
        try {
            // mpv's own choice, its default, let go of: the next, which plays.
            // Its "aid" reads no once it has let go of one; its setting doesn't.
            core.says["aid"] = "no"; core.decodes("eac3", "aac"); core.said.put(MpvCore.Heard(21))
            until("the next") { core.props["aid"] == "2" }
            Thread.sleep(300); val once = core.sets.count { it == "aid" }
            core.said.put(MpvCore.Heard(21)); Thread.sleep(300)
            assertEquals(once, core.sets.count { it == "aid" }, "a sound that plays is kept")
            // The person chooses the first again: it fails again, and the one that played comes back.
            video.selectAudio("1"); until("asked") { core.props["aid"] == "1" }
            Thread.sleep(200); assertEquals("1", core.props["aid"], "not judged before it plays")
            core.said.put(MpvCore.Heard(21)); until("back to the one that plays") { core.props["aid"] == "2" }
            // Nothing decodes (no sound out here): each tried once, then left.
            core.decodes(); core.said.put(MpvCore.Heard(21)); until("the third") { core.props["aid"] == "3" }
            Thread.sleep(300); val sets = core.sets.count { it == "aid" }
            core.said.put(MpvCore.Heard(21)); core.said.put(MpvCore.Heard(21)); Thread.sleep(400)
            assertEquals(sets, core.sets.count { it == "aid" }, "no more tries once each has failed")
        } finally { video.release() }
        val (quiet, muted) = playing("VIDEO")
        try {
            quiet.says["options/aid"] = "no"; quiet.says["aid"] = "no"; quiet.decodes(); quiet.said.put(MpvCore.Heard(21)); Thread.sleep(400)
            assertTrue(quiet.props["aid"] == null || quiet.props["aid"] == "no" || quiet.props["aid"] == "auto", "a sound turned off stays off")
        } finally { muted.release() }
    }

    /** The bar's Mute (issue 36) takes the sound track away: unmuted, the one chosen comes back, not mpv's first (French where English was chosen). */
    @Test fun unmutedKeepsTheSoundChosen() {
        val (core, video) = playing("VIDEO")
        try {
            core.trackList = { """[{"id":1,"type":"video","selected":true},{"id":1,"type":"audio","lang":"fre","default":true,"selected":${core.props["aid"] == "1"}},{"id":2,"type":"audio","lang":"eng","selected":${core.props["aid"] == "2"}}]""" }
            video.selectAudio("2"); until("English") { core.props["aid"] == "2" }; core.says["aid"] = "2"
            video.mute(true); until("muted") { core.props["aid"] == "no" }; core.says["aid"] = "no"
            video.mute(false); until("heard again") { core.props["aid"] != "no" }
            assertEquals("2", core.props["aid"], "English again, not mpv's default")
            // Another chosen while muted: kept, still silent, and heard once unmuted.
            core.says["aid"] = "2"; video.mute(true); until("muted again") { core.props["aid"] == "no" }; core.says["aid"] = "no"
            video.selectAudio("1"); Thread.sleep(300)
            assertEquals("no", core.props["aid"], "choosing a sound doesn't unmute")
            until("shown as chosen") { video.audioTracks.firstOrNull { it.on }?.id == "1" }
            video.mute(false); until("heard") { core.props["aid"] != "no" }
            assertEquals("1", core.props["aid"])
        } finally { video.release() }
    }

    /** The person's Mute on a live channel: mpv's sound switch, its track never taken away, so it plays on and is heard again at once (a track put on again after a while froze it). */
    @Test fun hushedLiveKeepsItsTrack() {
        val (core, video) = playing("M3U8")
        try {
            val aids = core.sets.count { it == "aid" }
            video.hush(true); until("silent") { core.props["mute"] == "yes" }
            Thread.sleep(200); video.hush(false); until("heard") { core.props["mute"] == "no" }
            assertEquals(aids, core.sets.count { it == "aid" }, "its sound track left as it was")
            assertNotEquals("no", core.props["aid"])
            // Hushed, a channel opened again (as it breaks off) or the next opened stays silent.
            video.hush(true); until("silent again") { core.props["mute"] == "yes" }
            video.open(Stream("Channel 5", "https://tv.example/ch5", 0, "M3U8", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("the next") { core.opened.size == 2 }
            assertEquals("yes", core.props["mute"]); assertNotEquals("no", core.props["aid"])
        } finally { video.release() }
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

    /**
     * An iPhone's picture made another way (its small window, and back): sought exactly where it was, whatever a seek before left HLS's
     * reading back at; HLS jumped ahead by up to a piece each time, and a file's picture stood still until it caught up (the owner). Not
     * what has no length, nor anything not yet begun.
     */
    @Test fun pictureBackStaysInItsPlace() {
        for (type in listOf("M3U8", "VIDEO")) {
            val (core, video) = playing(type)
            try {
                fun seeks(at: String?): List<List<String>> { core.commands.clear(); core.back(at); Thread.sleep(200); return core.commands.filter { it.firstOrNull() == "seek" } }
                core.props["hr-seek-demuxer-offset"] = "2.0"
                assertTrue(seeks(null).isEmpty())
                if (type == "VIDEO") assertTrue(seeks("125.2").isEmpty(), "no length")
                core.says["duration"] = "2700"
                assertEquals(listOf(listOf("seek", "125.2", "absolute+exact")), seeks("125.2"))
                if (type == "M3U8") { assertEquals(HLS_BACK.toDouble(), core.props["hr-seek-demuxer-offset"]?.toDouble()); seeks("4.0"); assertEquals(3.5, core.props["hr-seek-demuxer-offset"]?.toDouble(), "never from before its start") }
                assertEquals(1, core.opened.size, "not opened again")
            } finally { video.release() }
        }
    }
    /**
     * A list of MP4 pieces is opened again where it was, to the moment: mpv found every piece it had read before over as it began, the
     * picture still with the sound going on. It says where it was until mpv is there.
     */
    @Test fun pictureBackOfPiecesOpensAgain() {
        val list = "#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"i.mp4\"\n#EXTINF:6.0,\n1.m4s\n#EXTINF:6.0,\n2.m4s\n#EXT-X-ENDLIST\n"
        val host = object : MpvHost by Host { override suspend fun load(url: String, headers: Map<String, String>, most: Int) = url to list.encodeToByteArray() }
        val (core, video) = playing("M3U8", host)
        try {
            assertTrue(core.opened.single().endsWith("-pieces.edl"), "${core.opened}")
            core.says += mapOf("time-pos" to "125.2", "duration" to "2700"); until("there") { video.positionMs == 125_200L }
            core.says -= "time-pos"; core.commands.clear(); core.back("125.2")
            until("opened again") { core.opened.size == 2 }
            assertEquals(listOf("loadfile", core.opened[0], "replace", "-1", "start=125.2,hr-seek=yes"), core.commands.single { it.first() == "loadfile" })
            assertTrue(core.commands.none { it.first() == "seek" })
            Thread.sleep(900); assertEquals(125_200L, video.positionMs, "not at its start while it opens")
            // Back at once, before it is there: opened there again, not at the start.
            core.back(null); until("again") { core.opened.size == 3 }
            assertEquals("start=125.2,hr-seek=yes", core.commands.last { it.first() == "loadfile" }.last())
            core.says["time-pos"] = "126.0"; until("goes on") { video.positionMs == 126_000L }
        } finally { video.release() }
    }

    /**
     * HLS is never sought from before its start: FFmpeg refuses that, and every seek after came out where it was (the owner's sister: dragged
     * to 0:02, then back at 27:16 whatever she chose). A file is sought as it was.
     */
    @Test fun hlsIsNotSoughtBeforeItsStart() {
        for (at in listOf(.5, 2.0, 11.9, 12.0, 13.0, 1636.0)) { assertTrue(at - hlsBackAt(at) >= .49, "from $at"); assertTrue(hlsBackAt(at) in 0.0..HLS_BACK.toDouble()) }
        assertEquals(HLS_BACK.toDouble(), hlsBackAt(1636.0))
        fun with(type: String, url: String, then: (Core, MpvVideo) -> Unit) {
            val core = Core(); val video = MpvVideo(Host, core, 64, false)
            try { video.open(Stream("Show", url, 1080, type, emptyMap(), false), emptyList(), 0, false, 0, emptyList()); until("opened") { core.opened.size == 1 }; then(core, video) } finally { video.release() }
        }
        fun Core.last(n: Int): List<String> { until("sought") { commands.count { it.firstOrNull() == "seek" } == n }; return commands.last { it.firstOrNull() == "seek" } }
        with("M3U8", "https://img.example/hls/1080/index.m3u8") { core, video ->
            video.seekExactly(2_000); assertEquals(listOf("seek", "2.0", "absolute+exact"), core.last(1)); assertEquals("1.5", core.props["hr-seek-demuxer-offset"])
            video.seekExactly(249_000); assertEquals(listOf("seek", "249.0", "absolute+exact"), core.last(2)); assertEquals("12.0", core.props["hr-seek-demuxer-offset"])
            // The very start by a point inside its first piece, however it is asked for; elsewhere the nearest whole picture, as on a TV.
            video.seekExactly(0); assertEquals(listOf("seek", "0.5", "absolute+keyframes"), core.last(3)); video.seekTo(0); assertEquals(listOf("seek", "0.5", "absolute+keyframes"), core.last(4))
            video.seekTo(90_000); assertEquals(listOf("seek", "90.0", "absolute+keyframes"), core.last(5))
        }
        with("VIDEO", "https://video.example/film.mkv") { core, video ->
            video.seekExactly(2_000); core.last(1); assertEquals("0", core.props["hr-seek-demuxer-offset"]); video.seekTo(0); assertEquals(listOf("seek", "0.0", "absolute+keyframes"), core.last(2))
        }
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

    /** Another stream opened over one playing , the new one's address found slowly (the relay, a list of sizes). */
    private fun switching(pauseMeanwhile: Boolean): Pair<Core, MpvVideo> {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val core = Core(); val video = MpvVideo(Host, core, 64, false) { u, _, _, _ -> if ("slow" in u) gate.await(); null }
        video.open(Stream("First", "https://a.example/film.mp4", 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
        until("opened") { core.opened.size == 1 }
        core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
        until("showing") { video.showing }
        core.says["pause"] = "no"
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { video.open(Stream("Next", "https://b.example/slow.mp4", 0, "VIDEO", emptyMap(), false), emptyList(), 60_000, false, 0, emptyList()) }
        // The one before is paused at once: its sound isn't heard under the page a video opens with.
        until("the one before paused") { core.props["pause"] == "yes" }
        core.says["pause"] = "yes"
        // mpv saying so meanwhile isn't taken for a pause of the person's.
        Thread.sleep(500)
        assertEquals(1, core.opened.size); assertFalse(video.showing); assertTrue(video.going); assertFalse(video.playing)
        if (pauseMeanwhile) kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { video.pause() }
        gate.complete(Unit)
        until("the next opened") { core.opened.size == 2 }
        return core to video
    }
    /** The next plays once it is given to mpv. */
    @Test fun streamBeforeQuietWhileTheNextIsFound() {
        val (core, video) = switching(false)
        try { assertEquals("no", core.props["pause"]); assertEquals("https://b.example/slow.mp4", core.opened.last()) } finally { video.release() }
    }
    /** Paused by the person while the next was found: it stays paused. */
    @Test fun pausedWhileTheNextIsFound() {
        val (core, video) = switching(true)
        try { assertEquals("yes", core.props["pause"]); assertFalse(video.going) } finally { video.release() }
    }
}

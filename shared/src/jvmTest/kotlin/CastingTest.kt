package com.streamlah

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CastingTest {
    private val http = OkHttpClient()

    /** AirPlay is given what Apple's player opens: HLS and MP4 (the chosen one first among them) before files of no known kind, never MKV, torrents or protected ones. */
    @Test fun airplayTakesWhatApplesPlayerOpens() {
        fun s(name: String, url: String, q: Int = 1080, type: String = "VIDEO", drm: Boolean = false) = Stream(name, url, q, type, emptyMap(), drm)
        val mkv = s("[TB+] Knaben 1080p 10bit", "https://r2.example/hub/The.Odyssey.2026.1080p.mkv?X-Amz=1")
        val named = s("Duck Streams 1080p MKV", "https://debrid.example/play/abc")
        val bare = s("Pixeldrain", "https://pixeldrain.dev/api/file/mMGKt7Lu?download", 720)
        val hls720 = s("HLS 720", "https://cdn.example/hls/index.m3u8?t=1", 720, "M3U8")
        val hls1080 = s("HLS 1080", "https://cdn.example/hls/master.m3u8", 1080)
        val mp4 = s("MP4 480", "https://cdn.example/v.mp4", 480)
        val torrent = s("Torrent", "magnet:?xt=urn:btih:abc", 2160, TORRENT)
        val locked = s("ClearKey", "https://cdn.example/live.m3u8", 1080, drm = true)
        // The chosen one is an MKV: it is left out, and the others that surely play come first, nearest its quality.
        assertEquals(listOf(hls1080, hls720, mp4, bare), airplayOrder(mkv, listOf(mkv, named, bare, hls720, hls1080, mp4, torrent, locked)))
        // One of no known kind, chosen (a debrid's address, most often an MKV): after those that surely play.
        assertEquals(listOf(hls720, hls1080, bare), airplayOrder(bare, listOf(hls1080, hls720, bare)))
        // One that surely plays, chosen: itself first.
        assertEquals(listOf(hls720, mp4, hls1080), airplayOrder(hls720, listOf(hls1080, mp4, hls720)))
        // Nothing it can take: none, so the video stays here.
        assertEquals(emptyList(), airplayOrder(mkv, listOf(named, torrent, locked)))
        assertEquals(3, airplayOrder(hls1080, listOf(s("a", "https://x/1.mp4"), s("b", "https://x/2.mp4"), s("c", "https://x/3.mp4")), most = 3).size)
        // A debrid's bare address with its file named by the add-on (Torrentio's behaviorHints.filename, Roni's Roku): its kind is the file's.
        val torMkv = s("Torrentio TB 2160p", "https://torrentio.example/resolve/torbox/k/h/null/0").copy(file = "The Odyssey 2026 2160p HEVC.mkv")
        val torMp4 = s("Torrentio TB 1080p", "https://torrentio.example/resolve/torbox/k/i/null/1").copy(file = "The.Odyssey.2026.1080p.WEB.mp4")
        assertEquals(listOf(torMp4, bare), airplayOrder(torMkv, listOf(bare, torMkv, torMp4)))
    }

    /** A Stremio add-on's file name is kept with its address, as AirPlay goes by it. */
    @Test fun stremioFileNameKept() {
        val got = parseStreams("""{"streams":[{"name":"Torrentio\nTB 4k","title":"The Odyssey","url":"https://torrentio.example/resolve/torbox/k/h/null/0","behaviorHints":{"filename":"The Odyssey 2026.mkv"}}]}""", "Torrentio")
        assertEquals("The Odyssey 2026.mkv", got.links.single().file)
        assertEquals(emptyList(), airplayOrder(got.links.single(), emptyList()))
    }

    /** Subtitles AirPlay shows: named in the stream's list, a list of pieces put in a master of its own, each subtitle a list lined up with the video. */
    @Test fun subtitlesAddedToHls() {
        val subs = listOf(HlsSubs.Track("English", "eng", "http://p/s/1.m3u8"), HlsSubs.Track("Bahasa \"Melayu\"", "Malay", "http://p/s/2.m3u8"))
        val pieces = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg0.ts\n#EXTINF:4.5,\nseg1.ts\n#EXT-X-ENDLIST\n"
        val wrapped = HlsSubs.add(pieces, subs, "http://p/v/plain.m3u8")
        assertTrue(wrapped.contains("#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"sl\",NAME=\"English\",LANGUAGE=\"en\",DEFAULT=NO,AUTOSELECT=NO,URI=\"http://p/s/1.m3u8\""), wrapped)
        assertTrue(wrapped.contains("NAME=\"Bahasa 'Melayu'\",LANGUAGE=\"ms\""), wrapped)
        assertTrue(wrapped.trimEnd().endsWith("#EXT-X-STREAM-INF:BANDWIDTH=2000000,SUBTITLES=\"sl\"\nhttp://p/v/plain.m3u8"), wrapped)
        assertEquals(10.5, HlsSubs.seconds(pieces)); assertEquals("seg0.ts", HlsSubs.firstPiece(pieces))
        // A master: each stream names the group; one with subtitles of its own is left as it is.
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=1280x720\n720.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=300000\n360.m3u8\n"
        val m = HlsSubs.add(master, subs, "unused")
        assertEquals(2, Regex("SUBTITLES=\"sl\"").findAll(m).count()); assertEquals(2, Regex("TYPE=SUBTITLES").findAll(m).count())
        assertTrue(m.indexOf("TYPE=SUBTITLES") < m.indexOf("#EXT-X-STREAM-INF"))
        val own = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,SUBTITLES=\"x\"\na.m3u8\n"
        assertEquals(own, HlsSubs.add(own, subs, "unused"))
        assertEquals(pieces, HlsSubs.add(pieces, emptyList(), "unused"))
        // A subtitle's list, and its file lined up with pieces that begin at 1.4 s.
        // Cut as the video is, each piece the cues of its time.
        assertEquals(listOf(6.0, 4.5), HlsSubs.durations(pieces))
        assertTrue(HlsSubs.list("http://p/t/1", listOf(6.0, 4.5)).contains("#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:6.0,\nhttp://p/t/1/0.vtt\n#EXTINF:4.5,\nhttp://p/t/1/1.vtt\n#EXT-X-ENDLIST"))
        val vtt = "WEBVTT\r\n\r\n1\r\n00:00:01.000 --> 00:00:02.000\r\nHi\r\n\r\n00:07.000 --> 00:00:08.500 align:start\r\nThere\r\n\r\n"
        assertEquals("WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:126000,LOCAL:00:00:00.000\n\n1\n00:00:01.000 --> 00:00:02.000\nHi\n", HlsSubs.piece(vtt, 0.0, 6.0, 126000))
        assertEquals("WEBVTT\n\n00:07.000 --> 00:00:08.500 align:start\nThere\n", HlsSubs.piece(vtt, 6.0, 10.5, null))
        assertEquals("WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:126000,LOCAL:00:00:00.000\n\n00:00:01.000 --> 00:00:02.000\nHi", HlsSubs.lined("WEBVTT\r\n\r\n00:00:01.000 --> 00:00:02.000\r\nHi", 126000))
        assertEquals("WEBVTT\n\nx", HlsSubs.lined("WEBVTT\n\nx", null))
    }

    @Test fun messagesGoAndComeBack() {
        val m = CastV2.Message("sender-0", "receiver-0", CastV2.receiverNs, """{"type":"LAUNCH","appId":"CC1AD845","requestId":1}""" + "é".repeat(100))
        val back = CastV2.decode(CastV2.encode(m))
        assertEquals(m.source, back.source); assertEquals(m.destination, back.destination); assertEquals(m.namespace, back.namespace); assertEquals(m.payload, back.payload)
    }

    @Test fun loadSaysWhatAndWhere() {
        val sub = Subtitle("English", "https://x/en.srt")
        val o = CastV2.load(3, "http://192.168.1.5:4000/w/v/a.m3u8", "application/x-mpegURL", CastAbout("One Piece", "S1 E2", "https://x/p.jpg", "English"), 61_500, listOf(sub to "http://192.168.1.5:4000/w/t/b.vtt"), 1).toString()
        assertTrue("\"currentTime\":61.5" in o, o)
        assertTrue("\"trackContentType\":\"text/vtt\"" in o && "\"activeTrackIds\":[1]" in o && "\"title\":\"One Piece\"" in o, o)
        assertEquals("application/x-mpegURL", CastV2.contentType(Stream("a", "https://x/master.m3u8?t=1", 0, "VIDEO", emptyMap(), false), "http://h/v/a"))
        assertEquals("video/x-matroska", CastV2.contentType(Stream("a", "http://127.0.0.1:8090/stream/Show.mkv?link=x", 0, "VIDEO", emptyMap(), false), "http://h/v/a.mkv"))
    }

    @Test fun subtitlesBecomeWebVtt() {
        val srt = "1\r\n00:00:01,500 --> 00:00:03,000\r\nHello\r\n\r\n2\r\n00:00:04,000 --> 00:00:05,250\r\nWorld\r\n"
        val vtt = asVtt(srt)!!
        assertTrue(vtt.startsWith("WEBVTT\n\n"), vtt)
        assertTrue("00:00:01.500 --> 00:00:03.000\nHello" in vtt, vtt)
        assertTrue(!Regex("(?m)^1$").containsMatchIn(vtt), vtt)
        assertEquals("WEBVTT\n\n00:01.000 --> 00:02.000\nHi", asVtt("WEBVTT\n\n00:01.000 --> 00:02.000\nHi"))
        assertEquals(null, asVtt("[Script Info]\nTitle: x\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi"))
    }

    /** A site that wants its Referer, an HLS list whose pieces are relative, and a SubRip file: all through the relay, as a TV asks. */
    @Test fun relayPassesWhatTheTvCantAsk() {
        val site = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        Thread {
            while (!site.isClosed) runCatching {
                site.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val first = r.readLine(); val head = generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    seen += first + " | " + head.joinToString(";")
                    val path = first.split(' ')[1]
                    val (type, body) = when {
                        head.none { it.equals("Referer: https://site/", true) } -> "text/plain" to "no"
                        path.startsWith("/list.m3u8") -> "application/vnd.apple.mpegurl" to "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4,\nparts/one.ts\n#EXT-X-ENDLIST\n"
                        path.startsWith("/parts/one.ts") -> "video/mp2t" to "TSDATA"
                        path.startsWith("/en.srt") -> "application/x-subrip" to "1\n00:00:01,000 --> 00:00:02,000\nHi\n"
                        else -> "text/plain" to "?"
                    }
                    val code = if (body == "no") "403 Forbidden" else "200 OK"
                    c.getOutputStream().write("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }.apply { isDaemon = true; start() }
        val relay = CastRelay { http }
        try {
            val headers = mapOf("Referer" to "https://site/")
            val list = assertNotNull(relay.video("http://127.0.0.1:${site.localPort}/list.m3u8", headers))
            assertTrue(list.endsWith(".m3u8") && !list.contains("127.0.0.1:${site.localPort}"), list)
            val (code, type, text) = get(list)
            assertEquals(200, code); assertTrue(type.contains("mpegurl"), type)
            val piece = text.lines().first { it.startsWith("http") }
            assertTrue(piece.contains("/v/") && !piece.contains(":${site.localPort}"), text)
            assertTrue(Regex("URI=\"http://[^\"]+/v/").containsMatchIn(text), text)
            assertEquals("TSDATA", get(piece).third)
            val sub = assertNotNull(relay.subtitle("http://127.0.0.1:${site.localPort}/en.srt", headers))
            val (sc, st, sb) = get(sub)
            assertEquals(200, sc); assertTrue(st.startsWith("text/vtt"), st); assertTrue(sb.startsWith("WEBVTT") && "00:00:01.000 --> 00:00:02.000" in sb, sb)
            assertTrue(seen.all { "Referer: https://site/" in it }, seen.joinToString("\n"))
            // A TV's player asks before it fetches: it is let.
            val pre = http.newCall(Request.Builder().url(piece).method("OPTIONS", null).build()).execute().use { it.code to it.header("Access-Control-Allow-Origin") }
            assertEquals(204 to "*", pre)
            // Another word, another path: nothing.
            assertEquals(404, get(piece.replace(Regex("/[0-9a-f]{32}/"), "/0123456789abcdef0123456789abcdef/")).first)
        } finally { relay.close(); site.close() }
    }

    @Test fun relayGivesFilesInPieces() {
        val f = File.createTempFile("cast", ".mp4").apply { writeBytes(ByteArray(1000) { (it % 251).toByte() }); deleteOnExit() }
        val relay = CastRelay { http }
        try {
            val u = assertNotNull(relay.video("file://${f.path}", emptyMap()))
            http.newCall(Request.Builder().url(u).header("Range", "bytes=100-199").build()).execute().use { r ->
                assertEquals(206, r.code); assertEquals("bytes 100-199/1000", r.header("Content-Range")); assertEquals("video/mp4", r.header("Content-Type"))
                val b = r.body.bytes(); assertEquals(100, b.size); assertEquals((100 % 251).toByte(), b[0])
                assertEquals("*", r.header("Access-Control-Allow-Origin"))
            }
        } finally { relay.close() }
    }

    /** A download handed to another player on this device (Android's Play videos in): at 127.0.0.1, listening there alone, a downloaded HLS list's pieces too. */
    @Test fun localRelayGivesFilesOnThisDeviceAlone() {
        val dir = java.nio.file.Files.createTempDirectory("handed").toFile().apply { deleteOnExit() }
        File(dir, "v.m3u8").writeText("#EXTM3U\n#EXTINF:4,\nv0.ts\n#EXT-X-ENDLIST\n")
        File(dir, "v0.ts").writeText("TSDATA")
        val relay = CastRelay(local = true) { http }
        try {
            val list = assertNotNull(relay.video("file://${File(dir, "v.m3u8").path}", emptyMap()))
            assertTrue(list.startsWith("http://127.0.0.1:") && list.endsWith(".m3u8"), list)
            val (code, type, text) = get(list)
            assertEquals(200, code); assertTrue(type.contains("mpegurl"), type)
            val piece = text.lines().first { it.startsWith("http") }
            assertTrue(piece.startsWith("http://127.0.0.1:"), text)
            assertEquals("TSDATA", get(piece).third)
            // Not on this computer's other addresses: only this device's own apps reach it.
            val port = list.substringAfter("127.0.0.1:").substringBefore('/').toInt()
            val other = java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }
            if (other != null) assertTrue(runCatching { java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(other, port), 1000) } }.isFailure, "reached at $other")
        } finally { relay.close() }
    }

    /**
     * A DASH list through the relay (Android's mpv asks every stream through it, as it can't ask a site itself): its pieces come
     * through it too, by a BaseURL of its own, with the site's headers; a BaseURL of another site's address, and one written
     * relative to the list, are made the relay's as well. SkTech's live DASH found nothing at the relay's address before.
     */
    @Test fun relayPassesDashPieces() {
        val site = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val p = site.localPort
        Thread {
            while (!site.isClosed) runCatching {
                site.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val first = r.readLine(); val head = generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    seen += first + " | " + head.joinToString(";")
                    val path = first.split(' ')[1]
                    val (type, body) = when {
                        head.none { it.equals("User-Agent: Phone", true) } -> "text/plain" to "no"
                        path == "/live/out/cenc.mpd" -> "application/dash+xml" to """<?xml version="1.0"?><MPD type="dynamic"><Period id="1"><AdaptationSet><SegmentTemplate initialization="v/init.mp4" media="v/${'$'}Number${'$'}.m4s?t=1&amp;u=2"/></AdaptationSet></Period></MPD>"""
                        path == "/live/out/other.mpd" -> "application/dash+xml" to """<MPD><BaseURL>http://127.0.0.1:$p/cdn/</BaseURL><Period/></MPD>"""
                        path == "/live/out/rel.mpd" -> "application/dash+xml" to """<MPD><BaseURL>../media/</BaseURL><Period/></MPD>"""
                        path == "/live/out/v/7.m4s?t=1&u=2" -> "video/iso.segment" to "SEGMENT"
                        path == "/cdn/x.m4s" -> "video/iso.segment" to "CDN"
                        path == "/live/media/y.m4s" -> "video/iso.segment" to "REL"
                        else -> "text/plain" to "?"
                    }
                    val code = if (body == "no") "403 Forbidden" else if (body == "?") "404 Not Found" else "200 OK"
                    c.getOutputStream().write("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }.apply { isDaemon = true; start() }
        val relay = CastRelay(local = true) { http }
        try {
            val headers = mapOf("User-Agent" to "Phone")
            val list = assertNotNull(relay.video("http://127.0.0.1:$p/live/out/cenc.mpd", headers))
            val (code, type, text) = get(list)
            assertEquals(200, code); assertTrue(type.contains("dash+xml"), type)
            val base = assertNotNull(Regex("<BaseURL>([^<]+)</BaseURL>").find(text)?.groupValues?.get(1), text)
            assertTrue(base.startsWith("http://127.0.0.1:") && !base.contains(":$p/") && base.endsWith("/"), text)
            // As FFmpeg makes a piece's address: the BaseURL and the template's (XML's &amp; read as &).
            assertEquals("SEGMENT", get(base + "v/7.m4s?t=1&u=2").third)
            val other = Regex("<BaseURL>([^<]+)</BaseURL>").find(get(assertNotNull(relay.video("http://127.0.0.1:$p/live/out/other.mpd", headers))).third)!!.groupValues[1]
            assertTrue(!other.contains(":$p/"), other); assertEquals("CDN", get(other + "x.m4s").third)
            val rel = Regex("<BaseURL>([^<]+)</BaseURL>").find(get(assertNotNull(relay.video("http://127.0.0.1:$p/live/out/rel.mpd", headers))).third)!!.groupValues[1]
            assertTrue(!rel.contains(":$p/"), rel); assertEquals("REL", get(rel + "y.m4s").third)
            assertTrue(seen.none { "403" in it } && seen.all { "User-Agent: Phone" in it }, seen.joinToString("\n"))
        } finally { relay.close(); site.close() }
    }

    private fun get(url: String): Triple<Int, String, String> = http.newCall(Request.Builder().url(url).build()).execute().use { Triple(it.code, it.header("Content-Type").orEmpty(), it.body.string()) }
}

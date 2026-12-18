package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * NetMirror's Disney+ Hotstar played on a person's computer and failed on their phone, in CloudStream too, with only "malformed
 * playlist" (ExoPlayer's 3002) to go by. Its server sends its playlists only to a request from its own site (the Referer
 * net89.cc), else a "404 Not Found" page. [refusedBy] asks as the player does and says what came instead.
 */
class RefusedTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
    private val page = "<!DOCTYPE HTML PUBLIC \"-//IETF//DTD HTML 2.0//EN\">\n<html><head>\n<title>404 Not Found</title>\n</head><body>\n<h1>Not Found</h1>\n</body></html>"
    private val master = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aac\",URI=\"https://s30.freecdn31.top/files/1/a/0/0.m3u8\"\n" +
        "#EXT-X-STREAM-INF:BANDWIDTH=1000000,AUDIO=\"aac\",RESOLUTION=1920x1080\nhttps://s30.freecdn31.top/files/1/1080p/1080p.m3u8?in=x\n"
    private val sizes = "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:4.0,\n9117_000.woff2\n#EXT-X-ENDLIST\n"

    /** NetMirror's servers: each playlist only to its own site; [variantRefuses] where the list of one size refuses too. */
    private fun netMirror(variantRefuses: Boolean = false) = object : Platform by real {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val own = headers["Referer"]?.startsWith("https://net89.cc") == true
            return when {
                "tv.imgcdn.kim" in url -> if (own) Answer(200, master.encodeToByteArray()) else Answer(404, page.encodeToByteArray())
                "1080p.m3u8" in url -> if (own && !variantRefuses) Answer(200, sizes.encodeToByteArray()) else Answer(404, page.encodeToByteArray())
                else -> Answer(404, ByteArray(0))
            }
        }
    }
    private fun stream(referer: String?) = Stream("NetMirror", "https://tv.imgcdn.kim/newtv/hls/hs/1.m3u8?in=a::b::1::gs::t", 1080, "M3U8", referer?.let { mapOf("Referer" to it) } ?: emptyMap(), false)

    @Test fun pageInPlaceOfThePlaylist() = runBlocking {
        assertEquals(Refused("tv.imgcdn.kim", 404, "404 Not Found"), netMirror().refusedBy(listOf(stream(null))))
        assertEquals(Refused("tv.imgcdn.kim", 404, "404 Not Found"), netMirror().refusedBy(listOf(stream("https://net52.cc"))))
    }

    @Test fun theListOfOneSizeRefuses() = runBlocking {
        assertEquals(Refused("s30.freecdn31.top", 404, "404 Not Found"), netMirror(variantRefuses = true).refusedBy(listOf(stream("https://net89.cc"))))
    }

    /** Its list of one size, for a link it doesn't take (a bad or lapsed token): HTTP 200, and words, not a page (Neko's phone). */
    @Test fun wordsInPlaceOfThePlaylist() = runBlocking {
        val removed = object : Platform by real {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) =
                if ("tv.imgcdn.kim" in url) Answer(200, master.encodeToByteArray()) else Answer(200, "File Has been Removed.".encodeToByteArray())
        }
        assertEquals(Refused("s30.freecdn31.top", 200, null, "File Has been Removed."), removed.refusedBy(listOf(stream("https://net89.cc"))))
        // A video's bytes aren't words to quote.
        assertNull(firstWords("\u0000\u0001G@\u0011"))
        assertEquals("x".repeat(80) + "…", firstWords("\n  " + "x".repeat(200)))
    }

    @Test fun nothingWhereEachSendsItsPlaylist() = runBlocking {
        assertNull(netMirror().refusedBy(listOf(stream("https://net89.cc"))))
    }

    @Test fun refusalWithoutAPage() = runBlocking {
        val gone = Stream("Gone", "https://gone.example/live.m3u8", 0, "M3U8", emptyMap(), false)
        assertEquals(Refused("gone.example", 404, null, ""), netMirror().refusedBy(listOf(gone)))
    }

    @Test fun namesByPath() {
        assertEquals("https://a.b/x/720p.m3u8", againstBase("https://a.b/x/master.m3u8?t=1", "720p.m3u8"))
        assertEquals("https://a.b/y/720p.m3u8", againstBase("https://a.b/x/master.m3u8", "/y/720p.m3u8"))
        assertEquals("https://c.d/z.m3u8", againstBase("https://a.b/x/master.m3u8", "//c.d/z.m3u8"))
        assertEquals("404 Not Found", titleOf(page))
    }
}

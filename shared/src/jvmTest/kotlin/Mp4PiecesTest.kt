package com.streamlah

import kotlin.test.*

/** An HLS list of MP4 pieces as mpv's own list of pieces (EDL), which mpv seeks in where FFmpeg 6.0's HLS didn't. */
class Mp4PiecesTest {
    private val base = "https://media.example/s/cb84/"
    private fun at(u: String) = resolveAddress("${base}v.m3u8?t=1&s=x", u)

    /** cinezo.st's: pieces named .jpg beside their start (EXT-X-MAP); each address with its length in bytes, as an EDL wants it. */
    @Test fun cinezo() {
        val list = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-INDEPENDENT-SEGMENTS
            #EXT-X-MAP:URI="2b3a/bd36_init.jpg?k=fd34"
            #EXTINF:6.006000,
            2b3a/bd36_00001.jpg?k=fd34
            #EXTINF:4.5,
            2b3a/bd36_00002.jpg?k=fd34
            #EXT-X-ENDLIST
        """.trimIndent()
        val init = "${base}2b3a/bd36_init.jpg?k=fd34"; val one = "${base}2b3a/bd36_00001.jpg?k=fd34"; val two = "${base}2b3a/bd36_00002.jpg?k=fd34"
        assertEquals("# mpv EDL v0\n!mp4_dash,init=%${init.length}%$init\n%${one.length}%$one,length=6.006000\n%${two.length}%$two,length=4.5\n", mp4Pieces(list, ::at))
    }

    /** What mpv's HLS plays as it did: a list of sizes, a live channel, TS pieces, locked ones, byte ranges, breaks, or two starts. */
    @Test fun othersLeftAsHls() {
        val head = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n"
        val end = "#EXT-X-ENDLIST\n"
        assertNull(mp4Pieces("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv.m3u8\n", ::at))
        assertNull(mp4Pieces(head + "#EXTINF:6,\na.m4s\n", ::at))
        assertNull(mp4Pieces("#EXTM3U\n#EXTINF:6,\na.ts\n$end", ::at))
        assertNull(mp4Pieces(head + "#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:6,\na.m4s\n$end", ::at))
        assertNull(mp4Pieces(head + "#EXT-X-BYTERANGE:100@0\n#EXTINF:6,\na.m4s\n$end", ::at))
        assertNull(mp4Pieces(head + "#EXTINF:6,\na.m4s\n#EXT-X-DISCONTINUITY\n#EXTINF:6,\nb.m4s\n$end", ::at))
        assertNull(mp4Pieces(head + "#EXTINF:6,\na.m4s\n#EXT-X-MAP:URI=\"init2.mp4\"\n#EXTINF:6,\nb.m4s\n$end", ::at))
        // A key that locks nothing, and a sequence of breaks counted, are no hindrance.
        assertNotNull(mp4Pieces(head + "#EXT-X-DISCONTINUITY-SEQUENCE:0\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:6,\na.m4s\n$end", ::at))
    }
}

package com.streamlah

import kotlin.test.*

/** An HLS piece's sound tracks' languages, read from its MPEG-TS programme ([tsSoundLanguages]), and the piece found in its list. */
class TsLanguagesTest {
    companion object {
        /** A piece's first packets: its programme table and the programme, a picture first and then [sounds] (stream type, language). */
        fun piece(sounds: List<Pair<Int, String?>>, before: ByteArray = ByteArray(0)): ByteArray {
            fun packet(pid: Int, section: List<Int>) = ByteArray(188) { 0xff.toByte() }.also { p ->
                val head = listOf(0x47, 0x40 or (pid shr 8), pid and 0xff, 0x10, 0x00) + section
                head.forEachIndexed { i, b -> p[i] = b.toByte() }
            }
            fun table(id: Int, body: List<Int>): List<Int> { val len = body.size + 5 + 4; return listOf(id, 0xb0 or (len shr 8), len and 0xff, 0, 1, 0xc1, 0, 0) + body + listOf(0, 0, 0, 0) }
            val pat = table(0x00, listOf(0, 1, 0xf0, 0x00))
            val es = listOf(0x1b, 0xe1, 0x00, 0xf0, 0x00) + sounds.flatMapIndexed { i, (type, lang) ->
                val d = lang?.let { listOf(0x0a, 4) + it.map(Char::code) + 0 } ?: emptyList()
                listOf(type, 0xe1, 0x01 + i, 0xf0, d.size) + d
            }
            val pmt = table(0x02, listOf(0xe1, 0x00, 0xf0, 0x00) + es)
            return before + packet(0, pat) + packet(0x1000, pmt) + packet(0x100, emptyList())
        }
    }

    @Test fun languagesInOrder() {
        assertEquals(listOf("eng", "hin", "kor", "tam"), tsSoundLanguages(piece(listOf(0x0f to "eng", 0x0f to "hin", 0x0f to "kor", 0x0f to "tam"))))
        assertEquals(listOf("kor", null), tsSoundLanguages(piece(listOf(0x0f to "kor", 0x81 to "und"))), "und says nothing")
    }

    @Test fun behindAPicture() {
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + ByteArray(300) { 7 }
        assertEquals(listOf("eng", "kor"), tsSoundLanguages(piece(listOf(0x0f to "eng", 0x0f to "kor"), jpeg)))
    }

    /** Castle TV's films (Telegram 2530): five AAC sounds in every piece, of which Android had the first alone. */
    @Test fun soundsLeftOut() {
        val five = tsSounds(piece(listOf("hin", "kan", "mal", "tam", "tel").map { 0x0f to it }))
        assertEquals(listOf(0x101, 0x102, 0x103, 0x104, 0x105), five.map { it.pid })
        assertEquals(listOf("kan", "mal", "tam", "tel"), leftOut(five).map { it.lang }, "the first is Media3's own")
        assertEquals(emptyList(), leftOut(tsSounds(piece(listOf(0x0f to "eng")))), "one sound: nothing left out")
        assertEquals(emptyList(), leftOut(tsSounds(piece(listOf(0x0f to "eng", 0x81 to "hin")))), "one of each kind: both read")
        assertEquals(listOf("tam"), leftOut(listOf(PieceSound(9, 0x0f, "tam"), PieceSound(5, 0x0f, "hin"), PieceSound(7, null, "kan"))).map { it.lang }, "the lowest pid is its own; an unknown kind can't be read")
    }

    @Test fun notTs() {
        assertEquals(emptyList(), tsSoundLanguages("<html>no</html>".encodeToByteArray()))
        assertEquals(emptyList(), tsSoundLanguages(ByteArray(0)))
    }

    @Test fun firstPieceOfAList() {
        assertEquals("0000.jpg", firstPiece("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.4,\n0000.jpg\n#EXTINF:10.4,\n0001.jpg\n"))
        assertEquals("a.ts", firstPiece("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4,\na.ts\n"))
        assertNull(firstPiece("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:4,\na.ts\n"), "encrypted")
        assertNull(firstPiece("#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4,\na.m4s\n"), "fragmented MP4")
        assertNull(firstPiece("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv.m3u8\n"), "a list of sizes")
        assertNull(firstPiece("<html>"))
    }
}

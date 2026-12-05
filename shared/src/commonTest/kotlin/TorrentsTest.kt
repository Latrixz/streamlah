package com.streamlah

import kotlin.test.*

class TorrentsTest {
    private fun f(i: Int, path: String, mb: Long) = TorrentFile("$i", path, mb shl 20)
    @Test fun files() {
        val pack = listOf(f(0, "S/S01E01.mkv", 900), f(1, "S/S01E02.mkv", 950), f(2, "S/sample.mkv", 2000), f(3, "S/info.nfo", 1))
        assertEquals("1", pickFile(pack, "S01E02.mkv", null)?.id)
        assertEquals("0", pickFile(pack, null, 0)?.id)
        // Its place points at no video: the largest that isn't a sample.
        assertEquals("1", pickFile(pack, null, 3)?.id)
        assertEquals("1", pickFile(pack, "gone.mkv", null)?.id)
        assertEquals("3", pickFile(listOf(f(3, "a.iso", 4000)), null, null)?.id)
        assertNull(pickFile(emptyList<TorrentFile>(), null, null))
    }
    @Test fun seeds() {
        assertEquals(12, seedsIn("Torrentio 4k X 👤 12 💾 7 GB")); assertEquals(3, seedsIn("Seeders: 3")); assertEquals(0, seedsIn("Comet 1080p"))
    }
    @Test fun magnets() {
        assertEquals("abc0123456789abcdef0123456789abcdef01234", hashOf("magnet:?xt=urn:btih:ABC0123456789ABCDEF0123456789ABCDEF01234&dn=x"))
        assertNull(soOf("magnet:?xt=urn:btih:abc")); assertEquals(12, soOf(magnetOf("ab", "N a", emptyList(), 12)))
        assertEquals("magnet:?xt=urn:btih:ab&dn=N%20a", magnetOf("AB", "N a", listOf("dht:1"), null))
    }
}

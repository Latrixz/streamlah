package com.streamlah

import kotlin.test.*

class TorrentsTest {
    private fun f(i: Int, path: String, mb: Long) = TorrentFile("$i", path, mb shl 20)
    @Test fun files() {
        val pack = listOf(f(0, "S/S01E01.mkv", 900), f(1, "S/S01E02.mkv", 950), f(2, "S/sample.mkv", 2000), f(3, "S/info.nfo", 1))
        assertEquals("1", pickFile(pack, "S01E02.mkv", null)?.id)
        assertEquals("0", pickFile(pack, null, 0)?.id)
        // Its place points at no video: of a pack of episodes, the first (a sample isn't one).
        assertEquals("0", pickFile(pack, null, 3)?.id)
        assertEquals("0", pickFile(pack, "gone.mkv", null)?.id)
        // Not a pack: the largest that isn't a sample.
        assertEquals("1", pickFile(listOf(f(0, "F/extra.mkv", 900), f(1, "F/Film.mkv", 950), f(2, "F/sample.mkv", 2000)), null, null)?.id)
        assertEquals("3", pickFile(listOf(f(3, "a.iso", 4000)), null, null)?.id)
        assertNull(pickFile(emptyList<TorrentFile>(), null, null))
    }
    /** A pack sent without its file named or placed (Knaben's "The Mentalist S01-S08"): the episode asked for, by its file's name. */
    @Test fun theEpisodeAskedFor() {
        val pack = listOf(f(0, "M/Season 1/M.S01E01.mkv", 900), f(1, "M/Season 1/M.S01E05.mkv", 900), f(2, "M/Season 2/M.S02E05.mkv", 900), f(3, "M/Season 2/M.2x06.mkv", 900))
        assertEquals("1", pickFile(pack, null, null, 1, 5)?.id)
        assertEquals("2", pickFile(pack, null, null, 2, 5)?.id)
        assertEquals("3", pickFile(pack, null, null, 2, 6)?.id)
        // Files that name no season ("Season 1/05.mkv" aside): by the number alone; an episode with no season, the first of that number.
        assertEquals("1", pickFile(listOf(f(0, "A/Episode 01.mkv", 500), f(1, "A/Episode 02.mkv", 500)), null, null, 1, 2)?.id)
        assertEquals("1", pickFile(pack, null, null, null, 5)?.id)
        // What the source named or placed still wins; one not in the pack, its first.
        assertEquals("0", pickFile(pack, "M.S01E01.mkv", null, 1, 5)?.id)
        assertEquals("0", pickFile(pack, null, 0, 1, 5)?.id)
        assertEquals("0", pickFile(pack, null, null, 3, 1)?.id)
    }
    /** The next episode, or the next season, goes on in the pack that played the one before, where it holds it. */
    @Test fun theSamePackGoesOn() {
        val files = listOf(f(0, "M/Season 1/M.S01E01.mkv", 900), f(1, "M/Season 1/M.S01E02.mkv", 900), f(2, "M/Season 2/M.S02E01.mkv", 900))
        val hash = "abc0123456789abcdef0123456789abcdef01234"
        val played = Stream("Torrentio M.S01 · M.S01E01.mkv", magnetOf(hash, null, listOf("tracker:udp://t:1"), 0), 1080, TORRENT, emptyMap(), false, "M.S01E01.mkv", from = "Torrentio")
        val l = Torrents.Listed(hash, files, files[0])
        val next = samePack(played, l, 1, 2)!!
        // Its file by the episode: not the one the source named for the other, nor its place.
        assertNull(next.file); assertNull(soOf(next.url)); assertEquals(hash, hashOf(next.url)); assertTrue("&tr=" in next.url)
        assertEquals("1", pickFile(files, next.file, soOf(next.url), 1, 2)?.id)
        assertEquals("2", pickFile(files, next.file, soOf(next.url), 2, 1)?.id)
        assertNotNull(samePack(played, l, 2, 1))
        // Not in the pack, the one that played, another torrent's files, or not a magnet: none.
        assertNull(samePack(played, l, 3, 1)); assertNull(samePack(played, l, 1, 1)); assertNull(samePack(played, l, null, null))
        assertNull(samePack(played, Torrents.Listed("ff".repeat(20), files, files[0]), 1, 2))
        assertNull(samePack(played.copy(url = "https://x/a.torrent"), l, 1, 2))
    }
    /** Stream info: the whole pack's size and the file playing's, as a source says only one of them. */
    @Test fun sizesOfAPack() {
        val files = listOf(f(0, "M/Season 1/M.S01E01.mkv", 150), f(1, "M/Season 1/M.S01E02.mkv", 150), f(2, "M/Season 2/M.S02E01.mkv", 700))
        val hash = "abc0123456789abcdef0123456789abcdef01234"
        val s = Stream("Torrentio", magnetOf(hash, null, emptyList(), 0), 360, TORRENT, emptyMap(), false)
        assertEquals("1.0 GB" to "157 MB · M.S01E01.mkv", packSizes(s, Torrents.Listed(hash, files, files[0])))
        // Another torrent's files, none known, or not a torrent: nothing to say.
        assertNull(packSizes(s, Torrents.Listed("ff".repeat(20), files, files[0]))); assertNull(packSizes(s, null))
        assertNull(packSizes(s.copy(type = "VIDEO", url = "https://x/a.mp4"), Torrents.Listed(hash, files, files[0])))
    }
    @Test fun seeds() {
        assertEquals(12, seedsIn("Torrentio 4k X 👤 12 💾 7 GB")); assertEquals(3, seedsIn("Seeders: 3")); assertEquals(0, seedsIn("Comet 1080p"))
    }
    @Test fun magnets() {
        assertEquals("abc0123456789abcdef0123456789abcdef01234", hashOf("magnet:?xt=urn:btih:ABC0123456789ABCDEF0123456789ABCDEF01234&dn=x"))
        assertNull(soOf("magnet:?xt=urn:btih:abc")); assertEquals(12, soOf(magnetOf("ab", "N a", emptyList(), 12)))
        assertEquals("magnet:?xt=urn:btih:ab&dn=N%20a", magnetOf("AB", "N a", listOf("dht:1"), null))
    }
    /** TorrServer's own answers, as it gave them while a film played. */
    @Test fun stats() {
        fun o(t: String) = kotlinx.serialization.json.Json.parseToJsonElement(t) as kotlinx.serialization.json.JsonObject
        val t = o("""{"stat":3,"download_speed":5290000.5,"connected_seeders":22,"active_peers":25,"loaded_size":12000000,"bytes_read_useful_data":77000000}""")
        val c = o("""{"Readers":[{"Start":3,"End":12,"Reader":8}],"Pieces":{"8":{"Completed":true},"9":{"Completed":true},"10":{"Completed":false},"11":{"Completed":true}}}""")
        val s = statsOf(t, c, 2_956_400_000)
        assertEquals(22, s.seeds); assertEquals(25, s.peers); assertEquals(TorrentStage.Working, s.stage)
        // Of pieces 8 to 12, three are in.
        assertEquals(60, s.buffer)
        assertEquals("{1} MB/s|5.29", speedText(s.speed).let { "{1} MB/s|" + it.substringBefore(' ') })
        assertEquals("77.0 / 2956.4 MB", amountText(s.got, s.size))
        assertEquals("812 KB/s", speedText(812_400))
        assertEquals(-1, statsOf(t, null, 1).buffer)
        assertEquals(TorrentStage.Done, statsOf(t, null, 50_000_000).stage)
        assertEquals(TorrentStage.Waiting, statsOf(o("""{"stat":3,"download_speed":0,"active_peers":0}"""), null, 9).stage)
        assertEquals(TorrentStage.Details, statsOf(o("""{"stat":1}"""), null, 9).stage)
    }
}

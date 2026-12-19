package com.streamlah

import kotlin.test.*

/** Live TV's programme guide: XMLTV read a piece at a time, its times, and which channel each of its channels is. */
class GuideTest {
    private val now = utcMs(2026, 12, 18, 20, 47, 0)
    private val xml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE tv SYSTEM "xmltv.dtd">
<tv generator-info-name="test">
  <channel id="News1.sg@HD"><display-name lang="en">News One</display-name><display-name>N1</display-name><icon src="x.png"/></channel>
  <channel id="movies2"><display-name>Movies Two HD</display-name></channel>
  <channel id="kids3"><display-name>Kids Three</display-name></channel>
  <channel id="other"><display-name>Nobody's</display-name></channel>
  <programme start="20261218200000 +0000" stop="20261218203000 +0000" channel="News1.sg@HD"><title lang="en">World Today</title></programme>
  <programme start="20261219043000 +0800" stop="20261219053000 +0800" channel="News1.sg@HD"><title lang="en">Evening News &amp; Weather</title><sub-title>Part 9</sub-title><desc>The day&#39;s stories — 日本.</desc></programme>
  <programme start="20261218100000 +0000" stop="20261218110000 +0000" channel="News1.sg@HD"><title>Long gone</title></programme>
  <programme start="20261218191000 +0000" stop="20261218213000 +0000" channel="movies2"><title><![CDATA[The Long <Voyage> Home]]></title></programme>
  <programme start="20261218200000 +0000" stop="20261218210000 +0000" channel="other"><title>Not ours</title></programme>
  <programme start="20261218203000" stop="20261218210000" channel="kids3"><title>Space Cadets</title></programme>
</tv>"""
    private fun ch(name: String, id: String? = null, url: String = name) = Channel(Title(name, url, LIVE, type = "Live"), "", "p", "P", id)
    private val ours = listOf(ch("News One (1080p)", "News1.sg@SD"), ch("Movies Two"), ch("Kids Three [Geo-blocked]"), ch("Nobody here"))

    private fun read(bytes: ByteArray, piece: Int, chosen: Map<String, String> = emptyMap()): XmltvRead {
        val r = XmltvRead("http://g/guide.xml", now - GUIDE_BACK, now + GUIDE_AHEAD) { theirs -> matchGuide(ours, theirs, chosen) }
        var i = 0
        while (i < bytes.size) { val n = minOf(piece, bytes.size - i); r.feed(bytes.copyOfRange(i, i + n), n); i += n }
        return r.end()
    }

    @Test fun times() {
        assertEquals(utcMs(2026, 12, 18, 20, 30, 0), xmltvTime("20261219043000 +0800"))
        assertEquals(utcMs(2026, 12, 18, 20, 30, 0), xmltvTime("20261218203000"))
        assertEquals(utcMs(2026, 12, 18, 22, 0, 0), xmltvTime("20261218170000 -0500"))
        assertEquals(utcMs(2026, 12, 18, 20, 0, 0), xmltvTime("202612182000 +00:00"))
        assertNull(xmltvTime("soon"))
        assertEquals(utcMs(2026, 12, 18, 20, 0, 0), isoMs("2026-12-18T20:00:00.0000000Z"))
        assertEquals(utcMs(2026, 12, 18, 12, 0, 0), isoMs("2026-12-18T20:00:00+08:00"))
        assertEquals("2026-12-18T20:47:00Z", isoTime(now))
        assertEquals(now, isoMs(isoTime(now)))
    }

    @Test fun readsInPieces() {
        val bytes = xml.encodeToByteArray()
        val whole = read(bytes, bytes.size)
        // Cut anywhere (in a tag, in a word of two bytes), it reads the same.
        for (piece in listOf(1, 3, 7, 64)) assertEquals(whole.shows, read(bytes, piece).shows, "pieces of $piece")
        assertTrue(whole.seen)
        assertEquals(listOf("News1.sg@HD", "movies2", "kids3", "other"), whole.channels.map { it.id })
        assertEquals(listOf("News One", "N1"), whole.channels[0].names)
        val news = whole.shows["$LIVE|News One (1080p)"]!!
        // The one long gone is left out; the rest are as written.
        assertEquals(listOf("World Today", "Evening News & Weather"), news.map { it.name })
        assertEquals(Programme(utcMs(2026, 12, 18, 20, 30, 0), utcMs(2026, 12, 18, 21, 30, 0), "Evening News & Weather", "Part 9", "The day's stories — 日本."), news[1])
        assertEquals("The Long <Voyage> Home", whole.shows["$LIVE|Movies Two"]!!.single().name)
        assertEquals("Space Cadets", whole.shows["$LIVE|Kids Three [Geo-blocked]"]!!.single().name)
        assertNull(whole.shows["$LIVE|Nobody here"])
        assertEquals(3, whole.shows.size)
    }

    @Test fun matching() {
        val theirs = listOf(GuideChannel("News1.sg@HD", listOf("News One"), "g"), GuideChannel("movies2", listOf("Movies Two HD"), "g"), GuideChannel("other", listOf("Nobody's"), "g"))
        // By the playlist's id (its feed aside), then by name ("HD", "(1080p)" aside).
        assertEquals(mapOf("News1.sg@HD" to listOf("$LIVE|News One (1080p)"), "movies2" to listOf("$LIVE|Movies Two")), matchGuide(ours, theirs, emptyMap()))
        // Chosen by hand: another, or none.
        val chosen = mapOf("$LIVE|Nobody here" to "other", "$LIVE|Movies Two" to "")
        assertEquals(mapOf("News1.sg@HD" to listOf("$LIVE|News One (1080p)"), "other" to listOf("$LIVE|Nobody here")), matchGuide(ours, theirs, chosen))
        // One an earlier guide had is left to it.
        assertEquals(mapOf("movies2" to listOf("$LIVE|Movies Two")), matchGuide(ours, theirs, emptyMap(), setOf("$LIVE|News One (1080p)")))
        assertEquals("channel5", guideName("Channel 5 HD (1080p) [Not 24/7]"))
        assertEquals("hd", guideName("HD"))
    }

    @Test fun playlists() {
        val text = "#EXTM3U url-tvg=\"https://a.example/guide.xml.gz,https://b.example/g.xml\" x-tvg-url=\"https://a.example/guide.xml.gz\"\n#EXTINF:-1 tvg-id=\"News1.sg@SD\" tvg-logo=\"https://l/1.png\" group-title=\"News\",News One\nhttps://s/1.m3u8\n#EXTINF:-1,No id\nhttps://s/2.m3u8\n"
        assertEquals(listOf("https://a.example/guide.xml.gz", "https://b.example/g.xml"), m3uGuides(text))
        assertEquals(emptyList(), m3uGuides("#EXTINF:-1,x\nhttps://s/1.m3u8"))
        assertEquals(listOf("News1.sg@SD", null), parseM3u(text, "p", "P").map { it.guide })
    }

    @Test fun gzipInPieces() {
        val bytes = xml.encodeToByteArray()
        val out = java.io.ByteArrayOutputStream(); java.util.zip.GZIPOutputStream(out).use { it.write(bytes) }
        for (b in listOf(bytes, out.toByteArray())) {
            val got = java.io.ByteArrayOutputStream()
            eachChunk(BytesAt(b)) { x, n -> got.write(x, 0, n) }
            assertContentEquals(bytes, got.toByteArray())
        }
    }

    @Test fun jellyfinChannelsPlayAtOnce() {
        val t = Title("News One", JELLYFIN_LIVE + "abc", "$SERVER_PLUGIN/Home")
        assertTrue(Channel(t, "", t.source, "Home").plays)
        assertTrue(ch("x").plays)
        assertFalse(Channel(Title("x", "live:1", "Some/Source"), "", "s", "S").plays)
    }
}

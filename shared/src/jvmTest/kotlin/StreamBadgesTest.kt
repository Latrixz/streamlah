package com.streamlah

import kotlin.test.*

class StreamBadgesTest {
    private fun kinds(name: String) = badgesOf(streamFace(name)).map { it.kind to it.main }

    /** A torrent's name: its quality, light, languages, several languages, codec, sound, release and seeders, each once. */
    @Test fun torrentio() {
        assertEquals(
            listOf(BadgeKind.Quality to "4K", BadgeKind.Light to "DV", BadgeKind.Light to "HDR10+", BadgeKind.Language to "ENG", BadgeKind.Language to "HIN", BadgeKind.Multi to "MULTI",
                BadgeKind.Codec to "HEVC", BadgeKind.Sound to "ATMOS", BadgeKind.Release to "REMUX", BadgeKind.Seeds to "412"),
            kinds("Torrentio\n4K DV HDR10+ HEVC\nDune.Part.Two.2024.2160p.REMUX.MULTi.Atmos\n👤 412 💾 58.2 GB ⚙️ RARBG\n🇬🇧 / 🇮🇳"),
        )
    }

    /** CineStream's and Nuvio's: dual audio, Dolby Digital Plus with its channels, AVC by H.264, a cam in red. */
    @Test fun addons() {
        val dual = badgesOf(streamFace("Moonflix 1080p • English • Malay • Dual Audio • x264 • DDP5.1"))
        assertEquals(listOf("1080p", "ENG", "MAY", "DUAL", "AVC", "DD+"), dual.map { it.main })
        assertEquals("5.1", dual.first { it.kind == BadgeKind.Sound }.sub); assertEquals("H.264", dual.first { it.kind == BadgeKind.Codec }.sub)
        assertEquals(BadgeKind.Cam to "CAM", kinds("Movie 2026 HDCAM 720p").first { it.second == "CAM" })
        assertTrue(BadgeKind.Dub to "DUBBED" in kinds("Anime S01E01 1080p Dubbed"))
        // Nothing said, nothing shown.
        assertEquals(emptyList(), kinds("Server 2"))
    }

    /** What the badges say isn't said again in the line beneath the name: its languages, its seeders. */
    @Test fun facts() {
        val f = streamFace("Torrentio 1080p • English | Hindi • 👤 120 • YTS")
        assertFalse(factsOf(f).any { "English" in it || "120" in it })
        assertTrue(factsOf(f).any { "YTS" in it })
    }

    /** Those wanted: a language among them or none said, a quality among them or none said; 8K is 4K's, 1440p its own. */
    @Test fun wanted() {
        val m = Mine(setOf("English"), setOf(2160, 1440), true)
        assertTrue(m.fits(setOf("English", "Hindi"), 2160)); assertTrue(m.fits(emptySet(), 0)); assertTrue(m.fits(emptySet(), 4320)); assertTrue(m.fits(emptySet(), 1440))
        assertFalse(m.fits(setOf("Hindi"), 2160)); assertFalse(m.fits(setOf("English"), 1080)); assertFalse(m.fits(setOf(MULTI), 2160))
        assertTrue(Mine(setOf(MULTI), emptySet(), true).fits(setOf(MULTI), 720))
        assertEquals("English · 1440p–4K", m.label)
        assertNull(mineOf(Prefs())); assertNull(mineOf(Prefs(streamQualities = QUALITY_STEPS)))
        // The sound's languages, where asked.
        assertEquals(setOf("Malay", "English"), mineOf(Prefs(audio = "Malay", audioToo = "English", streamLikeSound = true))!!.langs)
    }

    private fun line(name: String) = streamLine(name, Stream(name, "https://x/$name", 0, "VIDEO", emptyMap(), false, from = "A"))

    /** Hidden: only those wanted are in the list; put last: all, those wanted first in each group. */
    @Test fun inTheList() {
        val lines = listOf(line("A 1080p Hindi"), line("B 1080p English"), line("C 720p English"), line("D 1080p"))
        val hide = Mine(setOf("English"), setOf(1080), true)
        assertEquals(listOf(1, 3), arranged(lines, StreamPick(mine = hide)).flatMap { it.rows })
        assertEquals(listOf(1, 3, 0, 2), arranged(lines, StreamPick(mine = hide.copy(hide = false))).flatMap { it.rows })
    }

    /** Played first: those wanted before the others, the person's own words still before them; one that isn't wanted plays where nothing else does. */
    @Test fun playedFirst() {
        fun s(name: String, q: Int) = Stream(name, "https://x.example/$name", q, "VIDEO", emptyMap(), false)
        val hindi = s("Hindi 1080p", 1080); val english = s("English 1080p", 1080); val big = s("English 2160p", 2160)
        val mine = Mine(setOf("English"), setOf(1080), true)
        assertEquals(listOf(english, hindi, big), ranked(listOf(hindi, big, english), 1080, mine = mine))
        assertEquals(listOf(hindi), ranked(listOf(hindi), 1080, mine = mine))
    }
}

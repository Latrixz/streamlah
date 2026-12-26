package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

/** Issue 53: what a site's own names say, as VMovies and others write them. */
class NameFactsTest {
    private fun says(name: String) = factsIn(name).let { listOf(it.quality, it.heard, it.parts) }

    @Test fun facts() {
        assertEquals(listOf("WEB-DL", "HI · KO", "P1–3"), says("Tantara (2026) Season 1 (P.1 - P.3) NetFlix : Dual-Audio (Hindi-Korean) K-Drama TV Series 480p HD 720p & 1080p WEB-DL x264 | Stream or Download"))
        assertEquals(listOf("WEB-DL", "MULTI", null), says("Mission: Cross 2 (2026) NetFlix : Multi-Audio {Hindi-English-Korean} WEB-DL 480p [400MB] | 720p [1.2GB] | 1080p [2.5GB] x264"))
        assertEquals(listOf("Hindi", "English", "Korean"), factsIn("Mission: Cross 2 (2026) Multi-Audio {Hindi-English-Korean} WEB-DL").languages)
        assertEquals(listOf("720P", "HI · KO", "E1–6"), says("The Sacred Jewel {S01E01-6 Added} PrimeVideo : Dual Audio {Hindi-Korean} K-DRAMA Series 720p"))
        assertEquals(listOf("1080P", "DUAL", "E9"), says("Some Show Season 2 [Episode 9 Added] Dual Audio 1080p"))
        assertEquals(listOf("BLURAY", "HI", null), says("Inception (2010) Hindi Dubbed 1080p BluRay"))
        assertEquals(listOf("CAM", null, null), says("Some Film (2026) HDTS 720p"))
    }

    /** Words of a title aren't a language, a quality or parts. */
    @Test fun titles() {
        for (n in listOf("The English Patient", "Boys Over Flowers (Thai)", "Cam (2018)", "Dune: Part Two", "Dune Part 2", "72 Hours (2026)", "K-Pop Demon Hunters", "Dual", "Korean Odyssey", "Added Value"))
            assertEquals(NameFacts(), factsIn(n), n)
    }

    @Test fun plainNames() {
        assertEquals("The Gallerist (2026)", releaseless("Download The Gallerist (2026) Netflix: WEB-DL Dual Audio {Hindi-English} 480p [350MB]"))
        assertEquals("Emily in Paris Season 5", releaseless("Emily in Paris (Season 5 – 6) NetFlix : Dual-Audio {Hindi-English} 720p"))
        assertEquals("Tantara (2026) Season 1", releaseless("Tantara (2026) Season 1 (P.1 - P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p"))
        assertEquals("72 Hours (2026)", releaseless("72 Hours (2026) WEB-DL Dual Audio {Hindi-English}"))
        assertEquals("Mission: Cross 2", lookupName("Mission: Cross 2 (2026) NetFlix : Multi-Audio {Hindi-English-Korean} WEB-DL 480p"))
        for (n in listOf("Tantara (2026)", "2012", "1917", "The Remarried Empress (2026)", "斗罗大陆 第二季 [4K]", "Frieren 2nd Season (Dub)", "[1080p] Naruto")) assertEquals(n, releaseless(n))
        assertEquals(listOf("Tantara"), trailerNames("Tantara (2026)"))
        assertEquals(listOf("Tantara Season 1", "Tantara"), trailerNames("Tantara (2026) Season 1 (P.1 - P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p"))
        assertEquals(listOf("1917"), trailerNames("1917"))
    }
}

package com.streamlah

import kotlin.test.*

/** Which subtitle and sound a video begins with. */
class TrackPickTest {
    private fun t(label: String, lang: String? = null) = Track(label, label, lang, false)
    @Test fun wantedSubtitleWaitedFor() {
        // Another language stands in, and isn't taken for the one wanted.
        assertEquals("Malay" to false, chooseSubtitle(listOf(t("Malay")), "English", "English").let { (a, b) -> a?.label to b })
        assertEquals("English" to true, chooseSubtitle(listOf(t("Malay"), t("English")), "English", "English").let { (a, b) -> a?.label to b })
        // Off is off.
        assertEquals(null to true, chooseSubtitle(listOf(t("English")), "", "English"))
        // A name picked in another video says nothing here: the person's language, not the first.
        assertEquals("English" to false, chooseSubtitle(listOf(t("Arabic"), t("English")), "Other", "English").let { (a, b) -> a?.label to b })
    }
    @Test fun namesOfLanguages() {
        for ((label, want) in listOf("Bahasa Indonesia" to "Indonesian", "Indonesia" to "Indonesian", "CHS" to "Chinese", "CHT" to "Chinese", "繁中" to "Chinese", "Bahasa Melayu" to "Malay"))
            assertEquals(label, choose(listOf(t("Arabic"), t(label)), want, or = false)?.label, "$label isn't $want")
    }
    /** Du5ht (Discord): English and Hindi chosen, a Bhojpuri stream played on though there was a Hindi one. */
    @Test fun bhojpuriGivesWayToHindi() {
        val want = listOf("English", "Hindi")
        val names = listOf("Castle Ramayan 1987 Castle 480P Bhojpuri", "Castle Ramayan 1987 Castle 480P Tamil", "CastleTvProvider Ramayan S01E78 Hindi 480p Audio: Hindi")
        assertEquals(setOf("Bhojpuri"), languagesIn(names[0]))
        assertEquals(false, soundFits(listOf(t("Audio")), names[0], want))
        assertEquals(false, soundFits(listOf(t("Bhojpuri", "bho")), "Castle", want))
        assertEquals(2, soundNext(names, 0, emptySet(), want))
        // A name that says nothing, or Hindi, is let be; and the tracks are believed before the name.
        assertNull(soundFits(listOf(t("Audio")), "Castle 480P", want)); assertNull(soundFits(listOf(t("Audio")), names[2], want))
        assertEquals(true, soundFits(listOf(t("Bhojpuri"), t("Hindi")), names[0], want))
    }
}

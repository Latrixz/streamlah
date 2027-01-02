package com.streamlah

import kotlin.test.*

/** Forced subtitles by the sound playing (Sandeep, Discord). On iPhone too, whose regular expressions are its own. */
class ForcedRulesTest {
    private fun sound(label: String, lang: String? = null) = listOf(Track("a", label, lang, true))
    private fun sub(label: String, lang: String? = null, forced: Boolean = false) = Track(label, label, lang, false, forced = forced)
    private val hindi = Prefs(audio = "Hindi", subtitleLang = "English")

    @Test fun languagesKnown() {
        assertEquals(listOf("Hindi"), knownSounds(hindi))
        assertEquals(listOf("Hindi", "Tamil"), knownSounds(hindi.copy(audioToo = "Tamil")))
        // None chosen: as Nuvio, by the subtitles' language.
        assertEquals(listOf("English"), knownSounds(Prefs(subtitleLang = "English")))
    }
    @Test fun soundPlaying() {
        val known = listOf("Hindi")
        assertEquals(true, soundKnown(sound("Hindi  5.1", "hi"), "", known))
        assertEquals(false, soundKnown(sound("Korean", "ko"), "Hindi", known)); assertEquals(false, soundKnown(sound("English", "en"), "", known))
        // The track says nothing: the stream's name, where it leaves no doubt.
        assertEquals(true, soundKnown(sound("Audio 1"), "Server 1 Hindi 1080p", known)); assertEquals(false, soundKnown(sound("Audio 1"), "Server 1 Tamil 1080p", known))
        assertNull(soundKnown(sound("Audio 1"), "Hindi English 1080p", known)); assertNull(soundKnown(sound("Audio 1"), "Server 1", known))
        assertNull(soundKnown(listOf(Track("a", "Hindi", "hi", false)), "", known)); assertNull(soundKnown(emptyList(), "Hindi", known))
    }
    @Test fun forcedFound() {
        fun found(vararg t: Track) = forcedSubtitle(t.toList(), "English")?.label
        assertEquals("English (forced)", found(sub("English", "en"), sub("English (forced)", "en", true)))
        assertEquals("English [Forced]", found(sub("Hindi [Forced]", "hi"), sub("English", "en"), sub("English [Forced]")))
        assertEquals("Signs & Songs", found(sub("English", "en"), sub("Signs & Songs", "en")))
        assertEquals("Forced", found(sub("English", "en"), sub("Forced")))
        // Only whole ones, or one marked so that says it is whole: none.
        assertNull(found(sub("English", "en"))); assertNull(found(sub("English Full Subtitles", "en", true))); assertNull(found(sub("English SDH", "en", true)))
        assertNull(found(sub("Hindi (forced)", "hi", true))); assertNull(found(sub("English commentary", "en")))
        // Whole ones are still chosen before one only marked as forced.
        assertEquals("English 2", choose(listOf(sub("English", "en", true), sub("English 2", "en")), "English")?.label)
    }
    @Test fun namesForced() {
        assertEquals("English (forced)", forcedName("English", true)); assertEquals("English", forcedName("English", false))
        assertEquals("English [Forced]", forcedName("English [Forced]", true)); assertNull(forcedName(null, true))
    }
}

package com.streamlah

import java.io.File
import kotlin.test.*
import kotlinx.coroutines.*

/** The languages asked once as the app first starts (LanguageChoice.kt), and a profile's own on its page. */
class LanguagesTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun on(files: MutableMap<String, String>, tongue: String): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return Store(object : Platform by real {
            override val language = tongue
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
        }, scope).also { runBlocking { it.start().join() } }
    }
    /** Every language of the app has subtitles of its own name. */
    @Test fun everyLanguageHasSubtitles() {
        for (c in appLanguages.keys) if (c != "en") assertNotEquals("English", subtitlesFor(c), c)
        assertEquals("Chinese", subtitlesFor("zh-Hant")); assertEquals("Filipino", subtitlesFor("fil")); assertEquals("Burmese", subtitlesFor("my")); assertEquals("English", subtitlesFor("en"))
    }
    /** New: subtitles in the device's language, going with the app's until one is chosen. Asked once; not again as it starts. */
    @Test fun aNewDevice() {
        val files = HashMap<String, String>(); val s = on(files, "th-TH")
        assertEquals("Thai", s.prefs.subtitleLang); assertEquals("th", s.language); assertTrue(s.asksLanguages); assertFalse(s.entered)
        s.chooseLanguages(s.prefs.languages.copy(app = "ms")); assertEquals(Languages("ms", "Malay"), s.prefs.languages)
        s.chooseLanguages(s.prefs.languages.copy(subs = "English")); s.chooseLanguages(s.prefs.languages.copy(app = "ta")); assertEquals(Languages("ta", "English"), s.prefs.languages)
        s.chooseLanguages(s.prefs.languages.copy(subs = null)); assertFalse(s.prefs.showSubtitles); assertEquals("English", s.prefs.subtitleLang)
        s.languagesChosen(); assertTrue(s.entered); Thread.sleep(300)
        val again = on(files, "th-TH"); assertFalse(again.asksLanguages); assertTrue(again.entered); assertEquals(Languages("ta", null), again.prefs.languages)
    }
    /** One who had the app before is asked once too, with what they had, and going on changes nothing. */
    @Test fun oneWhoHadItBefore() {
        val files = HashMap<String, String>(); val s = on(files, "th-TH"); s.languagesChosen(); s.setPrefs { it.copy(language = "ms", subtitleLang = "English", turning = Turning()) }; Thread.sleep(300)
        val b = on(files, "th-TH"); assertTrue(b.asksLanguages); assertEquals(Languages("ms", "English"), b.prefs.languages)
        b.chooseLanguages(b.prefs.languages.copy(app = "th")); assertEquals("English", b.prefs.subtitleLang, "Theirs was changed")
        b.languagesChosen(); assertFalse(b.asksLanguages)
    }
    /** More than one profile: who's watching first, then the languages. */
    @Test fun afterWhosWatching() {
        val files = HashMap<String, String>(); val s = on(files, "en"); s.languagesChosen(); s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, null, false); s.setPrefs { it.copy(turning = Turning()) }; Thread.sleep(300)
        val b = on(files, "en"); assertFalse(b.asked); assertFalse(b.asksLanguages); b.enter(b.profile.id); assertTrue(b.asksLanguages); assertFalse(b.entered); b.languagesChosen(); assertTrue(b.entered)
    }
    /** A profile's own, chosen on its page: only its. */
    @Test fun aProfilesOwn() {
        val s = on(HashMap(), "en"); s.languagesChosen()
        s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, null, false, languages = Languages("zh", "Chinese"))
        val ann = s.profiles.first { it.name == "Ann" }; assertEquals(Languages("zh", "Chinese"), s.languagesOfProfile(ann.id)); assertEquals("en", s.language)
        s.enter(ann.id); runBlocking { withTimeout(3000) { while (s.profile.id != ann.id) delay(5) } }
        assertEquals("zh", s.language); assertTrue(s.entered, "Asked again for a profile")
        s.saveProfile(s.profile, "Ann", 5, Room.Pink, Accent.Pink, null, false, languages = Languages("zh", null)); assertFalse(s.prefs.showSubtitles)
        assertEquals("English", s.languagesOfProfile(MAIN).subs)
    }
}

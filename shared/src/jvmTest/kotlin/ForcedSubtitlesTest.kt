package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Forced subtitles in the player as the sound changes ([PicksSubtitle]), and through mpv itself. What goes by rules alone: [ForcedRulesTest]. */
@OptIn(ExperimentalTestApi::class)
class ForcedSubtitlesTest {
    private class Two(val p: LiveSpeedTest.Paced = LiveSpeedTest.Paced()) : Player by p {
        override var subtitleTracks by mutableStateOf(listOf(Track("s1", "English", "en", false), Track("s2", "English (forced)", "en", false, forced = true)))
        override var audioTracks by mutableStateOf(listOf(Track("a1", "Korean", "ko", true), Track("a2", "Hindi", "hi", false)))
        val asked = ArrayList<String?>()
        override fun selectSubtitle(id: String?) { asked += id; subtitleTracks = subtitleTracks.map { it.copy(on = it.id == id) } }
        override fun selectAudio(id: String) { audioTracks = audioTracks.map { it.copy(on = it.id == id) } }
        val shown get() = subtitleTracks.firstOrNull { it.on }?.label
    }
    private lateinit var store: Store
    private fun ComposeUiTest.picks(p: Two, prefs: (Prefs) -> Prefs, want: WantedSubtitle = WantedSubtitle("English", false)): MutableState<Boolean> {
        val scope = CoroutineScope(Dispatchers.Unconfined); val s = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope); store = s
        s.setPrefs { prefs(it.copy(audio = "Hindi", subtitleLang = "English", subtitles = it.subtitles.copy(forced = true))) }
        val settled = mutableStateOf(false)
        setContent { CompositionLocalProvider(LocalStore provides s) { PicksSubtitle(p, { settled.value }, { settled.value = true }, { "Server 1" }) { want } } }
        return settled
    }

    /** The sound wanted is put on a moment later: no whole subtitle before it; then as the sound is changed, until the person picks a subtitle. */
    @Test fun goesByTheSound() = runComposeUiTest {
        val p = Two(); val settled = picks(p, { it })
        mainClock.advanceTimeBy(300); p.selectAudio("a2"); mainClock.advanceTimeBy(2_000); waitForIdle()
        assertEquals(listOf<String?>("s2"), p.asked)
        p.selectAudio("a1"); mainClock.advanceTimeBy(2_000); waitForIdle(); assertEquals("English", p.shown)
        p.selectAudio("a2"); mainClock.advanceTimeBy(2_000); waitForIdle(); assertEquals("English (forced)", p.shown)
        settled.value = true; p.selectSubtitle("s1"); p.selectAudio("a1"); p.selectAudio("a2"); mainClock.advanceTimeBy(2_000); waitForIdle(); assertEquals("English", p.shown, "picked by hand, it stays")
    }
    /** Picked in the player's panel, as the person does it: it becomes the sound played, not a language they understand. Chosen in Settings, it does. */
    @Test fun pickedInThePlayer() = runComposeUiTest {
        val p = Two(); p.selectAudio("a2"); picks(p, { it }); mainClock.advanceTimeBy(2_000); waitForIdle(); assertEquals("English (forced)", p.shown)
        p.selectAudio("a1"); store.setPrefs { soundPicked(it, "Korean") }; mainClock.advanceTimeBy(2_000); waitForIdle()
        assertEquals("English", p.shown); assertEquals("Korean", store.prefs.audio)
        p.selectAudio("a2"); store.setPrefs { soundPicked(it, "Hindi") }; mainClock.advanceTimeBy(2_000); waitForIdle(); assertEquals("English (forced)", p.shown)
        store.setPrefs { soundTapped(soundPicked(it, "Korean"), "Hindi") }; assertEquals(listOf("Korean", "Hindi"), knownSounds(store.prefs))
        val none = Prefs(subtitleLang = "English"); assertEquals(listOf("English"), knownSounds(soundPicked(none, "Korean")))
        assertEquals(listOf("Hindi"), knownSounds(soundPicked(Prefs(audio = "Hindi"), "Korean").plainText()))
    }
    @Test fun noneForced() = runComposeUiTest {
        val p = Two(); p.subtitleTracks = p.subtitleTracks.take(1); p.selectAudio("a2"); picks(p, { it }); mainClock.advanceTimeBy(2_000); waitForIdle()
        assertNull(p.shown)
    }
    @Test fun noSoundOfTheirs() = runComposeUiTest {
        val p = Two(); p.audioTracks = p.audioTracks.take(1); picks(p, { it }); mainClock.advanceTimeBy(2_000); waitForIdle()
        assertEquals("English", p.shown)
    }
    /** Turned off in Settings none; picked for the title whole; the switch off, whole as ever. */
    @Test fun otherwiseAsEver() {
        for ((want, on, shown) in listOf(Triple(WantedSubtitle("", false), true, null), Triple(WantedSubtitle("English", true), true, "English"), Triple(WantedSubtitle("English", false), false, "English"))) runComposeUiTest {
            val p = Two(); p.selectAudio("a2"); picks(p, { it.copy(subtitles = it.subtitles.copy(forced = on)) }, want); mainClock.advanceTimeBy(2_000); waitForIdle()
            assertEquals(shown, p.shown, "${want.name} $on")
        }
    }

    /** The app's own mpv: it says which track is forced, and leaves sounds and names out as [withoutSounds] does, at once when turned on. FORCED=<an mkv of two subtitles, the second forced>, MPV_SOUND as in MusicSoundTest. */
    @Test fun throughMpv() {
        System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return); val file = System.getenv("FORCED") ?: return
        val m = JvmMpv.make()!!; listOf("vo" to "null", "ao" to "null", "terminal" to "no", "idle" to "yes", "ytdl" to "no", "sid" to "1").forEach { (k, v) -> m.option(k, v) }
        m.startSound(); m.command("loadfile", file)
        fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!ok()) { assertTrue(System.currentTimeMillis() < end, "$what: ${m.get("sub-text")}"); Thread.sleep(50) } }
        try {
            until("said whole") { m.get("sub-text")?.trim() == "[door slams]\nJOHN: Get down!" }
            assertEquals(1, Regex("\"forced\":\\s*true").findAll(m.get("track-list")!!).count())
            m.set("sub-filter-sdh", "yes"); until("bare") { m.get("sub-text")?.trim() == withoutSounds("[door slams]\nJOHN: Get down!") }
            m.set("sub-filter-sdh", "no"); until("whole again") { "JOHN" in m.get("sub-text").orEmpty() }
        } finally { m.end() }
    }
}

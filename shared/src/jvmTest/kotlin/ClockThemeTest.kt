package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

/** Light by day, dark at night, and a theme chosen that it would not show (Discord #general: Dark ticked, the app light). */
class ClockThemeTest {
    private class At(p: Platform, override var hour: Int) : Platform by p

    private fun store(hour: Int): Store {
        val scope = CoroutineScope(Dispatchers.Default); val dir = File("/tmp/none")
        return Store(At(DesktopPlatform(dir, dir, scope), hour), scope).also { s -> runBlocking { s.start().join() }; s.setPrefs { it.copy(timed = true, room = Room.Light) }; s.notice = null }
    }

    @Test fun chosenIsSeen() {
        try {
            for (r in listOf(Room.Ink, Room.Navy, Room.Glass, Room.System)) {
                val s = store(13); s.wear { it.copy(room = r) }
                assertFalse(s.prefs.timed, "$r by day"); assertNotNull(s.notice)
                Ink.use(s.prefs, dark = true); assertFalse(Ink.light, "$r is light by day")
            }
            store(22).let { s -> s.wear { it.copy(room = Room.Pink) }; assertFalse(s.prefs.timed); Ink.use(s.prefs, dark = true); assertTrue(Ink.light) }
        } finally { Ink.use(Prefs()) }
    }

    /** One the clock shows now leaves it on, and nothing is said. */
    @Test fun agreedStays() {
        store(13).let { s -> s.wear { it.copy(room = Room.Pink) }; assertTrue(s.prefs.timed); assertNull(s.notice) }
        store(22).let { s -> s.wear { it.copy(room = Room.Navy) }; assertTrue(s.prefs.timed); assertNull(s.notice) }
    }

    @Test fun fromAProfile() {
        val s = store(13); val p = s.profile
        s.saveProfile(p, "Me", p.avatar, s.prefs.room, s.prefs.accent, null, false); assertTrue(s.prefs.timed, "a name changed turned it off")
        s.saveProfile(s.profile, "Me", p.avatar, Room.Ink, s.prefs.accent, null, false); assertFalse(s.prefs.timed); assertEquals(Room.Ink, s.prefs.room)
    }
}

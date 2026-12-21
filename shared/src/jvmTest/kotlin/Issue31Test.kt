package com.streamlah

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Issue 31: sound tracks named by their language, tall videos fitting whole, and a computer's own players. */
class Issue31Test {
    @Test fun soundNames() {
        // MoviesMod's: the site's name for every track; the language says which.
        assertEquals("Hindi", soundName("MoviesMod.org", "Hindi"))
        assertEquals("English", soundName("www.moviesmod.cards", "English"))
        // A title that says its language, or what it is, stays; the language before what it is.
        assertEquals("Hindi 5.1", soundName("Hindi 5.1", "Hindi"))
        assertEquals("Original (Korean)", soundName("Original (Korean)", "Korean"))
        assertEquals("English · Commentary", soundName("Commentary", "English"))
        assertEquals("English · Dolby 5.1", soundName("Dolby 5.1", "English"))
        // One of the two alone.
        assertEquals("Stereo", soundName("Stereo", null))
        assertEquals("Tamil", soundName(null, "Tamil"))
        assertEquals("Tamil", soundName("  ", "Tamil"))
        assertEquals(null, soundName(null, null))
        // Picked in the player, the language carries on to the next video.
        assertEquals("Hindi", languageOf(soundName("[MoviesMod] Track", "Hindi")!!))
    }

    @Test fun tallVideoFitsWhole() {
        val tall = 9f / 16; val wide = 16f / 9
        // A short drama on a computer's screen: whole, with bars at its sides.
        assertEquals(Fit.Fit, fitHere(Fit.Zoom, tall, wide))
        assertEquals(Fit.Fit, fitHere(Fit.Wide, tall, wide))
        assertEquals(Fit.Fit, fitHere(Fit.Cinema, tall, wide))
        assertEquals(Fit.Fit, fitHere(Fit.Zoom, wide, tall))
        // Stretch, chosen, stretches; and a video of the screen's shape fills it as asked.
        assertEquals(Fit.Stretch, fitHere(Fit.Stretch, tall, wide))
        assertEquals(Fit.Zoom, fitHere(Fit.Zoom, 2.39f, wide))
        assertEquals(Fit.Zoom, fitHere(Fit.Zoom, tall, 9f / 19.5f))
        assertEquals(Fit.Classic, fitHere(Fit.Classic, wide, wide))
        // Not known yet: as asked.
        assertEquals(Fit.Zoom, fitHere(Fit.Zoom, 0f, wide))
    }

    @Test fun otherPlayersAreTold() {
        val h = mapOf("User-Agent" to "UA", "Referer" to "https://site/", "Cookie" to "a=1")
        val mpv = OtherPlayers.command(OtherPlayer("mpv", "mpv", File("/bin/mpv")), "https://v/x.m3u8", "Film", 90_500, listOf("/tmp/en.srt"), h)
        assertEquals(listOf("/bin/mpv", "https://v/x.m3u8", "--force-media-title=Film", "--start=90", "--user-agent=UA", "--referrer=https://site/",
            "--http-header-fields-append=Cookie: a=1", "--sub-file=/tmp/en.srt"), mpv)
        val iina = OtherPlayers.command(OtherPlayer("iina", "IINA", File("/i")), "u", "T", 0, emptyList(), emptyMap())
        assertEquals(listOf("/i", "--no-stdin", "u", "--mpv-force-media-title=T"), iina)
        val vlc = OtherPlayers.command(OtherPlayer("vlc", "VLC", File("vlc")), "u", "T", 61_000, listOf("a.srt", "b.srt"), h)
        assertEquals(listOf("vlc", "u", "--meta-title=T", "--start-time=61", ":http-user-agent=UA", ":http-referrer=https://site/", "--sub-file=a.srt", "--input-slave=b.srt"), vlc)
        val pot = OtherPlayers.command(OtherPlayer("potplayer", "PotPlayer", File("pot.exe")), "u", "T", 0, listOf("a.srt"), emptyMap())
        assertEquals(listOf("pot.exe", "u", "/sub=a.srt", "/title=T"), pot)
        // What this computer has: each once, by its own id.
        val here = OtherPlayers.found()
        assertEquals(here.map { it.id }.distinct(), here.map { it.id })
        assertTrue(here.all { it.program.isFile })
    }

    /** Search every source, from a title page: Back goes to the page it came from, until another tab is gone to. */
    @Test fun searchComesBack() {
        val nav = Nav(); nav.tab = Tab.Home; nav.push(Screen.Me)
        nav.backTo = nav.tab to nav.stack.toList(); nav.stack.clear(); nav.tab = Tab.Search
        assertTrue(nav.comeBack())
        assertEquals(Tab.Home, nav.tab); assertEquals(listOf<Screen>(Screen.Me), nav.stack.toList()); assertEquals(null, nav.backTo)
        // Once only.
        assertEquals(false, nav.comeBack())
    }
}

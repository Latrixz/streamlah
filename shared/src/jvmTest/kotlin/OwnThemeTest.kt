package com.streamlah

import androidx.compose.ui.graphics.Color
import kotlin.test.*

class OwnThemeTest {
    /** A background and an accent alone, whatever they are: its words can be read, on the page and on its cards. */
    @Test fun workedOutReads() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) for (a in listOf(0xC7F24AL, 0xFFFFFFL, 0x000000L, 0x1B2A4AL, 0xFF7EB6L)) {
            val t = OwnTheme("t", "", (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong(), a)
            val p = t.palette()
            assertTrue(contrast(p.text, p.base) >= 4.5f && contrast(p.text, p.raised) >= 4.5f, "text on ${hexOf(t.base)}")
            assertTrue(contrast(p.mute, p.raised) >= 3f, "quiet text on ${hexOf(t.base)}")
            assertTrue(contrast(p.accent, p.base) >= 2.9f, "accent ${hexOf(a)} on ${hexOf(t.base)}")
            assertNull(p.hardToRead(), hexOf(t.base) + " " + hexOf(a))
        }
    }

    /** Set by hand, as it is; and said when it can't be read. */
    @Test fun byHand() {
        val p = OwnTheme("t", "", 0x2A1030, 0xFF7EB6, mute = 0x3A2040).palette()
        assertEquals(0x3A2040, p.mute.rgb()); assertNotNull(p.hardToRead())
        assertEquals(0x1B2A4AL, hexRead("#1b2a4a")); assertEquals(0xAABBCCL, hexRead("abc")); assertNull(hexRead("#12345")); assertEquals("#0B0C0F", hexOf(0x0B0C0F))
        val (h, s, v) = hsvOf(opaque(0xFF7EB6)); assertEquals(0xFF7EB6L, hsv(h, s, v).rgb())
    }

    /** A colour dot chosen with a theme of one's own: its accent, there and among Your themes. */
    @Test fun dotIsTheAccent() {
        val t = OwnTheme("t", "Mine", 0x2A1030, 0xFF7EB6)
        val p = Prefs(room = Room.Custom, theme = t, themes = listOf(t)).withAccent(Accent.Blue)
        assertEquals(Accent.Blue.argb and 0xFFFFFF, p.theme!!.accent); assertEquals(Accent.Blue.argb and 0xFFFFFF, p.themes.single().accent)
        assertEquals(t, Prefs(themes = listOf(t)).withAccent(Accent.Blue).themes.single())
    }
}

class ContrastLineTest {
    /** More contrast on glass (Glass, or a dark theme as glass): cards filled with the line stay dark enough for their white words. */
    @Test fun glassLineStaysSeeThrough() {
        for (p in listOf(Prefs(room = Room.Glass, contrast = true), Prefs(room = Room.Ink, glassy = true, contrast = true))) {
            Ink.use(p)
            assertTrue(Ink.line.alpha < .4f, "line ${Ink.line} with $p")
            assertTrue(Ink.line.alpha > Color(0x38FFFFFF).alpha, "more contrast still shows")
        }
        Ink.use(Prefs()); assertEquals(1f, Ink.line.alpha)
    }

    /** A fainter line (the stream list's filter button, its rows still coming) is fainter than glass's own, never a fixed 50% white. */
    @Test fun fainterLineOfItsOwn() {
        for (p in listOf(Prefs(room = Room.Glass), Prefs(room = Room.Glass, contrast = true), Prefs(room = Room.Ink, glassy = true, contrast = true))) {
            Ink.use(p)
            assertTrue(Ink.lineAt(.6f).alpha < Ink.line.alpha && Ink.lineAt(.6f).alpha < .25f, "lineAt with $p")
        }
        Ink.use(Prefs()); assertEquals(.5f, Ink.lineAt(.5f).alpha, .01f)
    }
}

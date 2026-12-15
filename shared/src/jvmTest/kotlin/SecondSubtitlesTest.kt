package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecondSubtitlesTest {
    /** A SubRip file's lines with their words, styling gone, two lines kept as two. */
    @Test fun subRip() {
        val c = cuesIn("1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>Hello</i> there\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\n你好\r\n世界 &amp; 你\r\n\r\n3\r\n00:00:05,000 --> 00:00:06,000\r\n<font color=\"red\"></font>\r\n")
        assertEquals(listOf(Cue(1000, 2500, "Hello there"), Cue(3000, 4000, "你好\n世界 & 你")), c)
    }
    /** WebVTT, its short times and a cue's settings after the time. */
    @Test fun webVtt() {
        val c = cuesIn("WEBVTT\n\n00:01.000 --> 00:02.000 line:90%\n<c.yellow>One</c>\n\nnote\n01:00:00.000 --> 01:00:01.500\nTwo\n")
        assertEquals(listOf(Cue(1000, 2000, "One"), Cue(3_600_000, 3_601_500, "Two")), c)
    }
    /** ASS: the text after the ninth comma (commas in it kept), its tags gone, \N a new line; drawings left out. */
    @Test fun ass() {
        val text = "[Script Info]\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\\an8}Yes, sir\\Nright away\n" +
            "Dialogue: 0,0:00:03.00,0:00:04.00,Sign,,0,0,0,,{\\p1}m 0 0 l 10 10{\\p0}\n"
        assertEquals(listOf(Cue(1000, 2500, "Yes, sir\nright away")), cuesIn(text))
    }
    @Test fun ttml() {
        val c = cuesIn("<?xml version=\"1.0\"?><tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div><p begin=\"1.5s\" end=\"3s\">Top<br/>line</p></div></body></tt>")
        assertEquals(listOf(Cue(1500, 3000, "Top\nline")), c)
    }
    /** What shows at a moment: lines said together are one, its end not included. */
    @Test fun at() {
        val c = listOf(Cue(0, 2000, "A"), Cue(1000, 3000, "B"), Cue(5000, 6000, "C"))
        assertEquals("A\nB", saidAt(c, 1500)); assertEquals("B", saidAt(c, 2000)); assertNull(saidAt(c, 4000))
    }
    /** Two lines are kept under the first where many of its lines are two; the first raised over them, more for larger letters. */
    @Test fun room() {
        assertEquals(1, secondRows(listOf(Cue(0, 1, "a"), Cue(1, 2, "b"), Cue(2, 3, "c\nd"), Cue(3, 4, "e"), Cue(4, 5, "f"), Cue(5, 6, "g"))))
        assertEquals(2, secondRows(listOf(Cue(0, 1, "a\nb"), Cue(1, 2, "c"), Cue(2, 3, "d\ne"))))
        val p = Prefs()
        assertEquals(p, p.raisedFor(0))
        val one = p.raisedFor(1).raise - p.raise; val two = p.raisedFor(2).raise - p.raise
        assertTrue(one in 5..9, "$one"); assertTrue(two > one)
        assertTrue(p.copy(size = 160).raisedFor(1).raise - p.raise > one)
    }
    /** The second is the first in its language, made-for-this-stream first; those kept here come before those given in the same language. */
    @Test fun choosing() {
        val s = Stream("a", "https://a.example/v.m3u8", 1080, "M3U8", emptyMap(), false)
        val en = Subtitle("English", "https://x/en.srt"); val zh = Subtitle("Chinese - Simplified", "https://x/zh.srt"); val zh2 = Subtitle("中文", "https://x/zh2.srt")
        val kept = Subtitle("Chinese (Translated)", "file:///k.srt")
        assertEquals(zh, secondIn(listOf(en, zh, zh2), "Chinese"))
        assertNull(secondIn(listOf(en, zh), null)); assertNull(secondIn(listOf(en), "Chinese"))
        val all = secondChoices(listOf(kept), listOf(en, zh), s)
        assertEquals(setOf(kept, en, zh), all.toSet())
        assertEquals(kept, secondIn(all, "Chinese"))
    }
}

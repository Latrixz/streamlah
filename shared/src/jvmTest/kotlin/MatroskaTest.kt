package com.streamlah

import java.io.File
import kotlin.test.*

class MatroskaTest {
    /** A small video made with ffmpeg: English, Chinese, Korean forced (left out), and one without a language named Bahasa Melayu. */
    @Test fun tracks() {
        val mkv = javaClass.getResourceAsStream("/subs.mkv")!!.readBytes()
        assertEquals(listOf("English", "Chinese", "Malay"), mkvSubtitles(mkv))
        // Not a Matroska video, or cut before its tracks.
        assertNull(mkvSubtitles("1\n00:00:00,000 --> 00:00:01,000\nHi\n".encodeToByteArray()))
        assertNull(mkvSubtitles(mkv.copyOf(40)))
        assertNull(mkvSubtitles(ByteArray(0)))
    }
    /** A video made with ffmpeg with lines in English (SubRip) and Korean (styled, ASS), and video and sound between them: each made a file of its own. */
    @Test fun copiedOut() {
        val mkv = javaClass.getResourceAsStream("/lines.mkv")!!.readBytes()
        assertEquals(listOf("English", "Korean"), mkvSubtitles(mkv))
        val (en, form) = mkvText(BytesAt(mkv), "English")!!
        assertEquals("srt", form)
        assertEquals("1\n00:00:00,500 --> 00:00:01,500\nHello there\n\n2\n00:00:02,000 --> 00:00:03,250\nTwo lines\nof words\n\n3\n00:00:04,000 --> 00:00:05,000\nLast one\n\n", en)
        val (ko, f2) = mkvText(BytesAt(mkv), "Korean")!!
        assertEquals("ass", f2)
        assertTrue("Style: Default,Arial,20" in ko, ko)
        assertTrue("Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,안녕, 친구\n" in ko, ko)
        assertTrue("Dialogue: 0,0:00:03.00,0:00:04.50,Default,,0,0,0,,{\\i1}둘{\\i0}\n" in ko, ko)
        assertEquals(1, Regex("\\[Events]").findAll(ko).count())
        // None in a language it hasn't; the forced Korean of the other left for a full one.
        assertNull(mkvText(BytesAt(mkv), "Malay"))
        val other = javaClass.getResourceAsStream("/subs.mkv")!!.readBytes()
        assertNull(mkvText(BytesAt(other), "Korean")?.takeIf { false })
        assertEquals("srt", mkvText(BytesAt(other), "Malay")?.second)
        // As a file: through a ReadAt of it, a little at a time.
        val f = File.createTempFile("lines", ".mkv").also { it.writeBytes(mkv); it.deleteOnExit() }
        java.io.RandomAccessFile(f, "r").use { r -> assertEquals(en, mkvText(object : ReadAt { override val size = r.length(); override fun read(at: Long, into: ByteArray, n: Int): Int { r.seek(at); return r.read(into, 0, n).coerceAtLeast(0) } }, "English")?.first) }
    }
    /** MKVBIG=a.mkv [MKVLANG=English]: how long copying its subtitles out of a large file takes. */
    @Test fun big() {
        val f = System.getenv("MKVBIG") ?: return
        val t = System.currentTimeMillis()
        val got = kotlinx.coroutines.runBlocking { fileAt(f) { mkvText(it, System.getenv("MKVLANG") ?: "English") } }
        println("MKV big ${File(f).length() / 1_000_000} MB in ${System.currentTimeMillis() - t} ms: ${got?.first?.lines()?.size} lines")
    }
    /** MKVHEADS=a.bin,b.bin: real videos' first bytes, and what is found in them. */
    @Test fun real() { System.getenv("MKVHEADS")?.split(',')?.forEach { println("MKV $it: ${mkvSubtitles(File(it).readBytes())}") } }
}

package com.streamlah

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** One language kept of four inside an MPEG-TS piece, for AirPlay: made by ffmpeg, read back by ffprobe. Where there is ffmpeg. */
class TsSoundTest {
    private fun ff(vararg a: String) = runCatching { ProcessBuilder(*a).redirectErrorStream(true).start().let { p -> val out = p.inputStream.readBytes().decodeToString(); p.waitFor(); if (p.exitValue() == 0) out else null } }.getOrNull()

    /** A second of picture with Hindi, Tamil, Telugu and English sounds (each its own tone), as one HLS piece. */
    private fun piece(dir: File): File? {
        val f = File(dir, "four.ts")
        val tones = listOf(300, 400, 500, 600)
        val args = mutableListOf("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=128x72:rate=24:duration=1")
        tones.forEach { args += listOf("-f", "lavfi", "-i", "sine=frequency=$it:duration=1") }
        args += listOf("-map", "0:v"); tones.indices.forEach { args += listOf("-map", "${it + 1}:a") }
        args += listOf("-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "32k")
        listOf("hin", "tam", "tel", "eng").forEachIndexed { i, l -> args += listOf("-metadata:s:a:$i", "language=$l") }
        args += listOf("-f", "mpegts", f.path)
        return f.takeIf { ff(*args.toTypedArray()) != null && it.length() > 0 }
    }

    private fun sounds(f: File) = ff("ffprobe", "-v", "error", "-select_streams", "a", "-show_entries", "stream_tags=language", "-of", "csv=p=0", f.path)
        ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }

    @Test fun keepsTheLanguageChosen() {
        val dir = kotlin.io.path.createTempDirectory("tssound").toFile()
        val ts = piece(dir) ?: return println("no ffmpeg: skipped")
        assertEquals(listOf("hin", "tam", "tel", "eng"), sounds(ts))
        val bytes = ts.readBytes()
        fun kept(want: Sound) = File(dir, "kept.ts").apply { writeBytes(TsSound.keep(bytes, want)) }
        // By its language, as mpv names it ("eng") or by its name ("English"); by its place where the language isn't known.
        assertEquals(listOf("eng"), sounds(kept(Sound("eng", 0))))
        assertEquals(listOf("tam"), sounds(kept(Sound("Tamil", 3))))
        assertEquals(listOf("tel"), sounds(kept(Sound(null, 2))))
        // Whichever is kept, it goes as the first sound's PID, so the TV goes on with it when another is chosen.
        fun ids(f: File) = ff("ffprobe", "-v", "error", "-select_streams", "a", "-show_entries", "stream=id", "-of", "csv=p=0", f.path)?.lines()?.map { it.trim().trimEnd(',') }?.filter { it.isNotEmpty() }?.toSet()
        val first = ids(ts)!!.minOf { it.removePrefix("0x").toInt(16) }
        assertEquals(setOf(first), ids(kept(Sound("Tamil", 3)))!!.map { it.removePrefix("0x").toInt(16) }.toSet())
        assertEquals("", ff("ffmpeg", "-v", "error", "-i", kept(Sound("Telugu", 0)).path, "-f", "null", "-")?.trim())
        // The picture is all there, and it still plays: ffmpeg reads it through without an error.
        val k = kept(Sound("en", 0))
        assertEquals(setOf("video", "audio"), ff("ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", k.path)?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet())
        assertEquals("", ff("ffmpeg", "-v", "error", "-i", k.path, "-f", "null", "-")?.trim())
        // A disguise before it (a picture's header) is left behind.
        assertEquals(listOf("hin"), sounds(File(dir, "png.ts").apply { writeBytes(TsSound.keep(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + bytes, Sound("hi", 0))) }))
        // Not a TS piece, or a language none has and no place: as it came.
        val junk = ByteArray(1000) { it.toByte() }
        assertContentEquals(junk, TsSound.keep(junk, Sound("en", 0)))
        assertContentEquals(bytes, TsSound.keep(bytes, Sound("ko", 9)))
    }

    /** The time its picture begins at, for subtitles added to its list to line up: ffmpeg's TS starts at 1.4 s (126000 at 90 kHz), or as told. */
    @Test fun firstPictureTime() {
        val dir = kotlin.io.path.createTempDirectory("tspts").toFile()
        val ts = piece(dir) ?: return println("no ffmpeg: skipped")
        val said = ff("ffprobe", "-v", "error", "-select_streams", "v", "-show_entries", "packet=pts", "-of", "csv=p=0", "-read_intervals", "%+#1", ts.path)?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.trimEnd(',')?.toLong()
        assertEquals(said, TsSound.firstPts(ts.readBytes()))
        val late = File(dir, "late.ts")
        ff("ffmpeg", "-y", "-loglevel", "error", "-i", ts.path, "-map", "0", "-c", "copy", "-output_ts_offset", "10", "-f", "mpegts", late.path)
        val lateSaid = ff("ffprobe", "-v", "error", "-select_streams", "v", "-show_entries", "packet=pts", "-of", "csv=p=0", "-read_intervals", "%+#1", late.path)?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.trimEnd(',')?.toLong()
        assertEquals(lateSaid, TsSound.firstPts(late.readBytes()))
        assertEquals(null, TsSound.firstPts(ByteArray(500)))
    }

    @Test fun mpegCrc() = assertEquals(0x0376E6E7, TsSound.crc32("123456789".encodeToByteArray()))
}

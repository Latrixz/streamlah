package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

class DesktopSoundTest {
    /** A frame of the online voices' own kind: 24 kHz, 48 kbit/s, mono, 24 ms in 144 bytes. */
    private val frame = ByteArray(144).also { it[0] = 0xff.toByte(); it[1] = 0xf3.toByte(); it[2] = 0x64; it[3] = 0xc4.toByte() }
    private fun sound(frames: Int) = ByteArray(144 * frames) { frame[it % 144] }

    @Test fun silenceAfterASentence() {
        val said = sound(100)
        val (all, ms) = withSilence(said, 6000)!!
        assertEquals(2400, ms)
        assertContentEquals(said, all.copyOf(said.size))
        assertEquals(0, all.size % 144); assertTrue((all.size - said.size) / 144 * 24 in 6000..6048)
        for (i in said.size until all.size step 144) assertContentEquals(frame, all.copyOfRange(i, i + 144))
        // Not an MP3 (or cut to nothing): played as it is.
        assertNull(withSilence("RIFF....WAVE".toByteArray(), 6000)); assertNull(withSilence(ByteArray(0), 6000))
    }

    /** Through the app's own mpv, one after another: each heard whole, where macOS 27's output let its last second and a half go. */
    @Test fun heardToItsEnd() {
        val native = File("../desktopApp/native/macos")
        if (!System.getProperty("os.name").startsWith("Mac") || !File(native, "libmpv.dylib").exists()) return
        System.setProperty("streamlah.native", native.canonicalPath)
        val player = DesktopSound(); val file = File.createTempFile("sentence", ".mp3")
        try {
            runBlocking {
                for (frames in listOf(150, 60, 120)) {
                    file.writeBytes(sound(frames))
                    var last = 0L; val from = System.currentTimeMillis()
                    player.play(file) { last = it }
                    val took = System.currentTimeMillis() - from
                    println("heard: ${frames * 24} ms, at $last after $took ms")
                    assertTrue(last >= frames * 24 && took >= frames * 24 && took < frames * 24 + 3000, "${frames * 24} ms: at $last after $took")
                }
            }
        } finally { file.delete() }
        assertFalse(File(file.path + ".quiet.mp3").exists())
    }
}

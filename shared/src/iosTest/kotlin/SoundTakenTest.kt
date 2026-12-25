package com.streamlah

import com.streamlah.mpv.*
import kotlinx.cinterop.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.AVFAudio.*
import platform.Foundation.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class SoundTakenTest {
    /** Another app takes the sound and gives it back: told each time, and whether to play on. */
    @Test fun toldOfAnotherApp() {
        val heard = mutableListOf<String>()
        val o = onSoundTaken({ heard += "taken" }) { heard += if (it) "play on" else "over" }
        fun say(vararg info: Pair<Any?, Any?>) {
            NSNotificationCenter.defaultCenter.postNotificationName(AVAudioSessionInterruptionNotification, null, mapOf(*info))
            NSRunLoop.mainRunLoop.runUntilDate(NSDate().dateByAddingTimeInterval(.05))
        }
        fun n(v: ULong) = NSNumber(unsignedLong = v)
        val type = AVAudioSessionInterruptionTypeKey
        say(type to n(AVAudioSessionInterruptionTypeBegan))
        say(type to n(AVAudioSessionInterruptionTypeEnded), AVAudioSessionInterruptionOptionKey to n(AVAudioSessionInterruptionOptionShouldResume))
        say(type to n(AVAudioSessionInterruptionTypeBegan))
        say(type to n(AVAudioSessionInterruptionTypeEnded))
        // Only told late, as the app woke.
        say(type to n(AVAudioSessionInterruptionTypeBegan), AVAudioSessionInterruptionWasSuspendedKey to NSNumber(bool = true))
        NSNotificationCenter.defaultCenter.removeObserver(o)
        assertEquals(listOf("taken", "play on", "taken", "over"), heard)
    }

    /** How the app's sound stands once mpv's AudioUnit plays: whether mixed with other apps'. */
    private fun mixes(own: Boolean): Boolean = memScoped {
        // Three seconds of silence.
        val wav = "/tmp/sound-taken.wav".toPath(); val n = 48000 * 2 * 3
        FileSystem.SYSTEM.write(wav) {
            writeUtf8("RIFF"); writeIntLe(36 + n); writeUtf8("WAVEfmt "); writeIntLe(16); writeShortLe(1); writeShortLe(1)
            writeIntLe(48000); writeIntLe(96000); writeShortLe(2); writeShortLe(16); writeUtf8("data"); writeIntLe(n); write(ByteArray(n))
        }
        val h = mpv_create()!!
        if (own) IosMpv.ownSound(h)
        mapOf("vid" to "no", "vo" to "null", "ao" to "audiounit", "config" to "no").forEach { (k, v) -> mpv_set_option_string(h, k, v) }
        assertEquals(0, mpv_initialize(h))
        val cmd = allocArray<CPointerVar<ByteVar>>(3); cmd[0] = "loadfile".cstr.getPointer(this); cmd[1] = wav.toString().cstr.getPointer(this); cmd[2] = null
        assertEquals(0, mpv_command(h, cmd.reinterpret()))
        fun get(name: String) = mpv_get_property_string(h, name)?.let { s -> s.toKString().also { mpv_free(s) } }
        val end = platform.posix.time(null) + 10
        while (get("current-ao") == null && platform.posix.time(null) < end) mpv_wait_event(h, 0.05)
        assertEquals("audiounit", get("current-ao"))
        val s = AVAudioSession.sharedInstance()
        assertEquals(AVAudioSessionCategoryPlayback, s.category)
        (s.categoryOptions and AVAudioSessionCategoryOptionMixWithOthers != 0uL).also { mpv_terminate_destroy(h) }
    }
    /** mpv left to itself mixes with other apps, so neither pauses the other; the app's own doesn't. (Only with -PtestPlayer.) */
    @Test fun notMixed() { assertTrue(mixes(own = false)); assertEquals(false, mixes(own = true)) }
}

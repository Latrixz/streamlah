package com.streamlah

import kotlinx.coroutines.*
import java.io.File

/**
 * Sound on a computer: an mpv of its own with no picture (the player the app carries), how far in it is read as it
 * plays. Where there is none (a Mac's tests), a Mac's afplay, how far in counted from when it began.
 */
internal class DesktopSound : SoundPlayer {
    private val lock = Any()
    private var mpv: JvmMpv? = null
    private var tried = false
    @Volatile private var now: Process? = null

    private fun mpv(): JvmMpv? = synchronized(lock) {
        if (!tried) {
            tried = true
            mpv = (JvmMpv.make() as? JvmMpv)?.also { m ->
                listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "keep-open" to "no", "ytdl" to "no").forEach { (k, v) -> m.option(k, v) }
                m.startSound()
            }
        }
        mpv
    }

    override suspend fun play(file: File, at: (Long) -> Unit) {
        val m = withContext(Dispatchers.IO) { mpv() }
        if (m != null) return withMpv(m, file, at)
        if (File("/usr/bin/afplay").canExecute()) return withAfplay(file, at)
    }

    /**
     * To the end of its last word: mpv's AVFoundation output (macOS 27's, [JvmMpv.make]) says a file is over while up to two
     * seconds of it are still to be heard, and lets those go. So silence is played after the sentence, and it is over once
     * its own length has been heard, never by mpv's word for it.
     */
    private suspend fun withMpv(m: JvmMpv, file: File, at: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val quiet = withSilence(file.readBytes(), 6000)
        val padded = quiet?.let { (bytes, _) -> File(file.path + ".quiet.mp3").apply { writeBytes(bytes) } }
        try {
            m.command("loadfile", (padded ?: file).path, "replace")
            // Begun once it isn't idle; over once it is again (or its file ends).
            var begun = false
            val since = System.currentTimeMillis()
            while (isActive) {
                val idle = m.get("idle-active") == "yes"
                if (!idle) begun = true
                if (begun && idle) break
                if (!begun && System.currentTimeMillis() - since > 4000) break
                val ms = m.get("time-pos")?.toDoubleOrNull()?.let { (it * 1000).toLong() }
                if (begun && ms != null) { at(ms); if (quiet != null && ms >= quiet.second) { m.command("stop"); break } }
                delay(25)
            }
        } finally { if (!isActive) m.command("stop"); padded?.delete() }
    }

    private suspend fun withAfplay(file: File, at: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val p = ProcessBuilder("/usr/bin/afplay", file.path).redirectErrorStream(true).start()
        now = p
        try {
            val since = System.currentTimeMillis()
            while (p.isAlive && isActive) { at(System.currentTimeMillis() - since); delay(25) }
        } finally { if (p.isAlive) p.destroy() }
    }

    override fun stop() { mpv?.command("stop"); now?.destroy() }
}

/**
 * An MP3 of one steady rate (an online voice's) with at least [ms] of silence after it, and how long it was itself, in
 * milliseconds; null where it isn't one. The silence is frames as its own, with nothing in them.
 */
internal fun withSilence(sound: ByteArray, ms: Int): Pair<ByteArray, Long>? {
    fun at(i: Int) = sound[i].toInt() and 0xff
    if (sound.size < 4 || at(0) != 0xff || at(1) and 0xe6 != 0xe2) return null
    val version = at(1) shr 3 and 3; val rate = at(2) shr 4; val pace = at(2) shr 2 and 3
    if (version == 1 || rate == 0 || rate == 15 || pace == 3) return null
    val kbps = (if (version == 3) listOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320) else listOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160))[rate - 1]
    val hz = listOf(44100, 48000, 32000)[pace] / when (version) { 3 -> 1; 2 -> 2; else -> 4 }
    val samples = if (version == 3) 1152 else 576
    val size = samples / 8 * kbps * 1000 / hz
    // Its head without the bits that say a check follows, or that this frame is a byte longer.
    val still = ByteArray(size).also { it[0] = sound[0]; it[1] = (at(1) or 1).toByte(); it[2] = (at(2) and 0xfd).toByte(); it[3] = sound[3] }
    val out = java.io.ByteArrayOutputStream(); out.write(sound)
    repeat((ms.toLong() * hz / samples / 1000).toInt() + 1) { out.write(still) }
    return out.toByteArray() to sound.size * 8L / kbps
}

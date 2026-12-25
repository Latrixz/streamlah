package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A sound behind a novel on a computer: an mpv of its own, without a picture, its file begun again as it ends. */
internal suspend fun desktopLoop(name: String, sound: ByteArray): SoundLoop? = withContext(Dispatchers.IO) {
    val m = JvmMpv.make() as? JvmMpv ?: return@withContext null
    listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "ytdl" to "no", "volume" to "0", "loop-file" to "inf",
        "input-media-keys" to "no", "audio-client-name" to "StreamLah").forEach { (k, v) -> m.option(k, v) }
    m.startSound()
    m.command("loadfile", kept(File(System.getProperty("java.io.tmpdir"), "streamlah-ambience"), name, sound).path, "replace")
    object : SoundLoop {
        // mpv's volume is a cube of what is heard; this is the gain itself.
        override fun volume(v: Float) = m.set("volume", (Math.cbrt(v.toDouble()) * 100).toString())
        // Off the app's thread: mpv takes a moment to end.
        override fun stop() { kotlin.concurrent.thread(isDaemon = true, name = "ambience end") { m.end() } }
    }
}

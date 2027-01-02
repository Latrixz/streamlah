package com.streamlah

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Sound is heard sixteen thousand times a second: enough for speech's band. */
private const val RATE = 16000
private class Going { @Volatile var done = false; @Volatile var stop = false }

/**
 * [core], an mpv of its own, reads the sound of [url] alone from [fromMs] to [toMs] (0: its end) as fast as it comes (untimed), as raw samples
 * into a file called [name] (16 kHz, one channel), which [ear] hears as it grows and which is gone after. Nothing is played. [sides]: sound
 * that comes beside it; [here]: still wanted. A video's, for its subtitles, and a song's, for its words.
 */
internal suspend fun hearWith(core: MpvCore, host: MpvHost, name: String, url: String, headers: Map<String, String>, fromMs: Long, toMs: Long, ear: Ear, aid: String = "auto", sides: List<String> = emptyList(), lavf: String = "", here: () -> Boolean = { true }): Boolean {
    val file = withContext(Dispatchers.Default) { host.keep(name, "") }
    fun opt(k: String, v: String) = core.option(k, v)
    listOf("config" to "no", "terminal" to "no", "msg-level" to "all=no", "vid" to "no", "video" to "no", "vo" to "null", "sid" to "no", "sub-auto" to "no", "audio-file-auto" to "no",
        "ytdl" to "no", "load-scripts" to "no", "input-default-bindings" to "no", "osc" to "no", "idle" to "yes", "keep-open" to "no", "audio-display" to "no",
        "ao" to "pcm", "ao-pcm-file" to file, "ao-pcm-waveheader" to "no", "untimed" to "yes", "audio-samplerate" to "$RATE", "audio-channels" to "mono", "audio-format" to "s16",
        "hr-seek" to "yes", "cache" to "yes", "network-timeout" to "15", "force-seekable" to "yes", "demuxer-lavf-o" to lavf, "stream-lavf-o" to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5",
        "user-agent" to (headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: host.agent),
        "referrer" to (headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: ""),
        "http-proxy" to (Proxying.forUrl(url)?.url ?: "")).forEach { (k, v) -> opt(k, v) }
    core.startSound()
    val flags = Going()
    val listening = inThread("speech") {
        runCatching {
            headers.forEach { (k, v) -> if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true)) core.command("change-list", "http-header-fields", "append", "$k: $v") }
            sides.forEach { core.command("change-list", "audio-files", "append", it) }
            core.set("aid", aid); core.set("start", "${fromMs / 1000.0}"); if (toMs > 0) core.set("end", "${toMs / 1000.0}")
            core.command("loadfile", if (url.startsWith("file:")) host.path(url) else url, "replace")
            while (!flags.stop) { val e = core.wait(.25); if (e.id == 1 || e.id == 7) break }
        }
        flags.done = true
        core.end()
    }
    var at = 0L; var whole = true
    try {
        var left: Byte? = null
        while (true) {
            val finished = flags.done
            // Read, turned into samples and heard away from the window's thread: on it, a file still being written
            // (Windows, its virus scan) held the window 6 s.
            val got = withContext(Dispatchers.Default) {
                val bytes = host.piece(file, at, 1 shl 20)
                if (bytes.isEmpty()) return@withContext 0
                at += bytes.size
                val all = if (left != null) byteArrayOf(left!!) + bytes else bytes
                val n = all.size / 2; left = if (all.size % 2 == 1) all.last() else null
                val pcm = ShortArray(n) { ((all[2 * it + 1].toInt() shl 8) or (all[2 * it].toInt() and 0xff)).toShort() }
                val heardUs = fromMs * 1000 + (at / 2 - n) * 1_000_000L / RATE
                ear.hear16(pcm, n, 1, RATE, heardUs)
                bytes.size
            }
            if (got > 0) continue
            if (finished || !here()) break
            delay(150)
        }
    } catch (x: CancellationException) { whole = false; throw x } finally {
        // Seen within a quarter of a second by its thread, which ends it.
        flags.stop = true
        withContext(NonCancellable + Dispatchers.Default) { listening.join(3000); host.drop(file) }
    }
    return whole && at > 0
}

package com.streamlah

import org.jetbrains.skia.EncodedImageFormat

/** How wide a video's picture is kept at most. */
private const val PEEK_PX = 480

/**
 * A frame of the video at [path] (a place, not an address: mpv takes no "file:/…"), a tenth of the way in, written small to [picture] as a JPEG, and how long it is (ms); null where it can't be
 * opened. By a player of its own ([mpv], let go after), without sound and shown nowhere; its picture is encoded here, as the mpv the app
 * comes with has no encoder of pictures ("screenshot-to-file" fails). Not on the window's thread.
 */
internal suspend fun peekWith(p: Platform, mpv: MpvCore?, path: String, picture: String): Long? {
    val (bytes, ms) = frameOf(mpv ?: return null, path) ?: return null
    p.writeBytes(picture, bytes)
    return ms
}

private fun frameOf(m: MpvCore, path: String): Pair<ByteArray, Long>? {
    try {
        for ((k, v) in listOf("config" to "no", "terminal" to "no", "vo" to "libmpv", "ao" to "null", "audio" to "no", "sid" to "no", "sub-auto" to "no", "audio-file-auto" to "no", "osd-level" to "0", "ytdl" to "no",
            "load-scripts" to "no", "idle" to "yes", "pause" to "yes", "keep-open" to "always", "cache" to "no", "hr-seek" to "no", "hwdec" to "no", "vd-lavc-threads" to "2", "start" to "10%")) m.option(k, v)
        if (!m.start {} || m.command("loadfile", path, "replace") < 0) return null
        val from = kotlin.time.TimeSource.Monotonic.markNow(); var begun = false
        while (from.elapsedNow().inWholeSeconds < 12) {
            val e = m.wait(.02)
            when (e.id) { 25 -> m.goOn(e.hook); 6 -> begun = true; 7 -> if (begun) return null }
            // Asked for as soon as there is one: mpv doesn't say it is shown before that.
            if (!m.fresh()) continue
            val w = m.get("video-params/dw")?.toIntOrNull() ?: continue; val h = m.get("video-params/dh")?.toIntOrNull() ?: continue
            if (w <= 0 || h <= 0) continue
            // As it is held: a phone's film on its side is turned.
            val turned = (m.get("video-params/rotate")?.toIntOrNull() ?: 0) % 180 != 0
            val iw = if (turned) h else w; val ih = if (turned) w else h
            val pw = minOf(iw, PEEK_PX) / 2 * 2; val ph = (ih.toLong() * pw / iw).toInt().coerceIn(2, PEEK_PX * 3) / 2 * 2
            val image = m.picture(pw.coerceAtLeast(2), ph) ?: continue
            val bytes = try { image.encodeToData(EncodedImageFormat.JPEG, 82)?.bytes } finally { image.close() }
            return (bytes ?: return null) to ((m.get("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        }
        return null
    } finally { m.end() }
}

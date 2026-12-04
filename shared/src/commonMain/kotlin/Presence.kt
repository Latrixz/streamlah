package com.streamlah

/** What a computer's Discord shows its friends of what is watched or read. [startMs] and [endMs]: the clock's time at the video's start and end; null while it rests.
 * [reading]: a manga, shown as Playing, as Discord has no Reading; [startMs] is when the reader opened, so it counts up. */
data class Showing(val title: String, val line: String?, val poster: String?, val paused: Boolean, val startMs: Long?, val endMs: Long?, val reading: Boolean = false) {
    /** Worth telling again: something else is shown, or the time moved by more than a few seconds (Discord takes five in twenty). */
    fun differs(from: Showing?): Boolean = from == null || title != from.title || line != from.line || poster != from.poster || paused != from.paused || reading != from.reading ||
        kotlin.math.abs((startMs ?: 0) - (from.startMs ?: 0)) > 5000 || kotlin.math.abs((endMs ?: 0) - (from.endMs ?: 0)) > 5000
}

fun showing(t: Title, e: Episode?, playing: Boolean, positionMs: Long, durationMs: Long, now: Long): Showing {
    val start = if (playing && durationMs > 0) now - positionMs else null
    return Showing(t.name, e?.full(), posterOf(t, e), !playing, start, start?.plus(durationMs))
}

fun reading(t: Title, chapter: Episode, since: Long): Showing =
    Showing(t.name, chapter.number?.let { tr("Chapter {1}", it) } ?: chapter.name?.takeIf { it.isNotBlank() }, posterOf(t, chapter), false, since, null, reading = true)

// A poster that needs headers of its own can't be fetched by Discord.
private fun posterOf(t: Title, e: Episode?) = (e?.poster?.takeIf { t.poster == null } ?: t.poster)?.takeIf { it.startsWith("https://") && it.length <= 256 && t.posterHeaders.isNullOrEmpty() }

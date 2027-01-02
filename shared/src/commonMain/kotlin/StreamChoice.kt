package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.async

/*
 * The player's streams chosen two ways, as a user asked: by quality, from whichever source has it (the source found for them),
 * and by source, for when one doesn't play. Sub or Dub, where the title has both, is chosen with the quality.
 */

/** A source's streams in the player's list, by their places in it. */
@Immutable data class SourceStreams(val name: String, val rows: List<Int>)

/**
 * The streams by where they came from, in the order each first came: by the source that found them where there are several
 * (the title's own, the others looked in); where there is one, by what gave them inside it (an add-on, an extension's server),
 * as the list of streams has its tabs.
 */
fun bySource(links: List<Stream>, sourceOf: (Stream) -> String): List<SourceStreams> {
    val sources = links.indices.groupBy { sourceOf(links[it]) }
    if (sources.size != 1) return sources.map { (k, v) -> SourceStreams(k, v) }
    val only = sources.keys.first()
    return links.indices.groupBy { links[it].from?.trim()?.ifEmpty { null } ?: only }.map { (k, v) -> SourceStreams(k, v) }
}

/** One quality, from every source: the streams that have it ([rows], in the list's order: best first), and whether the one playing offers it among its own sizes. */
@Immutable data class QualityChoice(val step: Int, val rows: List<Int>, val own: Boolean)

/** The qualities there are, highest first: each stream's ([qualityStep]) and the sizes the one playing offers ([heights]). Not those that don't say. */
fun qualities(links: List<Stream>, heights: List<Int>): List<QualityChoice> {
    val own = heights.map(::qualityStep).toSet()
    return (links.map { qualityStep(it.quality) } + own).filter { it > 0 }.distinct().sortedDescending()
        .map { st -> QualityChoice(st, links.indices.filter { qualityStep(links[it].quality) == st }, st in own) }
}

/** The stream to play [q] with: the first in the list's order that hasn't failed, from [source] where it has one. */
fun bestAt(links: List<Stream>, q: QualityChoice, failed: Set<Int>, source: String?, sourceOf: (Stream) -> String): Int? {
    val left = q.rows.filter { it !in failed }
    return left.firstOrNull { sourceOf(links[it]) == source } ?: left.firstOrNull()
}

/**
 * A height as its quality is named, by [ratio] (width for each of height): a picture wider than 16:9 by its width, as releases
 * are named, so a film's 1920×800 is 1080p and 1280×534 is 720p.
 */
fun named(height: Int, ratio: Float): Int = if (height > 0 && ratio > 0f && ratio < 1f) named(kotlin.math.round(height * ratio).toInt(), 1f / ratio) // A tall one (a short drama's 1080×1920) by its narrow side, as it would be turned.
    else if (height > 0 && ratio > 16f / 9f + .05f) kotlin.math.round(height * ratio * 9f / 16f).toInt() else height

/** The quality a picture of [height] shows, as the buttons say it ("1080p"): a wide one by the step its width makes, another as it is. */
fun shownQuality(height: Int, ratio: Float): String? = named(height, ratio).let { n -> heightName(if (n != height) qualityStep(n).takeIf { it > 0 } ?: n else n) }

/** The size of the stream playing ([heights], at [ratio]) that is [step]: the largest of them. */
fun heightAt(heights: List<Int>, step: Int, ratio: Float = 16f / 9f): Int? = heights.filter { qualityStep(named(it, ratio)) == step }.maxOrNull()

/** "Dubbed", "Dub": Dub; "Subbed", "Sub": Sub; another of a source's own names as it is. */
fun dubLabel(dub: String?): String = when (dub?.trim()?.lowercase()) {
    "dub", "dubbed" -> tr("Dub"); "sub", "subbed" -> tr("Sub"); null, "" -> tr("Original"); else -> dub
}

/** The same episode in each of its dubs (Sub, Dub), where the title has more than one; else none. */
fun dubsOf(e: Episode, all: List<Episode>): List<Episode> {
    if (e.number == null) return emptyList()
    val same = all.filter { it.number == e.number && (it.season ?: 1) == (e.season ?: 1) }.distinctBy { it.dub }
    return same.takeIf { it.size > 1 }.orEmpty()
}

/** The streams to try for [q], in turn: those that haven't failed and aren't the one playing ([pick]), from [source] first, each in the list's order. */
fun qualityOrder(links: List<Stream>, q: QualityChoice, failed: Set<Int>, pick: Int, source: String?, sourceOf: (Stream) -> String): List<Int> =
    q.rows.filter { it !in failed && it != pick }.sortedBy { sourceOf(links[it]) != source }

/** How long each stream of a quality is asked, while what plays goes on: one that says nothing by then may still play. */
const val QUALITY_CHECK_EACH_MS = 8_000L

/** What a stream's server said when asked, as far as trying it goes: it answered; it may play (no clear answer, or one the player gets past with its own headers, cookies or proxy); it is gone. */
enum class StreamAnswer { Yes, Maybe, No }
fun answerOf(r: Reach) = when (r) { Reach.Yes -> StreamAnswer.Yes; Reach.Gone -> StreamAnswer.No; else -> StreamAnswer.Maybe }

/**
 * Which of [order] to try, all asked at once: the earliest that answers; else the earliest that may play (one that says nothing
 * within [eachMs] may); null only where all are gone.
 */
suspend fun firstAnswering(order: List<Int>, eachMs: Long = QUALITY_CHECK_EACH_MS, check: suspend (Int) -> StreamAnswer): Int? = kotlinx.coroutines.coroutineScope {
    val asks = order.map { i -> async { kotlinx.coroutines.withTimeoutOrNull(eachMs) { runCatching { check(i) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; StreamAnswer.No } } ?: StreamAnswer.Maybe } }
    try {
        var maybe: Int? = null
        for ((n, i) in order.withIndex()) when (asks[n].await()) { StreamAnswer.Yes -> return@coroutineScope i; StreamAnswer.Maybe -> if (maybe == null) maybe = i; StreamAnswer.No -> {} }
        maybe
    } finally { asks.forEach { it.cancel() } }
}

/** How long a quality is tried, all its streams together, before what played before comes back. */
const val QUALITY_TRY_MS = 20_000L
/** The same where its video is coming: a remux of tens of GB has its index at its other end and needs tens of MB for its first seconds. */
const val QUALITY_COMING_MS = 60_000L
/** Whether a stream or quality picked while another played has had its time: [waitedMs] since it was, [coming] where some of it is here. */
fun tryOver(waitedMs: Long, coming: Boolean) = waitedMs >= if (coming) QUALITY_COMING_MS else QUALITY_TRY_MS
/** Something of the video opening is here: its length, or some of it past where it starts. */
val Player.coming get() = durationMs > 0 || bufferedMs > positionMs

/** A quality being tried since [began]: [back], what played before, where it was ([backAt]), the quality chosen then ([was]) and the size it showed ([shown]). */
class QualityTry(val step: Int, val back: Attempt, val backAt: Long, val was: Int?, val shown: String?, val began: Long)

/** A stream picked in Sources while another played: should it not play, that one comes back where it was ([back], at [backAt]), named [shown]. */
class StreamTry(val back: Attempt, val backAt: Long, val shown: String, val began: Long)

/**
 * What the player's buttons say of what plays: its quality ("1080p"), the source it is from and whether that is still
 * [loading]; and the dubs of this episode ([dubs], "Sub", "Dub"), [dub] the one playing, which [onDub] turns to another.
 */
@Stable class Choosing(val quality: String? = null, val source: String? = null, val loading: Boolean = false,
                       val dubs: List<String> = emptyList(), val dub: Int = -1, val onDub: (Int) -> Unit = {},
                       /** Time by speech beside the subtitles' button, while a subtitle file is on. */
                       val canTime: Boolean = false, val onTime: () -> Unit = {},
                       /** No picture yet, the bars up all the same (While a video opens: Player). */ val early: Early? = null)
val LocalChoosing = compositionLocalOf { Choosing() }

/**
 * A video that ended far shorter than it should be: a server's placeholder or a cut file, not the episode or film. Under 40% of
 * its length where the source says one ([minutes]); else an episode ([episode]) under 3 minutes. Never a short drama's
 * ([shortForm]: a minute or two each, as they are made, one far shorter than the next, whatever length its source gives): taken
 * for a stream that didn't play, an episode left playing in the floating window began again from its start (as the owner found).
 * Such an end is a stream that didn't play, not one watched: it neither counts as seen nor goes on to the next episode.
 */
fun cutShort(durationMs: Long, minutes: Int?, episode: Boolean, shortForm: Boolean = false): Boolean = durationMs > 0 && !shortForm && when {
    minutes != null && minutes > 0 -> durationMs < minutes * 60_000L * 2 / 5
    else -> episode && durationMs < 180_000
}

/**
 * A video that was playing ([played]: this episode's own, not one still opening) and stopped by itself in its last 20 seconds, where
 * Up next already shows: a server that closes early, or a file whose last bytes don't come. It is over, not to be tried on other streams.
 */
fun brokeAtEnd(player: Player, played: Boolean): Boolean =
    played && player.showing && !player.live && !player.ended && player.durationMs > 120_000 && player.durationMs - player.positionMs <= 20_000

/** A video's closing stretch, a film's credits: its last twentieth, [CLOSING_MS] at most. */
const val CLOSING_MS = 180_000L
/** How near the place a fresh link was asked for at a second stop is, to be the same one. */
const val SAME_BREAK_MS = 60_000L
/**
 * A stream that stopped at [at] in the closing stretch of [durationMs], where a fresh link was had for it already ([renewedAt]) and it
 * came back: what the file or its server has ends there. Over, rather than one fresh link after another under a film's credits.
 */
fun brokeAgainNearEnd(at: Long, durationMs: Long, renewedAt: Long?): Boolean =
    renewedAt != null && durationMs > 120_000 && durationMs - at <= minOf(CLOSING_MS, durationMs / 20) && kotlin.math.abs(at - renewedAt) <= SAME_BREAK_MS

/**
 * A film's length as the player says it: its source's ([minutes]), but the video's own where it runs far longer than that
 * (a film of 3:22 its source said was 3 minutes). A video shorter than the source says may be a cut one: the source's stays.
 */
fun lengthSaid(minutes: Int?, videoMs: Long): Int? = minutes?.takeIf { it > 0 }?.let { if (videoMs > it * 90_000L) (videoMs / 60_000).toInt() else it }

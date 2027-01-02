package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/** What a live stream lets one do: [None], it isn't one; [Edge], only what is being sent now, as most channels; [Rewinds], gone back in, as some matches. */
enum class LiveKind { None, Edge, Rewinds }

/** The least a live stream keeps to be gone back in. Not two minutes itself: a window of just that goes a few seconds up and down as it moves on, and the bar would come and go. */
private const val REWINDS_MS = 110_000L
/** Further than this behind where a live stream is joined, it isn't "live" any more: a piece or two behind is only how such streams come. */
private const val BEHIND_MS = 15_000L
/** A live stream this close to the newest there is of it has nothing to be faster for. */
private const val LIVE_EDGE_MS = 3_000L

fun Player.liveKind(t: Title): LiveKind = when {
    live -> if (seeks) LiveKind.Rewinds else LiveKind.Edge
    // Its playlist calls it live, whatever the player makes of it (one long file has no word for it, and mpv takes a while to tell): one with a real length is a film from a playlist.
    t.saidLive && durationMs < REWINDS_MS -> LiveKind.Edge
    else -> LiveKind.None
}
/** [liveKind], composed again only as it changes (a live stream's length moves all the time). */
@Composable
fun liveKindOf(p: Player, t: Title): LiveKind = remember(p, t) { derivedStateOf { p.liveKind(t) } }.value

/** Whether what plays can be moved about in: it has a length, and a live stream keeps enough to go back to. */
val Player.seeks: Boolean get() = durationMs > 0 && (!live || durationMs >= REWINDS_MS)
/** Whether it can play faster: not a channel, which has nothing ahead. */
fun Player.paces(t: Title) = liveKind(t) != LiveKind.Edge

/** Whether a live stream has caught up: by the end of its window where the player knows one (Android's HLS), else by what is loaded (mpv, a channel sent as one long file). */
internal fun Player.atLiveEdge(t: Title): Boolean {
    if (!showing || liveKind(t) == LiveKind.None) return false
    return (if (durationMs > 0) durationMs else bufferedMs) - positionMs < LIVE_EDGE_MS
}

/** How far [ms] is behind a live stream's now, "−1:20"; null where that is now. */
internal fun Player.behind(ms: Long): String? = (liveEdgeMs - ms).takeIf { it > BEHIND_MS }?.let { "−" + clock(it) }
/** A moment [ms] as it is said by the line of time: its time, or in a live stream how far behind now. */
@Composable
internal fun Player.said(ms: Long): String = if (!live) clock(ms) else behind(ms) ?: tr("Live")

/** The buttons a live stream has no use for left out: seconds back and ahead and the speed where it can't be gone back in; an intro's length and Time by speech in any. */
internal fun Bars.forLive(k: LiveKind): Bars {
    val off = when (k) { LiveKind.None -> return this; LiveKind.Edge -> setOf(Ctl.Rewind, Ctl.Ahead, Ctl.Skip, Ctl.Speed, Ctl.Speech); LiveKind.Rewinds -> setOf(Ctl.Skip, Ctl.Speech) }
    return copy(top = top.filter { it !in off }, middle = middle.filter { it !in off }, bottom = bottom.filter { it !in off })
}

/** In place of the time and length of a live stream, which say nothing: a red dot and Live. Gone back in it, the dot is grey and how far behind is said; pressed, it is live again. */
@Composable
internal fun LivePill(p: Player, at: () -> Long, kind: LiveKind, style: TextStyle, modifier: Modifier = Modifier, onSeek: (Long) -> Unit) {
    val behind = if (kind == LiveKind.Rewinds) p.behind(at()) else null
    val shape = RoundedCornerShape(14.dp)
    // A button all the while it can be one: the focus of a remote stays on it once pressed.
    Row(modifier.then(if (kind == LiveKind.Rewinds) Modifier.pressable(14.dp) { if (p.behind(at()) != null) onSeek(p.liveEdgeMs) } else Modifier)
        .smokeGlass(shape, Color(0x59101216), BUTTON_VEIL).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(if (behind == null) Color(0xFFFF4B4B) else Color(0x99FFFFFF), CircleShape))
        Txt(tr("Live"), style, maxLines = 1)
        if (behind != null) Txt(behind, style.copy(color = Color(0xCCFFFFFF), fontFeatureSettings = "tnum"), maxLines = 1)
    }
}

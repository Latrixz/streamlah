package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/** The furthest the sound is moved from the picture, and how far the dial's arrows move it. */
const val SOUND_MOST_MS = 5_000L
const val SOUND_STEP_MS = 50L

/**
 * The sound moved against the picture (the Audio panel's Sound timing), where a source's own is off: later is positive. Each stream's is its
 * own, as another server's copy may be right, and is there again when the same one plays: after another was tried, and in the episodes that
 * follow. Gone with the player, as a subtitle's timing is.
 */
class SoundTiming {
    var ms by mutableLongStateOf(0L); private set
    private var stream: String? by mutableStateOf(null)
    private val set = HashMap<String, Long>()
    /** [key]'s stream plays in [player] now: as it was left. */
    fun plays(player: Player, key: String) { stream = key; ms = set[key] ?: 0L; if (player.soundDelayMs != ms) player.delaySound(ms) }
    fun move(player: Player, to: Long) { ms = to.coerceIn(-SOUND_MOST_MS, SOUND_MOST_MS); stream?.let { set[it] = ms }; player.delaySound(ms) }
}

fun soundDelayLabel(ms: Long): String = if (ms == 0L) tr("As made") else "${if (ms > 0) "+" else "−"}${abs(ms)} ms"
/** Milliseconds as typed ("-150", "+80 ms"), to the whole one; null where it is no number. */
fun soundDelayTyped(text: String): Long? = delayTyped(text.trim().removeSuffix("ms"))?.let { it / 1000 }

/**
 * What a player whose picture goes by its sound's clock (ExoPlayer) is told of that clock, for the sound to come [delayUs] later: that much
 * further than what is heard. Earlier, the clock first stands at where the sound began ([begins]) until the sound is that far ahead, rather
 * than going back before it.
 */
class SoundClock(private val delayUs: () -> Long) {
    private var fromUs: Long? = null
    fun begins(atUs: Long) { if (fromUs == null) fromUs = atUs }
    /** A seek, or another stream. */
    fun anew() { fromUs = null }
    fun told(heardUs: Long): Long { val d = delayUs(); return if (d < 0) maxOf(heardUs + d, minOf(heardUs, fromUs ?: heardUs)) else heardUs + d }
}

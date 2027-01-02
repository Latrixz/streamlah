package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlin.math.abs

/** When what plays will be over, were it to go on from [at] at this [speed] from [now]; null where it has no end to say (live, or its length not known yet). */
fun endOf(now: Long, at: Long, all: Long, speed: Float): Long? =
    if (all <= 0 || speed <= 0f) null else now + ((all - at.coerceIn(0, all)) / speed.toDouble()).toLong()

/** The end said before, kept while the new one is within a few seconds of it: a player's place comes in steps, and near a full minute the words would go to and fro. */
class EndKept { private var end = Long.MIN_VALUE / 2; fun of(new: Long): Long { if (abs(new - end) > 3_000) end = new; return end } }

/**
 * "Ends at 11:22 PM" (Ahmed Tanvir, Telegram): when what plays will be over, by the device's clock where the person is, as they have times written ([clockText]).
 * It counts the speed, moves with a seek, and with the clock while paused; null where the person turned it off, and where there is no end.
 */
@Composable
fun endsAt(all: Long, speed: Float, at: () -> Long): String? {
    val store = LocalStore.current
    if (!store.prefs.orders.endsAt) return null
    // Paused, nothing else has it read the clock again; and the time zone may have changed since (a laptop taken abroad).
    var beat by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { store.platform.freshZone(); beat++; delay(5_000) } }
    val kept = remember(all, speed) { EndKept() }
    beat
    return endOf(store.platform.now(), at(), all, speed)?.let { tr("Ends at {1}", clockText(kept.of(it))) }
}

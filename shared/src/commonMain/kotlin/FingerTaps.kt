package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * A finger's taps on the player, so that a double tap never flashes the controls on and off (m4Aarkz, Discord) and a tap still shows them at once:
 * hidden, a tap brings them as it lifts (rising from nothing, RisingControls), and the press of a second one puts them away again ([pressed]), the line of
 * time alone saying how far it moved, as YouTube's; shown, a tap hides them only once no second tap came (where a double tap does something: moves back or ahead, or plays and pauses in the middle), as a late hiding isn't felt.
 * After a double tap moved, more taps on the same side go on moving at once, each one more step, until they stop coming for a moment.
 * Where a double tap does nothing (it is off, or the player is locked), a tap shows or hides them as it lifts.
 */
internal class FingerTaps(private val scope: CoroutineScope, private val twiceMs: Long, private val now: () -> TimeSource.Monotonic.ValueTimeMark = { TimeSource.Monotonic.markNow() }) {
    private var lifted: TimeSource.Monotonic.ValueTimeMark? = null
    private var liftedSide = 0
    private var later: Job? = null
    private var streakSide = 0
    private var streakAt: TimeSource.Monotonic.ValueTimeMark? = null
    private var steps = 0
    private var movedAt: TimeSource.Monotonic.ValueTimeMark? = null

    /** A finger pressed: whether it is the second of a double tap that moves, so the controls go now, not as it lifts. */
    fun pressed(): Boolean {
        val second = liftedSide != 0 && lifted?.let { (now() - it).inWholeMilliseconds < twiceMs } == true
        // Put away already: the first tap's own hiding, coming later, would bring them back.
        if (second) { later?.cancel(); later = null }
        return second
    }

    /**
     * A tap lifted at [x] of [width]. [seeks]: a double tap moves (on the left back, on the right ahead); [middle]: in the middle third it plays and pauses.
     * [shown]: the controls are up now; [show] shows or hides them; [twice] is a double tap's: side -1 back, 1 ahead, 0 the middle, with how many steps this run of taps has made.
     */
    fun tapped(x: Float, width: Int, seeks: Boolean, middle: Boolean, locked: Boolean, shown: Boolean, show: () -> Unit, twice: (side: Int, steps: Int) -> Unit) {
        val at = now()
        val side = if (middle && x > width / 3f && x < width * 2 / 3f) 0 else if (x < width / 2f) -1 else 1
        val acts = !locked && (if (side == 0) middle else seeks)
        if (!acts) { later?.cancel(); later = null; lifted = null; show(); return }
        // Tapping on after a double tap: one step more each tap.
        if (side != 0 && side == streakSide && streakAt?.let { (at - it).inWholeMilliseconds < twiceMs + 400 } == true) {
            later?.cancel(); later = null; lifted = null; streakAt = at; movedAt = at; steps++; twice(side, steps); return
        }
        val second = lifted?.let { (at - it).inWholeMilliseconds < twiceMs } == true
        later?.cancel(); later = null
        if (second) {
            lifted = null
            if (side == 0) { streakAt = null; movedAt = null; twice(0, 1); return }
            // Double tapped again on the same side while how far it moved still shows (SeekGlance's 1.1 s): counted on from there, as YouTube does.
            val goesOn = side == streakSide && movedAt?.let { (at - it).inWholeMilliseconds < twiceMs + 1100 } == true
            steps = if (goesOn) steps + 1 else 1
            streakSide = side; streakAt = at; movedAt = at
            twice(side, steps); return
        }
        lifted = at; liftedSide = side; streakAt = null
        if (!shown) show() else later = scope.launch { delay(twiceMs); later = null; lifted = null; show() }
    }
}

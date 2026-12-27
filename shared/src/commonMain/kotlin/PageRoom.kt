package com.streamlah

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/**
 * The few hidden pages open at once for all extensions together. The newest asking goes first: what a person asked for last (Play,
 * after a search) is what they wait on, and in a search the newest has most of its time left (a source's 25 s run out while it stands
 * in line). On the owner's projector, of one page, a search's checks went on for 48 s after a film was opened from it.
 * How long each stood in line is told: to [timed] of every one, to [say] (the app's log, short and shared by people) only of those
 * that waited [LONG_MS]; neither is told which site.
 */
internal class PageRoom(pages: Int, private val now: () -> Long, private val timed: (String) -> Unit = {}, private val say: (String) -> Unit = {}) {
    /** One's place in line; kept by whoever may want it sooner ([first]) or no more ([Turn.inLine]). */
    class Turn { internal val come = CompletableDeferred<Unit>(); val inLine get() = !come.isCompleted }
    private class Line(val free: Int, val turns: List<Turn>, val open: Int)
    private val line = MutableStateFlow(Line(pages, emptyList(), 0))

    suspend fun <T> page(what: String, turn: Turn = Turn(), work: suspend () -> T): T {
        val from = now(); var began = -1L
        val was = line.getAndUpdate { if (it.free > 0) Line(it.free - 1, it.turns, it.open + 1) else Line(0, it.turns + turn, it.open) }
        val before = was.turns.size + was.open
        if (was.free > 0) turn.come.complete(Unit)
        try {
            try { turn.come.await() } catch (e: Throwable) {
                // Out of the line; one whose turn came just then hands it on.
                if (turn !in line.getAndUpdate { Line(it.free, it.turns - turn, it.open) }.turns) leave()
                throw e
            }
            began = now()
            try { return work() } finally { leave() }
        } finally {
            val end = now(); val waited = (if (began < 0) end else began) - from
            val text = "hidden page ($what): waited ${tenths(waited)} s, $before there before, " + if (began < 0) "given up in line" else "open ${tenths(end - began)} s"
            timed(text)
            if (waited >= LONG_MS) say(text)
        }
    }

    /** [turn] goes next: asked for again, by someone who waits on it now. */
    fun first(turn: Turn) {
        line.update { if (turn in it.turns) Line(it.free, it.turns - turn + turn, it.open) else it }
        timed("hidden page: asked for again, " + if (turn.inLine) "next in line" else "open already")
    }

    private fun leave() { line.getAndUpdate { if (it.turns.isEmpty()) Line(it.free + 1, it.turns, it.open - 1) else Line(it.free, it.turns.dropLast(1), it.open) }.turns.lastOrNull()?.come?.complete(Unit) }
    private fun tenths(ms: Long) = "${ms / 1000}.${ms % 1000 / 100}"
    companion object { const val LONG_MS = 2_000L }
}

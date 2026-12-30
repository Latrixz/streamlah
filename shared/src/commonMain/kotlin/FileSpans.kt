package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Bytes of a file still to come: [from] until [to]. */
internal data class Stretch(val from: Long, val to: Long) { val left get() = to - from }
/** A server that sends the file from its start whatever part is asked for. */
internal class NoRanges : Exception("no ranges")

/**
 * One file fetched over several connections, as browsers' download managers do: what is still to come of its [total] bytes, and
 * who fetches what. Connection 0 is the one a download always had; the others help it. It is asked for whole and goes on past its
 * own stretch wherever nobody has the next, so where a site refuses the others (or knows no parts of a file) it is simply the
 * one connection, nothing begun again. Stretches are given out in order: the file has no far gaps, which some disks fill with zeros.
 */
internal class FileSpans private constructor(val total: Long, private val piece: Long, first: State) {
    private data class State(val next: Long, val open: Map<Int, Stretch>, val holes: List<Stretch>, val proven: Boolean = false)
    private val state = MutableStateFlow(first)
    /** How many help connection 0 now. */
    val helpers = MutableStateFlow(0)

    constructor(have: Long, total: Long, piece: Long) : this(total, piece, State(have, emptyMap(), emptyList()))

    private fun missing(s: State) = total - s.next + s.open.values.sumOf { it.left } + s.holes.sumOf { it.left }
    val got get() = total - missing(state.value)
    val done get() = missing(state.value) == 0L
    /** A part of the file came when one was asked for: this server can. */
    fun proven() = state.update { it.copy(proven = true) }
    /** What [id] still has to fetch. */
    fun of(id: Int): Stretch? = state.value.open[id]

    /** The next stretch for [id]; where none is left, half of the longest still coming. Null: nothing to do now. */
    fun take(id: Int): Stretch? {
        while (true) {
            val s = state.value
            val hole = s.holes.minByOrNull { it.from }
            val new = when {
                hole != null -> s.copy(open = s.open + (id to hole), holes = s.holes - hole)
                s.next < total -> { val to = minOf(s.next + piece, total); s.copy(next = to, open = s.open + (id to Stretch(s.next, to))) }
                else -> {
                    val (who, long) = s.open.entries.maxByOrNull { it.value.left }?.takeIf { s.proven && it.key != id && it.value.left > minOf(piece, LEAST) } ?: return null
                    val mid = long.from + long.left / 2
                    s.copy(open = s.open + (who to Stretch(long.from, mid)) + (id to Stretch(mid, long.to)))
                }
            }
            if (state.compareAndSet(s, new)) return new.open[id]
        }
    }
    /** How many of the [n] bytes that came are [id]'s to write. [endless]: its answer goes on to the file's end, so it takes what follows where nobody fetches it. */
    fun reach(id: Int, n: Int, endless: Boolean): Int {
        while (true) {
            val s = state.value; val o = s.open[id] ?: return 0
            if (o.left >= n || !endless) return minOf(n.toLong(), o.left).toInt()
            val hole = s.holes.firstOrNull { it.from == o.to }
            // Asked for by another, but this server hasn't shown it can send a part: not left to it.
            val other = if (s.proven) null else s.open.entries.firstOrNull { it.key != id && it.value.from == o.to }
            val new = when {
                hole != null -> s.copy(open = s.open + (id to Stretch(o.from, hole.to)), holes = s.holes - hole)
                o.to == s.next && s.next < total -> { val to = minOf(s.next + piece, total); s.copy(next = to, open = s.open + (id to Stretch(o.from, to))) }
                other != null -> s.copy(open = s.open - other.key + (id to Stretch(o.from, other.value.to)))
                else -> return o.left.toInt()
            }
            state.compareAndSet(s, new)
        }
    }
    fun wrote(id: Int, n: Int) = state.update { s -> val o = s.open[id] ?: return@update s; s.copy(open = s.open + (id to Stretch(minOf(o.from + n, o.to), o.to))) }
    /** What [id] hasn't fetched of its stretch, for whoever is next. */
    fun give(id: Int) = state.update { s -> val o = s.open[id] ?: return@update s; s.copy(open = s.open - id, holes = if (o.left > 0) s.holes + o else s.holes) }

    /** Kept beside the file, so that it goes on from here: its size, and what is still to come. */
    fun kept(): String { val s = state.value; return (listOf(Stretch(s.next, total)) + s.open.values + s.holes).filter { it.left > 0 }.joinToString("\n", "$total\n") { "${it.from}-${it.to}" } }

    companion object {
        private const val LEAST = 16L shl 20
        /** How long a stretch is: long, as a server may take seconds to answer; not so long that much is out of order. */
        fun pieceFor(total: Long, parts: Int) = (total / 64).coerceIn(LEAST, maxOf(LEAST, minOf(128L shl 20, (512L shl 20) / parts)))
        fun read(text: String?, piece: (Long) -> Long): FileSpans? {
            val lines = text?.lines()?.filter { it.isNotEmpty() } ?: return null
            val total = lines.firstOrNull()?.toLongOrNull() ?: return null
            val holes = lines.drop(1).map { l -> Stretch(l.substringBefore('-').toLongOrNull() ?: return null, l.substringAfter('-').toLongOrNull() ?: return null) }
            return FileSpans(total, piece(total), State(total, emptyMap(), holes))
        }
    }
}

/** Another connection for [spans]' file. It leaves off where the site won't have it: told it is too fast, or refused a few times running (some refuse now and then, and give the next one). */
internal suspend fun help(spans: FileSpans, id: Int, wait: Long = 1000, fetch: suspend (Stretch) -> Unit) {
    var refused = 0
    spans.helpers.update { it + 1 }
    try {
        while (!spans.done) {
            val s = spans.take(id) ?: run { delay(wait / 4); null } ?: continue
            try { fetch(s); refused = 0 } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (e is NoRanges || tooFast(e)) return
                if ((spans.of(id)?.from ?: s.from) > s.from) refused = 0
                if (++refused >= 3) return
                spans.give(id); delay(wait shl refused - 1)
            } finally { spans.give(id) }
        }
    } finally { spans.helpers.update { it - 1 } }
}

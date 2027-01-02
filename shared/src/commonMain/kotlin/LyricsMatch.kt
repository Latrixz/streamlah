package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * When a song's words are sung, listened for in the song itself (not the microphone), as subtitles are timed by speech ([Timer]): all the
 * lines are moved together to where they best fall on the singing. Only when asked, and only where one place stands out: songs have music
 * all through, so most can't be told, and a wrong move would be worse than none.
 *
 * Measured on 79 songs of Jamendo with lines timed by hand (2027-01-01), with lines up to 12 s off and a little loose: of its answers at
 * [SURE], 107 of 108 were within 0.4 s and no other song's words were taken; it answered for about one song in four.
 */
object SungTimer {
    const val SURE = 4.5
    /** How far the lines are looked for either way. */
    const val MOST = 20_000L
    /** An hour of songs in one isn't listened through. */
    const val LONGEST = 15 * 60_000L
    /** A song that comes slower than this isn't waited for. */
    const val PATIENCE = 120_000L

    /** An LRC says where a line begins, not where it ends: till just before the next, 4 s at most. */
    internal fun saidOf(l: Lyrics): List<Said> {
        val t = l.lines.mapNotNull { (at, w) -> at?.let { it to w } }
        return t.mapIndexedNotNull { i, (at, w) -> if (w.none(Char::isLetterOrDigit)) null else Said(at, minOf((t.getOrNull(i + 1)?.first ?: (at + 4300)) - 300, at + 4000).coerceAtLeast(at + 600)) }
    }
    /** How much later than they say [l]'s lines are sung, to a tenth of a second; null where it can't be told. */
    fun time(heard: Heard, l: Lyrics): Long? {
        val end = heard.heardTo
        val t = Timer.time(heard, saidOf(l), 0, end, most = MOST, least = 0.0, speeds = listOf(1.0), nearMs = end / 2) ?: return null
        return if (t.sure < SURE || abs(t.delayMs) > MOST) null else (t.delayMs + if (t.delayMs < 0) -50 else 50) / 100 * 100
    }
}

/** One listening for where [s]'s words are sung: what it is at, and what it came to. */
@Stable internal class Matching(private val m: MusicStore, private val s: Song, private val scope: CoroutineScope) {
    enum class At { Idle, Listening, Moved, Right, Untold, Unheard }
    var at by mutableStateOf(At.Idle); private set
    /** How they were before it moved them, to go back to. */
    var was = 0L; private set
    private var job: Job? = null
    fun start(l: Lyrics) {
        if (job?.isActive == true) return
        at = At.Listening
        job = scope.launch {
            val heard = try { m.player.hearWhole(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (heard == null) { at = At.Unheard; return@launch }
            val to = withContext(Dispatchers.Default) { SungTimer.time(heard, l) }
            val own = m.saved.wordsFor(s); was = own?.shift ?: 0
            at = when { to == null -> At.Untold; abs(to - was) < 200 -> At.Right; else -> { m.setWords(s, own?.text, own?.from, to); At.Moved } }
        }
    }
    fun stop() { job?.cancel(); job = null; at = At.Idle }
    fun undo() { val own = m.saved.wordsFor(s); m.setWords(s, own?.text, own?.from, was); at = At.Idle }
    /** Moved by hand since: what it said is no longer so. */
    fun byHand() { if (at != At.Listening) at = At.Idle }
}

package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Stable class Found(val source: Source, val pager: Pager)

/** How often a TV's search shows what more sources answered ([Finder.calm]). */
const val CALM_MS = 700L

/**
 * A search that outlives its page: opening a title and coming back finds it where it was, still running. Every source has its
 * own time, so one that hangs costs the others nothing.
 */
@Stable
class Finder(private val scope: CoroutineScope, private val atOnce: Int, private val patienceMs: Long = 25_000, private val ask: suspend (Source, String) -> Pager?) {
    var query by mutableStateOf(""); private set
    var results by mutableStateOf<List<Found>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    var answered by mutableIntStateOf(0); private set
    var failed by mutableIntStateOf(0); private set
    val busy get() = answered < total
    private var job: Job? = null
    /**
     * A TV's: what sources answer is shown together, at most every [CALM_MS] (the first at once), each new row below those there.
     * A phone redraws its results for each source, a hundred times in a search, and puts a slower source's row in above the one
     * being read; on a TV every redraw is a whole screen's, and a row put in above moved what the remote was on, or took it away
     * as it went there (the owner's projector, 2026-12-24).
     */
    var calm = false
    /** Counts the times it was forgotten ([clear]): the search box's words go with it. */
    var cleared by mutableIntStateOf(0); private set

    /** Forgotten, and stopped where it runs: another profile, or a private space opened or locked, doesn't see what this one searched. */
    fun clear() { job?.cancel(); job = null; query = ""; results = emptyList(); total = 0; answered = 0; failed = 0; cleared++ }

    /** [other]: the same title in other letters, for sources that list it so. */
    fun run(text: String, asked: List<Source>, other: String? = null) {
        val q = text.trim(); val sources = asked.distinctBy { it.id }
        job?.cancel()
        query = q; results = emptyList(); answered = 0; failed = 0
        total = if (q.isEmpty()) 0 else sources.size
        if (q.isEmpty()) return
        val place = sources.withIndex().associate { it.value.id to it.index }
        job = scope.launch {
            val gate = Semaphore(atOnce); val search = this
            var waiting = emptyList<Found>(); var heard = 0; var lost = 0; var soon = false
            fun show() {
                if (waiting.isNotEmpty()) results = results.filter { r -> waiting.none { it.source.id == r.source.id } } + waiting
                waiting = emptyList(); failed += lost; answered += heard; heard = 0; lost = 0
            }
            fun heard(f: Found?, bad: Boolean) {
                if (f != null) waiting = waiting + f
                heard++; if (bad) lost++
                if (answered + heard >= total || results.isEmpty() && f != null) show()
                else if (!soon) { soon = true; search.launch { delay(CALM_MS); soon = false; show() } }
            }
            for (s in sources) launch {
                gate.withPermit {
                    if (calm) {
                        val f = try {
                            val o = other?.trim()?.takeIf { it.isNotEmpty() && !it.equals(q, true) }
                            val ways = if (o == null) listOf(q) else if (s.lang?.startsWith("en") == true) listOf(q, o) else listOf(o, q)
                            withTimeout(patienceMs) { ways.firstNotNullOfOrNull { ask(s, it) } }?.let { Found(s, it) }.also { currentCoroutineContext().ensureActive() }
                        } catch (_: TimeoutCancellationException) { heard(null, true); return@withPermit } catch (e: CancellationException) { throw e } catch (_: Throwable) { heard(null, true); return@withPermit }
                        heard(f, false); return@withPermit
                    }
                    try {
                        val o = other?.trim()?.takeIf { it.isNotEmpty() && !it.equals(q, true) }
                        val ways = if (o == null) listOf(q) else if (s.lang?.startsWith("en") == true) listOf(q, o) else listOf(o, q)
                        val pager = withTimeout(patienceMs) { ways.firstNotNullOfOrNull { ask(s, it) } }
                        // In the sources' own order, so rows don't jump about as slower ones come in above. Not once another search
                        // took its place: an extension that answers though it was stopped put its row in the next search's beside
                        // the row that search got of it, and two rows of one id closed a TV (Key "MoviesDrive/MoviesDrive" was already used).
                        currentCoroutineContext().ensureActive()
                        if (pager != null) results = (results.filter { it.source.id != s.id } + Found(s, pager)).sortedBy { place[it.source.id] }
                    } catch (_: TimeoutCancellationException) { failed++ } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed++ }
                    answered++
                }
            }
        }
    }
}

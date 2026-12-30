package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** What the person chose of reports of wrong films (Settings, Player, Streams): others' are used, theirs sent once they say yes ([asked]: they were asked). */
@Serializable @Immutable data class ReportChoice(val use: Boolean = true, val send: Boolean = false, val asked: Boolean = false)

/**
 * "This source has another film under that name", told by those who chose to and used by all (`sync/wrong.js`). A report is a scrambled code
 * of the title and the source's page together, and the shelf (one of 256) the title is on; asked for by the shelf, so the server never
 * hears which title is open. Nothing is sent from a private space, nor of what is the person's own (a server, an add-on, a website they added).
 */
@Stable
class WrongReports(private val store: Store, private val platform: Platform, private val scope: CoroutineScope, private val server: String = SYNC_SERVER) {
    /** The codes enough people reported, by shelf, and when they were asked for. */
    private val shelves = mutableStateMapOf<String, Pair<Long, Set<String>>>()
    private val asking = HashSet<String>()

    /** Whether [t] can be told of: a title others have too, at a source others have too. */
    fun takes(film: Title, t: Title): Boolean = film.explored && !film.read && store.source(t.source)?.let { it.server == null && it.addon == null } == true
    /** Enough others said [t] isn't [film]. */
    fun wrong(film: Title, t: Title): Boolean {
        if (!store.prefs.orders.reports.use || !film.explored) return false
        val codes = shelves[shelfOf(film)]?.second ?: return false
        return codes.isNotEmpty() && codeOf(film, t) in codes
    }
    /** Others' reports of [film]'s shelf are asked for, at most every few hours; without them all goes on as it would. */
    suspend fun look(film: Title) {
        if (!store.prefs.orders.reports.use || store.space != null || !film.explored || film.read) return
        val shelf = shelfOf(film)
        if (shelves[shelf]?.let { platform.now() - it.first < KEEP_MS } == true || !asking.add(shelf)) return
        try {
            val a = withTimeoutOrNull(8_000) { platform.send("$server/v1/wrong?shelf=$shelf", mapOf("x-app" to "streamlah"), null, "GET") } ?: return
            if (a.ok) shelves[shelf] = platform.now() to read(a.text)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { } finally { asking -= shelf }
    }
    /** What the person said of [t] ([PlaceMark]; null taken back) is told, where they chose to. */
    fun send(film: Title, t: Title, say: Int?) {
        if (!store.prefs.orders.reports.send || store.space != null || !takes(film, t)) return
        val shelf = shelfOf(film); val code = codeOf(film, t)
        scope.launch { try {
            platform.send("$server/v1/wrong", mapOf("x-app" to "streamlah", "content-type" to "application/json"), buildJsonObject { put("shelf", shelf); put("code", code); put("device", device()); put("say", when (say) { PlaceMark.WRONG -> 1; PlaceMark.RIGHT -> -1; else -> 0 }) }.toString(), "POST")
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { } }
    }
    /** All that this device told is taken back; false where the server couldn't be asked. */
    suspend fun takeBack(): Boolean {
        val id = platform.read(FILE)?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        val ok = try { withTimeoutOrNull(15_000) { platform.send("$server/v1/wrong/back", mapOf("x-app" to "streamlah", "content-type" to "application/json"), buildJsonObject { put("device", id) }.toString(), "POST").ok } == true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
        if (ok) platform.write(FILE, "")
        return ok
    }
    /** This device's own code: made for this alone, tied to nothing else. */
    private suspend fun device(): String = platform.read(FILE)?.trim()?.takeIf { it.length == 32 } ?: randomBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.also { platform.write(FILE, it) }

    companion object {
        private const val FILE = "reports-id.txt"
        private const val KEEP_MS = 6 * 3_600_000L
        internal fun shelfOf(film: Title) = sha256("streamlah-wrong-shelf|" + filmKey(film)).take(2)
        internal fun codeOf(film: Title, t: Title) = sha256("streamlah-wrong|" + filmKey(film) + "|" + t.key).take(32)
        internal fun read(text: String): Set<String> = runCatching { Json.parseToJsonElement(text).jsonObject["codes"]!!.jsonArray.mapTo(HashSet()) { it.jsonPrimitive.content } }.getOrDefault(emptySet())
    }
}

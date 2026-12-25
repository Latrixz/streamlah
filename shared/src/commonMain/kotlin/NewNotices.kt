package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Notifications of what is new (Cruezxsp on Discord: "subscribe to a title and get a notification when a chapter or episode
 * comes out"). Nothing is subscribed to by hand: what is saved (My list, the collections, the trackers' lists) and what is being
 * watched is what is followed. Three ways find what is new, each as it was already, and each tells here:
 *  - the library's update, a manga's or a novel's new chapters ([Store.updateLibrary]);
 *  - Keep watching's caught-up shows, asked of their source ([Store.checkNew]);
 *  - the dates of the person's shows, AniList's and TMDB's ([Store.refreshAiring]), for a show saved and not started.
 * Where the device lets the app run closed (Android's job, an iPhone's background refresh: [Platform.checksClosed]) they run
 * there too ([Store.lookForNew]); elsewhere they say so while it is open. What was said is kept on the device (notified.json):
 * an episode is said once, and a show once in [AGAIN_MS] whichever way found it (the source's numbering and TMDB's differ).
 * Never inside a private space: its titles' names stay off the lock screen.
 */

/** One thing to say: [title] has [text] new ([key] says it once), a tap opening its page. */
data class NewNote(val key: String, val title: Title, val text: String, val video: Boolean)

/** A notification's text: a show's new episode (E7, S2 E4, or its name). */
fun episodeNote(season: Int?, number: Int?, name: String?): String =
    (place(season?.takeIf { it > 1 }, number) ?: name?.takeIf { it.isNotBlank() })?.let { tr("New episode: {1}", it) } ?: tr("New episode")

/** A notification's text: a title's new chapters, the one's name where there is one. */
fun chaptersNote(chapters: List<Episode>): String = when {
    chapters.size > 1 -> tr("New chapters: {1}", chapters.size)
    else -> chapters.firstOrNull()?.let { c -> c.name?.takeIf { it.isNotBlank() } ?: c.number?.let { "$it" } }?.let { tr("New chapter: {1}", it) } ?: tr("New chapter")
}

@Serializable private class Notified(
    /** When this device first looked: dates from before it aren't new. */
    val began: Long = 0,
    /** What was said ([NewNote.key]), the last few hundred. */
    val keys: List<String> = emptyList(),
    /** When each show was last said (its title's key). */
    val shows: Map<String, Long> = emptyMap(),
)

/**
 * Of [notes], those to say: none said before ([said]), a show once in [AGAIN_MS] of [lastShow] (and once among them), one note a
 * title. Pure, for the tests.
 */
fun toSay(notes: List<NewNote>, said: Set<String>, lastShow: Map<String, Long>, now: Long): List<NewNote> {
    val seen = HashSet<String>()
    return notes.filter { n ->
        n.key !in said && seen.add(n.title.key) && (!n.video || now - (lastShow[n.title.key] ?: Long.MIN_VALUE / 2) >= AGAIN_MS)
    }
}

/** A show said once in this long, whichever way found its episode. */
const val AGAIN_MS = 20 * 3_600_000L
/** How often what is new is looked for while the app is closed. */
const val CLOSED_EVERY_HOURS = 6
/** This device has asked the system to let notifications show (Store.notifySetUp). */
const val ASKED_NOTIFY = "asked-notify"
/** More at once than this are one notification, their names in it. */
const val NOTES_APART = 4

class Notifier(private val store: Store) {
    private val lock = Mutex()
    private var kept: Notified? = null
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun read(): Notified = kept ?: run {
        val text = withContext(Dispatchers.Default) { store.platform.read(FILE) }
        (text?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString(Notified.serializer(), it) }.getOrNull() } ?: Notified(store.platform.now()).also { keep(it) })
            .also { kept = it }
    }
    private suspend fun keep(n: Notified) {
        kept = n
        val text = json.encodeToString(Notified.serializer(), n)
        withContext(Dispatchers.Default) { runCatching { store.platform.write(FILE, text) } }
    }

    /** When this device first looked for what is new (dates before it are known). */
    suspend fun began(): Long = lock.withLock { read().began }

    /** [notes] said, those not said before; nothing where the person turned it off or is in a private space. */
    suspend fun tell(notes: List<NewNote>) {
        if (notes.isEmpty() || !store.prefs.notifyNew || store.adult) return
        lock.withLock {
            val k = read(); val now = store.platform.now()
            val say = toSay(notes, k.keys.toHashSet(), k.shows, now)
            if (say.isEmpty()) return
            try {
                if (say.size <= NOTES_APART) for (n in say) store.platform.notify(idOf(n.title.key), n.title.name, n.text, n.title.key)
                else store.platform.notify(SUMMARY, tr("New episodes and chapters"), say.joinToString(", ") { it.title.name }, null)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            keep(Notified(k.began, (k.keys + notes.map { it.key }).distinct().takeLast(KEPT),
                (k.shows + say.filter { it.video }.associate { it.title.key to now }).filterValues { now - it < 30 * DAY_MS }))
        }
    }

    /** What is said of [notes] is taken as said without saying it (found while notifications were off: not said later). */
    suspend fun known(notes: List<NewNote>) {
        if (notes.isEmpty()) return
        lock.withLock { val k = read(); keep(Notified(k.began, (k.keys + notes.map { it.key }).distinct().takeLast(KEPT), k.shows)) }
    }

    private fun idOf(key: String) = 1000 + (key.hashCode() and 0x7fffff)

    private companion object {
        const val FILE = "notified.json"
        const val SUMMARY = 999
        const val KEPT = 600
    }
}

/** Notes of the library update's new chapters ([found]: a title and its chapters new). */
fun chapterNotes(found: List<Pair<Title, List<Episode>>>): List<NewNote> =
    found.filter { it.second.isNotEmpty() }.map { (t, eps) -> NewNote("${t.key}|c|${eps.first().id}", t, chaptersNote(eps), false) }

/** A caught-up show [was] whose source has a next episode now ([now]): its note; none where it hadn't. */
fun episodeNoteOf(was: Progress, now: Progress?): NewNote? =
    if (now == null || !now.newEpisode || was.newEpisode && was.data == now.data) null
    else NewNote("${now.title.key}|e|${now.season ?: 1}|${now.number ?: now.data}", now.title,
        // A manga or a novel in Keep reading has a chapter new, not an episode (Discord: "New episode: E140" of a manhua).
        if (now.title.read) chapterNote(now.number, now.episode) else episodeNote(now.season, now.number, now.episode), true)

/** A notification's text: a manga's or a novel's next chapter (its number, else its name). */
fun chapterNote(number: Int?, name: String?): String =
    (number?.let { "$it" } ?: name?.takeIf { it.isNotBlank() })?.let { tr("New chapter: {1}", it) } ?: tr("New chapter")

/** The person's shows' episodes out since [began] and in the last two days, as their dates say: a note each. */
fun airedNotes(theirs: List<Theirs>, airing: Map<String, AiringOf>, now: Long, began: Long): List<NewNote> =
    justOut(theirs, airing, now).filter { it.aired.at > began && now - it.aired.at < 2 * DAY_MS }
        .map { NewNote(it.key, it.title, episodeNote(it.aired.season, it.aired.episode, null), true) }

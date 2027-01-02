package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/*
 * What was listened to in another app, brought into Statistics: Musicolet's "Most played" list (a CSV file, how often but not when) and
 * a ListenBrainz profile's listens (each with its time, asked by its name; a long history as the file ListenBrainz exports, with its token). They count for Statistics alone: frames and the time
 * listened on the profile are for what was heard here, and never read them.
 */

/** Musicolet's list as a box; null where the file isn't one. Its columns are found by their names, in whatever order. */
fun musicolet(text: String): PlayBox? {
    val rows = csvRows(text.removePrefix("\uFEFF")); val head = rows.firstOrNull()?.map { it.trim().uppercase() } ?: return null
    val title = head.indexOf("TITLE"); val plays = head.indexOf("PLAY_COUNT"); if (title < 0 || plays < 0) return null
    val artist = head.indexOf("ARTIST"); val album = head.indexOf("ALBUM"); val ms = head.indexOf("DURATION_MS"); val file = head.indexOf("FILE_PATH")
    fun List<String>.at(i: Int) = getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" && it != "<Unknown>" }
    val by = LinkedHashMap<PlaySong, Int>()
    for (r in rows.drop(1)) { val n = r.at(plays)?.toIntOrNull()?.takeIf { it > 0 } ?: continue
        val name = r.at(title) ?: r.at(file)?.let { SongSort.named(it).first } ?: continue
        val s = PlaySong(name, r.at(artist), r.at(album), r.at(ms)?.toLongOrNull()?.coerceAtLeast(0) ?: 0); by[s] = (by[s] ?: 0) + n }
    return PlayBox(undated = by.map { (s, n) -> Undated(s, n) })
}

/** A page of ListenBrainz's listens, the newest first; null where the answer isn't one (a page to be looked at in a browser). */
fun listensOf(text: String): List<Play>? = runCatching {
    Json.parseToJsonElement(text).jsonObject["payload"]!!.jsonObject["listens"]!!.jsonArray.mapNotNull { (it as? JsonObject)?.let(::listenOf) }
}.getOrNull()
/** The listens of a month in ListenBrainz's own export, one a line; a line that isn't one is passed over. */
fun listensIn(lines: String): List<Play> = lines.lineSequence().filter { it.isNotBlank() }.mapNotNull { l -> runCatching { listenOf(Json.parseToJsonElement(l).jsonObject) }.getOrNull() }.toList()
private fun listenOf(o: JsonObject): Play? {
    val at = (o["listened_at"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return null; val t = o["track_metadata"] as? JsonObject ?: return null
    fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    val more = t["additional_info"] as? JsonObject; val map = t["mbid_mapping"] as? JsonObject
    val ms = more?.s("duration_ms")?.toDoubleOrNull()?.toLong() ?: more?.s("duration")?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 0
    val art = map?.let { m -> val id = m.s("caa_id"); val of = m.s("caa_release_mbid"); if (id != null && of != null) "https://coverartarchive.org/release/$of/$id-250.jpg" else null }
    return Play(at, PlaySong(t.s("track_name") ?: return null, t.s("artist_name"), t.s("release_name"), ms.coerceIn(0, 36_000_000), p = art), 0)
}

/** What is being brought in, and how that went. */
class PlaysImport(private val store: Store, /** Somewhere else, and how long an export is waited for, in tests. */ private val api: String = LISTENBRAINZ_API, private val pace: Double = 1.0) {
    private val platform = store.platform
    /** How many of how many; null where nothing is being brought in. */
    var going by mutableStateOf<Pair<Int, Int>?>(null); private set
    /** What came of the last one, as it is said; whether it went wrong. */
    var said by mutableStateOf<String?>(null); private set
    var wrong by mutableStateOf(false); private set
    /** The profile's history is longer than is asked for page by page: its token is asked for too. */
    var wantsToken by mutableStateOf(false); private set
    /** ListenBrainz is making the file of a long history. */
    var waiting by mutableStateOf(false); private set
    private var job: Job? = null
    private fun say(x: String?, bad: Boolean = false) { said = x; wrong = bad }
    fun forget() { if (going == null) { say(null); wantsToken = false } }
    fun stop() { job?.cancel(); job = null; going = null; waiting = false }

    fun file(text: String) { if (going != null) return; val who = store.profile.id; say(null); going = 0 to 0
        job = store.scope.launch { try {
            val b = withContext(Dispatchers.Default) { musicolet(text) }
            if (b == null) say(tr("This isn't a Most played list. In Musicolet, export Most played as a CSV file"), true)
            else if (b.undated.isEmpty()) say(tr("There are no plays in this file"), true)
            else { store.plays.bring(who, MUSICOLET_BOX, mapOf(MUSICOLET_BOX to b)); added(b.undated.size, b.undated.sumOf { it.plays }) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { say(tr("This file couldn't be read"), true) } finally { going = null } } }
    private fun added(songs: Int, plays: Int) = say(tr("Added {1} songs, played {2} times", grouped(songs), grouped(plays)))

    /**
     * A profile's listens. Up to [BY_NAME] of them are asked for by its name, page by page; ListenBrainz asks that a longer history be
     * taken as one file, which it makes for the profile's own [token] (used for this, never kept).
     */
    fun listenBrainz(name: String, token: String = "") {
        // Their page's address says the name as well.
        val user = name.trim().trimEnd('/').substringAfterLast('/').removePrefix("@"); val key = token.trim(); if (user.isEmpty() && key.isEmpty() || going != null) return
        val who = store.profile.id; say(null); going = 0 to 0
        job = store.scope.launch { try {
            val all = if (key.isNotEmpty()) exported(key) else byName(user)
            if (all.isEmpty()) throw Said(tr("{1} has no listens on ListenBrainz", user))
            // By month as UTC has it: the same boxes wherever it is brought in.
            val boxes = withContext(Dispatchers.Default) { all.distinctBy { it.at to it.song.same }.groupBy { p -> val (y, m, _) = civil((p.at / 86_400).toInt()); "$LB_BOX$y-${"$m".padStart(2, '0')}" }.mapValues { PlayBox(it.value.sortedBy { p -> p.at }) } }
            store.plays.bring(who, LB_BOX, boxes); wantsToken = false
            added(withContext(Dispatchers.Default) { boxes.values.flatMap { it.plays }.distinctBy { it.song.same }.size }, boxes.values.sumOf { it.plays.size })
        } catch (e: CancellationException) { throw e } catch (e: Said) { say(e.words, true) } catch (_: Throwable) { say(silent(), true) } finally { going = null; waiting = false } } }
    private fun silent() = tr("ListenBrainz didn't answer. Try again in a while")
    private suspend fun byName(user: String): List<Play> {
        val at = "$api/1/user/${encodePart(user)}"
        val count = ask("$at/listen-count")?.let { runCatching { Json.parseToJsonElement(it).jsonObject["payload"]!!.jsonObject["count"]!!.jsonPrimitive.int }.getOrNull() } ?: throw Said(silent())
        if (count > BY_NAME) { wantsToken = true; throw Said(tr("{1} listens are more than ListenBrainz gives by name alone. Add the profile's token too", grouped(count))) }
        if (count == 0) return emptyList()
        going = 0 to count
        val all = ArrayList<Play>(); var before: Long? = null
        // More pages than it said it has: enough.
        for (n in 0..BY_NAME / 1000 + 1) {
            if (n > 0) delay((1_000 * pace).toLong())
            val page = ask("$at/listens?count=1000" + (before?.let { "&max_ts=$it" } ?: ""))?.let { withContext(Dispatchers.Default) { listensOf(it) } } ?: throw Said(silent())
            if (page.isEmpty()) break
            all += page; going = minOf(all.size, count) to count
            val oldest = page.minOf { it.at }; if (before != null && oldest >= before) break; before = oldest
        }
        return all
    }
    /** The whole history as the file ListenBrainz makes: one made a day ago at most is taken as it is, one being made is waited for, else one is asked for. */
    private suspend fun exported(token: String): List<Play> {
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        fun whole(o: JsonObject) = o.s("start_time") == null && o.s("end_time") == null && (o.s("type") ?: EXPORT_ALL) == EXPORT_ALL
        suspend fun made() = runCatching { Json.parseToJsonElement(ask("$api/1/export/list", token) ?: throw Said(silent())).jsonArray.mapNotNull { it as? JsonObject } }.getOrElse { if (it is CancellationException || it is Said) throw it; throw Said(silent()) }.filter(::whole)
        fun busy(o: JsonObject) = o.s("status") == "waiting" || o.s("status") == "in_progress"
        val today = (platform.now() / DAY_MS).toInt(); val days = (today - 1..today + 1).map { val (y, m, d) = civil(it); "$y-${"$m".padStart(2, '0')}-${"$d".padStart(2, '0')}" }
        val before = made()
        var one = before.firstOrNull { it.s("status") == "completed" && it.s("created")?.take(10) in days } ?: before.firstOrNull(::busy)
            ?: ask("$api/1/export/", token, "{}")?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: made().firstOrNull(::busy) ?: throw Said(silent())
        val id = one.s("export_id") ?: throw Said(silent()); var wait = 30.0
        while (one.s("status") != "completed") {
            if (!busy(one)) throw Said(tr("ListenBrainz couldn't put the history together. Try again in a while"))
            waiting = true; delay(((wait + kotlin.random.Random.nextDouble(5.0)) * 1000 * pace).toLong()); wait = minOf(wait + 15, 120.0)
            one = ask("$api/1/export/$id", token)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: throw Said(silent())
        }
        waiting = false
        val zip = platform.send("$api/1/export/$id/download", agent + ("Authorization" to "Token $token"), null, "GET").takeIf { it.ok }?.bytes ?: throw Said(silent())
        // A month of every year at a time: a long history is never in memory whole, and its files are found by their names alone (an iPhone says no folders).
        val all = ArrayList<Play>()
        for (m in 1..12) { val names = setOf("$m.jsonl", "${"$m".padStart(2, '0')}.jsonl")
            platform.unzip(zip, 64 shl 20) { it.substringAfterLast('/') in names }.forEach { (_, b) -> all += withContext(Dispatchers.Default) { listensIn(b.decodeToString()) } }; going = m to 12 }
        return all
    }
    private val agent = mapOf("User-Agent" to "StreamLah/$APP_VERSION ( https://github.com/Latrixz/streamlah )", "Accept" to "application/json")
    private class Said(val words: String) : Exception()
    /** Waits where it says so; a page for a browser in its place is asked for again a few times. */
    private suspend fun ask(url: String, token: String? = null, body: String? = null): String? { val said = if (token == null) agent else agent + ("Authorization" to "Token $token")
        for (n in 0 until 6) {
            val a = try { platform.send(url, said, body, if (body != null) "POST" else "GET") } catch (e: CancellationException) { throw e } catch (_: Throwable) { delay((1_000L * (n + 1) * pace).toLong()); continue }
            if (token != null && (a.code == 401 || a.code == 403)) throw Said(tr("ListenBrainz doesn't know this token"))
            if (a.code == 404) throw Said(if (token == null) tr("ListenBrainz has nobody by that name") else silent())
            // One is being made already.
            if (a.code == 400) return null
            if (a.ok) { val x = a.text; if (x.trimStart().let { it.startsWith("{") || it.startsWith("[") }) return x }
            delay(((if (a.code == 429) ((a.wait?.toLongOrNull() ?: 10) * 1000).coerceIn(1_000, 30_000) else 1_500L * (n + 1)) * pace).toLong())
        }
        return null }
    companion object { /** What ListenBrainz asks to be paged through at most; a longer history is exported. */ const val BY_NAME = 10_000; private const val EXPORT_ALL = "export_all_user_data" }
}
const val LISTENBRAINZ_API = "https://api.listenbrainz.org"

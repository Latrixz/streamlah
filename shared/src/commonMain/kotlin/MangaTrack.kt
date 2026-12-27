package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/*
 * Saved manga put on AniList by themselves (Shadow Monarch, Discord: a library brought from Mihon was on no list there until each
 * title was read again). Off until it is turned on, in Settings, Trackers. Each is found by its exact name, as what is read is; one
 * on a list there already is left as it is, whatever is read of it here.
 */

/** What came of the saved manga so far, for the account [who] (its number there), by their plain names. */
@Serializable data class MangaTracked(val who: Int? = null,
    /** Put there by the app, or found there: never put again, so one the person takes off there stays off. */ val added: Set<String> = emptySet(), val there: Set<String> = emptySet(),
    /** Not found, and when: looked for again after [AGAIN], as AniList gets new titles. */ val missing: Map<String, Long> = emptyMap(),
    /** For adults, as AniList says: left out. */ val adult: Set<String> = emptySet()) {
    fun settled(name: String, now: Long) = name in added || name in there || name in adult || missing[name]?.let { now - it < AGAIN } == true
    companion object { const val AGAIN = 30 * 86_400_000L }
}

/** Where a manga goes on AniList with [read] chapters read, of [total] where it is known: its list, and the chapter. */
internal fun mangaPlace(read: Int, total: Int?): Pair<String, Int> = when {
    read <= 0 -> "PLANNING" to 0
    total != null && read == total -> "COMPLETED" to total
    // Numbered on past the end there (another edition's chapters): reading it, up to the last it knows.
    total != null && read > total -> "CURRENT" to total
    else -> "CURRENT" to read
}
/** The last chapter read to its end, by its number, of a title's marks ([Episode.id]: "1:44"); 0 where none was. */
internal fun lastRead(marks: Map<String, Float>): Int = marks.entries.maxOfOrNull { (id, at) -> if (at == 1f && ':' in id) id.substringAfterLast(':').toIntOrNull() ?: 0 else 0 } ?: 0

/** Asks AniList for one title at a time, slowly: it takes 30 questions a minute, and the rest of the app asks it too. */
class MangaTrack(private val trackers: Trackers, private val platform: Platform, private val scope: CoroutineScope, private val profile: () -> String, /** Between two questions; short in tests. */ internal var pause: Long = 2_500) {
    var kept by mutableStateOf(MangaTracked()); private set
    /** How many are still to look for; 0 when it rests. */
    var left by mutableStateOf(0); private set
    private var of: String? = null; private var job: Job? = null; private var looked: List<Any?>? = null; private var restUntil = 0L
    /** Asked for and not answered well since the app opened: not again until it opens next, so that one doesn't hold up the rest. */
    private val failed = HashSet<String>()
    private fun file(who: String) = "manga-tracked-$who.json"
    private val lax = Json { ignoreUnknownKeys = true }

    private fun can(who: String) = profile() == who && Tracker.AniList in trackers.shown
    /**
     * Looks whether there is something to do, and does it beside everything else. [seen] is what it goes by: where none of it
     * changed since, nothing is looked through. [titles] are the saved manga, asked away from the screen; [read] says the last
     * chapter read of one, or null once it is no longer to be put there (the switch off, the title gone).
     */
    fun turn(on: Boolean, seen: List<Any?>, titles: suspend () -> List<Title>, read: (Title) -> Int?) {
        val who = profile()
        if (of != null && of != who) { job?.cancel(); of = null; looked = null; left = 0 }
        if (!on || !can(who)) { looked = null; left = 0; return }
        if (job?.isActive == true || platform.now() < restUntil) return
        val now = seen + (trackers.lists.all[Tracker.AniList] as Any?)
        if (looked.let { l -> l != null && l.size == now.size && l.indices.all { l[it] === now[it] } }) return
        job = scope.launch { try { if (go(who, titles, read)) looked = now else restUntil = platform.now() + 120_000 } finally { if (profile() == who) left = 0 } }
    }
    suspend fun load() {
        val who = profile(); if (of == who) return
        val got = withContext(Dispatchers.Default) { platform.read(file(who))?.let { runCatching { lax.decodeFromString<MangaTracked>(it) }.getOrNull() } } ?: MangaTracked()
        if (profile() == who) { kept = got; of = who; failed.clear() }
    }
    private suspend fun keep(k: MangaTracked, who: String) { kept = k; withContext(Dispatchers.Default) { platform.write(file(who), lax.encodeToString(k)) } }
    suspend fun forgetProfile(id: String) = platform.write(file(id), "")

    private suspend fun ask(query: String, variables: JsonObject): JsonObject? {
        repeat(3) {
            delay(pause)
            val a = trackers.ask(Tracker.AniList, "https://graphql.anilist.co", buildJsonObject { put("query", query); put("variables", variables) }.toString(), "Content-Type" to "application/json", "Accept" to "application/json") ?: return null
            // Asked too much: as long as it says.
            if (a.code == 429) { delay(((a.wait?.trim()?.toLongOrNull() ?: 60L).coerceIn(1, 300)) * 1000); return@repeat }
            val o = runCatching { lax.parseToJsonElement(a.text) as? JsonObject }.getOrNull()
            // It may answer well and say in the text that it didn't.
            return if (a.ok && (o?.get("errors") as? JsonArray).isNullOrEmpty()) o?.get("data") as? JsonObject else null
        }
        return null
    }
    /** Whether all was looked through; false where it was stopped, or AniList no longer answers. */
    private suspend fun go(who: String, titles: suspend () -> List<Title>, read: (Title) -> Int?): Boolean {
        load()
        val all = titles()
        if (all.isEmpty()) return true
        val lists = trackers.lists.all[Tracker.AniList].orEmpty()
        val named = withContext(Dispatchers.Default) { all.groupBy { plainName(it.name) }.filterKeys { it.isNotEmpty() } }
        // Those on a list there by any of their names: known without asking.
        val on = withContext(Dispatchers.Default) { lists.filter { it.manga }.flatMapTo(HashSet()) { x -> (x.names + x.title.name).map(::plainName) } }
        var wrong = 0; var put = false
        suspend fun whose(): Boolean {
            val me = ((ask("query{Viewer{id}}", JsonObject(emptyMap()))?.get("Viewer") as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull ?: return false
            if (!can(who)) return false
            // Another account than before: nothing of the last one's holds.
            if (kept.who != me) keep(if (kept.who == null) kept.copy(who = me) else MangaTracked(me), who)
            return true
        }
        try {
            val new = on.filter { it in named && it !in kept.there && it !in kept.added }
            val open = { named.filterKeys { !kept.settled(it, platform.now()) && it !in on && it !in failed } }
            if (new.isEmpty() && open().isEmpty()) return true
            if (!whose()) return false
            keep(kept.copy(there = kept.there + on.filter { it in named && it !in kept.added }), who)
            val todo = open()
            left = todo.size
            for ((name, same) in todo) {
                val before = same.mapNotNull(read)
                if (!can(who)) return false
                if (before.isEmpty()) { left--; continue }
                val d = ask(FIND, buildJsonObject { put("search", withoutMarkers(same.first().name)) })
                if (!can(who)) return false
                if (d == null) { failed += name; left--; if (++wrong >= 3) return false; continue }
                val media = ((d["Page"] as? JsonObject)?.get("media") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val m = pickManga(same.first().name, media)
                val now = platform.now()
                if (m == null) { wrong = 0; keep(kept.copy(missing = kept.missing + (name to now)), who); left--; continue }
                val id = m.int("id")!!
                if ((m["isAdult"] as? JsonPrimitive)?.booleanOrNull == true) { wrong = 0; keep(kept.copy(adult = kept.adult + name), who); left--; continue }
                trackers.lists.linked(listOfNotNull("anilist" to "$id", m.int("idMal")?.let { "mal" to "$it" }).toMap(), same.first().name)
                if (m["mediaListEntry"] is JsonObject) { wrong = 0; keep(kept.copy(there = kept.there + name), who); left--; continue }
                // As it is now, not when it was asked for: read on meanwhile, or taken out of the library.
                val at = same.mapNotNull(read).maxOrNull() ?: run { left--; null } ?: continue
                val (status, chapter) = mangaPlace(at, m.int("chapters")?.takeIf { it > 0 })
                val done = ask(PUT, buildJsonObject { put("mediaId", id); put("status", status); put("progress", chapter) })
                if (profile() != who) return false
                if (done == null) { failed += name; left--; if (++wrong >= 3) return false; continue }
                wrong = 0; put = true; left--
                keep(kept.copy(added = kept.added + name, missing = kept.missing - name), who)
            }
            return true
        } finally {
            // Its lists are read again, once, for what was put on them.
            if (put) trackers.lists.stale()
        }
    }
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    /** By its exact name and no other's; a novel of that name isn't it. */
    private fun pickManga(name: String, media: List<JsonObject>): JsonObject? {
        val all = media.filter { it.int("id") != null }.associateBy { it.int("id")!! }
        val anime = all.values.map { o ->
            val t = o["title"] as? JsonObject; fun s(x: JsonElement?) = (x as? JsonPrimitive)?.contentOrNull
            Anime(o.int("id")!!, o.int("idMal"), s(o["format"]), null, listOfNotNull(s(t?.get("english")), s(t?.get("romaji")), s(t?.get("native"))) + (o["synonyms"] as? JsonArray).orEmpty().mapNotNull(::s))
        }.filter { it.format != "NOVEL" }
        return pickAnime(name, null, false, anime)?.let { all[it.id] }
    }
    private companion object {
        const val FIND = "query(\$search:String){Page(perPage:15){media(search:\$search,type:MANGA){id idMal format isAdult chapters title{english romaji native} synonyms mediaListEntry{id}}}}"
        const val PUT = "mutation(\$mediaId:Int,\$status:MediaListStatus,\$progress:Int){SaveMediaListEntry(mediaId:\$mediaId,status:\$status,progress:\$progress){id}}"
    }
}

/** The saved manga for [MangaTrack], where the person turned it on: none for adults, nor any while a private space is open or an import runs. */
fun Store.trackManga() {
    val s = saved
    mangaTrack.turn(prefs.orders.trackManga && space == null && mihon?.phase != MihonPhase.Working, listOf(s.library, s.collections), {
        val nsfw = nsfwOf(savedManga(s), s.installed, s.repos).mapTo(HashSet()) { it.key }
        withContext(Dispatchers.Default) { savedManga(s).filter { it.key !in nsfw } }
    }) { t -> if (prefs.orders.trackManga && kept(t)) lastRead(marks(t)) else null }
}
private fun savedManga(s: Saved) = (s.library + s.collections.flatMap { it.items }).filter { it.type == MangaParts.KIND }.distinctBy { it.key }

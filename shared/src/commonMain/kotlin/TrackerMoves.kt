package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/*
 * A title on a tracker's list moved to another of its lists, or taken off: from Library's shelves of that tracker, held.
 * Each is asked by the title's own number there, kept as its lists are read ([Listed.ref]).
 */

/**
 * The lists [x] can go to on [t] from where it is. Simkl, AniList, MyAnimeList and MangaBaka have all five (a film on Simkl only those
 * it has for films). Trakt's are what was watched and the watchlist, so only Completed; TMDB's none it can be put on by hand.
 */
fun movesOn(t: Tracker, x: Listed): List<OnList> = if (x.ref == null) emptyList() else when (t) {
    Tracker.Simkl -> if (x.ref.startsWith("movies:")) listOf(OnList.Planning, OnList.Completed, OnList.Dropped) else OnList.entries
    Tracker.AniList, Tracker.Mal, Tracker.MangaBaka -> OnList.entries
    Tracker.Trakt -> listOf(OnList.Completed)
    Tracker.Tmdb -> emptyList()
}.filter { it != x.shelf }

/** What else goes from [t] when [x] is taken off it, said before; null where nothing does (it was only planned, or Trakt hides a show it keeps). */
fun lostWithIt(t: Tracker, x: Listed): String? = when {
    x.shelf == OnList.Planning -> null
    t == Tracker.Tmdb -> tr("Your rating of it on {1} goes too.", t.label)
    t == Tracker.Trakt && (x.ref?.startsWith("show:") == true || x.shelf != OnList.Completed) -> null
    x.manga -> tr("What you read of it on {1} goes too.", t.label)
    else -> tr("What you watched of it on {1} goes too.", t.label)
}

private val sends = arrayOf("Content-Type" to "application/json", "Accept" to "application/json")
private suspend fun Trackers.json(t: Tracker, url: String, body: JsonObject?, method: String? = null) = ask(t, url, body?.toString(), *sends, method = method)?.ok == true

/** [x] on [t]'s list [to], or off it where [to] is null; whether it was done. */
suspend fun Trackers.move(t: Tracker, x: Listed, to: OnList?): Boolean = try {
    val ref = x.ref
    if (ref == null || (to != null && to !in movesOn(t, x))) false else when (t) {
        Tracker.Simkl -> simklMove(ref, to)
        Tracker.AniList -> aniMove(ref, to, x)
        Tracker.Mal -> malMove(ref, to, x)
        Tracker.Trakt -> traktMove(ref, to, x)
        Tracker.Tmdb -> to == null && tmdbOff(ref, x)
        Tracker.MangaBaka -> bakaMove(ref, to, x)
    }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { false }

/** Whether [a] and [b] ([Listed.ref]) are one title on [t]: Trakt's says where it was stopped too, AniList's the person's entry. */
internal fun sameRef(t: Tracker, a: String?, b: String?): Boolean {
    fun of(r: String) = when (t) { Tracker.Trakt -> r.substringBefore('|'); Tracker.AniList -> r.substringAfter(':'); else -> r }
    return a != null && b != null && of(a) == of(b)
}

/** [x], on none of [t]'s lists, put on [to] there ([addsOn]); whether it was done. */
suspend fun Trackers.put(t: Tracker, x: Listed, to: OnList): Boolean = try {
    val ref = x.ref
    if (ref == null || to !in addsOn(t, ref)) false else when (t) {
        Tracker.Simkl -> simklMove(ref, to)
        Tracker.AniList -> aniMove(ref, to, x)
        Tracker.Mal -> malMove(ref, to, x)
        Tracker.Trakt -> json(t, "https://api.trakt.tv/sync/${if (to == OnList.Planning) "watchlist" else "history"}", buildJsonObject { put(if (ref.startsWith("movie:")) "movies" else "shows", buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("trakt", ref.substringAfter(':').toLong()) }) }) }) })
        Tracker.Tmdb -> { val user = logins[t]?.user; user != null && json(t, "$TMDB_API/account/$user/watchlist", buildJsonObject { put("media_type", ref.substringBefore('/')); put("media_id", ref.substringAfter('/').toInt()); put("watchlist", true) }) }
        Tracker.MangaBaka -> bakaMove(ref, to, x)
    }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { false }

private suspend fun Trackers.simklMove(ref: String, to: OnList?): Boolean {
    val kind = ref.substringBefore(':'); val id = ref.substringAfter(':').toLongOrNull() ?: return false
    val word = to?.let(::simklWord)
    val body = buildJsonObject { put(kind, buildJsonArray { add(buildJsonObject { if (word != null) put("to", word); put("ids", buildJsonObject { put("simkl", id) }) }) }) }
    // Off it: out of its history, which takes it off every list.
    return json(Tracker.Simkl, "https://api.simkl.com/sync/${if (word != null) "add-to-list" else "history/remove"}?$simklName", body)
}

private suspend fun Trackers.aniMove(ref: String, to: OnList?, x: Listed): Boolean {
    val media = ref.substringAfter(':').toIntOrNull()
    // Put there from here a moment ago, its entry's number isn't known until its lists are read again: asked for.
    val entry = ref.substringBefore(':').toIntOrNull() ?: if (to != null || media == null) null else
        ask(Tracker.AniList, "https://graphql.anilist.co", buildJsonObject { put("query", "query(\$id:Int){Media(id:\$id){mediaListEntry{id}}}"); put("variables", buildJsonObject { put("id", media) }) }.toString(), *sends)?.takeIf { it.ok }
            ?.let { a -> ((((Json.parseToJsonElement(a.text) as? JsonObject)?.get("data") as? JsonObject)?.get("Media") as? JsonObject)?.get("mediaListEntry") as? JsonObject)?.get("id")?.jsonPrimitive?.intOrNull }
    val body = if (to == null) buildJsonObject { put("query", "mutation(\$id:Int){DeleteMediaListEntry(id:\$id){deleted}}"); put("variables", buildJsonObject { put("id", entry ?: return false) }) }
    else buildJsonObject {
        put("query", "mutation(\$mediaId:Int,\$status:MediaListStatus,\$progress:Int){SaveMediaListEntry(mediaId:\$mediaId,status:\$status,progress:\$progress){id}}")
        put("variables", buildJsonObject {
            put("mediaId", media ?: return false)
            put("status", aniWord(to))
            // Completed is every episode or chapter, where it is known how many.
            if (to == OnList.Completed) x.total?.let { put("progress", it) }
        })
    }
    val a = ask(Tracker.AniList, "https://graphql.anilist.co", body.toString(), *sends) ?: return false
    // It answers well and says in the text that it didn't.
    return a.ok && (runCatching { Json.parseToJsonElement(a.text).jsonObject["errors"] as? JsonArray }.getOrNull()).isNullOrEmpty()
}

private suspend fun Trackers.malMove(ref: String, to: OnList?, x: Listed): Boolean {
    val kind = if (x.manga) "manga" else "anime"; val url = "https://api.myanimelist.net/v2/$kind/$ref/my_list_status"
    if (to == null) return ask(Tracker.Mal, url, null, method = "DELETE")?.let { it.ok || it.code == 404 } == true
    val status = malWord(to, x.manga)
    val done = x.total?.takeIf { to == OnList.Completed }?.let { "&" + (if (x.manga) "num_chapters_read" else "num_watched_episodes") + "=" + it }.orEmpty()
    return ask(Tracker.Mal, url, "status=$status$done", "Content-Type" to "application/x-www-form-urlencoded", method = "PATCH")?.ok == true
}

/** "movie:1" or "show:1", and "|5" where it was stopped partway (its playback there). */
private suspend fun Trackers.traktMove(ref: String, to: OnList?, x: Listed): Boolean {
    val t = Tracker.Trakt; val api = "https://api.trakt.tv"
    val film = ref.startsWith("movie:"); val id = ref.substringAfter(':').substringBefore('|').toLongOrNull() ?: return false
    val stops = ref.substringAfter('|', "").split(',').mapNotNull { it.toLongOrNull() }
    val of = buildJsonObject { put(if (film) "movies" else "shows", buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("trakt", id) }) }) }) }
    suspend fun unpause() = stops.all { p -> ask(t, "$api/sync/playback/$p", null, method = "DELETE")?.let { it.ok || it.code == 404 } == true }
    // A show's episodes it doesn't have yet, and no other: told again, each would count as seen twice.
    suspend fun seen(): Boolean {
        if (film) return json(t, "$api/sync/history", of)
        val p = traktProgress("$id") ?: return false
        return if (p.isEmpty()) json(t, "$api/sync/history", of) else traktHistory(id, p.filterValues { !it }.keys, true)
    }
    return when {
        // Watched, every episode of it: out of the watchlist, and no longer stopped partway.
        to == OnList.Completed -> seen() && (x.shelf != OnList.Planning || json(t, "$api/sync/watchlist/remove", of)) && unpause()
        to != null -> false
        x.shelf == OnList.Planning -> json(t, "$api/sync/watchlist/remove", of)
        // A show is hidden from what is being watched, as Trakt's own Drop does, and its plays kept; a film seen leaves its history.
        else -> unpause() && (if (!film) json(t, "$api/users/hidden/progress_watched", of) else x.shelf != OnList.Completed || json(t, "$api/sync/history/remove", of))
    }
}

/** Each aired episode of show [id] on Trakt, by season and number, and whether it was watched; empty where it knows none, null where it didn't answer. */
internal suspend fun Trackers.traktProgress(id: String): Map<Pair<Int, Int>, Boolean>? {
    val a = ask(Tracker.Trakt, "https://api.trakt.tv/shows/$id/progress/watched?hidden=false&specials=false", null) ?: return null
    if (a.code == 404) return emptyMap()
    if (!a.ok) return null
    fun JsonElement?.list(k: String) = ((this as? JsonObject)?.get(k) as? JsonArray).orEmpty()
    fun JsonElement?.n() = ((this as? JsonObject)?.get("number") as? JsonPrimitive)?.intOrNull
    val o = runCatching { Json.parseToJsonElement(a.text) }.getOrNull() ?: return null
    return o.list("seasons").flatMap { s -> s.list("episodes").mapNotNull { e -> (s.n() ?: return@mapNotNull null) to (e.n() ?: return@mapNotNull null) to (((e as JsonObject)["completed"] as? JsonPrimitive)?.booleanOrNull == true) } }.toMap()
}
/** [all] (season and number) of show [id] into what was watched on Trakt, or ([on] false) out of it. */
internal suspend fun Trackers.traktHistory(id: Long, all: Collection<Pair<Int, Int>>, on: Boolean): Boolean = all.isEmpty() || json(Tracker.Trakt, "https://api.trakt.tv/sync/history" + (if (on) "" else "/remove"),
    buildJsonObject { put("shows", buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("trakt", id) }); put("seasons", seasons(all.groupBy({ it.first }, { it.second }))) }) }) })

/** What a person set by hand for a title on a tracker ([TrackingPanel]): its list, episodes or chapters done, and a score out of ten (0 takes it back); null leaves it as it is. */
class Edit(val shelf: OnList, val at: Int?, val score: Int?)

/**
 * [x] on [t] made as [e] says; [on]: it is on one of its lists already. [order]: the title's episodes by season and number, for those that
 * count each by itself (Trakt, and Simkl's shows). [whole]: Completed means all [t] has of it, not only these. Whether it was done.
 */
suspend fun Trackers.edit(t: Tracker, x: Listed, on: Boolean, e: Edit, order: List<Pair<Int, Int>>, whole: Boolean): Boolean = try {
    val ref = x.ref; val status = if (on && e.shelf == x.shelf) null else e.shelf; val at = e.at?.let { a -> x.total?.let { minOf(a, it) } ?: a }
    if (ref == null) false else when (t) {
        Tracker.AniList -> {
            val a = ask(t, "https://graphql.anilist.co", buildJsonObject {
                put("query", "mutation(\$mediaId:Int,\$status:MediaListStatus,\$progress:Int,\$scoreRaw:Int){SaveMediaListEntry(mediaId:\$mediaId,status:\$status,progress:\$progress,scoreRaw:\$scoreRaw){id}}")
                put("variables", buildJsonObject { put("mediaId", ref.substringAfter(':').toInt()); status?.let { put("status", aniWord(it)) }; at?.let { put("progress", it) }; e.score?.let { put("scoreRaw", it * 10) } })
            }.toString(), *sends)
            a != null && a.ok && (runCatching { Json.parseToJsonElement(a.text).jsonObject["errors"] as? JsonArray }.getOrNull()).isNullOrEmpty()
        }
        Tracker.Mal -> {
            val say = listOfNotNull(status?.let { "status=" + malWord(it, x.manga) }, at?.let { (if (x.manga) "num_chapters_read" else "num_watched_episodes") + "=" + it }, e.score?.let { "score=$it" })
            say.isEmpty() || ask(t, "https://api.myanimelist.net/v2/${if (x.manga) "manga" else "anime"}/$ref/my_list_status", say.joinToString("&"), "Content-Type" to "application/x-www-form-urlencoded", method = "PATCH")?.ok == true
        }
        Tracker.MangaBaka -> bakaPut(ref, bakaWord(e.shelf), at)
        Tracker.Simkl -> simklEdit(ref, x, on, e, at, order)
        Tracker.Trakt -> traktEdit(ref, x, on, e, at, order, whole)
        Tracker.Tmdb -> false
    }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { false }

internal fun aniWord(s: OnList) = when (s) { OnList.Watching -> "CURRENT"; OnList.Planning -> "PLANNING"; OnList.Paused -> "PAUSED"; OnList.Completed -> "COMPLETED"; OnList.Dropped -> "DROPPED" }
internal fun malWord(s: OnList, manga: Boolean) = when (s) { OnList.Watching -> if (manga) "reading" else "watching"; OnList.Planning -> if (manga) "plan_to_read" else "plan_to_watch"; OnList.Paused -> "on_hold"; OnList.Completed -> "completed"; OnList.Dropped -> "dropped" }
private fun simklWord(s: OnList) = when (s) { OnList.Watching -> "watching"; OnList.Planning -> "plantowatch"; OnList.Paused -> "hold"; OnList.Completed -> "completed"; OnList.Dropped -> "dropped" }

/** Simkl's: an anime's episodes count from one in its entry, a show's by season. What it has already changes nothing when told again. */
private suspend fun Trackers.simklEdit(ref: String, x: Listed, on: Boolean, e: Edit, at: Int?, order: List<Pair<Int, Int>>): Boolean {
    val t = Tracker.Simkl; val id = ref.substringAfter(':').toLongOrNull() ?: return false
    val flat = x.title.animeKind; val key = if (flat) "anime" else "shows"
    suspend fun send(path: String, more: JsonObjectBuilder.() -> Unit) = json(t, "https://api.simkl.com/sync/$path?$simklName", buildJsonObject { put(key, buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("simkl", id) }); more() }) }) })
    val had = if (on) x.seen ?: 0 else 0; val to = at ?: had
    val all = if (flat) (1..maxOf(to, had)).map { 1 to it } else order
    if (to != had && all.isEmpty()) return false
    val more = if (to > had) all.take(to) else emptyList(); val less = if (to < had) all.drop(to) else emptyList()
    fun JsonObjectBuilder.eps(l: List<Pair<Int, Int>>) { put("seasons", seasons(l.groupBy({ it.first }, { it.second }))) }
    // What was watched puts it on the right list by itself; another chosen goes with it.
    val moved = if (more.isNotEmpty()) send("history") { eps(more); if (!on || e.shelf != x.shelf) put("status", simklWord(e.shelf)) }
        else (less.isEmpty() || send("history/remove") { eps(less) }) && (on && e.shelf == x.shelf && less.isEmpty() || send("add-to-list") { put("to", simklWord(e.shelf)) })
    return moved && (e.score == null || send(if (e.score > 0) "ratings" else "ratings/remove") { if (e.score > 0) put("rating", e.score) })
}

/** Trakt's: it keeps what was watched, episode by episode, and a watchlist; the list a show is on comes of them. */
private suspend fun Trackers.traktEdit(ref: String, x: Listed, on: Boolean, e: Edit, at: Int?, order: List<Pair<Int, Int>>, whole: Boolean): Boolean {
    val t = Tracker.Trakt; val api = "https://api.trakt.tv"; val id = ref.substringAfter(':').substringBefore('|').toLongOrNull() ?: return false
    val had = if (on) x.seen ?: 0 else 0
    val moved = when {
        whole && e.shelf == OnList.Completed && x.shelf != OnList.Completed -> move(t, x, OnList.Completed)
        !on && (at ?: 0) == 0 -> put(t, x, OnList.Planning)
        at == null || at == had && on -> true
        order.isEmpty() -> false
        else -> {
            val p = traktProgress("$id")
            if (p == null) false else { val want = order.take(at).toSet(); val known = order.toSet()
                traktHistory(id, want.filter { p[it] != true }, true) && traktHistory(id, p.filter { (k, v) -> v && k in known && k !in want }.keys, false) }
        }
    }
    val one = buildJsonObject { put("shows", buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("trakt", id) }); if ((e.score ?: 0) > 0) put("rating", e.score) }) }) }
    return moved && (e.score == null || json(t, "$api/sync/ratings" + (if (e.score > 0) "" else "/remove"), one))
}

/** Off the watchlist, or (a film rated, as it counts seen) its rating taken back. */
private suspend fun Trackers.tmdbOff(ref: String, x: Listed): Boolean {
    val t = Tracker.Tmdb; val kind = ref.substringBefore('/'); val id = ref.substringAfter('/').toIntOrNull() ?: return false
    if (x.shelf == OnList.Completed) return ask(t, "$TMDB_API/$kind/$id/rating", null, *sends, method = "DELETE")?.ok == true
    val user = logins[t]?.user ?: return false
    return json(t, "$TMDB_API/account/$user/watchlist", buildJsonObject { put("media_type", kind); put("media_id", id); put("watchlist", false) })
}

/** What [x] on [t]'s list can do there: each list it can go to, and off it. Nothing where its number there isn't known yet. */
fun Nav.trackedSheet(store: Store, t: Tracker, x: Listed) {
    val moves = movesOn(t, x)
    if (x.ref == null) return
    val sign = { s: OnList -> when (s) { OnList.Watching -> if (x.manga) Icons.book else Icons.play; OnList.Planning -> Icons.bookmark; OnList.Paused -> Icons.pause; OnList.Completed -> Icons.check; OnList.Dropped -> Icons.close } }
    sheet = menuOf(x.title.name, tr("In {1} on {2}", x.shelf.label(x.manga), t.label), moves.map { s -> Doing(tr("Move to {1}", s.label(x.manga)), sign(s)) { store.moveTracked(t, x, s) } } +
        Doing(tr("Remove from {1}", t.label), Icons.bin, danger = true) { offTracker(store, t, x) }, art = posterArt(x.title))
}

/** [x] off [t]'s list: asked first where more than its place goes with it. */
fun Nav.offTracker(store: Store, t: Tracker, x: Listed) {
    val go = { store.moveTracked(t, x, null) }
    val lost = lostWithIt(t, x)
    if (lost == null) go() else sheet = Sheet(tr("Remove from {1}?", t.label), lost, listOf(tr("Remove") to go, tr("Keep it") to {}), looks = { if (it == 0) Look.Danger else Look.Plain })
}

fun Store.moveTracked(t: Tracker, x: Listed, to: OnList?) {
    trackers.lists.change(t, x, to) { ok ->
        notice = if (!ok) tr("{1} couldn't change it. Try again later.", t.label) else if (to == null) tr("Removed from {1}", t.label) else tr("Moved to {1} on {2}", to.label(x.manga), t.label)
    }
}

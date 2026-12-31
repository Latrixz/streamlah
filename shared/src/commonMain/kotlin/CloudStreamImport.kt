package com.streamlah

import kotlinx.serialization.json.*

/**
 * What a CloudStream backup (Settings → Updates and Backup → Back up data, a CS3_Backup_….txt) holds for
 * watching. The file is JSON: `datastore._String` maps keys to values that are themselves JSON text.
 * Keys of an account start with its number ("0/…"); data_store_helper/account names them, account_key_index is the one in use:
 *  - result_watch_state/{id}        the list a title is on: 0 Watching, 1 Completed, 2 On hold, 3 Dropped, 4 Plan to watch
 *  - result_watch_state_data/{id}   that title: name, url, apiName (the source), type, posterUrl, bookmarkedTime
 *  - result_resume_watching_2/{id}  Keep watching: parentId, episodeId, season, episode, updateTime
 *  - video_pos_dur/{episode id}     how far into an episode: position, duration (ms)
 *  - download_header_cache/{id}     (no account) a title seen: name, url, apiName, type, poster
 *  - REPOSITORIES_KEY               (no account) the lists of extensions added
 * An episode's id is its title's id and, on top of it: nothing for a film; season × 100 000 + episode + 1 for a series;
 * and for what its source gives as anime, sub or dub × 1 000 000 + season × 10 000 + episode ([CloudStreamBackup.Order]).
 */
class CloudStreamBackup(val bookmarks: List<Bookmark>, val resume: List<Resume>, val seen: List<Seen>, val repos: List<String>,
    /** Its accounts with anything watched or saved, the one in use first. What is above is of the one in use until others are chosen ([of]). */
    val accounts: List<Account> = emptyList()) {
    class Item(val id: Long, val name: String, val url: String, val source: String, val type: String?, val poster: String?)
    class Bookmark(val item: Item, val list: Int, val at: Long)
    class Resume(val item: Item, val season: Int?, val episode: Int?, val positionMs: Long, val durationMs: Long, val at: Long)
    /** How far into an episode of a title, from the positions it keeps. */
    class Seen(val title: Long, val season: Int?, val episode: Int, val positionMs: Long, val durationMs: Long)
    /** One of CloudStream's accounts, as its Who's watching has them. */
    class Account(val name: String, val bookmarks: List<Bookmark>, val resume: List<Resume>, val seen: List<Seen>) {
        val titles get() = (bookmarks.map { it.item.id } + resume.map { it.item.id }).distinct().size
    }
    /** How a title's episodes are numbered in its ids. */
    enum class Order { Series, Anime }

    /** What [these] accounts have, together: a title in two of them once, as it was last left. */
    fun of(these: List<Account>) = CloudStreamBackup(these.flatMap { it.bookmarks }.sortedByDescending { it.at }.distinctBy { it.item.id },
        these.flatMap { it.resume }.sortedByDescending { it.at }.distinctBy { it.item.id }, these.flatMap { it.seen }, repos, accounts)

    companion object {
        const val WATCHING = 0; const val COMPLETED = 1; const val ON_HOLD = 2; const val DROPPED = 3; const val PLAN_TO_WATCH = 4
        /** The season and episode [d] past a title's id; null where it can be none of [order]'s. */
        fun episodeAt(d: Long, order: Order): Pair<Int?, Int>? = when (order) {
            Order.Series -> (d % 100_000 - 1).toInt().takeIf { it in 0..9_999 && d < 100 * 100_000 }?.let { (d / 100_000).toInt().takeIf { s -> s > 0 } to it }
            Order.Anime -> (d % 10_000).toInt().takeIf { d in 0 until 3_000_000 }?.let { (d % 1_000_000 / 10_000).toInt().takeIf { s -> s > 0 } to it }
        }
    }
}

/** Null when [text] isn't a CloudStream backup. */
fun parseCloudStreamBackup(text: String): CloudStreamBackup? {
    val root = runCatching { Json.parseToJsonElement(text.trim()).jsonObject }.getOrNull() ?: return null
    val store = (root["datastore"] as? JsonObject)?.get("_String") as? JsonObject ?: return null
    fun value(key: String): JsonElement? = (store[key] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
    fun obj(key: String) = value(key) as? JsonObject
    fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    fun item(id: Long, o: JsonObject?): CloudStreamBackup.Item? {
        o ?: return null
        val url = o.str("url") ?: return null
        val source = o.str("apiName") ?: return null
        return CloudStreamBackup.Item(id, unmarked(o.str("name"))?.trim() ?: url, url, source, o.str("type"), o.str("posterUrl") ?: o.str("poster"))
    }
    fun account(number: Int, name: String): CloudStreamBackup.Account {
        val mine = "$number/"
        fun ids(part: String) = store.keys.filter { it.startsWith("$mine$part/") }.mapNotNull { it.substringAfterLast('/').toLongOrNull() }
        fun about(id: Long) = item(id, obj("${mine}result_watch_state_data/$id")) ?: item(id, obj("download_header_cache/$id"))
        val bookmarks = ids("result_watch_state").mapNotNull { id ->
            val list = (value("${mine}result_watch_state/$id") as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..4 } ?: return@mapNotNull null
            val data = obj("${mine}result_watch_state_data/$id")
            val i = item(id, data) ?: return@mapNotNull null
            CloudStreamBackup.Bookmark(i, list, data?.num("bookmarkedTime") ?: 0)
        }
        fun position(episodeId: Long) = obj("${mine}video_pos_dur/$episodeId")?.let { (it.num("position") ?: 0) to (it.num("duration") ?: 0) }
        // How each title's episodes are numbered, as the one it was left at shows.
        val orders = HashMap<Long, CloudStreamBackup.Order>()
        val resume = ids("result_resume_watching_2").mapNotNull { id ->
            val r = obj("${mine}result_resume_watching_2/$id") ?: return@mapNotNull null
            val i = about(r.num("parentId") ?: id) ?: return@mapNotNull null
            val at = r.num("episodeId")
            val (pos, dur) = at?.let { position(it) } ?: (0L to 0L)
            val season = r.num("season")?.toInt()?.takeIf { it > 0 }
            // A film says episode 0, and its episode's id is its own.
            val episode = r.num("episode")?.toInt()?.takeIf { at != i.id || it > 0 }
            if (at != null && episode != null) CloudStreamBackup.Order.entries.firstOrNull { CloudStreamBackup.episodeAt(at - i.id, it) == season to episode }?.let { orders[i.id] = it }
            CloudStreamBackup.Resume(i, season, episode, pos, dur, r.num("updateTime") ?: 0)
        }
        // Positions in episodes of the titles above (an episode's id says which): of two it could be, the title whose id is nearest below.
        val titles = (bookmarks.map { it.item } + resume.map { it.item }).associateBy { it.id }
        val sorted = titles.keys.sorted()
        val seen = ids("video_pos_dur").mapNotNull { epId ->
            val (pos, dur) = position(epId) ?: return@mapNotNull null
            if (pos <= 0 || dur <= 0) return@mapNotNull null
            var k = sorted.binarySearch(epId).let { if (it >= 0) it - 1 else -it - 2 }
            while (k >= 0 && epId - sorted[k] < 10_000_000) {
                val parent = sorted[k--]
                val order = orders[parent] ?: if (titles[parent]?.type in animeTypes) CloudStreamBackup.Order.Anime else CloudStreamBackup.Order.Series
                val (season, episode) = CloudStreamBackup.episodeAt(epId - parent, order) ?: continue
                return@mapNotNull CloudStreamBackup.Seen(parent, season, episode, pos, dur)
            }
            null
        }
        return CloudStreamBackup.Account(name, bookmarks, resume, seen)
    }

    val used = (value("data_store_helper/account_key_index") as? JsonPrimitive)?.intOrNull ?: 0
    val names = (value("data_store_helper/account") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { a -> a.num("keyIndex")?.toInt()?.let { it to a.str("name") } }.toMap()
    val mine = account(used, names[used] ?: "1")
    val others = names.keys.filter { it != used }.sorted().map { account(it, names[it] ?: "${it + 1}") }
    val repos = (value("REPOSITORIES_KEY") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("url") }.orEmpty()
    val accounts = (listOf(mine) + others).filter { it.titles > 0 }
    if (accounts.isEmpty() && repos.isEmpty()) return null
    return CloudStreamBackup(mine.bookmarks, mine.resume, mine.seen, repos, accounts)
}
private val animeTypes = setOf("Anime", "OVA", "AnimeMovie")

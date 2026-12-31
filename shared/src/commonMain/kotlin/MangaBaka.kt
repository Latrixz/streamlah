package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/*
 * MangaBaka, for what is read: manga and novels, those AniList hasn't among them (asked for on Discord: The Beginning After the End).
 * Signed in to by a token the person makes there, so there is no page to come back from. Its search is open to all; a person's
 * library is asked with the token. The comic and the novel of one name are two series there, and are told apart by what is read here.
 */

internal const val BAKA_API = "https://api.mangabaka.org"
/** Where a person makes a token. */
const val BAKA_TOKENS = "https://mangabaka.org/my/settings/developer"

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.o() = this as? JsonObject
private fun JsonObject?.s(k: String) = (this?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.i(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull?.toInt()

/** A series there. [total]: its chapters, once it is finished: of one still coming out it says the newest, which is no end. */
internal class BakaSeries(val id: Int, val name: String, val names: List<String>, val novel: Boolean, val total: Int?, val cover: String?, val page: String?, val year: Int?)

internal fun bakaOf(o: JsonObject): BakaSeries? {
    val id = o.i("id") ?: return null
    val all = (o["titles"] as? JsonArray).orEmpty().mapNotNull { it.o() }.filter { it.s("title") != null }
    val main = all.filter { (it["is_primary"] as? JsonPrimitive)?.booleanOrNull == true }.ifEmpty { all }
    val name = (main.firstOrNull { it.s("language") == "en" } ?: main.firstOrNull { it.s("language")?.endsWith("-Latn") == true } ?: main.firstOrNull())?.s("title") ?: return null
    return BakaSeries(id, name, all.mapNotNull { it.s("title") }.distinct(), o.s("type") == "novel", o.i("total_chapters")?.takeIf { it > 0 && o.s("status") == "completed" },
        o["cover"].o().let { it.s("x350") ?: it.s("x250") }, o.s("canonical_url") ?: "https://mangabaka.org/$id", o["published"].o().s("start_date")?.take(4)?.toIntOrNull())
}
/** Which of [all] is [title]: only by an exact name, one of its names there, and only where no other has it. */
internal fun pickBaka(title: String, novel: Boolean, all: List<BakaSeries>): BakaSeries? {
    val want = plainName(title).ifEmpty { return null }
    val pool = all.filter { it.novel == novel && it.names.any { n -> plainName(n) == want } }.distinctBy { it.id }
    return if (pool.size <= 1) pool.singleOrNull() else pool.filter { plainName(it.name) == want }.singleOrNull()
}

private suspend fun open(platform: Platform, path: String): JsonObject? {
    val a = kotlinx.coroutines.withTimeout(20_000) { platform.send(BAKA_API + path, mapOf("User-Agent" to "StreamLah/${platform.version}"), null) }
    if (a.code == 404) return JsonObject(emptyMap())
    return if (a.ok) lax.parseToJsonElement(a.text) as? JsonObject else null
}
/** The series [title] is; [failed] where it didn't answer. Doujinshi and one-offs ("other") are left out. */
internal class BakaFound(val series: BakaSeries?, val failed: Boolean = false)
internal suspend fun findBaka(platform: Platform, title: String, novel: Boolean): BakaFound = try {
    val kinds = if (novel) "type=novel" else "type=manga&type=manhwa&type=manhua&type=oel"
    val o = open(platform, "/v2/series/search?schema=full&limit=15&$kinds&q=${webEnc(withoutMarkers(title))}")
    if (o == null) BakaFound(null, true)
    else BakaFound(pickBaka(title, novel, (o["data"] as? JsonArray).orEmpty().mapNotNull { it.o()?.takeIf { s -> s.s("state") == "active" }?.let(::bakaOf) }))
} catch (e: kotlinx.coroutines.TimeoutCancellationException) { BakaFound(null, true) } catch (e: CancellationException) { throw e } catch (_: Throwable) { BakaFound(null, true) }
internal suspend fun bakaSeries(platform: Platform, id: String): BakaSeries? = open(platform, "/v2/series/$id")?.get("data").o()?.let(::bakaOf)

/** The person's entry for a series: its state and chapter; null where it didn't answer, [none] where it is on no list. */
internal class BakaEntry(val state: String?, val chapter: Int?)
internal suspend fun Trackers.bakaEntry(id: String): BakaEntry? {
    val a = ask(Tracker.MangaBaka, "$BAKA_API/v1/my/library/$id", null) ?: return null
    if (a.code == 404) return BakaEntry(null, null)
    val e = (if (a.ok) runCatching { lax.parseToJsonElement(a.text).o()?.get("data").o() }.getOrNull() else null) ?: return null
    return BakaEntry(e.s("state"), e.i("progress_chapter"))
}
/** Series [id] put on the list [state], at chapter [at] where it is said: changed where it is on one, else added. What else is kept of it there stays. */
internal suspend fun Trackers.bakaPut(id: String, state: String, at: Int?): Boolean {
    val body = buildJsonObject { put("state", state); at?.let { put("progress_chapter", it) } }.toString()
    val url = "$BAKA_API/v1/my/library/$id"; val json = "Content-Type" to "application/json"
    val a = ask(Tracker.MangaBaka, url, body, json, method = "PATCH") ?: return false
    return if (a.code == 404) ask(Tracker.MangaBaka, url, body, json)?.ok == true else a.ok
}
internal fun bakaWord(s: OnList) = when (s) { OnList.Watching -> "reading"; OnList.Planning -> "plan_to_read"; OnList.Paused -> "paused"; OnList.Completed -> "completed"; OnList.Dropped -> "dropped" }
internal suspend fun Trackers.bakaMove(id: String, to: OnList?, x: Listed): Boolean {
    if (to == null) return ask(Tracker.MangaBaka, "$BAKA_API/v1/my/library/$id", null, method = "DELETE")?.let { it.ok || it.code == 404 } == true
    return bakaPut(id, bakaWord(to), x.total?.takeIf { to == OnList.Completed })
}

/** The person's whole library there, a hundred at a time. */
internal suspend fun Trackers.bakaLists(): List<Listed> {
    val out = ArrayList<Listed>(); var page = 1
    suspend fun ask(page: Int): JsonObject? {
        repeat(3) {
            val a = ask(Tracker.MangaBaka, "$BAKA_API/v2/my/library?limit=100&sort_by=created_at_desc&page=$page", null) ?: throw EngineError("no answer")
            // Asked too fast: as long as it says.
            if (a.code == 429) { delay((a.wait?.trim()?.toLongOrNull() ?: 10L).coerceIn(1, 60) * 1000); return@repeat }
            if (!a.ok) throw EngineError("HTTP ${a.code}")
            return lax.parseToJsonElement(a.text).o()
        }
        throw EngineError("HTTP 429")
    }
    while (page <= 200) {
        val o = ask(page++)
        for (x in (o?.get("data") as? JsonArray).orEmpty().mapNotNull { it.o() }) {
            val e = x["entry"].o() ?: continue; val s = x["series"].o()?.let(::bakaOf) ?: continue
            // By the entry's own number: a series joined to another there keeps it.
            val id = e.i("series_id") ?: s.id; val shelf = shelfOf(e.s("state")) ?: continue; val at = e.i("progress_chapter") ?: 0
            val title = Title(s.name, "$BAKA_TITLE$id", TRACKED, s.cover, null, if (s.novel) NovelParts.KIND else MangaParts.KIND, s.year)
            out += Listed(title, shelf, true, null, (at + 1).takeIf { s.total == null || it <= s.total }, at, s.total, at = isoTime(e.s("updated_at")), ref = "$id", names = s.names.take(12), novel = s.novel,
                rating = e.i("rating")?.takeIf { it > 0 }?.let { ((it + 5) / 10).coerceIn(1, 10) })
        }
        if (o?.get("pagination").o().s("next") == null) break
    }
    return out.distinctBy { it.title.key }
}
private const val BAKA_TITLE = "mangabaka/"
/** Whether a title came from a list there, where manga and novels are told apart. */
internal val Title.ofBaka get() = source == TRACKED && url.startsWith(BAKA_TITLE)

/** Whether a tracker may hear of [t], which is read: never the person's own books and files, whose names stay on the device. */
internal val Title.toldRead get() = read && !ownBook && source != DIRECT
/** The last whole chapter among [all], by its number or as its name says it. */
internal fun lastChapter(all: List<Episode>): Int? = all.mapNotNull { e -> e.number ?: MangaParts.numberIn(e.name)?.takeIf { it == kotlin.math.floor(it) }?.toInt() }.maxOrNull()?.takeIf { it > 0 }

/** What a manga or a novel is told as, and looked for as; [number]: its chapter. */
internal fun readAs(t: Title, number: Int? = null) = Watch(t.name, false, false, null, null, number, emptyMap(), manga = true, novel = t.type == NovelParts.KIND)

package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** What an anime's episode is besides canon: made up for the show (filler), part of each (mixed), or a look back (recap). */
enum class EpisodeKind(val word: String) {
    Filler("Filler"), Mixed("Mixed"), Recap("Recap");
    val label get() = tr(word)
    /** Gone past by Skip filler: filler and recaps, never mixed (it carries the story too). */
    val skipped get() = this != Mixed
}

/** Each anime's filler, mixed and recap episodes by number, by title key; kept while the app runs. */
private val fillers = mutableStateMapOf<String, Map<Int, EpisodeKind>>()
private val fillerAsked = HashSet<String>()
private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
private const val BROWSER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"

/**
 * Finds which of an anime's episodes are filler, mixed or recaps: on Jikan (MyAnimeList's) by its MyAnimeList id, else, where
 * that has none or doesn't answer, on animefillerlist.com by its name, taken only where that show has about as many episodes.
 * Not an anime (no MyAnimeList or AniList id, not in Anime), nothing. Asked again on another visit only where neither answered.
 */
suspend fun Store.findFiller(t: Title, d: Details?, episodes: List<Episode>) {
    if (t.read || t.type == "Live" || t.key in fillers || episodes.count { it.number != null } < 2) return
    val ids = d?.ids.orEmpty()
    val anime = "mal" in ids || "anilist" in ids || t.source == ANILIST || runCatching { mediaOf(t) == Media.Anime }.getOrDefault(false)
    if (!anime || !fillerAsked.add(t.key)) return
    var answered = false
    try {
        val mal = ids["mal"]?.toIntOrNull() ?: (ids["anilist"] ?: t.url.takeIf { t.source == ANILIST })?.toIntOrNull()?.let { malOf(it) }
        var got = mal?.let { jikan(it) }
        if (got != null) answered = true
        // Jikan marks no mixed ones, and often none at all: the list by name, where the title isn't one season of several.
        if (got.isNullOrEmpty() && seasonInName(t.name) == null) {
            val most = episodes.mapNotNull { numberInName(it.name)?.toIntOrNull() ?: it.number }.maxOrNull() ?: 0
            fillerList(t.name, most)?.let { got = it; answered = true }
        }
        got?.let { fillers[t.key] = it }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) {} finally { if (!answered) fillerAsked.remove(t.key) }
}

/** An AniList id's MyAnimeList id. */
private suspend fun Store.malOf(anilist: Int): Int? = withTimeoutOrNull(10_000) {
    val q = buildJsonObject { put("query", "{Media(id:$anilist,type:ANIME){idMal}}") }.toString()
    val a = platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), q)
    if (!a.ok) null else (((lax.parseToJsonElement(a.text) as? JsonObject)?.get("data") as? JsonObject)?.get("Media") as? JsonObject)?.get("idMal")?.jsonPrimitive?.intOrNull
}

/** Jikan's filler and recap marks for a MyAnimeList id, 100 episodes a page (at most 2,000), slowly as it asks; null where it didn't answer. */
private suspend fun Store.jikan(mal: Int): Map<Int, EpisodeKind>? = withContext(Dispatchers.Default) {
    val out = HashMap<Int, EpisodeKind>()
    for (page in 1..20) {
        var a = withTimeoutOrNull(12_000) { platform.send("https://api.jikan.moe/v4/anime/$mal/episodes?page=$page", mapOf("User-Agent" to "StreamLah/${platform.version}"), null) }
        // Too many at once: a moment, once.
        if (a != null && !a.ok && a.text.contains("429")) { delay(1500); a = withTimeoutOrNull(12_000) { platform.send("https://api.jikan.moe/v4/anime/$mal/episodes?page=$page", mapOf("User-Agent" to "StreamLah/${platform.version}"), null) } }
        if (a == null || !a.ok) return@withContext if (page == 1) null else out
        val o = runCatching { lax.parseToJsonElement(a.text) as? JsonObject }.getOrNull() ?: return@withContext if (page == 1) null else out
        for (e in o["data"] as? JsonArray ?: JsonArray(emptyList())) {
            val x = e as? JsonObject ?: continue
            val n = x["mal_id"]?.jsonPrimitive?.intOrNull ?: continue
            when {
                x["recap"]?.jsonPrimitive?.booleanOrNull == true -> out[n] = EpisodeKind.Recap
                x["filler"]?.jsonPrimitive?.booleanOrNull == true -> out[n] = EpisodeKind.Filler
            }
        }
        if ((o["pagination"] as? JsonObject)?.get("has_next_page")?.jsonPrimitive?.booleanOrNull != true) return@withContext out
        delay(450)
    }
    out
}

/** animefillerlist.com's page name for a show ("Naruto Shippuden" → naruto-shippuden). */
internal fun fillerSlug(name: String) = untagged(name).replace(Regex("\\s*[(\\[].*?[)\\]]"), "").lowercase().replace("'", "").replace("’", "")
    .replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** A show's filler and mixed episodes on animefillerlist.com, read from its page; null where it has none by that name, or its count is far from [most]. */
private suspend fun Store.fillerList(name: String, most: Int): Map<Int, EpisodeKind>? {
    val slug = fillerSlug(name).ifEmpty { return null }
    val a = withTimeoutOrNull(12_000) { platform.send("https://www.animefillerlist.com/shows/$slug", mapOf("User-Agent" to BROWSER), null) } ?: return null
    if (!a.ok) return null
    val rows = parseFillerList(a.text)
    val last = rows.keys.maxOrNull() ?: return null
    // Another show of the same name: a list much shorter or longer than this one's episodes.
    if (most > 0 && (last < most * 0.9 || last > most * 3 + 10)) return null
    return rows.filterValues { it != null }.mapValues { it.value!! }
}

/** animefillerlist.com's rows: each episode's number and what it is (null: canon). */
internal fun parseFillerList(html: String): Map<Int, EpisodeKind?> =
    Regex("<tr class=\"([^\"]*)\"[^>]*>\\s*<td class=\"Number\">(\\d+)</td>").findAll(html).associate { m ->
        val c = m.groupValues[1]
        m.groupValues[2].toInt() to when { "mixed" in c -> EpisodeKind.Mixed; "filler" in c -> EpisodeKind.Filler; else -> null }
    }

/** What [e] of [t] is, where it is known to be filler, mixed or a recap. */
fun episodeKind(t: Title, e: Episode): EpisodeKind? {
    val n = numberInName(e.name)?.toIntOrNull() ?: e.number ?: return null
    return fillers[t.key]?.get(n)
}

/** For trying: [t]'s filler marks. */
internal fun putFiller(t: Title, marks: Map<Int, EpisodeKind>) { fillers[t.key] = marks }

/**
 * The episode Next and Autoplay go to after [at]: with Skip filler on, past the filler and recaps after it (to the next that
 * isn't, where there is one); else the next.
 */
fun Store.nextPastFiller(t: Title, episodes: List<Episode>, at: Int): Int {
    if (!prefs.skipFiller) return at + 1
    var i = at + 1
    while (i < episodes.size && episodeKind(t, episodes[i])?.skipped == true) i++
    return if (i < episodes.size) i else at + 1
}

/** A pill after an episode's score: amber Filler, grey Mixed, blue Recap. */
@Composable
fun EpisodeKindPill(k: EpisodeKind, modifier: Modifier = Modifier, dark: Boolean = false) {
    val light = Ink.light && !dark
    val (ink, ground) = when (k) {
        EpisodeKind.Filler -> (if (light) Color(0xFF9A5A00) else Color(0xFFFFB14A)) to Color(0xFFFFB14A).copy(alpha = if (light) .2f else .16f)
        EpisodeKind.Mixed -> (if (light) Color(0xFF55565C) else Color(0xFFC9C9C3)) to Color(0xFFA4A59F).copy(alpha = if (light) .22f else .18f)
        EpisodeKind.Recap -> (if (light) Color(0xFF2F57C8) else Color(0xFF9DB8FF)) to Color(0xFF789FFF).copy(alpha = if (light) .2f else .16f)
    }
    Txt(k.label, LocalType.current.small.copy(color = ink, fontWeight = FontWeight.Bold, fontSize = 10.5.sp), modifier.background(ground, RoundedCornerShape(99.dp)).padding(horizontal = 7.dp, vertical = 1.dp))
}

/** A season map's cell marked by its kind: filler striped, mixed striped on its left half, a recap a blue dot in its corner. [scored]: the cell has a score's colour under it. */
fun Modifier.kindMarks(k: EpisodeKind?, scored: Boolean): Modifier = if (k == null) this else drawBehind {
    val ink = if (scored) Color(0xFF0B0C0F).copy(alpha = .3f) else Color(0xFFFFB14A).copy(alpha = .55f)
    if (k == EpisodeKind.Recap) {
        val r = 3.5.dp.toPx(); val c = Offset(size.width - r - 3.dp.toPx(), r + 3.dp.toPx())
        drawCircle(Color(0xFF0B0C0F).copy(alpha = .5f), r + 1.dp.toPx(), c)
        drawCircle(Color(0xFF789FFF), r, c)
        return@drawBehind
    }
    val step = 6.dp.toPx(); val w = 2.dp.toPx()
    val right = if (k == EpisodeKind.Mixed) size.width / 2 else size.width
    clipRect(right = right) {
        var x = -size.height
        while (x < right) { drawLine(ink, Offset(x, size.height), Offset(x + size.height, 0f), w); x += step }
    }
}

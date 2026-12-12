package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A service people rate titles on, by its own name. */
enum class Rater(val label: String) { Tmdb("TMDB"), Trakt("Trakt"), AniList("AniList"), Mal("MyAnimeList") }

/** A title's score on [by], written as that service writes it ("78%" on TMDB, Trakt and AniList; "8.61" on MyAnimeList). */
@Immutable data class Score(val by: Rater, val shown: String)

/** Fewer than this many votes say little: not shown. */
private const val FEW = 5
private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
private fun JsonElement?.o() = this as? JsonObject
private fun JsonObject?.d(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.n(k: String) = (this?.get(k) as? JsonPrimitive)?.intOrNull
private fun percent(of10: Double) = "${(of10 * 10).toInt()}%"

/** What each service said of a title, by its ids, kept while the app runs: a page opened again asks no one. */
private val scoresAsked = HashMap<String, Score?>()

/**
 * [d]'s scores on TMDB, Trakt, AniList and MyAnimeList, each where it is known there by the ids its source gives (or those its
 * name was matched to) and has votes enough. Asked at once; one that fails or is slow leaves the others; never a failure.
 */
suspend fun Store.scoresOf(t: Title, d: Details): List<Score> {
    if (t.type == "Live" || t.source == DIRECT || t.source == LIVE) return emptyList()
    val film = t.isFilm || d.episodes.isEmpty()
    val ids = if (t.explored) d.ids else try { idsOf(t, d, film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.ids }
    val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") }; val tmdb = ids["tmdb"]; val mal = ids["mal"]?.toIntOrNull(); val ani = ids["anilist"]?.toIntOrNull()
    val read = t.read
    val agent = "User-Agent" to "StreamLah/${platform.version}"
    suspend fun once(key: String, ask: suspend () -> Score?): Score? {
        if (key in scoresAsked) return scoresAsked[key]
        val got = try { withTimeout(10_000) { withContext(Dispatchers.Default) { ask() } } } catch (e: TimeoutCancellationException) { return null } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
        scoresAsked[key] = got
        return got
    }
    return coroutineScope {
        listOf(
            async {
                if (read) null
                // A title from TMDB itself carries its score already.
                else if (t.source == TMDB) d.title.score?.takeIf { it > 0 }?.let { Score(Rater.Tmdb, percent(it)) }
                else if (imdb == null && tmdb == null) null
                else once("tmdb|$imdb|$tmdb|$film") { explore.scoreOf(imdb, tmdb, film)?.takeIf { it.second >= FEW }?.let { Score(Rater.Tmdb, percent(it.first)) } }
            },
            async {
                if (read || TrackerIds.trakt.isEmpty() || imdb == null && tmdb == null) null
                else once("trakt|$imdb|$tmdb|$film") {
                    val url = "https://api.trakt.tv/search/" + (if (imdb != null) "imdb/$imdb" else "tmdb/$tmdb") + "?type=" + (if (film) "movie" else "show") + "&extended=full"
                    val a = platform.send(url, mapOf("Content-Type" to "application/json", "trakt-api-version" to "2", "trakt-api-key" to TrackerIds.trakt, agent), null)
                    if (!a.ok) null else (lax.parseToJsonElement(a.text) as? JsonArray)?.firstOrNull().o()?.let { it[if (film) "movie" else "show"].o() }
                        ?.takeIf { (it.n("votes") ?: 0) >= FEW }?.d("rating")?.takeIf { it > 0 }?.let { Score(Rater.Trakt, percent(it)) }
                }
            },
            async {
                if (ani == null && mal == null) null
                else once("anilist|$ani|$mal|$read") {
                    val by = if (ani != null) "id:$ani" else "idMal:$mal"
                    val q = buildJsonObject { put("query", "{Media($by,type:${if (read) "MANGA" else "ANIME"}){averageScore}}") }.toString()
                    val a = platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json", agent), q)
                    if (!a.ok) null else lax.parseToJsonElement(a.text).o()?.get("data").o()?.get("Media").o().n("averageScore")?.takeIf { it > 0 }?.let { Score(Rater.AniList, "$it%") }
                }
            },
            async {
                if (mal == null || TrackerIds.mal.isEmpty()) null
                else once("mal|$mal|$read") {
                    val a = platform.send("https://api.myanimelist.net/v2/${if (read) "manga" else "anime"}/$mal?fields=mean,num_scoring_users", mapOf("X-MAL-CLIENT-ID" to TrackerIds.mal, agent), null)
                    val o = if (a.ok) lax.parseToJsonElement(a.text).o() else null
                    o.d("mean")?.takeIf { it > 0 && (o.n("num_scoring_users") ?: 0) >= FEW }?.let { m -> Score(Rater.Mal, ((m * 100).toInt() / 100.0).toString()) }
                }
            },
        ).awaitAll().filterNotNull()
    }
}

/** A title's scores in a row: each service's mark, then its score. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Scores(scores: List<Score>, modifier: Modifier = Modifier) {
    val type = LocalType.current
    // Each a small chip of its own.
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (s in scores) Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "${s.by.label} ${s.shown}" }.background(Ink.ivory.copy(alpha = .07f), RoundedCornerShape(9.dp)).padding(start = 5.dp, end = 9.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            when (s.by) {
                Rater.Tmdb -> Box(Modifier.height(18.dp).background(Color(0xFF0D253F), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp), Alignment.Center) {
                    Txt("TMDB", type.small.copy(color = Color(0xFF01B4E4), fontWeight = FontWeight.ExtraBold, fontSize = 10.sp, letterSpacing = .5.sp))
                }
                Rater.Trakt -> TrackerLogo(Tracker.Trakt, 18.dp)
                Rater.AniList -> TrackerLogo(Tracker.AniList, 18.dp)
                Rater.Mal -> TrackerLogo(Tracker.Mal, 18.dp)
            }
            Txt(s.shown, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold))
        }
    }
}

package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.*

/** A service people rate titles on, by its own name: Rotten Tomatoes twice, its critics' Tomatometer and its audience's Popcornmeter. */
enum class Rater(val label: String) {
    Imdb("IMDb"), Tomatoes("Rotten Tomatoes"), Popcorn("Popcornmeter"), Metacritic("Metacritic"), Tmdb("TMDB"), Trakt("Trakt"), Simkl("Simkl"), AniList("AniList"), Mal("MyAnimeList")
}

/**
 * A title's score on [by], written as that service writes it ("78%" on TMDB, Trakt, AniList and Rotten Tomatoes; "8.61" on
 * MyAnimeList; "6.7" on Simkl; "7.5/10" on IMDb; "74" on Metacritic), or nothing where only its page is known; [good] as Rotten Tomatoes says it (fresh, or rotten) and Metacritic
 * colours it; [page] its page there, opened from it.
 */
@Immutable data class Score(val by: Rater, val shown: String, val good: Boolean = true, val page: String? = null)

/** Fewer than this many votes say little: not shown. */
private const val FEW = 5
private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
private fun JsonElement?.o() = this as? JsonObject
private fun JsonObject?.d(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.n(k: String) = (this?.get(k) as? JsonPrimitive)?.intOrNull
private fun percent(of10: Double) = "${(of10 * 10).toInt()}%"
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** What each service said of a title, by its ids, kept while the app runs: a page opened again asks no one. */
private val scoresAsked = HashMap<String, Score?>()

/**
 * [d]'s scores on TMDB, Trakt, Simkl, AniList and MyAnimeList, each where it is known there by the ids its source gives (or those its
 * name was matched to) and has votes enough. Asked at once; one that fails or is slow leaves the others; never a failure.
 */
suspend fun Store.scoresOf(t: Title, d: Details, shown: (List<Score>) -> Unit = {}): List<Score> {
    if (t.type == "Live" || t.source == DIRECT || t.source == LIVE) return emptyList()
    // TMDB's own titles say which they are (a show from it has no episodes here); others, by their episodes.
    val film = if (t.source == TMDB) t.url.startsWith("movie/") else t.isFilm || d.episodes.isEmpty()
    val ids = if (t.explored) d.ids else try { idsOf(t, d, film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.ids }
    val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") }; val tmdb = ids["tmdb"]; val mal = ids["mal"]?.toIntOrNull(); val ani = ids["anilist"]?.toIntOrNull()
    val read = t.read
    val agent = "User-Agent" to "StreamLah/${platform.version}"
    suspend fun once(key: String, ask: suspend () -> Score?): Score? {
        if (key in scoresAsked) return scoresAsked[key]
        // Rotten Tomatoes' asks two in turn, Wikidata then its page: longer.
        val got = try { withTimeout(if (key.startsWith("tomatoes|")) 20_000 else 10_000) { withContext(Dispatchers.Default) { ask() } } } catch (e: TimeoutCancellationException) { return null } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
        scoresAsked[key] = got
        return got
    }
    val kind = if (film) "movie" else "tv"
    val tmdbPage = tmdb?.let { "https://www.themoviedb.org/$kind/$it" } ?: imdb?.let { "https://www.themoviedb.org/redirect?external_source=imdb_id&external_id=$it" }
    return coroutineScope {
        // Each part told as it comes, in the row's order ([shown]): the slowest (Rotten Tomatoes, two questions in turn) holds up none.
        val parts = ArrayList<Deferred<List<Score?>>>()
        val got = ArrayList<List<Score?>?>()
        fun tell() = shown(got.flatMap { it.orEmpty() }.filterNotNull())
        fun part(ask: suspend () -> List<Score?>) { val at = got.size; got += null; parts += async { ask().also { got[at] = it; tell() } } }
        fun one(ask: suspend () -> Score?) = part { listOf(ask()) }
        val ownOnce: Once = { k, ask -> once(k, ask) }
        // IMDb's and Metacritic's come in one answer: IMDb's first, Metacritic's after Rotten Tomatoes'.
        val fromImdb = async { if (read || imdb == null) listOf(null, null) else imdbScores(imdb, ownOnce) }
        part { listOf(fromImdb.await()[0]) }
        part { if (read || imdb == null) emptyList() else tomatoScores(imdb, ownOnce) }
        part { listOf(fromImdb.await()[1]) }
        listOf(
            async {
                if (read) null
                // A title from TMDB itself carries its score already.
                else if (t.source == TMDB) d.title.score?.takeIf { it > 0 }?.let { Score(Rater.Tmdb, percent(it), page = tmdbPage) }
                else if (imdb == null && tmdb == null) null
                else once("tmdb|$imdb|$tmdb|$film") { explore.scoreOf(imdb, tmdb, film)?.takeIf { it.second >= FEW }?.let { Score(Rater.Tmdb, percent(it.first), page = tmdbPage) } }
            },
            async {
                if (read || TrackerIds.trakt.isEmpty() || imdb == null && tmdb == null) null
                else once("trakt|$imdb|$tmdb|$film") {
                    val url = "https://api.trakt.tv/search/" + (if (imdb != null) "imdb/$imdb" else "tmdb/$tmdb") + "?type=" + (if (film) "movie" else "show") + "&extended=full"
                    val a = platform.send(url, mapOf("Content-Type" to "application/json", "trakt-api-version" to "2", "trakt-api-key" to TrackerIds.trakt, agent), null)
                    if (!a.ok) null else (lax.parseToJsonElement(a.text) as? JsonArray)?.firstOrNull().o()?.let { it[if (film) "movie" else "show"].o() }
                        ?.takeIf { (it.n("votes") ?: 0) >= FEW }?.let { o ->
                            val slug = (o["ids"].o()?.get("slug") as? JsonPrimitive)?.contentOrNull
                            o.d("rating")?.takeIf { it > 0 }?.let { Score(Rater.Trakt, percent(it), page = slug?.let { "https://trakt.tv/${if (film) "movies" else "shows"}/$it" }) }
                        }
                }
            },
            async {
                val by = if (read) null else simklBy(ids, film); val at = explore.catalogs.simklPage(t)
                if (by == null && at == null) null
                else (if (at == null && Tracker.Simkl !in trackers.logins) null else once("simkl|${at ?: by}") { trackers.simklScore(platform, by, at) })
                    // Without its score, a way to its page there all the same.
                    ?: Score(Rater.Simkl, "", page = at ?: trackers.simklLink(by!!))
            },
            async {
                if (ani == null && mal == null) null
                else once("anilist|$ani|$mal|$read") {
                    val by = if (ani != null) "id:$ani" else "idMal:$mal"
                    val q = buildJsonObject { put("query", "{Media($by,type:${if (read) "MANGA" else "ANIME"}){id averageScore}}") }.toString()
                    val a = platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json", agent), q)
                    val m = if (!a.ok) null else lax.parseToJsonElement(a.text).o()?.get("data").o()?.get("Media").o()
                    m.n("averageScore")?.takeIf { it > 0 }?.let { Score(Rater.AniList, "$it%", page = m.n("id")?.let { id -> "https://anilist.co/${if (read) "manga" else "anime"}/$id" }) }
                }
            },
            async {
                if (mal == null || TrackerIds.mal.isEmpty()) null
                else once("mal|$mal|$read") {
                    val a = platform.send("https://api.myanimelist.net/v2/${if (read) "manga" else "anime"}/$mal?fields=mean,num_scoring_users", mapOf("X-MAL-CLIENT-ID" to TrackerIds.mal, agent), null)
                    val o = if (a.ok) lax.parseToJsonElement(a.text).o() else null
                    o.d("mean")?.takeIf { it > 0 && (o.n("num_scoring_users") ?: 0) >= FEW }?.let { m -> Score(Rater.Mal, ((m * 100).toInt() / 100.0).toString(), page = "https://myanimelist.net/${if (read) "manga" else "anime"}/$mal") }
                }
            },
        ).forEach { a -> one { a.await() } }
        parts.awaitAll().flatten().filterNotNull()
    }
}

/** What Simkl knows a title by: an anime's own number first (its IMDb one is the whole show's), and TMDB's with its kind, as a film and a show can have the same one there. */
internal fun simklBy(ids: Map<String, String>, film: Boolean): String? = ids["mal"]?.toIntOrNull()?.let { "mal=$it" } ?: ids["anilist"]?.toIntOrNull()?.let { "anilist=$it" }
    ?: ids["imdb"]?.takeIf { Regex("tt\\d+").matches(it) }?.let { "imdb=$it" } ?: ids["tmdb"]?.toIntOrNull()?.let { "tmdb=$it&type=${if (film) "movie" else "show"}" }

/**
 * The way to a title's page on Simkl, followed only when a person opens it. Never asked by the app itself as a page opens: Simkl
 * shuts out an app that asks this more than some thousand times a day, from everything (its lists and sign-ins too).
 */
internal fun Trackers.simklLink(by: String) = "https://api.simkl.com/redirect?to=simkl&$by&$simklName"

/**
 * Simkl's score of a title, with its page there. Which title it is there: by [at], its page, where Simkl's own catalog brought it,
 * else asked by [by] in the name of the person signed in (Simkl answers no one else). The score itself is open to all and not
 * counted. Null where it has none; fails where it couldn't be asked, to be asked again.
 */
internal suspend fun Trackers.simklScore(platform: Platform, by: String?, at: String?): Score? {
    val (kind, id) = at?.let { Regex("simkl\\.com/(movies|tv|anime)/(\\d+)").find(it) }?.let { it.groupValues[1] to it.groupValues[2] } ?: run {
        val a = ask(Tracker.Simkl, "https://api.simkl.com/search/id?$simklName&${by ?: return null}", null)?.takeIf { it.ok } ?: error("Simkl didn't answer")
        val first = (lax.parseToJsonElement(a.text) as? JsonArray)?.firstOrNull().o() ?: return null
        val n = first["ids"].o().let { it.n("simkl") ?: it.n("simkl_id") } ?: return null
        when ((first["type"] as? JsonPrimitive)?.contentOrNull) { "movie" -> "movies"; "anime" -> "anime"; else -> "tv" } to "$n"
    }
    val a = platform.send("https://api.simkl.com/$kind/$id?$simklName", mapOf("User-Agent" to "StreamLah/${platform.version}"), null)
    if (!a.ok) error("Simkl didn't answer")
    val s = lax.parseToJsonElement(a.text).o()?.get("ratings").o()?.get("simkl").o()
    return Score(Rater.Simkl, s.d("rating")?.takeIf { it > 0 && (s.n("votes") ?: 0) >= FEW }?.toString().orEmpty(), page = at ?: "https://simkl.com/$kind/$id")
}

/** What [once] keeps: a score asked of a service by a key of its own, kept while the app runs. */
private typealias Once = suspend (String, suspend () -> Score?) -> Score?

/** IMDb's score of [imdb] and Metacritic's, from one question to IMDb: [IMDb, Metacritic], each null where it has none. */
private suspend fun Store.imdbScores(imdb: String, once: Once): List<Score?> {
    val got = HashMap<Rater, Score?>()
    suspend fun ask() {
        val q = buildJsonObject { put("query", "{ title(id: \"$imdb\") { ratingsSummary { aggregateRating voteCount } metacritic { metascore { score } url } } }") }.toString()
        val a = platform.send("https://caching.graphql.imdb.com/", mapOf("Content-Type" to "application/json", "x-imdb-client-name" to "imdb-web-next-localized"), q)
        val t = if (a.ok) lax.parseToJsonElement(a.text).o()?.get("data").o()?.get("title").o() else null
        val r = t?.get("ratingsSummary").o()
        got[Rater.Imdb] = r.d("aggregateRating")?.takeIf { it > 0 && (r.n("voteCount") ?: 0) >= FEW }?.let { Score(Rater.Imdb, "$it/10", page = "https://www.imdb.com/title/$imdb/") }
        val m = t?.get("metacritic").o()
        got[Rater.Metacritic] = m?.get("metascore").o().n("score")?.takeIf { it > 0 }?.let {
            Score(Rater.Metacritic, "$it", it >= 61, (m?.get("url") as? JsonPrimitive)?.contentOrNull?.substringBefore('?')?.takeIf { u -> u.startsWith("https://www.metacritic.com/") })
        }
    }
    // One question to IMDb gives both: the second waits on the first.
    val first = once("imdb|$imdb") { ask(); got[Rater.Imdb] }
    return listOf(first, once("metacritic|$imdb") { if (got.isEmpty()) ask(); got[Rater.Metacritic] })
}

/**
 * Rotten Tomatoes' Tomatometer and Popcornmeter of [imdb]: its page found by Wikidata, which keeps each title's IMDb and Rotten
 * Tomatoes ids, and the scores read from that page. [Tomatometer, Popcornmeter], each null where it has none.
 */
private suspend fun Store.tomatoScores(imdb: String, once: Once): List<Score?> {
    val agent = "User-Agent" to "StreamLah/${platform.version}"
    var popcorn: List<Score?>? = null
    val critics = once("tomatoes|$imdb") {
        val sparql = "SELECT ?rt WHERE { ?i wdt:P345 \"$imdb\"; wdt:P1258 ?rt } LIMIT 1"
        val w = platform.send("https://query.wikidata.org/sparql?format=json&query=${enc(sparql)}", mapOf("Accept" to "application/sparql-results+json", agent), null)
        val id = if (!w.ok) null else (lax.parseToJsonElement(w.text).o()?.get("results").o()?.get("bindings") as? JsonArray)?.firstOrNull().o()?.get("rt").o()
            ?.let { (it["value"] as? JsonPrimitive)?.contentOrNull }
        val path = id?.trim('/')?.takeIf { Regex("(m|tv)/[\\w-]+(/s\\d+)?").matches(it) } ?: return@once null
        val page = "https://www.rottentomatoes.com/$path"
        val a = platform.send(page, mapOf("User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"), null)
        val card = if (!a.ok) null else Regex("<script[^>]*id=\"media-scorecard-json\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(a.text)?.groupValues?.get(1)
        val o = card?.let { runCatching { lax.parseToJsonElement(it).o() }.getOrNull() }
        // Its reviews' page where it names one (a film's), else the title's page.
        fun scoreOf(k: String, by: Rater) = o?.get(k).o()?.let { s ->
            val shown = (s["scorePercent"] as? JsonPrimitive)?.contentOrNull?.takeIf { Regex("\\d{1,3}%").matches(it) } ?: return@let null
            Score(by, shown, (s["sentiment"] as? JsonPrimitive)?.contentOrNull != "NEGATIVE", (s["reviewsPageUrl"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("/") }?.let { "https://www.rottentomatoes.com$it" } ?: page)
        }
        popcorn = listOf(scoreOf("audienceScore", Rater.Popcorn))
        scoreOf("criticsScore", Rater.Tomatoes)
    }
    // Kept with the Tomatometer, as it came in the same answer (here, on the thread the rest are kept on): never without it, so a page
    // that took too long asks again for both.
    popcorn?.let { if ("tomatoes|$imdb" in scoresAsked) scoresAsked["popcorn|$imdb"] = it[0] }
    return listOf(critics, scoresAsked["popcorn|$imdb"])
}

// Rotten Tomatoes' tomato and Metacritic's mark, from Simple Icons 16.40.0 (CC0-1.0; https://simpleicons.org), as the trackers' are:
// their owners' trademarks, shown to say which service is meant. The rotten splat and the popcorn are drawn here.
private fun mark(d: String) = ImageVector.Builder("mark", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.White))
}.build()
private val tomato by lazy { mark("M5.866 0L4.335 1.262l2.082 1.8c-2.629-.989-4.842 1.4-5.012 2.338 1.384-.323 2.24-.422 3.344-.335-7.042 4.634-4.978 13.148-1.434 16.094 5.784 4.612 13.77 3.202 17.91-1.316C27.26 13.363 22.993.65 10.86 2.766c.107-1.17.633-1.503 1.243-1.602-.89-1.493-3.67-.734-4.556 1.374C7.52 2.602 5.866 0 5.866 0zM4.422 7.217H6.9c2.673 0 2.898.012 3.55.202 1.06.307 1.868.973 2.313 1.904.05.106.092.206.13.305l7.623.008.027 2.912-2.745-.024v7.549l-2.982-.016v-7.522l-2.127.016a2.92 2.92 0 0 1-1.056 1.134c-.287.176-.3.19-.254.264.127.2 2.125 3.642 2.125 3.659l-3.39.019-2.013-3.376c-.034-.047-.122-.068-.344-.084l-.297-.02.037 3.48-3.075-.038zm3.016 2.288l.024.338c.014.186.024.729.024 1.206v.867l.582-.025c.32-.013.695-.049.833-.078.694-.146 1.048-.478 1.087-1.018.027-.378-.063-.636-.303-.87-.318-.309-.761-.416-1.733-.418Z") }
private val metacritic by lazy { mark("M11.99 0A12 12 0 1 0 24 12v-.014A12 12 0 0 0 11.99 0Zm-.055 2.564a9.399 9.399 0 0 1 9.407 9.389v.01a9.399 9.399 0 1 1-9.408-9.399Zm-1.61 17.198 2.046-2.046-3.94-3.94c-.165-.166-.345-.373-.442-.608-.221-.47-.318-1.203.221-1.742.664-.664 1.548-.387 2.406.47l3.788 3.788 2.046-2.046-3.954-3.954a2.48 2.48 0 0 1-.456-.622c-.263-.539-.25-1.216.235-1.7.677-.678 1.562-.429 2.544.553l3.677 3.677 2.046-2.046-3.982-3.982c-2.018-2.018-3.912-1.949-5.212-.65-.498.499-.802 1.024-.954 1.618a4.026 4.026 0 0 0-.055 1.686l-.027.028c-.996-.414-2.13-.166-3 .705-1.162 1.161-1.12 2.392-.982 3.11l-.042.043-1.009-.816-1.77 1.77a64.1 64.1 0 0 1 2.213 2.1z") }

/** Rotten Tomatoes' red, its rotten green, and Metacritic's green, yellow and red. */
private val tomatoRed = Color(0xFFFA320A); private val rottenGreen = Color(0xFF0AC855)
private fun metaHue(score: Int) = Color(if (score >= 61) 0xFF00CE7A else if (score >= 40) 0xFFFFBD3F else 0xFFFF6874)

/** A service's mark for [s], [size] high. */
@Composable
internal fun RaterMark(s: Score, size: Dp) {
    val type = LocalType.current
    when (s.by) {
        Rater.Imdb -> Box(Modifier.height(size).background(Color(0xFFF5C518), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp), Alignment.Center) {
            Txt("IMDb", type.small.copy(color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.sp, letterSpacing = (-.2).sp))
        }
        Rater.Tomatoes -> if (s.good) Icon(tomato, size, tomatoRed) else Splat(size)
        Rater.Popcorn -> Popcorn(size, s.good)
        Rater.Metacritic -> Box(Modifier.size(size).background(metaHue(s.shown.toIntOrNull() ?: 0), RoundedCornerShape(4.dp)), Alignment.Center) { Icon(metacritic, size * .72f, Color(0xFF1A1A1A)) }
        Rater.Tmdb -> Box(Modifier.height(size).background(Color(0xFF0D253F), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp), Alignment.Center) {
            Txt("TMDB", type.small.copy(color = Color(0xFF01B4E4), fontWeight = FontWeight.ExtraBold, fontSize = 10.sp, letterSpacing = .5.sp))
        }
        Rater.Trakt -> TrackerLogo(Tracker.Trakt, size)
        Rater.Simkl -> TrackerLogo(Tracker.Simkl, size)
        Rater.AniList -> TrackerLogo(Tracker.AniList, size)
        Rater.Mal -> TrackerLogo(Tracker.Mal, size)
    }
}

/** Rotten Tomatoes' rotten mark: a green splat, a blob with drops around it. */
@Composable
private fun Splat(size: Dp) = Canvas(Modifier.size(size)) {
    val u = this.size.minDimension / 24f
    val c = Offset(12f * u, 12.5f * u)
    drawCircle(rottenGreen, 6.2f * u, c)
    for (i in 0 until 7) {
        val a = (i * 51.4f + 10f) * (PI.toFloat() / 180f)
        val far = if (i % 2 == 0) 9f else 8f
        drawLine(rottenGreen, c, c + Offset(cos(a) * far * u, sin(a) * far * u), 3.4f * u, StrokeCap.Round)
        drawCircle(rottenGreen, (if (i % 2 == 0) 2.3f else 1.8f) * u, c + Offset(cos(a) * far * u, sin(a) * far * u))
    }
}

/** Rotten Tomatoes' audience mark: a striped bucket of popcorn, tipped over where the audience didn't like it. */
@Composable
private fun Popcorn(size: Dp, good: Boolean) = Canvas(Modifier.size(size)) {
    val u = this.size.minDimension / 24f
    rotate(if (good) 0f else -100f, Offset(12f * u, 14f * u)) {
        // The popcorn above it: four puffs.
        val corn = if (good) Color(0xFFFFE8A3) else Color(0xFFFFE8A3).copy(alpha = .9f)
        for ((x, y, r) in listOf(Triple(7.5f, 7.2f, 3.4f), Triple(12f, 5.6f, 3.8f), Triple(16.5f, 7.2f, 3.4f), Triple(12f, 8.6f, 3.2f))) drawCircle(corn, r * u, Offset(x * u, y * u))
        // The bucket: narrower at its foot, red and white stripes.
        val bucket = Path().apply { moveTo(4f * u, 9f * u); lineTo(20f * u, 9f * u); lineTo(17.6f * u, 22.5f * u); lineTo(6.4f * u, 22.5f * u); close() }
        clipPath(bucket) {
            drawRect(Color.White, Offset(0f, 9f * u), Size(24f * u, 14f * u))
            for (x in listOf(4f, 10.2f, 16.4f)) drawRect(tomatoRed, Offset(x * u, 9f * u), Size(3.4f * u, 14f * u))
        }
    }
}

/**
 * A title's scores in a row: each service's mark, then its score (its name where only its page is known); one with a page there opens it ([open]). As the scores come one
 * by one, each comes in softly (it fades in and grows to its size) and the row makes room for it smoothly; at once where graphics
 * are light.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Scores(scores: List<Score>, modifier: Modifier = Modifier, open: ((Score) -> Unit)? = null) {
    val type = LocalType.current
    val still = LocalStore.current.light
    // Each a small chip of its own. The row itself comes in as the page's other late parts do ([ArrivingPart], where it is put).
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (s in scores) key(s.by, s.shown) {
            val come = remember { Animatable(if (still) 1f else 0f) }
            LaunchedEffect(Unit) { come.animateTo(1f, tween(360, easing = FastOutSlowInEasing)) }
            val opens = open != null && s.page != null
            // Its place widens as it comes, so the scores after it slide along rather than jump; it grows with its place, from its middle, never over its neighbours.
            Row(Modifier.layout { m, c -> val p = m.measure(c); val w = (p.width * come.value).roundToInt(); layout(w, p.height) { p.placeRelative((w - p.width) / 2, 0) } }
                .graphicsLayer { alpha = come.value; scaleX = come.value; scaleY = come.value }
                .semantics(mergeDescendants = true) { contentDescription = "${s.by.label} ${s.shown}".trim() }
                .then(if (opens) Modifier.pressable(9.dp) { open(s) } else Modifier)
                .background(Ink.ivory.copy(alpha = .07f), RoundedCornerShape(9.dp)).padding(start = 5.dp, end = 9.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                RaterMark(s, 18.dp)
                // One known there without a score says whose page it opens.
                Txt(s.shown.ifEmpty { s.by.label }, type.small.copy(color = if (s.by == Rater.Metacritic) Ink.said(metaHue(s.shown.toIntOrNull() ?: 0)) else Ink.ivory, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

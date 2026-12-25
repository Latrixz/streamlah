package com.streamlah

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

/**
 * A trailer, played as a title of its own (never in Keep watching, told to no tracker). Its data says where it is:
 * "imdb:vi…" (IMDb's video), "yt:…" (YouTube's), or a video's address.
 */
const val TRAILER = "trailer/Trailer"
val Title.trailer get() = source == TRAILER
/** Before a kept trailer's data: a scene dubbed, not a trailer ([TrailerFound.clip]). */
internal const val CLIP = "clip|"

/** The title [t]'s trailer, as a title to play. */
fun trailerTitle(t: Title): Title = Title(t.name, t.url, TRAILER, t.poster, t.posterHeaders, t.type, t.year)

/** The 11 letters of a YouTube video in its address, however it is written. */
fun youTubeId(url: String): String? =
    Regex("(?:youtu\\.be/|youtube(?:-nocookie)?\\.com/(?:.*[?&]v=|v/|embed/|shorts/|live/))([\\w-]{11})").find(url)?.groupValues?.get(1)

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

/** Trailers' videos: IMDb's (up to 1080p) and YouTube's (an HD stream where it gives one, else 360p), found and made playable. */
class Trailers(private val platform: Platform) {
    private suspend fun post(url: String, headers: Map<String, String>, body: String): JsonObject? = try {
        val a = withTimeout(15_000) { platform.send(url, headers + ("Content-Type" to "application/json"), body) }
        if (a.ok) withContext(Dispatchers.Default) { lax.parseToJsonElement(a.text).jsonObject } else null
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    private suspend fun imdb(query: String) = post("https://caching.graphql.imdb.com/", mapOf("x-imdb-client-name" to "imdb-web-next-localized"), buildJsonObject { put("query", query) }.toString())?.o("data")

    /** The IMDb video of [imdb]'s trailer: its latest, else the first of its videos that is one. */
    suspend fun imdbVideo(imdb: String): String? {
        if (!Regex("tt\\d+").matches(imdb)) return null
        val t = imdb("{ title(id: \"$imdb\") { latestTrailer { id } primaryVideos(first: 10) { edges { node { id contentType { id } } } } } }")?.o("title") ?: return null
        return t.o("latestTrailer")?.s("id") ?: t.o("primaryVideos")?.all("edges")?.mapNotNull { it.o("node") }?.firstOrNull { it.o("contentType")?.s("id")?.endsWith(".trailer") == true }?.s("id")
    }

    /**
     * What IMDb's parents guide says of [imdb] (a film's or a show's id): each kind of thing in it (its id: NUDITY, VIOLENCE, PROFANITY,
     * ALCOHOL, FRIGHTENING) with how much, 1 mild, 2 moderate, 3 severe, in IMDb's order; those it has none of left out. Empty where
     * nobody has said, null where IMDb didn't answer.
     */
    suspend fun advice(imdb: String): List<Pair<String, Int>>? {
        if (!Regex("tt\\d+").matches(imdb)) return emptyList()
        val g = imdb("{ title(id: \"$imdb\") { parentsGuide { categories { category { id } severity { id } } } } }")?.o("title") ?: return null
        return g.o("parentsGuide")?.all("categories").orEmpty().mapNotNull { c ->
            val kind = c.o("category")?.s("id") ?: return@mapNotNull null
            val much = when (c.o("severity")?.s("id")) { "mildVotes" -> 1; "moderateVotes" -> 2; "severeVotes" -> 3; else -> return@mapNotNull null }
            kind to much
        }
    }

    /** An IMDb video's files: each size of it, and the stream that changes size with the connection. */
    private suspend fun imdbStreams(video: String): List<Stream> {
        if (!Regex("vi\\d+").matches(video)) return emptyList()
        return imdb("{ video(id: \"$video\") { playbackURLs { url videoMimeType videoDefinition } } }")?.o("video")?.all("playbackURLs").orEmpty().mapNotNull { p ->
            val url = p.s("url") ?: return@mapNotNull null
            val size = p.s("videoDefinition")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() ?: if (it == "DEF_SD") 240 else 0 } ?: 0
            if (p.s("videoMimeType") == "M3U8") Stream("IMDb", url, 0, "M3U8", emptyMap(), false) else Stream(if (size > 0) "IMDb ${size}p" else "IMDb", url, size, "VIDEO", emptyMap(), false)
        }
    }

    private suspend fun youTubePlayer(id: String, client: JsonObject, agent: String) =
        post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", mapOf("User-Agent" to agent), buildJsonObject { put("videoId", id); putJsonObject("context") { put("client", client) } }.toString())

    /**
     * A YouTube video as it plays without signing in: the HD stream its iPhone app is given where there is one, and the
     * 360p file with its sound (the larger files come without sound, and stop after their first part).
     */
    private suspend fun youTubeStreams(id: String): List<Stream> {
        if (!Regex("[\\w-]{11}").matches(id)) return emptyList()
        val out = ArrayList<Stream>()
        val ios = youTubePlayer(id, buildJsonObject { put("clientName", "IOS"); put("clientVersion", "20.10.4"); put("deviceModel", "iPhone16,2"); put("osName", "iPhone"); put("osVersion", "18.3.2.22D82"); put("hl", "en") },
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)")?.o("streamingData")
        // Counted as 1080 so that it comes before the small file; the player holds it to the size set.
        ios?.s("hlsManifestUrl")?.let { out += Stream("YouTube", it, 1080, "M3U8", emptyMap(), false) }
        fun small(o: JsonObject?) = o?.o("streamingData")?.all("formats")?.firstOrNull { (it["itag"] as? JsonPrimitive)?.intOrNull == 18 && it.s("url") != null }?.s("url")
        val file = small(ios?.let { JsonObject(mapOf("streamingData" to it)) })
            ?: small(youTubePlayer(id, buildJsonObject { put("clientName", "ANDROID_VR"); put("clientVersion", "1.62.27"); put("deviceModel", "Quest 3"); put("androidSdkVersion", 32); put("osName", "Android"); put("osVersion", "12L"); put("hl", "en") },
                "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"))
            ?: small(youTubePlayer(id, buildJsonObject { put("clientName", "ANDROID"); put("clientVersion", "20.10.38"); put("androidSdkVersion", 34); put("osName", "Android"); put("osVersion", "14"); put("hl", "en") },
                "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"))
        file?.let { out += Stream("YouTube 360p", it, 360, "VIDEO", emptyMap(), false) }
        return out
    }

    /**
     * The trailer YouTube finds for [name]: the first of its answers whose name has the title's and says it is a trailer or
     * a teaser, no longer than five minutes. None where nothing is that sure.
     */
    suspend fun youTubeSearch(name: String, year: Int?, anime: Boolean): String? {
        val plain = plainName(name)
        if (plain.isEmpty()) return null
        val o = search(listOfNotNull(name, year?.toString(), if (anime) "PV" else "trailer").joinToString(" ")) ?: return null
        return videosIn(o).firstOrNull { (_, title, seconds) -> plainName(title).contains(plain) && trailerWords.containsMatchIn(title) && (seconds == null || seconds in 15..300) }?.first
    }

    /**
     * [name]'s trailer dubbed into [language] (issue 37), as YouTube finds it: the first of its answers whose name has the title's,
     * says it is a trailer and says the language ([languagesOf]' words for it, as in English and as it writes itself: Hindi, हिंदी),
     * no longer than five minutes. [clip]: a scene of it dubbed instead, to hear the dubbing, up to six minutes; never a whole film.
     */
    suspend fun youTubeDubbed(name: String, year: Int?, language: String, clip: Boolean): String? {
        val plain = plainName(name)
        // Not its short codes ("hi", "hin"), which are words of their own too.
        val said = languagesOf[language].orEmpty().filter { it.length > 3 || it.any { c -> c.code > 127 } }.map { it.lowercase() }.toSet() + language.lowercase()
        if (plain.isEmpty()) return null
        val o = search(listOfNotNull(name, year?.toString().takeIf { !clip }, language, if (clip) "dubbed scene" else "trailer").joinToString(" ")) ?: return null
        return videosIn(o).firstOrNull { (_, title, seconds) ->
            plainName(title).contains(plain) && saysOneOf(title, said) && !wholeWords.containsMatchIn(title) &&
                if (clip) seconds == null || seconds in 20..360 else trailerWords.containsMatchIn(title) && (seconds == null || seconds in 15..300)
        }?.first
    }
    /** [title] has one of [words]: as a word of its own where it is written in Latin letters ("Hindi" in "Hindi Dubbed", not "Malay" in "Malayalam"); anywhere in it where not (中文 in 中文配音). */
    private fun saysOneOf(title: String, words: Set<String>): Boolean {
        val low = title.lowercase(); val own = low.split(Regex("[^\\p{L}\\p{M}]+")).toSet()
        return words.any { w -> if (w.all { it.code < 128 }) w in own else w in low }
    }
    private val wholeWords = Regex("(?i)full movie|full film|full episode|complete movie|पूरी फिल्म|फुल मूवी")
    private suspend fun search(words: String) = post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", emptyMap(), buildJsonObject {
        put("query", words); putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20250101.00.00"); put("hl", "en") } }
    }.toString())
    private val trailerWords = Regex("(?i)trailer|teaser|\\bpv\\b|\\bcm\\b|preview|予告|预告|預告|예고|ตัวอย่าง|tráiler|bande[- ]annonce|fragman|трейлер")
    private fun plainName(x: String) = x.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }
    /** Each video in a search's answer: its id, name and length in seconds. */
    private fun videosIn(e: JsonElement): List<Triple<String, String, Int?>> {
        val out = ArrayList<Triple<String, String, Int?>>()
        fun walk(x: JsonElement, depth: Int) {
            if (depth > 30 || out.size >= 20) return
            when (x) {
                is JsonObject -> {
                    val v = x.o("videoRenderer")
                    if (v != null) {
                        val id = v.s("videoId"); val title = v.o("title")?.all("runs")?.joinToString("") { it.s("text").orEmpty() }
                        val length = v.o("lengthText")?.s("simpleText")?.split(':')?.mapNotNull { it.toIntOrNull() }?.fold(0) { a, b -> a * 60 + b }
                        if (id != null && title != null) out += Triple(id, title, length)
                    } else x.values.forEach { walk(it, depth + 1) }
                }
                is JsonArray -> x.forEach { walk(it, depth + 1) }
                else -> {}
            }
        }
        walk(e, 0)
        return out
    }

    /** What a trailer's data plays. */
    suspend fun streams(data: String): Streams = when {
        data.startsWith("imdb:") -> Streams(imdbStreams(data.removePrefix("imdb:")), emptyList())
        data.startsWith("yt:") -> Streams(youTubeStreams(data.removePrefix("yt:")), emptyList())
        else -> directStreams(data)
    }
}

/**
 * How a trailer was looked for: found to play ([data] and its [streams], [at] that time), or only a page to open ([page]), or neither.
 * [lang]: dubbed into this language ([languagesOf]' name), not the title's own; [clip]: a scene of it so, where it had no trailer.
 */
class TrailerFound(val data: String?, val streams: Streams?, val page: String?, val at: Long = 0, val lang: String? = null, val clip: Boolean = false)

/** What [f] is called in the player: Trailer, Trailer in Hindi, Clip in Hindi. */
fun trailerName(f: TrailerFound) = f.lang?.let { if (f.clip) tr("Clip in {1}", tr(it)) else tr("Trailer in {1}", tr(it)) } ?: tr("Trailer")

/** Plays [f], [t]'s trailer, in the player from [startMs]: as its button does, and its picture's Fullscreen. */
fun playTrailer(t: Title, d: Details?, f: TrailerFound, nav: Nav, startMs: Long = 0) {
    val data = f.data ?: return
    nav.push(Screen.Play(trailerTitle(t).copy(url = data), listOf(Episode(trailerName(f), null, null, data, null, null, null)), 0, startMs, d?.background))
}

/**
 * Plays the title's trailer here: IMDb's, else the one its source, TMDB, AniList or Cinemeta names on YouTube, else what
 * YouTube finds for its name. One that only YouTube's own page plays opens there (a television shows its address).
 * Looked for as the page opens: there is no button until there is a trailer, and none for a title that has none.
 * [round]: its icon alone in a circle, as the buttons beside it on a phone's title page.
 */
@Composable
fun TrailerButton(t: Title, d: Details?, nav: Nav, modifier: Modifier = Modifier) {
    val (_, go) = rememberTrailer(t, d, nav)
    if (go != null) Button(tr("Trailer"), Icons.film, modifier = modifier) { go() }
}

/** Whether [t]'s trailer is still looked for, and what plays it once one is found. */
@Composable
fun rememberTrailer(t: Title, d: Details?, nav: Nav): Pair<Boolean, (() -> Unit)?> {
    val store = LocalStore.current
    // In the person's sound language where one is found and wanted (issue 37): as its picture's switch was left.
    val found by produceState<Pair<Boolean, TrailerFound?>>(true to null, t.key, d != null, store.prefs.trailer.dubbed) { if (d != null) value = false to store.trailerChosen(t, d) }
    val f = found.second; val data = f?.data; val page = f?.page
    if (f == null || data == null && page == null) return found.first to null
    return false to {
        if (data != null) playTrailer(t, d, f, nav)
        else if (page != null && (store.platform.isTv || !store.platform.openPage(page))) nav.link = tr("Trailer") to page
    }
}

/**
 * A title page's trailer in its picture: [showing] once its picture is there (the page's own fades), [muted] until its button is pressed.
 * [dubbed]: in the person's sound language rather than the title's own, where one is found ([dub]); [playing], the one that plays;
 * [full], to play it in the player from where it is (its Fullscreen button), once it plays.
 */
@Stable class Hero(val quiet: Boolean = true, dubbed: Boolean = true) {
    var showing by mutableStateOf(false); var muted by mutableStateOf(quiet)
    var dubbed by mutableStateOf(dubbed)
    var dub by mutableStateOf<TrailerFound?>(null); var playing by mutableStateOf<TrailerFound?>(null)
    var full by mutableStateOf<((Nav) -> Unit)?>(null)
}

/**
 * [t]'s trailer, without sound unless set to start with it, where the setting has it so: found the seconds set after its page opens (not on mobile data, on a
 * device short of memory, or where there is no quiet player), and faded in once its picture shows. It plays each time the page opens, and goes when the page does.
 * In the person's sound language where one is found and wanted (issue 37: [Store.dubbedTrailer]), else its own; the one in that language looked for still while
 * its own plays, for [HeroKeys]' switch.
 */
@Composable
fun HeroTrailer(t: Title, d: Details?, hero: Hero, modifier: Modifier, most: Int = 720, seen: () -> Boolean = { true }) {
    val store = LocalStore.current
    val on = store.prefs.heroTrailers && d != null && !t.read && t.type != "Live" && t.source != DIRECT && t.source != LIVE && !store.platform.lowMemory
    var found by remember(t.key) { mutableStateOf<List<Stream>?>(null) }
    var waited by remember(t.key) { mutableStateOf(false) }
    LaunchedEffect(t.key, on, hero.dubbed) {
        if (!on) return@LaunchedEffect
        if (!waited) { delay(store.prefs.trailerWait * 1000L); waited = true }
        if (store.platform.metered) return@LaunchedEffect
        val dub = store.trailerLanguage()?.let { store.trailerSoon(t, d, it) }
        suspend fun play(f: TrailerFound): Boolean {
            val links = try { store.trailerStreams(f)?.links?.takeIf { it.isNotEmpty() } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return false
            hero.playing = f; found = links; return true
        }
        val dubbed = try { dub?.await()?.takeIf { it.data != null } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }.takeIf { hero.dubbed }
        if (dubbed != null) { if (play(dubbed)) { hero.dub = dubbed; return@LaunchedEffect } }
        if (!play(store.trailerSoon(t, d).await())) return@LaunchedEffect
        // Its own plays; the one in the person's language, where there is one, for the switch.
        hero.dub = try { dub?.await()?.takeIf { it.data != null } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
    val links = found
    if (!on || links == null) return
    val player = store.platform.rememberPreview() ?: return
    LaunchedEffect(player, links) { player.mute(hero.muted); player.open(ranked(links, most).first(), emptyList(), 0, false, most, links) }
    // Scrolled out of sight, it waits, and goes on from where it was when it is back.
    LaunchedEffect(player) {
        var held = false
        snapshotFlow { seen() }.collect { s -> if (!s) { if (!player.ended) { player.pause(); held = true } } else if (held) { held = false; if (!player.playing && !player.ended) player.toggle() } }
    }
    LaunchedEffect(player, hero.muted) { player.mute(hero.muted) }
    LaunchedEffect(player) { snapshotFlow { player.showing && !player.ended && player.failure == null }.collect { hero.showing = it } }
    // Fullscreen: the player goes on from where it is here, with its sound.
    DisposableEffect(player) { hero.full = { nav -> hero.playing?.let { f -> val at = if (player.ended) 0L else player.positionMs; player.pause(); playTrailer(t, d, f, nav, at) } }; onDispose { hero.full = null } }
    DisposableEffect(player) { onDispose { hero.showing = false; hero.muted = hero.quiet; player.release() } }
    val seen by animateFloatAsState(if (hero.showing) 1f else 0f, tween(700))
    store.platform.Video(player, modifier.graphicsLayer { alpha = seen })
}

/**
 * Sound on or off for a page's trailer, while it shows. [inRow]: as the round buttons beside it in a row of a television's
 * page, where a remote reaches it; [gone] is told when it goes as it has the focus, for the focus to go elsewhere.
 */
@Composable
fun HeroSound(hero: Hero, modifier: Modifier = Modifier, inRow: Boolean = false, gone: suspend () -> Unit = {}) {
    if (!hero.showing) return
    HeroKey(if (hero.muted) Icons.mute else Icons.sound, if (hero.muted) tr("Unmute") else tr("Mute"), modifier, inRow, gone) { hero.muted = !hero.muted }
}

/** One of the round buttons of a page's trailer ([HeroSound], its Fullscreen), as [HeroSound] says. */
@Composable
private fun HeroKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, modifier: Modifier, inRow: Boolean, gone: suspend () -> Unit, press: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // Past the page's own scope, which goes with it.
    DisposableEffect(Unit) { onDispose { if (focused) kotlinx.coroutines.MainScope().launch { gone() } } }
    val r = if (inRow) 24.dp else 20.dp
    androidx.compose.foundation.layout.Box(modifier.onFocusChanged { focused = it.hasFocus }.semantics { contentDescription = said }.pressable(r) { press() }.size(r * 2).background(if (inRow) Ink.raised else Ink.base.copy(alpha = .55f), RoundedCornerShape(r)), Alignment.Center) {
        Icon(icon, if (inRow) 20.dp else 18.dp, Ink.ivory)
    }
}

/** Fullscreen for a page's trailer, while it shows: the player, from where it is (issue 37). As [HeroSound]. */
@Composable
fun HeroFull(hero: Hero, nav: Nav, modifier: Modifier = Modifier, inRow: Boolean = false, gone: suspend () -> Unit = {}) {
    val full = hero.full
    if (!hero.showing || full == null) return
    HeroKey(Icons.full, tr("Full screen"), modifier, inRow, gone) { full(nav) }
}

/**
 * In the person's sound language or the title's own, for a page's trailer (issue 37): a switch of the two, there where one in that
 * language was found. The choice is kept for every title ([TrailerLook.dubbed]).
 */
@Composable
fun HeroLanguage(hero: Hero, modifier: Modifier = Modifier, inRow: Boolean = false) {
    val store = LocalStore.current
    val dub = hero.dub
    val lang = dub?.lang
    if (!hero.showing || lang == null) return
    SlidingChoice(listOf(if (dub.clip) tr("{1} clip", tr(lang)) else tr(lang), tr("Original")), if (hero.dubbed) 0 else 1, modifier, if (inRow) 48.dp else 36.dp, if (inRow) Ink.raised else Ink.base.copy(alpha = .55f)) { i ->
        val dubbed = i == 0
        if (hero.dubbed != dubbed) { hero.dubbed = dubbed; store.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = dubbed)) } }
    }
}

/** A trailer's keys together: its language's switch, Fullscreen and its sound; as [HeroSound] says of [inRow] and [gone]. In a row of their own, or the row they are put in. */
@Composable
fun HeroKeys(hero: Hero, nav: Nav, modifier: Modifier = Modifier, inRow: Boolean = false, gone: suspend () -> Unit = {}) {
    if (inRow) { HeroLanguage(hero, inRow = true); HeroFull(hero, nav, inRow = true, gone = gone); HeroSound(hero, inRow = true, gone = gone) }
    else Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { HeroLanguage(hero); HeroFull(hero, nav); HeroSound(hero) }
}

/**
 * The picture at the top of a title's page on a phone: [art] from edge to edge, gone by where the words are; its trailer, as
 * wide as the screen beneath the status bar, fades in over it where one plays: its language's switch at its foot, Fullscreen and
 * its sound at its corner.
 */
@Composable
fun PhoneHero(t: Title, d: Details?, w: Dp, h: Dp, art: String?, edge: Dp, nav: Nav) {
    val store = LocalStore.current
    val hero = remember(t.key) { Hero(!store.prefs.trailerSound, store.prefs.trailer.dubbed) }
    val fade by animateFloatAsState(if (hero.showing) 0f else 1f, tween(700))
    val top = barHeight(); val tall = w * 9f / 16f
    Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.45f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
        Poster(t, w, h, Modifier.graphicsLayer { alpha = fade }, url = art, radius = 0.dp)
        Box(Modifier.padding(top = top).size(w, tall).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.55f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
            HeroTrailer(t, d, hero, Modifier.fillMaxSize())
        }
    }
    HeroLanguage(hero, Modifier.padding(start = edge, top = top + tall - 50.dp))
    Row(Modifier.width(w).padding(end = edge, top = top + tall - 52.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { HeroFull(hero, nav); HeroSound(hero) }
}

/**
 * A title's page, wide: the poster ([content]'s modifier for it) gone while its trailer plays behind the page
 * ([PageTrailer]); its sound button is across from the way back ([BackBar]), while the page's top is in sight.
 */
@Composable
fun WideHero(hero: Hero, content: @Composable (poster: Modifier) -> Unit) {
    val fade by animateFloatAsState(if (hero.showing) 0f else 1f, tween(700))
    content(Modifier.graphicsLayer { alpha = fade })
}

/**
 * A wide title page's trailer, behind the whole page as its art is: as wide as the page, faded where the words are and
 * downwards, going up with the page's top as it is scrolled; up to 1080p, as the screen is large; waiting while out of sight.
 */
@Composable
fun PageTrailer(t: Title, d: Details?, hero: Hero, page: LazyListState) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).graphicsLayer {
        val top = page.firstVisibleItemIndex == 0
        translationY = if (top) -page.firstVisibleItemScrollOffset.toFloat() else 0f
        alpha = if (top) 1f else 0f
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val rtl = layoutDirection == LayoutDirection.Rtl
        drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .3f), .6f to Color.Black, startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width), blendMode = BlendMode.DstIn)
        drawRect(Brush.verticalGradient(.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }) { HeroTrailer(t, d, hero, Modifier.fillMaxSize(), most = 1080, seen = { page.firstVisibleItemIndex == 0 }) }
}

package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** The one source that stands for every add-on with streams ([Source.addon]), by its name. */
const val ADDON_STREAMS = "*"; const val STREMIO = "Stremio"
/** Watch on's Nuvio: the scrapers that are on, asked by a title's IMDb id as the stream add-ons are (Stremio's, [ADDON_STREAMS]). */
const val NUVIO_STREAMS = "#"; const val NUVIO = "Nuvio"
/** Watch on's two that ask by a title's id rather than search by its name: their ids, as [Source.id] makes them. */
const val STREMIO_ID = "stremio/$STREMIO"; const val NUVIO_ID = "nuvio/$NUVIO"
/** One of those two: neither has pages, rows or a search of its own. */
val Source.byId get() = addon == ADDON_STREAMS || addon == NUVIO_STREAMS

/** A Stremio add-on: a web address that answers with catalogs, titles, streams and subtitles. */
@Serializable @Immutable
data class Addon(
    val base: String, val name: String, val version: String = "", val about: String? = null, val logo: String? = null,
    val catalogs: List<AddonCatalog> = emptyList(), val resources: List<AddonResource> = emptyList(),
    /** Turned off: kept, but not asked for catalogs, streams or subtitles. */
    val off: Boolean = false,
    /** Its manifest's id: the same add-on set up again comes back by another address with the same id. */
    val id: String = "",
    /** It has a page of its own to change its settings (`<base>/configure`), which gives a new address. */
    val configurable: Boolean = false,
) {
    /** Nothing to give: an address from before it was set up (AIOStreams', Comet's), whose own page gives the one to add. */
    val setUpFirst get() = catalogs.isEmpty() && resources.isEmpty()
    /**
     * Streams of films or series by their IMDb ids, and no rows of its own (PlavioHD, Torrentio): on Home it browses Cinemeta's
     * ([CINEMETA_ROWS]), as Stremio does, and plays what is opened there.
     */
    val browses get() = catalogs.none { !it.needs } && resources.any { r ->
        r.name == "stream" && (r.types.isEmpty() || "movie" in r.types || "series" in r.types) && (r.prefixes.isEmpty() || r.prefixes.any { it.startsWith("tt") })
    }
    fun gives(resource: String, type: String, id: String) = resources.any { r ->
        r.name == resource && (r.types.isEmpty() || type in r.types) && (r.prefixes.isEmpty() || r.prefixes.any(id::startsWith))
    }
}
@Serializable @Immutable data class AddonCatalog(val type: String, val id: String, val name: String, val search: Boolean = false, val skip: Boolean = false, /** Only with something asked for. */ val needs: Boolean = false,
    /** Asked of this address, not its add-on's (Cinemeta's rows of an add-on that [Addon.browses]); never kept. */ @kotlinx.serialization.Transient val at: String? = null)
const val CINEMETA = "https://v3-cinemeta.strem.io"
/** Cinemeta's rows, as its manifest has them: those of an add-on that [Addon.browses]. */
val CINEMETA_ROWS = listOf(
    AddonCatalog("movie", "top", "Popular", search = true, skip = true, at = CINEMETA), AddonCatalog("series", "top", "Popular", search = true, skip = true, at = CINEMETA),
    AddonCatalog("movie", "imdbRating", "Featured", skip = true, at = CINEMETA), AddonCatalog("series", "imdbRating", "Featured", skip = true, at = CINEMETA),
)
@Serializable @Immutable data class AddonResource(val name: String, val types: List<String> = emptyList(), val prefixes: List<String> = emptyList())

/** The person's own group of add-ons: one source on Home with the rows of all of them, by their addresses. */
@Serializable @Immutable data class AddonGroup(val id: String, val name: String, val addons: List<String> = emptyList())
/** What [Source.addon] says for a group: this, then its id. */
const val ADDON_GROUP = "group:"
/** A source's rows as the person arranged them ([Prefs.catalogs]): [order] first, by their keys, and those [hidden] not shown. */
@Serializable @Immutable data class RowsLayout(val order: List<String> = emptyList(), val hidden: Set<String> = emptySet())
/** One of the rows an add-on or a group shows on Home: its catalog, and its key ([Row.section]). */
@Immutable data class AddonRow(val addon: Addon, val catalog: AddonCatalog, val key: String, /** Only this genre (or year) of it, by its own word. */ val genre: String? = null) { val name get() = catalog.name.ifEmpty { tr("Titles") } }

/**
 * Explore's kind of a catalog's type: films, series, anime and live TV as they are; an add-on's own word (HdHub's "HdHub", whose
 * rows are of films and series, or Stremio's "other") is with films and series, as Explore has no tab of its own for it.
 */
fun exploredAs(type: String) = if (type in setOf("movie", "series", "anime", "tv", "channel")) type else "movie"
/** What kind of titles a catalog has, as a row says it. */
fun catalogKind(type: String) = when (type) { "movie" -> tr("Films"); "series" -> tr("Series"); "anime" -> tr("Anime"); "tv", "channel" -> tr("Live TV"); else -> said(type) }

/**
 * [sh]'s name on Home, which none of the rows already [shown] (each with its name) has, as rows are known by their names: the first
 * of a name as it is; another says whose (in a group of add-ons, [many]) or of what kind, or both, as much as tells it apart, and a
 * number when even that doesn't. None is left out (an add-on's "Popular" of films, series and anime, beside another's, all show).
 */
fun rowName(sh: AddonRow, shown: List<Pair<AddonRow, String>>, many: Boolean): String {
    val n = sh.name; val before = shown.filter { it.first.name == n }.map { it.first }
    if (before.isEmpty() && shown.none { it.second == n }) return n
    val kind = catalogKind(sh.catalog.type)
    val other = many && before.any { it.addon.base != sh.addon.base }
    val same = !many || before.any { it.addon.base == sh.addon.base }
    val tries = listOfNotNull(if (many && !same) "$n · ${sh.addon.name}" else null, if (!other) "$n · $kind" else null, if (many) "$n · ${sh.addon.name} · $kind" else null)
    val taken = shown.mapTo(HashSet()) { it.second }
    return tries.firstOrNull { it !in taken } ?: generateSequence(2) { it + 1 }.map { "${tries.last()} · $it" }.first { it !in taken }
}

/** [all] in the person's order: the ones they placed first, then the rest as the add-ons give them; those hidden left out unless [hidden]. */
fun arrange(all: List<AddonRow>, l: RowsLayout?, hidden: Boolean = false): List<AddonRow> {
    if (l == null) return all
    val at = l.order.withIndex().associate { it.value to it.index }
    return all.withIndex().sortedWith(compareBy({ at[it.value.key] ?: Int.MAX_VALUE }, { it.index })).map { it.value }.filter { hidden || it.key !in l.hidden }
}
/** The add-on at [from] now at [to] (set up again): its groups and its rows' order go with it. */
fun Prefs.movedAddon(from: String, to: String): Prefs {
    fun key(k: String) = if (k.startsWith("$from|")) to + k.removePrefix(from) else k
    return copy(
        addonGroups = addonGroups.map { g -> g.copy(addons = g.addons.map { if (it == from) to else it }) },
        catalogs = catalogs.entries.associate { (k, l) -> (if (k == from) to else k) to l.copy(order = l.order.map(::key), hidden = l.hidden.mapTo(HashSet(), ::key)) },
    )
}
/** [l] with the row [key] moved [by] places among [all] (as [arrange] shows them, the hidden too). */
fun RowsLayout?.moved(all: List<AddonRow>, key: String, by: Int): RowsLayout {
    val now = arrange(all, this, true).map { it.key }.toMutableList()
    val i = now.indexOf(key); val j = i + by
    if (i < 0 || j !in now.indices) return this ?: RowsLayout()
    now.add(j, now.removeAt(i))
    return (this ?: RowsLayout()).copy(order = now)
}

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty()
private fun JsonObject.words(k: String) = list(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.whole(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()

/** What a person pastes: stremio:// or https://, with or without manifest.json. Settings in the path stay. */
fun addonBase(input: String): String {
    val t = input.trim().replace(Regex("^stremio://"), "https://").let { if ("://" in it) it else "https://$it" }
    return t.substringBefore('#').substringBefore("?").removeSuffix("/").removeSuffix("/manifest.json").removeSuffix("/")
}

private val stremioKeys = listOf("resources", "catalogs", "types", "idPrefixes", "addonCatalogs", "behaviorHints")

fun parseAddon(base: String, text: String): Addon? = runCatching {
    val o = lax.parseToJsonElement(text).jsonObject
    // An add-on says what it has; a website's own manifest.json (its name, icons and start_url for a phone's home screen,
    // QuickPlay's) says none of it, and is a website's.
    if (stremioKeys.none { it in o }) return null
    val types = o.words("types"); val prefixes = o.words("idPrefixes")
    Addon(
        base, o.s("name") ?: return null, o.s("version") ?: "", o.s("description"), o.s("logo"),
        o.list("catalogs").map { it.jsonObject }.mapNotNull { c ->
            val extra = c.list("extra").map { it.jsonObject }
            val names = extra.mapNotNull { it.s("name") } + c.words("extraSupported")
            val must = extra.filter { (it["isRequired"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { it.s("name") } + c.words("extraRequired")
            AddonCatalog(c.s("type") ?: return@mapNotNull null, c.s("id") ?: return@mapNotNull null, c.s("name") ?: "", "search" in names, "skip" in names, must.isNotEmpty())
        },
        o.list("resources").mapNotNull { r ->
            when (r) {
                is JsonPrimitive -> AddonResource(r.content, types, prefixes)
                is JsonObject -> AddonResource(r.s("name") ?: return@mapNotNull null, r.words("types").ifEmpty { types }, r.words("idPrefixes").ifEmpty { prefixes })
                else -> null
            }
        },
        id = o.s("id") ?: "",
        configurable = (o["behaviorHints"] as? JsonObject)?.let { h -> listOf("configurable", "configurationRequired").any { (h[it] as? JsonPrimitive)?.booleanOrNull == true } } == true,
    )
}.getOrNull()

/** The catalogs an add-on's manifest [text] says can be asked by a genre, with the genres it lists; those that can't be asked without one too, but none that needs something else besides. */
fun parseGenres(text: String): List<Pair<AddonCatalog, List<String>>> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("catalogs").mapNotNull { it as? JsonObject }.mapNotNull { c ->
        val extra = c.list("extra").mapNotNull { it as? JsonObject }
        val must = extra.filter { (it["isRequired"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { it.s("name") } + c.words("extraRequired")
        if (must.any { it != "genre" }) return@mapNotNull null
        val names = extra.mapNotNull { it.s("name") } + c.words("extraSupported")
        val options = extra.firstOrNull { it.s("name") == "genre" }?.words("options").orEmpty().ifEmpty { if ("genre" in names || names.isEmpty()) c.words("genres") else emptyList() }
        if (options.isEmpty()) null
        else AddonCatalog(c.s("type") ?: return@mapNotNull null, c.s("id") ?: return@mapNotNull null, c.s("name") ?: "", "search" in names, "skip" in names, must.isNotEmpty()) to options
    }
}.getOrDefault(emptyList())

private fun kindOf(type: String) = when (type) { "movie" -> "Movie"; "series" -> "TvSeries"; "anime" -> "Anime"; "tv", "channel" -> "Live"; else -> type.replaceFirstChar { it.uppercase() } }

fun parseMetas(text: String, source: String): List<Title> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("metas").map { it.jsonObject }.mapNotNull { m ->
        val type = m.s("type") ?: return@mapNotNull null
        Title(m.s("name") ?: return@mapNotNull null, type + "|" + (m.s("id") ?: return@mapNotNull null), source, m.s("poster"), null, kindOf(type), m.s("releaseInfo")?.take(4)?.toIntOrNull(), m.s("imdbRating")?.toDoubleOrNull())
    }
}.getOrDefault(emptyList())

/**
 * A length as add-ons write it, in minutes: "195 min", "195", "3h15min", "3 hr 15 min", "3h", "3:15:00", "PT3H15M". Its hours too
 * (a tester's film of 3h15min said 3m in the player). Null where it says none.
 */
fun minutesSaid(text: String?): Int? {
    val s = text?.trim()?.lowercase() ?: return null
    Regex("^(\\d{1,2}):(\\d\\d):\\d\\d$").find(s)?.let { return (it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()).takeIf { m -> m > 0 } }
    Regex("(\\d{1,2})\\s*h[a-z]*\\.?\\s*(?:(?:and\\s+)?(\\d{1,3}))?").find(s)?.let { return (it.groupValues[1].toInt() * 60 + (it.groupValues[2].toIntOrNull() ?: 0)).takeIf { m -> m > 0 } }
    return Regex("\\d+").find(s)?.value?.toIntOrNull()?.takeIf { it > 0 }
}

fun parseMeta(text: String, t: Title): Details? = runCatching {
    val m = lax.parseToJsonElement(text).jsonObject["meta"]!!.jsonObject
    val type = t.url.substringBefore('|'); val id = t.url.substringAfter('|')
    val episodes = m.list("videos").map { it.jsonObject }.mapNotNull { v ->
        Episode(v.s("title") ?: v.s("name"), v.whole("season"), v.whole("episode") ?: v.whole("number"), type + "|" + (v.s("id") ?: return@mapNotNull null), v.s("thumbnail"), v.s("overview") ?: v.s("description"), null)
    // Season 0 is the extras: after the story.
    }.sortedWith(compareBy({ if ((it.season ?: 1) == 0) Int.MAX_VALUE else it.season ?: 1 }, { it.number ?: 0 }))
        // A film given as its one video (Anime Kitsu's) is the film.
        .let { e -> if (type == "movie" && e.size == 1) emptyList() else e }
    Details(
        t.copy(name = m.s("name") ?: t.name, poster = m.s("poster") ?: t.poster, year = m.s("releaseInfo")?.take(4)?.toIntOrNull() ?: t.year, score = m.s("imdbRating")?.toDoubleOrNull() ?: t.score),
        m.s("description"), m.s("background"), m.words("genres").ifEmpty { m.words("genre") }, minutesSaid(m.s("runtime")),
        if (episodes.isEmpty()) t.url else null, episodes, emptyList(), castOf(m),
        when (m.s("status")?.lowercase()) { "ended", "canceled", "cancelled" -> "Completed"; "continuing", "returning series" -> "Ongoing"; else -> null },
        ids = Regex("^tt\\d+").find(m.s("imdb_id") ?: id)?.let { mapOf("imdb" to it.value) }.orEmpty() + listOfNotNull(m.whole("moviedb_id")?.let { "tmdb" to it.toString() }),
        logo = m.s("logo")?.takeIf { it.startsWith("http") },
        trailers = (m.list("trailerStreams").mapNotNull { (it as? JsonObject)?.s("ytId") } + m.list("trailers").mapNotNull { (it as? JsonObject)?.takeIf { t -> t.s("type") != "Clip" }?.s("source") })
            .filter { Regex("[\\w-]{11}").matches(it) }.distinct().map { "https://www.youtube.com/watch?v=$it" },
    )
}.getOrNull()

/** What a Nuvio scraper is asked for: a title by its TMDB number, or on the way there its IMDb id ([id]), and which episode. */
data class Aim(val id: String, val season: Int?, val episode: Int?)

/** Anime's own ids, as add-ons write them ("kitsu:44081:3"): each season is a title of its own there, counted from 1. */
private val ANIME_ID = Regex("^((?:kitsu|mal|anilist|anidb):\\d+)(?::.*)?$")
/** The title's part of an anime's id ("kitsu:44081" of "kitsu:44081:3"); null for another's. */
fun animeIdIn(id: String): String? = ANIME_ID.find(id)?.groupValues?.get(1)

/** An anime as Anime Kitsu tells it ([text]): its IMDb id, and where IMDb has each of its episodes. */
class AnimeOnImdb private constructor(private val imdb: String?, private val episodes: Map<Int, Aim>) {
    /**
     * Where [id] is on IMDb: Demon Slayer's third season is a title of its own on Kitsu, whose first episode is season 3's first.
     * An episode it doesn't place yet (this week's) is counted on from the last one before it that it does. Null where none is.
     */
    fun aim(id: String, film: Boolean): Aim? {
        if (film) return (imdb ?: episodes.values.firstOrNull()?.id)?.let { Aim(it, null, null) }
        val n = if (id.count { it == ':' } < 2) 1 else id.substringAfterLast(':').toIntOrNull() ?: return null
        episodes[n]?.let { return it }
        val last = episodes.keys.filter { it < n }.maxOrNull() ?: return null
        return episodes.getValue(last).let { it.copy(episode = it.episode?.plus(n - last)) }
    }
    companion object {
        fun of(text: String): AnimeOnImdb? = runCatching {
            val m = lax.parseToJsonElement(text).jsonObject["meta"]!!.jsonObject
            fun JsonObject.imdb() = s("imdb_id")?.takeIf { it.startsWith("tt") }
            AnimeOnImdb(m.imdb(), m.list("videos").mapNotNull { it as? JsonObject }.mapNotNull { v ->
                (v.whole("episode") ?: return@mapNotNull null) to Aim(v.imdb() ?: m.imdb() ?: return@mapNotNull null, v.whole("imdbSeason") ?: return@mapNotNull null, v.whole("imdbEpisode") ?: return@mapNotNull null)
            }.toMap())
        }.getOrNull()
    }
}

/**
 * Who plays in it: AIOMetadata's `app_extras.cast` (with pictures and roles), else the plain `cast` names (Cinemeta), else the
 * `links` marked Cast, as Stremio now has them.
 */
private fun castOf(m: JsonObject): List<Person> {
    val extras = (m["app_extras"] as? JsonObject)?.list("cast").orEmpty().mapNotNull { a ->
        (a as? JsonObject)?.let { Person(it.s("name") ?: return@mapNotNull null, it.s("photo")?.takeIf { p -> p.startsWith("http") }, it.s("character")) }
    }
    val names = extras.ifEmpty { m.words("cast").mapNotNull { it.trim().ifEmpty { null } }.map { Person(it, null, null) } }
        .ifEmpty { m.list("links").mapNotNull { (it as? JsonObject)?.takeIf { l -> l.s("category") == "Cast" }?.s("name")?.let { n -> Person(n, null, null) } } }
    return names.distinctBy { it.name }.take(20)
}

private const val SIZES = "(4320|2160|1440|1080|720|576|480|360)"
/**
 * The size a stream's name says: "1080p", "Movie.2020.1080p10bit", "1920x1080", "4K", "FHD"; the largest, as an add-on's name and
 * its file's agree. A number alone ("720") only where nothing else says, as it may be a size in MB.
 */
fun qualityIn(text: String): Int {
    val said = Regex("(?i)(?<![0-9a-z])${SIZES}[pi](?![a-z])").findAll(text) + Regex("(?i)(?<![0-9a-z])\\d{3,4}x$SIZES(?![0-9a-z])").findAll(text)
    said.maxOfOrNull { it.groupValues[1].toInt() }?.let { return it }
    return when {
        Regex("(?i)\\b8k\\b").containsMatchIn(text) -> 4320
        Regex("(?i)\\b(4k|uhd)\\b").containsMatchIn(text) -> 2160
        Regex("(?i)\\b(qhd|2k)\\b").containsMatchIn(text) -> 1440
        Regex("(?i)\\b(fhd|full ?hd)\\b").containsMatchIn(text) -> 1080
        else -> Regex("\\b$SIZES\\b").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    }
}

/** What an add-on wrote of a stream, in its own lines: spaces tidied within each, empty ones (a blank or a mark that shows nothing in them too) left out. Null where it is one line. */
fun linesSaid(parts: List<String>): String? = parts.flatMap { it.lines() }.map { it.replace(Regex("\\s+"), " ").trim() }
    .filter { l -> l.any { !it.isWhitespace() && it !in "\u200B\u200C\u200D\u2060\u2800\uFEFF\uFE0F" } }.takeIf { it.size > 1 }?.joinToString("\n")

/** Streams that can be played straight, and [torrents]: played only as they are chosen, where this device can. */
class AddonStreams(val links: List<Stream>, val torrents: List<Stream>, /** Those given with a stream, each knowing which. */ val subtitles: List<Subtitle> = emptyList(),
    /** What went wrong, as the add-on says it in a stream that isn't one (AIOStreams' "[❌]" ones): its own words. */ val errors: List<String> = emptyList(),
    /** Videos on YouTube (Stremio's "ytId": trailers, mostly): told of and played by YouTube's own player, never in the title's place. */ val tubes: List<TubeStream> = emptyList())
/** A video an add-on gave by its YouTube [id]: what the add-on calls it, and the add-on's name. */
@Immutable data class TubeStream(val id: String, val name: String, val from: String)
/** A YouTube video's id is eleven of these. */
private val tubeId = Regex("^[A-Za-z0-9_-]{11}$")
fun parseStreams(text: String, addon: String): AddonStreams = runCatching {
    val all = lax.parseToJsonElement(text).jsonObject.list("streams").map { it.jsonObject }
    // A stream's own subtitles (Stremio's "subtitles" in a stream): made for its file, not for another's.
    val given = ArrayList<Subtitle>()
    fun keepSubtitles(s: JsonObject, of: String) {
        given += s.list("subtitles").mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            Subtitle(plainLabel(languageNamed(o.s("lang") ?: return@mapNotNull null)), o.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null, of = of)
        }
    }
    // The file's size, as Stremio's own field for it says (behaviorHints.videoSize), a number or a number in quotes.
    fun sizeOf(hints: JsonObject?) = (hints?.get("videoSize") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it > 0 && it < 1e14 }?.toLong() ?: 0
    fun said(s: JsonObject) = listOfNotNull(s.s("name"), s.s("title") ?: s.s("description"))
    fun words(s: JsonObject) = said(s).joinToString(" ").replace(Regex("\\s+"), " ")
    AddonStreams(all.mapNotNull { s ->
        val url = s.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val words = words(s)
        val hints = s["behaviorHints"] as? JsonObject
        // Where add-ons put what their server asks for: Stremio's proxyHeaders, else the places others read too. A Range of its own would be asked of every piece.
        fun heads(e: JsonElement?) = (e as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()?.takeIf { it.isNotEmpty() }
        val headers = (heads((hints?.get("proxyHeaders") as? JsonObject)?.get("request")) ?: heads(hints?.get("headers")) ?: heads(s["headers"]) ?: emptyMap()).filterKeys { !it.equals("Range", true) }
        val path = url.substringBefore('?').lowercase()
        keepSubtitles(s, url)
        // Its file's name, where the add-on says it (Torrentio's debrid links): what kind of file a bare address gives (AirPlay can't open Matroska).
        Stream(words.ifEmpty { addon }, url, qualityIn(words), if (path.endsWith(".m3u8")) "M3U8" else if (path.endsWith(".mpd")) "DASH" else "VIDEO", headers, false, hints?.s("filename"), from = addon, bytes = sizeOf(hints), lines = linesSaid(said(s)))
    }.distinctBy { it.url }, all.mapNotNull { s ->
        val magnet = s.s("infoHash")?.takeIf { Regex("(?i)^[a-f0-9]{40}$|^[a-z2-7]{32}$").matches(it) }?.let { magnetOf(it, null, s.words("sources"), s.whole("fileIdx")) }
            ?: s.s("url")?.takeIf { it.startsWith("magnet:") } ?: return@mapNotNull null
        val words = words(s)
        keepSubtitles(s, magnet)
        Stream(words.ifEmpty { addon }, magnet, qualityIn(words), TORRENT, emptyMap(), false, (s["behaviorHints"] as? JsonObject)?.s("filename"), from = addon, bytes = sizeOf(s["behaviorHints"] as? JsonObject), lines = linesSaid(said(s)))
    }.distinctBy { it.url }, given.distinctBy { it.url }, all.mapNotNull(::errorIn).distinct(),
        all.mapNotNull { s -> s.s("ytId")?.trim()?.takeIf { tubeId.matches(it) && s.s("url") == null }?.let { TubeStream(it, words(s).ifEmpty { addon }, addon) } }.distinctBy { it.id })
}.getOrDefault(AddonStreams(emptyList(), emptyList()))

/**
 * A stream that only says something went wrong: AIOStreams' (marked an error in its streamData, a link to its page and no video),
 * or another's with nothing to play and "❌" in its name. Its name and description, as it wrote them.
 */
private fun errorIn(s: JsonObject): String? {
    val marked = (s["streamData"] as? JsonObject)?.s("type") == "error"
    val nothing = s.s("url") == null && s.s("infoHash") == null && s.s("ytId") == null
    if (!marked && !(nothing && "❌" in s.s("name").orEmpty())) return null
    val name = s.s("name")?.replace(Regex("\\[?❌]?"), "")?.trim()?.ifEmpty { null }
    return listOfNotNull(name, s.s("description") ?: s.s("title")).joinToString(": ").replace(Regex("\\s+"), " ").ifEmpty { null }
}

/** The Kitsu id ("kitsu:12") that Kitsu's mapping of an AniList anime answers with: the one anime stream add-ons know it by. */
fun kitsuIdIn(text: String): String? = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("included").map { it.jsonObject }.firstOrNull { it.s("type") == "anime" }?.s("id")?.takeIf { it.all(Char::isDigit) }?.let { "kitsu:$it" }
}.getOrNull()

fun parseAddonSubtitles(text: String): List<Subtitle> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("subtitles").map { it.jsonObject }.mapNotNull { s -> Subtitle(plainLabel(languageNamed(s.s("lang") ?: return@mapNotNull null)), s.s("url") ?: return@mapNotNull null) }
        .groupBy { it.lang }.flatMap { it.value.take(2) }
}.getOrDefault(emptyList())

/** What a subtitle add-on has for Find online: every one, named by the add-on and by its release where it says. */
fun parseAddonFound(text: String, addon: String): List<Subtitle> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("subtitles").map { it.jsonObject }.mapNotNull { s ->
        val url = s.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val lang = plainLabel(languageNamed(s.s("lang") ?: return@mapNotNull null))
        val release = (s.s("release") ?: s.s("title") ?: s.s("label") ?: s.s("name") ?: s.s("fileName"))?.let(::plainLabel)?.takeIf { !it.equals(lang, true) && !it.equals(addon, true) }
        Subtitle(lang, url, note = listOfNotNull(addon, release).joinToString("  ·  "))
    }.distinctBy { it.url }.groupBy { it.lang }.flatMap { it.value.take(15) }
}.getOrDefault(emptyList())

package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/**
 * Vega's providers: a list (a manifest.json) of providers, each a few CommonJS modules (catalog, posts, meta, stream, and
 * episodes and settings where it has them) in dist/<value>/ beside the list, run in an engine of their own over nuvio.js
 * and vega.js (axios, cheerio, Crypto, kvStore: their providerContext). Installed, a provider's modules are kept in one
 * file (JSON, by name). A title's url is the provider's link for it; an episode's [Episode.data] the links it plays
 * (several where the provider gives the same episode in several sizes), as [VegaParts.played].
 */
object VegaParts {
    const val GENRES = "genres"
    /** Modules a provider has to have, and those it may. */
    val NEEDED = listOf("posts", "meta", "stream", "catalog")
    val OPTIONAL = listOf("episodes", "settings")

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonElement?.objects() = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    /**
     * A list of Vega's: its providers each have a value (their folder), a display_name and a version. Other entries may be
     * beside them, as the one naming the list's maker ({"type":"source","name":…}) that Zenda-Cross's begins with now.
     */
    fun isList(entries: List<JsonObject>) = entries.any(::isProvider)
    private fun isProvider(o: JsonObject) = o.s("value") != null && o.s("display_name") != null && o["version"] != null

    /**
     * What was typed on the Vega tab as the address of its list: Vega's add-source link, a GitHub repository, or a folder
     * (its manifest.json in it); a .json address as it is.
     */
    fun address(input: String): String {
        val t = input.trim()
        Regex("[?&]url=([^&]+)").find(t)?.takeIf { "add-source" in t }?.let { return address(decode(it.groupValues[1])) }
        if (t.substringBefore('?').endsWith(".json")) return t
        Regex("^(?:https?://)?github\\.com/([^/]+)/([^/?#]+)(?:/(?:tree|blob)/([^/?#]+))?/?$").find(t)?.let { m ->
            return "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2].removeSuffix(".git")}/${m.groupValues[3].ifEmpty { "main" }}/manifest.json"
        }
        // Vega's own way of naming one: its maker's name alone, their vega-providers on GitHub.
        if (Regex("^[A-Za-z0-9_-]+$").matches(t)) return "https://raw.githubusercontent.com/$t/vega-providers/main/manifest.json"
        return t.trimEnd('/') + "/manifest.json"
    }
    private fun decode(s: String): String = Regex("%([0-9A-Fa-f]{2})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }

    /** Where its providers' folders are: beside the list. */
    fun base(url: String) = url.substringBefore('?').substringBeforeLast('/')

    /** Its maker, as Vega names a list: the GitHub account it is in; else the place it is kept. */
    fun maker(url: String): String {
        val u = url.substringAfter("://")
        val host = u.substringBefore('/')
        val parts = u.substringAfter('/', "").split('/')
        val who = when {
            host == "cdn.jsdelivr.net" && parts.firstOrNull() == "gh" -> parts.getOrNull(1)
            host == "raw.githubusercontent.com" || host == "github.com" -> parts.firstOrNull()
            host.endsWith(".github.io") -> host.removeSuffix(".github.io")
            else -> null
        }?.ifEmpty { null } ?: host
        val file = url.substringBefore('?').substringAfterLast('/').removeSuffix(".json")
        return if (file == "manifest" || file.isEmpty()) who else "$who ($file)"
    }

    /** Vega's type for a provider: where it is from, or that it is anime. */
    private fun language(type: String?) = when (type?.lowercase()) { "india" -> "hi"; "english" -> "en"; "italy" -> "it"; else -> null }

    fun plugin(o: JsonObject, base: String): PluginInfo? {
        val value = o.s("value") ?: return null
        if (!Regex("^[A-Za-z0-9_.-]+$").matches(value)) return null
        val name = o.s("display_name") ?: return null
        val path = o.s("path")?.split('/')?.filter { it.isNotEmpty() && it != "." && it != ".." }?.joinToString("/")?.ifEmpty { null }
        val type = o.s("type")
        return PluginInfo(
            "vega-$value", name, "$base/" + (path ?: "dist/$value"), NovelParts.version(o.s("version")), if (o.b("disabled")) 0 else 1,
            null, language(type), o.s("icon"), if (type.equals("anime", true)) listOf("Anime", "AnimeMovie") else listOf("Movie", "TvSeries"),
            o.b("adult") || o.b("nsfw"),
        )
    }

    fun repo(url: String, entries: List<JsonObject>) = Repo(url, maker(url), null, entries.mapNotNull { plugin(it, base(url)) }.distinctBy { it.internalName }, null, vega = true)

    /** Its one source; its value, as Vega calls a provider, is its internal name without "vega-". */
    fun source(info: PluginInfo, key: String) = Source(info.name, key, info.language, true, emptyList(), info.iconUrl, info.tvTypes.orEmpty(), vega = true)
    fun value(info: PluginInfo) = info.internalName.removePrefix("vega-")

    /** A tag that is only a score ("7.5★"): shown as one, not where the quality is. */
    private val starred = Regex("^(\\d{1,2}(?:\\.\\d+)?)\\s*[★⭐]$")
    fun title(o: JsonObject, source: Source): Title? {
        val tag = o.s("tag"); val score = tag?.let { starred.find(it) }?.groupValues?.get(1)?.toDoubleOrNull()
        return Title(plainLabel(o.s("title") ?: return null), o.s("link") ?: return null, source.id, o.s("image")?.takeIf { it.startsWith("http") }, source.headers, null,
            score = score, quality = tag?.takeIf { score == null && it.length <= 12 }, full = o.s("full")?.let(::plainLabel))
    }

    fun titles(value: JsonElement?, source: Source) = value.objects().mapNotNull { title(it, source) }.distinctBy { it.url }

    /** Its catalog (Home's rows) and its genres, each a name and the filter it is asked for by. */
    fun catalog(value: JsonElement?, k: String) = ((value as? JsonObject)?.get(k)).objects().mapNotNull { c -> (c.s("filter") ?: return@mapNotNull null) to plainLabel(c.s("title") ?: return@mapNotNull null) }

    /** Its genres as one category, chosen among them. */
    fun genres(value: JsonElement?): List<Category> {
        val g = catalog(value, "genres").distinctBy { it.first }
        if (g.isEmpty()) return emptyList()
        return listOf(Category(GENRES, tr("Genres"), listOf(CategoryFilter("genre", tr("Genre"), g.map { (f, n) -> Choice(f, n) })), emptyList()))
    }

    /** One way an episode or a film is played: a provider's link, and what it said of it ("1080p [2.4GB]", "Season 1"). */
    data class Way(val label: String, val link: String)
    /** What [Episode.data] says: the links, and the type the provider gave the title ("movie", "series"). */
    fun played(data: String): Pair<String, List<Way>> {
        val o = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return "movie" to listOf(Way("", data))
        return (o.s("t") ?: "movie") to (o["l"] as? JsonArray).orEmpty().mapNotNull { x -> val a = x as? JsonArray ?: return@mapNotNull null
            Way((a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty(), (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null) }
    }
    private fun data(type: String, ways: List<Way>) = buildJsonObject { put("t", type); put("l", JsonArray(ways.distinctBy { it.link }.map { JsonArray(listOf(JsonPrimitive(it.label), JsonPrimitive(it.link))) })) }.toString()

    /** The episodes links (a Link's episodesLink) a title's details need asked for. */
    fun episodeLinks(value: JsonElement?): List<String> = (value as? JsonObject)?.get("linkList").objects().mapNotNull { it.s("episodesLink") }.distinct()

    private val seasonIn = Regex("""(?i)(?:\bseason\s*|\bS)0*(\d{1,3})(?!\d)""")
    private val episodeIn = Regex("""(?i)(?:\b(?:episodes?|ep)\.?[\s._:#-]*|(?<![a-z])E|(?<=\d)x)0*(\d{1,4})(?!\d)""")
    /** A name that is only how big or how good its file is ("EP01 – 720p [138 MB] - HubCloud"): not said as the episode's name. */
    private val technical = Regex("""(?i)\b\d{3,4}p\b|\b4k\b|\d(?:\.\d+)?\s*(?:gb|mb)\b|\bx26[45]\b|\bhevc\b|\bweb-?(?:dl|rip)\b""")
    private val bareEpisode = Regex("""(?i)^\s*(?:(?:season|s)\s*\d{1,3}\s*)?(?:episode|ep\.?|e)[\s._:#-]*0*\d{1,4}\s*$""")

    /**
     * getMeta's answer, with each of its links' episodes ([episodes], by episodesLink). A film's links, each size it comes in,
     * are played as one; a show's episodes are put together where the provider lists them once for each size, by season and number.
     */
    fun details(value: JsonElement?, episodes: Map<String, JsonArray>, t: Title, source: Source): Details {
        val o = value as? JsonObject ?: throw EngineError(tr("The source gave nothing for this title"))
        val links = o["linkList"].objects()
        val said = o.s("type")?.lowercase().orEmpty()
        val anime = "Anime" in source.types
        val series = when {
            "series" in said || "show" in said || said == "tv" || said == "anime" -> true
            "movie" in said || "film" in said -> false
            else -> links.any { it.s("episodesLink") != null } || links.any { l -> l["directLinks"].objects().size > 1 }
        }
        val type = if (series) "series" else "movie"
        // Each link's items: its own direct links, or the episodes its episodesLink gave.
        class Item(val season: Int?, val number: Int?, val name: String?, val poster: String?, val plot: String?, val way: Way)
        val items = ArrayList<Item>()
        for (l in links) {
            val label = plainLabel(l.s("title").orEmpty())
            val season = seasonIn.find(label)?.groupValues?.get(1)?.toIntOrNull()
            val list = l["directLinks"].objects().ifEmpty { l.s("episodesLink")?.let { episodes[it] }.objects() }
            list.forEachIndexed { j, e ->
                val link = e.s("link") ?: return@forEachIndexed
                val name = e.s("title")?.let(::plainLabel)
                val number = name?.let { episodeIn.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: (j + 1).takeIf { list.size > 1 }
                items += Item(name?.let { seasonIn.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: season, number, name, e.s("image")?.takeIf { it.startsWith("http") }, e.s("description")?.let(::plainPlot), Way(label, link))
            }
        }
        val kind = if (series) (if (anime) "Anime" else "TvSeries") else if (anime) "AnimeMovie" else "Movie"
        val movie = if (!series) data(type, items.map { it.way }).takeIf { items.isNotEmpty() } else null
        val shown = if (!series) emptyList() else {
            // One season only: none said.
            val one = items.mapNotNull { it.season }.distinct().size <= 1
            items.groupBy { (if (one) null else it.season) to (it.number?.toString() ?: ("t:" + it.name.orEmpty().lowercase())) }.values.map { same ->
                val first = same.first()
                Episode(first.name?.takeIf { !bareEpisode.matches(it) && !technical.containsMatchIn(it) }, if (one) null else first.season, first.number,
                    data(type, same.map { it.way }), same.firstNotNullOfOrNull { it.poster }, same.firstNotNullOfOrNull { it.plot }, null)
            }.sortedWith(compareBy<Episode>({ it.season ?: 0 }, { it.number == null }, { it.number ?: 0 }))
        }
        val ids = LinkedHashMap<String, String>()
        o.s("imdbId")?.takeIf { it.startsWith("tt") }?.let { ids["imdb"] = it }
        o.s("tmdbId")?.takeIf { it.all(Char::isDigit) && it != "0" }?.let { ids["tmdb"] = it }
        o.s("webUrl")?.takeIf { it.startsWith("http") }?.let { ids["web"] = it }
        val score = o.s("rating")?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }
        return Details(
            t.copy(name = o.s("title")?.let(::plainLabel) ?: t.name, poster = o.s("image")?.takeIf { it.startsWith("http") } ?: t.poster, type = kind, score = score ?: t.score, full = o.s("full")?.let(::plainLabel) ?: t.full),
            o.s("synopsis")?.let(::plainPlot), o.s("poster")?.takeIf { it.startsWith("http") && it != o.s("image") },
            (o["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::plainLabel)?.ifEmpty { null } }.distinct(),
            null, movie, shown, emptyList(),
            (o["cast"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::plainLabel)?.ifEmpty { null }?.let { n -> Person(n, null, null) } }.distinctBy { it.name }.take(30),
            ids = ids, logo = o.s("logo")?.takeIf { it.startsWith("http") },
            trailers = listOfNotNull(o.s("trailerUrl")?.takeIf { it.startsWith("http") }),
        )
    }

    /** getStream's answer for one of the ways ([way]; [named] where there are several, so that each says which). Protected (DRM) ones are left out. */
    fun streams(value: JsonElement?, way: Way, named: Boolean, source: Source): Streams {
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>()
        for (s in value.objects().take(200)) {
            if (s.b("drm")) continue
            val url = s.s("link") ?: continue
            if (!url.startsWith("http") && !url.startsWith("magnet:")) continue
            val headers = (s["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            val said = s.s("type")?.lowercase().orEmpty()
            val type = when {
                url.startsWith("magnet:") || path.endsWith(".torrent") || said == "torrent" -> TORRENT
                said == "m3u8" || said == "hls" || path.endsWith(".m3u8") -> "M3U8"
                said == "mpd" || said == "dash" || path.endsWith(".mpd") -> "DASH"
                else -> "VIDEO"
            }
            val server = plainLabel(s.s("server") ?: source.name)
            val name = if (named && way.label.isNotEmpty()) "$server · ${way.label}" else server
            val quality = s.s("quality")?.let { q -> q.toIntOrNull()?.takeIf { it in 144..4320 } ?: qualityIn(q) }?.takeIf { it > 0 } ?: qualityIn(name)
            links += Stream(name, url, quality, type, headers, false, from = source.name)
            s["subtitles"].objects().forEach { x ->
                val u = x.s("uri")?.takeIf { it.startsWith("http") } ?: return@forEach
                subs += Subtitle(plainLabel(x.s("title") ?: x.s("language")?.let(::languageNamed) ?: tr("Subtitle")), u, headers)
            }
        }
        return Streams(SilentSizes.withSound(links.distinctBy { it.url }), subs.distinctBy { it.url })
    }

    /** Its settings as the settings page draws a Mihon extension's. */
    fun settings(value: JsonElement?) = MangaSetting.of(value as? JsonArray ?: JsonArray(emptyList()))
}

/**
 * Runs installed Vega providers: a call at a time each, in an engine of its own ([Platform.sky]). What a provider keeps
 * (its kvStore, its settings among it) is handed to [keep]; what it keeps for a while only (its providerGlobal: the
 * addresses of its sites), kept here until the app closes.
 */
class VegaPlugins(private val platform: Platform, private val keep: (key: String, prefs: Map<String, String>) -> Unit) {
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
    private var nuvioJs: String? = null; private var env: String? = null
    private val modules = HashMap<String, Map<String, String>>()
    private val state = HashMap<String, String>()
    private val room = Semaphore(if (platform.lowMemory) 2 else 4)
    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Its modules, by name, from its file. */
    private suspend fun modulesOf(path: String): Map<String, String> = lock.withLock {
        modules[path] ?: run {
            val o = platform.readBytes(path)?.decodeToString()?.let { runCatching { lax.parseToJsonElement(it).jsonObject }.getOrNull() } ?: throw EngineError(tr("Its extension is not installed"))
            o.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap().also { modules[path] = it }
        }
    }
    fun forget(path: String) { modules.remove(path) }

    /** A module as fetched: what a provider's module is (CommonJS that exports), not a page saying it isn't there. */
    private fun isModule(text: String) = "exports" in text && !text.trimStart().startsWith("<")

    /**
     * A provider's modules fetched from its folder ([PluginInfo.url]) and kept in one file at [path] (its posts.js, downloaded there
     * first). Those it must have that aren't there are an error.
     */
    suspend fun bundle(info: PluginInfo, path: String) = coroutineScope {
        val posts = platform.readBytes(path)?.decodeToString().orEmpty()
        if (!isModule(posts)) throw EngineError(tr("{1} could not be installed", info.name))
        val rest = (VegaParts.NEEDED + VegaParts.OPTIONAL).filter { it != "posts" }.map { m ->
            async { m to runCatching { platform.fetch("${info.url}/$m.js?v=${info.version}") }.getOrNull()?.takeIf(::isModule) }
        }.awaitAll()
        if (rest.any { (m, t) -> m in VegaParts.NEEDED && t == null }) throw EngineError(tr("{1} could not be installed", info.name))
        val got = JsonObject((listOf("posts" to posts) + rest.mapNotNull { (m, t) -> t?.let { m to it } }).associate { (m, t) -> m to JsonPrimitive(t) })
        val all = tidy(got) ?: got
        platform.writeBytes(path, all.toString().encodeToByteArray())
        forget(path)
    }

    /** Its modules made ready for QuickJS (files/vega-tidy.js); null where that failed, and they are kept as they came. */
    internal suspend fun tidy(modules: JsonObject): JsonObject? = runCatching {
        val js = com.streamlah.res.Res.readBytes("files/vega-tidy.js").decodeToString()
        val o = lax.parseToJsonElement(platform.sky(listOf(js), "", "__vega_tidy(${script(modules.toString())});", 60_000)).jsonObject
        (o["value"] as? JsonObject)?.takeIf { v -> modules.keys.all { (v[it] as? JsonPrimitive)?.isString == true } }
    }.getOrNull()

    /** Which modules a call runs. */
    private fun needs(fn: String) = when (fn) {
        "about" -> listOf("catalog", "posts", "settings"); "catalog" -> listOf("catalog")
        "posts", "search" -> listOf("posts"); "meta" -> listOf("meta"); "episodes" -> listOf("episodes"); "stream" -> listOf("stream")
        "settings", "setting" -> listOf("settings"); else -> emptyList()
    }

    /** What [fn] answered. */
    suspend fun call(i: Installed, fn: String, args: JsonArray, timeoutMs: Long): JsonElement? = run(i.path, i.key, i.info, i.prefs, fn, args, timeoutMs)

    private suspend fun run(path: String, key: String, info: PluginInfo, prefs: Map<String, String>, fn: String, args: JsonArray, timeoutMs: Long): JsonElement? {
        val mods = modulesOf(path)
        val nuvio = nuvioJs ?: com.streamlah.res.Res.readBytes("files/nuvio.js").decodeToString().also { nuvioJs = it }
        val vega = env ?: com.streamlah.res.Res.readBytes("files/vega.js").decodeToString().also { env = it }
        if (fn == "episodes" && "episodes" !in mods) throw EngineError(tr("The source gave nothing for this title"))
        val setup = listOf(
            nuvio.replace("__NUVIO_SCRAPER_ID__", JsonPrimitive(info.internalName).toString()).replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""),
            "globalThis.__VEGA_NAME__ = ${script(JsonPrimitive(VegaParts.value(info)).toString())};\nglobalThis.__VEGA_STORE__ = ${script(JsonObject(prefs.mapValues { JsonPrimitive(it.value) }).toString())};\n" +
                "globalThis.__VEGA_STATE__ = ${script(state[key] ?: "{}")};",
            vega,
        ) + needs(fn).mapNotNull { m -> mods[m]?.let { wrap(m, it) } }
        val call = "__vega_call(${JsonPrimitive(fn)}, $args);"
        val text = room.withPermit { platform.sky(setup, "", call, timeoutMs) }
        val o = runCatching { lax.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw EngineError(tr("The source failed"))
        (o["prefs"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { set ->
            val now = LinkedHashMap(prefs)
            set.forEach { (k, v) -> val t = (v as? JsonPrimitive)?.contentOrNull; if (t == null) now.remove(k) else now[k] = t }
            keep(key, now)
        }
        (o["state"] as? JsonObject)?.toString()?.takeIf { it.length <= 64_000 }?.let { lock.withLock { state[key] = it } }
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw EngineError(said(it.lineSequence().first().take(200))) }
        return o["value"]?.takeIf { it !is JsonNull }
    }

    /** What vega.js says it can't do, in the person's words; a provider's own error as it wrote it. */
    private fun said(error: String) = error.substringAfter("Error: ").trim().let { e ->
        when {
            // A provider puts its own words before it ("UHDMovies metadata failed: …").
            "streamlah:webview" in e -> tr("This source's site asks to be opened in a browser first, and that didn't work")
            e.startsWith("streamlah:missing:") -> tr("The source failed")
            else -> error
        }
    }

    companion object {
        /**
         * JavaScript (or JSON put in it) with every letter beyond ASCII written as an escape (\\u2013), as esbuild writes its own:
         * QuickJS here cuts a script with such letters short at its end ("unexpected end of string"). An escape means the
         * same in a string, a template, a regular expression and a name, and nothing in a comment.
         */
        fun script(code: String): String {
            if (code.all { it.code < 0x80 }) return code
            val out = StringBuilder(code.length + 64)
            for (c in code) if (c.code < 0x80) out.append(c) else out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            return out.toString()
        }
        /** A module run as Vega runs one: CommonJS, in a function of its own, what it exports kept by its name. */
        fun wrap(name: String, code: String) = "globalThis.__vega_mod = globalThis.__vega_mod || {};\n" +
            "globalThis.__vega_mod[${JsonPrimitive(name)}] = (function () { var module = { exports: {} }; (function (exports, module, require) {\"use strict\";\n" +
            "${script(code)}\n}).call(undefined, module.exports, module, function () { return {}; }); return module.exports; })();"
    }
}

/** A Vega provider's episode or film: each of its ways asked at once (a few at a time), their streams together. */
suspend fun vegaStreams(ways: List<VegaParts.Way>, source: Source, ask: suspend (VegaParts.Way) -> JsonElement?): Streams = coroutineScope {
    if (ways.isEmpty()) throw EngineError(tr("No streams found"))
    val gate = Semaphore(3)
    val named = ways.size > 1
    var failed: Throwable? = null
    val got = ways.take(24).map { w -> async { gate.withPermit { try { VegaParts.streams(ask(w), w, named, source) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { failed = failed ?: t; null } } } }.awaitAll().filterNotNull()
    val all = Streams(got.flatMap { it.links }.distinctBy { it.url }, got.flatMap { it.subtitles }.distinctBy { it.url })
    if (all.links.isEmpty() && failed != null) throw failed!!
    all
}

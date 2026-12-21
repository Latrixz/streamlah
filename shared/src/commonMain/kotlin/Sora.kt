package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/**
 * Sora's modules (and Luna's, and the other apps that read them): each a manifest (sourceName, scriptUrl, type…) and one
 * script of global async functions (searchResults, extractDetails, extractEpisodes, extractStreamUrl; a manga module's
 * extractChapters and extractImages, a novel module's extractChapters and extractText). A list is a registry of them
 * ({"modules": [{id, name, manifestUrl…}]}, as xdfkenny's library has), an array of manifests, or one manifest alone.
 * Each runs as a Mangayomi extension does ([MangayomiPlugins]) over sora.js, which answers as mangayomi.js does. A title's url,
 * a chapter's and an episode's [Episode.data] are the module's own.
 */
object SoraParts {
    const val VIDEO = "video"
    const val MANGA = "manga"
    const val NOVEL = "novel"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

    /** One module's manifest: its name and its script. */
    fun isModule(o: JsonObject) = o.s("sourceName") != null && (o.s("scriptUrl") ?: o.s("scriptURL")) != null
    /** A registry of modules: each names the manifest it is at. */
    fun isRegistry(o: JsonObject) = (o["modules"] as? JsonArray)?.let { a -> a.isNotEmpty() && a.all { (it as? JsonObject)?.s("manifestUrl") != null } } == true
    fun isList(entries: List<JsonObject>) = entries.isNotEmpty() && entries.all(::isModule)

    /** sora://, luna:// and the like: the address a link of theirs gives (?url=…). */
    fun address(link: String): String? {
        val scheme = link.substringBefore("://", "").lowercase()
        if (scheme !in setOf("sora", "luna", "tsumi", "hiyoku", "eclipse", "shirox", "mojuru")) return null
        return Regex("[?&]url=([^&]+)").find(link)?.groupValues?.get(1)?.let(::unescaped)?.takeIf { it.startsWith("http") }
    }

    /** What it is, as sora.js is told: its type ("anime", "movies/shows", "mangas", "novels"). */
    fun kindOf(type: String?): String = type.orEmpty().lowercase().let { t -> if ("manga" in t || "comic" in t) MANGA else if ("novel" in t) NOVEL else VIDEO }
    fun kindOf(info: PluginInfo): String = when (info.tvTypes?.firstOrNull()) { MangaParts.KIND -> MANGA; NovelParts.KIND -> NOVEL; else -> VIDEO }

    /** What a module plays or is read as, by the app's kinds. */
    fun types(type: String?): List<String> {
        val t = type.orEmpty().lowercase()
        return when (kindOf(t)) {
            MANGA -> listOf(MangaParts.KIND)
            NOVEL -> listOf(NovelParts.KIND)
            else -> {
                val anime = "anime" in t
                val shows = "show" in t || "series" in t || "drama" in t
                val films = "movie" in t || "film" in t
                when {
                    "live" in t -> listOf("Live")
                    anime && !shows && !films -> listOf(MangaParts.ANIME, "AnimeMovie")
                    anime -> listOf("TvSeries", "Movie", MangaParts.ANIME)
                    shows || films -> listOfNotNull("TvSeries".takeIf { shows }, "Movie".takeIf { films })
                    else -> listOf(MangaParts.ANIME)
                }
            }
        }
    }

    /** Its language as a code, from the name it gives ("English", "Spanish (LAT)"); null for several or none said. */
    private fun language(said: String?): String? {
        val t = said?.substringBefore('(')?.substringBefore('/')?.trim()?.ifEmpty { null } ?: return null
        if (t.lowercase() in setOf("multi", "multiple", "all", "various")) return null
        return NovelParts.language(t) ?: t.lowercase().takeIf { it.length == 2 }
    }

    /** Its internal name: by its script's place, so that the same module from two lists is the same one. */
    private fun nameOf(script: String) = "sora-" + script.substringAfter("://").substringBefore('?').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').takeLast(80)

    /** One module from its manifest at [manifest]; null where it isn't one. [entry]: what a registry said of it (its id, category, whether it is still kept). */
    fun plugin(o: JsonObject, manifest: String, entry: JsonObject? = null): PluginInfo? {
        if (!isModule(o)) return null
        val script = (o.s("scriptUrl") ?: o.s("scriptURL"))!!.let { if (it.startsWith("http")) it else manifest.substringBefore('?').substringBeforeLast('/') + "/" + it.trimStart('.', '/') }
        val type = o.s("type") ?: entry?.s("category")
        val about = buildJsonObject {
            put("sora", kindOf(type)); put("manifest", manifest)
            o.s("baseUrl")?.let { put("baseUrl", it) }
            o.s("streamType")?.let { put("streamType", it) }
            o.s("quality")?.let { put("quality", it) }
        }
        val author = (o["author"] as? JsonObject)?.s("name") ?: o.s("author")
        val gone = entry?.b("discontinued") == true
        return PluginInfo(
            nameOf(script), o.s("sourceName")!!, script, NovelParts.version(o.s("version")), if (gone) 0 else 1,
            listOfNotNull(author, o.s("quality"), o.s("streamType")?.takeIf { kindOf(type) == VIDEO }).joinToString(" · ").ifEmpty { null },
            language(o.s("language")), o.s("iconUrl") ?: entry?.s("iconUrl"), types(type), o.b("nsfw") || o.b("adult"),
            sites = listOfNotNull(o.s("baseUrl")), myo = about.toString(), sora = true,
        )
    }

    /** Where a manifest is: a registry's entry's own, else its script's when it was put in the registry whole. */
    fun manifestOf(entry: JsonObject): String? = entry.s("manifestUrl")

    /**
     * A registry's modules, each from its own manifest (fetched by [get], a few at a time), else from what the registry
     * says of it. Those kept for another app beside one of the same name ("-eclipse", "-kanzen", "-shirox") are left out.
     */
    suspend fun registry(url: String, o: JsonObject, get: suspend (String) -> String): Repo = coroutineScope {
        val entries = (o["modules"] as JsonArray).mapNotNull { it as? JsonObject }
        val ids = entries.mapNotNull { it.s("id") }.toSet()
        val wanted = entries.filter { e -> val id = e.s("id").orEmpty(); OTHER_APPS.none { id.endsWith(it) && id.removeSuffix(it) in ids } }
        val gate = Semaphore(12)
        val plugins = wanted.map { e ->
            async {
                val at = manifestOf(e) ?: return@async null
                val m = if (isModule(e)) e else gate.withPermit { runCatching { Json.parseToJsonElement(get(at)).jsonObject }.getOrNull() } ?: return@async null
                plugin(m, at, e)
            }
        }.awaitAll().filterNotNull().distinctBy { it.internalName }
        Repo(url, o.s("name") ?: maker(url, o.s("repo")), null, plugins, o.s("description"), sora = true)
    }
    private val OTHER_APPS = listOf("-eclipse", "-kanzen", "-shirox", "-dartotsu", "-anymex")

    /** A list that is manifests alone, or one manifest: its modules. */
    fun repo(url: String, manifests: List<JsonObject>) =
        Repo(url, if (manifests.size == 1) manifests[0].s("sourceName")!! else maker(url, null), manifests.singleOrNull()?.s("iconUrl"), manifests.mapNotNull { plugin(it, url) }.distinctBy { it.internalName }, null, sora = true)

    /** Who keeps it: the GitHub account it is in, else the place it is kept. */
    private fun maker(url: String, repo: String?): String {
        val at = repo ?: url
        Regex("""(?:raw\.githubusercontent\.com|github\.com)/([^/]+)/""").find(at)?.let { return it.groupValues[1] }
        Regex("""cdn\.jsdelivr\.net/gh/([^/]+)/""").find(at)?.let { return it.groupValues[1] }
        return url.substringAfter("://").substringBefore('/')
    }

    /** Its one source: searched, as Sora's are (an empty search is its home, where that gives any). */
    fun source(info: PluginInfo, key: String) =
        Source(info.name, key, info.language, true, listOf(MangayomiParts.POPULAR), info.iconUrl, info.tvTypes.orEmpty(), myo = true)

    /** What sora.js is told of it: {kind, base, agent}. */
    fun setup(info: PluginInfo): JsonObject {
        val o = info.myo?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        // A request that names no agent goes as the app (Sora's own name a plain one): MangaDex turns away a browser's from what isn't one.
        return buildJsonObject { put("kind", o?.s("sora") ?: kindOf(info)); put("base", o?.s("baseUrl") ?: info.sites.firstOrNull().orEmpty()); put("agent", PICTURE_AGENT) }
    }
}

package com.streamlah

import kotlinx.serialization.json.*

/**
 * Yorin's extensions (github.com/harold0011/ext-index and lists like it): an index.json of manga extensions (Mihon's
 * sources written again in JavaScript, at its host's API level 2) and a media.json beside it of anime (mediaApi 1), one
 * list here. Each is a .js file, checked against its SHA-256, run as a Mangayomi extension is ([MangayomiPlugins]) over
 * yorin.js, which answers as mangayomi.js does; a media source has Yorin's prelude (yorin-media.js) as well. A title's url,
 * a chapter's and an episode's [Episode.data] are the extension's own.
 */
object YorinParts {
    const val MANGA = "manga"
    const val MEDIA = "media"
    /** The two kinds' lists, side by side: either one added brings the other. */
    private val FILES = listOf("index.json", "media.json")
    /** The host API levels written here: a manga extension's, a media source's. */
    private const val API = 2
    private const val MEDIA_API = 1

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

    /** A list of Yorin's: each entry names its package, its file and the file's SHA-256. */
    fun isList(entries: List<JsonObject>) = entries.isNotEmpty() && entries.all { it.s("pkg") != null && it.s("file") != null && it.s("sha256") != null && it.s("name") != null }

    /** A list's address and the other kind's beside it, where it is one of the two. */
    fun siblings(url: String): List<String> {
        val file = url.substringBefore('?').substringAfterLast('/')
        if (file !in FILES) return listOf(url)
        val dir = url.substringBefore('?').substringBeforeLast('/')
        return listOf(url) + FILES.filter { it != file }.map { "$dir/$it" }
    }

    private fun media(o: JsonObject) = o.s("kind") == MEDIA || o["mediaApi"] != null

    /** What a media source plays, as the app's kinds; anime where it says nothing. */
    private fun types(o: JsonObject): List<String> = (o["type"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
        .map { when (it) { "movie" -> "Movie"; "tv" -> "TvSeries"; else -> MangaParts.ANIME } }.distinct().ifEmpty { listOf(MangaParts.ANIME) }

    /** One entry of a list at [list]; null where it isn't one, or needs a host newer than the one here. */
    fun plugin(o: JsonObject, list: String): PluginInfo? {
        val pkg = o.s("pkg") ?: return null
        val name = o.s("name") ?: return null
        val file = o.s("file") ?: return null
        val sha = o.s("sha256")?.lowercase() ?: return null
        val media = media(o)
        if (media && (o.i("mediaApi") ?: 1) > MEDIA_API || !media && (o.i("api") ?: API.toLong()) > API) return null
        val dir = list.substringBefore('?').substringBeforeLast('/')
        fun at(path: String) = if (path.startsWith("http")) path else "$dir/${path.trimStart('/')}"
        val sites = if (media) listOfNotNull(o.s("baseUrl")) else (o["sources"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.s("baseUrl") }.distinct()
        val about = buildJsonObject { put("yorin", if (media) MEDIA else MANGA); put("sha256", sha); o.s("id")?.let { put("id", it) } }
        return PluginInfo(
            "yrn-$pkg", name, at(file), (o.i("versionCode") ?: 0).toInt(), 1, o.s("versionName"), o.s("lang")?.lowercase()?.takeIf { it != "all" && it != "multi" },
            o.s("icon")?.let(::at), if (media) types(o) else listOf(MangaParts.KIND), o.b("nsfw"), sites = sites, myo = about.toString(), yorin = true,
        )
    }

    /** Its name: Yorin's where it is the one Yorin's app reads, a GitHub repository's, else where it is kept. */
    fun repo(url: String, entries: List<JsonObject>): Repo {
        val github = Regex("""raw\.githubusercontent\.com/([^/]+)/([^/]+)/""").find(url)?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }
        val name = if (github?.lowercase() == "harold0011/ext-index") "Yorin" else github ?: url.substringAfter("://").substringBefore('/')
        return Repo(url, name, null, entries.mapNotNull { plugin(it, url) }.distinctBy { it.internalName }, null, yorin = true)
    }

    /** Which kind it is, as yorin.js is told: "manga" or "media". */
    fun kindOf(info: PluginInfo): String = info.myo?.let { runCatching { Json.parseToJsonElement(it).jsonObject.s("yorin") }.getOrNull() } ?: MANGA
    /** The SHA-256 its list gives its file. */
    fun shaOf(info: PluginInfo): String? = info.myo?.let { runCatching { Json.parseToJsonElement(it).jsonObject.s("sha256") }.getOrNull() }
    /** A media source's id, as its list gives it. */
    fun idOf(info: PluginInfo): String? = info.myo?.let { runCatching { Json.parseToJsonElement(it).jsonObject.s("id") }.getOrNull() }

    /**
     * Its sources, as its "about" answers: those in a language the person reads (all where none is), named apart by their
     * language where they share a name (MangaDex's), each knowing its place among them.
     */
    fun sources(info: PluginInfo, key: String, about: JsonObject, reads: Set<String>): List<Source> {
        val media = kindOf(info) == MEDIA
        val all = (about["sources"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val wanted = all.filter { (it.s("lang") ?: "all").substringBefore('-').lowercase() in reads + "all" + "multi" }.ifEmpty { all }
        val names = wanted.groupingBy { it.s("name") }.eachCount()
        return wanted.mapNotNull { x ->
            val name = x.s("name") ?: return@mapNotNull null
            val lang = x.s("lang")?.takeIf { it != "all" && it != "multi" }
            Source(
                if ((names[name] ?: 0) > 1 && lang != null) "$name (${lang.uppercase()})" else name, key, lang, true,
                if (media) listOf(MangayomiParts.POPULAR) else listOfNotNull(MangayomiParts.POPULAR, MangayomiParts.LATEST.takeIf { x["supportsLatest"]?.jsonPrimitive?.booleanOrNull != false }),
                info.iconUrl, info.tvTypes.orEmpty(), myo = true, yorin = x.i("index")?.toInt() ?: 0,
            )
        }.distinctBy { it.id }
    }
}

package com.streamlah

import kotlinx.serialization.json.*

/**
 * Tachiyomi (Mihon) manga extensions, as the manga host (engine-manga) answers about them: their lists, sources,
 * titles and chapters, made into the app's own kinds. A chapter's [Episode.data] is the chapter as the host gave it.
 * Aniyomi's anime extensions alike: their titles are [ANIME], played, and an episode's data is the episode.
 */
/**
 * The sign-in an extension's own client gives its server only once turned away (Komga's: HTTP Basic after a 401), by the
 * server's address, as the manga host found it on loading the extension: added to the covers asked of that server alone
 * ([poster]). Kept in memory only, never with a title, synced or backed up: the extension's settings hold it already.
 */
object SignIns {
    // Swapped whole as it changes: read while pictures load on other threads.
    private var by: Map<String, Map<String, String>> = emptyMap()
    /** Of [by], those kept on this device for the next start ([Store]): not a private space's. */
    var kept: Map<String, Map<String, String>> = emptyMap(); private set
    /** Whether one taken now is kept (no private space open), and told when they change. */
    var keeping: () -> Boolean = { true }
    var onKept: () -> Unit = {}
    fun take(o: JsonObject) {
        val host = (o["host"] as? JsonPrimitive)?.contentOrNull?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return
        val port = (o["port"] as? JsonPrimitive)?.intOrNull ?: return
        val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
        val key = "$host:$port"
        if (by[key] == headers.ifEmpty { null }) return
        by = if (headers.isEmpty()) by - key else by + (key to headers)
        if (keeping()) { kept = if (headers.isEmpty()) kept - key else kept + (key to headers); onKept() }
    }
    /** Those kept from before, until their extensions load and say again. */
    fun restore(all: Map<String, Map<String, String>>) { by = all + by; kept = all + kept }
    fun forget(url: String) { val key = keyOf(url) ?: return; if (key in by) take(buildJsonObject { put("host", key.substringBeforeLast(':')); put("port", key.substringAfterLast(':').toInt()) }) }
    /** What to add to a request to [url]: its server's sign-in, where one is known. */
    fun of(url: String): Map<String, String>? {
        val known = by
        if (known.isEmpty()) return null
        return known[keyOf(url) ?: return null]
    }
    private fun keyOf(url: String): String? {
        val scheme = url.substringBefore("://", "").lowercase().takeIf { it == "http" || it == "https" } ?: return null
        val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val (host, port) = if (authority.startsWith("[")) authority.substringBefore(']').removePrefix("[") to authority.substringAfter(']').removePrefix(":")
            else authority.substringBefore(':') to authority.substringAfter(':', "")
        val number = port.toIntOrNull() ?: if (scheme == "https") 443 else 80
        return "${host.lowercase()}:$number"
    }
    /**
     * Whether [url] is on a person's own server: one an extension signs in to ([of]), or one at home (a private or local
     * address). Its covers are never put in place of by another of the same name (AniList's, TMDB's): a library's "Infinity"
     * (Marvel's) showed a Korean webtoon's (Discord, 2026-12-23).
     */
    fun own(url: String?): Boolean {
        if (url == null) return false
        if (of(url) != null) return true
        val authority = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringAfterLast('@')
        val host = (if (authority.startsWith("[")) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')).lowercase()
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa") || host.endsWith(".ts.net") || host == "::1" || host.startsWith("fd") && ':' in host || host.startsWith("fe80:")) return true
        val n = host.split('.').map { it.toIntOrNull() ?: return false }.takeIf { it.size == 4 } ?: return false
        return n[0] == 10 || n[0] == 127 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31 || n[0] == 100 && n[1] in 64..127 || n[0] == 169 && n[1] == 254
    }
}

internal object MangaParts {
    const val KIND = "Manga"
    const val ANIME = "Anime"
    /** What Aniyomi's packages, and so its sources' ids here, begin with. */
    const val ANIYOMI = "eu.kanade.tachiyomi.animeextension."
    /** What Tsundoku's novel extensions' packages begin with (NovelSourcery's list): Mihon's kind, their titles novels. */
    const val TSUNDOKU = "eu.kanade.tachiyomi.novelextension."
    /** What IReader's extensions' packages begin with (ireader.armtl.ar): run by the manga host too, their titles novels. */
    const val IREADER = "ireader."
    const val POPULAR = "popular"
    const val LATEST = "latest"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }

    /** [exact]: what is read tells sites for adults from those that merely have some ([PluginInfo.adultOnly]). */
    fun repo(url: String, o: JsonObject, exact: Boolean = false): Repo {
        val anime = (o["anime"] as? JsonPrimitive)?.booleanOrNull == true
        return Repo(
            url, o.s("name") ?: url, o.s("icon"),
            (o["extensions"] as? JsonArray).orEmpty().mapNotNull { e ->
                val x = e as? JsonObject ?: return@mapNotNull null
                val novel = !anime && ((x["novel"] as? JsonPrimitive)?.booleanOrNull == true || x.s("package").orEmpty().let { p -> p.startsWith(TSUNDOKU) || p.startsWith(IREADER) })
                PluginInfo(
                    x.s("package") ?: return@mapNotNull null, x.s("name") ?: x.s("package")!!, x.s("apk") ?: return@mapNotNull null,
                    // A Kotatsu source its makers marked broken is as one marked down.
                    (x["version"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0, if ((x["broken"] as? JsonPrimitive)?.booleanOrNull == true) 0 else 1, x.s("versionName"), x.s("lang"), x.s("icon"), listOf(if (anime) ANIME else if (novel) NovelParts.KIND else KIND),
                    (x["nsfw"] as? JsonPrimitive)?.booleanOrNull == true, if (anime) null else x.s("jar"), anime = anime,
                    sites = (x["sites"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } },
                    adultOnly = exact && (x["nsfw"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            },
            o.s("website"), manga = true, anime = anime,
        )
    }

    /** Mihon's list in JSON (NetworkExtensionStore, as Keiyoushi's index.json): its name, its signing key, its extensions in it or elsewhere. */
    fun isStore(o: JsonObject) = o["signingKey"] is JsonPrimitive && (o["extensionList"] is JsonObject || o["extensionListUrl"] is JsonPrimitive)

    /**
     * [store] read as the manga host reads its index.pb ([repo]): its numbers may be written as words ("106001"), its warnings
     * by name ("CONTENT_WARNING_NSFW"). An extension's languages are its sources'; one alone is its own, else "all".
     */
    fun store(url: String, store: JsonObject, list: JsonObject): Repo {
        val all = (list["extensions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return repo(url, buildJsonObject {
            put("name", store.s("name") ?: url); store.s("iconUrl")?.let { put("icon", it) }
            ((store["contact"] as? JsonObject)?.s("website"))?.let { put("website", it) }
            if (all.any { it.s("packageName").orEmpty().startsWith(ANIYOMI) }) put("anime", true)
            putJsonArray("extensions") {
                for (e in all) addJsonObject {
                    val res = e["resources"] as? JsonObject
                    val sources = (e["sources"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    val langs = sources.mapNotNull { it.s("language") }.toSet()
                    val warning = (e["contentWarning"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if ((e["isNovel"] as? JsonPrimitive)?.booleanOrNull == true) put("novel", true)
                    put("name", e.s("name")); put("package", e.s("packageName")); put("apk", res?.s("apkUrl")); put("jar", res?.s("jarUrl")); put("icon", res?.s("iconUrl"))
                    put("lib", e.s("extensionLib")); put("version", e.s("versionCode")?.toLongOrNull() ?: 0); put("versionName", e.s("versionName"))
                    // 3 is for adults; 2, mixed, is most general sites (MangaDex).
                    put("nsfw", warning == "CONTENT_WARNING_NSFW" || warning == "NSFW" || (warning.toIntOrNull() ?: 0) >= 3)
                    put("lang", if (langs.size == 1) langs.first() else "all")
                    putJsonArray("sites") { sources.mapNotNull { it.s("homeUrl") }.distinct().forEach { add(it) } }
                }
            }
        }, exact = true)
    }

    /** The sources of a loaded extension: those in the languages read here, else all of them; names told apart by language. */
    fun sources(o: JsonObject, key: String, icon: String?, reads: Set<String>): List<Source> {
        val all = (o["sources"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val wanted = all.filter { (it.s("lang") ?: "all").substringBefore('-').lowercase() in reads + "all" }.ifEmpty { all }
        val names = wanted.groupingBy { it.s("name") }.eachCount()
        return wanted.mapNotNull { x ->
            val name = x.s("name") ?: return@mapNotNull null
            val lang = x.s("lang")
            val anime = (x["anime"] as? JsonPrimitive)?.booleanOrNull == true
            // A server signed in to no more (its password taken away) loses it here too.
            (x["signIn"] as? JsonObject)?.let(SignIns::take) ?: x.s("baseUrl")?.let(SignIns::forget)
            val novel = !anime && ((x["novel"] as? JsonPrimitive)?.booleanOrNull == true || (o["novel"] as? JsonPrimitive)?.booleanOrNull == true)
            Source(
                if ((names[name] ?: 0) > 1 && lang != null) "$name (${lang.uppercase()})" else name, key, lang, true,
                listOfNotNull(POPULAR, if ((x["latest"] as? JsonPrimitive)?.booleanOrNull == true) LATEST else null),
                icon, listOf(if (anime) ANIME else if (novel) NovelParts.KIND else KIND), manga = x.s("id"), headers = (x["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap(),
                anime = anime,
            )
        }
    }

    fun title(o: JsonObject, source: Source): Title? =
        Title(o.s("title") ?: return null, o.s("url") ?: return null, source.id, o.s("cover"), source.headers, if (source.anime) ANIME else if (source.hostNovel) NovelParts.KIND else KIND, memo = memo(o))
    private fun memo(o: JsonObject) = (o["memo"] as? JsonObject)?.takeIf { it.isNotEmpty() }

    fun page(o: JsonObject, source: Source) = Page((o["items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { m -> title(m, source) } }.distinctBy { it.url }, (o["more"] as? JsonPrimitive)?.booleanOrNull == true)

    /** Whether [chapters] are of more than one group, and some chapter is there from two of them: then they are chosen between. */
    internal fun scanlations(chapters: List<JsonObject>): Boolean {
        fun by(c: JsonObject) = c.s("scanlator")?.trim()?.takeIf { it.isNotEmpty() }
        if (chapters.mapTo(HashSet()) { by(it) }.size < 2) return false
        // A number below 0 is a source's way of saying it has none: then its name's.
        val numbered = chapters.mapNotNull { c -> numberOf(c)?.let { it to by(c) } }
        return numbered.groupBy({ it.first }, { it.second }).values.any { it.toSet().size > 1 }
    }

    fun details(t: Title, o: JsonObject, source: Source): Details {
        val m = o["manga"] as? JsonObject ?: JsonObject(emptyMap())
        val chapters = (o["chapters"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val people = listOfNotNull(m.s("author")?.let { Person(it, null, tr("Story")) }, m.s("artist")?.takeIf { it != m.s("author") }?.let { Person(it, null, tr("Art")) })
        return Details(
            t.copy(name = m.s("title") ?: t.name, poster = m.s("cover") ?: t.poster, type = if (source.hostNovel) NovelParts.KIND else KIND, memo = memo(m) ?: t.memo),
            m.s("description")?.let(::unmarked)?.replace(Regex("\\s*\\n\\s*"), "  "), null,
            (m["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            null, null,
            // The source lists the newest first. Where it has a chapter from more than one group (each group's scanlation), each
            // chapter carries its group, which the page chooses between, and a chapter read goes on to the next one of its group.
            chapters.reversed().let { all ->
                val groups = scanlations(all)
                all.map { c ->
                    val n = numberOf(c)
                    val by = c.s("scanlator")?.trim()?.takeIf { it.isNotEmpty() }
                    Episode(c.s("name") ?: n?.let { tr("Chapter {1}", number(it)) }, null, n?.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.toInt(), c.toString(), null, by, if (groups) by ?: tr("Unknown group") else null,
                        uploadedAt(c.s("date")))
                }
            },
            emptyList(), people,
            when ((m["status"] as? JsonPrimitive)?.intOrNull) { 1 -> "Ongoing"; 2, 4 -> "Completed"; else -> null },
            // Its own page on the source's site, as the extension makes it.
            ids = listOfNotNull(o.s("web")?.let { "web" to it }).toMap(),
        )
    }

    /**
     * An anime's details and its episodes (an episode's data is the episode as the host gave it, which it is asked its
     * videos with), or, for one in seasons, the seasons as titles of their own beneath it.
     */
    fun animeDetails(t: Title, o: JsonObject, source: Source): Details {
        val a = o["anime"] as? JsonObject ?: JsonObject(emptyMap())
        val episodes = (o["episodes"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val seasons = (o["seasons"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { s -> title(s, source) } }
        val people = listOfNotNull(a.s("author"), a.s("artist")).distinct().map { Person(it, null, null) }
        return Details(
            t.copy(name = a.s("title") ?: t.name, poster = a.s("cover") ?: t.poster, type = ANIME, memo = memo(a) ?: t.memo),
            a.s("description")?.let(::unmarked)?.replace(Regex("\\s*\\n\\s*"), "  "), a.s("background"),
            (a["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            null, null,
            // The source lists the newest first.
            episodes.reversed().map { c ->
                val n = numberOf(c)
                Episode(c.s("name") ?: n?.let { tr("Episode {1}", number(it)) }, null, n?.takeIf { it == kotlin.math.floor(it) }?.toInt(), c.toString(), c.s("preview"), c.s("summary"), null)
            },
            seasons, people,
            when ((a["status"] as? JsonPrimitive)?.intOrNull) { 1 -> "Ongoing"; 2, 4 -> "Completed"; else -> null },
            ids = listOfNotNull(o.s("web")?.let { "web" to it }).toMap(),
        )
    }

    /** An episode's videos, as the host found them: each with what it is asked with, its subtitles beside it. */
    fun streams(a: JsonArray): Streams {
        val all = a.mapNotNull { it as? JsonObject }
        val links = all.mapNotNull { v ->
            val url = v.s("url") ?: return@mapNotNull null
            val type = when {
                url.startsWith("magnet:") -> "MAGNET"
                url.substringBefore('?').endsWith(".torrent") -> "MAGNET"
                url.substringBefore('?').lowercase().endsWith(".m3u8") || "m3u8" in url.lowercase() -> "M3U8"
                url.substringBefore('?').lowercase().endsWith(".mpd") -> "DASH"
                else -> "VIDEO"
            }
            val headers = (v["headers"] as? JsonObject)?.mapNotNull { (k, x) -> (x as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            val audio = (v["audio"] as? JsonArray).orEmpty().mapNotNull { a -> (a as? JsonObject)?.let { o -> AudioFile(o.s("lang") ?: "", o.s("url") ?: return@mapNotNull null) } }
            Stream(plainLabel(v.s("name") ?: "").ifEmpty { tr("Stream") }, url, (v["quality"] as? JsonPrimitive)?.intOrNull ?: 0, type, headers, false, audio = audio) to headers
        }
        val subtitles = all.zip(links.map { it.second }).flatMap { (v, headers) ->
            (v["subtitles"] as? JsonArray).orEmpty().mapNotNull { s -> (s as? JsonObject)?.let { o -> Subtitle(plainLabel(o.s("lang") ?: "").ifEmpty { tr("Subtitle") }, o.s("url") ?: return@mapNotNull null, headers) } }
        }.distinctBy { it.url }
        // The source's own choice first, as Aniyomi plays it.
        val preferred = all.mapIndexedNotNull { i, v -> i.takeIf { (v["preferred"] as? JsonPrimitive)?.booleanOrNull == true } }.toSet()
        val ordered = links.withIndex().sortedBy { if (it.index in preferred) 0 else 1 }.map { it.value.first }
        return Streams(ordered.distinctBy { it.url }, subtitles)
    }

    /**
     * A source's filters as one category the app's category page shows: a filter's key is its place ("3", or "5.12" in a
     * group), which the host sets back ("set"). Text filters are the page's own search; sorts are its sort.
     */
    fun category(filters: JsonArray): Category? {
        val out = ArrayList<CategoryFilter>(); var sorts = emptyList<Choice>()
        fun add(o: JsonObject, path: String) {
            // A Kotatsu source's are named in the app's own words ("own"), some of their choices too ("ownValues"), its languages by their codes ("langs").
            val own = (o["own"] as? JsonPrimitive)?.booleanOrNull == true; val ownValues = (o["ownValues"] as? JsonPrimitive)?.booleanOrNull == true
            val langs = (o["langs"] as? JsonPrimitive)?.booleanOrNull == true
            fun value(v: String) = if (langs) languageNamed(v) else KotatsuParts.said(v, ownValues)
            val name = (o.s("name") ?: "").let { KotatsuParts.said(it, own) }
            when (o.s("type")) {
                // The first is the source's own default ("All", "Any"): the page's All, which leaves it be.
                "select" -> out += CategoryFilter(path, name, (o["values"] as? JsonArray).orEmpty().mapIndexedNotNull { i, v -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { i > 0 }?.let { Choice("$i", value(it)) } })
                "check" -> out += CategoryFilter(path, name, listOf(Choice("1", tr("On"))))
                "tri" -> out += CategoryFilter(path, name, listOf(Choice("1", tr("Include")), Choice("2", tr("Exclude"))))
                // A Kotatsu source has some only one way (said without an arrow), and names A to Z upwards first.
                "sort" -> if (sorts.isEmpty()) {
                    fun at(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.toSet()
                    val oneWay = at("oneWay"); val upFirst = at("upFirst")
                    sorts = (o["values"] as? JsonArray).orEmpty().mapIndexedNotNull { i, v -> (v as? JsonPrimitive)?.contentOrNull }.flatMapIndexed { i, word ->
                        val label = value(word)
                        when (i) {
                            in oneWay -> listOf(Choice("$path|$i|${if (i in upFirst) "asc" else "desc"}", label))
                            in upFirst -> listOf(Choice("$path|$i|asc", "$label ↑"), Choice("$path|$i|desc", "$label ↓"))
                            else -> listOf(Choice("$path|$i|desc", "$label ↓"), Choice("$path|$i|asc", "$label ↑"))
                        }
                    }
                }
                "group" -> (o["items"] as? JsonArray).orEmpty().forEachIndexed { i, x -> (x as? JsonObject)?.let { add(it, "$path.$i") } }
            }
        }
        filters.forEachIndexed { i, x -> (x as? JsonObject)?.let { add(it, "$i") } }
        if (out.isEmpty() && sorts.isEmpty()) return null
        return Category("filters", tr("Filters"), out, sorts)
    }

    fun number(n: Double) = if (n == kotlin.math.floor(n)) n.toLong().toString() else n.toString()

    private val labelled = Regex("""(?i)(?:chapter|chap|ch\.?|episode|ep\.?|第|#)\s*(\d+(?:\.\d+)?)""")
    private val leading = Regex("""^\s*(\d+(?:\.\d+)?)(?!\S)""")
    /**
     * A chapter's number as its name says it ("Chapter 112.5", "Ch. 3", "45"), for a source that gives none (a Mihon one's -1,
     * as Weeb Central's are): Mihon reads it from the name so, and without it nothing is marked from a tracker or told to one.
     */
    fun numberIn(name: String?): Double? = name?.let { labelled.find(it) ?: leading.find(it) }?.groupValues?.get(1)?.toDoubleOrNull()

    /** A chapter's number where the source gives it, else as its name says it. */
    fun numberOf(c: JsonObject): Double? = (c["number"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0 } ?: numberIn(c.s("name"))
}

/**
 * A novel extension the manga host runs: Tsundoku's (Mihon's kind) or IReader's. Its titles are novels, read in the novel
 * reader, its lists kept with the novels' ones.
 */
val PluginInfo.hostNovel get() = internalName.startsWith(MangaParts.TSUNDOKU) || internalName.startsWith(MangaParts.IREADER)
/** One of IReader's extensions ([PluginInfo.hostNovel]). */
val PluginInfo.ireader get() = internalName.startsWith(MangaParts.IREADER)
/** A source of a novel extension the manga host runs ([PluginInfo.hostNovel]). */
val Source.hostNovel get() = manga != null && NovelParts.KIND in types
/** A list of IReader's extensions. */
val Repo.ireader get() = manga && !anime && plugins.isNotEmpty() && plugins.all { it.ireader }
/** One of a Kotatsu plugin's sources, shown as an extension of its own ([KotatsuParts]): all of the plugin's share its one file. */
val PluginInfo.kotatsu get() = internalName.startsWith(KotatsuParts.PREFIX)
/** A Kotatsu plugin's list: its sources, each an extension, run by the manga host as Mihon's are. */
val Repo.kotatsu get() = manga && !anime && plugins.isNotEmpty() && plugins.all { it.kotatsu }
/** A list of novel extensions the manga host runs (Tsundoku's, NovelSourcery's; IReader's), kept with the novels' lists. */
val Repo.hostNovel get() = manga && !anime && plugins.isNotEmpty() && plugins.all { it.hostNovel }

/** One of a manga source's own settings, as the host reads them off its screen; a group's are in [items]. */
@androidx.compose.runtime.Immutable data class MangaSetting(
    val key: String?, val type: String, val title: String?, val summary: String?, val enabled: Boolean, val value: JsonElement?,
    val entries: List<String>, val values: List<String>, val message: String?, val items: List<MangaSetting>,
) {
    companion object {
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.words(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        fun of(a: JsonArray): List<MangaSetting> = a.mapNotNull { x -> (x as? JsonObject)?.let { o ->
            MangaSetting(o.s("key"), o.s("type") ?: "info", o.s("title"), o.s("summary"), (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false, o["value"],
                o.words("entries"), o.words("values"), o.s("message"), (o["items"] as? JsonArray)?.let { of(it) }.orEmpty())
        } }
    }
}

/** One page of a chapter, as the source gives it: its picture is asked for separately (MangaHost "image"). */
data class MangaPage(val index: Int, val url: String, val image: String?, /** A scrambled one's page as its Yorin extension gave it (JSON), to ask how it goes back together ([Untangle]). */ val tiles: String? = null)

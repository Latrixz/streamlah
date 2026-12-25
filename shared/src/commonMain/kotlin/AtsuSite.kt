package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Atsumaru (atsu.moe), a site of comics: its pages are its scripts', which fill them from its own API, and a title's page shows
 * only some of its chapters until "Show all chapters" is pressed. Read through that API, which answers anyone: its home's
 * lists, its search, a title and all its chapters (each group's, where more than one put a chapter up), and a chapter's pictures.
 * Its novels are read elsewhere: left out.
 */
object AtsuSite {
    const val API = "atsu"
    private const val CDN = "https://cdn.atsu.moe"
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

    fun speaks(address: String) = hostIn(address)?.let { it == "atsu.moe" || it.endsWith(".atsu.moe") } == true
    fun origin(address: String) = Regex("^https?://[^/?#]+").find(address)?.value ?: address.trimEnd('/')

    /** [path]'s answer (from /api/), as JSON; null where it didn't answer so. */
    suspend fun ask(platform: Platform, address: String, path: String): JsonElement? {
        val o = origin(address)
        val a = runCatching { platform.send("$o/api/$path", mapOf("Accept" to "application/json", "Referer" to "$o/"), null, "GET") }.getOrNull() ?: return null
        if (!a.ok) return null
        return runCatching { lax.parseToJsonElement(a.text) }.getOrNull()
    }

    /** A picture of it ("posters/….avif", "/static/pages/…"): on its pictures' server. */
    fun picture(p: String?): String? = p?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("http")) it else CDN + "/static/" + it.removePrefix("/").removePrefix("static/") }

    /** Its home's lists, as it names them: each a row, and its page of all of it. */
    val lists = listOf(
        "hotUpdates" to "Hot Updates", "popular" to "Popular", "topRated" to "Top Rated", "recentlyUpdated" to "Recently Updated",
        "recentlyAdded" to "Recently Added", "rising" to "Rising", "hiddenGems" to "Hidden Gems",
    )

    fun rows(address: String): List<SiteRow> = origin(address).let { o -> lists.map { (key, name) -> SiteRow(name, "$o/explore?sortBy=$key") } }

    /** A list's titles, [limit] from [offset]; Popular's of this week, as its home shows them. */
    suspend fun list(platform: Platform, address: String, key: String, offset: Int, limit: Int): List<JsonElement> {
        val week = if (key == "popular") "&timeframe=weekly" else ""
        return ((ask(platform, address, "home2/$key?offset=$offset&limit=$limit$week") as? JsonObject)?.get("items") as? JsonArray).orEmpty()
    }

    /**
     * A title's chapters as the reader has them: first to last, each read from its own page ([chapterPages]). Where more than one
     * group put chapters up, each is marked with its group, as the page chooses between them (the group of most chapters first).
     */
    fun chapters(mangaId: String, address: String, all: List<JsonElement>, groups: Map<String, String>): List<Episode> {
        val o = origin(address)
        val by = all.mapNotNull { it.s("scanlationMangaId") }
        val several = by.toSet().size > 1
        val most = by.groupingBy { it }.eachCount()
        return all.filter { it.s("id") != null }
            .sortedWith(compareBy<JsonElement> { it.d("number") ?: Double.MAX_VALUE }.thenByDescending { most[it.s("scanlationMangaId")] ?: 0 })
            .map { c ->
                val n = c.d("number")
                val group = c.s("scanlationMangaId")?.let { groups[it] }
                // Its own name, without its number said again ("Chapter 1202: I Want To Live" is "I Want To Live").
                val own = c.s("title")?.let { t -> if (n == null) t.trim() else t.replace(Regex("(?i)^\\s*(chapter|ch\\.?)\\s*${Regex.escape(MangaParts.number(n))}(?![\\d.])\\s*[:：\\-–—.]?\\s*"), "").trim() }?.takeIf { it.isNotEmpty() }
                val name = n?.let { if (own != null) tr("Chapter {1}: {2}", MangaParts.number(it), own) else tr("Chapter {1}", MangaParts.number(it)) } ?: own
                Episode(name, null, n?.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.toInt(), "$o/read/$mangaId/${c.s("id")}", null, group,
                    if (several) group ?: tr("Unknown group") else null, c.l("createdAt"))
            }
    }

    /** A chapter's pictures, top to bottom, from its page's address ("/read/<title>/<chapter>"). */
    suspend fun pages(platform: Platform, url: String): List<String> {
        val m = Regex("/read/([^/?#]+)/([^/?#]+)").find(url) ?: return emptyList()
        val (manga, chapter) = m.destructured
        val r = (ask(platform, url, "read/chapter?mangaId=${encodePart(manga)}&chapterId=${encodePart(chapter)}") as? JsonObject)?.get("readChapter")
        return ((r as? JsonObject)?.get("pages") as? JsonArray).orEmpty()
            .sortedBy { it.d("number") ?: 0.0 }.mapNotNull { picture(it.s("image")) }
    }
}

private fun JsonElement.s(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonElement.d(key: String): Double? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
private fun JsonElement.l(key: String): Long? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.longOrNull
private fun JsonElement.flag(key: String): Boolean? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull
private fun JsonElement.o(key: String): JsonElement? = (this as? JsonObject)?.get(key)

/** Atsumaru's titles, rows, chapters and their pages, read through its API ([AtsuSite]). */
class AtsuShelf(private val platform: Platform, private val server: MediaServer) : ServerShelf {
    private val base get() = server.address
    private val origin get() = AtsuSite.origin(base)
    private val source get() = server.sourceId
    private val size = 30

    /** One of its comics (not its novels, read elsewhere). */
    private fun title(e: JsonElement): Title? {
        val id = e.s("id") ?: return null
        if (e.s("medium") == "Novel") return null
        val poster = e.s("mediumImage") ?: e.s("posterMedium") ?: e.s("image") ?: e.s("poster")
        return Title(e.s("title") ?: id, "$origin/manga/$id", source, AtsuSite.picture(poster), null, type = MangaParts.KIND,
            year = e.d("year")?.toInt(), score = e.d("mbRating")?.takeIf { it > 0 }?.let { kotlin.math.round(it * 10) / 10 })
    }

    private fun keyOf(section: String) = Regex("[?&]sortBy=([A-Za-z]+)").find(section)?.groupValues?.get(1)

    override suspend fun rows(): List<Row> = (server.site?.rows ?: AtsuSite.rows(base)).mapNotNull { r ->
        val key = keyOf(r.url) ?: return@mapNotNull null
        runCatching { AtsuSite.list(platform, base, key, 0, size).mapNotNull(::title) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Row(r.name, it, r.url, more = true) }
    }

    override suspend fun page(section: String, page: Int): Page {
        val key = keyOf(section) ?: return Page(emptyList(), false)
        val got = AtsuSite.list(platform, base, key, (page - 1).coerceAtLeast(0) * size, size)
        return Page(got.mapNotNull(::title), got.size >= size)
    }

    override suspend fun search(query: String): List<Title> {
        val q = query.trim().ifEmpty { return emptyList() }
        return ((AtsuSite.ask(platform, base, "rs/search/series?q=${encodePart(q)}") as? JsonObject)?.get("items") as? JsonArray).orEmpty().mapNotNull(::title)
    }

    override suspend fun details(t: Title): Details {
        val id = Regex("/manga/([^/?#]+)").find(t.url)?.groupValues?.get(1) ?: throw ServerError(tr("{1} didn't answer", hostIn(base) ?: base))
        val m = AtsuSite.ask(platform, base, "manga/page?id=${encodePart(id)}")?.o("mangaPage") ?: throw ServerError(tr("{1} didn't answer", hostIn(base) ?: base))
        // All its chapters, as "Show all chapters" asks for them; its page's own few where that didn't answer.
        val all = ((AtsuSite.ask(platform, base, "manga/allChapters?mangaId=${encodePart(id)}") as? JsonObject)?.get("chapters") as? JsonArray)
            ?: (m.o("chapters") as? JsonArray).orEmpty()
        val groups = (m.o("scanlators") as? JsonArray).orEmpty().mapNotNull { g -> g.s("id")?.let { i -> g.s("name")?.let { i to it } } }.toMap()
        val poster = m.o("poster")?.let { it.s("mediumImage") ?: it.s("image") }
        val year = m.l("released")?.let { yearOf(it) }
        val title = t.copy(name = m.s("englishTitle") ?: m.s("title") ?: t.name, poster = AtsuSite.picture(poster) ?: t.poster, type = MangaParts.KIND,
            year = year ?: t.year, score = m.d("avgRating")?.takeIf { it > 0 }?.let { kotlin.math.round(it * 10) / 10 } ?: t.score)
        val tags = ((m.o("genres") as? JsonArray).orEmpty() + (m.o("tags") as? JsonArray).orEmpty().filter { it.flag("isSpoiler") != true }).mapNotNull { it.s("name") }.distinct().take(12)
        val people = (m.o("authors") as? JsonArray).orEmpty().mapNotNull { a -> a.s("name")?.let { Person(it, null, if (a.s("type") == "Artist") tr("Art") else tr("Story")) } }.distinctBy { it.name }
        val related = ((m.o("recommendations") as? JsonArray).orEmpty() + (m.o("similarManga") as? JsonArray).orEmpty()).mapNotNull(::title).distinctBy { it.url }
        val status = when (m.s("status")) { "Ongoing" -> "Ongoing"; "Completed" -> "Completed"; else -> null }
        val ids = listOfNotNull(m.s("anilistId")?.let { "anilist" to it }, m.s("malId")?.let { "mal" to it }, "web" to t.url).toMap()
        return Details(title, m.s("synopsis"), AtsuSite.picture(m.o("banner")?.s("url")), tags, null, null, AtsuSite.chapters(id, base, all, groups), related, people,
            status, ids = ids)
    }

    override suspend fun streams(data: String): Streams = Streams(emptyList(), emptyList())

    override suspend fun chapterPages(data: String): List<MangaPage> {
        val pictures = AtsuSite.pages(platform, data)
        if (pictures.isEmpty()) throw ServerError(tr("No pages were found in this chapter"))
        val from = buildJsonObject { put("Referer", "$origin/") }.toString()
        return pictures.mapIndexed { i, p -> MangaPage(i, p, from) }
    }

    /** The year of [ms] (since 1970). */
    private fun yearOf(ms: Long): Int = (1970 + (ms / 86_400_000L) / 365.2425).toInt()
}

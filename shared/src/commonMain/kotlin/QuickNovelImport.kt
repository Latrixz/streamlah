package com.streamlah

import kotlinx.serialization.json.*

/*
 * QuickNovel's backup (Settings → General → Backup data, a QN_Backup_….txt), of the makers of CloudStream and in its form: JSON,
 * `datastore._String` maps keys to values that are themselves JSON text. Read into what a Mihon backup is read into
 * ([MihonBackup]), so the same page and the same import do the rest.
 *  - result_bookmarked/{id}         a novel: name, source (its address), apiName (the site's name there), poster, tags, totalChapters, cachedTime
 *  - result_bookmarked_state/{id}   its shelf: 1 Plan to read, 2 Dropped, 3 Completed, 4 On hold, 5 Reading. One without is on none there
 *  - downloads_data/{id}            a novel in its Downloads: the same, its poster as posterUrl; apiName "Download" is a file on that phone
 *  - result_history/{id}            one opened, as a bookmark is
 *  - reader_epub_position/{name}    the chapter it was left at, from 0: by the novel's name, not its id
 *  - reader_epub_position_read/{name}/{chapter}  when a chapter was opened
 * Its sources are sites that LNReader's plugins read too: a title goes to the plugin of its site, at the address that plugin has for it.
 */

internal const val QUICK = "QUICKNOVEL_"
/** The sites a novel plugin reads, as [quickPlace]'s keys name them. One installed before sites were kept has its site as its description. */
internal fun quickSites(p: PluginInfo) = (p.sites + listOfNotNull(p.description)).mapNotNull(::hostNamed).distinct()
/** Whether a file is JSON by how it begins: no other backup read here is. */
internal fun isJson(b: ByteArray) = b.decodeToString(0, minOf(16, b.size)).trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{")
/** Sites that moved, as QuickNovel itself follows them (or as they send one on), to where a plugin reads them. */
private val quickMoved = mapOf("novelbin.com" to "novelping.com", "novelarrow.com" to "novelping.com", "allnovel.org" to "novelfull.com", "ncode.syosetu.com" to "yomou.syosetu.com")
/** Sites whose plugins write an address from its "/" on: most leave it out, and one of the other kind isn't found. */
private val quickSlashed = setOf("wuxiabox.com", "ranobes.net", "fanmtl.com", "webnovel.com", "novelaenespanol.com", "tunovelaligera.com", "galaxynovels.com", "yomou.syosetu.com",
    "novelmania.com.br", "chrysanthemumgarden.com", "lightnovel.to", "novelasligeras.net", "novelsonline.org", "ranobehub.org")

/** A QuickNovel title's [url] as the key of its source here ([CameFrom.QuickNovel]) and its address there; null where it is no site's. */
internal fun quickPlace(url: String): Pair<String, String>? {
    val was = hostNamed(url) ?: return null
    val site = quickMoved[was] ?: was
    val path = url.substringAfter("://").substringAfter('/', "").substringBefore('#').ifEmpty { return null }
    val at = when (site) {
        "fenrirealm.com", "chikari.moe" -> path.trimEnd('/').substringAfterLast('/')
        "wuxiaworld.com" -> path.trimEnd('/') + "/"
        "wtr-lab.com" -> path.replace(Regex("^([a-z-]+)/novel/(\\d+)/"), "$1/serie-$2/")
        "novelping.com" -> if (path.startsWith("b/")) "novel/" + path.drop(2) else path
        in quickSlashed -> "/$path"
        else -> path
    }
    return QUICK + site to at
}

/** What a site's page put around a novel's name ("… Novel | Read Online on NovelArrow"); a page not found by its address. */
private fun quickName(name: String, url: String): String {
    val bare = name.substringBefore(" | ").let { if ("| Read Online" in name) it.removeSuffix(" Novel") else it }.trim()
    if (bare.isNotEmpty() && !bare.equals("Page Not Found", true)) return bare
    return url.substringBefore('?').trimEnd('/').substringAfterLast('/').removeSuffix(".html").split('-').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.ifEmpty { name }
}

/** Null when [text] isn't a QuickNovel backup, or has no novel of a site. */
fun parseQuickNovelBackup(text: String): MihonBackup? {
    val root = runCatching { Json.parseToJsonElement(text.trim().removePrefix("\uFEFF")).jsonObject }.getOrNull() ?: return null
    val store = (root["datastore"] as? JsonObject)?.get("_String") as? JsonObject ?: return null
    fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: 0
    /** All under [folder], by what follows it. */
    fun all(folder: String) = store.entries.filter { it.key.startsWith("$folder/") }.mapNotNull { (k, v) ->
        (v as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }?.let { k.substring(folder.length + 1) to it } }.toMap()
    fun number(e: JsonElement?) = (e as? JsonPrimitive)?.longOrNull

    val states = all("result_bookmarked_state").mapValues { number(it.value)?.toInt() }
    val shelves = listOf(5 to tr("Reading"), 1 to tr("Plan to read"), 4 to tr("On hold"), 3 to tr("Completed"), 2 to tr("Dropped"))
    val named = shelves.toMap()
    val left = all("reader_epub_position").mapNotNull { (n, v) -> number(v)?.let { n to it.toInt() } }.toMap()
    val opened = HashMap<String, Long>()
    for ((k, v) in all("reader_epub_position_read")) { val n = k.substringBeforeLast('/'); opened[n] = maxOf(opened[n] ?: 0, number(v) ?: continue) }

    class Novel(val key: String, val at: String, val url: String) {
        val names = LinkedHashSet<String>(); val on = LinkedHashSet<String>(); val tags = LinkedHashSet<String>()
        var cover: String? = null; var kept = false; var added = 0L; var total = 0; var looked = false
    }
    val novels = LinkedHashMap<String, Novel>(); val sources = HashMap<String, String>()
    fun take(o: JsonObject): Novel? {
        val url = o.str("source") ?: return null; val name = o.str("name") ?: return null
        val (key, at) = quickPlace(url) ?: return null
        o.str("apiName")?.let { if (key !in sources) sources[key] = it }
        return novels.getOrPut("$key|$at") { Novel(key, at, url) }.also { n ->
            n.names += name
            (o["tags"] as? JsonArray)?.forEach { t -> (t as? JsonPrimitive)?.contentOrNull?.let { n.tags += it } }
            n.cover = n.cover ?: (o.str("poster") ?: o.str("posterUrl"))?.takeIf { it.startsWith("http") }
            n.total = maxOf(n.total, o.num("totalChapters").toInt())
        }
    }
    for ((id, v) in all("result_bookmarked")) {
        val shelf = named[states[id]] ?: continue
        val o = v as? JsonObject ?: continue
        take(o)?.let { it.kept = true; it.on += shelf; it.added = maxOf(it.added, o.num("cachedTime")) }
    }
    for (v in all("downloads_data").values) { val o = v as? JsonObject ?: continue; take(o)?.let { it.kept = true; it.added = maxOf(it.added, o.num("lastUpdated")) } }
    for (v in all("result_history").values) (v as? JsonObject)?.let(::take)?.looked = true
    if (novels.isEmpty()) return null

    // Places go by name: one that two sites have too is marked in both, and is in Keep reading once, from the site it was opened at.
    val sharing = novels.values.flatMap { n -> n.names.map { it to n } }.groupBy({ it.first }, { it.second })
    val manga = novels.values.mapNotNull { n ->
        val name = n.names.filter { it in left }.maxByOrNull { opened[it] ?: 0 }
        val place = name?.let { x ->
            val index = left.getValue(x).coerceAtLeast(0); val of = maxOf(n.total, index + 1)
            val there = sharing.getValue(x).let { l -> l.firstOrNull { it.looked } ?: l.first() } === n
            KotoPlace(index.toLong(), 0, (index.toFloat() / of).coerceAtMost(.99f), of, if (there) opened[x] ?: 0 else 0)
        }
        if (!n.kept && place == null) return@mapNotNull null
        MihonBackup.Manga(n.key, n.at, quickName(n.names.first(), n.url), n.cover, n.kept, n.added, emptyList(), n.on.toList(), emptyMap(), place, nsfwByGenre(n.tags.toList()), NovelParts.KIND)
    }
    if (manga.isEmpty()) return null
    // It names no list of extensions: LNReader's own has the plugins of these sites.
    return MihonBackup(manga, shelves.map { it.second }, sources, emptyList(), cloudRepos = listOf(NovelParts.LIST), app = QUICKNOVEL, sites = sources.keys.associateWith(::importedId))
}
const val QUICKNOVEL = "QuickNovel"

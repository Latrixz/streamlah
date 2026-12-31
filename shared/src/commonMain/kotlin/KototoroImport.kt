package com.streamlah

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * Kototoro's own backup (Settings → Backup and restore → Backup, a .bk.zip; GitHub issue 49), and Kotatsu's, which has the same
 * main parts: a zip of JSON lists without endings. Read into what a Mihon backup is read into ([MihonBackup]), so the same page
 * and the same import do the rest. It says of each title only the chapter it was left at (by a number made from its address) and
 * how far through all of them that is: what was read is worked out once the title's chapters are known ([KotoPlace], [placeAt]).
 */

/** Where a title of an imported backup says it comes from, by its key ([MihonBackup.Manga.source]): Mihon's are plain ids, the others as Kototoro writes them. */
enum class CameFrom { Mihon, Aniyomi, Tsundoku, IReader, LNReader, CloudStream, /** A site, as [quickPlace] says it. */ QuickNovel, /** Kototoro's and Kotatsu's own, Legado's, TVBox's: nothing here gives them. */ Other }
fun cameFrom(key: String) = when {
    key.toLongOrNull() != null -> CameFrom.Mihon
    key.startsWith("ANIYOMI_") -> CameFrom.Aniyomi
    key.startsWith("TSUNDOKU_") -> CameFrom.Tsundoku
    key.startsWith("IREADER_") -> CameFrom.IReader
    key.startsWith("JSON_LNREADER_") -> CameFrom.LNReader
    key.startsWith("CLOUDSTREAM_") -> CameFrom.CloudStream
    key.startsWith("QUICKNOVEL_") -> CameFrom.QuickNovel
    else -> CameFrom.Other
}
/** The id in "ANIYOMI_123", or a Mihon source's as it is. */
fun importedId(key: String) = key.substringAfter('_')
/** Kototoro's key of an LNReader plugin: its site's hash. */
fun lnreaderKey(info: PluginInfo) = "JSON_LNREADER_" + (info.description?.ifBlank { null } ?: info.internalName).hashCode().toUInt().toString(16).uppercase()

/** Where a title was left, as Kototoro keeps it: its number for the chapter, the page (from 0), and how far through [chapters] of them (0 to 1). */
@Serializable data class KotoPlace(val chapter: Long, val page: Int = 0, val percent: Float = -1f, val chapters: Int = 0, val at: Long = 0) {
    val whole get() = percent >= .999f
}

/**
 * A place kept among a title's marks until its chapters are known: it syncs and is backed up as they are, and means nothing to
 * an app that doesn't know it. Never whole (1), so no one counts it as something read.
 */
const val PLACE_MARK = "k|"
fun KotoPlace.asMark(key: String) = "$PLACE_MARK$chapter|$chapters|${if (whole) "all" else ""}|$key" to percent.coerceIn(.01f, .99f)
fun placeOf(mark: String, value: Float): Pair<String, KotoPlace>? {
    val p = mark.removePrefix(PLACE_MARK).split('|', limit = 4)
    if (!mark.startsWith(PLACE_MARK) || p.size < 4) return null
    return p[3] to KotoPlace(p[0].toLongOrNull() ?: return null, 0, if (p[2] == "all") 1f else value, p[1].toIntOrNull() ?: 0)
}

private const val SEED = 1125899906842597L
private fun longHash(s: String): Long { var h = SEED; for (c in s) h = 31 * h + c.code; return h and Long.MAX_VALUE }
private fun intHash(s: String) = s.hashCode().toLong() and Long.MAX_VALUE

/** The site an address is on, as it is matched: "animeheaven.me" of "https://www.animeheaven.me/anime.php?x". */
fun hostNamed(url: String) = url.trim().takeIf { it.startsWith("http") }?.substringAfter("://", "")?.substringBefore('/')?.substringBefore('?')?.substringBefore(':')?.lowercase()?.removePrefix("www.")?.ifEmpty { null }
/** "KisskhProvider" of "CLOUDSTREAM_KisskhProvider_Kisskh": whether [key] is of the CloudStream extension [internalName]. */
fun ofCloudStream(key: String, internalName: String) = key.startsWith("CLOUDSTREAM_${internalName}_")

/** How far into the chapter it was left at, the [index]th, a place says (0 to 1): what is over of all that was read; null where it says none. */
fun KotoPlace.within(index: Int): Float? = if (whole || chapters <= 0 || percent <= .01f) null else (percent * chapters - index).takeIf { it > .005f && it < 1f }

/** Which of [episodes] (the first first) Kototoro's [chapter] is, of the title at [url] from [key]; null where none is. */
fun kotoChapter(episodes: List<Episode>, key: String, url: String, chapter: Long): Int? {
    fun address(e: Episode) = chapterAddress(e.data)?.let { runCatching { Json.decodeFromString<String>("\"$it\"") }.getOrNull() } ?: e.data
    val at = when (val from = cameFrom(key)) {
        CameFrom.Mihon, CameFrom.Tsundoku, CameFrom.IReader -> {
            val name = if (from == CameFrom.Mihon) "MIHON_$key" else key
            episodes.indexOfFirst { e -> val a = address(e); intHash("$name|chapter|$url|$a") == chapter || intHash("$name|chapter|$a") == chapter }
        }
        CameFrom.Aniyomi -> episodes.indexOfFirst { intHash("$key|episode|${address(it)}") == chapter }
        // Its path's hash and its place in the list, which may have grown since.
        CameFrom.LNReader -> episodes.withIndex().filter { (_, e) -> chapter - (e.data.hashCode().toLong() and 0x7FFFFFFF) in 0..episodes.size + 50L }
            .minByOrNull { (i, e) -> val off = chapter - (e.data.hashCode().toLong() and 0x7FFFFFFF) - i; if (off < 0) -off else off }?.index ?: -1
        CameFrom.CloudStream -> episodes.indexOfFirst { e -> listOf("None", "Dubbed", "Subbed").any { d -> longHash("$key|episode|$d|${e.season}|${e.number}") == chapter || e.season == 1 && longHash("$key|episode|$d|null|${e.number}") == chapter || longHash("$key|episode|$d|${e.data}") == chapter } }
        // It says which one it is, counted from 0.
        CameFrom.QuickNovel -> if (chapter in episodes.indices) chapter.toInt() else -1
        CameFrom.Other -> -1
    }
    return at.takeIf { it >= 0 }
}

/** Where [p] is among [episodes], and how many before (and with) it were read: by its chapter where that is found, else by how far it was. */
fun placeAt(episodes: List<Episode>, key: String, url: String, p: KotoPlace): Pair<Int, Int>? {
    if (episodes.isEmpty()) return null
    kotoChapter(episodes, key, url, p.chapter)?.let { return it to if (p.whole) it + 1 else it }
    if (p.percent <= 0f) return null
    val of = if (p.chapters > 0) p.chapters else episodes.size
    val read = (p.percent.coerceAtMost(1f) * of + .001f).toInt().coerceIn(0, episodes.size)
    return read.coerceAtMost(episodes.size - 1) to read
}

@Serializable private data class KIndex(@SerialName("app_id") val app: String = "")
@Serializable private data class KCategory(@SerialName("category_id") val id: Long, val title: String = "", @SerialName("sort_key") val sort: Int = 0, @SerialName("deleted_at") val deleted: Long = 0)
@Serializable private data class KContent(val id: Long, val title: String = "", val url: String = "", val source: String = "", @SerialName("public_url") val page: String = "", @SerialName("cover_url") val cover: String? = null,
    val nsfw: Boolean = false, @SerialName("content_type") val type: String? = null, @SerialName("title_override") val named: String? = null)
@Serializable private data class KFavourite(@SerialName("manga_id") val id: Long, @SerialName("category_id") val category: Long = 0, @SerialName("created_at") val at: Long = 0, @SerialName("deleted_at") val deleted: Long = 0, val manga: KContent? = null)
@Serializable private data class KHistory(@SerialName("manga_id") val id: Long, @SerialName("updated_at") val at: Long = 0, @SerialName("chapter_id") val chapter: Long = 0, val page: Int = 0, val percent: Float = -1f,
    val chapters: Int = 0, @SerialName("deleted_at") val deleted: Long = 0, val manga: KContent? = null)
/** Older ones kept what was read and saved by the work, not the title. */
@Serializable private data class KWorkFavourite(@SerialName("anchor_manga_id") val id: Long? = null, @SerialName("category_id") val category: Long = 0, @SerialName("created_at") val at: Long = 0, @SerialName("deleted_at") val deleted: Long = 0)
@Serializable private data class KWorkHistory(@SerialName("anchor_manga_id") val id: Long? = null, @SerialName("updated_at") val at: Long = 0, @SerialName("chapter_id") val chapter: Long = 0, val page: Int = 0, val percent: Float = -1f,
    val chapters: Int = 0, @SerialName("deleted_at") val deleted: Long = 0)
@Serializable private data class KOrigin(@SerialName("source_key") val key: String, @SerialName("display_name") val name: String? = null)
@Serializable private data class KRepo(val type: String = "", @SerialName("base_url") val url: String = "")

private val koto = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true; allowSpecialFloatingPointValues = true }

/** The parts of the zip that are read. Its sign-ins ("auth") and settings aren't. */
val KOTOTORO_PARTS = setOf("index", "categories", "favourites", "history", "source_origins", "extension_repos", "projections", "work_favourites", "work_history")
/** A part no larger than this is read: some 40,000 titles. */
const val KOTOTORO_MOST = 64 shl 20
fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

/** Kototoro's (or Kotatsu's) backup, by its [files]; null when they aren't one's. */
fun parseKototoroBackup(files: Map<String, ByteArray>): MihonBackup? {
    if ("index" !in files || "favourites" !in files && "history" !in files && "work_favourites" !in files) return null
    fun <T> part(name: String, one: kotlinx.serialization.KSerializer<T>): List<T> = files[name]?.takeIf { it.isNotEmpty() }?.let { b -> runCatching { koto.decodeFromString(ListSerializer(one), b.decodeToString()) }.getOrNull() }.orEmpty()
    val app = part("index", KIndex.serializer()).firstOrNull()?.app ?: return null
    val categories = part("categories", KCategory.serializer()).filter { it.deleted == 0L && it.title.isNotBlank() }.sortedBy { it.sort }
    val named = categories.associate { it.id to it.title }
    val contents = HashMap<Long, KContent>()
    for (c in part("projections", KContent.serializer())) contents[c.id] = c
    var favourites = part("favourites", KFavourite.serializer()).filter { it.deleted == 0L }
    var history = part("history", KHistory.serializer()).filter { it.deleted == 0L }
    for (f in favourites) f.manga?.let { contents[f.id] = it }
    for (h in history) h.manga?.let { contents.getOrPut(h.id) { it } }
    favourites = favourites + part("work_favourites", KWorkFavourite.serializer()).filter { it.deleted == 0L && it.id != null }.map { KFavourite(it.id!!, it.category, it.at) }
    history = history + part("work_history", KWorkHistory.serializer()).filter { it.deleted == 0L && it.id != null }.map { KHistory(it.id!!, it.at, it.chapter, it.page, it.percent, it.chapters) }
    val saved = favourites.groupBy { it.id }
    val last = history.groupBy { it.id }.mapValues { (_, l) -> l.maxBy { it.at } }
    val names = HashMap<String, String>(); val sites = HashMap<String, String>()
    fun key(source: String) = source.removePrefix("MIHON_")
    for (o in part("source_origins", KOrigin.serializer())) o.name?.trim()?.ifEmpty { null }?.let { names[key(o.key)] = it }
    val manga = (saved.keys + last.keys).mapNotNull { id ->
        val c = contents[id] ?: return@mapNotNull null
        // Files on that phone: a backup has only their names.
        if (c.url.isBlank() || c.source.isBlank() || c.source == "LOCAL" || c.source.startsWith("LOCAL_")) return@mapNotNull null
        val key = key(c.source); val from = cameFrom(key)
        hostNamed(c.page)?.let { if (key !in sites) sites[key] = it }
        // It has no names for Aniyomi's and LNReader's: their sites are what a person knows them by.
        if (key !in names) when (from) {
            CameFrom.CloudStream -> names[key] = key.substringAfterLast('_')
            CameFrom.Other -> names[key] = c.source.removePrefix("JSON_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
            else -> sites[key]?.let { names[key] = it }
        }
        val own = saved[id].orEmpty(); val h = last[id]
        MihonBackup.Manga(key, c.url, c.named?.ifBlank { null } ?: c.title.ifBlank { c.url }, c.cover?.ifBlank { null }, own.isNotEmpty(), own.minOfOrNull { it.at } ?: 0, emptyList(),
            own.mapNotNull { named[it.category] }.distinct(), emptyMap(), h?.takeIf { it.chapter != 0L }?.let { KotoPlace(it.chapter, it.page.coerceAtLeast(0), it.percent, it.chapters, it.at) },
            // Of a source here, whether that is NSFW says it; of one that isn't, its own word.
            nsfw = c.type?.startsWith("HENTAI") == true || from == CameFrom.Other && c.nsfw,
            type = when { c.type == null -> null; "NOVEL" in c.type -> NovelParts.KIND; "VIDEO" in c.type -> "Video"; else -> MangaParts.KIND })
    }
    val repos = part("extension_repos", KRepo.serializer()).filter { it.url.startsWith("http") }
    fun of(vararg types: String) = repos.filter { it.type in types }.map { it.url.trim().trimEnd('/') }.distinct()
    if (manga.isEmpty() && repos.isEmpty()) return null
    return MihonBackup(manga, categories.map { it.title }.distinct(), names, of("MIHON", "TSUNDOKU"), of("ANIYOMI"), of("CLOUDSTREAM"), if ("kototoro" in app.lowercase()) "Kototoro" else "Kotatsu", sites)
}

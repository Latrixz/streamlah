package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * A Nuvio collection, as a file of Nuvio's has it (Kaptain's Collection makes them, kaptain.stream): rows of folders, each folder
 * its own pictures and the searches that fill it. Kept here in a form of its own, smaller: what each search asks TMDB, Trakt or a
 * Stremio add-on, worked out once as the file is read. Its rows show in Explore, among films and shows; a folder opens to its titles.
 */
@Serializable @Immutable data class NuvioRow(val id: String, val name: String, val folders: List<NuvioFolder>)
@Serializable @Immutable data class NuvioFolder(val id: String, val name: String, /** Its cover is wider than tall. */ val wide: Boolean = false,
    val cover: String? = null, val logo: String? = null, val backdrop: String? = null, val asks: List<NuvioAsk> = emptyList())

/**
 * One search of a folder: TMDB's [path] with [q] ("movie" or "tv" its [kind]); a Trakt list ([trakt]); or a Stremio add-on's
 * catalog ([catalog] of the add-on [addon], of [kind] "movie" or "series"). [sort]: how TMDB's lists and collections, which TMDB
 * doesn't sort, are put in order here ("" as they are, else TMDB's sort_by), and how a Trakt list is.
 */
@Serializable @Immutable data class NuvioAsk(val name: String, val kind: String = "movie", val path: String? = null, val q: Map<String, String> = emptyMap(),
    val sort: String = "", val trakt: Long? = null, val addon: String? = null, val catalog: String? = null) {
    val tmdb get() = path != null
}

/** The file's rows; null when it isn't a Nuvio collection, or has no folder. */
fun parseNuvioCollection(text: String): List<NuvioRow>? = runCatching {
    var e = Json.parseToJsonElement(text.trim().removePrefix("﻿"))
    // Saved as a string of JSON, as some tools do; or in an object with its rows under a name.
    if (e is JsonPrimitive && e.isString) e = Json.parseToJsonElement(e.content)
    val rows = (e as? JsonArray) ?: (e as? JsonObject)?.let { o -> listOf("collections", "categories", "rows").firstNotNullOfOrNull { o[it] as? JsonArray } } ?: return null
    val out = rows.mapIndexedNotNull { i, r -> (r as? JsonObject)?.let { rowOf(it, i) } }.filter { it.folders.isNotEmpty() }
    out.takeIf { it.isNotEmpty() }
}.getOrNull()

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
/** Only an address of the web is kept: nothing of the device's, nothing that runs. */
private fun web(u: String?) = u?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

private fun rowOf(o: JsonObject, i: Int): NuvioRow? {
    val name = o.s("title") ?: o.s("name") ?: return null
    val folders = o.all("folders").mapIndexedNotNull { j, f ->
        val fname = f.s("title") ?: f.s("name") ?: return@mapIndexedNotNull null
        // Its searches; an older file has them as catalogSources only.
        val asks = (f.all("sources").ifEmpty { f.all("catalogSources") }).mapNotNull(::askOf).distinct()
        if (asks.isEmpty()) null
        else NuvioFolder(f.s("id") ?: "f$i-$j", fname, f.s("tileShape").equals("LANDSCAPE", true) || f.s("tileShape").equals("WIDE", true), web(f.s("coverImageUrl")), web(f.s("titleLogoUrl")), web(f.s("heroBackdropUrl")), asks)
    }.distinctBy { it.id }
    return NuvioRow(o.s("id") ?: "r$i", name, folders)
}

/** TMDB's names for what Nuvio's files write in their own way (camelCase), for films or shows. */
private fun tmdbName(k: String, film: Boolean): String? = when (k) {
    "voteCountGte" -> "vote_count.gte"; "voteCountLte" -> "vote_count.lte"; "voteAverageGte" -> "vote_average.gte"; "voteAverageLte" -> "vote_average.lte"
    "withOriginalLanguage" -> "with_original_language"; "withGenres" -> "with_genres"; "withoutGenres" -> "without_genres"
    "withKeywords" -> "with_keywords"; "withoutKeywords" -> "without_keywords"; "withWatchProviders" -> "with_watch_providers"; "watchRegion" -> "watch_region"
    "withWatchMonetizationTypes" -> "with_watch_monetization_types"; "withOriginCountry" -> "with_origin_country"; "withNetworks" -> "with_networks"
    "withCompanies" -> "with_companies"; "withCast" -> "with_cast"; "withCrew" -> "with_crew"; "withPeople" -> "with_people"
    "withRuntimeGte" -> "with_runtime.gte"; "withRuntimeLte" -> "with_runtime.lte"; "withStatus" -> "with_status"; "withType" -> "with_type"
    "releaseDateGte" -> if (film) "primary_release_date.gte" else "first_air_date.gte"; "releaseDateLte" -> if (film) "primary_release_date.lte" else "first_air_date.lte"
    "year" -> if (film) "primary_release_year" else "first_air_date_year"; "sortBy" -> "sort_by"
    else -> k.takeIf { it.all { c -> c.isLowerCase() || c.isDigit() || c == '_' || c == '.' } && ('_' in it || '.' in it) }?.let { asKind(it, film) }
}
/** A film's date where a show has its own, and the other way round. */
private fun asKind(k: String, film: Boolean) = if (film) k.replace("first_air_date_year", "primary_release_year").replace("first_air_date", "primary_release_date")
    else k.replace("primary_release_year", "first_air_date_year").replace("primary_release_date", "first_air_date").replace("release_date", "first_air_date")
private fun sortOf(s: String?, film: Boolean): String = when {
    s == null || s == "original" || s == "rank" || s == "popularity" -> "popularity.desc"
    s == "released" -> if (film) "primary_release_date.desc" else "first_air_date.desc"
    '.' in s -> asKind(s, film)
    else -> "$s.desc"
}

/** One of a folder's searches, as this app asks it; null for a kind it doesn't know. */
internal fun askOf(s: JsonObject): NuvioAsk? {
    val name = s.s("title") ?: s.s("name") ?: ""
    val provider = s.s("provider")?.lowercase() ?: if (s.s("catalogId") != null) "addon" else return null
    val media = s.s("mediaType")?.uppercase()
    val film = media != "TV"; val kind = if (film) "movie" else "tv"
    return when (provider) {
        "tmdb" -> {
            val id = s.s("tmdbId")
            val q = LinkedHashMap<String, String>()
            // Both ways of writing one may be there: TMDB's own wins.
            val filters = (s["filters"] as? JsonObject).orEmpty().entries.sortedBy { if ('_' in it.key || '.' in it.key) 1 else 0 }
            for ((k, v) in filters) {
                val value = when (v) { is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }.joinToString(",").ifEmpty { null }
                    is JsonPrimitive -> v.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }; else -> null } ?: continue
                val n = tmdbName(k, film) ?: continue
                // A provider's filter wants a region; one without it means anywhere, which TMDB doesn't take.
                q[n] = value
            }
            if ("with_watch_providers" in q && "watch_region" !in q) q["watch_region"] = "US"
            val sort = q.remove("sort_by")?.let { asKind(it, film) } ?: sortOf(s.s("sortBy"), film)
            when (s.s("tmdbSourceType")?.uppercase() ?: "DISCOVER") {
                "DISCOVER" -> NuvioAsk(name, kind, "/discover/$kind", q + ("sort_by" to sort))
                "COMPANY" -> NuvioAsk(name, kind, "/discover/$kind", q + ("with_companies" to (id ?: return null)) + ("sort_by" to sort))
                "NETWORK" -> NuvioAsk(name, "tv", "/discover/tv", q.mapKeys { asKind(it.key, false) } + ("with_networks" to (id ?: return null)) + ("sort_by" to sortOf(s.s("sortBy"), false)))
                "KEYWORD" -> NuvioAsk(name, kind, "/discover/$kind", q + ("with_keywords" to (id ?: return null)) + ("sort_by" to sort))
                "GENRE" -> NuvioAsk(name, kind, "/discover/$kind", q + ("with_genres" to (id ?: return null)) + ("sort_by" to sort))
                "PERSON" -> NuvioAsk(name, kind, "/discover/$kind", q + ((if (film) "with_people" else "with_cast") to (id ?: return null)) + ("sort_by" to sort))
                "LIST" -> NuvioAsk(name, kind, "/list/${id ?: return null}", sort = if (s.s("sortBy") == "original" || s.s("sortBy") == null) "" else sort)
                "COLLECTION" -> NuvioAsk(name, "movie", "/collection/${id ?: return null}", sort = if (s.s("sortBy") == "original" || s.s("sortBy") == null) "" else sortOf(s.s("sortBy"), true))
                else -> null
            }
        }
        "trakt" -> {
            val id = s.s("traktListId")?.toLongOrNull() ?: return null
            NuvioAsk(name, if (media == "ALL" || media == null) "both" else kind, trakt = id, sort = listOfNotNull(s.s("sortBy")?.takeIf { it != "original" }, s.s("sortHow")).joinToString(" "))
        }
        "addon" -> {
            val catalog = s.s("catalogId") ?: return null
            NuvioAsk(name, s.s("type") ?: if (film) "movie" else "series", addon = s.s("addonId") ?: "", catalog = catalog)
        }
        else -> null
    }
}

/** How many folders [rows] have. */
fun List<NuvioRow>.folders() = sumOf { it.folders.size }

private val packing = Json { ignoreUnknownKeys = true; explicitNulls = false }
/**
 * A collection as it is kept, synced and backed up: its JSON compressed (a big one is near 1.5 MB, compressed near 90 KB), in
 * Base64; a line saying what it is first.
 */
fun packNuvio(rows: List<NuvioRow>): String = NUVIO_MARK + kotlin.io.encoding.Base64.encode(gzip(packing.encodeToString(rows).encodeToByteArray()))
fun unpackNuvio(text: String?): List<NuvioRow>? = runCatching {
    if (text == null || !text.startsWith(NUVIO_MARK)) return null
    packing.decodeFromString<List<NuvioRow>>(gunzip(kotlin.io.encoding.Base64.decode(text.removePrefix(NUVIO_MARK).trim())).decodeToString()).takeIf { it.isNotEmpty() }
}.getOrNull()
private const val NUVIO_MARK = "nuvio1:"
/** Compressed as a gzip file is (RFC 1952). */
expect fun gzip(bytes: ByteArray): ByteArray

/** A profile's collection, as it is kept on the device. */
fun nuvioFile(profile: String) = "nuvio-$profile.txt"
/** Sync's name for a profile's collection: the address of its text, which goes in pieces; "" for none. */
fun nuvioRowsKey(profile: String) = "SLM|$profile"
fun nuvioUrl(packed: String) = "nuvio:" + md5(packed)

/** What a folder's card is: a title of its own, its cover the poster, which opens the folder. */
const val NUVIO_FOLDER = "nuvio-folder"
fun NuvioFolder.card() = Title(name, id, NUVIO_FOLDER, cover, null, "Folder")
/** Where its titles come from, as the page of one says it. */
fun NuvioAsk.from(addons: List<Addon>) = if (tmdb) "TMDB" else if (trakt != null) "Trakt" else addonFor(addons)?.name ?: "Stremio"
/** The add-on that has this catalog: the one named so, else any that is on and has it. */
fun NuvioAsk.addonFor(addons: List<Addon>): Addon? {
    val c = catalog ?: return null
    fun has(a: Addon) = !a.off && a.catalogs.any { it.id == c && (it.type == kind || kind.isEmpty()) }
    return addons.firstOrNull { has(it) && addon != null && it.id == addon } ?: addons.firstOrNull(::has)
}

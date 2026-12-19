package com.streamlah

import kotlinx.serialization.json.*

/**
 * Kotatsu's sources, as its forks' plugins carry them (a .jar, UMA's and others', as AnymeX and Usagi read them): the manga
 * host opens the plugin, and each of its sources is an extension of the list, shown and run as a Mihon source is. All of a
 * plugin's sources share its one file ([fileOf]).
 */
internal object KotatsuParts {
    /** What the host names each source's package with: one of a Kotatsu plugin's ([PluginInfo.kotatsu]). */
    const val PREFIX = "kotatsu."

    /** Whether [address] is a plugin's: a .jar on the web. */
    fun isPlugin(address: String) = address.startsWith("http") && address.substringBefore('#').substringBefore('?').lowercase().endsWith(".jar")

    /** The file a plugin's sources share, one for each build of it. */
    fun fileOf(list: String, version: Int) = "kotatsu-" + list.hashCode().toUInt().toString(16) + "-" + version + ".jar"

    private val github = Regex("^(?:https?://)?(?:www\\.)?github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?(?:/(?:releases(?:/latest)?/?)?)?$", RegexOption.IGNORE_CASE)
    /** A GitHub repository given for a plugin (its owner and name), not a file of it. */
    fun repository(input: String): Pair<String, String>? = github.find(input.trim())?.let { it.groupValues[1] to it.groupValues[2] }
    /** The .jar of a release, as GitHub's API describes it. */
    fun latestJar(release: JsonElement): String? = ((release as? JsonObject)?.get("assets") as? JsonArray).orEmpty()
        .mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull }.firstOrNull { it.endsWith(".jar", true) }

    /**
     * What the host names a Kotatsu source's filters, sorts, choices and settings with: the app's own words, said in the language
     * in use ([said]). The host's English is these (engine-manga's Kotatsu.kt).
     */
    val words = listOf(
        "Sort", "Genres", "Genre", "Status", "Content rating", "Type", "Demographic", "Language",
        "Popular", "Popular today", "Popular this week", "Popular this month", "Popular this year", "Popular this hour", "Recently updated", "Latest", "Recently added", "Rating", "Alphabetical", "Relevance",
        "Ongoing", "Finished", "Cancelled", "On hiatus", "Not out yet", "Restricted", "Safe", "Suggestive", "NSFW",
        "Manga", "Manhwa", "Manhua", "Hentai", "Comic", "Novel", "One-shot", "Doujinshi", "Image set", "Artist CG", "Game CG", "Other",
        "Shounen", "Shoujo", "Seinen", "Josei", "Kodomo",
        "Website", "User agent", "Show suspicious content", "Split chapters by translation", "Image server",
    )
    /** One of [words] in the language in use, where [own] says it is one; a source's own word as it is. */
    fun said(word: String, own: Boolean) = if (own && word in words) tr(word) else word
}

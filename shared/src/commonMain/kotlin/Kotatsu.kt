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

    /** Gekkoushi's plugin (once YakaTeam's), as Sheby's builds have it: made anew as its sources change, its own releases seldom. */
    const val GEKKOUSHI = "https://github.com/Shebyyy/kotatsu-multi-parsers/releases/latest/download/Gekkoushi.jar"
    /** The Wotaku wiki's lists: the names of a plugin's sites with nothing to install in them, each by its file's name. */
    private val wiki = Regex("^(?:https?://)?kotatsu-83g\\.pages\\.dev/kotatsu/([a-z0-9-]+)\\.json(?:[?#].*)?$", RegexOption.IGNORE_CASE)
    private val sheby = Regex("^(?:https?://)?github\\.com/Shebyyy/kotatsu-multi-parsers/releases/(?:latest/download|download/[^/]+)/([A-Za-z0-9_-]+)\\.jar(?:[?#].*)?$", RegexOption.IGNORE_CASE)
    /** The one a link is about: the wiki's list, one of Sheby's builds, or a repository of sources (its "owner/name"), in small letters. */
    private fun about(input: String): String? = input.trim().let { t -> (wiki.find(t) ?: sheby.find(t))?.groupValues?.get(1) ?: repository(t)?.let { (o, n) -> "$o/$n" } }?.lowercase()
    /** The plugin a link is about where it isn't one itself: the wiki's list of its sites, or the repository of its sources. */
    fun plugin(input: String): String? = when (about(input)) {
        "yakateam-kotatsu-parsers", "gekkoushi/plugin-source", "yakateam/kotatsu-parsers", "shebyyy/kotatsu-multi-parsers" -> GEKKOUSHI
        "uma" -> "https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"
        "manga-repo" -> "https://github.com/dragonx943/manga-repo/releases/latest/download/vn.jar"
        else -> null
    }
    /**
     * A link about plugins in Kotatsu's first form (org.koitharu.kotatsu, or Kototoro's own), which the host can't open: true
     * where Gekkoushi's has most of the same sites (Kotatsu Redo's and Kaisoku's), false where it isn't known to; else null.
     */
    fun unopened(input: String): Boolean? = when (about(input)) {
        "kotatsu-parsers-redo", "kotatsu-redo", "kotatsu-redo/kotatsu-parsers-redo", "kaisoku-parsers", "glitch-228", "glitch-228/kaisoku-parsers" -> true
        "hany18h-kotatsu-parsers", "hany18h", "hany18h/kotatsu-parsers", "kototoro-parsers", "skepsun", "skepsun/kototoro-parsers", "tamerali-0", "kotatsuapp/kotatsu-parsers" -> false
        else -> null
    }
    /** Said of such a link. */
    fun unopenedWhy(alike: Boolean) = listOfNotNull(tr("Streamlah can't open this kind of Kotatsu plugin yet."), if (alike) tr("Gekkoushi has most of the same sites, and it opens here.") else null)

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

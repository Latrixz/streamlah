package com.streamlah

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

/*
 * MangaBaka's own catalog, for Explore: its manga and novels, those of Korea and China above all. AniList has no novel of either
 * (wissem2410, Discord: novels in Explore were nearly all Japanese), so these have a page of their own here, by MangaBaka's number.
 * Open to all, no sign-in; it answers a device 30 searches a minute, five at once.
 */

/** The source of a title known by MangaBaka's number alone: one AniList has opens as AniList's. */
const val BAKA = "mangabaka"

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject?.s(k: String) = (this?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.d(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.i(k: String) = d(k)?.toInt()
private fun JsonObject?.o(k: String) = this?.get(k) as? JsonObject
private fun JsonObject?.all(k: String) = (this?.get(k) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject?.words(k: String) = (this?.get(k) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

/** Its languages are matched to the letter, and a Chinese title may be under any of these. */
internal val bakaLanguages = mapOf("ja" to listOf("ja"), "ko" to listOf("ko"), "zh" to listOf("zh", "zh-Hans", "zh-Hant", "zh-Hans-CN", "zh-Hant-TW", "zh-Hant-HK"))
/** Explore's genres by its words. Hentai is asked for by who it is for ([bakaQuery]). */
internal val bakaGenres = (animeGenres - HENTAI).associateWith { it.lowercase().replace(' ', '_') }
/** Explore's topics: a genre there, or a tag. */
private val bakaTopicGenres = mapOf("Boys' love" to "boys_love", "Girls' love" to "girls_love", "School life" to "school_life", "Martial arts" to "martial_arts", "Shounen" to "shounen", "Shoujo" to "shoujo", "Seinen" to "seinen", "Josei" to "josei")
private val bakaTopicTags = mapOf("Isekai" to "Isekai", "Reincarnation" to "Reincarnation", "Time travel" to "Time Travel", "Time loop" to "Time Loop", "Villainess" to "Villainess", "Office life" to "Office Life", "Idols" to "Idols", "Revenge" to "Revenge",
    "Survival" to "Survival", "Cultivation" to "Cultivation", "Kingdom building" to "Kingdom Building", "Magic" to "Magic", "Superheroes" to "Superheroes", "Dungeons" to "Dungeon", "Video games" to "Video Games",
    "Post-apocalyptic" to "Post-Apocalyptic", "Demons" to "Demons", "Vampires" to "Vampires", "Zombies" to "Zombies")
internal val bakaTopics = bakaTopicGenres.keys + bakaTopicTags.keys
internal val bakaStatuses = mapOf("RELEASING" to "releasing", "FINISHED" to "completed", "NOT_YET_RELEASED" to "upcoming", "HIATUS" to "hiatus", "CANCELLED" to "cancelled")

/** What is asked of its search for novels or manga, narrowed by [s]; [languages]: a row's own, in place of the one chosen. Titles for adults only with Hentai chosen, and nothing else inside a private space ([adult]). */
internal fun bakaQuery(s: Seek, novels: Boolean, adult: Boolean, languages: List<String> = s.language?.let { bakaLanguages[it] }.orEmpty()): String = buildList {
    if (novels) add("type" to "novel") else for (k in listOf("manga", "manhwa", "manhua", "oel")) add("type" to k)
    for (r in if (s.genre == HENTAI) listOf("pornographic") else if (adult) listOf("erotica", "pornographic") else listOf("safe", "suggestive")) add("content_rating" to r)
    for (l in languages) add("original_language" to l)
    s.genre?.let { bakaGenres[it] }?.let { add("genre" to it) }
    s.topic?.let { t -> bakaTopicGenres[t]?.let { add("genre" to it) } ?: bakaTopicTags[t]?.let { add("tag" to it) } }
    s.status?.let { bakaStatuses[it] }?.let { add("status" to it) }
    s.year?.let { add("published_start_date_lower" to "$it-01-01"); add("published_start_date_upper" to "$it-12-31") }
    s.rating?.let { add("rating_lower" to "${it * 10}") }
}.joinToString("") { (k, v) -> "&$k=${webEnc(v)}" }

/** Its name for one it has no name of yet. */
private fun unnamed(name: String) = name.startsWith("unknown title", true)
private fun bakaNames(o: JsonObject): List<String> = (listOfNotNull(o.s("title"), o.s("romanized_title"), o.s("native_title")) + o.all("titles").mapNotNull { it.s("title") }).filter { !unnamed(it) }.distinct()
/** One of its series as Explore shows it: AniList's where that has it, else its own. Null for one joined to another, taken away or without a name. */
internal fun bakaTitle(o: JsonObject): Title? {
    val id = o.i("id") ?: return null; if (o.s("state").let { it != null && it != "active" }) return null
    val name = bakaNames(o).firstOrNull() ?: return null
    val cover = o.o("cover").let { c -> listOf("x350", "x250").firstNotNullOfOrNull { c.o(it).s("x2") ?: c.o(it).s("x1") } }
    val ani = o.o("source").o("anilist").i("id")
    return Title(name, "${ani ?: id}", if (ani != null) ANILIST else BAKA, cover, null, if (o.s("type") == "novel") NovelParts.KIND else MangaParts.KIND,
        o.i("year") ?: o.o("published").s("start_date")?.take(4)?.toIntOrNull(), o.d("rating")?.takeIf { it > 0 }?.let { it / 10 })
}
/** Where a title of its is read about there. */
internal fun bakaPage(t: Title) = "https://mangabaka.org/${t.url}"

/** Its story without the marks it is written with (**bold**, *slanted*, [words](a link)). */
private fun bakaStory(s: String?) = s?.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")?.replace(Regex("\\*\\*|__"), "")?.replace(Regex("(?<![\\w*])\\*([^*\\n]+)\\*(?![\\w*])"), "$1")?.let(::unmarked)
private fun bakaDay(s: String?): String? = s?.split('-')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 3 && it[1] in 1..12 }?.let { (y, m, d) -> tr("{1} {2}, {3}", monthName(m), d, y) }
/** Its page, of a series there; and its other names, which the sources are searched by. */
internal fun bakaDetails(o: JsonObject, t: Title): Pair<Details, Found2> {
    val names = bakaNames(o).ifEmpty { listOf(t.name) }; val status = o.s("status")
    val genres = o.words("genres").mapNotNull { g -> bakaGenres.entries.firstOrNull { it.value == g }?.key ?: bakaTopicGenres.entries.firstOrNull { it.value == g }?.key }
    val tags = o.words("tags").toSet(); val from = bakaDay(o.o("published").s("start_date")); val to = bakaDay(o.o("published").s("end_date"))
    val facts = listOf(
        tr("Format") to (if (t.type == NovelParts.KIND) tr("Novel") else tr("Manga")), tr("Volumes") to o.s("final_volume"),
        tr("Published") to if (from == null) null else if (to == null) (if (status == "releasing") tr("Since {1}", from) else from) else if (to == from) from else tr("{1} to {2}", from, to),
        tr("Story") to o.words("authors").take(3).joinToString(", "), tr("Art") to o.words("artists").take(3).joinToString(", "),
        tr("Country of origin") to o.s("original_language")?.let { l -> bakaLanguages.entries.firstOrNull { l in it.value }?.key }?.let { aniCountries[if (o.s("original_language") == "zh-Hant-TW") "TW" else aniLanguages[it]] }?.let { tr(it) },
        tr("Themes") to bakaTopicTags.filter { it.value in tags }.keys.take(5).joinToString(", ") { tr(it) },
    ).mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { k to it } }
    // While it comes out, its count is only the newest chapter.
    val count = o.i("total_chapters")?.takeIf { it > 0 && status == "completed" }?.let { counted(it, "chapter") }
    val mal = o.o("source").o("my_anime_list").i("id")
    return Details((bakaTitle(o) ?: t).copy(source = t.source, url = t.url), bakaStory(o.s("description")), null, genres, null, null, emptyList(), emptyList(),
        status = when (status) { "completed" -> "Completed"; "releasing" -> "Ongoing"; "upcoming" -> "Not out yet"; "cancelled" -> "Canceled"; else -> null },
        ids = listOfNotNull(mal?.let { "mal" to "$it" }).toMap(), facts = facts) to Found2(names, null, count, null)
}

/** Its answer to [path]; asked too often, it is asked once more when it says to. Null: it hasn't it. */
internal suspend fun askBaka(platform: Platform, path: String): JsonObject? {
    for (turn in 0..1) {
        val a = withTimeout(20_000) { platform.send(BAKA_API + path, mapOf("User-Agent" to "StreamLah/${platform.version}"), null) }
        if (a.code == 404) return null
        if (a.code == 429 && turn == 0) { delay(10_500); continue }
        if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
        return lax.parseToJsonElement(a.text) as? JsonObject
    }
    return null
}
/** What a title is known by besides its name there, told as titles are read ([Explore.namesOf]). */
internal typealias BakaNamed = (Title, List<String>) -> Unit
/** Page [n] of its search for [query] ([bakaQuery]), in the order [sort]. */
internal suspend fun bakaList(platform: Platform, query: String, sort: String, n: Int, named: BakaNamed = { _, _ -> }): Page {
    val o = askBaka(platform, "/v1/series/search?limit=24&page=$n&sort_by=$sort$query")
    return Page(o.all("data").mapNotNull { x -> bakaTitle(x)?.also { named(it, bakaNames(x)) } }.filter { it.poster != null }.distinctBy { it.key }, o.o("pagination").s("next") != null)
}
/** What MangaBaka calls MyAnimeList's [mal]; null where it hasn't it, or AniList has. */
internal suspend fun bakaOfMal(platform: Platform, mal: Int): Title? = askBaka(platform, "/v1/source/my-anime-list/$mal").o("data").all("series").firstNotNullOfOrNull(::bakaTitle)

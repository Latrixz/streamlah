package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/** Titles that aren't a source's: known by TMDB, or AniList for anime and manga. */
const val TMDB = "tmdb"; const val ANILIST = "anilist"
/** Latin letters with accents, and the letters they are written on. */
internal val unaccented: Map<Char, String> = listOf(
    "àáâãäåāăą" to "a", "çćĉċč" to "c", "ďđ" to "d", "èéêëēĕėęě" to "e", "ĝğġģ" to "g", "ĥħ" to "h", "ìíîïĩīĭįı" to "i", "ĵ" to "j", "ķ" to "k",
    "ĺļľŀł" to "l", "ñńņňŉ" to "n", "òóôõöøōŏő" to "o", "ŕŗř" to "r", "śŝşšș" to "s", "ţťŧț" to "t", "ùúûüũūŭůűų" to "u", "ŵ" to "w", "ýÿŷ" to "y", "źżž" to "z",
    // Vietnamese
    "ạảấầẩẫậắằẳẵặ" to "a", "ẹẻẽếềểễệ" to "e", "ỉị" to "i", "ọỏốồổỗộớờởỡợơ" to "o", "ụủứừửữựư" to "u", "ỳỵỷỹ" to "y",
    "ß" to "ss", "æ" to "ae", "œ" to "oe", "þ" to "th", "ð" to "d",
).flatMap { (from, to) -> from.map { it to to } }.toMap()
val Title.explored get() = source == TMDB || source == ANILIST || source == BAKA
val Title.isFilm get() = type == "Movie" || type == "AnimeMovie"

/** Where a sharper poster of a source's title is looked for ([Explore.coverFor]): TMDB's films, shows or either; AniList's anime, manga or novels. */
enum class CoverKind(val anilist: Boolean) { Film(false), Show(false), Either(false), Anime(true), Manga(true), Novel(true) }
/**
 * Where [t]'s sharper poster is looked for; null where none is: TMDB's and AniList's own, a link, live TV, adult titles and torrents,
 * a media server's and an add-on's (they have posters of their own of that kind: [own]).
 */
fun coverKind(t: Title, own: Boolean = false): CoverKind? = when {
    own || t.explored || t.ownBook || t.source == DIRECT || t.source == LIVE || t.name.isBlank() -> null
    else -> when (t.type) {
        "Movie" -> CoverKind.Film
        "TvSeries", "AsianDrama", "Cartoon" -> CoverKind.Show
        "Anime", "AnimeMovie", "OVA" -> CoverKind.Anime
        "Manga" -> CoverKind.Manga
        "Novel" -> CoverKind.Novel
        null, "Documentary", "Others" -> CoverKind.Either
        else -> null
    }
}
/**
 * Where [t]'s sharper poster is looked for, one after the other. An extension that doesn't say what its search finds has it all
 * called Anime (CloudStream's own word then): one whose source ([types], what it says it has) has more than anime is looked for
 * among TMDB's films and shows too, once AniList knows none of that name (Lims: Hotstar's Toy Story).
 */
fun coverKinds(t: Title, types: List<String>, own: Boolean = false): List<CoverKind> {
    val kind = coverKind(t, own) ?: return emptyList()
    return if (t.type == "Anime" && types.any { it != "Anime" && it != "AnimeMovie" && it != "OVA" }) listOf(kind, CoverKind.Either) else listOf(kind)
}
/**
 * The names [t] may go by, to look its poster up: its own; without what a site adds to it ("… Anime", "(Donghua)", its other
 * name in brackets); that other name; and the names in its lost picture's file name in Chinese, Japanese or Korean letters (a
 * site names its files "Title-Pinyin-中文名.jpg"), which AniList knows them by. Three at most.
 */
fun standInNames(t: Title): List<String> {
    val name = t.name.trim()
    val bare = name.replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").replace(Regex("(?i)\\s+(anime|donghua|the animation|sub(bed)?|dub(bed)?)$"), "").trim()
    val other = Regex("[(\\[]([^)\\]]{3,})[)\\]]").find(name)?.groupValues?.get(1)?.trim()?.takeIf { o -> !Regex("^(\\d{4}|season \\d+|s\\d+|sub|dub)$", RegexOption.IGNORE_CASE).matches(o) }
    val file = t.poster?.substringAfterLast('/')?.substringBefore('?')?.let { f -> runCatching { decodeAddress(f) }.getOrDefault(f) }.orEmpty()
    val native = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7af]{2,}").findAll(file).map { it.value }.sortedByDescending { it.length }.toList()
    return (listOf(name, bare, other) + native).filterNotNull().filter { it.isNotBlank() }.distinct().take(3)
}

private fun coverName(s: String) = s.replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
/**
 * Of [found] (each with its names and year), the one surely called [name]: its year within one of [year] where both say one; where
 * one of them doesn't, the only one of that name. Null where none is sure.
 */
fun <T> surelyNamed(name: String, year: Int?, found: List<T>, names: (T) -> List<String?>, /** How two names are told to be the same. */ by: (String) -> String = ::coverName, yearOf: (T) -> Int?): T? {
    // Its name as it is: what a site adds after it may be another title's (a remake's country).
    val plain = by(name).ifEmpty { return null }
    val same = found.filter { o -> names(o).any { it != null && by(it) == plain } }
    if (year == null) return same.singleOrNull()
    return same.filter { o -> yearOf(o)?.let { kotlin.math.abs(it - year) <= 1 } == true }.singleOrNull() ?: same.singleOrNull()?.takeIf { yearOf(it) == null }
}

private val nthSeason = Regex("\\b(\\d+)(?:st|nd|rd|th) season\\b|\\bseason (\\d+)\\b"); private val woWord = Regex("\\bwo\\b"); private val siteTv = Regex("\\s*[(\\[]TV[)\\]]\\s*$", RegexOption.IGNORE_CASE)
/** A long vowel's line over it, written out as AniList does: ou and uu, and oo where a word begins with it (Ookami). */
private fun longVowels(s: String) = buildString { s.forEachIndexed { i, c -> when (c) {
    'ō', 'ô' -> append(if (i == 0 || !s[i - 1].isLetter()) "oo" else "ou"); 'Ō', 'Ô' -> append("Oo"); 'ū', 'û' -> append("uu"); 'Ū', 'Û' -> append("Uu")
    else -> { val plain = unaccented[c.lowercaseChar()]; append(if (plain == null) c else if (c.isUpperCase()) plain.replaceFirstChar { it.uppercaseChar() } else plain) } } } }
/** [name] as AniList's search finds it: it finds nothing where a letter has a line or dots over it, nor with what a site adds ("(TV)", "(Dub)"). */
fun romajiSearch(name: String) = longVowels(withoutMarkers(name.replace(siteTv, "")).replace(siteTv, "")).trim()
/**
 * A Japanese name as it sounds, however it is put in Latin letters: "wo" or "o", a vowel long or short (Souma, Sōma, Soma), "2nd
 * Season", "Season 2" or "2". Empty where too little is left to be sure of ("Good" isn't "God").
 */
fun romajiName(s: String) = coverName(longVowels(s).lowercase().replace(nthSeason) { it.groupValues[1] + it.groupValues[2] }.replace(woWord, "o"))
    .replace(Regex("o[ou]+"), "o").replace(Regex("u{2,}"), "u").replace(Regex("a{2,}"), "a").takeIf { it.length >= 8 }.orEmpty()

/** One of AniList's found by its search: its [titles] (romaji, English, native), its other names, and whether it is a single chapter. */
class AniNamed(val titles: List<String?>, val synonyms: List<String?>, val year: Int?, val oneShot: Boolean, val cover: String?)
/**
 * Of AniList's [found], the one surely called [name] ([surelyNamed]), by any of its names: as written, else as it sounds
 * ([romajiName]). Of several, the one whose title it is and not only another name, then the one that isn't a single chapter.
 */
fun surelyAni(name: String, year: Int?, found: List<AniNamed>): AniNamed? {
    for (by in listOf(::coverName, ::romajiName)) {
        surelyNamed(name, year, found, { it.titles + it.synonyms }, by) { it.year }?.let { return it }
        surelyNamed(name, year, found, { it.titles }, by) { it.year }?.let { return it }
        surelyNamed(name, year, found.filter { !it.oneShot }, { it.titles }, by) { it.year }?.let { return it }
    }
    return null
}

/** What Explore shows: films and shows or short dramas (TMDB's), anime, manga or light novels (AniList's). */
enum class Exploring { Films, Shorts, Anime, Manga, Novels;
    /** TMDB's, not AniList's. */
    val tmdb get() = this == Films || this == Shorts
    /** Whether its filters find anything: not TMDB's inside a private space ([adult]), as it has next to nothing NSFW; AniList's do. */
    fun filtered(adult: Boolean) = !(adult && tmdb) }
val Prefs.exploring get() = if (exploreNovels) Exploring.Novels else if (exploreManga) Exploring.Manga else if (exploreAnime) Exploring.Anime else if (exploreShorts) Exploring.Shorts else Exploring.Films
fun Prefs.exploring(k: Exploring) = copy(exploreAnime = k == Exploring.Anime, exploreManga = k == Exploring.Manga, exploreNovels = k == Exploring.Novels, exploreShorts = k == Exploring.Shorts)

@Immutable data class Seek(val genre: String? = null, val year: Int? = null, val rating: Int? = null, val language: String? = null, val country: String? = null, val topic: String? = null,
    /** AniList's alone: its format, status and an anime's season (its codes: TV, RELEASING, WINTER). */ val format: String? = null, val status: String? = null, val season: String? = null) {
    val any get() = this != Seek()
    /** With the language and country kept in [p], which only films and shows have; AniList's own for anime and manga, and for novels MangaBaka's ([on] leaves it out of AniList's). Hentai only in a private space ([adult]). */
    fun of(k: Exploring, p: Prefs, adult: Boolean = false) = if (k == Exploring.Films) copy(language = p.exploreLanguage, country = p.exploreCountry, format = null, status = null, season = null)
        // Short dramas are shows, all of one topic: a genre only where shows have it.
        else if (k == Exploring.Shorts) copy(language = p.exploreLanguage, country = p.exploreCountry, format = null, status = null, season = null, topic = null, genre = genre?.takeIf { it in shortGenres })
        else copy(language = language?.takeIf { it in aniLanguages }, country = null, topic = topic?.takeIf { it in animeTopics }, format = format?.takeIf { k != Exploring.Novels }, season = season?.takeIf { k == Exploring.Anime },
            genre = genre?.takeUnless { it == HENTAI && !adult })
}
class ExploreRow(val name: String, val pager: Pager, /** Whose it is, said after its name: a tracker's catalog that is not in it. */ val whose: String? = null)
/** Who one of a title's cast is, as TMDB has it: their picture, what they are known for (TMDB's word), born and died, where they were born, and their story. */
@Immutable class About(val picture: String?, val known: String?, /** As TMDB writes them: "1977-10-11", or a year alone. */ val born: String?, val died: String?, val place: String?, val story: String?,
    /** Their pages: TMDB's and IMDb's, where TMDB knows it. */ val tmdb: String? = null, val imdb: String? = null,
    /** A wide picture of what they are best known for, behind their name. */ val backdrop: String? = null)
/** A title as TMDB has it in another language ([Explore.dubbedOf]): the language it was made in ("te"), its trailer and a clip in that one, and its name in English. */
class Dubbed(val original: String?, val trailer: String?, val clip: String?, val name: String? = null)
/** More than a source tells: every name it goes by, where its trailer is, and how many seasons. */
class Found2(val names: List<String>, val trailer: String?, val seasons: String?, val line: String?)

/** TMDB's numbers for a genre, among films and among shows; none where it has none. */
val genres = linkedMapOf(
    "Action" to (28 to 10759), "Adventure" to (12 to 10759), "Animation" to (16 to 16), "Comedy" to (35 to 35), "Crime" to (80 to 80), "Documentary" to (99 to 99), "Drama" to (18 to 18),
    "Family" to (10751 to 10751), "Fantasy" to (14 to 10765), "History" to (36 to null), "Horror" to (27 to null), "Kids" to (null to 10762), "Music" to (10402 to null), "Mystery" to (9648 to 9648),
    "Reality" to (null to 10764), "Romance" to (10749 to null), "Sci-Fi" to (878 to 10765), "Thriller" to (53 to null), "War" to (10752 to 10768), "Western" to (37 to 37),
)
/** The genres TMDB has among films only, by its keywords for shows of them: Korean romances are nearly all shows. */
val showTags = mapOf("Romance" to "9840", "Horror" to "315058", "Thriller" to "316362|12565", "History" to "15126|192772", "Music" to "283297")
/** A genre's name by TMDB's number, among films or shows (the first where two share one). */
val tmdbGenre: Map<Int, String> = buildMap { for ((name, ids) in genres) { ids.first?.let { if (it !in this) put(it, name) }; ids.second?.let { if (it !in this) put(it, name) } } }
/** AniList's genres; Hentai only where what is for adults is shown ([aniGenres]). */
const val HENTAI = "Hentai"
val animeGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Ecchi", "Fantasy", HENTAI, "Horror", "Mahou Shoujo", "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller")
fun aniGenres(adult: Boolean) = if (adult) animeGenres else animeGenres - HENTAI
/** AniList's formats, by what they are called here: an anime's, and a manga's (its light novels have a tab of their own). */
val animeFormats = linkedMapOf("TV" to "TV", "TV_SHORT" to "Short", "MOVIE" to "Film", "OVA" to "OVA", "ONA" to "ONA", "SPECIAL" to "Special")
val mangaFormats = linkedMapOf("MANGA" to "Manga", "ONE_SHOT" to "One shot")
/** Where AniList says an anime or a manga stands. */
val aniStatuses = listOf("RELEASING", "FINISHED", "NOT_YET_RELEASED", "HIATUS", "CANCELLED")
fun aniStatus(code: String, manga: Boolean) = when (code) { "RELEASING" -> if (manga) "Publishing" else "Airing"; "FINISHED" -> "Finished"; "NOT_YET_RELEASED" -> "Coming soon"; "HIATUS" -> "On hiatus"; else -> "Cancelled" }
val aniSeasons = linkedMapOf("WINTER" to "Winter", "SPRING" to "Spring", "SUMMER" to "Summer", "FALL" to "Fall")
/** An anime's season with its year, in the language's own order. */
val aniSeasonYears = linkedMapOf("WINTER" to "Winter {1}", "SPRING" to "Spring {1}", "SUMMER" to "Summer {1}", "FALL" to "Fall {1}")
/** What AniList says an anime or a manga was made from. */
val aniSources = linkedMapOf(
    "ORIGINAL" to "Original", "MANGA" to "Manga", "LIGHT_NOVEL" to "Light novel", "VISUAL_NOVEL" to "Visual novel", "VIDEO_GAME" to "Video game", "NOVEL" to "Novel",
    "WEB_NOVEL" to "Web novel", "DOUJINSHI" to "Doujinshi", "ANIME" to "Anime", "LIVE_ACTION" to "Live action", "GAME" to "Game", "COMIC" to "Comic",
    "MULTIMEDIA_PROJECT" to "Multimedia project", "PICTURE_BOOK" to "Picture book", "OTHER" to "Other",
)
/** How AniList says another of its titles is related to one, in the order they are shown. */
val aniRelations = linkedMapOf(
    "PREQUEL" to "Prequel", "SEQUEL" to "Sequel", "PARENT" to "Parent story", "SIDE_STORY" to "Side story", "SPIN_OFF" to "Spin-off", "ALTERNATIVE" to "Alternative version",
    "SOURCE" to "Original work", "ADAPTATION" to "Adaptation", "SUMMARY" to "Summary", "COMPILATION" to "Compilation", "CONTAINS" to "Contains", "CHARACTER" to "Same characters", "OTHER" to "Other",
)
/** Where AniList says an anime or a manga is from. */
val aniCountries = linkedMapOf("JP" to "Japan", "KR" to "South Korea", "CN" to "China", "TW" to "Taiwan")
/** Who made it, by AniList's roles, as they are named here. */
val aniStaffRoles = linkedMapOf("Director" to "Director", "Original Creator" to "Original creator", "Original Story" to "Original creator", "Story & Art" to "Story & art", "Story" to "Story", "Art" to "Art")
/** What an anime or a manga is about: AniList's tags, by what they are called here (as films' topics where the same). */
val animeTopics = linkedMapOf(
    "Isekai" to "Isekai", "Reincarnation" to "Reincarnation", "Time travel" to "Time Manipulation", "Time loop" to "Time Loop", "Villainess" to "Villainess",
    "Boys' love" to "Boys' Love", "Girls' love" to "Yuri", "School life" to "School", "Office life" to "Office", "Idols" to "Idol",
    "Revenge" to "Revenge", "Survival" to "Survival", "Martial arts" to "Martial Arts", "Cultivation" to "Cultivation", "Kingdom building" to "Kingdom Management", "Military" to "Military",
    "Magic" to "Magic", "Superpowers" to "Super Power", "Superheroes" to "Superhero", "Dungeons" to "Dungeon", "Video games" to "Video Games", "Post-apocalyptic" to "Post-Apocalyptic",
    "Demons" to "Demons", "Vampires" to "Vampire", "Zombies" to "Zombie", "Shounen" to "Shounen", "Shoujo" to "Shoujo", "Seinen" to "Seinen", "Josei" to "Josei",
)
/** What AniList is asked for with [s] chosen, for [k]: anime, manga (its light novels aside, as they aren't read in a manga reader) or light novels alone.
 *  A manga's year is the one it began in. Titles for adults only with Hentai chosen, and nothing else inside a private space ([adult]). */
fun aniLimit(s: Seek, k: Exploring, adult: Boolean = false) = listOfNotNull(
    "isAdult:${adult || s.genre == HENTAI}",
    when (k) { Exploring.Novels -> "format:NOVEL"; Exploring.Manga -> s.format?.let { "format:$it" } ?: "format_not:NOVEL"; else -> s.format?.let { "format:$it" } },
    s.genre?.let { "genre:${JsonPrimitive(it)}" }, s.topic?.let { animeTopics[it] }?.let { "tag:${JsonPrimitive(it)}" },
    s.language?.takeIf { k != Exploring.Novels }?.let { aniLanguages[it] }?.let { "countryOfOrigin:\"$it\"" },
    s.status?.let { "status:$it" }, s.season?.takeIf { k == Exploring.Anime }?.let { "season:$it" }, s.rating?.let { "averageScore_greater:${it * 10 - 1}" },
    s.year?.let { if (k == Exploring.Anime) "seasonYear:$it" else "startDate_like:\"$it%\"" },
).joinToString("") { ",$it" }
/** The languages anime and manga are first made in, by the country AniList tells them by: donghua and manhua are China's, manhwa Korea's. Its light novels are all Japanese. */
val aniLanguages = linkedMapOf("ja" to "JP", "ko" to "KR", "zh" to "CN")
/** As they were first made in. */
val exploreLanguages = linkedMapOf(
    "en" to "English", "zh" to "Chinese", "cn" to "Cantonese", "ko" to "Korean", "ja" to "Japanese", "hi" to "Hindi", "kn" to "Kannada", "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "bn" to "Bengali", "mr" to "Marathi", "pa" to "Punjabi",
    "th" to "Thai", "vi" to "Vietnamese", "id" to "Indonesian", "ms" to "Malay", "tl" to "Filipino", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese", "tr" to "Turkish", "ru" to "Russian", "ar" to "Arabic",
)
/** Where they were made (TMDB's origin country), which a language doesn't tell: Mandarin is China's, Taiwan's and Singapore's, English many. */
val exploreCountries = linkedMapOf(
    "KR" to "South Korea", "JP" to "Japan", "CN" to "China", "TW" to "Taiwan", "HK" to "Hong Kong", "TH" to "Thailand", "PH" to "Philippines", "MY" to "Malaysia", "SG" to "Singapore", "ID" to "Indonesia", "VN" to "Vietnam", "IN" to "India",
    "US" to "United States", "GB" to "United Kingdom", "CA" to "Canada", "AU" to "Australia", "ES" to "Spain", "FR" to "France", "DE" to "Germany", "IT" to "Italy", "TR" to "Turkey", "MX" to "Mexico", "BR" to "Brazil",
)
/** One of [exploreCountries] as a filter shows it: its flag, then its name in the app's language. */
fun countryShown(code: String) = (flagOf(code) + " " + tr(exploreCountries.getValue(code))).trim()
/** What a story is about: TMDB's keywords (people tag titles with them), any of a topic's. Kept to the ones that bring many and few strays. */
const val SHORT_DRAMAS = "Short dramas"
/** The genres shows have on TMDB: the ones Shorts chooses from. */
val shortGenres get() = genres.filterValues { it.second != null }.keys.toList()
val exploreTopics = linkedMapOf(
    // Short dramas: the vertical ones made for phones (ReelShort's, DramaBox's, China's duanju), as TMDB tags them: "vertical drama", "vertical series", "mini drama", "short drama", "microdrama".
    SHORT_DRAMAS to "356983|381302|384171|370469|381124",
    "Boys' love" to "289844|384569|365317|363397", "Girls' love" to "280003|383699|356236|359453", "LGBTQ+" to "158718",
    "Enemies to lovers" to "282986", "Contract marriage" to "297722|4491", "School life" to "6270", "Medical" to "258786",
    "Based on a webtoon" to "288474", "Based on a web novel" to "318933", "Based on a manga" to "13141", "Based on a true story" to "9672",
    "Time travel" to "4379", "Reincarnation" to "5484", "Revenge" to "9748", "Heist" to "10051|191845", "Serial killers" to "10714", "Survival" to "10349",
    "Martial arts" to "779|184656", "Superheroes" to "9715|155030", "Vampires" to "3133", "Zombies" to "12377|186565",
)

private val loose = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
/** AniList writes its stories with a page's marks. */
fun unmarked(t: String?) = t?.replace(Regex("<[^>]+>"), " ")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#039;", "'")?.replace("&mdash;", "—")?.replace("&rsquo;", "’")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

private const val ART = "https://image.tmdb.org/t/p/"
/** How many of a Trakt list's titles a page asks for. */
private const val TRAKT_PAGE = 24

/** One of TMDB's; null for people and what has no name. */
fun tmdbTitle(o: JsonObject, kind: String?): Title? {
    val k = o.s("media_type") ?: kind ?: return null
    if (k != "movie" && k != "tv") return null
    val name = o.s("title") ?: o.s("name") ?: return null
    return Title(name, "$k/${o.i("id") ?: return null}", TMDB, o.s("poster_path")?.let { ART + "w342" + it }, null, if (k == "movie") "Movie" else "TvSeries", (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.d("vote_average")?.takeIf { it > 0 })
}
/** An app's language as TMDB asks for it; null for English, which it is asked in anyway. */
fun tmdbLanguage(code: String): String? = when (code) { "en" -> null; "zh" -> "zh-CN"; "zh-Hant" -> "zh-TW"; "fil" -> "tl"; "pt" -> "pt-BR"; else -> code }
/** Where an age rating is read first: this device's country, then the US (which TMDB has most of). */
private fun ratingPlaces() = listOfNotNull(deviceCountry()?.uppercase()?.takeIf { it.length == 2 }, "US").distinct()
/** An age rating in TMDB's answer with release_dates (a film) or content_ratings (a show) in it; none where it isn't rated. */
fun tmdbRating(o: JsonObject): String? {
    val films = o.o("release_dates")?.all("results").orEmpty(); val shows = o.o("content_ratings")?.all("results").orEmpty()
    fun ok(r: String?) = r?.takeUnless { it.uppercase() in setOf("NR", "UNRATED", "NOT RATED") }
    for (c in ratingPlaces()) {
        // As it came out in cinemas, else however it came out there.
        films.firstOrNull { it.s("iso_3166_1") == c }?.all("release_dates")?.sortedBy { if (it.i("type") == 3) 0 else 1 }?.firstNotNullOfOrNull { ok(it.s("certification")) }?.let { return it }
        shows.firstOrNull { it.s("iso_3166_1") == c }?.s("rating")?.let(::ok)?.let { return it }
    }
    return null
}
/** Its logo in TMDB's answer with images in it: in English or no language, a picture (TMDB keeps some as SVG drawings, which aren't shown). */
/** The languages a title's logos are asked for in: English, none, and the languages titles are made in most, for one with only its own. */
const val LOGO_LANGUAGES = "en,null,zh,ko,ja,th,tl,vi,id,ms,hi,ta,te,es,pt,fr,de,it,ru,ar,tr"
/** A title's logo on TMDB: in English, else one of no language, else in its own language (a Chinese drama's that has only its Chinese one). */
fun tmdbLogo(o: JsonObject): String? {
    val own = o.s("original_language")
    return o.o("images")?.all("logos").orEmpty()
        .filter { it.s("file_path")?.endsWith(".png") == true && it.s("iso_639_1").let { l -> l == null || l == "en" || l == own } }
        .minByOrNull { when (it.s("iso_639_1")) { "en" -> 0; null -> 1; else -> 2 } }?.s("file_path")?.let { ART + "w500" + it }
}
private fun animeNames(o: JsonObject) = o.o("title").let { t -> listOf("english", "romaji", "native").mapNotNull { t?.s(it) } }
/** One of AniList's: an anime, or a manga where its type is MANGA. */
fun animeTitle(o: JsonObject): Title? {
    val c = o.o("coverImage"); val manga = o.s("type") == "MANGA"
    return Title(animeNames(o).firstOrNull() ?: return null, "${o.i("id") ?: return null}", ANILIST, c?.s("extraLarge") ?: c?.s("large"), null, if (manga && o.s("format") == "NOVEL") NovelParts.KIND else if (manga) MangaParts.KIND else if (o.s("format") == "MOVIE") "AnimeMovie" else "Anime", (if (manga) null else o.i("seasonYear")) ?: o.o("startDate")?.i("year"), o.d("averageScore")?.let { it / 10 })
}

class Explore(private val platform: Platform, private val scope: CoroutineScope, private val ownKey: () -> String) {
    /** Inside a private space, where it finds titles for adults alone (AniList's, and TMDB's by name). */
    var adult: () -> Boolean = { false }
    /** Titles' logos once looked for ([TitleLogos]), for their pages to draw at once. */
    val logos = TitleLogos(platform, scope)
    var rows by mutableStateOf<List<ExploreRow>>(emptyList()); private set
    /** What its banner shows. */
    var lead by mutableStateOf<List<Title>>(emptyList()); private set
    var failed by mutableStateOf<String?>(null); private set
    /** It failed as the network blocks TMDB, which Secure DNS may get around. */
    var blocked by mutableStateOf(false); private set
    /** Asking for them now. */
    var busy by mutableStateOf(false); private set
    private var said = ""; private var of: Asked? = null; private var at = 0L; private var job: Job? = null
    private data class Asked(val kind: Exploring, val seek: Seek, val adult: Boolean, val from: Catalog)
    /** Trakt's, Simkl's and MyAnimeList's. */
    val catalogs = Catalogs(platform, scope).also { it.named = { t, names -> bakaNamed(t, names) } }
    private val more = HashMap<String, Found2>()
    private val key get() = ownKey().ifEmpty { TrackerIds.tmdb }
    val hasKey get() = key.isNotEmpty()

    /** The Christmas films (Home's row, 1 to 25 December): TMDB's by its christmas keywords, the most popular first. Asked once a run. */
    var christmasTitles by mutableStateOf<List<Title>>(emptyList()); private set
    private var christmasAsked = false
    /** Tests put the row's films in themselves. */
    fun fixChristmas(titles: List<Title>) { christmasTitles = titles }
    fun loadChristmas() { if (christmasAsked || !hasKey || christmasTitles.isNotEmpty()) return; christmasAsked = true; scope.launch { runCatching {
        val ids = tmdb("/search/keyword", "query" to "christmas").all("results").mapNotNull { it.i("id") }.take(3)
        if (ids.isEmpty()) return@launch
        val o = tmdb("/discover/movie", "with_keywords" to ids.joinToString("|"), "sort_by" to "popularity.desc", "vote_count.gte" to 20, "language" to "en-US")
        christmasTitles = o.all("results").mapNotNull { tmdbTitle(it, "movie") }.filter { it.poster != null }
    } } }

    /** Whether Secure DNS is off here, and can be turned on. */
    var dnsOff: () -> Boolean = { false }
    private suspend fun tmdb(path: String, vararg q: Pair<String, Any?>): JsonObject = withContext(Dispatchers.Default) {
        val text = try { withTimeout(20_000) { platform.fetch("https://$TMDB_HOST/3$path?api_key=$key" + q.filter { it.second != null }.joinToString("") { "&${it.first}=${enc(it.second.toString())}" }) } }
        catch (e: Exception) {
            ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException || e.message?.startsWith("HTTP ") == true) throw e
            throw unreached(e)
        }
        loose.parseToJsonElement(text).jsonObject
    }
    /** Whether TMDB's name is there for others, and when that was asked: a page's rows fail together, and ask it once. */
    private var there: Pair<Long, Boolean>? = null
    private val asksThere = kotlinx.coroutines.sync.Mutex()
    /** What to say of TMDB not reached by any way: the system's own words ("failed to connect to … after 10000ms") tell nobody what to do. */
    private suspend fun unreached(e: Exception): TmdbUnreached {
        val exists = asksThere.withLock {
            there?.takeIf { platform.now() - it.first < 20_000 }?.second
                ?: (withTimeoutOrNull(8_000) { platform.foundSecurely(TMDB_HOST) } == true).also { there = platform.now() to it }
        }
        return when {
            exists && dnsOff() -> TmdbUnreached(tr("This network seems to block TMDB, where these titles come from. Secure DNS gets around most blocks."), true)
            !exists && noConnection(e) -> TmdbUnreached(tr("There is no connection"), false)
            else -> TmdbUnreached(tr("TMDB isn't reachable"), false)
        }
    }
    private fun noConnection(e: Exception) = e.message?.let { "resolve host" in it || "offline" in it } == true
    private suspend fun anilist(query: String): JsonObject = withContext(Dispatchers.Default) {
        suspend fun ask() = withTimeout(15_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), buildJsonObject { put("query", query) }.toString()) }
        // Asked again once where nothing came: a phone's connection kept from before is often dead, and the next one answers at once.
        // What the system says of it ("timeout") tells nobody anything; and its own time running out must not look like the page being left.
        val a = try { ask() } catch (e: Exception) {
            ensureActive()
            if (noConnection(e)) throw EngineError(tr("There is no connection"))
            try { ask() } catch (again: Exception) { ensureActive(); throw EngineError(if (noConnection(again)) tr("There is no connection") else tr("AniList isn't reachable")) }
        }
        if (a.code == 429) throw AskedToWait(((a.wait?.trim()?.toLongOrNull() ?: 60) + 1).coerceIn(5, 120))
        if (!a.ok) throw EngineError(tr("AniList isn't reachable"))
        loose.parseToJsonElement(a.text).jsonObject.o("data") ?: throw EngineError(tr("AniList had no answer"))
    }

    /** The episodes of TMDB's show [id] dated [from] to [to] (days since 1970), from the seasons of its next and last ones. */
    suspend fun showAiring(id: String, from: Long, to: Long): List<Aired> {
        if (!hasKey) return emptyList()
        return tmdbAiringSeasons(tmdb("/tv/$id")).flatMap { n -> tmdbSeasonAiring(tmdb("/tv/$id/season/$n"), from, to) }.distinctBy { (it.season ?: 0) to it.episode }
    }
    /** The day TMDB's film [id] comes out, in days since 1970. */
    suspend fun filmDay(id: String): Long? = if (!hasKey) null else dateDay(tmdb("/movie/$id").s("release_date"))
    /** When an anime's episodes come out between [from] and [to] (seconds since 1970), by AniList's id, else MyAnimeList's; null where neither is known. */
    suspend fun animeAiring(anilistId: Int?, malId: Int?, from: Long, to: Long): List<Aired>? {
        val id = anilistId ?: malId?.let { anilist("{Media(idMal:$it,type:ANIME){id}}").o("Media")?.i("id") } ?: return null
        return aniScheduleAiring(anilist("{Page(perPage:50){airingSchedules(mediaId:$id,airingAt_greater:$from,airingAt_lesser:$to,sort:TIME){episode airingAt}}}"))
    }
    /** AniList's id of the anime called [name] (near [year]), where one of its names is that very name. */
    suspend fun animeNamed(name: String, year: Int?): Int? {
        val plain = name.lowercase().filter { it.isLetterOrDigit() }
        if (plain.isEmpty()) return null
        val q = "{Page(perPage:6){media(search:${JsonPrimitive(name)},type:ANIME){id seasonYear title{romaji english native} synonyms}}}"
        return anilist(q).o("Page")?.all("media")?.firstOrNull { m ->
            val names = listOfNotNull(m.o("title")?.s("romaji"), m.o("title")?.s("english"), m.o("title")?.s("native")) + (m["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            names.any { it.lowercase().filter { c -> c.isLetterOrDigit() } == plain } && (year == null || m.i("seasonYear") == null || kotlin.math.abs(m.i("seasonYear")!! - year) <= 1)
        }?.i("id")
    }
    /** Wide pictures found for titles whose sources give none, by title; null where TMDB had none that was surely it. */
    private val backdrops = HashMap<String, String?>()
    /** A title's wide picture found before, by its name, at once: null where it wasn't looked for or there is none. */
    fun backdropKnown(t: Title): String? = backdrops[t.key]
    /** The wide picture of [t], TMDB's own film or show. */
    suspend fun backdropOf(t: Title): String? { if (!hasKey || t.source != TMDB) return null
        return backdrops[t.key] ?: tmdb("/" + t.url, "language" to "en-US").s("backdrop_path")?.let { ART + (if (platform.lowMemory) "w780" else "w1280") + it }?.also { backdrops[t.key] = it } }
    /**
     * A wide picture from TMDB for [t], whose source gives none (Spotlight's top, a title's page): by its IMDb id where the source
     * says it, else by its name and year, only where TMDB has the very name and a year within one of it. Null without a key.
     */
    suspend fun backdropFor(t: Title, d: Details?, ids: Map<String, String> = d?.ids.orEmpty()): String? {
        if (!hasKey || t.read || t.type == "Live" || t.name.isBlank()) return null
        val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") }
        // A TMDB number its page gives (a website made from TMDB's) where it has no IMDb id: its own pictures.
        val number = ids["tmdb"]?.takeIf { imdb == null && it.all(Char::isDigit) }
        // Kept by its IMDb id where that is known, else by the title: asked by its name before its details came, by its id after.
        val kept = imdb ?: number?.let { "tmdb:$it" } ?: t.key
        if (kept in backdrops) return backdrops[kept]
        val size = if (platform.lowMemory) "w780" else "w1280"
        val film = if (d == null) t.isFilm else t.isFilm || d.episodes.isEmpty()
        val path = if (imdb != null) tmdb("/find/$imdb", "external_source" to "imdb_id").let { o -> (o.all("movie_results") + o.all("tv_results")).firstNotNullOfOrNull { it.s("backdrop_path") } }
        else if (number != null) tmdb("/${if (film) "movie" else "tv"}/$number").s("backdrop_path")
        else {
            val plain = t.name.replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
            fun same(o: JsonObject) = listOf(o.s("title") ?: o.s("name"), o.s("original_title") ?: o.s("original_name")).any { it.orEmpty().replace("&", "and").lowercase().filter { c -> c.isLetterOrDigit() } == plain }
            fun near(o: JsonObject) = t.year == null || (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()?.let { kotlin.math.abs(it - t.year) <= 1 } ?: false
            val kinds = when { t.isFilm -> listOf("movie"); t.type == null -> listOf("tv", "movie"); else -> listOf("tv") }
            // A name in other letters is matched in them: asked in English, TMDB names Angry Birds 3 in English, never 愤怒的小鸟3.
            val langs = listOfNotNull("en-US", nameLanguage(t.name))
            langs.firstNotNullOfOrNull { lang -> kinds.firstNotNullOfOrNull { k -> tmdb("/search/$k", "query" to t.name, "language" to lang).all("results").firstOrNull { same(it) && near(it) }?.s("backdrop_path") } }
        }
        return path?.let { ART + size + it }.also { backdrops[kept] = it }
    }
    /**
     * The TMDB id of the show (or film) a source's title is, by its [names] ([showNames]), for its logo: only one of the same name,
     * of the source's [country] where it says, and near its [year]. A later [season]'s year is when that season came, so the show
     * began then or before. A source's year is often when it listed the title: a year or two off is let by where only one is near.
     */
    suspend fun showFor(names: List<String>, year: Int?, season: Int?, film: Boolean, country: String?): String? {
        if (!hasKey || names.isEmpty()) return null
        val kind = if (film) "movie" else "tv"
        val code = country?.let { countryCodes[it.lowercase().trim()] }
        fun plainOf(n: String?) = n.orEmpty().replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
        fun yearOf(o: JsonObject) = (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()
        for (n in names) {
            val plain = plainOf(n).ifEmpty { continue }
            val same = tmdb("/search/$kind", "query" to n, "language" to "en-US").all("results")
                .filter { o -> listOf(o.s("title") ?: o.s("name"), o.s("original_title") ?: o.s("original_name")).any { plainOf(it) == plain } }
            val here = if (code == null) same else same.filter { o -> (o["origin_country"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == code } }.ifEmpty { if (same.size == 1) same else emptyList() }
            val pick = when {
                here.isEmpty() -> null
                // Of several of that name, only the source's country says which.
                season != null && season >= 2 -> here.filter { o -> year == null || (yearOf(o) ?: 0) <= year }.takeIf { code != null || it.size == 1 }?.maxByOrNull { yearOf(it) ?: 0 }
                year == null -> here.singleOrNull()
                else -> here.filter { o -> yearOf(o)?.let { kotlin.math.abs(it - year) <= 1 } ?: false }.singleOrNull()
                    ?: here.filter { o -> yearOf(o)?.let { kotlin.math.abs(it - year) <= 3 } ?: false }.singleOrNull()
            }
            pick?.i("id")?.let { return it.toString() }
        }
        return null
    }
    private val CHINESE = setOf("CN", "HK", "TW")
    /** Of a title's tags, the one that is its country, where one is. */
    fun countryIn(tags: List<String>) = tags.firstOrNull { it.lowercase().trim() in countryCodes }
    /** A country as a source writes it, by its two letters; null for a tag that is none. */
    fun codeOf(tag: String): String? = countryCodes[tag.lowercase().trim()]
    /** Where TMDB says a film or show opened lately was made, two letters each, by its address there. */
    private val made = HashMap<String, Set<String>>()
    fun madeIn(url: String): Set<String> = made[url].orEmpty()
    /** The countries sources write (Kisskh's "South Korea"), as TMDB's origin_country has them. */
    private val countryCodes = mapOf("south korea" to "KR", "korea" to "KR", "korean" to "KR", "china" to "CN", "chinese" to "CN", "mainland china" to "CN", "taiwan" to "TW", "hong kong" to "HK",
        "japan" to "JP", "japanese" to "JP", "thailand" to "TH", "thai" to "TH", "philippines" to "PH", "vietnam" to "VN", "indonesia" to "ID", "malaysia" to "MY", "singapore" to "SG", "india" to "IN",
        "united states" to "US", "usa" to "US", "united kingdom" to "GB", "uk" to "GB", "turkey" to "TR", "spain" to "ES", "france" to "FR", "germany" to "DE", "mexico" to "MX", "brazil" to "BR")

    /** Whether [o] of TMDB's is from [country] as a source writes it: yes where either says nothing. China, Hong Kong and Taiwan are one here, as sources mix them. */
    private fun from(o: JsonObject, country: String?): Boolean {
        val code = country?.let { countryCodes[it.lowercase().trim()] } ?: return true
        val theirs = (o["origin_country"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return theirs.isEmpty() || code in theirs || code in CHINESE && theirs.any { it in CHINESE }
    }
    /** Whether the show of an IMDb id is from another country than its source says ([from]): a namesake. False where TMDB doesn't know it. */
    suspend fun foreignShow(imdb: String, country: String): Boolean =
        hasKey && tmdb("/find/$imdb", "external_source" to "imdb_id").all("tv_results").firstOrNull()?.let { !from(it, country) } ?: false
    /**
     * The show a source's title is by its [names], one after another: by TMDB's own name for it, else by another name TMDB lists it
     * under ("Shixiong A Shixiong" is My Senior Brother is Too Steady), a year off at most and never one of another [country]:
     * "Shixiong A Shixiong - Big Brother" of China was the British Big Brother, begun again the same year (Discord, jeckson).
     */
    suspend fun showNamed(names: List<String>, year: Int, country: String?): String? {
        if (!hasKey) return null
        fun plainOf(n: String?) = n.orEmpty().replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
        for (n in names) {
            val plain = plainOf(n).ifEmpty { continue }
            lookUp(n, year, true, country)?.let { return it.tmdb }
            val near = tmdb("/search/tv", "query" to n, "language" to "en-US").all("results")
                .filter { o -> from(o, country) && o.s("first_air_date")?.take(4)?.toIntOrNull()?.let { kotlin.math.abs(it - year) <= 1 } == true }.take(3)
            val called = near.mapNotNull { it.i("id") }.filter { id -> tmdb("/tv/$id/alternative_titles").all("results").any { plainOf(it.s("title")) == plain } }
            called.singleOrNull()?.let { return it.toString() }
        }
        return null
    }

    /** What a file's name is on TMDB: the best of its search, near the year where one is known, not one of another [country] than its source says. Null without a key or a match. */
    suspend fun lookUp(name: String, year: Int?, show: Boolean, country: String? = null): TmdbHit? {
        if (!hasKey || name.isBlank()) return null
        val kind = if (show) "tv" else "movie"
        suspend fun search(y: Int?) = tmdb("/search/$kind", "query" to name, (if (show) "first_air_date_year" else "year") to y, "language" to "en-US").all("results")
        val hits = search(year).ifEmpty { if (year != null) search(null) else emptyList() }
        val plain = name.replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
        // Only the same name, and a year near it where both have one: a wrong picture is worse than none.
        fun yearOf(o: JsonObject) = (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()
        val o = hits.firstOrNull { o -> from(o, country) && listOf(o.s("title") ?: o.s("name"), o.s("original_title") ?: o.s("original_name")).any { it.orEmpty().replace("&", "and").lowercase().filter { c -> c.isLetterOrDigit() } == plain } && (year == null || yearOf(o) == null || kotlin.math.abs(yearOf(o)!! - year) <= 1) } ?: return null
        val id = o.i("id") ?: return null
        val imdb = runCatching { tmdb("/$kind/$id/external_ids").s("imdb_id") }.getOrNull()
        val names = (o["genre_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.mapNotNull { g -> genres.entries.firstOrNull { (if (show) it.value.second else it.value.first) == g }?.key }
        return TmdbHit(id.toString(), o.s("title") ?: o.s("name") ?: name, (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.s("poster_path")?.let { ART + "w342" + it }, o.s("backdrop_path")?.let { ART + "w1280" + it }, o.s("overview"), o.d("vote_average")?.takeIf { it > 0 }, imdb, names)
    }

    /**
     * A sharper poster for a source's title of [kind] called [name] ([Store.findCovers]): TMDB's for films and shows, AniList's for
     * anime, manga and novels; [imdb] where the person said which title it is. Only one surely the same ([surelyNamed]): a wrong
     * picture is worse than a blurry one. "" where there is none such; null where it couldn't be asked (no TMDB key, no answer).
     */
    suspend fun coverFor(name: String, year: Int?, kind: CoverKind, imdb: String? = null): String? {
        if (kind.anilist) {
            // As its source writes it, and as AniList would, in one request.
            val other = romajiSearch(name).takeIf { it.isNotEmpty() && it != name }
            fun page(n: String) = "Page(perPage:10){media(search:${JsonPrimitive(n)},type:${if (kind == CoverKind.Anime) "ANIME" else "MANGA"}){id seasonYear startDate{year} format title{romaji english native} synonyms coverImage{extraLarge large}}}"
            val data = anilist("{" + page(name) + (other?.let { " other:" + page(it) } ?: "") + "}")
            val found = (data.o("Page")?.all("media").orEmpty() + data.o("other")?.all("media").orEmpty()).distinctBy { it.i("id") ?: it }
                .filter { m -> when (kind) { CoverKind.Novel -> m.s("format") == "NOVEL"; CoverKind.Manga -> m.s("format") != "NOVEL"; else -> true } }
                .map { m -> AniNamed(m.o("title").let { t -> listOf(t?.s("romaji"), t?.s("english"), t?.s("native")) }, (m["synonyms"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull },
                    m.i("seasonYear") ?: m.o("startDate")?.i("year"), m.s("format") == "ONE_SHOT", m.o("coverImage")?.let { it.s("extraLarge") ?: it.s("large") }) }
            return (surelyAni(name, year, found) ?: other?.let { surelyAni(it, year, found) })?.cover.orEmpty()
        }
        if (!hasKey || name.isBlank()) return null
        val size = ART + (if (platform.lowMemory) "w342" else "w500")
        if (imdb != null) tmdb("/find/$imdb", "external_source" to "imdb_id").let { o -> (o.all("movie_results") + o.all("tv_results")).firstNotNullOfOrNull { it.s("poster_path") } }?.let { return size + it }
        val found = when (kind) {
            CoverKind.Film -> tmdb("/search/movie", "query" to name, "language" to "en-US").all("results")
            CoverKind.Show -> tmdb("/search/tv", "query" to name, "language" to "en-US").all("results")
            else -> tmdb("/search/multi", "query" to name, "language" to "en-US").all("results").filter { it.s("media_type") == "movie" || it.s("media_type") == "tv" }
        }
        val o = surelyNamed(name, year, found, { listOf(it.s("title") ?: it.s("name"), it.s("original_title") ?: it.s("original_name")) }) { (it.s("release_date") ?: it.s("first_air_date"))?.take(4)?.toIntOrNull() }
        return o?.s("poster_path")?.let { size + it }.orEmpty()
    }

    /** The title a folder of downloads is surely of, with its pictures: AniList's of anime, else TMDB's; null where none is, or they can't be asked. */
    suspend fun surely(f: FoundTitle): Title? {
        if (f.kind == "Manga" || f.kind == "Novels") return try {
            anilist("{Page(perPage:10){media(search:${JsonPrimitive(f.name)},type:MANGA){$fields synonyms}}}").o("Page")?.all("media").orEmpty().filter { (it.s("format") == "NOVEL") == (f.kind == "Novels") }
                .let { l -> surelyNamed(f.name, f.year, l, { animeNames(it) + (it["synonyms"] as? JsonArray).orEmpty().map { s -> (s as? JsonPrimitive)?.contentOrNull } }) { it.o("startDate")?.i("year") } }?.let(::animeTitle)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        // Numbered with no season, as anime is ("E89"): AniList's first where the folder doesn't say.
        val anime = f.kind == "Anime" || f.kind == null && !f.film && f.videos.all { it.season == null }
        val bare = f.name.replace(Regex(" \\(?(19|20)\\d\\d\\)?$"), "")
        suspend fun ani() = try {
            anilist("{Page(perPage:10){media(search:${JsonPrimitive(bare)},type:ANIME){$fields synonyms}}}").o("Page")?.all("media").orEmpty().filter { (it.s("format") == "MOVIE") == f.film }
                .let { l -> surelyNamed(bare, f.year, l, { animeNames(it) + (it["synonyms"] as? JsonArray).orEmpty().map { s -> (s as? JsonPrimitive)?.contentOrNull } }) { it.i("seasonYear") ?: it.o("startDate")?.i("year") } }?.let(::animeTitle)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        suspend fun films() = if (!hasKey) null else try {
            val k = if (f.film) "movie" else "tv"
            tmdb("/search/$k", "query" to bare, "language" to "en-US").all("results").let { l -> surelyNamed(bare, f.year, l, { listOf(it.s("title") ?: it.s("name"), it.s("original_title") ?: it.s("original_name")) }) { (it.s("release_date") ?: it.s("first_air_date"))?.take(4)?.toIntOrNull() } }?.let { tmdbTitle(it, k) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        return if (anime) ani() ?: films() else films() ?: if (f.kind == null) ani() else null
    }

    /**
     * A page of one of a Nuvio collection's searches ([NuvioAsk]): TMDB's discover a page at a time, a list or collection whole (put
     * in order here, as TMDB doesn't), a Trakt list a page at a time. Newest first is of what is out already.
     */
    suspend fun nuvioPage(a: NuvioAsk, n: Int): Page {
        val path = a.path
        if (path == null) return traktPage(a, n)
        val film = a.kind == "movie"
        val out = when {
            path.startsWith("/discover/") -> {
                val q = LinkedHashMap(a.q)
                val dated = q["sort_by"]?.let { it.endsWith("date.desc") } == true
                if (dated && q.keys.none { it.endsWith("date.lte") }) q[if (film) "primary_release_date.lte" else "first_air_date.lte"] = platform.today()
                val o = tmdb(path, *q.toList().toTypedArray(), "page" to n, "language" to "en-US")
                return Page(o.all("results").mapNotNull { tmdbTitle(it, a.kind) }.filter { it.poster != null }, n < minOf(o.i("total_pages") ?: 0, 500))
            }
            path.startsWith("/collection/") -> if (n > 1) emptyList() else tmdb(path, "language" to "en-US").all("parts")
            // A list: a page at a time as it is ordered; to be put in another order, all of it first (a few pages).
            a.sort.isEmpty() -> { val o = tmdb(path, "page" to n, "language" to "en-US"); return Page(o.all("items").mapNotNull { tmdbTitle(it, a.kind) }.filter { it.poster != null }, n < (o.i("total_pages") ?: 0)) }
            n > 1 -> emptyList()
            else -> { val first = tmdb(path, "page" to 1, "language" to "en-US"); first.all("items") + (2..minOf(first.i("total_pages") ?: 1, 5)).flatMap { tmdb(path, "page" to it, "language" to "en-US").all("items") } }
        }
        fun date(o: JsonObject) = o.s("release_date") ?: o.s("first_air_date") ?: ""
        val sorted = when {
            a.sort.isEmpty() -> if (path.startsWith("/collection/")) out.sortedBy { date(it).ifEmpty { "9999" } } else out
            "date" in a.sort -> out.sortedByDescending(::date)
            a.sort.startsWith("vote_average") -> out.sortedByDescending { it.d("vote_average") ?: 0.0 }
            a.sort.startsWith("vote_count") -> out.sortedByDescending { it.d("vote_count") ?: 0.0 }
            else -> out.sortedByDescending { it.d("popularity") ?: 0.0 }
        }.let { if (a.sort.endsWith(".asc")) it.reversed() else it }
        return Page(sorted.mapNotNull { tmdbTitle(it, if (path.startsWith("/collection/")) "movie" else a.kind) }.filter { it.poster != null }, false)
    }
    /** A public list of Trakt's, with its posters ([TrackerIds.trakt], no sign-in): in the order it asks for, where Trakt takes it that way. */
    private suspend fun traktPage(a: NuvioAsk, n: Int): Page {
        val id = a.trakt ?: return Page(emptyList(), false)
        if (TrackerIds.trakt.isEmpty()) return Page(emptyList(), false)
        val type = when (a.kind) { "movie" -> "movie"; "tv" -> "show"; else -> "movie,show" }
        val (by, how) = a.sort.split(' ').let { it.getOrNull(0).orEmpty() to it.getOrNull(1) }
        val order = when (by) { "", "rank" -> null; "popularity", "released", "added", "title", "percentage", "votes", "runtime" -> by to (how ?: if (by == "title" || by == "runtime") "asc" else "desc"); else -> null }
        val headers = mapOf("trakt-api-version" to "2", "trakt-api-key" to TrackerIds.trakt, "Content-Type" to "application/json")
        suspend fun ask(sorted: Boolean) = withTimeout(15_000) { platform.send("https://api.trakt.tv/lists/$id/items/$type" + (if (sorted && order != null) "/${order.first}/${order.second}" else "") + "?page=$n&limit=$TRAKT_PAGE&extended=images", headers, null) }
        val got = ask(true).let { if (!it.ok && order != null) ask(false) else it }
        if (!got.ok) throw EngineError(tr("The server answered {1}", got.code))
        val items = withContext(Dispatchers.Default) { loose.parseToJsonElement(got.text) as? JsonArray }.orEmpty().mapNotNull { it as? JsonObject }
        val titles = items.mapNotNull { x ->
            val film = x.s("type") == "movie"; val o = x.o(if (film) "movie" else "show") ?: return@mapNotNull null
            val tmdbId = o.o("ids")?.i("tmdb") ?: return@mapNotNull null
            val poster = (o.o("images")?.get("poster") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { if (it.startsWith("http")) it else "https://$it" }
            Title(o.s("title") ?: return@mapNotNull null, (if (film) "movie/" else "tv/") + tmdbId, TMDB, poster, null, if (film) "Movie" else "TvSeries", o.i("year"))
        }
        return Page(titles, items.size >= TRAKT_PAGE)
    }

    /** AniList answers only so many a minute (30, in December 2026): asked too often, it says in how many [seconds] it will again. */
    internal class AskedToWait(val seconds: Long) : Exception(tr("AniList asks to wait a minute"))
    /** What each catalog last showed, the last few of them: going back to one (the switch at the top, another category) asks nothing while it isn't old. */
    private class Held(val rows: List<ExploreRow>, val lead: List<Title>, val at: Long)
    private val held = LinkedHashMap<Asked, Held>()
    /** What it shows asked for again. */
    fun again() { of?.let { load(it.kind, it.seek, true, it.from) } }
    /** Fills the page for [kind] and [seek] from [from], unless it holds just that and not for long. */
    fun load(kind: Exploring, seek: Seek, again: Boolean = false, from: Catalog = Catalog.own(kind)) {
        val again = again || said != Lang.code; if (said != Lang.code) held.clear(); said = Lang.code
        val asked = Asked(kind, seek, adult(), from)
        if (!again && of == asked && rows.isNotEmpty() && platform.now() - at < 30 * 60_000) return
        if (!again && of == asked && job?.isActive == true) return
        job?.cancel()
        if (of != asked) { rows = emptyList(); lead = emptyList() }
        val same = of == asked; of = asked; failed = null; blocked = false
        val had = held[asked]
        if (!again && !same && had != null) { rows = had.rows; lead = had.lead; at = had.at; if (platform.now() - at < 30 * 60_000) { busy = false; return } }
        job = scope.launch {
            busy = true
            try {
                for (turn in 1..3) { try { if (from.apart) apart(from, kind, seek) else when (kind) { Exploring.Films -> films(seek); Exploring.Shorts -> shorts(seek); Exploring.Anime -> anime(seek); Exploring.Manga -> manga(seek); Exploring.Novels -> manga(seek, novels = true) }; at = platform.now()
                    if (rows.isNotEmpty() && failed == null) { held.remove(asked); held[asked] = Held(rows, lead, at); while (held.size > 8) held.remove(held.keys.first()) }
                    break } catch (e: TimeoutCancellationException) { failed = tr("It took too long to answer") } catch (e: CancellationException) { throw e }
                // Told to wait, it asks again by itself then; Try again meanwhile asks at once.
                catch (e: AskedToWait) { if (rows.isEmpty()) failed = e.message; busy = false; if (turn == 3) break; delay(e.seconds * 1000); failed = null; busy = true; continue }
                catch (t: Throwable) { blocked = (t as? TmdbUnreached)?.blocked == true; if (rows.isEmpty()) failed = if (t.message?.contains("resolve host") == true) tr("There is no connection") else if (kind == Exploring.Films && t.message == "HTTP 401") tr("TMDB didn't accept your key. See Settings, Services and keys") else t.message ?: tr("Couldn't be reached") }
                break }
            } finally { if (job === coroutineContext[Job]) busy = false }
        }
    }
    /** A tracker's own catalog; its first rows' titles in the banner, of those Explore can open. */
    private suspend fun apart(from: Catalog, kind: Exploring, s: Seek) {
        var any = false
        catalogs.rows(from, kind, s) { l -> any = true; rows = l; lead = l.take(2).flatMap { r -> r.pager.items.filter { it.explored }.take(3) }.distinctBy { it.key } }
        if (!any) { rows = emptyList(); failed = tr("Nothing matches these choices") }
    }
    private class Def(val name: String, val kind: String, val path: String, vararg val q: Pair<String, Any?>)
    private suspend fun films(s: Seek) = coroutineScope {
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        val today = platform.today()
        val defs = if (!s.any) listOf(
            Def(tr("Trending films"), "movie", "/trending/movie/week"), Def(tr("Trending shows"), "tv", "/trending/tv/week"), Def(tr("In cinemas"), "movie", "/movie/now_playing"), Def(tr("New episodes today"), "tv", "/tv/airing_today"),
            Def(tr("Popular films"), "movie", "/movie/popular"), Def(tr("Popular shows"), "tv", "/tv/popular"), Def(tr(SHORT_DRAMAS), "tv", "/discover/tv", "with_keywords" to exploreTopics[SHORT_DRAMAS], "sort_by" to "popularity.desc"),
            Def(tr("Coming soon"), "movie", "/movie/upcoming"), Def(tr("Best films"), "movie", "/movie/top_rated"), Def(tr("Best shows"), "tv", "/tv/top_rated"),
        ) else {
            val (movie, tv) = s.genre?.let { genres[it] } ?: (null to null)
            val few = s.language != null && s.language != "en" || s.country != null && s.country != "US" || s.topic != null
            fun of(name: String, kind: String, vararg q: Pair<String, Any?>) = Def(name, kind, "/discover/$kind", "with_genres" to (if (kind == "movie") movie else tv), (if (kind == "movie") "primary_release_year" else "first_air_date_year") to s.year, "vote_average.gte" to s.rating, "with_original_language" to s.language,
                "with_origin_country" to s.country, "with_keywords" to s.topic?.let { exploreTopics[it] }, "vote_count.gte" to (if (s.rating != null) (if (few) 20 else 150) else null), *q)
            listOf(
                of(tr("Popular films"), "movie", "sort_by" to "popularity.desc"), of(tr("Popular shows"), "tv", "sort_by" to "popularity.desc"),
                of(tr("New films"), "movie", "sort_by" to "primary_release_date.desc", "primary_release_date.lte" to today, "vote_count.gte" to 3), of(tr("New shows"), "tv", "sort_by" to "first_air_date.desc", "first_air_date.lte" to today, "vote_count.gte" to 3),
                of(tr("Best films"), "movie", "sort_by" to "vote_average.desc", "vote_count.gte" to (if (few) 20 else 100)), of(tr("Best shows"), "tv", "sort_by" to "vote_average.desc", "vote_count.gte" to (if (few) 10 else 50)),
                // One kind may not have the genre.
            ).filter { s.genre == null || (if (it.kind == "movie") movie else tv) != null }
        }
        tmdbRows(defs)
    }
    /** Explore's row of trailers (TrailerFeed.kt): what comes to cinemas soon, asked for now and then. */
    var trailers by mutableStateOf<List<ToTrail>>(emptyList()); private set
    private var trailersAt = 0L
    suspend fun findTrailers() {
        if (!hasKey || trailers.isNotEmpty() && platform.now() - trailersAt < 6 * 3_600_000L) return
        try { trailers = toTrail(TrailerList.Soon, 1).first.filter { it.art != null }.take(15); trailersAt = platform.now() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    /** And its row of anime's: those to come that AniList has a trailer of. */
    var animeTrailers by mutableStateOf<List<ToTrail>>(emptyList()); private set
    private var animeTrailersAt = 0L
    suspend fun findAnimeTrailers() {
        if (animeTrailers.isNotEmpty() && platform.now() - animeTrailersAt < 6 * 3_600_000L) return
        try { animeTrailers = toTrail(TrailerList.AnimeSoon, 1).first.take(15); animeTrailersAt = platform.now() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    /** AniList's anime of [list] with a trailer, on YouTube as all of theirs are; with what its page here says, so that none is asked for by itself (AniList answers so many a minute). */
    private suspend fun animeToTrail(list: TrailerList, n: Int): Pair<List<ToTrail>, Boolean> {
        val by = when (list) { TrailerList.AnimeSoon -> "status:NOT_YET_RELEASED,sort:POPULARITY_DESC"; TrailerList.AnimeAiring -> "status:RELEASING,sort:POPULARITY_DESC"; else -> "sort:TRENDING_DESC" }
        val o = anilist("{Page(page:$n,perPage:30){pageInfo{hasNextPage} media(type:ANIME,$by,isAdult:false){$fields startDate{year month day} description(asHtml:false) genres duration idMal trailer{id site}}}}").o("Page") ?: return emptyList<ToTrail>() to false
        return o.all("media").mapNotNull { m ->
            val t = animeTitle(m) ?: return@mapNotNull null
            val tube = m.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id")?.takeIf { Regex("[\\w-]{6,20}").matches(it) } ?: return@mapNotNull null
            val day = m.o("startDate")?.let { d -> dateDay("${d.i("year") ?: return@let null}-${(d.i("month") ?: return@let null).toString().padStart(2, '0')}-${(d.i("day") ?: return@let null).toString().padStart(2, '0')}") }
            val told = Details(t, unmarked(m.s("description")), null, (m["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, m.i("duration"), null, emptyList(), emptyList(), ids = mapOf("anilist" to t.url))
            ToTrail(t, day, "https://i.ytimg.com/vi/$tube/hqdefault.jpg", tube, told)
        }.distinctBy { it.title.key } to (o.o("pageInfo")?.get("hasNextPage")?.toString() == "true")
    }
    /** Page [n] of [list]'s titles, and whether there are more. */
    suspend fun toTrail(list: TrailerList, n: Int): Pair<List<ToTrail>, Boolean> {
        if (list.anime) return animeToTrail(list, n)
        val today = platform.today(); val kind = if (list == TrailerList.Shows) "tv" else "movie"
        val o = when (list) {
            // Not TMDB's own list of them, which has films out for weeks in it.
            TrailerList.Soon -> tmdb("/discover/movie", "primary_release_date.gte" to dayAfter(today), "sort_by" to "popularity.desc", "page" to n, "language" to "en-US")
            TrailerList.Cinemas -> tmdb("/movie/now_playing", "page" to n, "language" to "en-US")
            else -> tmdb("/trending/$kind/week", "page" to n, "language" to "en-US")
        }
        return o.all("results").mapNotNull { x -> tmdbTitle(x, kind)?.takeIf { it.poster != null }?.let { t -> ToTrail(t, dateDay(x.s("release_date") ?: x.s("first_air_date")), x.s("backdrop_path")?.let { ART + "w780" + it }) } } to (n < (o.i("total_pages") ?: 0))
    }
    private fun dayAfter(date: String): String { val d = dateDay(date) ?: return date; val (y, m, day) = today((d + 1) * DAY_MS); return "$y-${m.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}" }
    private suspend fun page(d: Def, n: Int): Page { val q = d.q.associate { it }.toList().toTypedArray(); val o = tmdb(d.path, *q, "page" to n, "language" to "en-US"); return Page(o.all("results").mapNotNull { tmdbTitle(it, d.kind) }.filter { it.poster != null }, n < (o.i("total_pages") ?: 0)) }
    /** Short dramas (Shorts): TMDB's shows with their keywords, the most watched, newest and best, then by where they were made. */
    private suspend fun shorts(s: Seek) {
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        val today = platform.today()
        fun of(name: String, vararg q: Pair<String, Any?>) = Def(name, "tv", "/discover/tv", "with_keywords" to exploreTopics[SHORT_DRAMAS], "with_genres" to s.genre?.let { genres[it]?.second }, "first_air_date_year" to s.year,
            "vote_average.gte" to s.rating, "vote_count.gte" to (if (s.rating != null) 3 else null), "with_original_language" to s.language, "with_origin_country" to s.country, *q)
        // Where they come from, while no country is chosen: China makes most, then Korea, Thailand, the US and Japan.
        val places = if (s.country != null) emptyList() else listOf(tr("From China") to "CN", tr("From Korea") to "KR", tr("From Thailand") to "TH", tr("From the US") to "US", tr("From Japan") to "JP")
        tmdbRows(listOf(
            of(tr("Popular short dramas"), "sort_by" to "popularity.desc"),
            of(tr("Latest short dramas"), "sort_by" to "first_air_date.desc", "first_air_date.lte" to today),
            of(tr("Top short dramas"), "sort_by" to "vote_average.desc", "vote_count.gte" to 3),
        ) + places.map { (name, c) -> of(name, "sort_by" to "popularity.desc", "with_origin_country" to c) })
    }
    /** [defs]' first pages, all at once, each a row as it comes; the first rows' titles in the banner. */
    private suspend fun tmdbRows(defs: List<Def>) = coroutineScope {
        val firsts = defs.map { d -> async { runCatching { page(d, 1) } } }
        val out = ArrayList<ExploreRow>()
        var wrong: Throwable? = null
        for ((i, f) in firsts.withIndex()) {
            val p = f.await().getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; wrong = it; null } ?: continue
            if (p.items.isEmpty()) continue
            out += ExploreRow(defs[i].name, Pager(scope, p) { n -> page(defs[i], n) })
            rows = out.toList()
            if (out.size <= 2) lead = out.flatMap { it.pager.items.take(if (out.size == 1) 5 else 3) }.let { l -> if (out.size == 1) l else out[0].pager.items.take(3) + out[1].pager.items.take(3) }
        }
        if (out.isEmpty()) wrong?.let { throw it } ?: run { failed = tr("Nothing matches these choices") }
    }
    private val fields = "id type title{romaji english native} coverImage{extraLarge large} bannerImage format averageScore seasonYear startDate{year}"
    private suspend fun anime(s: Seek) {
        val (y, m) = platform.today().split("-").let { it[0].toInt() to it[1].toInt() }
        val seasons = listOf("WINTER", "SPRING", "SUMMER", "FALL"); val now = (m - 1) / 3
        val last = if (now == 0) seasons[3] to y - 1 else seasons[now - 1] to y
        val limit = aniLimit(s, Exploring.Anime, adult())
        // Rows that choose what is chosen already aren't asked for: AniList takes each only once.
        val dated = s.year != null || s.season != null; val stands = s.year != null || s.status != null
        val defs = listOfNotNull(
            tr("Trending") to "sort:TRENDING_DESC",
            if (stands) null else tr("Airing now") to "status:RELEASING,sort:POPULARITY_DESC",
            if (dated || s.status != null) null else tr("Best of this season") to "season:${seasons[now]},seasonYear:$y,sort:SCORE_DESC",
            if (dated || s.status != null) null else tr("Best of last season") to "season:${last.first},seasonYear:${last.second},sort:SCORE_DESC",
            tr("Popular") to "sort:POPULARITY_DESC", if (s.format != null) null else tr("Films") to "format:MOVIE,sort:POPULARITY_DESC",
            if (stands) null else tr("Coming soon") to "status:NOT_YET_RELEASED,sort:POPULARITY_DESC",
            tr("Best rated") to "sort:SCORE_DESC",
        )
        fun ask(d: Pair<String, String>, n: Int) = "Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:ANIME,${d.second}$limit){$fields}}"
        fun page(o: JsonObject?): Page = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
        // All in one question: it answers only so many a minute.
        val got = anilist("{" + defs.withIndex().joinToString(" ") { (i, d) -> "r$i:" + ask(d, 1) } + "}")
        rows = defs.mapIndexedNotNull { i, d -> page(got.o("r$i")).takeIf { it.items.isNotEmpty() }?.let { p -> ExploreRow(d.first, Pager(scope, p) { n -> page(anilist("{" + ask(d, n) + "}").o("Page")) }) } }
        lead = rows.firstOrNull()?.pager?.items?.take(6).orEmpty()
        if (rows.isEmpty()) failed = tr("Nothing matches these choices")
    }
    /** AniList's manga, or its light novels alone ([novels]), with Korea's and China's novels from MangaBaka among them. */
    private suspend fun manga(s: Seek, novels: Boolean = false) {
        val limit = aniLimit(s, if (novels) Exploring.Novels else Exploring.Manga, adult())
        val stands = s.year != null || s.status != null
        val defs = listOfNotNull(
            tr("Trending") to "sort:TRENDING_DESC",
            if (!stands) tr("Publishing now") to "status:RELEASING,sort:POPULARITY_DESC" else null,
            tr("Popular") to "sort:POPULARITY_DESC",
            if (novels) tr("From Japan") to "countryOfOrigin:\"JP\",sort:POPULARITY_DESC" else tr("Manhwa") to "countryOfOrigin:\"KR\",sort:POPULARITY_DESC",
            // Of novels AniList has Japan's alone: Korea's and China's are MangaBaka's ([abroad]).
            if (novels) null else tr("Manhua") to "countryOfOrigin:\"CN\",sort:POPULARITY_DESC",
            tr("Best rated") to "sort:SCORE_DESC",
            if (!stands) tr("Coming soon") to "status:NOT_YET_RELEASED,sort:POPULARITY_DESC" else null,
            // A language chosen says the country already: said twice, AniList answers nothing.
        ).filter { "countryOfOrigin" !in limit || "countryOfOrigin" !in it.second }
        fun ask(d: Pair<String, String>, n: Int) = "Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:MANGA,${d.second}$limit){$fields}}"
        fun page(o: JsonObject?): Page = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
        val got = anilist("{" + defs.withIndex().joinToString(" ") { (i, d) -> "r$i:" + ask(d, 1) } + "}")
        rows = defs.mapIndexedNotNull { i, d -> page(got.o("r$i")).takeIf { it.items.isNotEmpty() }?.let { p -> ExploreRow(d.first, Pager(scope, p) { n -> page(anilist("{" + ask(d, n) + "}").o("Page")) }) } }
        lead = rows.firstOrNull()?.pager?.items?.take(6).orEmpty()
        if (novels) {
            val own = rows; val after = own.indexOfFirst { it.name == tr("Popular") } + 1
            abroad(s) { l -> rows = own.take(after) + l + own.drop(after); if (own.isEmpty()) lead = l.first().pager.items.take(6) }
        }
        if (rows.isEmpty()) failed = tr("Nothing matches these choices")
    }
    /** The rows of Korea's and China's novels, each as it comes; left out where MangaBaka doesn't answer: AniList's are there all the same. */
    private suspend fun abroad(s: Seek, told: (List<ExploreRow>) -> Unit) = coroutineScope {
        val adult = adult(); val out = ArrayList<ExploreRow>()
        val asked = listOf(tr("From Korea") to "ko", tr("From China") to "zh").map { (name, l) -> val q = bakaQuery(s, true, adult, bakaLanguages.getValue(l)); Triple(name, q, async { quiet { bakaList(platform, q, "popularity_asc", 1, bakaNamed) } }) }
        for ((name, q, first) in asked) { val p = first.await() ?: continue
            if (p.items.isNotEmpty()) { out += ExploreRow(name, Pager(scope, p) { n -> bakaList(platform, q, "popularity_asc", n, bakaNamed) }, "MangaBaka"); told(out.toList()) } }
    }
    /** [f]'s answer, or null where it doesn't come. */
    private suspend fun <T> quiet(f: suspend () -> T): T? = try { f() } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    /** Page [n] of a search of novels ([own], AniList's) with Korea's and China's, which AniList hasn't: after its own, or among them ([mixed]). [also]: what else MangaBaka is asked. */
    private suspend fun withAbroad(own: Page, s: Seek, sort: String, n: Int, also: String, mixed: Boolean): Page {
        val p = quiet { bakaList(platform, bakaQuery(s, true, adult(), bakaLanguages.getValue("ko") + bakaLanguages.getValue("zh")) + also, sort, n, bakaNamed) } ?: return own
        val all = if (!mixed) own.items + p.items else (0 until maxOf(own.items.size, p.items.size)).flatMap { listOfNotNull(own.items.getOrNull(it), p.items.getOrNull(it)) }
        return Page(all.distinctBy { it.key }, own.more || p.more)
    }

    /** What TMDB has by the name [query], films and shows together, or only [kind]'s; or AniList, for anime and manga ([what]). Narrowed by [seek]. A page at a time.
     *  A person's name gives what they are known for, as SkyStream Dev's. TMDB's search has no filters: its pages are sifted here, and read on until something is left. */
    suspend fun find(what: Exploring, query: String, seek: Seek = Seek(), kind: String? = null): Pager {
        // Short dramas are films' and shows' search, kept to shows with their keywords.
        if (what == Exploring.Shorts) return find(Exploring.Films, query, seek.copy(topic = SHORT_DRAMAS), "tv")
        val anime = !what.tmdb
        if (!anime && !hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        if (anime) {
            val manga = what == Exploring.Manga || what == Exploring.Novels
            val limit = aniLimit(seek, what, adult())
            suspend fun page(n: Int): Page {
                val o = anilist("{Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:${if (manga) "MANGA" else "ANIME"},search:${JsonPrimitive(query)},sort:SEARCH_MATCH$limit){$fields}}}").o("Page")
                val own = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
                return if (what == Exploring.Novels) withAbroad(own, seek, "relevance_desc", n, "&q=" + webEnc(query), false) else own
            }
            return Pager(scope, page(1), ::page)
        }
        val (movie, tv) = seek.genre?.let { genres[it] } ?: (null to null)
        val forAdults = adult()
        fun fits(o: JsonObject): Boolean {
            val k = o.s("media_type") ?: return false
            // Inside a private space, what TMDB marks for adults alone.
            if (forAdults && (o["adult"] as? JsonPrimitive)?.booleanOrNull != true) return false
            if (k != "movie" && k != "tv" || kind != null && k != kind) return false
            if (seek.genre != null) { val g = if (k == "movie") movie else tv; if (g == null || (o["genre_ids"] as? JsonArray).orEmpty().none { (it as? JsonPrimitive)?.intOrNull == g }) return false }
            if (seek.year != null && (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull() != seek.year) return false
            if (seek.rating != null && (o.d("vote_average") ?: 0.0) < seek.rating) return false
            if (seek.language != null && o.s("original_language") != seek.language) return false
            return true
        }
        // A topic and a film's country aren't in the search's answer: the title's own page tells them, asked of those left, all at once.
        val topic = seek.topic?.let { exploreTopics[it] }?.split('|')?.mapNotNull { it.toIntOrNull() }?.toSet()
        fun from(o: JsonObject?) = (o?.get("origin_country") as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == seek.country }
        suspend fun deeper(o: JsonObject): Boolean {
            if (topic == null && seek.country == null) return true
            val k = o.s("media_type"); val id = o.i("id") ?: return false
            // A show's country is in the answer already.
            if (seek.country != null && k == "tv" && !from(o)) return false
            if (topic == null && k == "tv") return true
            val d = try { tmdb("/$k/$id", "append_to_response" to "keywords") } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
            if (seek.country != null && !from(d)) return false
            return topic == null || d.o("keywords")?.let { it.all("keywords") + it.all("results") }.orEmpty().any { it.i("id") in topic }
        }
        var next = 1; var last = Int.MAX_VALUE
        suspend fun page(@Suppress("UNUSED_PARAMETER") n: Int): Page {
            val got = ArrayList<Title>()
            // Sifted, a page may keep nothing: up to five are read for one that keeps something.
            repeat(5) {
                if (next > last || got.isNotEmpty()) return@repeat
                val o = tmdb("/search/multi", "query" to query, "page" to next, "include_adult" to forAdults, "language" to "en-US")
                // Each one asked about besides: no further than the 10 best pages (200 titles).
                last = (o.i("total_pages") ?: 0).let { if (topic != null || seek.country != null) minOf(it, 10) else it }; next++
                val all = o.all("results").flatMap { r -> if (r.s("media_type") == "person") r.all("known_for").map { k -> if (k.s("media_type") != null) k else JsonObject(k + ("media_type" to JsonPrimitive("movie"))) } else listOf(r) }
                val near = all.filter(::fits)
                if (popular.size > 800) popular.clear()
                for (o in near) o.d("popularity")?.let { p -> tmdbTitle(o, null)?.let { popular[it.key] = p } }
                for (o in near) (o.s("original_title") ?: o.s("original_name"))?.let { n -> tmdbTitle(o, null)?.let { t -> if (n != t.name) called.getOrPut(t.key) { HashMap(3) }[""] = n } }
                got += coroutineScope { near.map { o -> async { o.takeIf { deeper(it) } } }.awaitAll() }.filterNotNull().mapNotNull { tmdbTitle(it, null) }
            }
            return Page(got.distinctBy { it.url }, next <= last)
        }
        return Pager(scope, page(1), ::page)
    }

    /** What fits [seek] with no title typed, in [order]: TMDB's films and shows together, or only [kind]'s, or AniList's. A page at a time. */
    suspend fun browse(what: Exploring, seek: Seek, kind: String? = null, order: FindOrder = FindOrder.Popular): Pager {
        val today = platform.today()
        if (!what.tmdb) {
            val manga = what != Exploring.Anime
            // What isn't out yet would be the newest; asked for by its status, it is what is wanted. Those of no known day come first of all without a limit.
            val sort = when (order) { FindOrder.Popular -> "POPULARITY_DESC"; FindOrder.New -> "START_DATE_DESC"; FindOrder.Best -> "SCORE_DESC" } + if (order == FindOrder.New && seek.status == null) ",status_not:NOT_YET_RELEASED" + (if (seek.year == null) ",startDate_greater:19000000,startDate_lesser:${(today.filter { it.isDigit() }.toIntOrNull() ?: 99990000) + 1}" else "") else ""
            suspend fun page(n: Int): Page {
                val o = anilist("{Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:${if (manga) "MANGA" else "ANIME"},sort:$sort${aniLimit(seek, what, adult())}){$fields}}}").o("Page")
                val own = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
                if (what != Exploring.Novels) return own
                val (by, until) = when (order) { FindOrder.Popular -> "popularity_asc" to ""; FindOrder.Best -> "score_desc" to ""; FindOrder.New -> "published_start_date_desc" to (if (seek.year == null && seek.status == null) "&published_start_date_upper=$today" else "") }
                return withAbroad(own, seek, by, n, until, true)
            }
            return Pager(scope, page(1), ::page)
        }
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        // Inside a private space for what is NSFW, TMDB's films and shows have no place.
        if (adult()) return Pager(scope, Page(emptyList(), false)) { Page(emptyList(), false) }
        val shorts = what == Exploring.Shorts; val s = if (shorts) seek.copy(topic = SHORT_DRAMAS) else seek
        val few = s.language != null && s.language != "en" || s.country != null && s.country != "US" || s.topic != null
        // The kinds that have the genre: with neither, there is nothing.
        val kinds = listOf("movie", "tv").filter { k -> (if (shorts) k == "tv" else kind == null || kind == k) && (s.genre == null || genres[s.genre]?.let { if (k == "movie") it.first else it.second } != null || k == "tv" && s.topic == null && s.genre in showTags) }
        fun asked(k: String): List<Pair<String, Any?>> { val film = k == "movie"; val day = if (film) "primary_release_date" else "first_air_date"
            val votes = when { order == FindOrder.Best -> if (shorts) 3 else if (few) (if (film) 20 else 10) else 300; s.rating != null -> if (shorts) 3 else if (few) 20 else 150; order == FindOrder.New && !shorts -> 3
                // The most looked at of all are talk shows nobody rated.
                order == FindOrder.Popular && !shorts -> if (few) 3 else 20; else -> null }
            return listOf("with_genres" to s.genre?.let { genres[it] }?.let { if (film) it.first else it.second }, (if (film) "primary_release_year" else "first_air_date_year") to s.year, "vote_average.gte" to s.rating, "vote_count.gte" to votes,
                "with_original_language" to s.language, "with_origin_country" to s.country, "with_keywords" to (s.topic?.let { exploreTopics[it] } ?: s.genre?.takeIf { !film && genres[it]?.second == null }?.let { showTags[it] }), "$day.lte" to today.takeIf { order == FindOrder.New },
                "sort_by" to when (order) { FindOrder.Popular -> "popularity.desc"; FindOrder.New -> "$day.desc"; FindOrder.Best -> "vote_average.desc" }) }
        // Films' and shows' pages of the same number put together, each in its place by what they are ordered by.
        fun rank(o: JsonObject) = when (order) { FindOrder.Popular -> o.d("popularity") ?: 0.0; FindOrder.Best -> o.d("vote_average") ?: 0.0; FindOrder.New -> (o.s("release_date") ?: o.s("first_air_date"))?.filter { it.isDigit() }?.toDoubleOrNull() ?: 0.0 }
        val last = HashMap<String, Int>()
        suspend fun page(n: Int): Page = coroutineScope {
            val got = kinds.filter { n <= (last[it] ?: 1) }.map { k -> async { val o = tmdb("/discover/$k", *asked(k).toTypedArray(), "page" to n, "language" to "en-US"); last[k] = minOf(o.i("total_pages") ?: 0, 500); o.all("results").map { k to it } } }.awaitAll()
            Page((if (got.size < 2) got.flatten() else got.flatten().sortedByDescending { rank(it.second) }).mapNotNull { (k, o) -> tmdbTitle(o, k) }.filter { it.poster != null }, kinds.any { n < (last[it] ?: 0) })
        }
        return Pager(scope, page(1), ::page)
    }

    /** Two posters of what is popular in each genre, for its card in Search: asked once a day, kept among what may be thrown away. */
    val genrePictures = GenrePictures()
    inner class GenrePictures {
        private var kept by mutableStateOf<Map<String, Map<String, List<String>>>?>(null)
        private val asking = kotlinx.coroutines.sync.Mutex()
        fun of(what: Exploring): Map<String, List<String>> = kept?.entries?.firstOrNull { it.key.startsWith(what.name + "|") }?.value.orEmpty()
        suspend fun load(what: Exploring) = asking.withLock {
            val file = "$CACHE/genre-cards.json"; val day = what.name + "|" + platform.today()
            val was = kept ?: withContext(Dispatchers.Default) { platform.read(file)?.let { runCatching { loose.decodeFromString<Map<String, Map<String, List<String>>>>(it) }.getOrNull() } }.orEmpty().also { kept = it }
            if (day in was) return@withLock
            val got = try { if (what.tmdb) ofTmdb(what) else ofAniList(what) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return@withLock }
            if (got.isEmpty()) return@withLock
            val next = was.filterKeys { !it.startsWith(what.name + "|") } + (day to got); kept = next
            withContext(Dispatchers.Default) { platform.write(file, loose.encodeToString(next)) }
        }
        /** Two for each, none on two cards. */
        private fun apart(all: List<Pair<String, List<String>>>): Map<String, List<String>> { val used = HashSet<String>(); return all.associate { (g, l) -> g to l.filter { it !in used }.take(2).onEach { used += it } }.filterValues { it.size == 2 } }
        private val cards get() = listOf(null, "movie", "tv")
        private suspend fun ofTmdb(what: Exploring) = if (!hasKey) emptyMap() else coroutineScope {
            apart(cards.flatMap { genreCards(what, it) }.distinct().map { g -> async {
                val (film, show) = genres.getValue(g); val k = if (film != null && what != Exploring.Shorts) "movie" else "tv"
                g to try { tmdb("/discover/$k", "with_genres" to if (k == "movie") film else show, "with_keywords" to if (what == Exploring.Shorts) exploreTopics[SHORT_DRAMAS] else null, "vote_count.gte" to if (what == Exploring.Shorts) null else 50, "sort_by" to "popularity.desc", "page" to 1)
                    .all("results").mapNotNull { o -> o.s("poster_path")?.let { ART + "w154" + it } } } catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e; emptyList() } catch (_: Throwable) { emptyList() }
            } }.awaitAll())
        }
        private suspend fun ofAniList(what: Exploring): Map<String, List<String>> {
            val all = genreCards(what, null)
            val o = anilist("{" + all.withIndex().joinToString(" ") { (i, g) -> "r$i:Page(perPage:20){media(type:${if (what == Exploring.Anime) "ANIME" else "MANGA"},sort:TRENDING_DESC${aniLimit(Seek(genre = g), what)}){coverImage{large}}}" } + "}")
            return apart(all.mapIndexed { i, g -> g to o.o("r$i")?.all("media").orEmpty().mapNotNull { it.o("coverImage")?.s("large") } })
        }
    }

    /** How much TMDB's titles are looked at now, by their key: as the last searches were answered. */
    private val popular = HashMap<String, Double>()
    fun popularityOf(t: Title): Double? = popular[t.key]
    /** What TMDB calls a title in another language than English, by its key and the language: as the last searches were answered. */
    private val called = HashMap<String, HashMap<String, String>>()
    /** The names [t] goes by besides its own: the language it was made in, those it was searched in, and AniList's. */
    fun namesOf(t: Title): List<String> = called[t.key]?.values?.toList().orEmpty() + alsoNamed[t.key].orEmpty() + more[t.key]?.names.orEmpty()
    /** Its name in [lang] (TMDB's code), where a search was answered in that. */
    fun nameIn(t: Title, lang: String): String? = called[t.key]?.get(lang)
    /** [query] asked of TMDB in [lang] too, for the names its titles have in it; and each one's English name with those. */
    private suspend fun askIn(query: String, lang: String): Map<String, String> {
        val got = tmdb("/search/multi", "query" to query, "include_adult" to adult(), "language" to lang).all("results").mapNotNull { tmdbTitle(it, null) }
        if (called.size > 800) called.clear()
        for (t in got) called.getOrPut(t.key) { HashMap(3) }[lang] = t.name
        return got.associate { it.key to it.name }
    }
    private val namedIn = HashSet<String>()
    private val alsoNamed = HashMap<String, List<String>>()
    /** The other names TMDB knows [titles] by ("Harry Potter and the Sorcerer's Stone" in America), a small answer each, asked once a run; true where any came. */
    suspend fun learnNames(titles: List<Title>): Boolean { if (!hasKey) return false
        if (alsoNamed.size > 400) alsoNamed.clear()
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        return coroutineScope { titles.filter { it.source == TMDB && it.key !in alsoNamed }.take(20).map { t -> async { gate.acquire(); try {
            val o = tmdb("/" + t.url + "/alternative_titles"); alsoNamed[t.key] = (o.all("titles") + o.all("results")).mapNotNull { it.s("title") }.filter { it.length > 1 }.distinct(); true
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } finally { gate.release() } } }.awaitAll().any { it } }
    }
    /** The names of [query]'s titles in [l], asked once a run; false where there is no key or nothing came. */
    suspend fun nameIn(query: String, l: String): Boolean { if (!hasKey || !namedIn.add("$l|$query")) return false; return runCatching { askIn(query, l).isNotEmpty() }.getOrElse { if (it is CancellationException) throw it; false } }
    /** What [query], typed in another language, is in English ([englishName]): by TMDB, or by AniList for anime, manga and novels, and TMDB where that has nothing. */
    suspend fun inEnglish(what: Exploring?, query: String): String? {
        if (what != null && !what.tmdb) {
            val got = try { find(what, query).items } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
            got.map { it.name to more[it.key]?.names.orEmpty() }.let { if (foreign(query)) englishName(query, it) else englishOfOurs(query, it, false) }?.let { return it }
        }
        if (!hasKey || what != null && !what.tmdb && !foreign(query)) return null
        val lang = lettersOf(query).firstOrNull()?.let { if (it == "zh") "zh-CN" else it }
        return coroutineScope {
            val own = async { if (lang == null) emptyMap() else askIn(query, lang) }
            val en = tmdb("/search/multi", "query" to query, "include_adult" to adult(), "language" to "en-US").all("results").filter { it.s("media_type") != "person" }
            val names = own.await()
            val titles = en.mapNotNull { o -> tmdbTitle(o, null)?.let { t -> t to (t.name to listOfNotNull(names[t.key], o.s("original_title") ?: o.s("original_name"))) } }; val found = titles.map { it.second }
            val name = (if (foreign(query)) englishName(query, found) else englishOfOurs(query, found, true)) ?: return@coroutineScope null
            // One of a series was found by it, or several with names that share nothing: the series is what is looked for.
            if (oneOfMany(query, name, found)) seriesOf(titles.map { it.first }) ?: name else name
        }
    }
    /** The series most of the first films of [titles] are in, by its English name; null where they are in none, or it couldn't be asked. */
    private suspend fun seriesOf(titles: List<Title>): String? = coroutineScope {
        titles.filter { it.source == TMDB && it.isFilm }.take(3).map { t -> async {
            try { withTimeoutOrNull(2_000) { tmdb("/" + t.url, "language" to "en-US").o("belongs_to_collection")?.s("name") } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } }.awaitAll()
            .filterNotNull().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let(::seriesName)
    }
    /** A film or show by its IMDb id, to open; null where TMDB has it not. */
    suspend fun byImdb(imdb: String): Title? {
        if (!hasKey || !imdb.startsWith("tt")) return null
        val o = tmdb("/find/$imdb", "external_source" to "imdb_id", "language" to "en-US")
        return o.all("movie_results").firstOrNull()?.let { tmdbTitle(it, "movie") } ?: o.all("tv_results").firstOrNull()?.let { tmdbTitle(it, "tv") }
    }

    /** The day [n] days ago, as TMDB writes one (2026-10-14). */
    private fun daysAgo(n: Int): String { val (y, m, d) = civil((platform.now().floorDiv(DAY_MS) - n).toInt()); return "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}" }
    /**
     * Titles to add to a collection that fills itself with [fill] ([fills]; anime for a tracker of anime): anime trending on AniList, a country's
     * popular shows, films trending this week; else films and shows trending this week. Nothing where TMDB's are asked without a key.
     */
    /** AniList's manga or novels ([what]) most read this week, for a collection of them to be added to. */
    suspend fun popularReads(what: Exploring): List<Title> =
        anilist("{Page(page:1,perPage:24){media(type:MANGA,sort:TRENDING_DESC${aniLimit(Seek(), what, adult())}){$fields}}}").o("Page")?.all("media").orEmpty()
            .mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }
    suspend fun popular(fill: String?): List<Title> = when {
        fill == FILL_ANIME -> anilist("{Page(page:1,perPage:24){media(type:ANIME,sort:TRENDING_DESC,isAdult:false){$fields}}}").o("Page")?.all("media").orEmpty()
            .mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }
        !hasKey -> emptyList()
        fill == FILL_FILMS -> page(Def("", "movie", "/trending/movie/week"), 1).items
        // A country's dramas airing lately: not its variety, talk, news, cartoons or children's shows (anime fills a collection of its own), nor those long over.
        fill != null && fill in fills -> page(Def("", "tv", "/discover/tv", "with_origin_country" to fill, "sort_by" to "popularity.desc", "without_genres" to "10764|10767|10763|16|10762",
            "air_date.gte" to daysAgo(60)), 1).items
        else -> tmdb("/trending/all/week", "language" to "en-US").all("results").mapNotNull { tmdbTitle(it, null) }.filter { it.poster != null }
    }
    /**
     * What For you needs of one of TMDB's ("movie/27205", "tv/1396"): its genres and language, and what TMDB recommends after it
     * (two pages), each with its genres, language and votes. Null without a key.
     */
    suspend fun tasteOfTmdb(at: String): Seeded? {
        if (!hasKey) return null
        val kind = at.substringBefore('/')
        val o = tmdb("/$at", "language" to "en-US", "append_to_response" to "recommendations")
        val more = runCatching { tmdb("/$at/recommendations", "language" to "en-US", "page" to 2).all("results") }.getOrDefault(emptyList())
        fun named(ids: List<Int>) = ids.mapNotNull { tmdbGenre[it] }.distinct()
        val recs = (o.o("recommendations")?.all("results").orEmpty() + more).mapNotNull { r ->
            val t = tmdbTitle(r, kind)?.takeIf { it.poster != null } ?: return@mapNotNull null
            Cand(t, named((r["genre_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }), r.s("original_language"), r["adult"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "true", r.i("vote_count") ?: 0)
        }.distinctBy { it.title.key }
        return Seeded(platform.now(), named(o.all("genres").mapNotNull { it.i("id") }), o.s("original_language"), recs)
    }
    /** The same for one of AniList's anime, by its id: its genres and country, and what AniList's people recommend after it. */
    suspend fun tasteOfAnime(id: String): Seeded? {
        val n = id.toIntOrNull() ?: return null
        val m = anilist("{Media(id:$n,type:ANIME){genres countryOfOrigin recommendations(sort:RATING_DESC,perPage:25){nodes{rating mediaRecommendation{$fields genres countryOfOrigin isAdult popularity}}}}}").o("Media") ?: return null
        fun names(o: JsonObject) = (o["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val recs = m.o("recommendations")?.all("nodes").orEmpty().filter { (it.i("rating") ?: 0) > 0 }.mapNotNull { it.o("mediaRecommendation") }.mapNotNull { r ->
            val t = animeTitle(r)?.takeIf { it.poster != null } ?: return@mapNotNull null
            Cand(t, names(r), r.s("countryOfOrigin"), r["isAdult"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "true" || HENTAI in names(r), r.i("popularity") ?: 0)
        }.distinctBy { it.title.key }
        return Seeded(platform.now(), names(m), m.s("countryOfOrigin"), recs)
    }
    /** TMDB's film or show ("movie/27205") with this IMDb id; null where it has none or there is no key. */
    suspend fun tmdbOfImdb(imdb: String): String? {
        if (!hasKey || !imdb.startsWith("tt")) return null
        val o = tmdb("/find/$imdb", "external_source" to "imdb_id")
        return o.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" } ?: o.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
    }
    fun about(t: Title): Found2? = more[t.key]
    /** The YouTube trailer TMDB has for its film or show [id]: a trailer before a teaser, before anything else. */
    suspend fun youTubeOf(id: String, film: Boolean): String? {
        if (!hasKey || id.toIntOrNull() == null) return null
        val key = tmdb("/${if (film) "movie" else "tv"}/$id/videos").all("results").filter { it.s("site") == "YouTube" }
            .sortedBy { if (it.s("type") == "Trailer") 0 else if (it.s("type") == "Teaser") 1 else 2 }.firstOrNull()?.s("key") ?: return null
        return "https://www.youtube.com/watch?v=$key"
    }
    /**
     * TMDB's film or show [ref] ("movie/27205") as heard in [code]'s language ("hi"), for a trailer dubbed into it (issue 37): the language it
     * was made in, and its YouTube trailer (a trailer before a teaser) and clip in [code], where TMDB has them. Null where there is no key.
     */
    suspend fun dubbedOf(ref: String, code: String): Dubbed? {
        val kind = ref.substringBefore('/'); val id = ref.substringAfter('/')
        if (!hasKey || id.toIntOrNull() == null || kind != "movie" && kind != "tv") return null
        val o = tmdb("/$kind/$id", "language" to "en-US", "append_to_response" to "videos", "include_video_language" to "$code,null")
        val all = o.o("videos")?.all("results").orEmpty().filter { it.s("site") == "YouTube" && it.s("iso_639_1") == code && it.s("key") != null }
        fun url(v: JsonObject?) = v?.s("key")?.let { "https://www.youtube.com/watch?v=$it" }
        return Dubbed(o.s("original_language"), url(all.filter { it.s("type") == "Trailer" || it.s("type") == "Teaser" }.minByOrNull { if (it.s("type") == "Trailer") 0 else 1 }),
            url(all.firstOrNull { it.s("type") == "Clip" }), o.s("title") ?: o.s("name"))
    }
    /** The YouTube trailer AniList has for an anime, by its AniList or MyAnimeList id. */
    suspend fun animeTrailer(anilist: String?, mal: String?): String? {
        val by = anilist?.toIntOrNull()?.let { "id:$it" } ?: mal?.toIntOrNull()?.let { "idMal:$it" } ?: return null
        val id = anilist("{Media($by,type:ANIME){trailer{id site}}}").o("Media")?.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id") ?: return null
        return "https://www.youtube.com/watch?v=$id"
    }
    suspend fun details(t: Title): Details = when (t.source) { TMDB -> ofTmdb(t); BAKA -> ofBaka(t); else -> ofAnime(t) }
    /** A manga's or a novel's AniList hasn't, as MangaBaka has it. */
    private suspend fun ofBaka(t: Title): Details {
        val o = askBaka(platform, "/v1/series/${t.url.toInt()}")?.o("data") ?: throw EngineError(tr("It isn't there any more"))
        val (d, found) = bakaDetails(o, t); more[t.key] = found; return d
    }
    private val bakaNamed: BakaNamed = { t, names -> if (t.key !in more) more[t.key] = Found2(names, null, null, null) }
    private suspend fun ofTmdb(t: Title): Details {
        val kind = t.url.substringBefore('/')
        val o = tmdb("/" + t.url, "language" to "en-US", "append_to_response" to "credits,videos,external_ids,alternative_titles,translations,recommendations,images," + if (kind == "movie") "release_dates,keywords" else "content_ratings", "include_image_language" to LOGO_LANGUAGES)
        made[t.url] = ((o["origin_country"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } + o.all("production_countries").mapNotNull { it.s("iso_3166_1") }).toSet(); if (made.size > 60) made.remove(made.keys.first())
        if (kind == "movie") noteSeries(t.url, o.o("external_ids")?.s("imdb_id"), o)
        val people = o.o("credits")?.all("cast").orEmpty().take(24).mapNotNull { p -> p.s("name")?.let { Person(it, p.s("profile_path")?.let { x -> ART + "w185" + x }, p.s("character"), p.i("id")?.toString()) } }.distinctBy { it.name }
        val own = o.s("title") ?: o.s("name") ?: t.name
        // Its first name, and those it goes by where the sources are from.
        val others = o.o("alternative_titles").let { a -> a?.all("titles").orEmpty() + a?.all("results").orEmpty() }.filter { it.s("iso_3166_1") in setOf("US", "GB", "CN", "TW", "HK", "KR", "JP", "IN", "TH", "SG") }.mapNotNull { it.s("title") }
        val told = o.o("translations")?.all("translations").orEmpty().filter { it.s("iso_639_1") in setOf("zh", "ko", "ja", "en", "hi") }.mapNotNull { it.o("data")?.let { d -> d.s("title") ?: d.s("name") } }
        val video = o.o("videos")?.all("results").orEmpty().filter { it.s("site") == "YouTube" }.sortedBy { if (it.s("type") == "Trailer") 0 else if (it.s("type") == "Teaser") 1 else 2 }.firstOrNull()?.s("key")
        val n = o.i("number_of_seasons"); val e = o.i("number_of_episodes")
        more[t.key] = Found2((listOf(own) + listOfNotNull(o.s("original_title") ?: o.s("original_name")) + told + others).distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, if (kind == "tv" && n != null) listOfNotNull(if (n == 1) tr("1 season") else tr("{1} seasons", n), e?.let { counted(it, "episode") }).joinToString("  ·  ") else null, o.s("tagline"))
        return Details(
            (tmdbTitle(o, kind) ?: t).copy(poster = o.s("poster_path")?.let { ART + "w342" + it } ?: t.poster), o.s("overview"), o.s("backdrop_path")?.let { ART + (if (platform.lowMemory) "w780" else "w1280") + it },
            o.all("genres").mapNotNull { it.s("name") }, o.i("runtime")?.takeIf { it > 0 } ?: (o["episode_run_time"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull }, null, emptyList(),
            o.o("recommendations")?.all("results").orEmpty().mapNotNull { tmdbTitle(it, kind) }.filter { it.poster != null }, people, o.s("status"), false, listOfNotNull(o.o("external_ids")?.s("imdb_id")?.let { "imdb" to it }, "tmdb" to t.url.substringAfter('/')).toMap(),
            tmdbRating(o), tmdbLogo(o),
        )
    }
    /**
     * What else [p] was in, as TMDB has it, best known first: one of the cast of a title with [ids] (its "tmdb" and "imdb",
     * where its source says), a show's where [show]. Read as a list a page long.
     */
    fun worksOf(p: Person, show: Boolean, ids: Map<String, String>): Pager = worksOf(idOf(p, show, ids))
    private fun idOf(p: Person, show: Boolean, ids: Map<String, String>) = scope.async(start = CoroutineStart.LAZY) { p.id ?: personOf(p.actor, show, ids) }
    private fun worksOf(who: Deferred<String?>): Pager = Pager(scope, null) { n -> if (n > 1) Page(emptyList(), false) else {
        val id = who.await() ?: throw EngineError(tr("Nothing found"))
        val o = tmdb("/person/$id/combined_credits", "language" to "en-US")
        // As themselves (talk shows, the news, awards) isn't their work; where they acted in nothing, what they made;
        // where they made nothing either (one in a documentary about them), where they were seen as themselves, and all of it last.
        fun talk(c: JsonObject) = (c["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull in setOf(10763, 10767) }
        fun self(c: JsonObject) = c.s("character").orEmpty().let { Regex("(?i)\\b(self|himself|herself|themselves)\\b").containsMatchIn(it) }
        val all = o.all("cast").filterNot { talk(it) || self(it) }.ifEmpty { o.all("crew").filterNot { talk(it) } }.ifEmpty { o.all("cast").filterNot { talk(it) } }.ifEmpty { o.all("cast") }
        Page(all.sortedByDescending { it.i("vote_count") ?: 0 }.mapNotNull { tmdbTitle(it, null) }.filter { it.poster != null }.distinctBy { it.url }, false)
    } }
    /** Who [id] is, as TMDB has it: their story in the app's language where TMDB has it told so, else in English. */
    private suspend fun aboutOf(id: String): About {
        val o = tmdb("/person/$id", "language" to "en-US", "append_to_response" to "translations,combined_credits")
        val (lang, place) = when (val c = Lang.code) { "zh" -> "zh" to "CN"; "zh-Hant" -> "zh" to "TW"; "pt" -> "pt" to "BR"; "fil" -> "tl" to null; else -> c to null }
        val told = if (lang == "en") null else o.o("translations")?.all("translations").orEmpty().filter { it.s("iso_639_1") == lang }
            .sortedBy { if (place == null || it.s("iso_3166_1") == place) 0 else 1 }.firstNotNullOfOrNull { it.o("data")?.s("biography")?.takeIf { b -> b.isNotBlank() } }
        return About(o.s("profile_path")?.let { ART + "h632" + it }, o.s("known_for_department"), o.s("birthday")?.takeIf { it.isNotBlank() }, o.s("deathday")?.takeIf { it.isNotBlank() }, o.s("place_of_birth")?.takeIf { it.isNotBlank() },
            (told ?: o.s("biography"))?.trim()?.takeIf { it.isNotEmpty() },
            "https://www.themoviedb.org/person/$id", o.s("imdb_id")?.takeIf { it.startsWith("nm") }?.let { "https://www.imdb.com/name/$it/" },
            backdropOf(o.o("combined_credits")))
    }
    /** The wide picture of the best known of what they acted in (else made, else were seen in); a talk show's isn't theirs. */
    private fun backdropOf(c: JsonObject?): String? {
        if (c == null) return null
        fun talk(x: JsonObject) = (x["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull in setOf(10763, 10767) }
        fun self(x: JsonObject) = x.s("character").orEmpty().let { Regex("(?i)\\b(self|himself|herself|themselves)\\b").containsMatchIn(it) }
        fun best(l: List<JsonObject>) = l.filter { it.s("backdrop_path") != null && !talk(it) }.maxByOrNull { it.i("vote_count") ?: 0 }
        // Theirs: near the top of a film's cast, or in a good part of a show; not a voice in one episode of something famous.
        fun lead(x: JsonObject) = (x.i("order")?.let { it <= 4 } ?: false) || (x.i("episode_count") ?: 0) >= 4
        val acted = c.all("cast").filterNot { self(it) }
        val pick = best(acted.filter { lead(it) }) ?: best(acted) ?: best(c.all("crew")) ?: best(c.all("cast")) ?: return null
        return ART + (if (platform.lowMemory) "w780" else "w1280") + pick.s("backdrop_path")
    }
    /** What else one of [of]'s cast was in and who they are, on a page of their own; null where TMDB can't be asked, or the cast are characters or writers. */
    fun castOpens(of: Title, ids: Map<String, String>, nav: Nav): ((Person) -> Unit)? =
        if (!hasKey || of.read || of.source == ANILIST) null else ({ p ->
            val who = idOf(p, !of.isFilm, ids)
            nav.push(Screen.PersonOf(p, worksOf(who)) { who.await()?.let { aboutOf(it) } })
        })
    /** TMDB's id of [name]: as one of the title's own cast there, else the best known of that very name (one who acts before others). */
    private suspend fun personOf(name: String, show: Boolean, ids: Map<String, String>): String? {
        if (!hasKey) return null
        val plain = plainName(name)
        val at = ids["tmdb"]?.toIntOrNull()?.let { (if (show) "tv/" else "movie/") + it } ?: ids["imdb"]?.takeIf { it.startsWith("tt") }?.let { imdb ->
            runCatching { tmdb("/find/$imdb", "external_source" to "imdb_id") }.getOrNull()?.let { f ->
                val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
                if (show) shows ?: films else films ?: shows
            }
        }
        if (at != null) runCatching { tmdb("/$at/" + if (at.startsWith("tv")) "aggregate_credits" else "credits") }.getOrNull()?.let { c ->
            // Among the title's own few, a middle name more or less is the same person (the source's "Naomi Todd", TMDB's "Naomi Joy Todd").
            val people = c.all("cast") + c.all("crew")
            (people.firstOrNull { plainName(it.s("name")) == plain || plainName(it.s("original_name")) == plain }
                ?: ends(name)?.let { e -> people.firstOrNull { ends(it.s("name")) == e || ends(it.s("original_name")) == e } })?.i("id")?.let { return it.toString() }
        }
        return named(name)?.i("id")?.toString()
    }
    /** The best known on TMDB of that very name (one who acts before others); null where none has it. */
    private suspend fun named(name: String): JsonObject? {
        val plain = plainName(name)
        if (plain.isEmpty()) return null
        val hits = tmdb("/search/person", "query" to name, "include_adult" to false, "language" to "en-US").all("results")
        // Only that very name: someone else's films are worse than none.
        val order = compareBy<JsonObject> { if (it.s("known_for_department") == "Acting") 0 else 1 }.thenByDescending { it.d("popularity") ?: 0.0 }
        hits.filter { plainName(it.s("name")) == plain || plainName(it.s("original_name")) == plain }.sortedWith(order).firstOrNull()?.let { return it }
        // Else one TMDB found by another of their names (秦天宇 is "Qin Tianyu" there, 王泽轩 "王澤軒"): only where that very name is among them.
        return hits.sortedWith(order).take(3).firstOrNull { h ->
            h.i("id")?.let { id -> runCatching { (tmdb("/person/$id")["also_known_as"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull() }.orEmpty().any { plainName(it) == plain }
        }
    }
    private val namedFaces = HashMap<String, Person?>()
    /**
     * [cast] with the pictures TMDB has of each by name alone, for a title TMDB doesn't know (a Chinese short drama): the one
     * its page opens, as [personOf] finds them. The first 16 without one, a few at a time; as it was without a key.
     */
    suspend fun facesByName(cast: List<Person>): List<Person> {
        if (!hasKey) return cast
        val want = cast.filter { it.picture == null }.map { it.actor }.distinct().take(16)
        val gate = Semaphore(4)
        coroutineScope {
            want.filter { it !in namedFaces }.map { n ->
                async { gate.withPermit { n to runCatching { named(n)?.let { o -> o.s("profile_path")?.let { x -> Person(n, ART + "w185" + x, null, o.i("id")?.toString()) } } }.getOrNull() } }
            }.awaitAll().forEach { (n, p) -> namedFaces[n] = p }
        }
        if (namedFaces.size > 400) namedFaces.keys.take(200).toList().forEach { namedFaces.remove(it) }
        return withFaces(cast, want.mapNotNull { namedFaces[it] })
    }
    /** [cast] with the pictures of those of the same name in [theirs], and their role and id where [cast] doesn't say. */
    fun withFaces(cast: List<Person>, theirs: List<Person>): List<Person> {
        val by = theirs.filter { it.picture != null }.associateBy { plainName(it.name) }
        return cast.map { p -> if (p.picture != null) p else by[plainName(p.actor)]?.let { o -> p.copy(picture = o.picture, role = p.role ?: o.role?.ifEmpty { null }, id = p.id ?: o.id) } ?: p }
    }
    /** A name to compare: its letters and digits alone, small and without their accents (the source's "Máiréad" is TMDB's "Mairéad"). */
    /** A name's first and last words, plain: none where it has only one. */
    private fun ends(n: String?): Pair<String, String>? = n.orEmpty().split(Regex("[\\s.\\-]+")).map { plainName(it) }.filter { it.isNotEmpty() }.takeIf { it.size >= 2 }?.let { it.first() to it.last() }
    private fun plainName(n: String?) = n.orEmpty().lowercase().filter { it.isLetterOrDigit() }.map { c -> unaccented[c] ?: c.toString() }.joinToString("")

    private val rated = HashMap<String, Pair<String?, String?>>()
    /**
     * A title's age rating and logo on TMDB, for what its source doesn't say: by its TMDB id (a film's or a show's as [film] says),
     * else its IMDb id. Nulls without a key or where TMDB doesn't know it.
     */
    private val imdbIds = HashMap<String, String?>()
    /** The IMDb id of TMDB's film or show [tmdbId], for a source that names a title by TMDB's id alone. Null without a key or where TMDB has none. */
    suspend fun imdbOf(tmdbId: String, film: Boolean): String? {
        if (!hasKey) return null
        val key = "$tmdbId|$film"
        if (key in imdbIds) return imdbIds[key]
        return tmdb("/${if (film) "movie" else "tv"}/$tmdbId/external_ids").s("imdb_id")?.takeIf { it.startsWith("tt") }.also { imdbIds[key] = it }
    }
    suspend fun ratingOf(imdb: String?, tmdbId: String?, film: Boolean): Pair<String?, String?> {
        if (!hasKey || imdb == null && tmdbId == null) return null to null
        val key = "$imdb|$tmdbId|$film"
        rated[key]?.let { return it }
        val at = tmdbId?.let { (if (film) "movie/" else "tv/") + it } ?: tmdb("/find/$imdb", "external_source" to "imdb_id").let { f ->
            val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
            if (film) films ?: shows else shows ?: films
        }
        val out = if (at == null) null to null else tmdb("/$at", "append_to_response" to "images," + if (at.startsWith("movie")) "release_dates,keywords" else "content_ratings", "include_image_language" to LOGO_LANGUAGES).let { o ->
            if (at.startsWith("movie")) noteSeries(at, imdb, o)
            o.d("vote_average")?.takeIf { it > 0 }?.let { scored[key] = it to (o.i("vote_count") ?: 0) }
            tmdbRating(o) to tmdbLogo(o)
        }
        return out.also { rated[key] = it }
    }
    private val scored = HashMap<String, Pair<Double, Int>>()

    /** The series of TMDB's films ([seriesIn]), by "movie/<id>" and "imdb/<tt…>", as their details or age rating were read. */
    private val inSeries = HashMap<String, List<FilmSeries>>()
    private fun noteSeries(at: String, imdb: String?, o: JsonObject) { val l = seriesIn(o, ART); inSeries[at] = l; imdb?.takeIf { it.startsWith("tt") }?.let { inSeries["imdb/$it"] = l } }
    /**
     * The series TMDB's film [tmdbId] (else IMDb's [imdb]) is in: its collection, then the universes it is in. Read with its details,
     * or its age rating ([ratingOf]), once. Empty without a key, or where it is in none.
     */
    suspend fun seriesOfFilm(tmdbId: String?, imdb: String?): List<FilmSeries> {
        if (!hasKey || tmdbId == null && imdb == null) return emptyList()
        fun known() = tmdbId?.let { inSeries["movie/$it"] } ?: imdb?.let { inSeries["imdb/$it"] }
        known()?.let { return it }
        ratingOf(imdb, tmdbId, true)
        return known().orEmpty()
    }
    private val seriesKept = HashMap<String, SeriesFilms>()
    /** What Search last looked for among them ([rememberSeries]). */
    var seriesLast: SeriesSought? = null
    /**
     * [s]'s films in the order they came out: a collection's own, or a universe's (the films of its collections, and those of its
     * keywords an hour long at least, documentaries not: shorts and the making of aren't its films). Kept while the app runs.
     */
    suspend fun seriesFilms(s: FilmSeries): SeriesFilms {
        seriesKept[s.id]?.let { return it }
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        val (series, parts) = if (s.universe) coroutineScope {
            val u = universes.firstOrNull { it.series.id == s.id } ?: throw EngineError(tr("It isn't there any more"))
            val byWords = u.keywords.takeIf { it.isNotEmpty() }?.let { kws -> async {
                val q = arrayOf<Pair<String, Any?>>("with_keywords" to kws.joinToString("|"), "with_runtime.gte" to 60, "without_genres" to 99, "sort_by" to "primary_release_date.asc", "language" to "en-US")
                val first = tmdb("/discover/movie", *q, "page" to 1)
                first.all("results") + (2..minOf(first.i("total_pages") ?: 1, 8)).map { n -> async { tmdb("/discover/movie", *q, "page" to n).all("results") } }.awaitAll().flatten()
            } }
            val cols = u.collections.map { c -> async { tmdb("/collection/$c", "language" to "en-US") } }.awaitAll()
            val all = byWords?.await().orEmpty() + cols.flatMap { it.all("parts") }
            val art = cols.firstNotNullOfOrNull { it.s("backdrop_path") } ?: all.filter { it.s("backdrop_path") != null }.maxByOrNull { it.i("vote_count") ?: 0 }?.s("backdrop_path")
            val poster = cols.firstNotNullOfOrNull { it.s("poster_path") } ?: all.filter { it.s("poster_path") != null }.maxByOrNull { it.i("vote_count") ?: 0 }?.s("poster_path")
            s.copy(poster = poster?.let { ART + "w342" + it }, backdrop = art?.let { ART + "w1280" + it }) to all
        } else {
            val o = tmdb("/" + s.id, "language" to "en-US")
            s.copy(name = o.s("name") ?: s.name, poster = o.s("poster_path")?.let { ART + "w342" + it } ?: s.poster, backdrop = o.s("backdrop_path")?.let { ART + "w1280" + it } ?: s.backdrop) to o.all("parts")
        }
        val films = parts.distinctBy { it.i("id") }.filter { it.s("poster_path") != null && (it["adult"] as? JsonPrimitive)?.booleanOrNull != true }
            .sortedBy { it.s("release_date") ?: "9999" }.mapNotNull { tmdbTitle(it, "movie") }
        return SeriesFilms(series, films).also { seriesKept[s.id] = it }
    }
    /** The series [query] names: the universes first ([universesNamed]), then TMDB's collections by those words ([collectionsNamed]). None without a key. */
    suspend fun seriesNamed(query: String): List<FilmSeries> {
        if (!hasKey || query.isBlank()) return emptyList()
        val found = try {
            tmdb("/search/collection", "query" to query.trim(), "language" to "en-US").all("results").mapNotNull { o ->
                FilmSeries("collection/${o.i("id") ?: return@mapNotNull null}", o.s("name") ?: return@mapNotNull null, o.s("poster_path")?.let { ART + "w342" + it }, o.s("backdrop_path")?.let { ART + "w1280" + it })
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
        return universesNamed(query).map { it.series } + collectionsNamed(query, found)
    }
    /** A title's score on TMDB (of 10) and how many gave one, read with its age rating ([ratingOf]). Null without a key or where TMDB doesn't know it. */
    suspend fun scoreOf(imdb: String?, tmdbId: String?, film: Boolean): Pair<Double, Int>? { ratingOf(imdb, tmdbId, film); return scored["$imdb|$tmdbId|$film"] }
    private val faces = HashMap<String, List<Person>>()
    /**
     * [cast] with TMDB's pictures, for a source that names them alone (Cinemeta): each one TMDB has in the title's cast by
     * that name gets its picture, and its role and TMDB id where the source didn't say. The title by its TMDB id, else its
     * IMDb id; [cast] as it was without a key, or where TMDB doesn't know it.
     */
    suspend fun facesOf(cast: List<Person>, imdb: String?, tmdbId: String?, film: Boolean): List<Person> {
        if (!hasKey || cast.all { it.picture != null }) return cast
        if (imdb == null && tmdbId == null) return facesByName(cast)
        val key = "$imdb|$tmdbId|$film"
        val theirs = faces[key] ?: run {
            val at = tmdbId?.let { (if (film) "movie/" else "tv/") + it } ?: tmdb("/find/$imdb", "external_source" to "imdb_id").let { f ->
                val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
                if (film) films ?: shows else shows ?: films
            }
            // A show's cast of every season, each with the role they played most.
            val c = if (at == null) emptyList() else tmdb("/$at/" + if (at.startsWith("tv")) "aggregate_credits" else "credits", "language" to "en-US").all("cast")
            c.mapNotNull { p -> p.s("name")?.let { Person(it, p.s("profile_path")?.let { x -> ART + "w185" + x }, p.s("character") ?: p.all("roles").firstOrNull()?.s("character"), p.i("id")?.toString()) } }
                .also { faces[key] = it; if (faces.size > 40) faces.remove(faces.keys.first()) }
        }
        // Those the title's cast there lacks (a source's cast of more), by name.
        return withFaces(cast, theirs).let { if (it.any { p -> p.picture == null }) facesByName(it) else it }
    }
    /**
     * The show a title of one season is ("Samurai Jack Season 3", 2002): by the name without its season, the same name on
     * TMDB, and only where TMDB's season [season] began in [year] (a year either way). Null where it isn't that sure.
     */
    suspend fun showOfSeason(name: String, season: Int, year: Int): String? {
        val hit = lookUp(name, null, true) ?: return null
        val began = tmdb("/tv/${hit.tmdb}").all("seasons").firstOrNull { it.i("season_number") == season }?.s("air_date")?.take(4)?.toIntOrNull() ?: return null
        return hit.tmdb.takeIf { kotlin.math.abs(began - year) <= 1 }
    }
    /** The show TMDB knows by an IMDb id; null where it knows none. */
    /** Where TMDB says show [id] is from (KR, CN…), its first first. */
    suspend fun showCountries(id: String): List<String> = (tmdb("/tv/$id")["origin_country"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    suspend fun showOfImdb(imdb: String): String? = if (!hasKey) null else tmdb("/find/$imdb", "external_source" to "imdb_id").all("tv_results").firstOrNull()?.i("id")?.toString()

    private val looked = HashMap<String, Map<Pair<Int, Int>, EpisodeLook>>()
    private val seasonArt = HashMap<String, Map<Int, String>>()
    /** [show]'s seasons' posters by number, as found with its episodes ([episodesOf]); none where they weren't asked for. */
    fun seasonPosters(show: String): Map<Int, String> = seasonArt[show].orEmpty()
    /**
     * A show's episodes on TMDB in [seasons], by season and number: their pictures, and their own names where they have one
     * ("Episode 3" isn't). Twenty seasons are asked for at a time, as TMDB allows.
     */
    suspend fun episodesOf(show: String, seasons: List<Int>): Map<Pair<Int, Int>, EpisodeLook> {
        if (!hasKey || seasons.isEmpty()) return emptyMap()
        val k = show + "/" + seasons.sorted().joinToString(",")
        looked[k]?.let { return it }
        val out = HashMap<Pair<Int, Int>, EpisodeLook>()
        for (part in seasons.distinct().sorted().chunked(20)) {
            val o = tmdb("/tv/$show", "language" to "en-US", "append_to_response" to part.joinToString(",") { "season/$it" })
            // Each season's poster, in the same answer: the title page's seasons as posters (Roni, after Nuvio).
            seasonArt[show] = o.all("seasons").mapNotNull { s -> s.i("season_number")?.let { n -> s.s("poster_path")?.let { n to ART + "w342" + it } } }.toMap()
            // Of an animated show, its names too: what AniList is asked for the seasons TMDB has none of its own for ([seasonCovers]).
            if (o.all("genres").any { it.i("id") == 16 }) animated[show] = listOfNotNull(o.s("name"), o.s("original_name")).filter { it.isNotBlank() }.distinct()
            for (n in part) for (e in o.o("season/$n")?.all("episodes").orEmpty()) {
                val number = e.i("episode_number") ?: continue
                val name = e.s("name")?.takeUnless { Regex("(?i)^(episode|ep\\.?)\\s*\\d+$").matches(it) }
                out[n to number] = EpisodeLook(name, e.s("still_path")?.let { ART + (if (platform.lowMemory) "w185" else "w300") + it }, e.s("overview"), e.d("vote_average")?.takeIf { it > 0 }, e.i("vote_count") ?: 0, e.s("air_date")?.let(::dayIn))
            }
        }
        return out.also { looked[k] = it }
    }

    /** The names of the animated shows among those asked for ([episodesOf]), in English and its own language. */
    private val animated = HashMap<String, List<String>>()
    private val covers = HashMap<String, List<Pair<Long, String>>>()
    /**
     * An anime's seasons' covers on AniList, where each is a title of its own, for seasons TMDB has as part of another (The
     * Apothecary Diaries: one season of 72): by when each [began] (days since 1970), the cover of the one of [show]'s name
     * that began that day, a day either way. None for a season where none did. Throws where it couldn't ask.
     */
    suspend fun seasonCovers(show: String, began: Map<Int, Long>): Map<Int, String> {
        val names = animated[show] ?: return emptyMap()
        if (began.isEmpty() || names.isEmpty()) return emptyMap()
        val all = covers.getOrPut(show) {
            fun plain(n: String) = n.lowercase().filter { it.isLetterOrDigit() }
            val said = names.map(::plain).filter { it.isNotEmpty() }
            val o = anilist("{" + names.withIndex().joinToString(" ") { (i, n) -> "n$i:Page(perPage:25){media(search:${JsonPrimitive(n)},type:ANIME,format_in:[TV,TV_SHORT,ONA],sort:SEARCH_MATCH){format title{romaji english native} startDate{year month day} coverImage{extraLarge large}}}" } + "}")
            names.indices.flatMap { o.o("n$it")?.all("media").orEmpty() }.mapNotNull { m ->
                val called = m.o("title").let { t -> listOfNotNull(t?.s("english"), t?.s("romaji"), t?.s("native")) }.map(::plain)
                if (called.none { c -> said.any { it in c } }) return@mapNotNull null
                val d = m.o("startDate")
                val day = dayOf(d?.i("year") ?: return@mapNotNull null, d.i("month") ?: return@mapNotNull null, d.i("day") ?: return@mapNotNull null)
                val cover = m.o("coverImage")?.let { it.s("extraLarge") ?: it.s("large") } ?: return@mapNotNull null
                Triple(m.s("format") != "TV", day, cover)
            // On television before online: a short spin-off may begin the day after (Maomao no Hitorigoto).
            }.sortedBy { it.first }.map { it.second to it.third }
        }
        return began.mapNotNull { (s, day) -> all.filter { kotlin.math.abs(it.first - day) <= 1 }.minByOrNull { kotlin.math.abs(it.first - day) }?.let { s to it.second } }.toMap()
    }

    private val animeLooked = HashMap<String, Map<Int, EpisodeLook>>()
    /**
     * An anime's episodes on TMDB, counted as a source counts them: from 1 at its first, as MyAnimeList and AniList have a
     * season (or a part of one) a title. TMDB often runs parts and seasons on under one season of its own, so the show is
     * found by name (with and without "Season 2" and the like) and the place by its first episode: the one aired the day the
     * anime began (a day either way), on from there into the seasons after it. None where no episode aired then: a wrong
     * picture is worse than none. Also by the names a source gives it ([alsoNamed]: Kitsu may have only its Japanese one).
     * When it began and its names are Kitsu's where it has the anime ([known]), else AniList's
     * (which allows few asks a minute). For what Kitsu has no pictures of, which is most of what is new. Throws where it
     * couldn't ask, so that it is asked again.
     */
    suspend fun animeEpisodes(mal: String?, anilist: String?, known: AnimeAbout? = null, alsoNamed: List<String> = emptyList()): Map<Int, EpisodeLook> {
        if (!hasKey) return emptyMap()
        val by = anilist?.toIntOrNull()?.let { "id:$it" } ?: mal?.toIntOrNull()?.let { "idMal:$it" } ?: return emptyMap()
        animeLooked[by]?.let { return it }
        val about = known ?: anilist("{Media($by,type:ANIME){title{english romaji} startDate{year month day} format}}").o("Media")?.let { m ->
            val d = m.o("startDate"); val y = d?.i("year"); val mo = d?.i("month"); val da = d?.i("day")
            if (y == null || mo == null || da == null) null
            else AnimeAbout(y, mo, da, listOfNotNull(m.o("title")?.s("english"), m.o("title")?.s("romaji")), m.s("format") == "MOVIE")
        }
        if (about == null || about.film) return emptyMap<Int, EpisodeLook>().also { animeLooked[by] = it }
        val start = dayOf(about.year, about.month, about.day)
        val names = (about.names + alsoNamed + (about.names + alsoNamed).map(::seasonless)).filter { it.isNotBlank() }.distinct()
        val shows = LinkedHashSet<Int>()
        for (n in names) {
            for (o in tmdb("/search/tv", "query" to n, "language" to "en-US").all("results").take(3))
                if ((o["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull == 16 }) o.i("id")?.let { shows += it }
            if (shows.size >= 4) break
        }
        var out = emptyMap<Int, EpisodeLook>()
        for (show in shows.take(4)) { out = fromStart(show, start); if (out.isNotEmpty()) break }
        return out.also { animeLooked[by] = it }
    }
    /** A name without the season or part it says ("Hotel Inhumans 2nd Season", "Blue Box Season 2", "… Part 2"): TMDB has the show by it. */
    private fun seasonless(n: String) = n.replace(Regex("(?i)[\\s:\\-–]*(\\b(season|part|cour)\\s*\\d+|\\b\\d+(st|nd|rd|th)\\s+(season|part|cour)|\\bfinal season)\\b.*$"), "").trim()
    /** [show]'s episodes from the one aired on [start] (a day either way), numbered on from 1; empty where none was. */
    private suspend fun fromStart(show: Int, start: Long): Map<Int, EpisodeLook> {
        val seasons = tmdb("/tv/$show").all("seasons").mapNotNull { s -> s.i("season_number")?.takeIf { it > 0 } }.sorted()
        if (seasons.isEmpty()) return emptyMap()
        val all = ArrayList<Triple<Long?, Int?, EpisodeLook>>()
        for (part in seasons.chunked(20)) {
            val o = tmdb("/tv/$show", "language" to "en-US", "append_to_response" to part.joinToString(",") { "season/$it" })
            for (n in part) for (e in o.o("season/$n")?.all("episodes").orEmpty().sortedBy { it.i("episode_number") ?: 0 }) {
                val aired = e.s("air_date")?.let(::dayIn)
                val name = e.s("name")?.takeUnless { Regex("(?i)^(episode|ep\\.?)\\s*\\d+$").matches(it) }
                all += Triple(aired, e.i("episode_number"), EpisodeLook(name, e.s("still_path")?.let { ART + (if (platform.lowMemory) "w185" else "w300") + it }, e.s("overview"), e.d("vote_average")?.takeIf { it > 0 }, e.i("vote_count") ?: 0, aired))
            }
        }
        // The day it began, a day either way; else a season's first episode within a week of it (one put out online first,
        // aired on television days later): a week can't take one season's first for another's.
        fun off(aired: Long?) = aired?.let { kotlin.math.abs(it - start) }
        val first = all.indexOfFirst { (aired) -> (off(aired) ?: 99) <= 1 }.takeIf { it >= 0 }
            ?: all.withIndex().filter { (_, e) -> e.second == 1 && (off(e.first) ?: 99) <= 7 }.minByOrNull { off(it.value.first)!! }?.index ?: return emptyMap()
        return all.drop(first).withIndex().associate { (i, e) -> i + 1 to e.third }
    }
    /** [dayOf] a date as TMDB writes it ("2025-01-10"). */
    private fun dayIn(date: String): Long? = date.split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 }?.let { (y, m, d) -> dayOf(y, m, d) }
    /** Days since 1970 of a date: enough to tell one day from the next. */
    private fun dayOf(y: Int, m: Int, d: Int): Long {
        val a = (14 - m) / 12; val yy = y + 4800 - a; val mm = m + 12 * a - 3
        return (d + (153 * mm + 2) / 5 + 365L * yy + yy / 4 - yy / 100 + yy / 400 - 32045) - 2440588
    }

    /** An anime's or a manga's, as AniList has it. */
    private suspend fun ofAnime(t: Title): Details {
        val manga = t.read
        val o = anilist("{Media(id:${t.url.toInt()},type:${if (manga) "MANGA" else "ANIME"}){$fields description(asHtml:false) genres duration episodes chapters volumes status synonyms idMal trailer{id site} " +
            "season startDate{year month day} endDate{year month day} source countryOfOrigin popularity favourites nextAiringEpisode{episode airingAt} studios{edges{isMain node{name isAnimationStudio}}} " +
            "staff(sort:RELEVANCE,perPage:25){edges{role node{name{full}}}} rankings{rank type allTime year season} tags{name rank isMediaSpoiler} relations{edges{relationType node{$fields}}} " +
            "characters(sort:ROLE,perPage:20){edges{role voiceActors(language:JAPANESE,sort:RELEVANCE){name{full}} node{name{full} image{medium}}}} recommendations(sort:RATING_DESC,perPage:15){nodes{mediaRecommendation{$fields}}}}}").o("Media") ?: throw EngineError(tr("It isn't there any more"))
        val names = animeNames(o) + (o["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val video = o.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id")
        val count = if (manga) o.i("chapters")?.let { counted(it, "chapter") } else o.i("episodes")?.takeIf { o.s("format") != "MOVIE" }?.let { counted(it, "episode") }
        more[t.key] = Found2(names.distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, count, null)
        return Details(
            animeTitle(o) ?: t, unmarked(o.s("description")), o.s("bannerImage"), (o["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, o.i("duration"), null, emptyList(),
            o.o("recommendations")?.all("nodes").orEmpty().mapNotNull { it.o("mediaRecommendation") }.mapNotNull { animeTitle(it) },
            o.o("characters")?.all("edges").orEmpty().mapNotNull { e -> val n = e.o("node"); val voice = e.all("voiceActors").firstOrNull()?.o("name")?.s("full")
                n?.o("name")?.s("full")?.let { Person(it, n.o("image")?.s("medium"), voice ?: e.s("role")?.lowercase()?.replaceFirstChar { c -> c.uppercase() }, voice = voice) } }.distinctBy { it.name },
            when (o.s("status")) { "FINISHED" -> "Completed"; "RELEASING" -> "Ongoing"; "NOT_YET_RELEASED" -> "Not out yet"; "CANCELLED" -> "Canceled"; else -> null }, false, listOfNotNull("anilist" to t.url, o.i("idMal")?.let { "mal" to "$it" }).toMap(),
            facts = aniFacts(o, manga, names.firstOrNull()),
            family = o.o("relations")?.all("edges").orEmpty().sortedBy { aniRelations.keys.indexOf(it.s("relationType")).let { i -> if (i < 0) 99 else i } }
                .mapNotNull { e -> val r = aniRelations[e.s("relationType")] ?: return@mapNotNull null; e.o("node")?.let(::animeTitle)?.let { tr(r) to it } }.distinctBy { it.second.key },
        )
    }
}

/**
 * Whether [s] is asked for [t] by Explore: a manga in the manga extensions, a novel in the novels', live TV never. An anime
 * (AniList's) in those of anime and in those of films and shows too, as many of these have anime and say only "Movie, TvSeries"
 * (Eclipsia's AniList); a film or show from TMDB not in those of anime alone.
 */
fun seeks(t: Title, s: Source): Boolean {
    val k = kindsOf(s); val novel = t.type == NovelParts.KIND; val manga = t.read && !novel; val anime = !t.read && t.source == ANILIST
    return if (novel) s.novel || s.hostNovel || "Novels" in k else if (manga) ("Manga" in k || s.manga != null && !s.anime) && !s.hostNovel
    else !(s.manga != null && !s.anime) && !s.novel && "Manga" !in k && "Novels" !in k && (k.isEmpty() || k.any { it != "Live" && (anime || it != "Anime") })
}

/** Which sources have a title: asked a few at a time, and taken up again where it was left. */
class Seeker(private val store: Store, val title: Title, /** Already asked elsewhere, by id. */ skip: Set<String> = emptySet()) {
    var found by mutableStateOf<List<Pair<Source, Title>>>(emptyList()); private set
    var left by mutableIntStateOf(-1); private set
    private val asked = HashSet<String>(skip)
    val done get() = left == 0
    /** [most]: no more of them than so many, the likeliest; [few] at once. */
    suspend fun run(names: List<String>, year: Int?, most: Int = Int.MAX_VALUE, few: Int? = null) = coroutineScope {
        val film = title.isFilm; val anime = !title.read && title.source == ANILIST
        val at = store.order()
        // An anime: those of anime asked first, the rest after them.
        val all = store.sources.filter { (it.hasMainPage || it.addon == null) && seeks(title, it) }.sortedWith(compareBy({ if (anime && "Anime" !in kindsOf(it)) 1 else 0 }, { at[it.id] ?: 999 }))
        left = all.count { it.id !in asked }
        val foreignOnes = names.filter { foreign(it) }; val plain = names.filter { !foreign(it) }
        val room = Semaphore(few ?: if (store.platform.lowMemory) 2 else 5)
        for (s in all.filter { it.id !in asked }.let { if (most < it.size) it.take(most) else it }) launch {
            room.withPermit {
                val ways = (if (s.lang?.startsWith("zh") == true || s.lang?.startsWith("ja") == true || s.lang?.startsWith("ko") == true) foreignOnes.take(2) + plain.take(1) else plain.take(2) + foreignOnes.take(1))
                val hit = try { withTimeout(20_000) { var h: Title? = null; for (n in ways) { h = store.search(s, n)?.items?.firstOrNull { same(names, year, film, it) }; if (h != null) break }; h } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                // Not once stopped (the page's look ran it again): an extension that answers all the same was found twice, by both.
                currentCoroutineContext().ensureActive()
                asked += s.id; left--
                if (hit != null) found = (found.filter { it.first.id != s.id } + (s to hit)).sortedBy { at[it.first.id] ?: 999 }
            }
        }
    }
}

/** An episode as TMDB shows it: its picture, its own name (none where it is only numbered), what happens in it. */
@androidx.compose.runtime.Immutable
class EpisodeLook(val name: String?, val picture: String?, val plot: String?, /** TMDB's score of it out of 10, and how many gave one. */ val vote: Double? = null, val votes: Int = 0,
    /** The day it came out, in days since 1970, where TMDB or Kitsu said. */ val aired: Long? = null)

/** A day as AniList writes it ({year month day}), in the app's words; its year alone where that is all it has. */
private fun aniDay(d: JsonObject?): String? {
    val y = d?.i("year") ?: return null; val m = d.i("month"); val day = d.i("day")
    return if (m != null && day != null && m in 1..12) tr("{1} {2}, {3}", monthName(m), day, y) else "$y"
}

/** What AniList knows of an anime or a manga beyond its story, as its page lists it: each named, and said as it is shown. [shown], the name it goes by here. */
internal fun aniFacts(o: JsonObject, manga: Boolean, shown: String?): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    fun add(name: String, value: String?) { if (!value.isNullOrBlank()) out += name to value }
    val format = o.s("format")
    add(tr("Format"), if (format == "NOVEL") tr("Light novel") else (animeFormats[format] ?: mangaFormats[format])?.let { tr(it) })
    if (manga) add(tr("Volumes"), o.i("volumes")?.toString())
    val from = aniDay(o.o("startDate")); val to = aniDay(o.o("endDate"))
    add(if (manga) tr("Published") else tr("Aired"), when {
        from == null -> null
        to == null -> if (o.s("status") == "RELEASING") tr("Since {1}", from) else from
        to == from -> from
        else -> tr("{1} to {2}", from, to)
    })
    if (!manga) add(tr("Premiered"), aniSeasonYears[o.s("season")]?.let { w -> o.i("seasonYear")?.let { tr(w, it) } })
    o.o("nextAiringEpisode")?.let { n -> val at = (n["airingAt"] as? JsonPrimitive)?.longOrNull; val ep = n.i("episode")
        if (at != null && ep != null) today(at * 1000).let { (y, m, d) -> add(tr("Next episode"), tr("Episode {1} on {2}", ep, tr("{1} {2}, {3}", monthName(m), d, y))) } }
    val studios = o.o("studios")?.all("edges").orEmpty()
    add(tr("Studios"), studios.filter { (it["isMain"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { it.o("node")?.s("name") }.distinct().joinToString(", "))
    add(tr("Producers"), studios.filter { (it["isMain"] as? JsonPrimitive)?.booleanOrNull != true }.mapNotNull { it.o("node")?.s("name") }.distinct().take(4).joinToString(", "))
    add(tr("Based on"), aniSources[o.s("source")]?.let { tr(it) })
    // Its makers by role, where AniList names the role plainly ("Story & Art", "Original Creator"), not one of many ("Key Animation (ep 3)").
    val staff = o.o("staff")?.all("edges").orEmpty().mapNotNull { e -> val r = e.s("role")?.substringBefore(" (")?.trim(); val n = e.o("node")?.o("name")?.s("full"); if (r != null && n != null) r to n else null }
    for (word in aniStaffRoles.filter { (role) -> manga == (role !in listOf("Director", "Original Creator", "Original Story")) }.values.distinct())
        add(tr(word), staff.filter { aniStaffRoles[it.first] == word }.map { it.second }.distinct().take(3).joinToString(", "))
    add(tr("Country of origin"), aniCountries[o.s("countryOfOrigin")]?.let { tr(it) })
    add(tr("Popularity"), o.i("popularity")?.takeIf { it > 0 }?.let { groupedNumber(it) })
    add(tr("Favourited by"), o.i("favourites")?.takeIf { it > 0 }?.let { groupedNumber(it) })
    add(tr("Ranked"), o.all("rankings").filter { r -> r.s("season") == null && ((r["allTime"] as? JsonPrimitive)?.booleanOrNull == true || r.i("year") != null) }
        .sortedWith(compareBy({ it.i("rank") ?: 9999 }, { if ((it["allTime"] as? JsonPrimitive)?.booleanOrNull == true) 0 else 1 })).take(2).mapNotNull { r ->
            val n = r.i("rank") ?: return@mapNotNull null; val rated = r.s("type") == "RATED"
            if ((r["allTime"] as? JsonPrimitive)?.booleanOrNull == true) (if (rated) tr("#{1} highest rated of all time", n) else tr("#{1} most popular of all time", n))
            else (if (rated) tr("#{1} highest rated of {2}", n, r.i("year")!!) else tr("#{1} most popular of {2}", n, r.i("year")!!))
        }.joinToString("\n"))
    val topics = animeTopics.entries.associate { (word, tag) -> tag to word }
    add(tr("Themes"), o.all("tags").filter { (it["isMediaSpoiler"] as? JsonPrimitive)?.booleanOrNull != true && (it.i("rank") ?: 0) >= 50 }.mapNotNull { topics[it.s("name")] }.distinct().take(5).joinToString(", ") { tr(it) })
    val names = o.o("title")
    names?.s("romaji")?.takeIf { it != shown }?.let { add(tr("Romaji"), it) }
    names?.s("native")?.takeIf { it != shown }?.let { add(tr("Native title"), it) }
    add(tr("Also known as"), (o["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it != shown }.take(4).joinToString("\n"))
    return out
}

/** The language TMDB is asked in for a name in other letters than Latin ones ([Explore.backdropFor]): null for a Latin name. */
internal fun nameLanguage(name: String): String? {
    fun has(r: IntRange) = name.any { it.code in r }
    return when {
        has(0x3040..0x30FF) -> "ja-JP"
        has(0x4E00..0x9FFF) || has(0x3400..0x4DBF) -> "zh-CN"
        has(0xAC00..0xD7AF) || has(0x1100..0x11FF) -> "ko-KR"
        has(0x0E00..0x0E7F) -> "th-TH"
        has(0x1000..0x109F) -> "my-MM"
        has(0x0600..0x06FF) -> "ar-SA"
        has(0x0400..0x04FF) -> "ru-RU"
        has(0x0900..0x097F) -> "hi-IN"
        has(0x0B80..0x0BFF) -> "ta-IN"
        else -> null
    }
}

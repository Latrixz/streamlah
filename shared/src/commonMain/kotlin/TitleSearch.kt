package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A title as one source has it; [source] null for Explore's own (TMDB's or AniList's). */
@Immutable data class TitleAt(val source: Source?, val title: Title, /** The one season it is, where the source lists each as a title of its own. */ val season: Int? = null)

/** A title found, once, with everywhere it is ([at], as they answered): what its poster shows is [title]. [names] are all it is known by, plain. */
@Immutable class OneTitle(val title: Title, val at: List<TitleAt>, val names: Set<String>, val media: Media?) {
    val key get() = title.key
    val sources get() = at.mapNotNull { it.source }.distinctBy { it.id }
}

/** What one source (or Explore) answered, at its place among the answers. */
class SearchAnswer(val source: Source?, val pager: Pager, /** What of it came then: a later page is an answer of its own, after what shows. */ val items: List<Title> = pager.items)

/** The titles found, each once: those of what was looked for ([titles]), and what sources sent besides ([besides]: many send their popular ones to any words). [aside]: how many the category or the filters left out ([sifted]). */
@Immutable class JoinedTitles(val titles: List<OneTitle> = emptyList(), val besides: List<OneTitle> = emptyList(), val aside: Int = 0)

private val yearAtEnd = Regex("\\s*[(\\[（](?:19|20)\\d\\d[)\\]）]\\s*$")
private val dubAtEnd = Regex("(?i)[\\s(\\[]*(?:sub(?:bed)?|dub(?:bed)?)[)\\]]*$")
private val spoken = Regex("\\s*[(（\\[【](?:国语|粤语|英语|日语|韩语|普通话|原声|中字|国粤|双语|dub|sub|hindi|english|tamil|telugu)[^)）\\]】]*[)）\\]】]\\s*$", RegexOption.IGNORE_CASE)
private val released = Regex("(?i)\\b(480p|576p|720p|1080p|2160p|4k|web-?dl|web-?rip|blu-?ray|br-?rip|hd-?rip|dvd-?rip|hdtc|hdcam|dual[ -]audio|multi[ -]audio|x26[45]|hevc|e-?subs?)\\b")
private val yearIn = Regex("(?<=[\\s(\\[._])(?:19|20)\\d\\d(?=[)\\]\\s._]|$)")
/** What sites of other languages put after a name: subtitled, dubbed, watch, in their own words. */
private val spokenThere = Regex("(?<=[\\s(\\[])(مترجمة?|مدبلجة?|اون لاين|أون لاين|izle|türkçe dublaj|türkçe altyazılı|altyazılı|sub(?:title)? indo(?:nesia)?|dublado|legendado|vietsub|thuyết minh|lồng tiếng|ซับไทย|พากย์ไทย|смотреть онлайн|자막|더빙|字幕版?|吹替版?|castellano|latino|vostfr|vf)(?=[\\s)\\]]|$)", RegexOption.IGNORE_CASE)
/** And before it: "film", "series", "watch". */
private val saidBefore = Regex("^\\s*(?:(?:download|nonton|مشاهدة|فيلم|مسلسل|انمي|أنمي|ดูหนัง|фильм|сериал|phim)\\s+)+(?=\\S)", RegexOption.IGNORE_CASE)
/** A name, and the year in it, as sites of files write them: "Dune (2021) Dual Audio 720p BluRay" is Dune, 2021. */
internal fun releaseName(name: String): Pair<String, Int?> {
    val before = saidBefore.find(name)?.value.orEmpty()
    // "Phim" alone, or a film truly called so, keeps its name.
    if (before.isNotEmpty()) return releaseName(name.substring(before.length))
    val mark = listOfNotNull(released.find(name), spokenThere.find(name)).minByOrNull { it.range.first }; val y = yearIn.findAll(name).firstOrNull { it.range.first > 1 }
    val bracketed = y != null && name[y.range.first - 1] in "(["
    val end = listOfNotNull(y?.range?.first?.takeIf { bracketed || mark != null && mark.range.first > it }, mark?.range?.first).minOrNull() ?: return name to null
    val cut = name.substring(0, end).trim().trimEnd('(', '[', '{', '-', '|', '.', ' ')
    return if (cut.length < 2) name to null else cut to y?.value?.toInt()?.takeIf { bracketed || mark != null }
}
/** A letter as names are told the same by, whoever writes it: without its accent, Arabic's kinds of alef as one, ё as е, wide letters as narrow. */
private fun even(c: Char): String = if (c.code < 0x80) c.toString() else when (c) {
    'أ', 'إ', 'آ', 'ٱ' -> "ا"; 'ى', 'ی' -> "ي"; 'ة' -> "ه"; 'ک' -> "ك"; 'ё' -> "е"
    in '\uFF01'..'\uFF5E' -> (c.code - 0xFEE0).toChar().lowercase(); else -> unaccented[c] ?: c.toString()
}
/** The signs that are vowels in India's, Thai, Burmese and Khmer letters: "दिल" and "दाल" are two words by them alone. Accents and Arabic's marks, which many leave out, aren't. */
private fun vowelSign(c: Char) = c.code in 0x900..0xEFF && c != '\u093C' && (c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK) ||
    (c.code in 0x1000..0x109F || c.code in 0x1780..0x17FF) && !c.isLetterOrDigit() && (c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK)
private fun evenTitle(x: String): String {
    val l = x.lowercase().trimStart(); val from = if (l.startsWith("the") && l.length > 3 && l[3].isWhitespace()) 4 else 0
    return buildString(l.length) { for (i in from until l.length) { val c = l[i]; if (c == '&') append("and") else if (c.isLetterOrDigit() || vowelSign(c)) append(even(c)) } }
}
/** A name as names are told the same: no year or (Dub) after it, only its letters and numbers ([even]), Chinese in simplified characters. */
internal fun joinName(name: String): String { val n = simplified(name).replace(spoken, ""); return evenTitle(n.replace(yearAtEnd, "").replace(dubAtEnd, "")).ifEmpty { evenTitle(n) } }
private val han = Regex("[\u4e00-\u9fff]")
/** The same looser, of a Chinese name: without its little words, nor a number a site puts into it ("哈利波特4火焰杯" is "哈利波特与火焰杯"); null where that leaves too little. */
private fun looseName(plain: String): String? = if (han.find(plain) == null) null else plain.replace(Regex("(?<=[\u4e00-\u9fff])\\d(?=[\u4e00-\u9fff])"), "").replace(Regex("[与和跟之的]"), "").takeIf { it.length >= 5 }
/** A name that can be only one title's, whatever year or kind a source gives it: three words of it or more, or as much of what is written without spaces (Chinese, Japanese, Korean; Thai and Burmese, whose words are longer). */
private fun sureName(plain: String, name: String) = if (!foreign(name)) tellingWords(name).size >= 3 else if (plain.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' || it in '\uac00'..'\ud7a3' }) plain.length >= 6 else if (plain.any { it in '\u0e00'..'\u0eff' || it in '\u1000'..'\u109f' }) plain.length >= 14 else tellingWords(name).size >= 3
private const val SEASON_WORDS = "season|saison|temporada|staffel|stagione|sezon|sezonul|musim|mùa|сезон|시즌|シーズン|ซีซั่น|ซีซัน|ซีซั่นที่|ฤดูกาลที่|सीज़न|सीज़न|सीजन|சீசன்|பருவம்|الموسم"
private const val HAN_NUMBERS = "一二三四五六七八九十"
private val ordinals = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
private val counting = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
private val arabicOrdinals = listOf("الأول", "الثاني", "الثالث", "الرابع", "الخامس", "السادس", "السابع", "الثامن", "التاسع", "العاشر")
/** What may still be said after a season: that it is all there, or in what language. */
private const val AFTER_SEASON = "[)\\]】]?(?:\\s*[-–:|(\\[]*\\s*(?:complete|completed|full|all episodes|hindi|english|tamil|telugu|korean|dubbed|dub|subbed|sub|dual audio|multi audio)\\b.*)?\\s*$"
/** Several seasons in one ("Season 1-5"): the whole show. */
private val seasonsIn = Regex("[\\s:\\-–(\\[]+(?:seasons?\\s*\\d{1,2}\\s*[-–&,]\\s*(?:s|season\\s*)?\\d{1,2}|s\\d{1,2}\\s*[-–&]\\s*s?\\d{1,2})$AFTER_SEASON", RegexOption.IGNORE_CASE)
private val seasonIn = listOf(
    Regex("[\\s:\\-–·(\\[]+(?:$SEASON_WORDS)\\s*0*(\\d{1,2})$AFTER_SEASON", RegexOption.IGNORE_CASE), Regex("[\\s:\\-–·(\\[]+0*(\\d{1,2})(?:st|nd|rd|th|ª|º|\\.|er|e|ème|-й)?\\s*(?:$SEASON_WORDS)$AFTER_SEASON", RegexOption.IGNORE_CASE),
    Regex("[\\s:\\-–·(\\[]+s0*(\\d{1,2})$AFTER_SEASON", RegexOption.IGNORE_CASE), Regex("[\\s:\\-–·(\\[]+(${ordinals.joinToString("|")})\\s+season$AFTER_SEASON", RegexOption.IGNORE_CASE),
    Regex("[\\s:\\-–·(\\[]+season\\s+(${counting.joinToString("|")})$AFTER_SEASON", RegexOption.IGNORE_CASE),
    Regex("[\\s:\\-–·(\\[]+الموسم\\s+(${arabicOrdinals.joinToString("|")})\\s*[)\\]]?\\s*$"), Regex("[\\s:\\-–·(（\\[]*(?:第\\s*([$HAN_NUMBERS\\d]{1,3})\\s*[季期]|年番\\s*([$HAN_NUMBERS\\d]))\\s*[)）\\]】]?\\s*$"),
)
/** Vietnamese says "part" of a show's seasons and of films: a season only of what is told to be a show. */
private val partThere = Regex("[\\s:\\-–(\\[]+phần\\s*0*(\\d{1,2})\\s*[)\\]]?\\s*$", RegexOption.IGNORE_CASE)
/** "The Mentalist: The Complete First Season" is of The Mentalist. */
private val completeAtEnd = Regex("[\\s:\\-–(\\[]+(?:the\\s+)?complete$", RegexOption.IGNORE_CASE)
/** The show and which season of it a source calls a title of its own ("Soul Land 2: The Peerless Tang Clan (Season 3)", "斗罗大陆 第二季"); 0 for several in one, null where [name] says none. [show]: it is told to be one. */
internal fun seasonOf(name: String, show: Boolean = false): Pair<String, Int>? {
    fun base(m: MatchResult) = name.substring(0, m.range.first).trim().replace(completeAtEnd, "").takeIf { b -> b.any { it.isLetterOrDigit() } }
    seasonsIn.find(name)?.let { m -> return base(m)?.let { it to 0 } }
    for (x in if (show) seasonIn + partThere else seasonIn) { val m = x.find(name) ?: continue
        val said = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: continue
        val n = said.toIntOrNull() ?: (ordinals.indexOf(said.lowercase()) + 1).takeIf { it > 0 } ?: (counting.indexOf(said.lowercase()) + 1).takeIf { it > 0 } ?: (arabicOrdinals.indexOf(said) + 1).takeIf { it > 0 }
            ?: said.fold(0) { a, c -> if (c == '十') (if (a == 0) 1 else a) * 10 else a + HAN_NUMBERS.indexOf(c) + 1 }
        return base(m)?.let { it to n } }
    return null
}
/** The names in what a source calls a title: some write it in two languages ("Shixiong - Big Brother", "哈利波特 Harry Potter"). Halves only where they are in different letters: "Avatar - Behind the scenes" isn't Avatar. */
internal fun namesIn(name: String): List<String> {
    val whole = joinName(name); val halves = name.split(" - ", " – ", " / ", " | ", limit = 2)
    return if (halves.size == 2 && foreign(halves[0]) != foreign(halves[1])) (listOf(whole) + halves.map(::joinName)).filter { it.isNotEmpty() }.distinct() else listOf(whole).filter { it.isNotEmpty() }
}

private val little = setOf("the", "a", "an", "of", "and", "in", "on", "to", "for", "de", "la", "le", "el", "les", "los", "der", "die", "das", "part", "season")
/** The words of [q] that tell a title: the little ones only where there are no others. */
internal fun tellingWords(q: String): List<String> = q.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).map { w -> if (w.all { it.code < 0x80 }) w else buildString { for (c in w) if (c.isLetterOrDigit() || vowelSign(c)) append(even(c)) } }.filter { it.isNotEmpty() }.let { all -> all.filter { it !in little && (it.length > 1 || foreign(it)) }.ifEmpty { all } }

/** Whether a film or a show is told by its type: CloudStream says "Anime" of everything unless told otherwise. */
private fun filmOf(t: Title): Boolean? = when (t.type) { "Movie", "AnimeMovie" -> true; "TvSeries", "OVA", "AsianDrama", "Cartoon" -> false; else -> null }
/** What can be one title: never a manga and the show made of it, nor a channel, nor a book read aloud (its reader and author aren't told). */
private fun formOf(t: Title, s: Source?, books: Boolean): String? = if (t.type == "Live" || books) null else if (t.type == NovelParts.KIND || s?.novel == true) "novel" else if (t.read) "manga" else "video"

private val allDay = Regex("^[^\\p{L}\\p{N}]*24\\s*/\\s*7\\s+(?=\\S)")
/** A channel among films and shows, whatever kind its source calls it: a live one, or a show's episodes one after another all day ("📺 24/7 The Mentalist"); HBO's "24/7 …" of a year, or looked for by that, is a show. */
internal fun channelOf(t: Title, query: String) = t.type == "Live" || t.year == null && "24/7" !in query && allDay.containsMatchIn(t.name)

/** Whether [name] begins with The, which names are told the same without ([joinName]). */
private fun hasThe(name: String) = name.trimStart().let { it.length > 4 && it.startsWith("the", true) && it[3].isWhitespace() }

/**
 * [arrivals]' titles, each once. Two are one where their names are ([called]: the others Explore knows a title by), they are of a
 * form (a film, a show; a manga never its anime), and their years, where both tell one, are at most one apart. One that tells no
 * year goes to a title of its name only where there is just one: "The Thing" without a year is neither of the two for sure.
 * Names that differ by The alone are one ("Mentalist" at a sloppy source), but not where each is another title's: with The Mentalist of 2008 and a
 * Mentalist of 2023, one that tells no year is the one written as it is.
 * Where Explore has both of about one year (Hail Mary and The Hail Mary, 2026), each is only what is written as it is.
 * One that tells no year goes to a film or show far better known than all others of its name ([popular], TMDB's measure): its page reads what each
 * source has, and passes over one that turns out to be another.
 * A season that is a title of its own at its source goes into its show, where there is one, else with the show's other seasons into one; not where a season is [query].
 * In the order they came, so what is shown stays where it is as more come after it.
 */
fun joinTitles(
    arrivals: List<SearchAnswer>, query: String, english: String?, called: (Title) -> List<String> = { emptyList() },
    keeps: (Title, Source?) -> Boolean = { _, _ -> true }, mediaOf: ((Title, Source?) -> Media)? = null, books: (Source) -> Boolean = { false },
    popular: (Title) -> Double? = { null },
): JoinedTitles {
    class Entry(var title: Title, val form: String?, val media: Media?) { val at = ArrayList<TitleAt>(); val names = LinkedHashSet<String>(); var year = title.year; var film = filmOf(title); var wanted = false; var named = false; /** One of several of its name, not told which: all such are in this one. */ var unsure = false; /** The show these are seasons of, while the show itself hasn't come. */ var show: String? = null; /** Written with The, without it, or both ways. */ val the = HashSet<Boolean>(2) }
    val entries = ArrayList<Entry>(); val by = HashMap<String, MutableList<Entry>>(); val had = HashSet<String>(); var aside = 0 // Every title of a source left out.
    val asked = listOfNotNull(query, english).map(::tellingWords).filter { it.isNotEmpty() }; val plains = listOfNotNull(query, english).map(::joinName).filter { it.isNotEmpty() }
    // Its words are in the name, each as a word of it (an ending of two letters more is the same word: a channel "harrypottertobi" isn't Harry Potter); of other letters, anywhere in it.
    fun said(name: String): Boolean { val plain = joinName(name); val has = tellingWords(name)
        return asked.any { ws -> ws.withIndex().all { (i, w) -> if (foreign(w)) joinName(w) in plain else has.any { it == w || it.startsWith(w) && it.length <= w.length + (if (i == ws.lastIndex) 2 else 1) } } } ||
            plains.any { p -> p == plain || foreign(p) && p in plain || p.length >= 8 && asked.any { it.size == 1 } && plain.startsWith(p) || foreign(p) && p.length > 1 && plain.length > 1 && plain in p } }
    val oneSeason = seasonOf(query) != null || english?.let { seasonOf(it) } != null
    /** [title] as its name is read: without what a site writes about it ([bare]), its year, the season it is, and its plain name (its show's). */
    class Read(val source: Source?, val title: Title, val written: String, val year: Int?, val film: Boolean?, val form: String?, val part: Pair<String, Int>?) {
        // "2nd Season" and "Season 2" are one; all seasons in one are the show.
        val bare = if (part?.second == 0) part.first else written; val the = hasThe(bare); val plain = joinName(part?.first ?: bare)
        /** A season's own year isn't its show's. */ val since = year.takeIf { part == null || part.second == 0 }
    }
    val read = ArrayList<Read>()
    for (a in arrivals) for (t in a.items) {
        if (!had.add((a.source?.id ?: "") + "|" + t.key)) continue
        if (!keeps(t, a.source)) { aside++; continue }
        val (written, dated) = releaseName(t.name); val film = filmOf(t); val form = formOf(t, a.source, a.source?.let(books) == true)
        read += Read(a.source, t, written, t.year ?: dated, film, form, if (form == "video" && film != true) seasonOf(written, film == false) else null)
    }
    // The years titles are of by each way a name is written, and whether films: only where one with The and one without are both there.
    val years = HashMap<String, HashMap<Boolean, MutableList<Pair<Int, Boolean?>>>>()
    for (x in read) if (x.form == "video" && x.since != null) years.getOrPut(x.plain) { HashMap(2) }.getOrPut(x.the) { ArrayList(2) } += x.since to x.film
    years.values.removeAll { it.size < 2 }
    // The years Explore has titles of a name in: a year only a source gives is often wrong ("The Mentalist", 2011), and makes no second title for those that tell none.
    val sure = HashMap<String, MutableList<Pair<Int, Boolean?>>>()
    for (x in read) if (x.source == null && x.form == "video" && x.since != null) sure.getOrPut(x.plain) { ArrayList(2) } += x.since to x.film
    // Explore's by each way a name is written, where it has both: "Hail Mary" and "The Hail Mary", both of 2026.
    val bothWays = HashMap<String, HashMap<Boolean, MutableList<Pair<Int, Boolean?>>>>()
    for (x in read) if (x.source == null && x.form == "video" && x.since != null) bothWays.getOrPut(x.plain) { HashMap(2) }.getOrPut(x.the) { ArrayList(2) } += x.since to x.film
    bothWays.values.removeAll { it.size < 2 }
    /** Whether [e] is another title than one written [the], of [year] where it is told, where only one of the two tells a year: one Explore doesn't have, or they differ by The and by it their years are apart. */
    fun other(e: Entry, plain: String, the: Boolean, year: Int?, film: Boolean?): Boolean {
        val its = e.year.takeIf { e.show == null }
        fun List<Pair<Int, Boolean?>>?.fit() = orEmpty().filter { (_, f) -> f == null || (film == null || f == film) && (e.film == null || f == e.film) }.map { it.first }
        val told = year ?: its; val has = sure[plain].fit()
        if (told != null && (year == null || its == null) && (year != null || e.at.none { it.source == null }) && has.isNotEmpty() && has.none { kotlin.math.abs(it - told) <= 1 }) return true
        if (the in e.the) return false
        if (told != null) bothWays[plain]?.let { w -> if (listOf(true, false).all { k -> w[k].fit().any { kotlin.math.abs(it - told) <= 1 } }) return true }
        val known = years[plain] ?: return false
        fun of(w: Boolean) = known[w].fit()
        val ours = if (year != null) listOf(year) else of(the); val theirs = if (its != null) listOf(its) else e.the.flatMap(::of)
        return (year == null || its == null) && ours.isNotEmpty() && theirs.isNotEmpty() && ours.none { y -> theirs.any { kotlin.math.abs(it - y) <= 1 } }
    }
    /** The one of [l] far better known than each of the others, or null: not Dune of 1984 or of 2021. */
    fun known(l: List<Entry>): Entry? {
        val by = l.map { e -> e to (e.at.firstOrNull { it.source == null }?.let { popular(it.title) } ?: 0.0) }.sortedByDescending { it.second }
        return by.firstOrNull()?.takeIf { (_, p) -> p >= 5 && by.drop(1).all { p >= it.second * 5 } }?.first
    }
    for (a in read) {
        val t = a.title; val written = a.written; val year = a.year; val others = called(t); val film = a.film; val form = a.form; val part = a.part; val bare = a.bare; val the = a.the
        val season = part?.second?.takeIf { it > 0 && a.source != null && !oneSeason }
        val names = (namesIn(bare) + listOfNotNull(part?.takeIf { it.second > 0 }?.let { joinName(it.first) + "season" + it.second }) + others.map(::joinName)).filter { it.isNotEmpty() }.distinct()
        val loose = names.mapNotNull(::looseName).filter { it !in names }
        val named = if (form == null) emptyList() else (names + loose).flatMap { by[it].orEmpty() }.distinct().filter { e -> e.form == form && !(a.source == null && e.at.any { it.source == null }) && !other(e, a.plain, the, a.since, film) }
.let { l -> if (l.size < 2 || year != null && l.any { it.year == year }) l else {
            // The new show "Harry Potter" is "哈利波特与魔法石" in China too, as its first film is: told no year, that is the one whose own name says more.
            val said = joinName(bare); fun own(e: Entry) = e.at.firstOrNull { it.source == null }?.let { joinName(it.title.name) }
            l.filter { e -> val x = own(e); x == null || l.none { f -> val y = own(f); y != null && y.length > x.length && y.startsWith(x) && f.names.none { it.length > said.length && it.startsWith(said) } } }
        } }
        val same = named.filter { e -> (film == null || e.film == null || e.film == film) && (year == null || e.year == null || kotlin.math.abs(year - e.year!!) <= 1 || e.show != null && season == null && film != true && year < e.year!!) && !(e.unsure && year != null) }
        // Of two that fit (a remake a year later), the one of its very year; not told which, it stays by itself. A year or kind a source has wrong
        // doesn't make another title of a name that can be only one's, nor a kind alone in the same year, unless that source lists both.
        val hit = same.singleOrNull() ?: same.filter { year != null && it.year == year }.singleOrNull() ?: (if (year == null && a.source != null) known(same) else null) ?: same.firstOrNull { it.unsure } ?: same.firstOrNull { it.show != null && year == null && a.source != null } ?: named.singleOrNull()?.takeIf { e -> same.isEmpty() && a.source != null && (year == null || e.at.none { it.source?.id == a.source.id }) && (year != null && e.year == year || (listOf(bare) + others).any { sureName(joinName(it), it) }) }
        if (hit == null && season != null) {
            // Begun before this season; of more than one, the latest that was. Told no year, where there is one; else with those that are of one of them, not told which.
            val of = (namesIn(part!!.first) + listOfNotNull(looseName(joinName(part.first)))).flatMap { by[it].orEmpty() }.distinct().filter { e -> e.form == form && e.film != true && (e.show != null || year == null || e.year == null || e.year!! <= year + 1) && !other(e, a.plain, the, null, film) }
            val show = of.singleOrNull() ?: if (year != null) of.filter { it.year != null }.maxByOrNull { it.year!! } else of.firstOrNull { it.unsure } ?: of.firstOrNull { it.show != null }
            if (show != null) { show.at += TitleAt(a.source, t, season); if (show.show != null && year != null && (show.year == null || year < show.year!!)) show.year = year; if (said(written)) { show.named = true; show.wanted = true }; continue }
        }
        // The show itself, after its seasons: it is what is shown, in their place, and its year is its own, not a season's.
        if (hit?.show != null && season == null) { hit.show = null; hit.title = t; hit.year = year; if (year == null && same.size > 1) hit.unsure = true }
        val e = hit ?: Entry(if (year != t.year) t.copy(year = year) else t, form, mediaOf?.invoke(t, a.source)).also { entries += it; it.unsure = year == null && a.source != null && same.size > 1; if (season != null) it.show = part!!.first }
        e.at += TitleAt(a.source, t, season); e.the += the; if (e.year == null && (season == null || e.show != null)) e.year = year; if (e.film == null) e.film = film
        for (n in names + loose + (if (e.show != null && season != null) namesIn(part!!.first) else emptyList())) if (e.names.add(n) && form != null) by.getOrPut(n) { ArrayList(2) }.let { l -> if (e !in l) l += e }
        // Explore answers these words with nothing else, but for films of a person so named; a source is taken at its word where the name has them. Twitch's are people and what they say of an evening, taken only where they are called just so; a television channel is a title as any ("US: ESPN 2 HD").
        if (!e.named && (a.source?.name?.contains("Twitch", true) != true || joinName(bare) == joinName(query)) && (said(bare) || a.source == null && others.any(::said))) e.named = true
        if (a.source == null || e.named) e.wanted = true
    }
    // Where titles are so named, those of people so named that no source has are left out ("Dune": a drag queen's shows).
    if (entries.any { e -> e.named && e.at.any { it.source == null } }) for (e in entries) if (!e.named && e.at.all { it.source == null }) e.wanted = false
    // As it was first shown: a better picture or a year that came later is taken, its place isn't.
    fun found(e: Entry): OneTitle { val x = e.at.firstOrNull { it.source == null }?.title ?: e.title.let { t -> if (e.show != null && e.at.mapNotNullTo(HashSet()) { it.season }.size > 1) t.copy(name = e.show!!) else t }
        val whole = x.copy(poster = x.poster ?: e.at.firstNotNullOfOrNull { it.title.poster }, posterHeaders = if (x.poster != null) x.posterHeaders else e.at.firstOrNull { it.title.poster != null }?.title?.posterHeaders, year = x.year ?: e.year)
        return OneTitle(whole, e.at.toList(), e.names, e.media) }
    val (told, rest) = entries.partition { it.wanted }
    return if (told.isEmpty()) JoinedTitles(rest.map(::found), emptyList(), aside) else JoinedTitles(told.map(::found), rest.map(::found), aside)
}

/**
 * What shows of a search with a category or filters: [kept], what they let through, and how many titles more there are in [whole], all of it.
 * Only what a press would show is counted: not what sources send to any words, nor another source of a title that shows. [aside]: pressed, those
 * more are shown, before the others, as they are what was asked for.
 */
fun sifted(kept: JoinedTitles, whole: JoinedTitles, aside: Boolean): JoinedTitles {
    val seen = HashSet<String>(); for (t in kept.titles) for (a in t.at) seen += (a.source?.id ?: "") + "|" + a.title.key
    val (had, more) = whole.titles.partition { t -> t.at.any { (it.source?.id ?: "") + "|" + it.title.key in seen } }
    return if (aside && more.isNotEmpty()) JoinedTitles(more + had, whole.besides, more.size) else JoinedTitles(kept.titles, kept.besides, more.size)
}

/**
 * The name English sources know [query] by, from what TMDB or AniList answered to it: [found], each title's English name and those in
 * the language it was typed in. One title so named: its name. More that begin so ("哈利波特": eight films and a show): what
 * their English names share ("Harry Potter"), for all of them to be found. Null where nothing answered.
 */
fun englishName(query: String, found: List<Pair<String, List<String>>>): String? {
    val q = joinName(query); if (q.isEmpty()) return null
    val latin = found.filter { !foreign(it.first) && it.first.isNotBlank() }
    latin.firstOrNull { (_, l) -> l.any { joinName(it) == q } }?.let { return it.first }
    val sure = latin.filter { (_, l) -> l.any { q in joinName(it) } }.take(8)
    if (sure.size < 2) return (sure.firstOrNull() ?: latin.firstOrNull())?.first
    return sharedName(sure.map { it.first })
}
/** Whether [english] is one title's of several or of a series, and may be too narrow for [query]: neither called just so, nor what more of [found] begin with ("फास्ट एंड फ्यूरियस" found F9 and The Fast and the Furious: F9 isn't what was meant). */
fun oneOfMany(query: String, english: String, found: List<Pair<String, List<String>>>): Boolean {
    val q = joinName(query); val e = joinName(english)
    return found.none { (n, l) -> joinName(n) == e && l.any { joinName(it) == q } } && found.count { joinName(it.first).startsWith(e) } < 2
}
/** A series' name as its films are looked for: "The Fast and the Furious Collection" is The Fast and the Furious. */
fun seriesName(collection: String): String? = collection.replace(Regex("(?i)\\s*[(\\[]?\\s*\\b(collection|series|saga|trilogy|anthology|franchise)\\s*[)\\]]?\\s*$"), "").trim().takeIf { it.any(Char::isLetterOrDigit) }
/** The same of words in our own letters, Spanish or German say, for which TMDB answered [found] (each title's English name and those it has besides): null where they are English already. [sure]: the service answers only to names it knows (TMDB), so what it answered is it. */
fun englishOfOurs(query: String, found: List<Pair<String, List<String>>>, sure: Boolean): String? {
    val q = joinName(query); val ws = tellingWords(query); val named = found.filter { !foreign(it.first) && it.first.isNotBlank() }
    // One among many is a film named after it, in that language.
    val top = named.take(8); val so = top.filter { (n, _) -> q in joinName(n) || tellingWords(n).let { h -> ws.all { w -> h.any { it.startsWith(w) } } } }
    if (q.length < 4 || so.isNotEmpty() && so.size * 3 > top.size) return null
    val known = (named - so.toSet()).filter { (_, l) -> l.any { q in joinName(it) } }
    return if (known.isNotEmpty()) englishName(query, known) else if (sure && named.isNotEmpty()) sharedName((top - so.toSet()).map { it.first }) else null
}
/** What most of [names] begin with ("Harry Potter"); the first where they share nothing. */
private fun sharedName(names: List<String>): String {
    if (names.size < 2) return names.first()
    val words = names.map { it.split(' ').filter { w -> w.isNotBlank() } }
    // Shared by most, not all: a documentary among the films ("Creating the World of…") doesn't undo it.
    val most = (names.size + 1) / 2; val lead = words.first(); var n = 0
    while (n < lead.size && words.count { it.size > n && (0..n).all { i -> it[i].trimEnd(':', ',').equals(lead[i].trimEnd(':', ','), true) } } > most.coerceAtMost(names.size - 1)) n++
    val shared = lead.take(n).dropLastWhile { it.lowercase().trimEnd(':', ',') in little || it.none { c -> c.isLetterOrDigit() } }.joinToString(" ").trimEnd(':', ',', '-', ' ')
    return shared.takeIf { s -> tellingWords(s).any { it !in little } } ?: names.first()
}

/** The languages written in the letters of [q], likeliest first; none for ours, which most are written in. */
fun lettersOf(q: String): List<String> {
    if (!foreign(q)) return emptyList()
    return when {
        q.any { it in '\u3040'..'\u30ff' } -> listOf("ja"); q.any { it in '\uac00'..'\ud7a3' || it in '\u1100'..'\u11ff' } -> listOf("ko")
        q.any { it in '\u0e00'..'\u0e7f' } -> listOf("th"); q.any { it in '\u1000'..'\u109f' } -> listOf("my"); q.any { it in '\u0b80'..'\u0bff' } -> listOf("ta")
        q.any { it in '\u0900'..'\u097f' } -> listOf("hi", "mr", "ne"); q.any { it in '\u0600'..'\u06ff' } -> listOf("ar", "fa", "ur")
        q.any { it in '\u0400'..'\u04ff' } -> listOf("ru", "uk", "bg", "sr"); q.any { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' } -> listOf("zh", "ja")
        else -> emptyList()
    }
}
/** What a source of [lang] is asked for, in turn until something is found: in its own letters where they are its language's, else in English first. */
fun waysFor(lang: String?, query: String, english: String?): List<String> {
    val e = english?.trim()?.takeIf { it.isNotEmpty() && joinName(it) != joinName(query) } ?: return listOf(query)
    if (!foreign(query)) return listOf(query, e)
    return if (lang?.lowercase()?.substringBefore('-') in lettersOf(query)) listOf(query, e) else listOf(e, query)
}

/** One search: what was asked, what has answered so far, and who is still to be asked. Goes on where it was left ([TitleFinder.go]). */
@Stable
class TitleRun internal constructor(val query: String, val scope: String, internal val at: Long) {
    /** The name in English, once known, where it was typed in another language. */
    var english by mutableStateOf<String?>(null); internal set
    var arrivals by mutableStateOf<List<SearchAnswer>>(emptyList()); internal set
    var total by mutableIntStateOf(0); internal set
    var answered by mutableIntStateOf(0); internal set
    var failed by mutableIntStateOf(0); internal set
    /** Left out as they failed lately: asked too where the person says so ([TitleFinder.askSkipped]). */
    var skipped by mutableStateOf<List<Source>>(emptyList()); internal set
    /** Being asked now, or about to be. */
    var busy by mutableStateOf(false); internal set
    /** The best have answered and others are left, asked as the end of what was found is come to ([TitleFinder.more]). */
    var waiting by mutableStateOf(false); internal set
    /** Who was asked and answered, by id. */
    internal val done = HashSet<String>()
    internal val best = ArrayDeque<Source>(); internal val rest = ArrayDeque<Source>()
    internal var exploreAt: Pager? = null; /** The same by its English name ([TitleFinder.exploredToo]). */ internal var exploreToo: Pager? = null
    /** Explore is asked too, so its titles are waited for a moment. */ internal var explores = false
    /** The others are asked, not the best alone. */ internal var going = false
    /** How many of the others that run in the engine may still be asked, before the end is come to again. */ internal var room = 0
    /** Finds its name in English, until it is known or was looked for. */ internal var lookup: (suspend () -> String?)? = null
    val asked: Set<String> get() = done
}

/**
 * The new Search's: the best sources at once, then the others. A dead one holds its place [slowMs] at most (it may answer until
 * [patienceMs]); the old one's ([Finder]) held it for 25 s. What answers is shown together, at most every [showMs]. A search made
 * a few minutes ago is there again as it was. Runs on [scope]'s one thread.
 */
@Stable
class TitleFinder(
    private val scope: CoroutineScope, private val now: () -> Long, /** How many at once. */ private val bestAtOnce: Int, private val restAtOnce: Int,
    private val showMs: Long, private val slowMs: Long = 6_000, private val patienceMs: Long = 25_000, private val kept: Int = 6,
    /** Whether the others are asked without the person coming to the end. */ private val goesOn: () -> Boolean = { true },
    /** An iPhone's engine is in the app: few of its sources at once ([inEngine]), only where it has room, and [ENGINE_STEP] more each time the end is come to. */
    private val engineAtOnce: Int = Int.MAX_VALUE, private val engineRoom: () -> Boolean = { true }, private val inEngine: (Source) -> Boolean = { false },
    /** [Source] answered after so long, or failed (null). */ private val timed: (Source, Long?) -> Unit = { _, _ -> },
    private val ask: suspend (Source, String) -> Pager?,
) {
    var run by mutableStateOf<TitleRun?>(null); private set
    /** Searches made lately, as they were left: the latest last. */
    private val before = LinkedHashMap<String, TitleRun>()
    private var job: Job? = null
    /** Looks again at who is to be asked, where the search is running. */
    private var kick: (() -> Unit)? = null

    fun clear() { job?.cancel(); job = null; before.clear(); run = null }
    /** Nothing is searched: the box was emptied. Those made before stay. */
    fun clearNow() { pause(); run = null }
    /** Stopped where it is: its page is left, or a title of it opened. Those being asked are asked again when it goes on. */
    fun pause() { job?.cancel(); job = null }

    /** [query] in [scopeKey] (where it looks): [best] asked first, then [rest]; [english] looked up meanwhile where it is in another language. */
    fun find(query: String, scopeKey: String, best: List<Source>, rest: List<Source>, skipped: List<Source> = emptyList(), other: String? = null, explores: Boolean = false, english: (suspend () -> String?)? = null) {
        pause(); val q = query.trim()
        if (q.isEmpty()) { run = null; return }
        val key = "$scopeKey|${q.lowercase()}"
        before.entries.removeAll { now() - it.value.at > KEEP_MS }
        val again = before.remove(key)
        val r = again?.takeIf { it.arrivals.isNotEmpty() || it.waiting || it.busy } ?: TitleRun(q, scopeKey, now()).also { n ->
            n.best += best.distinctBy { it.id }; val had = n.best.mapTo(HashSet()) { it.id }; n.rest += rest.filter { had.add(it.id) }; n.skipped = skipped.filter { had.add(it.id) }
            n.total = n.best.size + n.rest.size; n.english = other; n.explores = explores; n.lookup = english.takeIf { other == null }
        }
        before[key] = r; while (before.size > kept) before.remove(before.keys.first())
        run = r; go()
    }
    /** Goes on with the search where it was left. */
    fun go() { val r = run ?: return; if (job?.isActive != true && !r.waiting && (r.best.isNotEmpty() || r.rest.isNotEmpty())) start(r) }
    /** The person came to the end of what was found. */
    fun more() { val r = run ?: return; if (r.waiting) others(r) }
    /** Those left out are asked as well. */
    /** [source] asked again, as its site has let the person through. */
    fun askAgain(source: Source) { val r = run ?: return; r.rest += source; r.total++; others(r) }
    fun askSkipped() { val r = run ?: return; if (r.skipped.isEmpty()) return; r.rest += r.skipped; r.total += r.skipped.size; r.skipped = emptyList(); others(r) }
    private fun others(r: TitleRun) { r.waiting = false; r.going = true; r.room = ENGINE_STEP; r.busy = true; if (job?.isActive == true && kick != null) kick?.invoke() else start(r) }

    /** What Explore found for [r]: first where nothing shows yet, else after what does; with other filters, in its place. */
    fun explored(r: TitleRun, p: Pager) {
        val was = r.exploreAt; r.exploreAt = p; if (was === p) return
        r.arrivals = if (was != null) { val i = r.arrivals.indexOfFirst { it.source == null }.coerceAtLeast(0); r.exploreToo = null; r.arrivals.filter { it.source != null }.toMutableList().apply { add(i.coerceAtMost(size), SearchAnswer(null, p)) } } else if (r.arrivals.isEmpty()) listOf(SearchAnswer(null, p)) else r.arrivals + SearchAnswer(null, p)
    }

    /** What Explore has by the English name of what was typed in another language: after what it had by that (TMDB knows few names in Hindi). */
    fun exploredToo(r: TitleRun, p: Pager) {
        val was = r.exploreToo; r.exploreToo = p; if (was === p) return
        val l = r.arrivals.filter { was == null || it.pager !== was }; val i = l.indexOfLast { it.source == null } + 1
        r.arrivals = l.toMutableList().apply { add(i, SearchAnswer(null, p)) }
    }

    private var paging = false
    /** All have answered, and the end is come to again: the next pages of those that have more, a few at a time, three pages at most of each. */
    fun deeper() {
        val r = run ?: return; if (paging || r.busy || r.waiting) return
        val from = r.arrivals.distinctBy { it.pager }.filter { a -> a.pager.failed == null && (a.pager.more || a.pager.items.size > r.arrivals.taken(a.pager)) && r.arrivals.count { it.pager === a.pager } < 3 }.take(4)
        if (from.isEmpty()) return
        paging = true
        scope.launch {
            try { for (a in from) {
                val had = r.arrivals.taken(a.pager)
                if (a.pager.items.size <= had) withTimeoutOrNull(patienceMs) { a.pager.next()?.join() }
                if (a.pager.items.size > had) r.arrivals = r.arrivals + SearchAnswer(a.source, a.pager, a.pager.items.drop(had))
            } } finally { paging = false }
        }
    }
    private fun List<SearchAnswer>.taken(p: Pager) = sumOf { if (it.pager === p) it.items.size else 0 }

    private fun start(r: TitleRun) {
        r.busy = true
        job = scope.launch {
            val whole = this; var running = 0; var out = 0; var inside = 0; var insideOut = 0; var tight = 0; var looksAgain = false
            var held = emptyList<SearchAnswer>(); var heard = 0; var lost = 0; var soon = false; var hold = false
            val asking = LinkedHashMap<String, Pair<Source, Boolean>>()
            fun show() { if (hold) return; if (held.isNotEmpty()) { val ids = held.mapNotNullTo(HashSet()) { it.source?.id }; r.arrivals = r.arrivals.filter { it.source?.id !in ids || it.source == null } + held }; held = emptyList(); r.answered += heard; r.failed += lost; heard = 0; lost = 0 }
            // Typed in another language, English sources can't be asked before its English name is known: 4 s at most.
            // In our own letters (Spanish, German, English itself) nobody waits: only a source that has nothing by those words does, to be asked by the English ones.
            suspend fun learn(english: suspend () -> String?) { val e = try { withTimeoutOrNull(4_000) { english() } } catch (x: CancellationException) { throw x } catch (_: Throwable) { null }; currentCoroutineContext().ensureActive(); r.lookup = null; r.english = e }
            val learning = r.lookup?.let { l -> if (foreign(r.query)) { learn(l); null } else launch { learn(l) } }
            // TMDB is quickest and knows best what was meant: its titles are first where it answers soon.
            var step: () -> Unit = {}
            if (r.explores && r.arrivals.isEmpty()) { hold = true; launch { withTimeoutOrNull(EXPLORE_MS) { while (r.exploreAt == null) delay(40) }; hold = false; show(); step() } }
            fun one(s: Source, first: Boolean) {
                val heavy = inEngine(s); running++; out++; if (heavy) { inside++; insideOut++ }; asking[s.id] = s to first
                whole.launch {
                    var place = true; fun free() { if (place) { place = false; running--; if (heavy) inside--; step() } }
                    val slow = launch { delay(slowMs); free() }
                    val began = now(); var got: Pager? = null; var bad = false
                    try { got = withTimeout(patienceMs) { if (learning != null) ask(s, r.query) ?: run { learning.join(); waysFor(s.lang, r.query, r.english).drop(1).firstNotNullOfOrNull { ask(s, it) } } else waysFor(s.lang, r.query, r.english).firstNotNullOfOrNull { ask(s, it) } } }
                    catch (_: TimeoutCancellationException) { bad = true } catch (e: CancellationException) { throw e } catch (_: Throwable) { bad = true }
                    // Not once stopped: an extension that answers all the same is asked again when this goes on.
                    currentCoroutineContext().ensureActive(); slow.cancel()
                    asking.remove(s.id); r.done += s.id; timed(s, if (bad) null else now() - began)
                    got?.let { held = held + SearchAnswer(s, it) }; heard++; if (bad) lost++
                    // The first titles at once, though an empty answer came just before them.
                    if (r.arrivals.isEmpty() && got != null) show() else if (!soon) { soon = true; whole.launch { delay(showMs); soon = false; show(); step() } }
                    out--; if (heavy) insideOut--; free(); step()
                }
            }
            // The next of [l] that may start now: one in the engine only where that isn't full.
            fun next(l: ArrayDeque<Source>, others: Boolean): Source? {
                val i = l.indexOfFirst { s -> !inEngine(s) || inside < engineAtOnce && insideOut < engineAtOnce * 2 && (!others || r.room > 0) && engineRoom().also { ok ->
                    // Its threads go a minute after they were last used: looked at again meanwhile, a minute and a half at most.
                    if (ok) tight = 0 else if (tight >= 60) { l.filter(inEngine).let { h -> l.removeAll(h); if (l !== r.rest) r.rest.addAll(0, h) }; r.room = 0; return null }
                    else if (!looksAgain) { looksAgain = true; tight++; whole.launch { delay(1_500); looksAgain = false; step() } } } }
                if (i < 0) return null
                return l.removeAt(i).also { if (others && inEngine(it)) r.room-- }
            }
            step = {
                // However many are slow, no more than three times as many are waited for at once.
                while (running < bestAtOnce && out < bestAtOnce * 3) one(next(r.best, false) ?: break, true)
                // Where all are asked anyway, the others come in as the best make room: the slowest of those is waited for by nobody.
                if (!r.waiting && goesOn()) r.going = true
                if (r.going) while (running < restAtOnce && out < restAtOnce * 3) one(next(r.rest, true) ?: break, false)
                if (r.best.isEmpty() && r.rest.isNotEmpty() && !r.waiting && !looksAgain && running == 0 && !hold) {
                    show()
                    // None has it yet: on by itself. Else as the end is come to.
                    if (r.arrivals.none { it.source != null && it.items.isNotEmpty() }) { r.going = true; if (tight < 60) { if (r.room <= 0) r.room = ENGINE_STEP; step() } else r.waiting = true }
                    else r.waiting = true
                }
                if (out == 0 && !hold && r.best.isEmpty() && (r.rest.isEmpty() || r.waiting)) { show(); r.busy = false }
            }
            kick = step
            try { step(); while (r.busy) delay(50); coroutineContext.cancelChildren() } finally {
                hold = false; if (kick === step) kick = null
                if (asking.isNotEmpty() || heard > 0) { show(); for ((s, first) in asking.values.reversed()) (if (first) r.best else r.rest).addFirst(s) }
                r.busy = false
            }
        }
    }
    companion object { const val ENGINE_STEP = 12; const val KEEP_MS = 10 * 60_000L; /** How long sources' titles wait for TMDB's to be first. */ const val EXPLORE_MS = 1_200L }
}

/** How a source has answered searches: how long it takes ([ms], lately most), and how many times in a row it failed, the last [at]. */
@Serializable data class Answering(val ms: Long = 0, val lost: Int = 0, val at: Long = 0)

/** How quick each source is to answer a search, on this device alone (search-answers.json): what is quick from one network isn't from another. */
class AnswerTimes(private val platform: Platform, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private var all: Map<String, Answering> = emptyMap(); private var read = false; private var keeping: Job? = null
    suspend fun load() { if (read) return; val got = platform.read(FILE)?.let { t -> runCatching { json.decodeFromString<Map<String, Answering>>(t) }.getOrNull() }.orEmpty(); if (!read) { read = true; all = got + all } }
    fun of(id: String) = all[id]
    /** It answered after [ms], or failed (null). */
    fun note(id: String, ms: Long?) {
        val was = all[id] ?: Answering()
        all = all + (id to if (ms == null) was.copy(lost = was.lost + 1, at = platform.now()) else Answering(if (was.ms == 0L) ms else (was.ms * 2 + ms) / 3, 0, platform.now()))
        // Once a search has gone quiet, not for each source.
        keeping?.cancel(); keeping = scope.launch { delay(3_000); load(); val text = json.encodeToString(all); withContext(Dispatchers.Default) { runCatching { platform.write(FILE, text) } } }
    }
    /** It failed three times running, the last within a day. */
    fun down(id: String) = all[id]?.let { it.lost >= 3 && platform.now() - it.at < DAY_MS } == true
    private companion object { const val FILE = "search-answers.json" }
}

/**
 * Sources in the order a search asks them: the one in use ([current]), those watched or read from most lately ([used]), then by how they did ([worked]: finding
 * and playing titles) and how quick they answer ([ms]; 0 not known). Those alike keep their own order, as someone new has it.
 */
fun bestFirst(sources: List<Source>, current: String?, used: Map<String, Int>, worked: Map<String, Double>, ms: (String) -> Long): List<Source> = sources.withIndex().sortedWith(
    compareBy<IndexedValue<Source>>({ if (it.value.id == current) 0 else 1 }, { -(used[it.value.id] ?: 0) }, {
        val t = ms(it.value.id); -((worked[it.value.id] ?: 0.5) + if (t <= 0) 0.0 else if (t < 1_500) 0.3 else if (t < 4_000) 0.1 else -0.3)
    }, { it.index })).map { it.value }

/** How many sources a search asks first. */
const val BEST_SOURCES = 10

/** One of the person's own shelves found by its name: a Nuvio [folder], or a catalog of a Stremio add-on ([row]). [note]: films or shows, as an add-on names both alike. */
@Immutable class NamedShelf(val name: String, val note: String?, val folder: NuvioFolder? = null, val row: AddonRow? = null)

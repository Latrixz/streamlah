package com.streamlah

/** What only a release's name has: sizes, how it was made, its sounds. A title's own name has none of them. */
private val releaseMark = Regex("(?i)\\b(?:480|576|720|1080|1440|2160)[pi]\\b|\\bweb-?(?:dl|rip)\\b|\\bblu-?ray\\b|\\b(?:hd|dvd|br|bd)-?rip\\b|\\b(?:dual|multi)[\\s-]*audio\\b|\\bx26[45]\\b|\\bhevc\\b|\\{\\s*S\\d{1,2}\\s*E\\d{1,3}[^}]*\\}")
private val yearIn = Regex("(?<!\\d)((?:19|20)\\d\\d)(?!\\d)")
private val releaseSeason = Regex("(?i)\\b(?:season\\s*|s)0*(\\d{1,2})(?!\\d)")

/**
 * A title's name out of a release's, with its year and season where it says them, as sites name what they post: "Download The Gallerist (2026)
 * Netflix: WEB-DL Dual Audio {Hindi-English} 480p" is "The Gallerist (2026)"; "Emily in Paris (Season 5 – 6) NetFlix : Dual-Audio…", "Emily in Paris
 * Season 5". Any other name is as it was.
 */
fun releaseless(name: String): String {
    val mark = releaseMark.find(name) ?: return name
    val from = Regex("(?i)^\\s*(?:\\[[^\\]]*\\]\\s*)?(?:download\\s+)?").find(name)?.range?.last?.plus(1) ?: 0
    if (mark.range.first <= from) return name
    val before = name.substring(from, mark.range.first)
    val year = yearIn.findAll(before).firstOrNull { it.range.first > 0 }
    val season = releaseSeason.find(before)?.takeIf { it.range.first > 0 }
    val cut = listOfNotNull(before.length, before.indexOfFirst { it in "([{|" }.takeIf { it > 0 }, year?.range?.first, season?.range?.first).min()
    val bare = before.substring(0, cut).trim().trimEnd(':', '-', '–', '|', ',', ' ')
    if (bare.none(Char::isLetterOrDigit)) return name
    return bare + (year?.let { " (${it.groupValues[1]})" } ?: "") + (season?.let { " Season ${it.groupValues[1]}" } ?: "")
}

/** The names a title's trailer is looked for by: as it is, without its year or what a release adds; then without its season. */
fun trailerNames(name: String): List<String> {
    val bare = releaseless(name).replace(Regex("\\s*[(\\[（]\\s*(?:19|20)\\d\\d\\s*[–-]?\\s*(?:(?:19|20)\\d\\d)?\\s*[)\\]）]"), " ").replace(Regex("\\s+"), " ").trim()
    return listOf(bare, lookupName(name)).filter { it.isNotBlank() }.distinct().ifEmpty { listOf(name) }
}

/**
 * What a site's name for a title says of it (issue 53), for its poster's corners: [languages] it is heard in ([languagesOf]' names, in the order written),
 * [sounds] where it only says that there are several ("DUAL", "MULTI"), [parts] out so far ("P1–3", "E1–6"), and its [quality] ("WEB-DL").
 */
data class NameFacts(val languages: List<String> = emptyList(), val sounds: String? = null, val parts: String? = null, val quality: String? = null) {
    /** Its sounds on a poster: HI · KO, else DUAL or MULTI. */
    val heard: String? get() = when {
        languages.size > 2 -> "MULTI"
        languages.isNotEmpty() -> languages.joinToString(" · ") { languagesOf[it]!!.first().uppercase() }
        else -> sounds
    }
    val any get() = heard != null || parts != null || quality != null
}

/** Languages by the words a name says them with: not their codes, which are words of their own. */
private val spokenWords: Map<String, String> = languagesOf.flatMap { (l, words) -> (words + l.lowercase()).filter { it.length > 3 && it.all { c -> c in 'a'..'z' } }.map { it to l } }.toMap()
private const val JOINED = "\\s*(?:[-–+&,/|]|\\band\\b)\\s*"
private val anyLanguage = spokenWords.keys.sortedByDescending { it.length }.joinToString("|", "(?:", ")")
private val severalSaid = Regex("(?i)(?<![\\p{L}\\d])$anyLanguage(?:$JOINED$anyLanguage)+(?![\\p{L}\\d])")
private val oneSaid = Regex("(?i)(?:(?<![\\p{L}\\d])($anyLanguage)[\\s-]*(?:dub(?:bed)?|audio)\\b|[\\[({]\\s*($anyLanguage)\\s*[\\])}])")
private val wordOf = Regex("(?i)(?<![\\p{L}\\d])$anyLanguage(?![\\p{L}\\d])")
private val dual = Regex("(?i)\\bdual[\\s-]*audio\\b"); private val multi = Regex("(?i)\\bmulti(?:ple)?[\\s-]*audio\\b")
private val partsIn = Regex("(?i)(?<![\\p{L}\\d])(?:P\\.?|parts?\\.?)\\s*(\\d{1,2})\\s*(?:[-–&]|to)\\s*(?:P\\.?|parts?\\.?)?\\s*(\\d{1,2})(?!\\d|p\\b)")
private val episodesIn = Regex("(?i)(?<!\\p{L})(?:E|EPs?|episodes?)[\\s.]*0*(\\d{1,4})(?:\\s*(?:[-–&]|to)\\s*(?:E|EPs?|episodes?)?[\\s.]*0*(\\d{1,4}))?\\s*(?:is\\s+)?added\\b")
private val qualities = listOf(
    "CAM" to Regex("(?i)\\bhd-?cam(?:-?rip)?\\b|\\bcam-?rip\\b|\\bhd-?t[sc]\\b|\\btelesync\\b"), "4K" to Regex("(?i)\\b(?:2160p|4k|uhd)\\b"), "BLURAY" to Regex("(?i)\\b(?:blu-?ray|bd-?rip|br-?rip)\\b"),
    "WEB-DL" to Regex("(?i)\\bweb-?dl\\b"), "WEBRIP" to Regex("(?i)\\bweb-?rip\\b"), "WEB-HD" to Regex("(?i)\\bweb-?hd\\b"), "HDRIP" to Regex("(?i)\\bhd-?rip\\b"),
    "1080P" to Regex("(?i)\\b1080p\\b"), "720P" to Regex("(?i)\\b720p\\b"),
)

/**
 * What [name] says, as [NameFacts]. A language only counts where it is said of the sound: several joined ("Hindi-English"), one with "dubbed" or "audio" after it,
 * or one in brackets in a release's name; never a word of the title ("The English Patient"), nor a remake's country ("Boys Over Flowers (Thai)").
 */
fun factsIn(name: String): NameFacts {
    val said = severalSaid.findAll(name).maxByOrNull { it.value.length }?.value ?: oneSaid.find(name)?.let { it.groupValues[1].ifEmpty { it.groupValues[2].takeIf { releaseMark.containsMatchIn(name) }.orEmpty() } }
    val languages = said?.let { s -> wordOf.findAll(s).map { spokenWords.getValue(it.value.lowercase()) }.distinct().toList() }.orEmpty()
    fun span(m: MatchResult, letter: String): String? {
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()
        return if (b != null && b > a) "$letter$a–$b" else if (b == null) "$letter$a" else null
    }
    val parts = episodesIn.find(name)?.let { span(it, "E") } ?: partsIn.find(name)?.let { span(it, "P") }
    return NameFacts(languages, if (multi.containsMatchIn(name)) "MULTI" else if (dual.containsMatchIn(name)) "DUAL" else null, parts, qualities.firstOrNull { (_, r) -> r.containsMatchIn(name) }?.first)
}

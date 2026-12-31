package com.streamlah

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val framesJson = Json { ignoreUnknownKeys = true }

// Frames around a profile's picture, earned by watching, by opening StreamLah in a season, by things done, and by supporting it.
// What counts is kept per profile and device ([FrameTally], in [Saved.tallies] by "profile|device"), each device its own, so none
// overwrites another's; together they are the profile's. What the profile wears and what it has earned and seen is its [FrameLook].
// The frames are drawn in FrameArt.kt.

enum class Rarity(val word: String) { Common("Common"), Epic("Epic"), Legendary("Legendary"), Mythic("Mythic"), Team("Team"); val label get() = tr(word) }
enum class FrameGroup(val word: String) { Ranks("Ranks"), Listening("Listening"), Seasons("Seasons"), Deeds("Things you do"), Supporters("Supporters"), Pictures("Moving pictures"), Team("Streamlah team"); val label get() = tr(word) }

/** What a frame counts. */
enum class Measure { Hours, Heard, Days, Nights, Sources, Hosted, Finished, Friends, Tips, Christmases, Season, DayOne, Team }

/** A season: the days of a year it is on, by the day of the year's own calendar (local dates, as epoch days). */
enum class Season(val id: String, val word: String) {
    Lunar("lunar", "Lunar New Year"), Raya("raya", "Hari Raya"), Songkran("songkran", "Songkran"), Sakura("sakura", "Sakura season"),
    Moon("moon", "Mid-Autumn"), Deepavali("deepavali", "Deepavali"), Halloween("abyss", "Halloween"), Christmas("christmas", "Christmas");
    val label get() = tr(word)
    /** The days it is on in [year], first to last (none where the year isn't known: a moon's calendar is known to 2036; Hari Raya comes twice in 2033). */
    fun days(year: Int): List<IntRange> = when (this) {
        Lunar -> listOfNotNull(lunarNewYear[year]?.let { epochDay(year, it.first, it.second).let { d -> d..d + 14 } })
        Raya -> rayaDays[year].orEmpty().map { (m, d) -> epochDay(year, m, d).let { x -> x - 1..x + 7 } }
        Songkran -> listOf(epochDay(year, 4, 13)..epochDay(year, 4, 15))
        Sakura -> listOf(epochDay(year, 3, 1)..epochDay(year, 4, 30))
        Moon -> listOfNotNull(midAutumn[year]?.let { epochDay(year, it.first, it.second).let { d -> d - 1..d + 1 } })
        Deepavali -> listOfNotNull(deepavali[year]?.let { epochDay(year, it.first, it.second).let { d -> d - 3..d + 4 } })
        Halloween -> listOf(epochDay(year, 10, 25)..epochDay(year, 10, 31))
        Christmas -> listOf(epochDay(year, 12, 20)..epochDay(year, 12, 26))
    }
    /** How it is got. */
    val how get() = when (this) {
        Lunar -> tr("Open Streamlah in the first 15 days of Lunar New Year")
        Raya -> tr("Open Streamlah in the first week of Hari Raya")
        Songkran -> tr("Open Streamlah during Songkran, 13 – 15 April")
        Sakura -> tr("Open Streamlah in spring, in March or April")
        Moon -> tr("Open Streamlah at the Mid-Autumn Festival")
        Deepavali -> tr("Open Streamlah in Deepavali week")
        Halloween -> tr("Open Streamlah in Halloween week, 25 – 31 October")
        Christmas -> tr("Open Streamlah at Christmas, 20 – 26 December")
    }
    /** A year it was got in: its tally word ("christmas-2026"). */
    fun mark(year: Int) = "$id-$year"
}

/** Days since 1970-01-01 of a date of the Gregorian calendar. */
fun epochDay(y: Int, m: Int, d: Int): Int {
    val yy = if (m <= 2) y - 1 else y
    val era = (if (yy >= 0) yy else yy - 399) / 400
    val yoe = yy - era * 400
    val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}
/** The year, month and day of an epoch day. */
fun civil(day: Int): Triple<Int, Int, Int> {
    val z = day + 719468
    val era = (if (z >= 0) z else z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if (mp < 10) mp + 3 else mp - 9
    return Triple(yoe + era * 400 + (if (m <= 2) 1 else 0), m, d)
}
/** The local day and hour of [at]. */
fun localDay(at: Long) = (at + zoneOffsetMs(at)).floorDiv(86_400_000L).toInt()
fun localHour(at: Long) = ((at + zoneOffsetMs(at)).mod(86_400_000L) / 3_600_000L).toInt()

// The seasons of a moon's calendar, as Singapore and Malaysia keep them (month to day). To be carried on past 2036.
private val lunarNewYear = mapOf(2026 to (2 to 17), 2027 to (2 to 6), 2028 to (1 to 26), 2029 to (2 to 13), 2030 to (2 to 3), 2031 to (1 to 23), 2032 to (2 to 11), 2033 to (1 to 31), 2034 to (2 to 19), 2035 to (2 to 8), 2036 to (1 to 28))
private val rayaDays = mapOf(2026 to listOf(3 to 21), 2027 to listOf(3 to 10), 2028 to listOf(2 to 27), 2029 to listOf(2 to 15), 2030 to listOf(2 to 5), 2031 to listOf(1 to 25), 2032 to listOf(1 to 14), 2033 to listOf(1 to 3, 12 to 23), 2034 to listOf(12 to 12), 2035 to listOf(12 to 2), 2036 to listOf(11 to 20))
private val midAutumn = mapOf(2026 to (9 to 25), 2027 to (9 to 15), 2028 to (10 to 3), 2029 to (9 to 22), 2030 to (9 to 12), 2031 to (10 to 1), 2032 to (9 to 19), 2033 to (9 to 8), 2034 to (9 to 27), 2035 to (9 to 16), 2036 to (10 to 4))
private val deepavali = mapOf(2026 to (11 to 8), 2027 to (10 to 28), 2028 to (10 to 17), 2029 to (11 to 5), 2030 to (10 to 26), 2031 to (11 to 14), 2032 to (11 to 2), 2033 to (10 to 22), 2034 to (11 to 10), 2035 to (10 to 30), 2036 to (10 to 19))

/** The seasons on, on [day]. */
fun seasonsOn(day: Int): List<Season> { val y = civil(day).first; return Season.entries.filter { s -> listOf(y - 1, y).any { yy -> s.days(yy).any { day in it } } } }
/** When [s] is next on, from [day] (today if on): its first day, or null where it isn't known. */
fun Season.nextFrom(day: Int): IntRange? { val y = civil(day).first; return (y - 1..y + 2).flatMap { days(it) }.sortedBy { it.first }.firstOrNull { it.last >= day } }

/** A frame, or a moving picture ([picture]): how it is got, and how rare it is. */
class FrameKind(val id: String, val word: String, val group: FrameGroup, val rarity: Rarity, val measure: Measure, val need: Int = 1, val season: Season? = null) {
    val label get() = tr(word)
    val picture get() = group == FrameGroup.Pictures
    /** How it is got, said. */
    val how: String get() = when (measure) {
        Measure.Hours -> tr("Watch {1} hours", groupedNumber(need))
        Measure.Heard -> tr("Listen for {1} hours", groupedNumber(need))
        Measure.Days -> tr("Watch something on {1} different days", need)
        Measure.Nights -> tr("Watch after 2 am on {1} nights", need)
        Measure.Sources -> tr("Watch from {1} sources", need)
        Measure.Hosted -> if (need == 1) tr("Host a watch party") else tr("Host {1} watch parties", need)
        Measure.Finished -> tr("Finish {1} series to the last episode", need)
        Measure.Friends -> tr("Have {1} friends", need)
        Measure.Tips -> if (need == 1) tr("Support Streamlah with a tip") else tr("Support Streamlah with {1} tips", need)
        Measure.Christmases -> tr("Open Streamlah at Christmas in {1} different years", need)
        Measure.Season -> season!!.how
        Measure.DayOne -> tr("Had Streamlah before frames came")
        Measure.Team -> tr("Given by the Streamlah team")
    }
    /** Founder or Moderator: worn by those on the server's team list, checked wherever it is shown; not counted among those to get. */
    val team get() = group == FrameGroup.Team
}

/** 1,000 and 5,000, as numbers are written. */
fun groupedNumber(n: Int) = n.toString().reversed().chunked(3).joinToString(",").reversed()

private fun hours(id: String, word: String, r: Rarity, n: Int) = FrameKind(id, word, FrameGroup.Ranks, r, Measure.Hours, n)
private fun season(s: Season, r: Rarity = Rarity.Epic) = FrameKind(s.id, s.word, FrameGroup.Seasons, r, Measure.Season, season = s)

private fun heard(id: String, word: String, r: Rarity, n: Int) = FrameKind(id, word, FrameGroup.Listening, r, Measure.Heard, n)

/** Every frame and moving picture, in the order they are shown. */
val frameKinds: List<FrameKind> = listOf(
    hours("bronze", "Bronze", Rarity.Common, 10), hours("silver", "Silver", Rarity.Common, 50), hours("gold", "Gold", Rarity.Epic, 200),
    hours("platinum", "Platinum", Rarity.Epic, 500), hours("diamond", "Diamond", Rarity.Legendary, 1000), hours("mythic", "Mythic", Rarity.Mythic, 3000),
    hours("legend", "Legend", Rarity.Mythic, 5000),
    // By music, radio and audiobooks heard; the ranks are of time watched alone, so music left on overnight gets none.
    heard("vinyl", "Vinyl", Rarity.Common, 10), heard("headphones", "Headphones", Rarity.Common, 50), heard("equaliser", "Equaliser", Rarity.Epic, 200), heard("goldrecord", "Gold record", Rarity.Legendary, 1000),
    season(Season.Lunar), season(Season.Raya), season(Season.Songkran, Rarity.Common), season(Season.Sakura, Rarity.Common), season(Season.Moon),
    season(Season.Deepavali), season(Season.Halloween), season(Season.Christmas),
    FrameKind("frostbound", "Frostbound", FrameGroup.Seasons, Rarity.Legendary, Measure.Christmases, 3),
    FrameKind("host", "Party host", FrameGroup.Deeds, Rarity.Common, Measure.Hosted, 5),
    FrameKind("stargazer", "Stargazer", FrameGroup.Deeds, Rarity.Epic, Measure.Hosted, 25),
    FrameKind("binger", "Binger", FrameGroup.Deeds, Rarity.Epic, Measure.Finished, 10),
    FrameKind("phoenix", "Phoenix", FrameGroup.Deeds, Rarity.Legendary, Measure.Days, 100),
    FrameKind("overclock", "Overclock", FrameGroup.Deeds, Rarity.Epic, Measure.Sources, 25),
    FrameKind("friendly", "Friendly", FrameGroup.Deeds, Rarity.Common, Measure.Friends, 3),
    FrameKind("nightowl", "Night owl", FrameGroup.Deeds, Rarity.Epic, Measure.Nights, 20),
    FrameKind("dayone", "Day one", FrameGroup.Deeds, Rarity.Legendary, Measure.DayOne),
    FrameKind("supporter", "Supporter", FrameGroup.Supporters, Rarity.Legendary, Measure.Tips, 1),
    FrameKind("seraph", "Seraph", FrameGroup.Supporters, Rarity.Mythic, Measure.Tips, 3),
    FrameKind("robot", "Robot", FrameGroup.Pictures, Rarity.Epic, Measure.Hours, 100),
    FrameKind("cat", "Cat", FrameGroup.Pictures, Rarity.Common, Measure.Hosted, 1),
    FrameKind("ghost", "Ghost", FrameGroup.Pictures, Rarity.Epic, Measure.Season, season = Season.Halloween),
    FrameKind("slime", "Slime", FrameGroup.Pictures, Rarity.Common, Measure.Days, 7),
    FrameKind("founder", "Founder", FrameGroup.Team, Rarity.Team, Measure.Team),
    FrameKind("moderator", "Moderator", FrameGroup.Team, Rarity.Team, Measure.Team),
)
/** Those anyone can get: what "7 of 30" counts. */
val earnableKinds get() = frameKinds.filter { !it.team }
/** Whether [id] is a team frame (Founder, Moderator). */
fun isTeamFrame(id: String?) = id != null && frameKind(id)?.team == true
private val kindsById = frameKinds.associateBy { it.id }
fun frameKind(id: String?) = id?.let { kindsById[it] }
/** The ranks, lowest first. */
val ranks = frameKinds.filter { it.group == FrameGroup.Ranks }
fun rankOf(id: String?) = ranks.indexOfFirst { it.id == id }

/** What a profile has done on one device that frames count. Each part only grows, so two devices' are put together by [plus]. */
@Serializable
data class FrameTally(
    /** Days something was watched (local epoch days), and of those, nights watched between 2 and 5 in the morning. */
    val days: Set<Int> = emptySet(), val nights: Set<Int> = emptySet(),
    /** Sources watched from, by name. */
    val sources: Set<String> = emptySet(),
    /** Watch parties hosted, by their code. */
    val hosted: Set<String> = emptySet(),
    /** Series finished to their last episode, by a short name of the title. */
    val finished: Set<String> = emptySet(),
    /** Seasons opened in, by year ("christmas-2026"). */
    val seasons: Set<String> = emptySet(),
    /** Time watched before StreamLah counted it ([Saved.watched]), told from the history when frames came: the largest of the devices' stands. */
    val baseMs: Long = 0,
    /** The history has been read for what was done before ([baseMs] and the rest). */
    val read: Boolean = false,
    /** Had StreamLah before frames came. */
    val dayOne: Boolean = false,
    /** Tips to StreamLah, as its server credits them: the largest a device heard stands. */
    val tips: Int = 0,
) {
    operator fun plus(o: FrameTally) = FrameTally(days + o.days, nights + o.nights, sources + o.sources, hosted + o.hosted, finished + o.finished, seasons + o.seasons,
        maxOf(baseMs, o.baseMs), read || o.read, dayOne || o.dayOne, maxOf(tips, o.tips))
    /** No more than a frame needs of each, so an entry stays small: the newest days, the rest as they came. */
    fun trimmed() = copy(days = days.sortedDescending().take(400).toSet(), nights = nights.sortedDescending().take(60).toSet(), sources = sources.take(60).toSet(),
        hosted = hosted.take(60).toSet(), finished = finished.take(40).toSet())
}

/** What a profile wears and has got. */
@Serializable
data class FrameLook(
    /** The frame worn: null for none chosen yet (a new rank is put on), "" for none, chosen. */
    val frame: String? = null,
    /** The moving picture worn in place of the profile's picture, or null. */
    val picture: String? = null,
    /** Frames and pictures got, with when. */
    val earned: Map<String, Long> = emptyMap(),
    /** Those already told of (the card), so they aren't told again, on any device. */
    val seen: Set<String> = emptySet(),
    /** When [frame] or [picture] was last chosen: the newest choice stands. */
    val at: Long = 0,
    /** When the Frames page was last looked at: what was got since is new. */
    val opened: Long = 0,
) {
    /** [o] put with this: the newer choice; all that was got and told of on either. */
    fun with(o: FrameLook): FrameLook {
        val newer = if (o.at > at) o else this
        val got = LinkedHashMap(earned); for ((k, v) in o.earned) got[k] = minOf(v, got[k] ?: v)
        return FrameLook(newer.frame, newer.picture, got, seen + o.seen, maxOf(at, o.at), maxOf(opened, o.opened))
    }
    /** The frame shown: one worn that is got. */
    val shownFrame get() = frame?.takeIf { it.isNotEmpty() && it in earned }
    val shownPicture get() = picture?.takeIf { it in earned }
    /** Got since the Frames page was last looked at. */
    fun isNew(id: String) = (earned[id] ?: 0L) > opened
    val anyNew get() = earned.values.any { it > opened }
}

/** What a profile has done, on all its devices, as frames count it. */
data class FrameFacts(val hours: Int = 0, val days: Int = 0, val nights: Int = 0, val sources: Int = 0, val hosted: Int = 0, val finished: Int = 0,
    val friends: Int = 0, val tips: Int = 0, val seasons: Set<String> = emptySet(), val dayOne: Boolean = false,
    /** The team frame the server's list gives this profile ("founder", "moderator"), if any. */
    val team: String? = null,
    /** Frames the owner gave this profile by hand (a season's out of its season, say): got as if done. Never a team frame. */
    val given: Set<String> = emptySet(),
    /** Hours listened (music, radio, audiobooks). */
    val heard: Int = 0) {
    fun count(k: FrameKind): Int = when (k.measure) {
        Measure.Hours -> hours; Measure.Heard -> heard; Measure.Days -> days; Measure.Nights -> nights; Measure.Sources -> sources; Measure.Hosted -> hosted
        Measure.Finished -> finished; Measure.Friends -> friends; Measure.Tips -> tips
        Measure.Christmases -> seasons.count { it.startsWith(Season.Christmas.id + "-") }
        Measure.Season -> if (seasons.any { it.startsWith(k.season!!.id + "-") }) 1 else 0
        Measure.DayOne -> if (dayOne) 1 else 0
        Measure.Team -> if (team == k.id) 1 else 0
    }
    fun has(k: FrameKind) = count(k) >= k.need || (!k.team && k.id in given)
    /** The first year a season's frame was got. */
    fun firstYear(s: Season) = seasons.filter { it.startsWith(s.id + "-") }.mapNotNull { it.substringAfterLast('-').toIntOrNull() }.minOrNull()
}

/** The day frames came (2026-12-11): no season was opened in before it. */
val FRAMES_CAME = epochDay(2026, 12, 11)
/** Whether a season's tally word ("christmas-2026") could have been got by [today] (the server's day): its season on some day
 * between frames' coming and [today]. Set to another day, a device's clock gave seasons that weren't (before 1b14b70a). */
fun seasonHeld(mark: String, today: Int): Boolean {
    val s = Season.entries.firstOrNull { mark.startsWith(it.id + "-") } ?: return false
    val y = mark.removePrefix(s.id + "-").toIntOrNull() ?: return false
    return s.days(y).any { it.first <= today && it.last >= FRAMES_CAME }
}

/** A profile's facts from all its devices' tallies, the time counted, and its friends; with [today], only the seasons that could be got by it. */
fun factsOf(tallies: Collection<FrameTally>, watchedMs: Long, friends: Int, team: String? = null, given: Set<String> = emptySet(), today: Int? = null, listenedMs: Long = 0): FrameFacts {
    val t = tallies.fold(FrameTally()) { a, b -> a + b }
    val seasons = if (today == null) t.seasons else t.seasons.filter { seasonHeld(it, today) }.toSet()
    return FrameFacts(((watchedMs + t.baseMs) / 3_600_000L).toInt(), t.days.size, t.nights.size, t.sources.size, t.hosted.size, t.finished.size, friends, t.tips, seasons, t.dayOne, team, given, (listenedMs / 3_600_000L).toInt())
}

/** What the history already says a profile did, read once on each device when frames came: days and nights it watched, sources, finished shows, and about how long. */
fun tallyFromHistory(history: List<Progress>, marks: Map<String, Map<String, Float>>, counted: Long): FrameTally {
    val days = HashSet<Int>(); val nights = HashSet<Int>(); val sources = HashSet<String>(); val finished = HashSet<String>()
    for (p in history) {
        if (p.title.type == "Live") continue
        days += localDay(p.at); if (localHour(p.at) in 2..4) nights += localDay(p.at)
        sources += p.title.source
        if (p.caughtUp) finished += md5(p.title.key).take(10)
    }
    // About how long: what each title has marked, at the length its last episode had, else as long as such a thing usually is.
    val lengths = history.filter { it.durationMs > 0 }.associate { it.title.key to it.durationMs }
    val types = history.associate { it.title.key to it.title.type }
    var ms = 0L
    for ((key, m) in marks) {
        val each = lengths[key] ?: when (types[key]?.lowercase()) { "movie", "film", "animemovie" -> 100L; "anime", "ova" -> 24L; else -> 42L } * 60_000L
        ms += (m.values.sumOf { it.toDouble().coerceIn(0.0, 1.0) } * each).toLong()
    }
    return FrameTally(days, nights, sources, emptySet(), finished, emptySet(), (ms - counted).coerceAtLeast(0), read = true, dayOne = history.isNotEmpty() || marks.isNotEmpty()).trimmed()
}

/** The frames and pictures [f] has got. */
fun earnedBy(f: FrameFacts) = frameKinds.filter { f.has(it) }.map { it.id }

// In sync: each device's tally of each profile ("SLy|profile|device", as the time watched), and each profile's look ("SLq|profile").
fun tallyKey(key: String) = "SLy|$key"
fun tallyEntries(all: Map<String, FrameTally>) = all.entries.associate { (k, v) -> tallyKey(k) to framesJson.encodeToString(FrameTally.serializer(), v) }
/** [here]'s tallies with those [came] (sync's entries, or a backup's): each put together with what it was; one taken away elsewhere ("") goes. */
fun talliesWith(here: Map<String, FrameTally>, came: Map<String, String>): Map<String, FrameTally> {
    val out = LinkedHashMap(here)
    for ((k, v) in came) { if (!k.startsWith("SLy|")) continue; val key = k.removePrefix("SLy|")
        if (v.isEmpty()) out.remove(key) else runCatching { framesJson.decodeFromString(FrameTally.serializer(), v) }.getOrNull()?.let { t -> out[key] = (out[key]?.plus(t) ?: t).trimmed() } }
    return out
}
fun lookKey(profile: String) = "SLq|$profile"
fun lookEntries(all: Map<String, FrameLook>) = all.entries.associate { (k, v) -> lookKey(k) to framesJson.encodeToString(FrameLook.serializer(), v) }
/** [here]'s looks with those [came]: put together ([FrameLook.with]); one taken away elsewhere goes. */
fun looksWith(here: Map<String, FrameLook>, came: Map<String, String>): Map<String, FrameLook> {
    val out = LinkedHashMap(here)
    for ((k, v) in came) { if (!k.startsWith("SLq|")) continue; val key = k.removePrefix("SLq|")
        if (v.isEmpty()) out.remove(key) else runCatching { framesJson.decodeFromString(FrameLook.serializer(), v) }.getOrNull()?.let { l -> out[key] = out[key]?.with(l) ?: l } }
    return out
}

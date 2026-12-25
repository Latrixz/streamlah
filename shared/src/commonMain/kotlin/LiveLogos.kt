package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Logos for live channels a playlist gives none for, or one that doesn't load (live40's StarHub logos: their server turns every
 * asker away): iptv-org's, from its list of the world's channels and their logos, found by the channel's id there, else by its
 * name in its country. A playlist of 31,794 channels had 19,998 without one that loads; this finds 5,892 of them (the rest are mostly films and
 * matches put in as channels, and local American stations iptv-org doesn't list).
 *
 * Its two lists are 14 MB: fetched at most once a week, made into one small index here (cache/), and not at all on a device
 * short of memory (a Mi Box 4 went down reading less), whose tiles keep the channel's letters. What is fetched isn't the
 * person's: it neither syncs nor backs up.
 */
class LiveLogos(private val store: Store) {
    /** Changes each time the index does, so tiles drawn without a logo look again. */
    var version by mutableIntStateOf(0); private set
    private var index: LogoIndex? = null
    private val found = HashMap<String, List<String>>()
    private var asked = false
    /**
     * Logos that didn't load, by when: a tile goes straight to the next (live40's StarHub logos took a refused connection each
     * time a tile was drawn again, its letters showing meanwhile). Kept for [DEAD_FOR], so one that failed while offline comes back.
     */
    private val dead: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Long> = androidx.compose.runtime.mutableStateMapOf()
    private var deadRead = false

    /** [c]'s logos to try, its own first, less those that didn't load lately. */
    fun logos(c: Channel): List<String> = (listOfNotNull(c.title.poster) + spare(c)).distinct().filter { it !in dead }

    /** [url] didn't load: not tried again for a while. */
    fun failed(url: String) {
        if (url in dead) return
        dead[url] = store.platform.now()
        val now = dead.toMap()
        store.scope.launch(Dispatchers.Default) { store.platform.write(DEAD, json.encodeToString<Map<String, Long>>(now)) }
    }

    /** Other logos for [c], the best first: for a channel without, or whose own doesn't load. */
    fun spare(c: Channel): List<String> {
        version // read, so a tile drawn before the index came looks again
        val i = index ?: return row[c.title.key].orEmpty()
        return found.getOrPut(c.title.key) { i.logosOf(c.title.name, c.guide, country).orEmpty() }
    }
    private val country by lazy { deviceCountry()?.lowercase()?.let { if (it == "gb") "uk" else it } }

    /** Read what is kept, and fetched again where it is a week old; once a start. Those that failed lately are read on every device. */
    fun load() {
        if (!deadRead) { deadRead = true; store.scope.launch {
            val kept = withContext(Dispatchers.Default) { store.platform.read(DEAD)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Map<String, Long>>(it) }.getOrNull() } }.orEmpty()
            val since = store.platform.now() - DEAD_FOR
            kept.forEach { (u, t) -> if (t > since && u !in dead) dead[u] = t }
        } }
        if (asked || store.platform.lowMemory) return
        asked = true
        store.scope.launch {
            val kept = withContext(Dispatchers.Default) { store.platform.read(FILE)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<LogoIndex>(it) }.getOrNull() } }
            if (kept != null) take(kept)
            if (kept != null && store.platform.now() - kept.at < WEEK) return@launch
            try {
                val channels = store.platform.fetch("https://iptv-org.github.io/api/channels.json")
                val logos = store.platform.fetch("https://iptv-org.github.io/api/logos.json")
                val made = withContext(Dispatchers.Default) { logoIndex(channels, logos, store.platform.now()) }
                if (made.names.isEmpty()) return@launch
                take(made)
                withContext(Dispatchers.Default) { store.platform.write(FILE, json.encodeToString(LogoIndex.serializer(), made)) }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        }
    }
    /** Home's row's, kept with it (LiveTv.startRow): its few channels' logos without the whole index. */
    private var row: Map<String, List<String>> = emptyMap()
    fun takeRow(m: Map<String, List<String>>) { if (index == null && m.isNotEmpty()) { row = m; version++ } }
    private fun take(i: LogoIndex) { index = i; found.clear(); version++ }

    private companion object {
        const val FILE = "$CACHE/live-logos.json"
        const val DEAD = "$CACHE/live-logos-failed.json"
        const val DEAD_FOR = 6L * 3600 * 1000
        const val WEEK = 7L * 24 * 3600 * 1000
        val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * iptv-org's channels made small: [ids] each channel's logo by its id (small letters); [names] by a name of it as [logoName] makes
 * it, with its country ("channel5|sg"), and by the name alone ("channel5|") where only one channel is called so (where several
 * are, the country must say which). [countries]: the countries it knows, for a name that begins with one ("USA - FX HD").
 */
@Serializable class LogoIndex(val at: Long, /** Each logo's address once. */ val urls: List<String> = emptyList(),
    /** Each channel's logos, the best first (up to [LOGOS_KEPT]: one may be gone), by their place in [urls]; [ids] and [names] point into this. */
    val picks: List<List<Int>> = emptyList(),
    val ids: Map<String, Int> = emptyMap(), val names: Map<String, Int> = emptyMap(), val countries: Set<String> = emptySet()) {
    private fun at(i: Int?) = i?.let { picks.getOrNull(it) }?.mapNotNull { urls.getOrNull(it) }?.takeIf { it.isNotEmpty() }
    /** A channel's logos by its id in a playlist (tvg-id, where it is iptv-org's), else its name, the country it is of before the device's. */
    fun logosOf(name: String, guide: String?, here: String?): List<String>? {
        val id = guide?.lowercase()?.substringBefore('@')
        at(id?.let { ids[it] })?.let { return it }
        // A country the playlist's id ends in ("Ch.5.(HD).sg"), or the name begins with ("USA - ", "UK: ", "(AU) ").
        var from = id?.let { Regex("\\.([a-z]{2})$").find(it)?.groupValues?.get(1) }?.takeIf { it in countries }
        var plain = name.trim()
        LEAD.find(plain)?.let { m ->
            val p = (m.groups[1] ?: m.groups[2])!!.value.lowercase().let { SAID[it] ?: it }
            if (p in countries) { from = from ?: p; plain = plain.substring(m.range.last + 1) }
        }
        val n = logoName(plain).takeIf { it.isNotEmpty() } ?: return null
        at(from?.let { names["$n|$it"] })?.let { return it }
        at(names["$n|"])?.let { return it }
        return if (from == null) at(here?.let { names["$n|$it"] }) else null
    }
}

/** A country before a channel's name: "USA - ", "UK: ", "|CA| ", "(AU) ". */
private val LEAD = Regex("^[(\\[|]?\\s*([A-Za-z]{2,3})\\s*[)\\]|]?\\s*[-:|]\\s*|^[(\\[]([A-Za-z]{2,3})[)\\]]\\s*")
/** Countries as playlists write them, as iptv-org does. */
private val SAID = mapOf("usa" to "us", "gb" to "uk", "can" to "ca", "tam" to "in")
private val bracketed = Regex("\\[.*?]|\\(.*?\\)")
private val extras = Regex("\\b(fhd|uhd|hd|sd|4k|8k|hevc|h265|1080p|720p|backup|east|west|ch\\s*\\d+)\\b")
private val leadNumber = Regex("^\\d+\\s+")
private val notLetters = Regex("[^0-9a-z\\u0080-\\uffff]")
/** A channel's name as matched: small letters, without what is in brackets, its quality ("HD", "4K"), a number before it and spaces. */
fun logoName(s: String): String =
    s.lowercase().replace(bracketed, "").replace(extras, "").replace(leadNumber, "").replace(notLetters, "")

private val idCountry = Regex("\\.([a-z]{2})$")
/**
 * Whether [a] and [b] are one channel in two places: by their id in the guide, else by name ([logoName]) where nothing says they are
 * of two countries (their ids' endings; else what is in brackets, as "Channel 5 (Singapore)"). In doubt they aren't: the wrong channel is worse than none.
 */
fun sameChannel(a: Channel, b: Channel): Boolean {
    fun id(c: Channel) = c.guide?.lowercase()?.substringBefore('@')?.takeIf { i -> i.any { it.isLetter() } }
    val x = id(a); val y = id(b)
    if (x != null && x == y) return true
    val n = logoName(a.title.name)
    if (n.isEmpty() || n != logoName(b.title.name)) return false
    val from = x?.let { idCountry.find(it)?.groupValues?.get(1) }; val to = y?.let { idCountry.find(it)?.groupValues?.get(1) }
    if (from != null && to != null) return from == to
    fun said(c: Channel) = bracketed.findAll(c.title.name.lowercase()).map { it.value.replace(extras, "").replace(notLetters, "") }.filter { it.isNotEmpty() && it !in ASIDE }.toSet()
    return said(a) == said(b)
}
/** What playlists put in brackets that isn't which channel it is. */
private val ASIDE = setOf("geoblocked", "not247", "576p", "540p", "480p", "360p", "1080i", "576i")

/** How many logos a channel keeps. */
private const val LOGOS_KEPT = 3
/** [LogoIndex] from iptv-org's channels.json and logos.json: a channel's main logos before a feed's, in use before not, the widest first; no SVG. */
fun logoIndex(channelsJson: String, logosJson: String, at: Long): LogoIndex {
    fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    val best = HashMap<String, MutableList<Pair<Int, String>>>()
    for (e in Json.parseToJsonElement(logosJson) as JsonArray) {
        val o = e as? JsonObject ?: continue
        val ch = o.s("channel") ?: continue; val url = o.s("url")?.takeIf { it.startsWith("http") } ?: continue
        if (o.s("format").equals("SVG", true) || url.substringBefore('?').endsWith(".svg", true)) continue
        val rank = (if (o.s("feed") == null) 4_000_000 else 0) + (if ((o["in_use"] as? JsonPrimitive)?.booleanOrNull != false) 2_000_000 else 0) + ((o["width"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 1_999_999)
        best.getOrPut(ch) { ArrayList(2) } += rank to url
    }
    val urls = ArrayList<String>(); val number = HashMap<String, Int>(); val picks = ArrayList<List<Int>>()
    val ids = HashMap<String, Int>(); val names = HashMap<String, Int>(); val countries = HashSet<String>()
    for (e in Json.parseToJsonElement(channelsJson) as JsonArray) {
        val o = e as? JsonObject ?: continue
        val id = o.s("id") ?: continue; val country = o.s("country")?.lowercase()?.let { if (it == "gb") "uk" else it }
        country?.let { countries += it }
        if (o.s("closed") != null) continue
        val mine = best[id]?.sortedByDescending { it.first }?.map { it.second }?.distinct()?.take(LOGOS_KEPT) ?: continue
        picks += mine.map { u -> number.getOrPut(u) { urls += u; urls.size - 1 } }; val logo = picks.size - 1
        ids[id.lowercase()] = logo
        val all = listOfNotNull(o.s("name")) + ((o["alt_names"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
        for (n in all.map(::logoName).filter { it.isNotEmpty() }.distinct()) {
            // Two of a country by one name: neither, rather than the wrong one.
            // (By hand: an iPhone's Kotlin has no HashMap.merge.)
            fun add(k: String) { val a = names[k]; names[k] = if (a == null) logo else if (a == logo || a >= 0 && picks[a] == picks[logo]) a else -1 }
            if (country != null) add("$n|$country")
            add("$n|")
        }
    }
    return LogoIndex(at, urls, picks, ids, names.filterValues { it >= 0 }, countries)
}

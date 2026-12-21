package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Channels of the person's playlists: played as an address is, with what the playlist says to ask with. */
const val LIVE = "live/Playlist"
/** How many channels Live TV's row on Home has while its group has none; View more has them all. */
const val LIVE_ROW = 15
/** Favourites' id among the groups of channels: [Prefs.liveRowFrom]'s "" from before there were groups. */
const val FAVOURITES = ""
/** How long an extension is waited on for its live channels before Live TV goes on without them. */
const val SOURCE_WAIT = 90_000L
/** How long after the app starts a device short of memory waits before fetching Live TV's playlists and sources. */
const val LOW_WAIT = 45_000L
/** How many channels a device short of memory keeps for its next start ([LiveTv.load]). */
const val LOW_KEPT = 4_000
internal const val KEPT = "kept:"
/** Playlists' logos are mostly on Wikimedia, which turns away Java's own name for itself: they are asked for by the app's. */
private val logoHeaders = mapOf("User-Agent" to "Streamlah (https://github.com/Latrixz/streamlah)")

/** A playlist (.m3u) of live channels: an address, or a file kept here ("kept:" and its name). */
@Serializable @Immutable data class Playlist(val url: String, val name: String) { val kept get() = url.startsWith(KEPT) }

/** A live channel; [feed] is the playlist's address or the source's id it came from, [from] what that is called. */
/** What Live TV's page shows: the playlists and sources (key and name), the groups, and the channels. */
@Immutable class LivePage(val feeds: List<Pair<String, String>>, val groups: List<String>, val shown: List<Channel>,
    /** Each feed's name without its flag, and how many channels it has; how many there are in all. */
    val names: Map<String, String> = emptyMap(), val counts: Map<String, Int> = emptyMap(), val total: Int = 0,
    /** How many channels each of [groups] holds, in its order; how many of each of the person's own groups' are here, by id. */
    val sizes: List<Int> = emptyList(), val owned: Map<String, Int> = emptyMap(),
    /** Whether [shown] comes from more than one feed: each tile then says which. */
    val mixed: Boolean = false)

/** A group of channels the person made, in their order: by title key. */
@Serializable @Immutable data class LiveGroup(val id: String, val name: String, val keys: List<String> = emptyList())

@Serializable @Immutable data class Channel(val title: Title, val group: String = "", val feed: String, val from: String,
    /** Its id in the playlist (tvg-id), for finding it in a guide. */ val guide: String? = null,
    /** Its number, where its server gives one. */ val number: String? = null)
/** A channel that plays at once (a playlist's, a Jellyfin or Emby server's), rather than opening a page of its source's. */
val Channel.plays get() = title.source == LIVE || title.url.startsWith(JELLYFIN_LIVE) && title.source.startsWith("$SERVER_PLUGIN/")

private val liveJson = Json { ignoreUnknownKeys = true }

private val channelAddress = Regex("^(https?|rtmp|rtsp|udp)://.+", RegexOption.IGNORE_CASE)

/** A playlist's channels. #EXTINF's tvg-logo and group-title, #EXTGRP, VLC's and Kodi's ways of giving a referer and user agent. */
fun parseM3u(text: String, feed: String, from: String): List<Channel> {
    val out = ArrayList<Channel>()
    var name: String? = null; var logo: String? = null; var group = ""; var id: String? = null; var headers = LinkedHashMap<String, String>()
    val attr = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")
    for (raw in text.lineSequence()) {
        val line = raw.trim().removePrefix("﻿")
        if (line.isEmpty()) continue
        when {
            line.startsWith("#EXTINF", true) -> {
                val body = line.substringAfter(':')
                // The name is after the first comma that isn't inside quotes.
                var quoted = false; var at = -1
                for (i in body.indices) { val c = body[i]; if (c == '"') quoted = !quoted else if (c == ',' && !quoted) { at = i; break } }
                val attrs = attr.findAll(if (at >= 0) body.substring(0, at) else body).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
                name = (if (at >= 0) body.substring(at + 1) else "").trim().ifEmpty { attrs["tvg-name"] }
                logo = attrs["tvg-logo"]?.takeIf { it.startsWith("http") }
                group = attrs["group-title"]?.substringBefore(';')?.trim().orEmpty()
                id = attrs["tvg-id"]?.takeIf { it.isNotBlank() }
                attrs["http-referrer"]?.let { headers["Referer"] = it }; attrs["http-user-agent"]?.let { headers["User-Agent"] = it }
            }
            line.startsWith("#EXTGRP:", true) -> if (group.isEmpty()) group = line.substringAfter(':').trim()
            line.startsWith("#EXTVLCOPT:", true) -> {
                val (k, v) = line.substringAfter(':').split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                if (k == "http-referrer" || k == "http-referer") headers["Referer"] = v else if (k == "http-user-agent") headers["User-Agent"] = v else if (k == "http-origin") headers["Origin"] = v
            }
            line.startsWith("#") -> {}
            else -> {
                // Kodi's: the address, then | and what to ask with.
                val url = line.substringBefore('|')
                line.substringAfter('|', "").split('&').forEach { p -> val kv = p.split('=', limit = 2); if (kv.size == 2 && kv[0].isNotBlank()) headers[kv[0].trim()] = runCatching { decodeAddress(kv[1]) }.getOrDefault(kv[1]) }
                if (channelAddress.matches(url)) {
                    val referer = headers.remove("Referer")
                    val t = Title(name?.ifBlank { null } ?: nameOfAddress(url), directData(url, referer, headers.toMap(), liveKind(url)), LIVE, logo, null, "Live")
                    out += Channel(t, group.takeIf { !it.equals("undefined", true) }.orEmpty(), feed, from, id)
                }
                name = null; logo = null; group = ""; id = null; headers = LinkedHashMap()
            }
        }
    }
    return out.distinctBy { it.title.url }
}

/** Most live channels are HLS, often at an address that doesn't end in .m3u8. */
private fun liveKind(url: String): String? {
    if (streamKindOf(url) != "VIDEO") return null
    val end = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return if (end in playableEnds) null else "M3U8"
}

/** iptv-org's lists of free channels, one for each country. */
const val IPTV_ORG = "https://iptv-org.github.io/iptv/countries/"
/** A country as iptv-org lists it: its English name, its two letters and its flag. */
@Serializable @Immutable data class Country(val name: String, val code: String, val flag: String = "") { val url get() = IPTV_ORG + code.lowercase() + ".m3u" }

/** A country's name in a language (its code as this app has it), from the system's own names. */
expect fun countryName(code: String, lang: String): String?
/** [code]'s name in the app's language; iptv-org says UK for what the systems know as GB. */
fun countryCalled(code: String, or: String): String = countryName(code.uppercase().let { if (it == "UK") "GB" else it }, Lang.code)?.takeIf { it.isNotBlank() && !it.equals(code, true) } ?: or
/** The country of one of iptv-org's lists, by its address. */
fun iptvCountry(url: String): String? = url.takeIf { it.startsWith(IPTV_ORG) && it.endsWith(".m3u") }?.removePrefix(IPTV_ORG)?.removeSuffix(".m3u")?.takeIf { it.length == 2 }
/** What a playlist is called here: a country's, in the app's language. */
val Playlist.label get() = iptvCountry(url)?.let { countryCalled(it, name) } ?: name
/** A country's flag, from its two letters (iptv-org's UK is GB's flag). */
fun flagOf(code: String): String = code.uppercase().let { if (it == "UK") "GB" else it }.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }?.let { c ->
    buildString { for (ch in c) { val v = 0x1F1E6 + (ch - 'A') - 0x10000; append((0xD800 + (v shr 10)).toChar()); append((0xDC00 + (v and 0x3FF)).toChar()) } }
}.orEmpty()
/** A playlist's name with its country's flag before it, where it is a country's. */
val Playlist.flagged get() = iptvCountry(url)?.let { (flagOf(it) + "  " + label).trim() } ?: label
/** The country this device is in, in two letters: its time zone's, else its language's (as set); null where neither says. */
fun deviceCountry(): String? = (deviceZone()?.let(::zoneCountry) ?: localeCountry())?.uppercase()?.takeIf { it.length == 2 }
/** The country of the language this device is set to; on many a TV left as it came, English (US) wherever it is. */
expect fun localeCountry(): String?
/** This device's time zone, by its name ("Asia/Singapore"). */
expect fun deviceZone(): String?
/** How far this device's clock is ahead of UTC at [at], in milliseconds (summer time counted). */
expect fun zoneOffsetMs(at: Long): Long

/** Live TV: the channels of the playlists and of the sources with live channels, kept for showing at once. */
class LiveTv(private val store: Store) {
    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    /** What a playlist or source failed with, by its key. */
    val failed: SnapshotStateMap<String, String> = mutableStateMapOf()
    private var job: Job? = null
    /** When the app started, for [LOW_WAIT]. */
    private val born = store.platform.now()
    private var started = false

    /** The person's Jellyfin and Emby servers: their Live TV's channels come by themselves. */
    val servers get() = store.saved.servers.filter { it.kind == ServerKind.Jellyfin || it.kind == ServerKind.Emby }
    /** Each playlist, source and server, by key, with its name. */
    val feeds get() = store.saved.playlists.map { it.url to it.name } + store.liveSources.map { it.id to it.name } + servers.map { it.sourceId to it.shown }
    /** Whether there are channels to show: a server counts once it has some. */
    val any get() = store.saved.playlists.isNotEmpty() || store.liveSources.isNotEmpty() || channels.any { it.title.url.startsWith(JELLYFIN_LIVE) }
    /** The guides' addresses each playlist names, by its address ([m3uGuides]). */
    val listGuides: SnapshotStateMap<String, List<String>> = mutableStateMapOf()
    /** The programme guide of the channels. */
    val guide = LiveGuide(store, this)
    /** Those of the feeds in use. */
    fun shown(all: List<Channel> = channels): List<Channel> { val off = store.prefs.liveOff; val keys = feeds.map { it.first }.toSet(); return all.filter { it.feed !in off && it.feed in keys } }
    /**
     * Home's row: the group chosen for it (Favourites, unless one of the person's own is), all of it in its order; while
     * that has none of the channels there are, the first [LIVE_ROW] of them all, less those taken out.
     */
    fun row(): List<Channel> {
        // A channel in two playlists is in the row once.
        val all = shown().distinctBy { it.title.key }; val p = store.prefs; val by = all.associateBy { it.title.key }
        val kept = rowGroup(p).keys.mapNotNull { by[it] }
        return if (kept.isNotEmpty()) kept else all.filter { it.title.key !in p.liveHidden }.take(LIVE_ROW)
    }
    /**
     * Favourites: the group that is always there, first. It is what was "kept on Home" before ([Prefs.livePinned]), so a
     * row arranged then is the same, and versions before groups read and sync it as they did.
     */
    fun favourites(p: Prefs = store.prefs) = LiveGroup(FAVOURITES, tr("Favourites"), p.livePinned)
    /** Favourites, then the person's own groups. */
    fun allGroups(p: Prefs = store.prefs) = listOf(favourites(p)) + p.liveGroups
    /** The group Home's row shows: the one chosen, while it is there; else Favourites. */
    fun rowGroup(p: Prefs = store.prefs) = p.liveGroups.firstOrNull { it.id == p.liveRowFrom } ?: favourites(p)
    private fun withKeys(p: Prefs, id: String, keys: List<String>) =
        if (id == FAVOURITES) p.copy(livePinned = keys, liveHidden = p.liveHidden - keys.toSet()) else p.copy(liveGroups = p.liveGroups.map { if (it.id == id) it.copy(keys = keys) else it })
    /** Home's row arranged as [keys]: into the group it shows ([out] taken out of the row, should it show the first of them all). */
    fun arrange(keys: List<String>, out: String? = null) { val id = rowGroup().id; store.setPrefs { p -> withKeys(p, id, keys).let { q -> if (out != null) q.copy(liveHidden = q.liveHidden + out) else q } } }

    /** A new group, holding [c] if there is one; its id. */
    fun newGroup(name: String, c: Channel? = null): String {
        val id = "g" + store.platform.now().toString(36) + (0..999).random()
        store.setPrefs { it.copy(liveGroups = it.liveGroups + LiveGroup(id, name.take(40), listOfNotNull(c?.title?.key))) }
        return id
    }
    fun setGroup(id: String, f: (LiveGroup) -> LiveGroup) = store.setPrefs { p ->
        if (id == FAVOURITES) withKeys(p, id, f(favourites(p)).keys) else p.copy(liveGroups = p.liveGroups.map { if (it.id == id) f(it) else it })
    }
    /** [c] put in group [id] (Favourites too), at its end, or taken out of it. */
    fun toggleIn(id: String, c: Channel) { val k = c.title.key; setGroup(id) { g -> g.copy(keys = if (k in g.keys) g.keys - k else g.keys + k) } }
    /** Gone, and Home's row back to Favourites where it showed it. */
    fun deleteGroup(id: String) { if (id != FAVOURITES) store.setPrefs { p -> p.copy(liveGroups = p.liveGroups.filter { it.id != id }, liveRowFrom = if (p.liveRowFrom == id) FAVOURITES else p.liveRowFrom) } }
    /** What a group can do: show on Home (Favourites, instead of one of the person's own), and theirs be renamed or deleted. */
    fun heldGroup(g: LiveGroup, nav: Nav) {
        val onHome = rowGroup().id == g.id; val mine = g.id != FAVOURITES
        val can = listOfNotNull(
            if (!onHome) tr("Show this group on Home") to { store.setPrefs { it.copy(liveRowFrom = g.id, liveHome = true) } } else if (mine) tr("Show Favourites on Home") to { store.setPrefs { it.copy(liveRowFrom = FAVOURITES) } } else null,
            if (mine) tr("Rename") to { nav.naming = Naming(g.id, group = true) } else null,
            if (mine) tr("Delete") to { nav.sheet = Sheet(tr("Delete {1}?", g.name), tr("Only the group goes. Its channels stay in their playlists."), listOf(tr("Keep it") to {}, tr("Delete it") to { deleteGroup(g.id) })) } else null,
        )
        if (can.isNotEmpty()) nav.sheet = Sheet(g.name, counted(g.keys.size, "channel"), can)
    }

    /**
     * Live TV's page: its playlists and sources, the groups of the one chosen (or of them all), and the channels of the group
     * chosen that have [query] in their name. A source's rows are its own words, said in this language, each once rather than
     * once a channel; a playlist's groups stay as written. Away from the screen's thread: it is over a thousand channels.
     */
    fun page(feed: String?, group: String?, query: String, own: LiveGroup? = null): LivePage {
        val all = shown()
        val names = HashMap<Pair<String, String>, String>()
        fun groupOf(c: Channel) = names.getOrPut(c.feed to c.group) { if (c.plays) c.group.ifEmpty { nameOf(c.feed, c.from) } else said(c.group.ifEmpty { c.from }) }
        val from = LinkedHashMap<String, String>(); for (c in all) from.getOrPut(c.feed) { c.from }
        val mine = if (feed == null) all else all.filter { it.feed == feed }
        // One of the person's own groups: its channels in its order, once each, from whichever playlist.
        val kept = own?.let { g -> val by = all.distinctBy { it.title.key }.associateBy { it.title.key }; g.keys.mapNotNull { by[it] } }
        val shown = kept?.filter { query.isEmpty() || it.title.name.contains(query, true) }
            ?: mine.filter { (group == null || groupOf(it) == group) && (query.isEmpty() || it.title.name.contains(query, true)) }
        val sizes = LinkedHashMap<String, Int>(); for (c in mine) groupOf(c).let { sizes[it] = (sizes[it] ?: 0) + 1 }
        val keys = all.mapTo(HashSet()) { it.title.key }
        return LivePage(from.map { (f, by) -> f to flaggedOf(f, by) }, sizes.keys.toList(), shown,
            from.mapValues { (f, by) -> nameOf(f, by) }, all.groupingBy { it.feed }.eachCount(), all.size, sizes.values.toList(),
            allGroups().associate { g -> g.id to g.keys.count { it in keys } }, shown.asSequence().map { it.feed }.distinct().take(2).count() > 1)
    }

    /** What a playlist or source is called, by its key. */
    fun nameOf(feed: String, or: String = feed) = store.saved.playlists.firstOrNull { it.url == feed }?.label ?: store.liveSources.firstOrNull { it.id == feed }?.name ?: servers.firstOrNull { it.sourceId == feed }?.shown ?: or
    /** The same, with a country's flag before it. */
    fun flaggedOf(feed: String, or: String = feed) = store.saved.playlists.firstOrNull { it.url == feed }?.flagged ?: nameOf(feed, or)

    init {
        // Once the app has started: on a new install, the free channels of the country it is in.
        store.scope.launch { while (!store.ready) delay(200); firstCountry() }
    }
    /**
     * On the first start of a new install (nothing added yet, no history), iptv-org's list for the device's country is added,
     * so Live TV has channels without asking. Done once: a note of it is kept, and an install in use is only noted.
     */
    private suspend fun firstCountry() {
        val note = "live-country.txt"
        if (store.platform.read(note) != null) return
        val s = store.saved
        val used = s.installed.isNotEmpty() || s.addons.isNotEmpty() || s.history.isNotEmpty() || s.library.isNotEmpty() || s.playlists.isNotEmpty() || s.servers.isNotEmpty() || s.repos.isNotEmpty()
        val code = deviceCountry()?.uppercase()?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        if (used || code == null) { store.platform.write(note, "-"); return }
        val iptv = if (code == "GB") "UK" else code
        val url = IPTV_ORG + iptv.lowercase() + ".m3u"
        val text = try { store.platform.fetch(url) } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            // None for that country: nothing to add. Anything else (no connection): asked again at the next start.
            if ("404" in (t.message ?: "")) store.platform.write(note, code); return
        }
        val found = withContext(Dispatchers.Default) { parseM3u(text, url, countryName(code, "en") ?: code) }
        if (found.isNotEmpty() && store.saved.playlists.none { it.url == url }) { store.setPlaylists { it + Playlist(url, countryName(code, "en") ?: code) }; load() }
        store.platform.write(note, code)
    }

    /** iptv-org's countries, once asked for; kept for the next time. */
    var countries by mutableStateOf<List<Country>>(emptyList()); private set
    suspend fun loadCountries() {
        if (countries.isNotEmpty()) return
        countries = withContext(Dispatchers.Default) { store.platform.read("countries.json")?.let { runCatching { liveJson.decodeFromString<List<Country>>(it) }.getOrNull() }.orEmpty() }
        val text = runCatching { store.platform.fetch("https://iptv-org.github.io/api/countries.json") }.getOrNull() ?: return
        val got = withContext(Dispatchers.Default) { runCatching { liveJson.decodeFromString<List<Country>>(text) }.getOrNull().orEmpty().filter { it.code.length == 2 } }
        if (got.isNotEmpty()) { countries = got; withContext(Dispatchers.Default) { store.platform.write("countries.json", liveJson.encodeToString(got)) } }
    }
    /** A country's free channels, added; what is said is how many, or that it has none. */
    suspend fun addCountry(c: Country): String {
        val said = add(c.url, c.name)
        return if (store.saved.playlists.any { it.url == c.url }) said else tr("No free channels for {1}", countryCalled(c.code, c.name))
    }

    fun start() { if (!started) { started = true; load() } }
    fun load() {
        job?.cancel()
        job = store.scope.launch {
            // A device short of memory doesn't take back more than it would have kept (a Mi Box 4's of 24,761 channels, from
            // before it kept fewer, filled its memory).
            if (channels.isEmpty()) channels = withContext(Dispatchers.Default) { store.platform.read("live.json")?.let { runCatching { liveJson.decodeFromString<List<Channel>>(it) }.getOrNull() }.orEmpty() }
                .let { if (store.platform.lowMemory && it.size > LOW_KEPT) emptyList() else it }
            val lists = store.saved.playlists; val sources = store.liveSources; val servers = servers
            if (lists.isEmpty() && sources.isEmpty() && servers.isEmpty()) return@launch
            // A device short of memory fetches them once the app has been up a while: a Mi Box 4 with 190 playlists went down
            // each time 13 to 20 s in, as they came beside sync's extensions and Home's first rows.
            if (store.platform.lowMemory) (born + LOW_WAIT - store.platform.now()).takeIf { it > 0 }?.let { delay(it) }
            loading = true
            try {
                // Each shows as it comes, in the order of the feeds: one slow source (an extension that never answers on this
                // device) doesn't keep the playlists' channels back, and is given up on after a while. One that failed keeps what it had.
                val order = (lists.map { it.url } + sources.map { it.id } + servers.map { it.sourceId })
                val by = HashMap(channels.filter { it.feed in order }.groupBy { it.feed })
                // A device short of memory puts them together at most every 3 s: a Mi Box 4 with 190 playlists made its 24,000
                // channels again after each one, and Home's Live TV row with them.
                var shownAt = 0L
                fun show(now: Boolean = false) {
                    val t = store.platform.now()
                    if (!now && store.platform.lowMemory && t - shownAt < 3_000) return
                    shownAt = t; channels = order.flatMap { by[it].orEmpty() }
                }
                show(true)
                // A device short of memory holds [LOW_KEPT] channels at most, the first playlists' in the person's order: a Mi Box 4
                // with 190 playlists had 24,383 in its Java memory, and with sync taking in 290 extensions beside them it was full
                // and stopped answering. Those after are not fetched (it says so beside them); one turned off isn't, so leaves room.
                var room = if (store.platform.lowMemory) LOW_KEPT else Int.MAX_VALUE
                val full = tr("This device keeps up to {1} channels", LOW_KEPT)
                suspend fun take(key: String, name: String, ask: suspend () -> List<Channel>) {
                    if (room <= 0) { by.remove(key); failed[key] = full; show(); return }
                    try { val got = ask().let { if (it.size > room) it.take(room) else it }; by[key] = got; room -= got.size; failed.remove(key) }
                    catch (e: CancellationException) { currentCoroutineContext().ensureActive(); failed[key] = tr("Could not load {1}", name) }
                    catch (t: Throwable) { failed[key] = t.message ?: tr("Could not load {1}", name) }
                    show()
                }
                // A box short of memory (a Mi Box 4 of 2 GB, its Java's 224 MB full on Home) asks one at a time: each playlist read
                // whole and each source's extension loaded, all at once, came to more than it has.
                val one = if (store.platform.lowMemory) kotlinx.coroutines.sync.Semaphore(1) else null
                suspend fun turn(f: suspend () -> Unit) { if (one != null) one.withPermit { f() } else f() }
                coroutineScope {
                    val off = if (store.platform.lowMemory) store.prefs.liveOff else emptySet()
                    for (p in lists) if (p.url in off) by.remove(p.url) else launch { turn { take(p.url, p.name) { channelsOf(p) } } }
                    for (s in sources) launch { turn { take(s.id, s.name) { withTimeout(SOURCE_WAIT) { store.liveChannels(s).map { (g, t) -> Channel(t, g, s.id, s.name) } } } } }
                    // A server's Live TV: one without it (or that can't be reached and never had any) says nothing.
                    for (s in servers) launch { turn {
                        val had = by[s.sourceId].orEmpty().isNotEmpty()
                        try { by[s.sourceId] = withTimeout(SOURCE_WAIT) { (store.library.shelf(s) as? JellyfinShelf)?.liveChannels().orEmpty() }; failed.remove(s.sourceId) }
                        catch (e: CancellationException) { currentCoroutineContext().ensureActive(); if (had) failed[s.sourceId] = tr("Could not load {1}", s.shown) }
                        catch (t: Throwable) { if (had) failed[s.sourceId] = t.message ?: tr("Could not load {1}", s.shown) }
                        show()
                    } }
                }
                show(true)
                val fresh = channels
                // Kept for the next start as one text: there, too many for its memory are not kept (they are asked for again).
                withContext(Dispatchers.Default) { store.platform.write("live.json", if (store.platform.lowMemory && fresh.size > LOW_KEPT) "" else liveJson.encodeToString(fresh)) }
            } finally { loading = false }
            guide.load()
        }
    }

    private suspend fun channelsOf(p: Playlist): List<Channel> {
        val text = if (p.kept) store.platform.read(p.url.removePrefix(KEPT)) ?: throw EngineError(tr("That isn't a playlist")) else store.platform.fetch(p.url)
        listGuides[p.url] = m3uGuides(text)
        return withContext(Dispatchers.Default) { parseM3u(text, p.url, p.name) }
    }

    /** A playlist by its address: looked at first, kept only where it has channels. */
    suspend fun add(url: String, called: String? = null): String {
        val u = url.trim()
        if (!Regex("^https?://.+", RegexOption.IGNORE_CASE).matches(u)) return tr("That isn't an address. It begins with http:// or https://")
        if (store.saved.playlists.any { it.url == u }) return tr("It's already there")
        val name = called ?: nameOfAddress(u)
        val found = try { channelsOf(Playlist(u, name)) } catch (e: CancellationException) { throw e } catch (t: Throwable) { return t.message ?: tr("That isn't a playlist") }
        if (found.isEmpty()) return tr("That isn't a playlist")
        store.setPlaylists { it + Playlist(u, name) }
        load()
        return counted(found.size, "channel")
    }

    /** A playlist from a file, kept here. */
    suspend fun addFile(text: String): String {
        val name = tr("Playlist") + " " + (store.saved.playlists.count { it.kept } + 1)
        val file = "playlist-${text.hashCode().toUInt().toString(16)}.m3u"
        val found = withContext(Dispatchers.Default) { parseM3u(text, KEPT + file, name) }
        if (found.isEmpty()) return tr("That isn't a playlist")
        if (store.saved.playlists.any { it.url == KEPT + file }) return tr("It's already there")
        store.platform.write(file, text)
        store.setPlaylists { it + Playlist(KEPT + file, name) }
        load()
        return counted(found.size, "channel")
    }

    fun remove(p: Playlist) {
        store.setPlaylists { l -> l.filter { it.url != p.url } }
        channels = channels.filter { it.feed != p.url }; failed.remove(p.url)
        if (p.kept) store.scope.launch { runCatching { store.platform.write(p.url.removePrefix(KEPT), "") } }
    }

    /** What a channel does: a playlist's plays at once, a source's opens its page. */
    fun open(c: Channel, nav: Nav) {
        val t = c.title
        if (c.plays) nav.push(Screen.Play(t, listOf(Episode(t.name, null, null, t.url, null, null, null)), 0, 0))
        else nav.push(Screen.DetailsOf(t))
    }

    /** Held on Live TV's page: played, in Favourites or out, put in the person's groups. (Home's row is arranged where it is.) */
    fun held(c: Channel, nav: Nav) {
        val fav = c.title.key in store.prefs.livePinned
        val shows = if (store.prefs.liveGuide) guide.shows[c.title.key].orEmpty() else emptyList()
        nav.sheet = Sheet(c.title.name, nameOf(c.feed, c.from), listOfNotNull(
            tr("Play") to { open(c, nav) },
            (if (fav) tr("Remove from Favourites") else tr("Add to Favourites")) to { toggleIn(FAVOURITES, c) },
            tr("Add to a group") to { nav.groupFor = c },
            if (shows.isNotEmpty()) tr("Today on {1}", c.title.name) to { today(c, nav) } else null,
            // A server's channels have the server's own guide; the others' is chosen among the guides there are.
            if (store.prefs.liveGuide && !c.title.url.startsWith(JELLYFIN_LIVE) && guide.channels.isNotEmpty()) tr("Choose its guide") to { nav.push(Screen.LiveGuidePick(c)) } else null,
        ))
    }
    /** What [c] shows from now on, each line playing it. */
    fun today(c: Channel, nav: Nav) {
        val now = store.platform.now()
        val left = guide.shows[c.title.key].orEmpty().filter { it.end > now }.take(24)
        nav.sheet = Sheet(tr("Today on {1}", c.title.name), null, left.map { p -> (clockText(p.start) + "  " + p.name + (p.episode?.let { "  ·  $it" } ?: "")) to { open(c, nav) } })
    }
}

/** A channel: its logo whole on a square, its name below. */
@Composable
fun ChannelTile(c: Channel, size: Dp, modifier: Modifier = Modifier, pinned: Boolean = false, ring: Boolean = false, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, /** The playlist it is from, small under its name, where the channels shown come from more than one. */ from: String? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // Round where the person chose it (Settings, Live TV): the logo kept inside the circle, the name under it centred.
    val round = LocalStore.current.prefs.liveRound
    val shape = if (round) CircleShape else RoundedCornerShape(18.dp); val corner = if (round) size / 2 else 18.dp
    // Under the mouse or a remote it grows a little, as a poster does; not the one being moved, which is lifted already.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }
    Column(modifier.width(size)) {
        Box(Modifier.pressable(corner, onFocus = onFocus, onLong = onLong, grows = !ring, grown = grown, onClick = onClick).size(size).background(Ink.raised, shape).border(if (ring) 2.dp else 1.dp, if (ring) Ink.pandan else Ink.line.copy(alpha = .6f), shape), Alignment.Center) {
            val logo = c.title.poster
            var failed by remember(logo) { mutableStateOf(logo == null) }
            val context = coil3.compose.LocalPlatformContext.current
            val request = remember(logo) { logo?.let { coil3.request.ImageRequest.Builder(context).poster(if (c.title.source == LIVE && c.title.posterHeaders == null) c.title.copy(posterHeaders = logoHeaders) else c.title, it).build() } }
            if (!failed) AsyncImage(request, null, Modifier.fillMaxSize().padding(size * if (round) .22f else .16f), contentScale = ContentScale.Fit, onError = { failed = true })
            else Txt(c.title.name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, type.title.copy(color = Ink.mute))
            // In Favourites: a small heart in its corner.
            if (pinned) Icon(Icons.heart, 13.dp, Ink.chili, Modifier.align(Alignment.TopEnd).padding(if (round) size * .12f else 7.dp))
        }
        Column(Modifier.fillMaxWidth().graphicsLayer { translationY = grown.value * (size.toPx() * .03f + 4.dp.toPx()) }.padding(top = 8.dp, start = 2.dp, end = 2.dp)) {
            val centred = androidx.compose.ui.text.style.TextAlign.Center
            Txt(c.title.name, if (round) type.small.copy(textAlign = centred) else type.small, Modifier.fillMaxWidth())
            if (from != null) Txt(from, type.small.copy(color = Ink.mute.copy(alpha = .8f), fontWeight = FontWeight.Normal, fontSize = (type.small.fontSize.value - 1).sp, textAlign = if (round) centred else androidx.compose.ui.text.style.TextAlign.Start), Modifier.fillMaxWidth().padding(top = 1.dp))
            // What is on now, where there is a guide.
            TileNow(c, round)
        }
    }
}

/** The red mark that says it is on now. */
@Composable
fun LiveMark() {
    val type = LocalType.current
    Row(Modifier.background(Color(0xFFE5383B), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(Color.White, CircleShape))
        Txt(tr("Live").uppercase(), type.small.copy(color = Color.White, fontWeight = FontWeight.Bold))
    }
}

/** Live TV's row on Home: what is pinned first, then the rest, and View more for them all. */
@Composable
fun LiveRow(nav: Nav, edge: Dp, first: FocusRequester? = null) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    val row = remember(live.channels, store.prefs.liveOff, store.prefs.livePinned, store.prefs.liveHidden, store.prefs.liveGroups, store.prefs.liveRowFrom, store.saved.playlists, store.homeSources) { live.row() }
    // One of the person's own groups in the row: its name for the row's. (No heart on Favourites here: the row is a group's, all alike.)
    val group = live.rowGroup().takeIf { g -> g.id != FAVOURITES && row.any { it.title.key in g.keys } }
    if (row.isEmpty() && !(live.loading && live.channels.isEmpty())) return
    val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
    // Held, the row is arranged as a television's home is: the one held lifts, and goes where it is dragged or the arrows take it (Arrange.kt).
    val along = rememberAheadState()
    val arr = rememberRowArranging(along, size, 14.dp, { row.map { it.title.key } }) { live.arrange(it) }
    val moving = arr.moving
    val shown = arr.shown(row) { it.title.key }
    fun done() = arr.done()
    fun takeOff() { val k = moving ?: return; arr.without(k); live.arrange(arr.order, k) }
    val minute = if (live.guide.any) rememberMinute() else 0L
    CompositionLocalProvider(LocalMinute provides minute) { Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Icons.tv, 22.dp)
            // A group's row is called by its name.
            Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(group?.name ?: tr("Live TV"), type.row, Modifier.weight(1f, fill = false), 1); LiveMark() }
            if (moving == null) Row(Modifier.pressable(16.dp) { nav.push(Screen.LiveChannels()) }.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        // Arranging: its own line, so a phone's narrow header keeps Done in reach.
        if (moving != null) {
            val round = RoundedCornerShape(18.dp)
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (wide) Button(tr("Take off Home"), Icons.close) { takeOff() } else Box(Modifier.pressable(18.dp) { takeOff() }.size(36.dp).background(Ink.raised, round), Alignment.Center) { Icon(Icons.close, 16.dp) }
                Spacer(Modifier.weight(1f))
                Button(tr("Done"), Icons.check, Look.Primary) { done() }
            }
            Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 2)
        }
        if (shown.isEmpty()) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 4) { Bone(Modifier.size(size), if (store.prefs.liveRound) size / 2 else 18.dp) } }
        else Sideways(along, size / 2 + 8.dp) { Margins(edge, edge) { LazyRow(Modifier.focusRestorer(first ?: FocusRequester.Default).focusGroup(), along, PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(shown.size, key = { shown[it].title.key }, contentType = { 0 }) { i ->
                val c = shown[i]; val me = c.title.key == moving
                val look = arranged(arr, c.title.key, row)
                Box(look) {
                    ChannelTile(c, size, if (i == 0 && first != null && moving == null) Modifier.focusRequester(first) else Modifier, ring = me,
                        onLong = { arr.hold(c.title.key) }) { if (moving == null) live.open(c, nav) else if (me) done() else arr.moving = c.title.key }
                    // Over it: the arrows that move it, beside it as a television's home has them.
                    ArrangeArrows(arr, c.title.key, -(14.dp))
                }
            }
        } } }
    } }
}

/**
 * Every channel: by group, and found by name. On a computer or a TV wide enough, where they come from is a list beside them
 * (All channels, then each playlist and source with its flag and how many channels it has), with the free channels by country
 * and Live TV's settings under it; on a phone, and in a narrow window, they are chips after the groups.
 */
@Composable
fun LiveScreen(s: Screen.LiveChannels, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    LaunchedEffect(Unit) { live.start() }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val query = s.query.text.toString().trim()
    // Worked out away from the screen's thread: a country's playlist is over a thousand channels (the US's 1,500), and sorting
    // them there, again as each feed came, held the page on a phone or a TV box. What was shown stays until the new one is ready.
    val feed = s.feed; val group = s.group
    // The person's own groups; one gone (deleted on another device) is let go of.
    val mine = live.allGroups(); val own = mine.firstOrNull { it.id == s.own }
    LaunchedEffect(own) { if (own == null) s.own = null }
    val page by produceState<LivePage?>(null, live.channels, store.prefs.liveOff, store.saved.playlists, store.homeSources, Lang.code, Labels.called, feed, group, query, own, store.prefs.livePinned, store.prefs.liveGroups) {
        value = withContext(Dispatchers.Default) { live.page(feed, group, query, own) }
    }
    val feeds = page?.feeds.orEmpty(); val groups = page?.groups.orEmpty(); val shown = page?.shown.orEmpty()
    // The guide: offered once there is one for some channel; read again as the page opens, should it be old.
    val guided = live.guide.any
    LaunchedEffect(Unit) { if (live.channels.isNotEmpty()) live.guide.load() }
    val showGuide = guided && s.guide
    val minute = if (guided) rememberMinute() else 0L
    CompositionLocalProvider(LocalMinute provides minute) { BoxWithConstraints(Modifier.fillMaxSize().ground()) {
        // Beside each other where there is room for the list and four channels across.
        val split = wide && maxWidth >= 760.dp
        val edge = if (wide) 56.dp else 20.dp
        val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
        val grid = remember { FocusRequester() }
        // The line of the list chosen, where a remote's Left from the channels' first column goes.
        val chosen = remember { FocusRequester() }
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        val toList = if (Lang.rtl) Key.DirectionRight else Key.DirectionLeft
        val toListWay = if (Lang.rtl) androidx.compose.ui.focus.FocusDirection.Right else androidx.compose.ui.focus.FocusDirection.Left
        // Where the channels' side begins and ends: beside the list, a little in from it, for the rings of what is lit.
        val start = if (split) 8.dp else edge
        @Composable fun FindOnly(modifier: Modifier) =
            Field(s.query, tr("Find a channel"), modifier.fillMaxWidth().focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {}
        // Channels | Guide, where there is a guide: beside the search where there is room, else over it.
        @Composable fun Choice(modifier: Modifier) = SlidingChoice(listOf(tr("TV channels"), tr("Guide")), if (showGuide) 1 else 0, modifier, height = 44.dp, ground = Ink.raised, fill = !wide) { s.guide = it == 1 }
        @Composable fun Find(modifier: Modifier) {
            if (!guided) FindOnly(modifier)
            else if (wide) Row(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Choice(Modifier); Box(Modifier.weight(1f)) { FindOnly(Modifier) } }
            else Column(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { Choice(Modifier.fillMaxWidth()); FindOnly(Modifier) }
        }
        // The guide of the channels shown: a grid where there is room, a list on a phone.
        @Composable fun ColumnScope.Guide() { Box(Modifier.weight(1f).fillMaxWidth()) { if (wide) GuideGrid(shown, nav, start, edge) else GuideList(shown, nav, edge) } }
        // All, Favourites and the person's own groups (held: shown on Home, renamed, deleted), a new one; on a phone each playlist and source too.
        // A group can hold channels of any of them, so it is chosen here rather than among a playlist's groups.
        @Composable fun Groups() = Margins(start, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.padding(top = 12.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(start = start, end = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = " all") { Chip(tr("All"), own == null && (split || s.feed == null)) { if (!split) s.feed = null; s.group = null; s.own = null } }
            items(mine.size, key = { "own " + mine[it].id }) { i -> val g = mine[i]
                // Favourites a heart (red), the person's own a folder.
                Chip(g.name, own?.id == g.id, onLong = { live.heldGroup(g, nav) }, icon = if (g.id == FAVOURITES) Icons.heart else Icons.folder, iconTint = if (g.id == FAVOURITES) Ink.chili else null, count = page?.owned?.get(g.id)) { s.own = if (own?.id == g.id) null else g.id; s.feed = null; s.group = null } }
            item(key = " new") { Chip(tr("New group"), false, icon = Icons.plus) { nav.naming = Naming(group = true) } }
            if (!split && feeds.size > 1) items(feeds.size, key = { "feed " + feeds[it].first }) { i -> val (key, name) = feeds[i]
                Chip(name, s.feed == key && own == null, count = page?.counts?.get(key)) { s.feed = if (s.feed == key && own == null) null else key; s.group = null; s.own = null } }
        } }
        // The groups of the playlist chosen (or of them all); none while one of the person's own is.
        @Composable fun Kinds() { if (own == null && groups.size > 1) { val drag = rememberLazyListState(); Margins(start, edge) { LazyRow(Modifier.padding(top = 10.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(start = start, end = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Chip(tr("All"), s.group == null) { s.group = null } }
            items(groups.size) { i -> Chip(groups[i], s.group == groups[i], count = page?.sizes?.getOrNull(i)) { s.group = if (s.group == groups[i]) null else groups[i] } }
        } } } }
        // What is shown, and how many.
        @Composable fun Heading() { if (shown.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(start = start + 2.dp, end = edge, top = 18.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(2.dp)) {
            Txt(own?.name ?: group ?: feed?.let { page?.names?.get(it) ?: live.nameOf(it) } ?: tr("All channels"), type.row, Modifier.alignByBaseline(), 2)
            Txt(counted(shown.size, "channel"), type.small.copy(fontWeight = FontWeight.Normal, fontSize = 12.5.sp), Modifier.alignByBaseline())
            if (split) Txt(tr("Hold one to add it to Favourites or a group"), type.small.copy(fontWeight = FontWeight.Normal, fontSize = 12.5.sp), Modifier.alignByBaseline(), 2)
        } }
        @Composable fun ColumnScope.Channels() {
            if (shown.isEmpty()) {
                if (live.loading || page == null) Row(Modifier.padding(start, 24.dp, edge, 0.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(size), if (store.prefs.liveRound) size / 2 else 18.dp) } }
                else if (own != null && own.keys.isEmpty()) Txt(tr("Hold a channel to add it to this group."), type.body, Modifier.padding(start, 24.dp, edge, 0.dp), 3)
                else Txt(tr("Nothing matches."), type.body, Modifier.padding(start, 24.dp, edge, 0.dp))
            }
            else Margins(14.dp, 70.dp) { val barred = rememberAheadGrid(); var lit by remember { mutableIntStateOf(0) }; LazyVerticalGrid(GridCells.Adaptive(size), Modifier.weight(1f).fillMaxWidth().focusRequester(grid).focusRestorer().focusGroup().onPreviewKeyEvent { e ->
                // Up from the first row to the chips above, which the grid doesn't let a remote out to by itself; Left (beside the list)
                // from the first column to the line chosen in the list (the nearest line, where that one isn't drawn).
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.DirectionUp) focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)
                else if (split && e.key == toList) (barred.layoutInfo.visibleItemsInfo.firstOrNull { it.index == lit }?.column == 0 && runCatching { chosen.requestFocus() }.getOrDefault(false)) || focus.moveFocus(toListWay)
                else false
            }.scrollBar(barred), barred, PaddingValues(start, 12.dp, edge, 60.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                val mixed = page?.mixed == true && feed == null; val names = page?.names.orEmpty()
                items(shown.size, key = { shown[it].feed + "|" + shown[it].title.key }, contentType = { 0 }) { i ->
                    val c = shown[i]
                    // As wide as its column: the columns are at least [size], and a tile of [size] in a wider one left a gap beside it.
                    BoxWithConstraints { ChannelTile(c, maxWidth, pinned = c.title.key in store.prefs.livePinned, onFocus = { lit = i }, onLong = { live.held(c, nav) }, from = if (mixed) names[c.feed] ?: live.nameOf(c.feed, c.from) else null) { live.open(c, nav) } }
                }
            } }
        }
        if (!live.any) Column(Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
            Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageName(tr("Live TV"), nav) }; LiveMark() }
            Column(Modifier.padding(edge, 30.dp), Arrangement.spacedBy(16.dp)) {
                Txt(tr("Add a playlist (.m3u), or an extension or add-on with live channels."), type.body, maxLines = 3)
                Button(tr("Live TV settings"), Icons.settings, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.Setting(Part.Live)) }
            }
        }
        else if (!split) Column(Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
            Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageName(tr("Live TV"), nav) }; LiveMark() }
            Find(Modifier.padding(start = edge, end = edge, top = 14.dp))
            Groups(); if (showGuide) Guide() else { Kinds(); Heading(); Channels() }
        }
        else Row(Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp), Arrangement.spacedBy(20.dp)) {
            // Where they come from: a remote's Right goes back to the channels (where it was in them), as Left from their first column comes here.
            val across = if (Lang.rtl) Key.DirectionLeft else Key.DirectionRight
            Margins(20.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); androidx.compose.foundation.lazy.LazyColumn(Modifier.width(280.dp + edge).fillMaxHeight().focusGroup()
                .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == across && shown.isNotEmpty() && runCatching { grid.requestFocus() }.getOrDefault(false) },
                barred, PaddingValues(start = edge, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                item { Row(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f, fill = false)) { PageName(tr("Live TV"), nav) }; LiveMark() } }
                item { GroupName(tr("Where they come from"), Modifier.padding(bottom = 6.dp)) }
                val all = listOf<String?>(null) + feeds.map { it.first }
                items(all.size, key = { "feed " + (all[it] ?: " all") }) { i -> val key = all[i]
                    val end = if (all.size == 1) End.Only else when (i) { 0 -> End.First; all.lastIndex -> End.Last; else -> End.Middle }
                    Box(Modifier.overNeighboursWhenLit().parted(i > 0, 58.dp)) { CompositionLocalProvider(LocalEnd provides end) {
                        val on = own == null && s.feed == key
                        // Where Left from the channels lands: the one chosen, else All channels.
                        val lands = if (on || (key == null && own != null)) Modifier.focusRequester(chosen) else Modifier
                        if (key == null) FeedLine(tr("All channels"), page?.total, on, { FeedMark(Icons.tv, null) }, lands) { s.feed = null; s.group = null; s.own = null }
                        else {
                            val source = store.liveSources.any { it.id == key }; val server = live.servers.any { it.sourceId == key }
                            FeedLine(page?.names?.get(key) ?: live.nameOf(key), page?.counts?.get(key), on, { FeedMark(if (server) Icons.server else if (source) Icons.puzzle else Icons.musicNote, iptvCountry(key)?.let(::flagOf)) }, lands) { s.feed = key; s.group = null; s.own = null }
                        }
                    } }
                }
                item { Spacer(Modifier.height(12.dp)) }
                item { QuietButton(tr("Free channels by country"), Icons.plus, Modifier.padding(bottom = 8.dp)) { nav.push(Screen.LiveCountries()) } }
                item { QuietButton(tr("Live TV settings"), Icons.settings) { nav.push(Screen.Setting(Part.Live)) } }
            } }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Find(Modifier.padding(start = start, end = edge, top = 4.dp))
                Groups(); if (showGuide) Guide() else { Kinds(); Heading(); Channels() }
            }
        }
    } }
}

/** One of the places channels come from, in the list beside them: its mark, its name and how many it has; the one chosen in the accent. */
@Composable
private fun FeedLine(name: String, count: Int?, on: Boolean, mark: @Composable () -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val end = LocalEnd.current
    val shape = end?.shape ?: RoundedCornerShape(14.dp)
    Row(modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(Ink.raised, shape).then(if (on) Modifier.background(Ink.pandan.copy(alpha = .1f), shape) else Modifier).padding(horizontal = 14.dp, vertical = 11.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        mark()
        Txt(name, settingName(type).copy(color = if (on) Ink.pandan else Ink.ivory, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 2)
        if (count != null) Txt(count.toString(), type.small.copy(color = if (on) Ink.pandan.copy(alpha = .8f) else Ink.mute))
    }
}

/** A country's flag, or the mark of a playlist or a source, on a small square. */
@Composable
private fun FeedMark(icon: androidx.compose.ui.graphics.vector.ImageVector, flag: String?) =
    Box(Modifier.size(30.dp).background(Ink.ivory.copy(alpha = .07f), RoundedCornerShape(9.dp)), Alignment.Center) {
        if (!flag.isNullOrEmpty()) Txt(flag, LocalType.current.label.copy(fontSize = 16.sp)) else Icon(icon, 16.dp, Ink.ivory)
    }

/** A way elsewhere that stays quiet under the list: a dashed edge, its words grey. */
@Composable
private fun QuietButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val line = Ink.line
    Row(modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).drawBehind {
        drawRoundRect(line, cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
    }.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(icon, 15.dp, Ink.mute); Txt(text, type.small.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), Modifier.weight(1f), 2)
    }
}

/** iptv-org's free channels, a country at a time: added to Live TV, or taken out, with a touch. */
@Composable
fun LiveCountriesScreen(s: Screen.LiveCountries, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live; val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(Unit) { live.loadCountries() }
    val added = store.saved.playlists.map { it.url }.toSet()
    val query = s.query.text.toString().trim()
    // In the app's language, by that name; those added first.
    val named = remember(live.countries, Lang.code) { live.countries.map { it to countryCalled(it.code, it.name) }.sortedBy { it.second.lowercase() } }
    val shown = remember(named, query, added) { named.filter { (c, n) -> query.isEmpty() || n.contains(query, true) || c.name.contains(query, true) || c.code.equals(query, true) }.sortedBy { (c, _) -> c.url !in added } }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = androidx.compose.foundation.lazy.rememberLazyListState(); androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column { PageName(tr("Free channels by country"), nav); Txt(tr("Public lists of free channels, from iptv-org. Some may not play where you are."), type.body, Modifier.padding(top = 8.dp, bottom = 10.dp), 3) } }
        item { Field(s.query, tr("Find a country"), Modifier.fillMaxWidth().padding(bottom = 6.dp).focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {} }
        if (live.countries.isEmpty()) item { Row(Modifier.padding(top = 20.dp), Arrangement.Center) { Busy() } }
        else if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body, Modifier.padding(top = 14.dp)) }
        items(shown.size, key = { shown[it].first.code }) { i ->
            val (c, name) = shown[i]; val on = c.url in added; val going = busy[c.code] == true
            Pick((c.flag + "  " + name).trim(), on, value = if (going) tr("Checking") else if (on) tr("Added") else null, icon = if (on) Icons.check else Icons.plus) {
                if (going) return@Pick
                if (on) store.saved.playlists.firstOrNull { it.url == c.url }?.let { live.remove(it) }
                else scope.launch { busy[c.code] = true; try { store.notice = live.addCountry(c) } finally { busy.remove(c.code) } }
            }
        }
    } } }
}

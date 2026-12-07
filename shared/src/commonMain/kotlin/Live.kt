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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Channels of the person's playlists: played as an address is, with what the playlist says to ask with. */
const val LIVE = "live/Playlist"
/** How many channels Live TV's row on Home has; View more has them all. */
const val LIVE_ROW = 15
internal const val KEPT = "kept:"
/** Playlists' logos are mostly on Wikimedia, which turns away Java's own name for itself: they are asked for by the app's. */
private val logoHeaders = mapOf("User-Agent" to "StreamLah (https://github.com/Latrixz/streamlah)")

/** A playlist (.m3u) of live channels: an address, or a file kept here ("kept:" and its name). */
@Serializable @Immutable data class Playlist(val url: String, val name: String) { val kept get() = url.startsWith(KEPT) }

/** A live channel; [feed] is the playlist's address or the source's id it came from, [from] what that is called. */
@Serializable @Immutable data class Channel(val title: Title, val group: String = "", val feed: String, val from: String)

private val liveJson = Json { ignoreUnknownKeys = true }

/** A playlist's channels. #EXTINF's tvg-logo and group-title, #EXTGRP, VLC's and Kodi's ways of giving a referer and user agent. */
fun parseM3u(text: String, feed: String, from: String): List<Channel> {
    val out = ArrayList<Channel>()
    var name: String? = null; var logo: String? = null; var group = ""; var headers = LinkedHashMap<String, String>()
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
                if (Regex("^(https?|rtmp|rtsp|udp)://.+", RegexOption.IGNORE_CASE).matches(url)) {
                    val referer = headers.remove("Referer")
                    val t = Title(name?.ifBlank { null } ?: nameOfAddress(url), directData(url, referer, headers.toMap(), liveKind(url)), LIVE, logo, null, "Live")
                    out += Channel(t, group.takeIf { !it.equals("undefined", true) }.orEmpty(), feed, from)
                }
                name = null; logo = null; group = ""; headers = LinkedHashMap()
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
/** The country this device is set to, in two letters; null where it doesn't say. */
expect fun deviceCountry(): String?

/** Live TV: the channels of the playlists and of the sources with live channels, kept for showing at once. */
class LiveTv(private val store: Store) {
    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    /** What a playlist or source failed with, by its key. */
    val failed: SnapshotStateMap<String, String> = mutableStateMapOf()
    private var job: Job? = null
    private var started = false

    /** Each playlist and source, by key, with its name and whether it is used. */
    val feeds get() = store.saved.playlists.map { it.url to it.name } + store.liveSources.map { it.id to it.name }
    val any get() = store.saved.playlists.isNotEmpty() || store.liveSources.isNotEmpty()
    /** Those of the feeds in use. */
    fun shown(all: List<Channel> = channels): List<Channel> { val off = store.prefs.liveOff; val keys = feeds.map { it.first }.toSet(); return all.filter { it.feed !in off && it.feed in keys } }
    /** Home's row: the channels kept there, in their order; until there are any, the first [LIVE_ROW] of them all. */
    fun row(): List<Channel> {
        // A channel in two playlists is in the row once.
        val all = shown().distinctBy { it.title.key }; val p = store.prefs; val by = all.associateBy { it.title.key }
        val kept = p.livePinned.mapNotNull { by[it] }
        return if (kept.isNotEmpty()) kept else all.filter { it.title.key !in p.liveHidden }.take(LIVE_ROW)
    }

    /** What a playlist or source is called, by its key. */
    fun nameOf(feed: String, or: String = feed) = store.saved.playlists.firstOrNull { it.url == feed }?.label ?: store.liveSources.firstOrNull { it.id == feed }?.name ?: or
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
            if (channels.isEmpty()) channels = withContext(Dispatchers.Default) { store.platform.read("live.json")?.let { runCatching { liveJson.decodeFromString<List<Channel>>(it) }.getOrNull() }.orEmpty() }
            val lists = store.saved.playlists; val sources = store.liveSources
            if (lists.isEmpty() && sources.isEmpty()) return@launch
            loading = true
            try {
                val got = coroutineScope {
                    lists.map { p -> async { p.url to runCatching { channelsOf(p) } } } + sources.map { s -> async { s.id to runCatching { store.liveChannels(s).map { (g, t) -> Channel(t, g, s.id, s.name) } } } }
                }.awaitAll()
                // One that failed keeps what it had.
                val fresh = got.flatMap { (key, r) ->
                    r.exceptionOrNull()?.let { if (it is CancellationException) throw it; failed[key] = it.message ?: tr("Could not load {1}", key); channels.filter { c -> c.feed == key } }
                        ?: r.getOrThrow().also { failed.remove(key) }
                }
                channels = fresh
                withContext(Dispatchers.Default) { store.platform.write("live.json", liveJson.encodeToString(fresh)) }
            } finally { loading = false }
        }
    }

    private suspend fun channelsOf(p: Playlist): List<Channel> {
        val text = if (p.kept) store.platform.read(p.url.removePrefix(KEPT)) ?: throw EngineError(tr("That isn't a playlist")) else store.platform.fetch(p.url)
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
        if (t.source == LIVE) nav.push(Screen.Play(t, listOf(Episode(t.name, null, null, t.url, null, null, null)), 0, 0))
        else nav.push(Screen.DetailsOf(t))
    }

    /** Held: what it can do in the row on Home. */
    fun held(c: Channel, nav: Nav) {
        val key = c.title.key; val p = store.prefs; val pins = p.livePinned.ifEmpty { row().map { it.title.key } }; val at = pins.indexOf(key)
        fun pin(l: List<String>) = store.setPrefs { it.copy(livePinned = l.take(LIVE_ROW), liveHidden = it.liveHidden - key) }
        fun moved(by: Int) = pins.toMutableList().also { l -> l.removeAt(at); l.add((at + by).coerceIn(0, l.size), key) }
        nav.sheet = Sheet(c.title.name, nameOf(c.feed, c.from), listOfNotNull(
            tr("Play") to { open(c, nav) },
            if (at != 0) tr("Put first on Home") to { pin(listOf(key) + (pins - key)) } else null,
            if (at > 0) tr("Move earlier") to { pin(moved(-1)) } else null,
            if (at in 0 until pins.lastIndex) tr("Move later") to { pin(moved(1)) } else null,
            if (at < 0 && pins.size < LIVE_ROW) tr("Keep on Home") to { pin(pins + key) } else null,
            if (at >= 0) tr("Take off Home") to { store.setPrefs { it.copy(livePinned = pins - key, liveHidden = it.liveHidden + key) } } else null,
        ))
    }
}

/** A channel: its logo whole on a square, its name below. */
@Composable
fun ChannelTile(c: Channel, size: Dp, modifier: Modifier = Modifier, pinned: Boolean = false, ring: Boolean = false, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Column(modifier.width(size)) {
        Box(Modifier.pressable(18.dp, onFocus = onFocus, onLong = onLong, onClick = onClick).size(size).background(Ink.raised, shape).border(if (ring) 2.dp else 1.dp, if (ring) Ink.pandan else Ink.line.copy(alpha = .6f), shape), Alignment.Center) {
            val logo = c.title.poster
            var failed by remember(logo) { mutableStateOf(logo == null) }
            val context = coil3.compose.LocalPlatformContext.current
            val request = remember(logo) { logo?.let { coil3.request.ImageRequest.Builder(context).poster(if (c.title.source == LIVE && c.title.posterHeaders == null) c.title.copy(posterHeaders = logoHeaders) else c.title, it).build() } }
            if (!failed) AsyncImage(request, null, Modifier.fillMaxSize().padding(size * .16f), contentScale = ContentScale.Fit, onError = { failed = true })
            else Txt(c.title.name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, type.title.copy(color = Ink.mute))
            if (pinned) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(7.dp).background(Ink.pandan, CircleShape))
        }
        Txt(c.title.name, type.small, Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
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
    val row = remember(live.channels, store.prefs.liveOff, store.prefs.livePinned, store.prefs.liveHidden, store.saved.playlists, store.homeSources) { live.row() }
    if (row.isEmpty() && !(live.loading && live.channels.isEmpty())) return
    val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
    // Held, the row is arranged as a television's home is: the one held lifts, and goes where it is dragged or the arrows take it.
    var moving by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    val shown = if (moving == null) row else row.associateBy { it.title.key }.let { by -> order.mapNotNull { by[it] } }
    val along = rememberAheadState(); val scope = rememberCoroutineScope()
    val held = remember { FocusRequester() }
    fun done() { if (moving != null) { val o = order; store.setPrefs { it.copy(livePinned = o, liveHidden = it.liveHidden - o.toSet()) }; moving = null } }
    fun hold(c: Channel) { if (moving == null) order = row.map { it.title.key }; moving = c.title.key }
    fun step(by: Int) {
        val k = moving ?: return; val l = order.toMutableList(); val i = l.indexOf(k); val j = (i + by).coerceIn(0, l.lastIndex)
        if (i == j) return
        l.removeAt(i); l.add(j, k); order = l
        scope.launch { val seen = along.layoutInfo.visibleItemsInfo; if (seen.none { it.index == j } || j <= (seen.firstOrNull()?.index ?: 0) || j >= (seen.lastOrNull()?.index ?: 0)) along.animateScrollToItem((j - 1).coerceAtLeast(0)) }
    }
    fun takeOff() {
        val k = moving ?: return; val i = order.indexOf(k); order = order - k
        store.setPrefs { it.copy(liveHidden = it.liveHidden + k) }
        if (order.isEmpty()) { store.setPrefs { it.copy(livePinned = emptyList()) }; moving = null } else moving = order[i.coerceAtMost(order.lastIndex)]
    }
    store.platform.BackHandler(moving != null) { done() }
    // Left mid-way (another page, another tab): what was arranged stays.
    DisposableEffect(Unit) { onDispose { done() } }
    LaunchedEffect(moving) { if (moving != null) runCatching { held.requestFocus() } }
    // Left and right are the other way round where the page reads from the right.
    val ahead = if (Lang.rtl) -1 else 1
    // A drag: the one dragged follows the pointer, and takes each place it passes, the others gliding out of its way.
    // Near an end of the row, the row goes along under it, to the places out of view.
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { (size + 14.dp).toPx() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf(false) }
    /** How far it is drawn from its place, along the screen. */
    var dragDx by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var pushing by remember { mutableStateOf(false) }
    fun dragStep(by: Int) {
        val k = dragKey ?: return; val i = order.indexOf(k); val j = i + by
        if (i < 0 || j !in order.indices) return
        // The row keeps its place by its first item: when that is the one moving, it is held where it was.
        val fi = along.firstVisibleItemIndex; val fo = along.firstVisibleItemScrollOffset
        if (i == fi || j == fi) along.requestScrollToItem(fi, fo)
        order = order.toMutableList().also { l -> l.removeAt(i); l.add(j, k) }
        dragDx -= by * gap * ahead
    }
    /** Into each place it is more than half over. */
    fun follow() {
        while (dragDx * ahead > gap / 2 && order.indexOf(dragKey) < order.lastIndex) dragStep(1)
        while (dragDx * ahead < -gap / 2 && order.indexOf(dragKey) > 0) dragStep(-1)
    }
    fun dragStart(k: String) { settling?.cancel(); moving = k; dragKey = k; dragDx = 0f; dragging = true }
    fun dragEnd() {
        if (!dragging) return
        dragging = false; pushing = false; val rest = dragDx
        settling = scope.launch {
            try { androidx.compose.animation.core.animate(rest, 0f, animationSpec = androidx.compose.animation.core.spring(.8f, androidx.compose.animation.core.Spring.StiffnessMedium)) { v, _ -> dragDx = v } }
            finally { if (!dragging) { dragKey = null; dragDx = 0f } }
        }
    }
    /** How fast the row is to go along under it: only while it is at an end, and there is more that way. */
    fun edge(): Float {
        val info = along.layoutInfo
        val it = info.visibleItemsInfo.firstOrNull { it.key == dragKey } ?: return 0f
        // Where it is drawn, along the row (from its start, whichever side that is).
        val at = it.offset + dragDx * ahead; val zone = gap * .6f; val most = gap / 7
        return when {
            at < info.viewportStartOffset + zone && along.canScrollBackward -> -most * (1 - (at - info.viewportStartOffset) / zone).coerceIn(.15f, 1f)
            at + it.size > info.viewportEndOffset - zone && along.canScrollForward -> most * (1 - (info.viewportEndOffset - at - it.size) / zone).coerceIn(.15f, 1f)
            else -> 0f
        }
    }
    LaunchedEffect(pushing) {
        while (pushing && dragging) {
            withFrameNanos {}
            val went = along.scrollBy(edge().takeIf { it != 0f } ?: break)
            if (went == 0f) break
            // The row went along under it: it stays under the pointer, and takes the places it now passes.
            dragDx += went * ahead; follow()
        }
        pushing = false
    }
    Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Icons.tv, 22.dp)
            Txt(tr("Live TV"), type.row)
            LiveMark()
            Spacer(Modifier.weight(1f))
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
        if (shown.isEmpty()) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 4) { Bone(Modifier.size(size), 18.dp) } }
        else Sideways(along, size / 2 + 8.dp) { Margins(edge, edge) { LazyRow(Modifier.focusRestorer(first ?: FocusRequester.Default).focusGroup(), along, PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(shown.size, key = { shown[it].title.key }, contentType = { 0 }) { i ->
                val c = shown[i]; val me = c.title.key == moving
                val lift by androidx.compose.animation.core.animateFloatAsState(if (me) 1.1f else 1f)
                val carried = c.title.key == dragKey
                val look = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (carried) null else androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))
                    .zIndex(if (carried) 2f else if (me) 1f else 0f)
                    .graphicsLayer { scaleX = lift; scaleY = lift; translationX = if (carried) dragDx else 0f; }
                    .then(if (!me) Modifier else Modifier.focusRequester(held)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.Enter || e.key == Key.DirectionCenter
                            when (e.key) { Key.DirectionLeft -> { step(-ahead); true }; Key.DirectionRight -> { step(ahead); true }; Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Escape -> { done(); true }; else -> false }
                        })
                    // While arranging, any of them is dragged at once: one after another, without holding each.
                    .then(if (moving == null) Modifier else Modifier
                        .pointerInput(c.title.key) {
                            detectHorizontalDragGestures(onDragStart = { dragStart(c.title.key) }, onDragEnd = { dragEnd() }, onDragCancel = { dragEnd() }) { change, amount -> change.consume(); dragDx += amount; follow(); if (!pushing && edge() != 0f) pushing = true }
                        })
                Box(look) {
                    ChannelTile(c, size, if (i == 0 && first != null && moving == null) Modifier.focusRequester(first) else Modifier, moving == null && c.title.key in store.prefs.livePinned, ring = me,
                        onLong = { hold(c) }) { if (moving == null) live.open(c, nav) else if (me) done() else moving = c.title.key }
                    // Over it: the arrows that move it, beside it as a television's home has them.
                    if (me && !dragging) {
                        @Composable fun Side(icon: androidx.compose.ui.graphics.vector.ImageVector, at: Alignment, by: Int, x: Dp) =
                            Box(Modifier.align(at).offset(x = x, y = -(14.dp)).zIndex(3f).pressable(15.dp) { step(by) }.size(30.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(icon, 15.dp, Ink.on) }
                        if (order.indexOf(c.title.key) > 0) Side(Icons.back, Alignment.CenterStart, -1, (-6).dp)
                        if (order.indexOf(c.title.key) < order.lastIndex) Side(Icons.forward, Alignment.CenterEnd, 1, 6.dp)
                    }
                }
            }
        } } }
    }
}

/** Every channel: by group, and found by name. */
@Composable
fun LiveScreen(s: Screen.LiveChannels, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    LaunchedEffect(Unit) { live.start() }
    val edge = if (wide) 56.dp else 20.dp
    val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val all = remember(live.channels, store.prefs.liveOff, store.saved.playlists, store.homeSources) { live.shown() }
    // A source's rows are its own words, said in this language; a playlist's groups stay as written.
    fun groupOf(c: Channel) = if (c.title.source == LIVE) c.group.ifEmpty { live.nameOf(c.feed, c.from) } else said(c.group.ifEmpty { c.from })
    // Source by source, then by group within it.
    val feeds = remember(all, Lang.code) { all.map { it.feed }.distinct().map { f -> f to live.flaggedOf(f, all.first { it.feed == f }.from) } }
    val mine = remember(all, s.feed) { if (s.feed == null) all else all.filter { it.feed == s.feed } }
    val groups = remember(mine, Labels.called) { mine.map(::groupOf).distinct() }
    val query = s.query.text.toString().trim()
    val shown = remember(mine, s.group, query) { mine.filter { (s.group == null || groupOf(it) == s.group) && (query.isEmpty() || it.title.name.contains(query, true)) } }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageName(tr("Live TV"), nav) }; LiveMark() }
        if (!live.any) {
            Column(Modifier.padding(edge, 30.dp), Arrangement.spacedBy(16.dp)) {
                Txt(tr("Add a playlist (.m3u), or an extension or add-on with live channels."), type.body, maxLines = 3)
                Button(tr("Live TV settings"), Icons.settings, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.Setting(Part.Live)) }
            }
            return@Column
        }
        Field(s.query, tr("Find a channel"), Modifier.padding(start = edge, end = edge, top = 14.dp).fillMaxWidth().focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {}
        if (feeds.size > 1) { val drag = rememberLazyListState(); Margins(edge, edge) { LazyRow(Modifier.padding(top = 12.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Chip(tr("All"), s.feed == null) { s.feed = null; s.group = null } }
            items(feeds.size) { i -> val (key, name) = feeds[i]; Chip(name, s.feed == key) { s.feed = if (s.feed == key) null else key; s.group = null } }
        } } }
        if (groups.size > 1) { val drag = rememberLazyListState(); Margins(edge, edge) { LazyRow(Modifier.padding(top = 12.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Chip(tr("All"), s.group == null) { s.group = null } }
            items(groups.size) { i -> Chip(groups[i], s.group == groups[i]) { s.group = if (s.group == groups[i]) null else groups[i] } }
        } } }
        if (shown.isEmpty()) {
            if (live.loading) Row(Modifier.padding(edge, 24.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(size), 18.dp) } }
            else Txt(tr("Nothing matches."), type.body, Modifier.padding(edge, 24.dp))
        }
        else Margins(14.dp, 70.dp) { LazyVerticalGrid(GridCells.Adaptive(size), Modifier.weight(1f).fillMaxWidth(), rememberAheadGrid(), PaddingValues(edge, 16.dp, edge, 60.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(shown.size, key = { shown[it].feed + "|" + shown[it].title.key }, contentType = { 0 }) { i ->
                val c = shown[i]
                ChannelTile(c, size, pinned = c.title.key in store.prefs.livePinned, onLong = { live.held(c, nav) }) { live.open(c, nav) }
            }
        } }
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
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { androidx.compose.foundation.lazy.LazyColumn(Modifier.widthIn(max = 780.dp).fillMaxSize().focusGroup(), contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 120.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

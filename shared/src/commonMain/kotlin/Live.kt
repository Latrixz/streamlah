package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Channels of the person's playlists: played as an address is, with what the playlist says to ask with. */
const val LIVE = "live/Playlist"
/** How many channels Live TV's row on Home has while its group has none; View more has them all. */
const val LIVE_ROW = 15
/**
 * A group's [had] keys once its row is arranged as [shown] (and [out] taken off it): the row has only the channels this device has,
 * so those it hasn't (a playlist not loaded here, gone from its list, a channel another version knows by another key) keep their
 * places rather than being lost from the group on every device. Those of the row not in it before (the first of them all, shown
 * while it has none here) come after.
 */
fun arrangedKeys(had: List<String>, shown: List<String>, out: String? = null): List<String> {
    val here = shown.toHashSet(); val next = shown.iterator()
    val kept = had.filter { it != out }.mapNotNull { k -> if (k in here) (if (next.hasNext()) next.next() else null) else k }
    return (kept + shown.filter { it !in kept }).distinct()
}

/** Favourites' id among the groups of channels: [Prefs.liveRowFrom]'s "" from before there were groups. */
const val FAVOURITES = ""
/** How long an extension is waited on for its live channels before Live TV goes on without them. */
const val SOURCE_WAIT = 90_000L
/** How long after the app starts a device short of memory waits before fetching Live TV's playlists and sources. */
const val LOW_WAIT = 45_000L
/** How many channels a device short of memory keeps for its next start ([LiveTv.load]). */
const val LOW_KEPT = 4_000
/** How long a channel's list is waited on as the channel opens with an address that has run out ([LiveTv.fresh]). */
private const val FRESH_WAIT = 20_000L
/** How long an address that doesn't say when it runs out is taken to last ([LiveTv.isWorn]). */
private const val DATA_LASTS = 3600L * 1000
/** How many other places a channel that doesn't play is tried at ([LiveTv.alike]). */
private const val ALIKE_MOST = 6
private const val ALIKE_AGAIN = 600_000L
internal const val KEPT = "kept:"
/** What a playlist that came empty is asked again as ([LiveTv.fetched]). */
internal const val PLAYLIST_AGENT = "okhttp/4.12.0"
/** Home's row's channels and what they show, kept by themselves ([LiveTv.startRow]): Home doesn't read or fetch them all. */
private const val ROW_FILE = "live-row.json"
/** Each profile's row is its own, as its favourites are. */
private fun rowFile(profile: String) = if (profile == MAIN) ROW_FILE else "live-row-$profile.json"
/** How old Home's kept row may be before its feeds are asked again (a day). */
private const val ROW_FRESH = 24L * 3600 * 1000

/** Home's row as kept: its channels (of every group and the first of them all), from which feeds, and their guide. */
@Serializable private class RowKept(val at: Long = 0, val feeds: List<String> = emptyList(), val channels: List<Channel> = emptyList(), val shows: Map<String, List<Programme>> = emptyMap(),
    /** iptv-org's logos for those without one of their own ([LiveLogos.spare]): Home doesn't read its whole index for a row. */
    val logos: Map<String, List<String>> = emptyMap())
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
    val mixed: Boolean = false,
    /** Those of [shown] kept though their playlist no longer lists them, by title key. */
    val gone: Set<String> = emptySet())

/** A group of channels the person made, in their order: by title key. */
@Serializable @Immutable data class LiveGroup(val id: String, val name: String, val keys: List<String> = emptyList())

@Serializable @Immutable data class Channel(val title: Title, val group: String = "", val feed: String, val from: String,
    /** Its id in the playlist (tvg-id), for finding it in a guide. */ val guide: String? = null,
    /** Its number, where its server or playlist (tvg-chno) gives one. */ val number: String? = null)
/** A channel that plays at once (a playlist's, a Jellyfin or Emby server's), rather than opening a page of its source's. */
val Channel.plays get() = title.source == LIVE || title.url.startsWith(JELLYFIN_LIVE) && title.source.startsWith("$SERVER_PLUGIN/")

private val liveJson = Json { ignoreUnknownKeys = true }

private val runsOut = Regex("(?<![a-z])exp(?:ires|iry)?(?:=|%3D|\\\\u003d)(\\d{10})(?!\\d)", RegexOption.IGNORE_CASE)
/** When the address a channel plays from runs out, where it says so (JioTV's cookie: "__hdnea__=st=…~exp=1798565665~…", six hours). */
internal fun runsOutAt(data: String): Long? = runsOut.findAll(data).minOfOrNull { it.groupValues[1].toLong() * 1000 }
/** Whether a source's channel has what it plays in its address (streams, cookies, keys, as JSON), rather than a page's. */
internal fun holdsData(url: String) = "{\"" in url || "%7B%22" in url
/** [c] among [all], its feed's channels by name as they came now: itself, or the same one at a new address. In doubt null: the wrong channel is worse. */
internal fun sameNow(c: Channel, all: Map<String, List<Channel>>): Channel? {
    val named = all[c.title.name].orEmpty().filter { it.feed == c.feed && it.title.source == c.title.source }
    named.firstOrNull { it.title.key == c.title.key }?.let { return it }
    fun place(x: Channel) = directUrl(x.title.url).substringBefore('?')
    // A playlist's: the same place, another token. A source's has no place of its own: its name says which it is.
    val same = if (c.title.source == LIVE) place(c).let { p -> named.filter { place(it) == p } } else if (holdsData(c.title.url)) named else emptyList()
    return same.singleOrNull() ?: same.filter { it.group == c.group }.singleOrNull()
}

private const val LIVE_FILE = "live.json"
/** [all] as a JSON list, a channel to a line: any number of them without a text of them all. */
internal fun channelLines(all: List<Channel>): Sequence<String> = sequence {
    yield("[")
    all.forEachIndexed { i, c -> yield(liveJson.encodeToString(Channel.serializer(), c) + if (i < all.lastIndex) "," else "") }
    yield("]")
}
/** The channels of [channelLines], or of the one line they were until 1.5.1. None where there are more than [most]: the rest aren't read. */
internal fun channelsIn(lines: Sequence<String>, most: Int = Int.MAX_VALUE): List<Channel> {
    val out = ArrayList<Channel>()
    for (l in lines) {
        val t = l.trim().removeSuffix(",")
        when {
            t.isEmpty() || t == "[" || t == "]" -> continue
            t.startsWith("[") -> out += liveJson.decodeFromString<List<Channel>>(t)
            else -> out += liveJson.decodeFromString(Channel.serializer(), t)
        }
        if (out.size > most) return emptyList()
    }
    return out
}

private val channelAddress = Regex("^(https?|rtmp|rtsp|udp)://.+", RegexOption.IGNORE_CASE)

/**
 * A playlist's channels. #EXTINF's tvg-logo and group-title, #EXTGRP, VLC's and Kodi's ways of giving a referer and user agent,
 * and Kodi's inputstream.adaptive (#KODIPROP): a stream's headers, its kind, and ClearKey's keys of a protected one, as Kodi and
 * TiviMate play them (live40's Singapore channels: Mediacorp's and StarHub's DASH, each with its key).
 */
fun parseM3u(text: String, feed: String, from: String): List<Channel> {
    val out = ArrayList<Channel>()
    var name: String? = null; var logo: String? = null; var group = ""; var id: String? = null; var number: String? = null; var headers = LinkedHashMap<String, String>()
    var keyKind: String? = null; var license: String? = null; var manifest: String? = null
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
                number = (attrs["tvg-chno"] ?: attrs["channel-number"])?.takeIf { it.isNotBlank() }
                attrs["http-referrer"]?.let { headers["Referer"] = it }; attrs["http-user-agent"]?.let { headers["User-Agent"] = it }
            }
            line.startsWith("#EXTGRP:", true) -> if (group.isEmpty()) group = line.substringAfter(':').trim()
            line.startsWith("#EXTVLCOPT:", true) -> {
                val (k, v) = line.substringAfter(':').split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                if (k == "http-referrer" || k == "http-referer") headers["Referer"] = v else if (k == "http-user-agent") headers["User-Agent"] = v else if (k == "http-origin") headers["Origin"] = v
            }
            line.startsWith("#KODIPROP:", true) -> {
                val (k, v) = line.substringAfter(':').split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                when (k.removePrefix("inputstream.adaptive.")) {
                    "license_type" -> keyKind = v.lowercase()
                    "license_key" -> license = v
                    "manifest_type" -> manifest = v.lowercase()
                    "stream_headers", "common_headers", "manifest_headers" -> v.split('&').forEach { p -> val kv = p.split('=', limit = 2)
                        if (kv.size == 2 && kv[0].isNotBlank()) headers[headerName(kv[0].trim())] = runCatching { decodeAddress(kv[1]) }.getOrDefault(kv[1]).trim() }
                }
            }
            line.startsWith("#") -> {}
            else -> {
                // Kodi's: the address, then | and what to ask with.
                val url = line.substringBefore('|')
                line.substringAfter('|', "").split('&').forEach { p -> val kv = p.split('=', limit = 2); if (kv.size == 2 && kv[0].isNotBlank()) headers[kv[0].trim()] = runCatching { decodeAddress(kv[1]) }.getOrDefault(kv[1]) }
                if (channelAddress.matches(url)) {
                    val referer = headers.remove("Referer")
                    val kind = when (manifest) { "mpd", "dash" -> "DASH".takeIf { streamKindOf(url) != "DASH" }; "hls" -> "M3U8".takeIf { streamKindOf(url) != "M3U8" }; else -> null } ?: liveKind(url)
                    val t = Title(name?.ifBlank { null } ?: nameOfAddress(url), directData(url, referer, headers.toMap(), kind, keys = kodiKeys(keyKind, license), license = kodiLicense(keyKind, license)), LIVE, logo, null, "Live")
                    out += Channel(t, group.takeIf { !it.equals("undefined", true) }.orEmpty(), feed, from, id, number)
                }
                name = null; logo = null; group = ""; id = null; number = null; headers = LinkedHashMap(); keyKind = null; license = null; manifest = null
            }
        }
    }
    return out.distinctBy { it.title.url }
}

/** A header as servers know it, where a playlist wrote it in small letters ("user-agent", "referer"). */
private fun headerName(k: String) = when (k.lowercase()) { "user-agent" -> "User-Agent"; "referer", "referrer" -> "Referer"; "origin" -> "Origin"; "cookie" -> "Cookie"; else -> k }

/**
 * ClearKey's keys of a channel by their KID, both as hex, as Kodi's inputstream.adaptive takes them: "kid:key" (several between
 * commas), {"kid":"key"}, or ClearKey's own JSON ({"keys":[{"kty":"oct","k":…,"kid":…}]}, in base64). None for another kind
 * (Widevine: no player here asks its server) or an address the keys are asked for at ([kodiLicense]).
 */
internal fun kodiKeys(kind: String?, key: String?): Map<String, String> {
    val k = key?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyMap()
    if (kind != null && "clearkey" !in kind) return emptyMap()
    if (k.startsWith("http", true)) return emptyMap()
    if (k.startsWith("{")) {
        val o = runCatching { liveJson.parseToJsonElement(k) as? JsonObject }.getOrNull() ?: return emptyMap()
        val set = o["keys"] as? JsonArray
        val pairs = set?.mapNotNull { e -> val j = e as? JsonObject; (j?.get("kid") as? JsonPrimitive)?.contentOrNull to (j?.get("k") as? JsonPrimitive)?.contentOrNull }
            ?: o.map { (kid, v) -> kid to (v as? JsonPrimitive)?.contentOrNull }
        return pairs.mapNotNull { (kid, v) -> val h = v?.let(::keyHex) ?: return@mapNotNull null; (kid?.let(::keyHex) ?: return@mapNotNull null) to h }.toMap()
    }
    return k.split(',').mapNotNull { p -> val (kid, v) = p.split(':', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null; (keyHex(kid) ?: return@mapNotNull null) to (keyHex(v) ?: return@mapNotNull null) }.toMap()
}

/** The address ClearKey's keys of a channel are asked for at, as Kodi writes it: with |headers after it, or alone. Null for another kind, or keys given as they are. */
internal fun kodiLicense(kind: String?, key: String?): String? =
    key?.trim()?.takeIf { kind != null && "clearkey" in kind && (it.startsWith("http://", true) || it.startsWith("https://", true)) }

/**
 * ClearKey's keys a playlist gives only the address of (#KODIPROP license_key=http://…/keylicense/300007: 877 of a JioTV list's 994
 * channels, which OTT Navigator played and this app opened without a key). Asked for as the channel is opened, as its players do,
 * and kept a few minutes, so that opening it again doesn't wait for them.
 */
internal class LicenseKeys(private val platform: Platform) {
    private class Had(val at: Long, val keys: Map<String, String>)
    @kotlin.concurrent.Volatile private var had: Map<String, Had> = emptyMap()

    /** What [data] plays, with its keys. Nothing where they can't be had: without them it would be noise. */
    suspend fun streams(data: String): Streams {
        val s = directStreams(data); val at = licenseOf(data) ?: return s
        return s.copy(links = s.links.mapNotNull { l -> of(at, l).takeIf { it.isNotEmpty() }?.let { l.copy(keys = it) } })
    }

    private suspend fun of(license: String, s: Stream): Map<String, String> {
        val now = platform.now()
        had[license]?.takeIf { now - it.at in 0 until KEPT_MS }?.let { return it.keys }
        // A server that can't be reached isn't asked in the other ways.
        val got = try { withTimeoutOrNull(WAIT_MS) { ask(license, s) }.orEmpty() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyMap() }
        if (got.isNotEmpty()) had = had.filterValues { now - it.at in 0 until KEPT_MS } + (license to Had(now, got))
        return got
    }

    private suspend fun ask(license: String, s: Stream): Map<String, String> {
        val bits = license.split('|'); val url = bits[0].trim()
        val own = bits.getOrNull(1).orEmpty().split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { (k, v) -> headerName(k.trim()) to runCatching { decodeAddress(v) }.getOrDefault(v).trim() } }.toMap()
        // The channel's own headers, but for what was given to its server alone.
        val asChannel = s.headers.filterKeys { !it.equals("Cookie", true) && !it.equals("Authorization", true) } + own
        val asPlayer = asChannel.filterKeys { !it.equals("User-Agent", true) } + ("User-Agent" to PLAYLIST_AGENT)
        suspend fun keys(headers: Map<String, String>, body: String?): Map<String, String> = platform.send(url, headers, body).takeIf { it.ok }?.let { kodiKeys(null, it.text) }.orEmpty()
        // As a player, never as a browser unless the playlist says so: this list's server answers a browser with 404.
        for (h in listOf(if (asChannel.keys.any { it.equals("User-Agent", true) }) asChannel else asPlayer, asPlayer).distinct()) keys(h, null).let { if (it.isNotEmpty()) return it }
        // ClearKey's own way, for a server that gives a key only for the KIDs it is told: those the channel's list names.
        val kids = if (s.type == "DASH") platform.send(s.url, asPlayer + s.headers, null).takeIf { it.ok }?.let { kidsOf(it.text) }.orEmpty() else emptyList()
        if (kids.isEmpty()) return emptyMap()
        return keys(asPlayer + ("Content-Type" to "application/json"), kids.joinToString(",", "{\"kids\":[", "],\"type\":\"temporary\"}") { "\"$it\"" })
    }

    private companion object { const val KEPT_MS = 300_000L; const val WAIT_MS = 20_000L }
}

/** The KIDs a DASH list says its pieces are under (cenc:default_KID), as ClearKey asks for them: base64url, unpadded. */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun kidsOf(mpd: String): List<String> = Regex("default_KID\\s*=\\s*\"([^\"]+)\"").findAll(mpd).mapNotNull { keyHex(it.groupValues[1]) }.distinct()
    .map { h -> kotlin.io.encoding.Base64.UrlSafe.encode(h.chunked(2).map { it.toInt(16).toByte() }.toByteArray()).trimEnd('=') }.toList()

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
    /** Whether only Home's row is here ([startRow]), not every channel. */
    private var rowOnly = false
    private var rowJob: Job? = null

    /** The person's Jellyfin and Emby servers: their Live TV's channels come by themselves. */
    val servers get() = store.servers.filter { it.kind == ServerKind.Jellyfin || it.kind == ServerKind.Emby }
    /** Each playlist, source and server, by key, with its name. */
    val feeds get() = store.saved.playlists.map { it.url to it.name } + store.liveSources.map { it.id to it.name } + servers.map { it.sourceId to it.shown }
    /** Whether there are channels to show: a server counts once it has some. */
    val any get() = store.saved.playlists.isNotEmpty() || store.liveSources.isNotEmpty() || channels.any { it.title.url.startsWith(JELLYFIN_LIVE) }
    /** The guides' addresses each playlist names, by its address ([m3uGuides]). */
    val listGuides: SnapshotStateMap<String, List<String>> = mutableStateMapOf()
    /** The programme guide of the channels. */
    val guide = LiveGuide(store, this)
    /** iptv-org's logos, for channels without one of their own ([LiveLogos]). */
    val logos = LiveLogos(store)
    /** Those of the feeds in use. */
    fun shown(all: List<Channel> = channels): List<Channel> { val off = store.prefs.liveOff; val keys = feeds.map { it.first }.toSet(); return all.filter { it.feed !in off && it.feed in keys } }
    /**
     * Home's row: the group chosen for it (Favourites, unless one of the person's own is), all of it in its order; while
     * that has none of the channels there are, the first [LIVE_ROW] of them all, less those taken out.
     */
    fun row(): List<Channel> {
        // A channel in two playlists is in the row once.
        val all = shown().distinctBy { it.title.key }; val p = store.prefs; val by = all.associateBy { it.title.key }
        val gone = keptHere(p)
        val kept = rowGroup(p).keys.mapNotNull { by[it] ?: gone[it] }
        return if (kept.isNotEmpty()) kept else all.filter { it.title.key !in p.liveHidden }.take(LIVE_ROW)
    }
    /**
     * The channels of Favourites and the person's groups as kept ([Saved.liveKept]), those of the feeds in use: a playlist that
     * changes each time it is fetched (the owner's live40: six favourites of twelve gone from it, though they still played) doesn't
     * take them away. One of a playlist removed or turned off is hidden with it; one named by hand belongs to none ([rename]).
     */
    fun keptHere(p: Prefs = store.prefs): Map<String, Channel> {
        val all = store.saved.liveKept; if (all.isEmpty()) return all
        val here = feeds.mapTo(HashSet()) { it.first }
        return all.filterValues { c -> if (c.feed.isEmpty()) store.saved.playlists.isNotEmpty() else c.feed in here && c.feed !in p.liveOff }
    }
    /** Those of them the feeds don't have now, of the groups there are. */
    private fun keptGone(all: List<Channel>): List<Channel> {
        val kept = keptHere(); if (kept.isEmpty()) return emptyList()
        val wanted = allGroups().flatMapTo(HashSet()) { it.keys }; val here = all.mapTo(HashSet()) { it.title.key }
        return kept.filterKeys { it in wanted && it !in here }.values.toList()
    }
    /** The channels a guide is found for: those shown, and the kept ones. */
    fun guided(): List<Channel> = shown().let { it + keptGone(it) }
    /** Whether every channel has come, so that one not among them is known to be gone. */
    private val allCame get() = started && !loading && channels.isNotEmpty() && store.saved.playlists.none { it.url in failed }
    /** Whether [c] is a playlist's channel its playlist no longer lists. */
    fun isGone(c: Channel) = allCame && c.title.source == LIVE && channels.none { it.title.key == c.title.key }
    /** A favourite from before channels were kept, that no playlist lists: only its address is known, so that is its name until the person gives it one. */
    private fun bare(key: String): Channel? {
        if (!key.startsWith("$LIVE|") || store.saved.playlists.isEmpty()) return null
        val data = key.removePrefix("$LIVE|")
        return Channel(Title(nameOfAddress(directUrl(data)), data, LIVE, null, null, "Live"), "", "", "")
    }
    /** Named by the person: kept by that name, and so on Home too, until a playlist lists it again. */
    fun rename(c: Channel, name: String) { if (name.isNotBlank()) store.keepLive { it + (c.title.key to c.copy(title = c.title.copy(name = name.trim().take(80)))) } }
    /** The channels of the groups among [all] (and [with]) kept, those not kept yet or known by their address alone. */
    private fun remember(all: List<Channel>, with: Channel? = null) {
        val keys = allGroups().flatMapTo(HashSet()) { it.keys }; if (keys.isEmpty()) return
        val had = store.saved.liveKept; val new = LinkedHashMap<String, Channel>()
        fun look(c: Channel) { val k = c.title.key; if (c.feed.isNotEmpty() && k in keys && had[k]?.feed.isNullOrEmpty() && k !in new) new[k] = c }
        all.forEach(::look); with?.let(::look)
        if (new.isNotEmpty()) store.keepLive { it + new }
    }
    /** The groups changed: a channel put in one is kept, one no longer in any let go. */
    private fun edit(with: Channel? = null, f: (Prefs) -> Prefs) {
        fun keys() = allGroups().flatMapTo(HashSet()) { it.keys }
        val had = keys(); store.setPrefs(f); val out = had - keys() - liveKeysElsewhere(store.saved)
        if (out.any { it in store.saved.liveKept }) store.keepLive { it - out }
        remember(channels, with)
    }
    /** When each feed's channels last came, since the app started. */
    private val cameAt = HashMap<String, Long>()
    /** Whether the address of [c] has run out: by what it says, else an hour after its list came, where what it plays is in it. */
    internal fun isWorn(c: Channel): Boolean {
        if (c.title.source != LIVE && (!holdsData(c.title.url) || store.liveSources.none { it.id == c.feed })) return false
        val now = store.platform.now()
        runsOutAt(c.title.url)?.let { return it <= now }
        return c.title.source != LIVE && now - (cameAt[c.feed] ?: return true) !in 0 until DATA_LASTS
    }
    /**
     * [c] as its list has it now, where its address has run out (Neko Daioh, Discord: "Jio Tv +" puts a six hours' cookie in each
     * channel's address, so a favourite played on the day it was made and never again, while the same channel played from Live TV's
     * page). Its feed is asked, and every channel here and kept from it goes to its new address with it. As it was where that can't be had.
     */
    suspend fun fresh(c: Channel): Channel {
        if (!isWorn(c)) return c
        val all = try {
            withTimeout(FRESH_WAIT) { store.saved.playlists.firstOrNull { it.url == c.feed }?.let { channelsOf(it) } ?: store.liveSources.firstOrNull { it.id == c.feed }?.let { channelsOf(it) } }
        } catch (_: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (all.isNullOrEmpty()) return c
        cameAt[c.feed] = store.platform.now()
        val had = channels
        val (now, by) = withContext(Dispatchers.Default) { val by = all.groupBy { it.title.name }; had.map { if (it.feed == c.feed) sameNow(it, by) ?: it else it } to by }
        // Not over a list that came meanwhile.
        if (channels === had) channels = now
        movedToNew(all)
        return sameNow(c, by) ?: c
    }
    /** What is kept (Favourites, the person's groups, a guide chosen) of channels that come at a new address in [all] is kept at that one. */
    private fun movedToNew(all: List<Channel>) {
        val p = store.prefs; val had = store.saved.liveKept
        val mine = p.livePinned.toHashSet().apply { p.liveGroups.forEach { addAll(it.keys) } }
        val here = all.mapTo(HashSet()) { it.title.key }
        val lost = had.filterKeys { it in mine && it !in here }.values; if (lost.isEmpty()) return
        val names = lost.mapTo(HashSet()) { it.title.name }; val by = all.filter { it.title.name in names }.groupBy { it.title.name }
        val moved = lost.mapNotNull { c -> sameNow(c, by)?.let { c.title.key to it } }.toMap(); if (moved.isEmpty()) return
        fun key(k: String) = moved[k]?.title?.key ?: k
        // Kept before the groups name them, so that Home's row has them all along.
        store.keepLive { it + moved.values.associateBy { c -> c.title.key } }
        edit { q -> q.copy(livePinned = q.livePinned.map(::key).distinct(), liveGroups = q.liveGroups.map { it.copy(keys = it.keys.map(::key).distinct()) }, liveGuideOf = q.liveGuideOf.mapKeys { key(it.key) }) }
    }
    /** The keys of protected channels whose playlist gives only where to ask for them. */
    internal val licenses = LicenseKeys(store.platform)
    /**
     * [t] doesn't play: the same channel in the playlists here ([sameChannel]), its own playlist's first (one whose addresses
     * change each time lists it under a new one). Playlists only: sources have other channels by the same name.
     */
    suspend fun alike(t: Title): Streams {
        val me = channels.firstOrNull { it.title.key == t.key } ?: store.saved.liveKept[t.key] ?: return Streams(emptyList(), emptyList())
        val found = LinkedHashMap<String, Channel>()
        suspend fun look(all: List<Channel>) = withContext(Dispatchers.Default) { for (c in all) if (c.title.source == LIVE && c.title.key != t.key && sameChannel(me, c)) found.getOrPut(c.title.key) { c } }
        if (started) look(shown())
        // Only Home's row is here, or what is here has none: the playlists are asked, until one has it.
        // One that came lately isn't fetched again: a list of 38,000, read whole for each dead channel gone past, slowed the whole app.
        if (found.isEmpty()) for (p in store.saved.playlists.filter { it.url !in store.prefs.liveOff }.sortedByDescending { it.url == me.feed }) {
            if (started && store.platform.now() - (cameAt[p.url] ?: 0) in 0 until ALIKE_AGAIN) continue
            try { val all = channelsOf(p); cameAt[p.url] = store.platform.now(); look(all) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            if (found.isNotEmpty()) break
        }
        return Streams(found.values.sortedByDescending { it.feed == me.feed }.take(ALIKE_MOST).let { l -> coroutineScope { l.map { c -> async { c to licenses.streams(c.title.url) } }.awaitAll() } }
            .flatMap { (c, s) -> s.links.map { it.copy(name = c.title.name + " · " + nameOf(c.feed, c.from)) } }, emptyList())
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
    fun arrange(keys: List<String>, out: String? = null) { val id = rowGroup().id; edit { p -> withKeys(p, id, arrangedKeys(rowGroup(p).keys, keys, out)).let { q -> if (out != null) q.copy(liveHidden = q.liveHidden + out) else q } } }

    /** A new group, holding [c] if there is one; its id. */
    fun newGroup(name: String, c: Channel? = null): String {
        val id = "g" + store.platform.now().toString(36) + (0..999).random()
        edit(c) { it.copy(liveGroups = it.liveGroups + LiveGroup(id, name.take(40), listOfNotNull(c?.title?.key))) }
        return id
    }
    fun setGroup(id: String, with: Channel? = null, f: (LiveGroup) -> LiveGroup) = edit(with) { p ->
        if (id == FAVOURITES) withKeys(p, id, f(favourites(p)).keys) else p.copy(liveGroups = p.liveGroups.map { if (it.id == id) f(it) else it })
    }
    /** [c] put in group [id] (Favourites too), at its end, or taken out of it. */
    fun toggleIn(id: String, c: Channel) { val k = c.title.key; setGroup(id, c) { g -> g.copy(keys = if (k in g.keys) g.keys - k else g.keys + k) } }
    /** Gone, and Home's row back to Favourites where it showed it. */
    fun deleteGroup(id: String) { if (id != FAVOURITES) edit { p -> p.copy(liveGroups = p.liveGroups.filter { it.id != id }, liveRowFrom = if (p.liveRowFrom == id) FAVOURITES else p.liveRowFrom) } }
    /** What a group can do: show on Home (Favourites, instead of one of the person's own), and theirs be renamed or deleted. */
    fun heldGroup(g: LiveGroup, nav: Nav) {
        val onHome = rowGroup().id == g.id; val mine = g.id != FAVOURITES
        val can = listOfNotNull(
            if (!onHome) Doing(tr("Show this group on Home"), Icons.home) { store.setPrefs { it.copy(liveRowFrom = g.id, liveHome = true) } } else if (mine) Doing(tr("Show Favourites on Home"), Icons.heart) { store.setPrefs { it.copy(liveRowFrom = FAVOURITES) } } else null,
            if (mine) Doing(tr("Rename"), Icons.edit) { nav.naming = Naming(g.id, group = true) } else null,
            if (mine) Doing(tr("Delete"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Delete {1}?", g.name), tr("Only the group goes. Its channels stay in their playlists."), listOf(tr("Keep it") to {}, tr("Delete it") to { deleteGroup(g.id) })) } else null,
        )
        if (can.isNotEmpty()) nav.sheet = menuOf(g.name, counted(g.keys.size, "channel"), can, art = if (mine) signArt(Icons.folder) else signArt(Icons.heart, Hue.pink))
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
        val kept = own?.let { g -> val by = all.distinctBy { it.title.key }.associateBy { it.title.key }; val past = keptHere(); g.keys.mapNotNull { by[it] ?: past[it] ?: if (allCame) bare(it) else null } }
        val shown = kept?.filter { query.isEmpty() || it.title.name.contains(query, true) }
            ?: mine.filter { (group == null || groupOf(it) == group) && (query.isEmpty() || it.title.name.contains(query, true)) }
        val sizes = LinkedHashMap<String, Int>(); for (c in mine) groupOf(c).let { sizes[it] = (sizes[it] ?: 0) + 1 }
        val keys = all.mapTo(HashSet()) { it.title.key }
        val past = keptHere(); val whole = allCame
        val gone = if (whole) kept?.filter { it.title.source == LIVE && it.title.key !in keys }?.mapTo(HashSet()) { it.title.key }.orEmpty() else emptySet()
        return LivePage(from.map { (f, by) -> f to flaggedOf(f, by) }, sizes.keys.toList(), shown,
            from.mapValues { (f, by) -> nameOf(f, by) }, all.groupingBy { it.feed }.eachCount(), all.size, sizes.values.toList(),
            allGroups().associate { g -> g.id to g.keys.count { it in keys || it in past || whole && bare(it) != null } }, shown.asSequence().map { it.feed }.distinct().take(2).count() > 1, gone)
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
        if (found.isNotEmpty() && store.saved.playlists.none { it.url == url }) { store.setPlaylists { it + Playlist(url, countryName(code, "en") ?: code) }; reload() }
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

    /**
     * Every channel: Live TV's page and its settings. Home asks only for its row ([startRow]): a person's playlists can come
     * to 20,000 or 30,000 channels, read, fetched and kept in memory as the app opened, too much for a TV box or a slow phone.
     */
    fun start() { if (!started) { started = true; rowJob?.cancel(); if (rowOnly) { rowOnly = false; channels = emptyList() }; load(); logos.load() } }
    /** Asked again: every channel where they are all here, else Home's row alone. */
    fun reload() { if (started) load() else loadRow(again = true) }

    /**
     * Home's row: the channels of the person's groups and the first of them all, kept by themselves (with what they show) as
     * every channel is kept; read from there, and fetched again where a day old, the feeds or a group changed: the feeds one
     * at a time, in their order, only until the row has what it shows.
     */
    fun startRow() { if (!started && !rowOnly) { rowOnly = true; loadRow() } }
    /** Another profile is in use: its own favourites and groups, and its row. Where every channel is here, they are its too. */
    fun turned(/** With other extensions and servers: other feeds. */ others: Boolean = false) {
        if (!started) { rowJob?.cancel(); channels = emptyList(); if (rowOnly) loadRow(); return }
        // A device short of memory fetched only the feeds the one before had on.
        if (others || store.platform.lowMemory) load() else if (!loading) { movedToKeys(channels); remember(channels) }
    }
    /** A profile was removed: its row goes. */
    suspend fun dropRow(profile: String) = withContext(Dispatchers.Default) { store.platform.write(rowFile(profile), "") }
    private fun loadRow(again: Boolean = false) {
        rowJob?.cancel()
        val of = store.saved.profile
        rowJob = store.scope.launch {
            val lists = store.saved.playlists; val sources = store.liveSources; val servers = servers
            val order = lists.map { it.url } + sources.map { it.id } + servers.map { it.sourceId }
            val kept = withContext(Dispatchers.Default) { store.platform.read(rowFile(of))?.takeIf { it.isNotEmpty() }?.let { runCatching { liveJson.decodeFromString(RowKept.serializer(), it) }.getOrNull() } }
            if (kept != null && !started) { channels = kept.channels; guide.takeRow(kept.shows); logos.takeRow(kept.logos); remember(kept.channels) }
            if (order.isEmpty()) return@launch
            val p = store.prefs
            val wanted = (allGroups(p).flatMap { it.keys }).toHashSet()
            // One kept is had, whether or not a playlist lists it: they aren't all fetched at each start to look for it.
            val past = keptHere(p).filterKeys { it in wanted }
            val have = past.keys + kept?.channels.orEmpty().mapTo(HashSet()) { it.title.key }
            if (!again && kept != null && kept.feeds == order && store.platform.now() - kept.at < ROW_FRESH && wanted.all { it in have }) return@launch
            if (store.platform.lowMemory) (born + LOW_WAIT - store.platform.now()).takeIf { it > 0 }?.let { delay(it) }
            loading = true
            try {
                val got = ArrayList<Channel>(); val keys = HashSet<String>(); var first = 0; val most = LIVE_ROW + p.liveHidden.size
                val missing = HashSet(wanted - past.keys)
                fun keep(all: List<Channel>) {
                    for (c in all) {
                        val k = c.title.key
                        if (k in keys) continue
                        if (k in wanted || first < most) { got += c; keys += k; missing -= k; if (k !in wanted) first++ }
                    }
                }
                suspend fun ask(f: suspend () -> List<Channel>) = try { f() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null } catch (_: Throwable) { null }
                val off = p.liveOff
                // What it had of a feed that didn't answer is kept.
                val before = kept?.channels.orEmpty().groupBy { it.feed }
                for (pl in lists) { if (first >= most && missing.isEmpty()) break; if (pl.url in off) continue; keep(ask { channelsOf(pl) } ?: before[pl.url].orEmpty()) }
                for (so in sources) { if (first >= most && missing.isEmpty()) break; if (so.id in off) continue; keep(ask { withTimeout(SOURCE_WAIT) { channelsOf(so) } } ?: before[so.id].orEmpty()) }
                for (se in servers) { if (first >= most && missing.isEmpty()) break; if (se.sourceId in off) continue; keep(ask { withTimeout(SOURCE_WAIT) { (store.library.shelf(se) as? JellyfinShelf)?.liveChannels().orEmpty() } } ?: before[se.sourceId].orEmpty()) }
                // In the feeds' order, as the row has them when every channel is here.
                val rank = order.withIndex().associate { it.value to it.index }
                val row = got.withIndex().sortedWith(compareBy({ rank[it.value.feed] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
                if (started) return@launch
                channels = row + past.values.filter { it.title.key !in keys }
                remember(row)
                keepRow(channels, order, of)
            } finally { loading = false }
        }
    }
    /** Home's row's channels kept by themselves, with what the guide has of them: as every channel came, or the row alone. */
    private suspend fun keepRow(all: List<Channel>, order: List<String>, of: String = store.saved.profile) {
        if (of != store.saved.profile) return
        val p = store.prefs; val wanted = allGroups(p).flatMap { it.keys }.toHashSet(); val most = LIVE_ROW + p.liveHidden.size
        val on = all.filter { it.feed !in p.liveOff }.distinctBy { it.title.key }
        val row = on.filter { it.title.key in wanted } + on.filter { it.title.key !in wanted }.take(most)
        val keys = row.mapTo(HashSet()) { it.title.key }
        val shows = guide.shows.filterKeys { it in keys }
        val spare = row.associate { it.title.key to logos.spare(it) }.filterValues { it.isNotEmpty() }
        withContext(Dispatchers.Default) { store.platform.write(rowFile(of), liveJson.encodeToString(RowKept.serializer(), RowKept(store.platform.now(), order, row, shows, spare))) }
    }

    fun load() {
        job?.cancel()
        job = store.scope.launch {
            // A device short of memory doesn't take back more than it would have kept (a Mi Box 4's of 24,761 channels, from
            // before it kept fewer, filled its memory).
            if (channels.isEmpty()) channels = withContext(Dispatchers.Default) {
                try { store.platform.readLines(LIVE_FILE) { channelsIn(it, if (store.platform.lowMemory) LOW_KEPT else Int.MAX_VALUE) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            }.orEmpty()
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
                    try { val got = ask().let { if (it.size > room) it.take(room) else it }; by[key] = got; room -= got.size; failed.remove(key); cameAt[key] = store.platform.now() }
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
                    for (s in sources) launch { turn { take(s.id, s.name) { withTimeout(SOURCE_WAIT) { channelsOf(s) } } } }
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
                movedToKeys(fresh)
                movedToNew(fresh)
                remember(fresh)
                // Kept for the next start: on a device short of memory, too many for it are not kept (they are asked for again).
                // One playlist after another taken in by sync begins this again each time: what it was writing stops there. Not
                // kept (the disk is full), they are asked for again too: no reason to close the app.
                withContext(Dispatchers.Default) {
                    try { store.platform.writeLines(LIVE_FILE, if (store.platform.lowMemory && fresh.size > LOW_KEPT) emptySequence() else channelLines(fresh).onEach { ensureActive() }) }
                    catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                }
            } finally { loading = false }
            guide.load()
            // Home's row, kept by itself for the next start, with what the guide now has of it.
            guide.loaded()
            keepRow(channels + keptGone(channels), lists.map { it.url } + sources.map { it.id } + servers.map { it.sourceId })
        }
    }

    /**
     * A channel that now comes with its ClearKey keys (read from #KODIPROP since 2026-12-22), or where to ask for them (since 2026-12-27), is known by another key than before,
     * its data holding them: where the person kept it (Favourites, a group of theirs, taken off Home) under the old one, by its
     * address alone, it is kept under the new.
     */
    private fun movedToKeys(all: List<Channel>) {
        val p = store.prefs
        val mine = HashSet<String>().apply { addAll(p.livePinned); addAll(p.liveHidden); p.liveGroups.forEach { addAll(it.keys) } }
        if (mine.none { it.startsWith("$LIVE|") }) return
        val keyed = HashMap<String, String>()
        for (c in all) if (c.title.source == LIVE && c.title.url.startsWith("{") && ("\"keys\"" in c.title.url || "\"license\"" in c.title.url)) keyed.getOrPut(directUrl(c.title.url)) { c.title.key }
        if (keyed.isEmpty()) return
        val here = all.mapTo(HashSet()) { it.title.key }
        val moved = mine.filter { it.startsWith("$LIVE|") && it !in here }.mapNotNull { k -> keyed[directUrl(k.removePrefix("$LIVE|"))]?.let { k to it } }.toMap()
        if (moved.isEmpty()) return
        fun List<String>.moved() = map { moved[it] ?: it }.distinct()
        edit { q -> q.copy(livePinned = q.livePinned.moved(), liveHidden = q.liveHidden.mapTo(LinkedHashSet()) { moved[it] ?: it }, liveGroups = q.liveGroups.map { it.copy(keys = it.keys.moved()) }) }
    }

    /**
     * A playlist's text. Some give an app they don't know an empty page as if all were well (the owner's live40: 29,000 channels on
     * the Mac, whose requests say okhttp, none on the iPhone): asked again as okhttp, as Android's and computers' are. Empty still,
     * it failed: what it had is kept and Live TV says so, rather than showing nothing.
     */
    private suspend fun fetched(p: Playlist): String {
        store.platform.fetch(p.url).let { if (it.isNotBlank()) return it }
        return store.platform.send(p.url, mapOf("User-Agent" to PLAYLIST_AGENT), null).takeIf { it.ok }?.text?.takeIf { it.isNotBlank() } ?: throw EngineError(tr("Could not load {1}", p.name))
    }
    private suspend fun channelsOf(s: Source): List<Channel> = store.liveChannels(s).map { (g, t) -> Channel(t, g, s.id, s.name) }
    private suspend fun channelsOf(p: Playlist): List<Channel> {
        val text = if (p.kept) store.platform.read(p.url.removePrefix(KEPT)) ?: throw EngineError(tr("That isn't a playlist")) else fetched(p)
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
        reload()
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
        reload()
        return counted(found.size, "channel")
    }

    fun remove(p: Playlist) {
        store.setPlaylists { l -> l.filter { it.url != p.url } }
        channels = channels.filter { it.feed != p.url }; failed.remove(p.url)
        if (p.kept) store.scope.launch { runCatching { store.platform.write(p.url.removePrefix(KEPT), "") } }
    }

    /** What a channel does: it plays. A source's (an extension's, an add-on's), and one whose address has run out ([fresh]), is asked for first ([Screen.Opening]). */
    fun open(c: Channel, nav: Nav, /** Those it is among there, for a remote to go on through ([Surf]). */ among: List<Channel> = emptyList()) {
        openedAmong = among
        if (c.plays && !isWorn(c)) nav.push(plain(c)) else nav.push(Screen.Opening(c.title, channel = c))
    }
    internal var openedAmong: List<Channel> = emptyList(); private set
    /** A playlist's channel, playing. */
    internal fun plain(c: Channel) = c.title.let { t -> Screen.Play(t, listOf(Episode(t.name, null, null, t.url, null, null, null)), 0, 0) }

    /** Held on Live TV's page: played, in Favourites or out, put in the person's groups. (Home's row is arranged where it is.) */
    fun held(c: Channel, nav: Nav) {
        val fav = c.title.key in store.prefs.livePinned
        val shows = if (store.prefs.liveGuide) guide.shows[c.title.key].orEmpty() else emptyList()
        val gone = isGone(c)
        nav.sheet = menuOf(c.title.name, if (gone) tr("Not in its playlist now") else nameOf(c.feed, c.from), listOf(
            Doing(tr("Play"), Icons.play) { open(c, nav) },
            Doing(if (fav) tr("Remove from Favourites") else tr("Add to Favourites"), Icons.heart) { toggleIn(FAVOURITES, c) },
            Doing(tr("Add to a group"), Icons.folder) { nav.groupFor = c },
            // A source's has a page there: its other streams, and what it says of it.
            if (!c.plays) Doing(detailsWord(c.title), Icons.info, 2) { nav.push(Screen.DetailsOf(c.title)) } else null,
            // Its playlist no longer says what it is called: the person can.
            if (gone) Doing(tr("Rename"), Icons.edit) { nav.naming = Naming(channel = c) } else null,
            if (shows.isNotEmpty()) Doing(tr("Today on {1}", c.title.name), Icons.clock, 2) { today(c, nav) } else null,
            // A server's channels have the server's own guide; the others' is chosen among the guides there are.
            if (store.prefs.liveGuide && !c.title.url.startsWith(JELLYFIN_LIVE) && guide.channels.isNotEmpty()) Doing(tr("Choose its guide"), Icons.lines, 2) { nav.push(Screen.LiveGuidePick(c)) } else null,
        ), main = true) { ChannelLogo(c, 56.dp) }
    }
    /** What [c] shows from now on, each line playing it. */
    fun today(c: Channel, nav: Nav) {
        val now = store.platform.now()
        val left = guide.shows[c.title.key].orEmpty().filter { it.end > now }.take(24)
        nav.sheet = Sheet(tr("Today on {1}", c.title.name), null, left.map { p -> (clockText(p.start) + "  " + p.name + (p.episode?.let { "  ·  $it" } ?: "")) to { open(c, nav) } })
    }
}

/**
 * What a source's channel plays, from its page [d]: the one thing it has. Null where that is for the person to choose (more than one
 * episode, a list of titles, nothing at all, or what its extension plays itself): its page opens.
 */
fun channelPlay(t: Title, d: Details): Screen.Play? {
    if (d.title.type == OWN_PLAY || d.listing != null) return null
    val e = d.episodes.singleOrNull() ?: d.movieData?.takeIf { d.episodes.isEmpty() }?.let { Episode(t.name, null, null, it, null, null, null) } ?: return null
    return Screen.Play(d.title.copy(url = t.url, type = "Live", poster = d.title.poster ?: t.poster), listOf(e), 0, 0, d.background)
}

/** What Watch on Explore's page of a film plays in a source, from its page there [d], on from where it was left. Null where that is for the person to choose, as [channelPlay]: its page opens. */
fun filmPlay(store: Store, t: Title, d: Details): Screen.Play? {
    if (d.title.type == OWN_PLAY || d.listing != null || t.read) return null
    val e = d.episodes.singleOrNull() ?: d.movieData?.takeIf { d.episodes.isEmpty() }?.let { Episode(t.name, null, null, it, null, null, null) } ?: return null
    val own = d.title.copy(url = t.url, poster = d.title.poster ?: t.poster)
    return Screen.Play(own, listOf(e), 0, store.progress(own)?.takeIf { it.data == e.data }?.positionMs ?: 0, d.background)
}

/** A source's channel on its way (Akshay Sungat, Telegram: a playlist's played at once, an add-on's opened its page): its logo and name until the player takes its place. Back leaves it. */
@Composable
fun OpeningScreen(s: Screen.Opening, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val t = s.title
    val here = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { here.take() }
    LaunchedEffect(s) {
        val c = s.channel?.let { store.live.fresh(it) }
        if (c != null && c.plays) { nav.replace(s, store.live.plain(c)); return@LaunchedEffect }
        val t = c?.title ?: s.title
        val next = try { val d = store.known(t) ?: store.details(t); (if (s.film) filmPlay(store, t, d) else channelPlay(t, d)) ?: Screen.DetailsOf(t).also { it.details = d } }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { store.checkClock(); Screen.DetailsOf(t).also { it.failed = e.message ?: tr("Could not open this title") } }
        nav.replace(s, next)
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(here).focusable(), Alignment.Center) {
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
            if (t.poster != null) AsyncImage(t.poster, null, Modifier.size(120.dp), contentScale = ContentScale.Fit)
            Txt(t.name, type.row.copy(color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.widthIn(max = 420.dp), 2)
            Busy()
        }
        if (!store.platform.isTv) Box(Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(16.dp, 12.dp).pressable(25.dp) { nav.leave(s) }.smokeGlass(RoundedCornerShape(25.dp), Color(0x80101216), BUTTON_VEIL, lit = Ink.glass && store.prefs.lights.glass.player).size(50.dp), Alignment.Center) { Icon(Icons.back, 22.dp, Color.White) }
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
    val nowOn = LocalStore.current.platform; val look = cardLook
    Column(modifier.width(size)) {
        Box(Modifier.pressable(corner, onFocus = onFocus, onLong = onLong, grows = !ring, grown = grown, onClick = onClick).size(size).background(Ink.raised, shape).border(if (ring) 2.dp else 1.dp, if (ring) Ink.pandan else Ink.lineAt(.6f), shape), Alignment.Center) {
            // Its own logo, then iptv-org's where it has none or its own doesn't load (live40's StarHub ones); its letters after.
            // One that failed is remembered (LiveLogos.failed), so a tile drawn again goes straight to the one that loads, kept by the pictures' cache.
            val logos = LocalStore.current.live.logos
            val logo = logos.logos(c).firstOrNull()
            val failed = logo == null
            val context = coil3.compose.LocalPlatformContext.current
            val request = remember(logo) { logo?.let { coil3.request.ImageRequest.Builder(context).poster(if (c.title.source == LIVE && c.title.posterHeaders == null) c.title.copy(posterHeaders = logoHeaders) else c.title, it).build() } }
            if (!failed) AsyncImage(request, null, Modifier.fillMaxSize().padding(size * if (round) .22f else .16f), contentScale = ContentScale.Fit, onError = { logos.failed(logo!!) })
            else Txt(c.title.name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, type.title.copy(color = Ink.mute))
            // In Favourites: a small heart in its corner.
            if (pinned) Icon(Icons.heart, 13.dp, Ink.chili, Modifier.align(Alignment.TopEnd).padding(if (round) size * .12f else 7.dp))
        }
        Column(Modifier.fillMaxWidth().graphicsLayer { translationY = grown.value * makesRoom(size.toPx(), nowOn, look) }.padding(top = 8.dp, start = 2.dp, end = 2.dp)) {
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
        Txt(capitals(tr("Live")), type.small.copy(color = Color.White, fontWeight = FontWeight.Bold))
    }
}

/** Live TV's row on Home: what is pinned first, then the rest, and View more for them all. */
@Composable
fun LiveRow(nav: Nav, edge: Dp, first: FocusRequester? = null, onFocus: ((Channel) -> Unit)? = null) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    val row = remember(live.channels, store.prefs.liveOff, store.prefs.livePinned, store.prefs.liveHidden, store.prefs.liveGroups, store.prefs.liveRowFrom, store.saved.playlists, store.saved.liveKept, store.homeSources) { live.row() }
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
                    ChannelTile(c, size, if (i == 0 && first != null && moving == null) Modifier.focusRequester(first) else Modifier, ring = me, onFocus = onFocus?.let { f -> { f(c) } },
                        onLong = { arr.hold(c.title.key) }) { if (moving == null) live.open(c, nav, row) else if (me) done() else arr.moving = c.title.key }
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
    val page by produceState<LivePage?>(null, live.channels, store.prefs.liveOff, store.saved.playlists, store.homeSources, Lang.code, Labels.called, feed, group, query, own, store.prefs.livePinned, store.prefs.liveGroups, store.saved.liveKept, live.loading) {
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
            else Row(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Choice(Modifier); Box(Modifier.weight(1f)) { FindOnly(Modifier) } }
        }
        // The guide of the channels shown: a grid where there is room, a list on a phone.
        @Composable fun ColumnScope.Guide() { Box(Modifier.weight(1f).fillMaxWidth()) { if (wide) GuideGrid(shown, nav, start, edge) else GuideList(shown, nav, edge) } }
        // All, Favourites and the person's own groups (held: shown on Home, renamed, deleted), a new one; on a phone each playlist and source too.
        // A group can hold channels of any of them, so it is chosen here rather than among a playlist's groups.
        @Composable fun Groups(top: Dp = 12.dp) = Margins(start, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.padding(top = top).mouseDrags(drag).focusGroup(), drag, PaddingValues(start = start, end = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
            // On a phone it can be dragged though there is nothing in it, so that a folded top opens again.
            if (shown.isEmpty()) Column(if (split) Modifier else Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                    BoxWithConstraints { ChannelTile(c, maxWidth, pinned = c.title.key in store.prefs.livePinned, onFocus = { lit = i }, onLong = { live.held(c, nav) }, from = if (page?.gone?.contains(c.title.key) == true) tr("Not in its playlist now") else if (mixed) names[c.feed] ?: live.nameOf(c.feed, c.from) else null) { live.open(c, nav, if (query.isEmpty()) shown else emptyList()) } }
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
        // On a phone its top folds to the search and the groups as the channels are scrolled.
        else if (!wide) { val fold = rememberTopFold(); Column(Modifier.fillMaxSize().clearOfTop().folds(fold)) {
            FoldingTop(fold, nav, edge, 12.dp,
                { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Txt(tr("Live TV"), type.hero, Modifier.weight(1f), 2); LiveMark() } },
                { Box(Modifier.padding(start = edge, end = edge, top = 14.dp, bottom = if (guided) 10.dp else 0.dp)) { if (guided) Choice(Modifier.fillMaxWidth()) } },
                { FindOnly(Modifier) }, { Groups(0.dp) }) { if (!showGuide) { Kinds(); Heading() } }
            if (showGuide) Guide() else Channels()
        } }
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

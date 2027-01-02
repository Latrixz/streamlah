package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** StreamLah's sync (sync/). Before it moved it was skystream-sync, on the same database, kept for apps from before. */
const val SYNC_SERVER = "https://streamlah-sync.airroom.workers.dev"
/** How long a code to add a device is shown, counted down. */
const val OFFER_MS = 180_000L
/** How long a PIN shown for joining is good: ten minutes, as the page says. */
const val PIN_MS = 600_000L

/** What waits to be sent; null [data] is gone. */
@Serializable data class Out(val at: Long, val data: JsonObject? = null)
/** Ids are "kind|key". [at]: when each was last changed, here or elsewhere; the newest stands. */
@Serializable
data class SyncState(
    val code: String? = null, val cursor: Long = 0, val device: String = "", val lastAt: Long = 0,
    val at: Map<String, Long> = emptyMap(), val pending: Map<String, Out> = emptyMap(),
    /** Entries as they stand on the server, for what is only another app's, and for sources that aren't here yet. */
    val raw: Map<String, JsonObject> = emptyMap(),
    /** What other devices call a source. */
    val names: Map<String, String> = emptyMap(),
    /** Seen to the end here: nothing to go on with, though the entry stands. */
    val done: Set<String> = emptySet(),
    /** What brings titles, as every device last said it ([kitEntries], [playlistEntries]): by entry key, its plain text; "" is taken away. */
    val kits: Map<String, String> = emptyMap(),
    /** What brings titles here has gone up once: before, sync carried none of it. */
    val kitSent: Boolean = false,
    /** The keys here (TMDB, subtitles', OpenSubtitles' account, debrid) have gone up once: those added to sync later weren't sent by those already in it. */
    val keysSent: Boolean = false,
    /** Titles that had been pushed out of a full Keep watching, when it kept few, were looked for once ([Sync.pushedOut]). */
    val wide: Boolean = false,
    /** The kinds of entry this app could take in when it last synced ([kitKinds]): those it learnt since are looked for ([Sync.passedOver]). */
    val kinds: Set<String> = emptySet(),
    /** Extensions' own settings from elsewhere, done here ([settingKey]): not done again. */
    val taken: Map<String, String> = emptyMap(),
    /** Playlists kept from a file whose text has gone up in pieces (or came that way), by address: how many pieces. */
    val files: Map<String, Int> = emptyMap(),
    /** The way files go in pieces ([PIECES]): those sent before in another way go again. */
    val pieces: Int = 0,
    /** Parts this device leaves out of sync (Settings › Sync, What syncs): this device's own choice. */
    val off: Set<SyncPart> = emptySet(),
    /** What changed here in a part left out, kept with when it changed, to go when it is back ([Sync.resume]); and what came for it meanwhile, as it came. */
    val held: Map<String, Out> = emptyMap(), val heldIn: Map<String, JsonObject> = emptyMap(),
    /** Settings' entries as they stood before one was changed here in a part left out: what each setting was, to tell which changed where. */
    val heldFrom: Map<String, String> = emptyMap(),
    /** Another device removed this one: it no longer syncs, and is asked what becomes of what is here ([RemovedScreen]). */
    val removed: Boolean = false,
    /** The profiles that were synced when this device stopped: copies of those the other devices go on with, whose friends' key is theirs too. */
    val copies: Set<String> = emptySet(),
)
/**
 * Settings changed here while left out of sync ([ours]) and elsewhere meanwhile ([theirs]), each a JSON object of settings, from what they were ([from]):
 * each setting changed on one side only is that side's; one changed on both, the newer's ([oursNewer]). Null where either isn't settings.
 */
fun mergedSettings(from: String?, ours: String, theirs: String, oursNewer: Boolean): String? = runCatching {
    val o = Json.parseToJsonElement(ours).jsonObject; val t = Json.parseToJsonElement(theirs).jsonObject
    val b = from?.takeIf { it.isNotEmpty() }?.let { Json.parseToJsonElement(it).jsonObject }
    JsonObject((o.keys + t.keys).associateWith { k ->
        val x = o[k] ?: JsonNull; val y = t[k] ?: JsonNull; val was = b?.get(k) ?: JsonNull
        when { x == y -> x; b != null && x == was -> y; b != null && y == was -> x; oursNewer -> x; else -> y }
    }).toString()
}.getOrNull()
/**
 * What sync carries that a device can leave out: settings, extensions and sources (with sign-ins and keys), and what is watched and kept.
 * Profiles, friends, frames, device names and private spaces always go: without them the other devices wouldn't know who is who.
 */
enum class SyncPart(val word: String, val about: String) {
    Settings("Settings", "Player, subtitles, Home, languages, the look"),
    Sources("Extensions and sources", "Extensions, add-ons, websites, media servers, sign-ins"),
    Watching("Watch history and lists", "Keep watching, My list, Completed, bookmarks, the planner");
    val label get() = tr(word)
}
private val SOURCE_KINDS = setOf("SLr", "SLe", "SLa", "SLn", "SLg", "SLs", "SLx", "SLl", "SLu", "SLo", "SLM", "SLk", "SLR")
private val WATCH_KINDS = setOf("SLh", "SLb", "SLm", "SLc", "SLi", "SLN", "SLB", "SLGloss", "SLS", "SLw", "SLt", "SLO", "SLL", "SLBook", "SLHold", "SLSong", "SLWrong", "SLPlays")
private val OLD_KEYS = setOf("tmdb_api_key", "player_os_key", "player_subdl_key", "player_ss_key")
/** Which part an entry ("kind|key", as sent) is of; null: one that always goes. [friendKeys]: the profiles' keys for friends ([friendSecret]), which always go. */
fun partOf(id: String, friendKeys: Set<String> = emptySet()): SyncPart? {
    val kind = id.substringBefore('|'); val key = id.substringAfter('|')
    if (kind == "h" || kind == "b") return SyncPart.Watching
    if (kind != "k") return null
    val p = key.split('|'); val pre = p[0]
    return when {
        key in OLD_KEYS -> SyncPart.Sources
        isMusicKey(key) -> SyncPart.Watching
        pre == "SLv" -> if (key == PREFS_ENTRY || key == LIVE_ENTRY || key.startsWith("$LIVE_ENTRY|") || key.startsWith("SLv|own|")) SyncPart.Settings else null
        pre == "SLF" || pre == "SLY" || pre == "SLK" -> SyncPart.Settings
        pre in WATCH_KINDS -> SyncPart.Watching
        // Two kinds share a name: Completed (SLC|key) and chats (SLC|profile|key|id); a source's settings (SLq|kit|key) and a profile's frame (SLq|profile);
        // a music list's source (SLy|key) and what frames count (SLy|profile|device).
        pre == "SLC" -> if (p.size == 2) SyncPart.Watching else null
        pre == "SLq" -> if (p.size >= 3) SyncPart.Sources else null
        pre == "SLy" -> if (p.size == 2) SyncPart.Sources else null
        pre == "SLx" -> if (key in friendKeys) null else SyncPart.Sources
        pre in SOURCE_KINDS -> SyncPart.Sources
        else -> null
    }
}
@Serializable data class SyncDevice(val id: String, val name: String, val lastSeen: Long)
/** What came from other devices, for one profile. */
/** Collections that came: their names (null is deleted) and the titles in and out of them (null is out), by collection. */
class Lists { val names = LinkedHashMap<String, String?>(); val items = LinkedHashMap<String, LinkedHashMap<String, Title?>>() }
/** StreamLah's own collections ride with the sealed keys: SkyStream Dev passes over keys it doesn't know, and the server takes no new kind. */
fun listKey(profile: String, id: String) = "SLc|$profile|$id"
fun itemKey(profile: String, id: String, t: Title) = "SLi|$profile|$id|" + md5(t.key)
/** A collection's Up next and how it opens ([OwnList.order], [OwnList.grid]): an entry of its own beside its name and titles, newest wins. */
fun orderKey(profile: String, id: String) = "SLN|$profile|$id"
fun orderEntries(profile: String, all: List<OwnList>) = all.filter { it.order.isNotEmpty() || it.grid || it.fill != null || it.left.isNotEmpty() || it.goal != null || it.hidden || it.sort != null || it.media != null || !it.updates || it.away || it.place > 0 }.associate { c ->
    orderKey(profile, c.id) to JsonObject(mapOf("o" to JsonArray(c.order.map(::JsonPrimitive)), "g" to JsonPrimitive(c.grid)) +
        (if (c.fill != null) mapOf("f" to JsonPrimitive(c.fill)) else emptyMap()) + (if (c.left.isNotEmpty()) mapOf("x" to JsonArray(c.left.map(::JsonPrimitive))) else emptyMap()) + (if (c.hidden) mapOf("h" to JsonPrimitive(true)) else emptyMap()) + (if (!c.updates) mapOf("u" to JsonPrimitive(false)) else emptyMap()) +
        (if (c.away) mapOf("v" to JsonPrimitive(true)) else emptyMap()) + (if (c.place > 0) mapOf("p" to JsonPrimitive(c.place)) else emptyMap()) + (c.sort?.let { mapOf("r" to JsonPrimitive(it)) } ?: emptyMap()) +
        (c.media?.let { mapOf("m" to JsonPrimitive(it)) } ?: emptyMap()) +
        // Its goal, and what of it was watched this week.
        (c.goal?.let { g -> mapOf("w" to JsonObject(mapOf("n" to JsonPrimitive(g.perWeek), "b" to JsonPrimitive(g.by), "k" to JsonPrimitive(g.week), "s" to JsonArray(g.seen.map(::JsonPrimitive))))) } ?: emptyMap())).toString() }
/** [cs] as sync's entries ([want]) order them and open them; one taken away ("") is back to the order they were saved in. */
fun ordersWith(profile: String, cs: List<OwnList>, want: Map<String, String>): List<OwnList> = cs.map { c ->
    val v = want[orderKey(profile, c.id)] ?: return@map c
    if (v.isEmpty()) return@map c.copy(order = emptyList(), grid = false, fill = null, left = emptyList(), goal = null, hidden = false, sort = null, media = null, updates = true, away = false, place = 0)
    val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: return@map c
    val w = o["w"] as? JsonObject
    c.copy(order = (o["o"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, grid = (o["g"] as? JsonPrimitive)?.booleanOrNull ?: false,
        fill = (o["f"] as? JsonPrimitive)?.contentOrNull, left = (o["x"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        goal = w?.let { Goal((it["n"] as? JsonPrimitive)?.intOrNull ?: 0, (it["b"] as? JsonPrimitive)?.longOrNull ?: 0, (it["k"] as? JsonPrimitive)?.longOrNull ?: 0,
            (it["s"] as? JsonArray).orEmpty().mapNotNull { e -> (e as? JsonPrimitive)?.contentOrNull }) }?.takeIf { it.on },
        hidden = (o["h"] as? JsonPrimitive)?.booleanOrNull ?: false, sort = (o["r"] as? JsonPrimitive)?.contentOrNull, media = (o["m"] as? JsonPrimitive)?.contentOrNull, updates = (o["u"] as? JsonPrimitive)?.booleanOrNull ?: true,
        away = (o["v"] as? JsonPrimitive)?.booleanOrNull ?: false, place = (o["p"] as? JsonPrimitive)?.intOrNull ?: 0)
}
/** My list's planners ([Saved.plans]) as sync's entries: each once chosen, as a collection's order is ([orderKey]). */
fun planEntries(profile: String, all: List<OwnList>) = all.associate { c ->
    orderKey(profile, c.id) to JsonObject(mapOf("o" to JsonArray(c.order.map(::JsonPrimitive)), "g" to JsonPrimitive(c.grid)) + (c.sort?.let { mapOf("r" to JsonPrimitive(it)) } ?: emptyMap())).toString() }
/** [plans] as sync's entries have them: one taken away ("") is back to opening on its posters in the order saved. */
fun plansWith(profile: String, plans: List<OwnList>, want: Map<String, String>): List<OwnList> {
    val came = want.filterKeys { it.startsWith(orderKey(profile, "")) && isPlan(it.removePrefix(orderKey(profile, ""))) }
    if (came.isEmpty()) return plans
    val out = LinkedHashMap(plans.associateBy { it.id })
    for ((k, v) in came) {
        val id = k.removePrefix(orderKey(profile, ""))
        val o = if (v.isEmpty()) null else runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull()
        if (o == null) { if (v.isEmpty()) out.remove(id); continue }
        out[id] = OwnList(id, "", order = (o["o"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, grid = (o["g"] as? JsonPrimitive)?.booleanOrNull ?: true, sort = (o["r"] as? JsonPrimitive)?.contentOrNull)
    }
    return out.values.toList()
}
class Arrived {
    val history = LinkedHashMap<String, JsonObject?>(); val library = LinkedHashMap<String, JsonObject?>(); val marks = ArrayList<JsonObject>()
    /** Manga, StreamLah's own, by md5 of its title's key: where it was read to, in My list, and its chapters' marks. */
    val readings = LinkedHashMap<String, Progress?>(); val books = LinkedHashMap<String, Title?>(); val pages = LinkedHashMap<String, Map<String, Float>>()
}
/** A manga's place, its being in My list, and its chapters read: entries of StreamLah's own, which SkyStream Dev passes over. */
fun readKey(profile: String, t: Title) = "SLh|$profile|" + md5(t.key)
fun bookKey(profile: String, t: Title) = "SLb|$profile|" + md5(t.key)
fun pagesKey(profile: String, key: String) = "SLm|$profile|" + md5(key)
/** How long a place in what is playing or read waits to go up, while nothing else is waiting. */
const val PLACES_EVERY = 120_000L
/** How long sync goes without taking what it has again (Sync.run), where nothing came: what failed to install is tried again. */
const val TAKE_AGAIN = 10 * 60_000L
/**
 * While the player is open, places wait this long instead: leaving the player (or the app) sends them at once, and they are kept on the device
 * (sync.json) till then, so this only matters to a device that is cut off mid-play and never opened again. Sent every minute or two, playback was
 * most of the server's writes; a film shorter than this goes up once.
 */
const val PLAYING_EVERY = 15 * 60_000L
/** An entry that is only a place in what is played or read: history, episodes' places and pages seen, and the time watched (counted a minute at a time while playing). */
fun onlyPlace(id: String) = id.startsWith("h|") || id.startsWith("k|SLh|") || id.startsWith("k|SLm|") || id.startsWith("k|SLz|") || onlyHeard(id)
/** The time listened alone: music plays for hours with nothing else to send, so it waits as places do while the player is open ([PLAYING_EVERY]). */
fun onlyHeard(id: String) = id.startsWith("k|SLHeard|") || id.startsWith("k|$PLAYS_KIND|")

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

/**
 * What brings titles goes between StreamLah devices as sealed entries of its own (SkyStream Dev passes over them): the lists of extensions,
 * the extensions installed from them, Stremio add-ons and Nuvio lists, each of a kit ("s" for what profiles share, else the profile's id);
 * Live TV's playlists for all. Only what says which one it is goes: each device fetches and installs it itself.
 */
fun kitId(p: Profile) = if (p.ownExtensions) p.id else "s"
fun Saved.kitId() = kitId(ordered(profiles).firstOrNull { it.id == profile } ?: Profile(MAIN))
private val kitKinds = setOf("SLr", "SLe", "SLa", "SLn", "SLl", "SLv", "SLs", "SLx", "SLq", "SLw", "SLt", "SLo", "SLg", "SLu", "SLy", "SLp", "SLz", "SLd", "SLj", "SLC", "SLB", "SLP", "SLW", "SLV", "SLN", "SLS", "SLM", "SLO", "SLF", "SLY", "SLK", "SLR", "SLL", "SLTabs", "SLBook", "SLHold", "SLSong", "SLRate", "SLWrong", "SLHeard", "SLGloss", "SLPlays")
fun repoKey(kit: String, url: String) = "SLr|$kit|" + md5(url.trimEnd('/'))
fun extKey(kit: String, repo: String, name: String) = "SLe|$kit|" + md5(repo.trimEnd('/') + "|" + name)
fun addonKey(kit: String, base: String) = "SLa|$kit|" + md5(base.trimEnd('/'))
fun nuvioKey(kit: String, url: String) = "SLn|$kit|" + md5(url)
fun playlistKey(url: String) = "SLl|" + md5(url)
/** Music's lists of sources, and the sources turned on from them: the same on every device, as Live TV's playlists are. */
fun musicListKey(url: String) = "SLu|" + md5(url.trimEnd('/'))
fun musicSourceKey(list: String, id: String) = "SLy|" + md5(list.trimEnd('/') + "|" + id)
fun musicListEntries(lists: List<MusicList>, on: List<MusicPlugin>): Map<String, String> =
    lists.associate { musicListKey(it.url) to JsonObject(mapOf("url" to JsonPrimitive(it.url))).toString() } +
        on.associate { musicSourceKey(it.list, it.info.id) to JsonObject(mapOf("list" to JsonPrimitive(it.list), "id" to JsonPrimitive(it.info.id))).toString() }
private fun plain(vararg x: Pair<String, JsonElement>) = JsonObject(mapOf(*x)).toString()
/** The list an installed extension came from; those from before lists were kept apart, the first that has it. */
fun Kit.repoOf(i: Installed) = i.repo ?: repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } }?.url
/** What an extension keeps of its own (a SkyStream plugin's preferences, an LNReader plugin's storage): bigger ones stay on their device. */
fun pluginKey(kit: String, repo: String, name: String) = "SLq|$kit|" + md5(repo.trimEnd('/') + "|" + name)
private const val PLUGIN_MOST = 32_000
/**
 * A CloudStream extension's sources as the device that installed it found them, sent with it: another device with the same
 * version only fetches its file and lists them at once (Store.takeKit), the engine loading it when it is first used, as it does
 * every extension after a start, and naming its sources anew then. Not one that is the way out of every request (loaded as the app
 * starts), nor the other kinds, which are made ready as they are installed.
 */
fun sourcesSent(i: Installed): JsonArray? {
    if (i.network || i.sources.isEmpty() || i.sources.any { it.manga != null || it.sky || it.novel || it.myo || it.vega || it.addon != null || it.server != null }) return null
    return JsonArray(i.sources.map { s -> JsonObject(listOfNotNull("name" to JsonPrimitive(s.name), s.lang?.let { "lang" to JsonPrimitive(it) }, "main" to JsonPrimitive(s.hasMainPage),
        "sections" to JsonArray(s.sections.map(::JsonPrimitive)), "types" to JsonArray(s.types.map(::JsonPrimitive))).toMap()) })
}
/** The sources [x] (an extension's entry) says it has, for [info] where it is the version that was sent; null where they must be found by loading it. */
fun sourcesSent(x: JsonObject, info: PluginInfo, key: String): List<Source>? {
    if ((x["version"] as? JsonPrimitive)?.intOrNull != info.version) return null
    fun texts(o: JsonObject, k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    return (x["sources"] as? JsonArray).orEmpty().mapNotNull { e -> val o = e as? JsonObject ?: return@mapNotNull null
        Source((o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null, key, (o["lang"] as? JsonPrimitive)?.contentOrNull, (o["main"] as? JsonPrimitive)?.booleanOrNull == true,
            texts(o, "sections"), info.iconUrl?.replace("%size%", "128"), texts(o, "types")) }.ifEmpty { null }
}
fun kitEntries(kit: String, k: Kit): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (i in k.installed) { val r = k.repoOf(i) ?: continue; if (i.prefs.isEmpty()) continue
        plain("prefs" to JsonObject(i.prefs.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) })).takeIf { it.length <= PLUGIN_MOST }?.let { out[pluginKey(kit, r, i.info.internalName)] = it } }
    for (r in k.repos) out[repoKey(kit, r.url)] = plain("url" to JsonPrimitive(r.url))
    for (i in k.installed) { val r = k.repoOf(i) ?: continue; val sent = sourcesSent(i)
        out[extKey(kit, r, i.info.internalName)] = plain(*(listOf("repo" to JsonPrimitive(r), "name" to JsonPrimitive(i.info.internalName)) +
            (sent?.let { listOf("version" to JsonPrimitive(i.info.version), "sources" to it, "settings" to JsonPrimitive(i.hasSettings)) } ?: emptyList()) +
            // Turned off by the person ([Installed.off]): said only then, so the entries of those on stay as they were.
            (if (i.off) listOf("off" to JsonPrimitive(true)) else emptyList())).toTypedArray()) }
    for (a in k.addons) out[addonKey(kit, a.base)] = plain("base" to JsonPrimitive(a.base), "off" to JsonPrimitive(a.off))
    for (l in k.nuvio) out[nuvioKey(kit, l.url)] = plain("url" to JsonPrimitive(l.url), "turned" to JsonArray(l.turned.sorted().map(::JsonPrimitive)), "values" to JsonObject(l.values.entries.sortedBy { it.key }.associate { it.key to it.value }), "pinned" to JsonArray(l.pinned.map(::JsonPrimitive)))
    return out
}
/** A playlist kept from a file goes too: its text follows in pieces ([partKey]). */
fun playlistEntries(all: List<Playlist>) = all.associate { playlistKey(it.url) to plain("url" to JsonPrimitive(it.url), "name" to JsonPrimitive(it.name)) }
/**
 * Live TV as every profile has it: the programme guide on or off, its addresses, and channels' guides chosen by hand. With them, for
 * versions from before each profile had its own ([liveKey]), what is the first profile's ([liveOwn]).
 */
const val LIVE_ENTRY = "SLv|live"
fun liveEntry(s: Saved) = liveEntry(if (s.profile == MAIN || !s.prefs.profileSettings) s.prefs else s.ownLive[MAIN]?.let { withLive(s.prefs, it) } ?: s.prefs)
fun liveEntry(p: Prefs) = plain("home" to JsonPrimitive(p.liveHome), "pinned" to JsonArray(p.livePinned.map(::JsonPrimitive)),
    "hidden" to JsonArray(p.liveHidden.sorted().map(::JsonPrimitive)), "off" to JsonArray(p.liveOff.sorted().map(::JsonPrimitive)),
    "groups" to JsonArray(p.liveGroups.map { g -> JsonObject(mapOf("id" to JsonPrimitive(g.id), "name" to JsonPrimitive(g.name), "keys" to JsonArray(g.keys.map(::JsonPrimitive)))) }),
    "row" to JsonPrimitive(p.liveRowFrom), "guide" to JsonPrimitive(p.liveGuide), "guides" to JsonArray(p.liveGuides.map(::JsonPrimitive)),
    "guideOf" to JsonObject(p.liveGuideOf.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) }))
/**
 * What of Live TV is each profile's own (Akshay Sungat, Telegram: the family's favourite channels were on their own profile too): its row on Home,
 * on or not; Favourites in their order, those taken out of the row, the playlists and sources left out; its groups, and the one the row shows.
 * An entry each ([liveKey]), apart from its other settings ([own]): one entry holds only so much. Shared as those are ([Prefs.profileSettings]).
 */
fun liveOwn(p: Prefs) = JsonObject(Json.parseToJsonElement(liveEntry(p)).jsonObject.filterKeys { it in LIVE_OWN }).toString()
private val LIVE_OWN = setOf("home", "pinned", "hidden", "off", "groups", "row")
fun liveKey(profile: String) = "$LIVE_ENTRY|$profile"
/** [p] with a profile's own part of Live TV, from [plain] ([liveOwn], or the whole [liveEntry]); what it doesn't say (a version without groups) stays. */
fun withLive(p: Prefs, plain: String): Prefs = runCatching {
    val x = Json.parseToJsonElement(plain).jsonObject
    fun words(k: String) = (x[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    p.copy(liveHome = (x["home"] as? JsonPrimitive)?.booleanOrNull ?: p.liveHome, livePinned = words("pinned") ?: p.livePinned, liveHidden = words("hidden")?.toSet() ?: p.liveHidden,
        liveOff = words("off")?.toSet() ?: p.liveOff, liveGroups = liveGroupsOf(x) ?: p.liveGroups, liveRowFrom = (x["row"] as? JsonPrimitive)?.contentOrNull ?: p.liveRowFrom)
}.getOrDefault(p)
/** Every profile's own part of Live TV that is known, as sync's entries: the one in use's as it is, the others' as they were left; where they share one set, all the same. */
fun liveOwnEntries(s: Saved): Map<String, String> = (if (!s.prefs.profileSettings) (s.profiles.map { it.id } + s.profile).associateWith { liveOwn(s.prefs) }
    else s.ownLive.filterKeys { k -> k == MAIN || s.profiles.any { it.id == k } } + (s.profile to liveOwn(s.prefs))).mapKeys { liveKey(it.key) }
/** The profiles there are, each with a part of Live TV of its own: from a version before that, or from one set for all, each starts with what all had. */
fun liveApart(s: Saved): Saved = if (!s.prefs.profileSettings || s.ownLive.isNotEmpty()) s
    else ordered(s.profiles).filter { it.id != s.profile }.let { all -> if (all.isEmpty()) s else liveOwn(s.prefs).let { mine -> s.copy(ownLive = all.associate { it.id to mine }) } }
/** The channels, by title key, that profiles other than the one in use have in Favourites or a group: kept ([Saved.liveKept]) for them. */
fun liveKeysElsewhere(s: Saved): Set<String> = if (!s.prefs.profileSettings) emptySet() else s.ownLive.filterKeys { it != s.profile }.values.flatMapTo(HashSet()) { v -> withLive(Prefs(), v).let { p -> p.livePinned + p.liveGroups.flatMap { it.keys } } }
/** The groups in Live TV's entry; null where it came from a version without them. */
fun liveGroupsOf(x: JsonObject): List<LiveGroup>? = (x["groups"] as? JsonArray)?.mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
    LiveGroup(text("id") ?: return@mapNotNull null, text("name").orEmpty(), (o["keys"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
}
/** A channel of Live TV's groups as it was kept ([Saved.liveKept]): an entry each, as [LIVE_ENTRY] holds only so much; "" once it is in none. */
fun liveKeptKey(key: String) = "SLK|" + md5(key)
fun liveKeptEntries(all: Map<String, Channel>) = all.entries.associate { (k, c) -> liveKeptKey(k) to whole.encodeToString(Channel.serializer(), c) }
/** [here]'s with those of [came] (sync's entries); one taken away elsewhere ("") goes. */
fun liveKeptWith(here: Map<String, Channel>, came: Map<String, String>): Map<String, Channel> {
    val out = LinkedHashMap(here); val ids = here.keys.associateBy(::liveKeptKey)
    for ((k, v) in came) { if (!k.startsWith("SLK|")) continue
        if (v.isEmpty()) { ids[k]?.let(out::remove); continue }
        val c = runCatching { whole.decodeFromString(Channel.serializer(), v) }.getOrNull() ?: continue
        if (liveKeptKey(c.title.key) == k) out[c.title.key] = c }
    return out
}
private val LIVE_DEFAULT = liveEntry(Prefs())
private val LIVE_OWN_DEFAULT by lazy { liveOwn(Prefs()) }
/** The person's own servers (Jellyfin, Emby, Plex, shares), as they are kept: their passwords go apart, as [secretKey]. */
fun serverKey(id: String) = "SLs|" + md5(id)
private val whole = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
fun serverEntries(all: List<MediaServer>) = all.associate { serverKey(it.id) to whole.encodeToString(MediaServer.serializer(), it) }
fun serverOf(plain: String) = runCatching { whole.decodeFromString(MediaServer.serializer(), plain) }.getOrNull()
/** A secret of this device's: a profile's sign-ins to trackers ([trackerSecrets]), a server's password ("server-<id>"), a profile's key for friends ([friendSecret]). */
fun secretKey(name: String) = "SLx|" + md5(name)
fun secretEntry(name: String, v: String) = plain("name" to JsonPrimitive(name), "v" to JsonPrimitive(v))
fun secretNames(profiles: List<Profile>, servers: List<MediaServer>) = profiles.flatMap { trackerSecrets(it.id) } + servers.map { "server-${it.id}" } + profiles.map { friendSecret(it.id) }
/**
 * Settings each profile has of its own, the same on all its devices ([profilePrefsKey], [Saved.ownPrefs]): how it watches, listens and reads (sound, subtitles
 * and their look, what plays next, speed, streams, the readers), its Home, its library's order, its language and whether it sees NSFW.
 * Each profile on a device used to share these, one changing them for all (the owner: the audio's and subtitles' language).
 */
private val OWN = listOf("showSubtitles", "subtitleLang", "subtitleToo", "timeBySpeech", "audio", "audioToo", "size", "ground", "raise", "boost", "effects", "autoNext", "skipFiller", "stillAsk",
    "speeds", "listenSpeed", "skips", "autoSkip", "step", "text", "textSolid", "edge", "subtitles", "bold", "font", "box", "boxTint", "textRgb", "edgeRgb", "edgeSolid", "boxRgb",
    "pauseDetails", "startRating", "startAdvice", "bullets", "bulletSize", "bulletSpeed", "hide", "chooseStream", "playFirst", "playLast", "streamLangs", "streamLikeSound", "streamQualities", "streamHideOthers",
    "history", "spoilers", "orders", "librarySort", "libraryOnly", "language", "sayLabels", "adult",
    "reader", "readingOf", "bookSize", "bookLines", "paper", "bookSerif", "bookWide", "bookRate", "bookSpeed", "bookAwake", "bookVolumeKeys", "bookVolumeInverted", "bookTint", "bookTintStrength",
    "bookTapZones", "bookPages", "bookSides", "bookEnds", "ambience", "mangaTranslate", "novelTranslate", "translateTo",
    "homeStyle", "homeRows", "homeOff", "homeMix", "rowsOff", "catalogs", "heroTrailers", "hideSidePoster", "trailer", "posterSizes", "posters", "hiddenTabs", "dock", "dockHides",
    "media", "hiddenMedia", "categories", "mediaColours", "mediaTints", "mediaSource", "mediaOrder", "browser")
/** A profile's own settings ([OWN]) as sync's entry ([profilePrefsKey]): newest wins; a profile taken away, "". */
fun profilePrefsKey(profile: String) = "SLv|own|$profile"
fun own(p: Prefs): String {
    val o = whole.encodeToJsonElement(Prefs.serializer(), deviceOnlyOut(p)).jsonObject
    return JsonObject(OWN.associateWith { k -> o[k] ?: JsonNull }).toString()
}
/** [p] with the profile's own settings of [plain] (from [own]); what it doesn't say stays, and what is this device's alone ([deviceOnlyOut]). */
fun withOwn(p: Prefs, plain: String): Prefs = runCatching {
    val mine = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject
    val got = prefsMoved(Json.parseToJsonElement(plain).jsonObject, mine).filter { (k, v) -> k in OWN && !(k in BAR && v is JsonNull) }
    deviceOnlyKept(p, whole.decodeFromJsonElement(Prefs.serializer(), JsonObject(mine + got)))
}.getOrDefault(p)
/** A phone's bar (its style, Hide while scrolling): each profile's own only since after the rest of [OWN], and nothing a television or computer can set. */
private val BAR = listOf("dock", "dockHides")
/** [plain] (from [own]) with the bar [from] says, another such text: a version before the bar was each profile's doesn't say it, and the profile keeps the one it had. */
fun barKept(plain: String, from: String): String = runCatching {
    val o = Json.parseToJsonElement(plain).jsonObject
    fun said(k: String) = o[k].let { it != null && it !is JsonNull }
    if (BAR.all(::said)) plain else JsonObject(o + Json.parseToJsonElement(from).jsonObject.filterKeys { it in BAR && !said(it) }).toString()
}.getOrDefault(plain)
/** [plain] as a device without such a bar says it: with the bar the others [known] to have said, else with none, so that its untouched one never takes a phone's place. */
internal fun barOfOthers(plain: String, known: String?): String = runCatching {
    val said = JsonObject(Json.parseToJsonElement(plain).jsonObject - BAR.toSet()).toString()
    if (known.isNullOrEmpty()) said else barKept(said, known)
}.getOrDefault(plain)
/** Every profile kept here with a bar: one left before each had its own has the one all of them had. */
fun barsApart(s: Saved): Saved = if (s.ownPrefs.isEmpty()) s else own(s.prefs).let { all -> s.copy(ownPrefs = s.ownPrefs.mapValues { barKept(it.value, all) }) }
/** What inside a profile's own settings is this device's alone, set back as the app has it: the Browser's Let pages be inspected. */
private fun deviceOnlyOut(p: Prefs) = p.copy(browser = p.browser.copy(inspect = false))
private fun deviceOnlyKept(was: Prefs, now: Prefs) = now.copy(browser = now.browser.copy(inspect = was.browser.inspect))
/** Each profile's own settings: the one in use's as they are, the others' as they were left ([Saved.ownPrefs]); a profile never left here has none yet.
 *  Where every profile shares one set ([Prefs.profileSettings] off), every profile's are the one in use's. */
fun Saved.ownAll(): Map<String, String> = if (!prefs.profileSettings) (profiles.map { it.id } + profile).associateWith { own(prefs) }
    else ownPrefs.filterKeys { k -> profiles.any { it.id == k } } + (profile to own(prefs))
/** [s] after its settings came or changed: sharing one set from now, what each profile kept of its own is let go (turned back, each starts from the one set). */
fun sharedNow(was: Prefs, s: Saved) = if (was.profileSettings && !s.prefs.profileSettings && (s.ownPrefs.isNotEmpty() || s.ownLive.isNotEmpty())) s.copy(ownPrefs = emptyMap(), ownLive = emptyMap())
    else if (!was.profileSettings && s.prefs.profileSettings) liveApart(s) else s
fun profilePrefsEntries(s: Saved) = s.ownAll().mapKeys { profilePrefsKey(it.key) }
/** Settings that are the person's rather than the device's and the same for every profile (each profile's own are [OWN]; its look and player's look go with it too:
 *  Profile.look, Profile.player): where skip times come from, searching, the sources' places, labels, translation's service, Explore. */
private val PERSONAL = listOf("profileSettings", "orders", "librarySort", "libraryOnly", "showSubtitles", "subtitleLang", "subtitleToo", "timeBySpeech", "audio", "audioToo", "size", "ground", "raise", "boost", "effects", "autoNext", "skipFiller", "speeds", "listenSpeed", "skips", "aniSkip", "introDb", "sendSkips", "autoSkip", "matchNames", "hdCovers",
    "history", "downloadsBar", "downloadsSay", "checkNew", "notifyNew", "autoUpdate", "step", "early", "hints", "elsewhere", "sayElsewhere", "lookOnPage", "streamWait", "reuseLinks", "reuseHours", "hide", "chooseStream", "playFirst", "playLast", "streamLangs", "streamLikeSound", "streamQualities", "streamHideOthers", "text", "textSolid", "edge", "subtitles", "bold", "font", "box", "boxTint", "textRgb", "edgeRgb", "edgeSolid", "boxRgb",
    "posterSizes", "hiddenTabs", "media", "hiddenMedia", "categories", "mediaColours", "mediaTints", "mediaSource", "placed", "mediaOrder", "watchOrder", "language", "sayLabels", "exploreAnime", "exploreManga", "exploreNovels", "exploreShorts", "exploreLanguage", "exploreCountry", "exploreFrom", "explorer", "swipeOne", "bullets", "bulletSize", "bulletSpeed", "encoding", "readingOf", "reader", "adult", "spaceLine",
    "bookSize", "bookLines", "paper", "bookSerif", "bookWide", "bookRate", "bookSpeed", "bookAwake", "bookVolumeKeys", "bookVolumeInverted", "bookTint", "bookTintStrength", "bookTapZones", "bookPages", "bookSides", "bookEnds", "ambience", "mangaTranslate", "novelTranslate", "translateTo", "translator", "pagesOnline", "aiStyle", "aiPrompt", "onlineVoices", "pauseDetails", "openingStreams", "wholeStreamNames", "startRating", "startAdvice", "directory", "picksClosed", "heroTrailers", "hideSidePoster", "trailer", "homeStyle", "addonGroups", "catalogs", "spoilers", "homeRows", "homeOff", "homeMix", "rowsOff", "themes", "fillOffered", "snow", "christmas", "app", "roomBack", "accentBack", "christmasOffered", "greetedYear") - OWN.toSet()
const val PREFS_ENTRY = "SLv|prefs"
/**
 * What the person called a device, as an entry of its own for each: in the settings' entry, a device that changed any other setting
 * before it heard of a new name sent the old one back, and the name came undone.
 */
fun nameKey(device: String) = "SLv|name|$device"
fun nameEntries(all: Map<String, String>) = all.entries.associate { (id, n) -> nameKey(id) to n }
/** [here]'s names with those of [came] (sync's entries): a name given elsewhere stands, one taken away there ("") goes. */
fun namesWith(here: Map<String, String>, came: Map<String, String>): Map<String, String> {
    val out = LinkedHashMap(here)
    for ((k, v) in came) { if (!k.startsWith("SLv|name|")) continue; val id = k.removePrefix("SLv|name|"); if (v.isEmpty()) out.remove(id) else out[id] = v }
    return out
}
fun personal(p: Prefs): String {
    val o = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject
    // One set to none is said as null: left out, the others kept theirs.
    return JsonObject(PERSONAL.associateWith { k -> o[k] ?: JsonNull }).toString()
}
private val PERSONAL_DEFAULT by lazy { personal(Prefs()) }
/** A profile's own settings as the app has them: a device joining with these doesn't send them over another's. */
private val OWN_DEFAULT by lazy { own(Prefs()) }
/** Whether settings written so are [plain], but for the languages of the app and of subtitles (LanguageChoice.kt). */
internal fun onlyLanguages(v: String, plain: String): Boolean = runCatching {
    fun rest(t: String) = Json.parseToJsonElement(t).jsonObject - setOf("language", "showSubtitles", "subtitleLang")
    rest(v) == rest(plain)
}.getOrDefault(false)
/** A settings' entry never sent is the app's own: what it is said to have been. */
fun settingsDefault(key: String) = when { key == PREFS_ENTRY -> PERSONAL_DEFAULT; key == LIVE_ENTRY -> LIVE_DEFAULT; key.startsWith("$LIVE_ENTRY|") -> LIVE_OWN_DEFAULT; key.startsWith("SLv|own|") -> OWN_DEFAULT; else -> "" }
/** [p] with the person's settings of [plain] (from [personal]); what it doesn't say stays. A profile's own ([OWN]) from a version before them
 *  (and the category it chose, "media" or "mediaNew") are left: they are each profile's now ([withOwn]). */
fun withPersonal(p: Prefs, plain: String): Prefs = runCatching {
    val mine = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject
    val got = prefsMoved(Json.parseToJsonElement(plain).jsonObject, mine).filterKeys { it in PERSONAL }
    whole.decodeFromJsonElement(Prefs.serializer(), JsonObject(mine + got))
}.getOrDefault(p)
/** A profile's searches, newest first. */
fun searchKey(profile: String) = "SLw|$profile"
fun searchEntry(all: List<String>) = JsonArray(all.map(::JsonPrimitive)).toString()
/** Which title a person said a video is, for its subtitles and skips. */
fun matchKey(title: String) = "SLt|" + md5(title)
fun matchEntries(all: Map<String, Match>) = all.entries.associate { (k, m) -> matchKey(k) to plain("key" to JsonPrimitive(k), "match" to whole.encodeToJsonElement(Match.serializer(), m)) }
fun matchOf(plain: String) = runCatching { val o = Json.parseToJsonElement(plain).jsonObject; o.text("key")!! to whole.decodeFromJsonElement(Match.serializer(), o["match"]!!) }.getOrNull()
/** A title whose source's own poster the person keeps rather than a sharper one ([Saved.ownCovers]). */
fun ownCoverKey(title: String) = "SLO|" + md5(title)
fun ownCoverEntries(all: Set<String>) = all.associate { ownCoverKey(it) to plain("key" to JsonPrimitive(it)) }
/** [here]'s with those of [came] (sync's entries): one kept elsewhere is kept here, one given up there ("") is given up here. */
fun ownCoversWith(here: Set<String>, came: Map<String, String>): Set<String> =
    here.filterTo(LinkedHashSet()) { came[ownCoverKey(it)] != "" } + came.filter { (k, v) -> k.startsWith("SLO|") && v.isNotEmpty() }.values.mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject.text("key") }.getOrNull() }
/**
 * One of an extension's own settings: a CloudStream extension's ([kind] "c", by its store of preferences) or a Mihon source's
 * ("m", by the source's id). Only those the person changed go: they are told apart from what an extension keeps by itself.
 */
fun settingKey(kind: String, store: String, key: String) = "SLg|$kind|" + md5("$store|$key")
fun settingEntry(of: String, store: String, key: String, value: JsonElement) = plain("of" to JsonPrimitive(of), "store" to JsonPrimitive(store), "key" to JsonPrimitive(key), "value" to value)
/** What a CloudStream extension's settings screen changed, from [before] to [after]: by [settingKey]. */
fun settingsChanged(of: String, before: Map<String, Map<String, String>>, after: Map<String, Map<String, String>>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (store in before.keys + after.keys) {
        val b = before[store].orEmpty(); val a = after[store].orEmpty()
        for (k in b.keys + a.keys) if (b[k] != a[k] && (a[k]?.length ?: 0) <= 16_000) out[settingKey("c", store, k)] = settingEntry(of, store, k, a[k]?.let(::JsonPrimitive) ?: JsonNull)
    }
    return out
}
/** Whether a profile has extensions of its own. */
fun ownKey(profile: String) = "SLo|$profile"
fun ownEntries(all: List<Profile>) = all.associate { ownKey(it.id) to if (it.ownExtensions) "1" else "0" }
/** A profile's own picture: its name ([Profile.photo]); its text goes in pieces, as a playlist file's does ([photoUrl]). */
fun photoKey(profile: String) = "SLp|$profile"
fun photoEntries(all: List<Profile>) = all.mapNotNull { p -> p.photo?.let { photoKey(p.id) to it } }.toMap()
/** How long a profile has watched on one device ([Saved.watched], by "profile|device"): each device sends only its own count, which only grows. */
fun watchKey(key: String) = "SLz|$key"
fun watchEntries(all: Map<String, Long>) = all.entries.associate { (k, v) -> watchKey(k) to v.toString() }
/** [here]'s counts with those of [came] (sync's entries, or a backup's): the larger of each stands; a count taken away elsewhere ("") goes. */
fun watchedWith(here: Map<String, Long>, came: Map<String, String>) = countsWith("SLz|", here, came)
/** The time listened ([Saved.listened]), kept and put together as the time watched. */
fun listenKey(key: String) = "SLHeard|$key"
fun listenEntries(all: Map<String, Long>) = all.entries.associate { (k, v) -> listenKey(k) to v.toString() }
fun listenedWith(here: Map<String, Long>, came: Map<String, String>) = countsWith("SLHeard|", here, came)
private fun countsWith(kind: String, here: Map<String, Long>, came: Map<String, String>): Map<String, Long> {
    val out = LinkedHashMap(here)
    for ((k, v) in came) { if (!k.startsWith(kind)) continue; val key = k.removePrefix(kind)
        if (v.isEmpty()) out.remove(key) else v.toLongOrNull()?.let { n -> out[key] = maxOf(n, out[key] ?: 0) } }
    return out
}
/** The links a device last played with ([LastLinks.travelling]): each device's own, all in one, so there is nothing to take away again. */
fun linksKey(device: String) = "SLL|$device"
/** The stream a title last played with ([Saved.picks], by "profile|title key"): its name and quality only, newest wins. */
fun pickKey(key: String) = "SLS|" + md5(key)
fun pickEntries(all: Map<String, Picked>) = all.entries.associate { (k, p) -> pickKey(k) to plain("key" to JsonPrimitive(k), "pick" to whole.encodeToJsonElement(Picked.serializer(), p)) }
/** [here]'s with those of [came] (sync's entries, or a backup's): the newer of each; one taken away elsewhere ("") goes. The newest [PICKS_MOST]. */
fun picksWith(here: Map<String, Picked>, came: Map<String, String>): Map<String, Picked> {
    val out = LinkedHashMap(here)
    val gone = here.keys.associateBy(::pickKey)
    for ((k, v) in came) { if (!k.startsWith("SLS|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val p = runCatching { whole.decodeFromJsonElement(Picked.serializer(), o["pick"]!!) }.getOrNull() ?: continue
        if (p.at > (out[key]?.at ?: -1)) out[key] = p }
    return if (out.size <= PICKS_MOST) out else out.entries.sortedByDescending { it.value.at }.take(PICKS_MOST).associate { it.key to it.value }
}
/** What a profile finished ([Saved.done], by "profile|title key"): the title, when and how often; newest wins, one taken away goes. */
fun doneKey(key: String) = "SLC|" + md5(key)
fun doneEntries(all: Map<String, Done>) = all.entries.associate { (k, d) -> doneKey(k) to plain("key" to JsonPrimitive(k), "done" to whole.encodeToJsonElement(Done.serializer(), d)) }
/** [here]'s with those of [came] (sync's entries, or a backup's): the newer of each; one taken away elsewhere ("") goes. The newest [DONE_MOST]. */
fun doneWith(here: Map<String, Done>, came: Map<String, String>): Map<String, Done> {
    val out = LinkedHashMap(here)
    val gone = here.keys.associateBy(::doneKey)
    for ((k, v) in came) { if (!k.startsWith("SLC|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val d = runCatching { whole.decodeFromJsonElement(Done.serializer(), o["done"]!!) }.getOrNull() ?: continue
        if (d.at > (out[key]?.at ?: -1)) out[key] = d }
    return if (out.size <= DONE_MOST) out else out.entries.sortedByDescending { it.value.at }.take(DONE_MOST).associate { it.key to it.value }
}
/** A profile's bookmarks ([Saved.bookmarks], by "profile|title key|place"): each its own entry, the newest change wins, one taken away ("") goes. */
fun bookmarkKey(key: String) = "SLB|" + md5(key)
fun bookmarkEntries(all: Map<String, Bookmark>) = all.entries.associate { (k, b) -> bookmarkKey(k) to plain("key" to JsonPrimitive(k), "mark" to whole.encodeToJsonElement(Bookmark.serializer(), b)) }
/** [here]'s with those of [came] (sync's entries, or a backup's): the newer of each; one taken away elsewhere ("") goes. The newest [BOOKMARKS_MOST]. */
fun bookmarksWith(here: Map<String, Bookmark>, came: Map<String, String>): Map<String, Bookmark> {
    val out = LinkedHashMap(here)
    val gone = here.keys.associateBy(::bookmarkKey)
    for ((k, v) in came) { if (!k.startsWith("SLB|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val b = runCatching { whole.decodeFromJsonElement(Bookmark.serializer(), o["mark"]!!) }.getOrNull() ?: continue
        if (b.changed > (out[key]?.changed ?: -1)) out[key] = b }
    return if (out.size <= BOOKMARKS_MOST) out else out.entries.sortedByDescending { it.value.changed }.take(BOOKMARKS_MOST).associate { it.key to it.value }
}
/** The novels' glossaries ([Saved.glossary]), each word its own entry: the newest change wins, one taken away ("") goes. */
fun termKey(key: String) = "SLGloss|" + md5(key)
fun termEntries(all: Map<String, Term>) = all.entries.associate { (k, t) -> termKey(k) to plain("key" to JsonPrimitive(k), "term" to whole.encodeToJsonElement(Term.serializer(), t)) }
/** [here]'s with those of [came] (sync's entries, or a backup's), as [bookmarksWith]. */
fun termsWith(here: Map<String, Term>, came: Map<String, String>): Map<String, Term> {
    val out = LinkedHashMap(here); val gone by lazy { here.keys.associateBy(::termKey) }
    for ((k, v) in came) { if (!k.startsWith("SLGloss|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val t = runCatching { whole.decodeFromJsonElement(Term.serializer(), o["term"]!!) }.getOrNull() ?: continue
        if (t.changed > (out[key]?.changed ?: -1)) out[key] = t }
    return if (out.size <= TERMS_MOST) out else out.entries.sortedByDescending { it.value.changed }.take(TERMS_MOST).associate { it.key to it.value }
}
/** What a profile said of a title For you suggested ([Saved.taste], by "profile|title key"): newest wins, one taken away goes. */
fun tasteKey(key: String) = "SLN|" + md5(key)
/** Whether a profile has For you on ("0") or turned off ("1"): [Saved.forYouOff]. */
fun forYouKey(profile: String) = "SLY|$profile"
fun forYouEntries(profiles: List<Profile>, off: Set<String>) = ordered(profiles).associate { forYouKey(it.id) to if (it.id in off) "1" else "0" }
/** [off] with what [came] says of each of [profiles]; what it doesn't say stays. */
fun forYouWith(off: Set<String>, profiles: List<Profile>, came: Map<String, String>) = ordered(profiles).mapNotNullTo(HashSet()) { p -> when (came[forYouKey(p.id)]) { "1" -> p.id; "0" -> null; else -> p.id.takeIf { it in off } } }
/** Home's card to rate what was watched, closed by a profile ([Saved.rateAway]): once closed it stays so, on every device. */
fun rateKey(profile: String) = "SLRate|$profile"
fun rateEntries(away: Set<String>) = away.associate { rateKey(it) to "1" }
fun rateWith(away: Set<String>, profiles: List<Profile>, came: Map<String, String>) = away + ordered(profiles).map { it.id }.filter { came[rateKey(it)] == "1" }
fun tasteEntries(all: Map<String, Taste>) = all.entries.associate { (k, t) -> tasteKey(k) to plain("key" to JsonPrimitive(k), "taste" to whole.encodeToJsonElement(Taste.serializer(), t)) }
/** [here]'s with those of [came] (sync's entries, or a backup's): the newer of each; one taken away elsewhere ("") goes. The newest [TASTE_MOST]. */
fun tasteWith(here: Map<String, Taste>, came: Map<String, String>): Map<String, Taste> {
    val out = LinkedHashMap(here)
    val gone = here.keys.associateBy(::tasteKey)
    for ((k, v) in came) { if (!k.startsWith("SLN|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val t = runCatching { whole.decodeFromJsonElement(Taste.serializer(), o["taste"]!!) }.getOrNull() ?: continue
        if (t.at > (out[key]?.at ?: -1)) out[key] = t }
    return if (out.size <= TASTE_MOST) out else out.entries.sortedByDescending { it.value.at }.take(TASTE_MOST).associate { it.key to it.value }
}
/** What a profile said of a source's title ([Saved.placeMarks]): newest wins, one taken back goes. */
fun placeMarkKey(key: String) = "SLWrong|" + md5(key)
fun placeMarkEntries(all: Map<String, PlaceMark>) = all.entries.associate { (k, m) -> placeMarkKey(k) to plain("key" to JsonPrimitive(k), "mark" to whole.encodeToJsonElement(PlaceMark.serializer(), m)) }
/** [here]'s with those of [came] (sync's entries, or a backup's): the newer of each; one taken back elsewhere ("") goes. The newest [PLACE_MARKS_MOST]. */
fun placeMarksWith(here: Map<String, PlaceMark>, came: Map<String, String>): Map<String, PlaceMark> {
    val out = LinkedHashMap(here)
    val gone = here.keys.associateBy(::placeMarkKey)
    for ((k, v) in came) { if (!k.startsWith("SLWrong|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
        val key = o.text("key") ?: continue; val m = runCatching { whole.decodeFromJsonElement(PlaceMark.serializer(), o["mark"]!!) }.getOrNull() ?: continue
        if (m.at > (out[key]?.at ?: -1)) out[key] = m }
    return if (out.size <= PLACE_MARKS_MOST) out else out.entries.sortedByDescending { it.value.at }.take(PLACE_MARKS_MOST).associate { it.key to it.value }
}
/**
 * A piece of a playlist file's text; what a device keeps of it while the rest comes. Named for the way they are cut ([PIECES]):
 * the server keeps an entry only for a newer one, and pieces go as the oldest, so pieces cut another way are other entries.
 */
fun partKey(url: String, i: Int) = "SLf|" + md5(url) + "p$PIECES|" + i
fun partFile(url: String, i: Int) = "syncpart-" + md5(url) + "p$PIECES-" + i + ".txt"
internal fun isPart(name: String) = name.startsWith("syncpart-") && name.endsWith(".txt")
/** A piece that is no longer needed. Emptied first: where its file can't be deleted (held by something on Windows) it still isn't taken for a piece. */
internal suspend fun Platform.dropPart(name: String) {
    if (!read(name).isNullOrEmpty()) write(name, "")
    dataPath(name)?.let { runCatching { delete(it) } }
}
/** Bigger files stay on their device. */
const val FILE_MOST = 400_000
/**
 * How big a piece is, as it is written: sealed and in Base64 a third bigger, with what says which it is, it stays under the
 * server's 16 KB for one entry (sync/worker.js, MAX_DATA), which passes over a bigger one without a word. They were cut at
 * 24,000 letters before (never more than 16 KB was kept): [PIECES] 2 since.
 */
private const val PIECE_BYTES = 12_000
const val PIECES = 2
/** [text] in pieces of at most [most] bytes as JSON writes them (a quote two, a letter of another script two to four). */
fun piecesOf(text: String, most: Int = PIECE_BYTES): List<String> {
    val out = ArrayList<String>(); var start = 0; var size = 0; var i = 0
    while (i < text.length) {
        val c = text[i]
        val pair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
        val w = when { c == '"' || c == '\\' -> 2; c < ' ' -> 6; c.code < 0x80 -> 1; c.code < 0x800 -> 2; pair -> 4; else -> 3 }
        if (size + w > most && i > start) { out += text.substring(start, i); start = i; size = 0 }
        size += w; i += if (pair) 2 else 1
    }
    if (start < text.length || out.isEmpty()) out += text.substring(start)
    return out
}

/** An extension or add-on as the question on joining shows it. */
data class JoinExt(val name: String, val icon: String?)
/** Joining a sync whose devices have extensions ([more]) this one, with its own ([mine]), lacks: asked whether to put them together ([Sync.answer]). */
class JoinAsk(val code: String, val calls: Map<String, String>, val more: List<JoinExt>, val mine: List<JoinExt>)
private val JOIN_KINDS = listOf("SLe", "SLa", "SLn")
/** What came since a device joined: shown coming as it does ([JoiningScreen]). */
data class Came(val profiles: Int = 0, val titles: Int = 0)
/** As many entries as the server gives at a time (sync/worker.js): a full page, and there is more. */
private const val PAGE = 5000

/** Keep watching, My list, profiles and keys, the same on every device with the code. */
class Sync(private val store: Store, private val server: String = SYNC_SERVER) {
    private val platform get() = store.platform
    var state by mutableStateOf(SyncState()); private set
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    /** What came since joining ([Store.joining]): profiles, and titles watched or kept. */
    var came by mutableStateOf(Came()); private set
    val on get() = state.code != null
    private val one = Mutex()
    /** Until a turn under way has ended: a private space opening waits for it. */
    suspend fun waited() = one.withLock { }
    /**
     * What the other devices sent while a private space was open here (sync doesn't run meanwhile), taken in as a space locks,
     * before it is sealed and sent: else its copy sent first, newer, would leave the other's changes behind ([Store.lockSpace]).
     * False where it was left, as the space is asked for again ([SpaceFirst]).
     */
    suspend fun caughtUp(): Boolean {
        var whole = true
        if (on) withTimeoutOrNull(10_000) { one.withLock { runCatching { pull() }.onFailure { if (it is SpaceFirst) whole = false } } }
        // Asked for again meanwhile: what came may not be all.
        if (store.spaceComing) whole = false
        return whole
    }
    /** What was to be taken from the others was left for a private space: taken at the next turn, not a while after. */
    fun takeAgain() { takenKits = null }
    private val saving = Mutex()

    /** [again]: what was saved here is lost, or older than it was. All the others know is asked for once more, but for what waits here to go. */
    suspend fun start(again: Boolean = false) {
        state = withContext(Dispatchers.Default) { platform.readKept(SYNC_FILE, SYNC_LAST) { json.decodeFromString<SyncState>(it) }.first ?: SyncState() }
        if (again && on) set(state.copy(cursor = 0, at = state.pending.mapValues { it.value.at }, taken = emptyMap()))
        // Files sent in pieces too big for the server: once more, cut smaller ([PIECES]). Those too big to go at all stay so.
        if (state.pieces < PIECES) set(state.copy(files = state.files.filterValues { it == 0 }, pieces = PIECES))
    }
    // One write waiting at a time, of whatever is newest when its turn comes: each change wrote the whole of it again.
    private fun set(s: SyncState) {
        state = s
        if (saveWaiting) return
        saveWaiting = true
        store.scope.launch(Dispatchers.Default) { saving.withLock { saveWaiting = false; platform.writeJson(SYNC_FILE, json, SyncState.serializer(), state) } }
    }
    @kotlin.concurrent.Volatile private var saveWaiting = false
    /** The app is closing: what is waiting goes up now, and nothing is taken (that would wait on the main thread, which is closing). */
    suspend fun sendNow() {
        if (!on || store.space != null || store.spaceComing || store.spaceGoing) return
        one.withLock { try { push(); lastSent = platform.now() } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    }
    /** What is waiting to be sent, written to the device now: the app is closing. */
    suspend fun keepNow() = withContext(Dispatchers.Default) { saving.withLock { platform.writeJson(SYNC_FILE, json, SyncState.serializer(), state) } }
    /** The sync code and where sync is, kept a second time ([Store.keepLast]). */
    suspend fun keepLast() = withContext(Dispatchers.Default) { saving.withLock { platform.writeJson(SYNC_LAST, json, SyncState.serializer(), state) } }
    private fun names() = SourceNames(store.saved.installed, state.names)

    // Changes made here

    private fun put(id: String, data: JsonObject?, at: Long = platform.now()) = put(mapOf(id to Out(at, data)))
    private fun put(every: Map<String, Out>) {
        if (every.isEmpty()) return
        val s = state
        // A part left out here: kept, with when it changed, until it is back.
        val (held, all) = if (s.off.isEmpty()) emptyMap<String, Out>() to every else every.entries.partition { partOf(it.key) in s.off }.let { (h, a) -> h.associate { it.key to it.value } to a.associate { it.key to it.value } }
        if (held.isNotEmpty()) { set(s.copy(held = s.held + held)); return put(all) }
        if (all.isEmpty()) return
        set(s.copy(at = s.at + all.mapValues { it.value.at }, pending = s.pending + all, raw = s.raw - all.keys + all.mapNotNull { (id, o) -> o.data?.takeIf { keeps(id) }?.let { id to it } }, done = s.done - all.keys))
    }
    private fun partOf(id: String) = partOf(id, store.profiles.mapTo(HashSet()) { secretKey(friendSecret(it.id)) })
    private fun keeps(id: String) = (id.startsWith("h|") || id.startsWith("b|")) && !split(id.substring(2)).second.startsWith("EP_")
    /** What is new in [now] goes out. What is missing is not taken for removed: the list is only so long. */
    fun noticed(old: Saved, now: Saved) {
        if (!on) return
        val pre = prefix(now.profile)
        if (old.profile == now.profile) {
            val n by lazy { names() }
            // Put all at once: one at a time, each copied what is waiting to go and wrote it out again, a whole library imported
            // (Discord: Du5ht's 1,600 from Mihon) going over it thousands of times while the screen waited.
            val out = LinkedHashMap<String, Out>()
            fun add(id: String, data: JsonObject?) { out[id] = Out(platform.now(), data) }
            fun raw(id: String) = out[id]?.data ?: state.raw[id]
            if (old.history !== now.history) { val had = old.history.toHashSet(); for (p in now.history) if (p !in had && own(p.title, n)) out["k|" + readKey(now.profile, p.title)] = Out(p.at.coerceAtLeast(1), sealed(json.encodeToString(Progress.serializer(), p))) else if (p !in had) { val id = "h|$pre${syncKey(p.title.url)}"; form(p, raw(id), n)?.let { add(id, it) } } }
            if (old.library !== now.library) { val had = old.library.map { it.key }.toHashSet(); for (t in now.library) if (t.key !in had && own(t, n)) add("k|" + bookKey(now.profile, t), sealed(json.encodeToString(Title.serializer(), t))) else if (t.key !in had) { val id = "b|$pre${syncKey(t.url)}"; form(t, raw(id), n)?.let { add(id, it) } } }
            if (old.marks !== now.marks) for ((key, m) in now.marks) if (old.marks[key] != m && n.provider(key.substringBefore('|')) == null) add("k|" + pagesKey(now.profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString())) else if (old.marks[key] != m) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, platform.now())?.let { add("h|$pre${marksKey(url)}", it) } } }
            put(out)
        }
        if (old.profiles !== now.profiles) { val had = old.profiles.associateBy { it.id }; for (p in now.profiles) if (had[p.id] != p && (had[p.id]?.updatedAt ?: 0) != p.updatedAt) put("p|${p.id}", form(p), p.updatedAt) }
        if (old.profile == now.profile && old.collections !== now.collections) { lists(now.profile, old.collections, now.collections); kitChanged(orderEntries(now.profile, old.collections), orderEntries(now.profile, now.collections)) }
        if (old.profile == now.profile && old.plans !== now.plans) kitChanged(planEntries(now.profile, old.plans), planEntries(now.profile, now.plans))
        if (old.profile == now.profile && old.music !== now.music) { val at = platform.now(); put(musicChanges(now.profile, old.music, now.music).map { (k, v) -> "k|$k" to Out(at, v?.let { sealed(it) }) }.toMap()) }
        if (old.profile == now.profile && (old.repos !== now.repos || old.installed !== now.installed || old.addons !== now.addons || old.nuvio !== now.nuvio || old.profiles !== now.profiles)) {
            // A profile that takes extensions of its own (or gives them up) sends what it has now, under its own name.
            val was = old.kitId(); val is_ = now.kitId()
            kitChanged(if (was == is_) kitEntries(was, old.kit()) else emptyMap(), kitEntries(is_, now.kit()))
        }
        if (old.liveKept !== now.liveKept) kitChanged(liveKeptEntries(old.liveKept), liveKeptEntries(now.liveKept))
        if (old.playlists !== now.playlists) kitChanged(playlistEntries(old.playlists), playlistEntries(now.playlists))
        if (old.musicLists !== now.musicLists || old.musicPlugins !== now.musicPlugins) kitChanged(musicListEntries(old.musicLists, old.musicPlugins), musicListEntries(now.musicLists, now.musicPlugins))
        if (old.servers !== now.servers) kitChanged(serverEntries(old.servers), serverEntries(now.servers))
        if (old.matches !== now.matches) kitChanged(matchEntries(old.matches), matchEntries(now.matches))
        if (old.ownCovers !== now.ownCovers) kitChanged(ownCoverEntries(old.ownCovers), ownCoverEntries(now.ownCovers))
        if (old.profiles !== now.profiles) kitChanged(ownEntries(old.profiles) + photoEntries(old.profiles), ownEntries(now.profiles) + photoEntries(now.profiles))
        if (old.prefs !== now.prefs || old.ownPrefs !== now.ownPrefs || old.profile != now.profile || old.profiles !== now.profiles) profilePrefsEntries(now).let { p -> val was = profilePrefsEntries(old); if (p != was) kitChanged(was, p) }
        if (old.prefs !== now.prefs) personal(now.prefs).let { p -> if (p != personal(old.prefs)) kitChanged(mapOf(PREFS_ENTRY to personal(old.prefs)), mapOf(PREFS_ENTRY to p)) }
        if (old.prefs.deviceNames != now.prefs.deviceNames) kitChanged(nameEntries(old.prefs.deviceNames), nameEntries(now.prefs.deviceNames))
        if (old.watched !== now.watched) kitChanged(watchEntries(old.watched), watchEntries(now.watched))
        if (old.listened !== now.listened) kitChanged(listenEntries(old.listened), listenEntries(now.listened))
        if (old.picks !== now.picks) kitChanged(pickEntries(old.picks), pickEntries(now.picks))
        if (old.done !== now.done) kitChanged(doneEntries(old.done), doneEntries(now.done))
        if (old.remotes !== now.remotes) kitChanged(remoteEntries(old.remotes), remoteEntries(now.remotes))
        if (old.bookmarks !== now.bookmarks) kitChanged(bookmarkEntries(old.bookmarks), bookmarkEntries(now.bookmarks))
        if (old.glossary !== now.glossary) kitChanged(termEntries(old.glossary), termEntries(now.glossary))
        if (old.taste !== now.taste) kitChanged(tasteEntries(old.taste), tasteEntries(now.taste))
        if (old.rateAway != now.rateAway) kitChanged(rateEntries(old.rateAway), rateEntries(now.rateAway))
        if (old.placeMarks !== now.placeMarks) kitChanged(placeMarkEntries(old.placeMarks), placeMarkEntries(now.placeMarks))
        if (old.forYouOff != now.forYouOff || old.profiles !== now.profiles) kitChanged(forYouEntries(old.profiles, old.forYouOff), forYouEntries(now.profiles, now.forYouOff))
        if (old.tallies !== now.tallies) kitChanged(tallyEntries(old.tallies), tallyEntries(now.tallies))
        if (old.looks !== now.looks) kitChanged(lookEntries(old.looks), lookEntries(now.looks))
        if (old.tabs !== now.tabs) for (p in (old.tabs.keys + now.tabs.keys)) if (old.tabs[p] != now.tabs[p]) kitChanged(tabsEntries(p, old.tabs[p]), tabsEntries(p, now.tabs[p]))
        if (old.profile == now.profile && old.searches != now.searches) kitChanged(mapOf(searchKey(now.profile) to searchEntry(old.searches)), mapOf(searchKey(now.profile) to searchEntry(now.searches)))
        if (old.prefs !== now.prefs || old.ownLive !== now.ownLive || old.profile != now.profile || old.profiles !== now.profiles) {
            liveOwnEntries(now).let { p -> val was = liveOwnEntries(old); if (p != was) kitChanged(was, p) }
            liveEntry(now).let { p -> val was = liveEntry(old); if (p != was) kitChanged(mapOf(LIVE_ENTRY to was), mapOf(LIVE_ENTRY to p)) }
        }
        if (old.keys != now.keys) sealedKeys(now.keys).forEach { (k, v) -> if (sealedKeys(old.keys)[k] != v) put("k|$k", if (v.isEmpty()) null else sealed(v)) }
    }
    /** Each collection's name, and each title in it, as an entry of its own: one entry holds only so much. */
    private fun lists(profile: String, old: List<OwnList>, now: List<OwnList>, all: MutableMap<String, Out>? = null) {
        val out = all ?: LinkedHashMap(); val at = platform.now()
        fun send(key: String, plain: String?) { out["k|$key"] = Out(if (all != null) 1 else at, plain?.let { sealed(it) }) }
        val was = old.associateBy { it.id }
        for (c in now) {
            val o = was[c.id]
            if (o?.name != c.name) send(listKey(profile, c.id), c.name)
            val had = o?.items.orEmpty().map { it.key }.toHashSet(); val has = c.items.map { it.key }.toHashSet()
            for (t in c.items) if (t.key !in had) send(itemKey(profile, c.id, t), json.encodeToString(Title.serializer(), t))
            for (t in o?.items.orEmpty()) if (t.key !in has) send(itemKey(profile, c.id, t), null)
        }
        val still = now.map { it.id }.toHashSet()
        for (o in old) if (o.id !in still) { send(listKey(profile, o.id), null); for (t in o.items) send(itemKey(profile, o.id, t), null) }
        if (all == null) put(out)
    }
    /** SkyStream Dev's four, then StreamLah's own (which it passes over): OpenSubtitles' account and the debrid services. */
    /** The keys sync carried later than the others (OpenSubtitles' account, debrid): an app before them passed over them. */
    private val LATER_KEYS = listOf("SLk|os_name", "SLk|os_password", "SLk|rd", "SLk|ad", "SLk|torbox").map { "k|$it" }.toSet()
    private fun sealedKeys(k: Keys) = mapOf("tmdb_api_key" to k.tmdb, "player_os_key" to k.osKey, "player_subdl_key" to k.subdl, "player_ss_key" to k.subsource,
        "SLk|os_name" to k.osName, "SLk|os_password" to k.osPassword, "SLk|rd" to k.rd, "SLk|ad" to k.ad, "SLk|torbox" to k.torbox, "SLk|introdb" to k.introDb,
        "SLk|ai_address" to k.aiAddress, "SLk|ai_model" to k.aiModel, "SLk|ai_key" to k.aiKey)
    /** What changed from [was] to [now] goes, unless it is what the others said already (it came from them). */
    private fun kitChanged(was: Map<String, String>, now: Map<String, String>) {
        if (!on) return
        val known = state.kits; val out = LinkedHashMap<String, String?>()
        for ((id, v) in now) if (was[id] != v && known[id] != v) out[id] = v
        for (id in was.keys - now.keys) if (known[id] != "") out[id] = null
        sendKit(out, platform.now())
    }
    /**
     * [profile]'s own part of Live TV as the others last said it: its own entry's; the first profile's (every profile's, where they [shared] one set)
     * the older entry's ([LIVE_ENTRY]) where that is the newer, changed on a device from before each had its own. Null: nothing was said of it.
     */
    fun liveSaid(profile: String, shared: Boolean): String? {
        val mine = state.kits[liveKey(profile)]?.takeIf { it.isNotEmpty() }; val all = state.kits[LIVE_ENTRY]?.takeIf { it.isNotEmpty() }
        if (all == null || !shared && profile != MAIN) return mine
        return if (mine == null || (state.at["k|$LIVE_ENTRY"] ?: 0) > (state.at["k|" + liveKey(profile)] ?: 0)) all else mine
    }
    /** A profile's friends, requests, blocks and what it says of itself ([friendEntries]), changed here. */
    fun friendsChanged(was: Map<String, String>, now: Map<String, String>) = kitChanged(was, now)
    /** What is here and the others haven't heard of at all: the older of the two, so that what they did since stands. */
    /** [joining]: a device whose settings are as they come but for the languages chosen as it first started keeps those to itself, as the others have the person's. */
    fun kitUnsent(here: Map<String, String>, joining: Boolean = false) { if (on) sendKit(here.filterKeys { it !in state.kits }.filter { (id, v) -> !(joining && (id == PREFS_ENTRY && onlyLanguages(v, PERSONAL_DEFAULT) || id.startsWith("SLv|own|") && onlyLanguages(v, OWN_DEFAULT)) || id == LIVE_ENTRY && v == LIVE_DEFAULT || id == liveKey(MAIN) && v == LIVE_OWN_DEFAULT || id == PREFS_ENTRY && v == PERSONAL_DEFAULT || id.startsWith("SLv|own|") && v == OWN_DEFAULT || (id.startsWith("SLo|") || id.startsWith("SLY|")) && v == "0" || id.startsWith("SLw|") && v == "[]") }, 1) }
    /** The keys here the others haven't heard of at all: the older of the two, so a key changed on another device stands. */
    private fun keysUnsent() = put(sealedKeys(store.saved.keys).filter { (k, v) -> v.isNotEmpty() && "k|$k" !in state.at }.entries.associate { (k, v) -> "k|$k" to Out(1, sealed(v)) })
    /** Extensions' own settings changed here: they go, and aren't done here again when they come back. */
    fun settings(changed: Map<String, String>) {
        if (!on || changed.isEmpty() || store.space != null) return
        set(state.copy(taken = state.taken + changed)); sendKit(changed.filter { (id, v) -> state.kits[id] != v }, platform.now())
    }
    fun took(done: Map<String, String>) { if (done.isNotEmpty()) set(state.copy(taken = state.taken + done)) }
    /** A secret here changed (a sign-in, a server's password): the others have it too, or lose it. */
    fun secretChanged(name: String) { if (on) store.scope.launch {
        val v = platform.secret(name); val id = secretKey(name)
        if (state.kits[id].orEmpty() != (v?.let { secretEntry(name, it) }).orEmpty()) sendKit(mapOf(id to v?.let { secretEntry(name, it) }), platform.now())
    } }
    /** Playlists kept from a file, profiles' own pictures and the own fonts of subtitles and novels: their text goes up once, in pieces; those taken away, their pieces with them. */
    private suspend fun sendFiles() {
        val kept = store.saved.playlists.filter { it.kept }.associate { it.url to it.url.removePrefix(KEPT) } +
            store.profiles.mapNotNull { it.photo }.associate { photoUrl(it) to photoFile(it) } + store.spaceFiles() + store.nuvioFiles() + store.subtitleFont.files() + store.bookFont.files() + store.ownMpv.pieces() + store.plays.files()
        for ((url, file) in kept) {
            if (url in state.files) continue
            val text = platform.read(file)?.takeIf { it.isNotEmpty() } ?: continue
            if (text.length > (if (url.startsWith("space:")) SPACE_MOST else if (url.startsWith("font:")) SUB_FONT_TEXT_MOST else if (url.startsWith("mpv:")) MPV_MOST * 5 / 4 else FILE_MOST)) { set(state.copy(files = state.files + (url to 0))); continue }
            val pieces = piecesOf(text)
            put(pieces.withIndex().associate { (i, t) -> "k|" + partKey(url, i) to Out(1, sealed(plain("of" to JsonPrimitive(pieces.size), "t" to JsonPrimitive(t)))) })
            set(state.copy(files = state.files + (url to pieces.size)))
        }
        val gone = state.files.filterKeys { it !in kept }
        if (gone.isEmpty()) return
        val now = platform.now()
        put(gone.flatMap { (u, n) -> (0 until n).map { "k|" + partKey(u, it) to Out(now) } }.toMap())
        set(state.copy(files = state.files - gone.keys))
    }
    /** A private space sealed anew here ([url] the address of its text, which goes in pieces), or taken away (null). */
    fun spaceChanged(id: String, url: String?) { if (on) { val v = url ?: ""; if (state.kits[spaceKey(id)] != v) sendKit(mapOf(spaceKey(id) to url), platform.now()) } }
    /** A profile's Nuvio collection imported here ([url] the address of its text, which goes in pieces), or taken away (null). */
    fun nuvioChanged(profile: String, url: String?) { if (on) { val v = url ?: ""; if (state.kits[nuvioRowsKey(profile)] != v) sendKit(mapOf(nuvioRowsKey(profile) to url), platform.now()) } }
    /** The person's own font for subtitles or for novels ([entry]) chosen here ([url] the address of its text, which goes in pieces where it isn't too big). */
    fun ownFontChanged(entry: String, url: String) { if (on && state.kits[entry] != url) sendKit(mapOf(entry to url), platform.now()) }
    /** Boxes of Statistics written here ([Plays]: the address of each one's text, which goes in pieces), or taken away (null). */
    fun playsChanged(changed: Map<String, String?>) { if (on) sendKit(changed, platform.now()) }
    /** A text another device has replaced: its pieces are that device's to take away. */
    fun fileLeft(url: String) { if (url in state.files) set(state.copy(files = state.files - url)) }
    /** A playlist file put together here from its pieces: they don't go up again. */
    fun fileTaken(url: String, pieces: Int) = set(state.copy(files = state.files + (url to pieces)))
    private fun sendKit(all: Map<String, String?>, at: Long) {
        if (all.isEmpty()) return
        val out = if (platform.mobile) all else all.mapValues { (id, v) -> if (v != null && id.startsWith("SLv|own|")) barOfOthers(v, state.kits[id]) else v }
        // Settings changed in a part left out: what they were before, kept for when it is back ([mergedSettings]).
        val from = if (state.off.isEmpty()) emptyMap() else out.keys.filter { it.startsWith("SLv|") && it !in state.heldFrom && partOf("k|$it") in state.off }.associateWith { state.kits[it]?.takeIf { v -> v.isNotEmpty() } ?: settingsDefault(it) }
        set(state.copy(kits = state.kits + out.mapValues { it.value ?: "" }, heldFrom = state.heldFrom + from))
        put(out.entries.associate { (id, v) -> "k|$id" to Out(at, v?.let { sealed(it) }) })
    }
    /** The links this device last played with, for the others to play them at once too. */
    fun linksChanged(text: String) { val id = linksKey(state.device); if (on && state.device.isNotEmpty() && state.kits[id] != text && (id in state.kits || text != "{}")) sendKit(mapOf(id to text), platform.now()) }
    private var linksRead: Pair<List<String>, Map<String, KeptLink>> = emptyList<String>() to emptyMap()
    /** What the person's other devices last played with: the newest of each. */
    fun linksOfOthers(): Map<String, KeptLink> {
        if (!on || SyncPart.Watching in state.off) return emptyMap()
        val said = state.kits.entries.filter { it.key.startsWith("SLL|") && it.key != linksKey(state.device) && it.value.isNotEmpty() }.map { it.value }
        if (said != linksRead.first) { val all = HashMap<String, KeptLink>()
            for (t in said) runCatching { whole.decodeFromString<Map<String, KeptLink>>(t) }.getOrNull()?.forEach { (k, v) -> if (v.at > (all[k]?.at ?: -1)) all[k] = v }
            linksRead = said to all }
        return linksRead.second
    }
    private fun sealed(v: String) = buildJsonObject { put("v", seal(state.code!!, v)) }
    /** One episode's place, as SkyStream Dev keeps it. */
    // What is watched, kept or taken away in a private space is the space's: never the profile's, here or as sync sends it.
    fun episode(p: Progress) {
        if (!on || p.number == null || store.space != null) return
        val o = form(p, null, names()) ?: return
        put("h|${prefix(store.saved.profile)}EP_${syncKey(token(p.data))}", o)
    }
    /** Seen to the end: the others hear it, and here it doesn't come back by itself. */
    fun ended(p: Progress) {
        if (!on || store.space != null) return
        if (own(p.title, names())) { put("k|" + readKey(store.saved.profile, p.title), null); return }
        val id = "h|${prefix(store.saved.profile)}${syncKey(p.title.url)}"
        form(p, state.raw[id], names())?.let { put(id, it); set(state.copy(done = state.done + id)) }
    }
    fun gone(kind: String, t: Title, /** Out of the profile while its private space is open, as it goes into it. */ outside: Boolean = false) {
        if (!on || store.space != null && !outside) return
        // Either way it went up: a source installed since may have changed which.
        val mine = "k|" + (if (kind == "h") readKey(store.saved.profile, t) else bookKey(store.saved.profile, t))
        val theirs = "$kind|${prefix(store.saved.profile)}${syncKey(t.url)}"
        put(listOfNotNull(mine.takeIf { it in state.at || own(t, names()) }, theirs.takeIf { it in state.at || !own(t, names()) }).associateWith { Out(platform.now()) })
    }
    /** Many gone at once: out of My list ([library]) and out of Keep watching ([history]). */
    fun goneAll(library: List<Title>, history: List<Title>) {
        if (!on || store.space != null || library.isEmpty() && history.isEmpty()) return
        val n = names(); val at = platform.now(); val who = store.saved.profile; val pre = prefix(who)
        fun ids(t: Title, mine: String, theirs: String) = listOfNotNull(mine.takeIf { it in state.at || own(t, n) }, theirs.takeIf { it in state.at || !own(t, n) })
        put((library.flatMap { ids(it, "k|" + bookKey(who, it), "b|$pre${syncKey(it.url)}") } + history.flatMap { ids(it, "k|" + readKey(who, it), "h|$pre${syncKey(it.url)}") }).associateWith { Out(at) })
    }
    /** Places that came with their titles from another source, or back: sent as of now, as one taken away since they were last at would win over them. */
    fun placed(these: List<Progress>) {
        if (!on || store.space != null) return
        val n = names(); val at = platform.now()
        put(these.filter { own(it.title, n) }.associate { "k|" + readKey(store.saved.profile, it.title) to Out(at, sealed(json.encodeToString(Progress.serializer(), it))) })
    }
    /**
     * Kept whole in StreamLah's own sealed entries: manga and novels, and titles of what SkyStream Dev has no name for
     * (Stremio add-ons, Explore's through them, media servers, links). Only CloudStream's sources go in its form.
     */
    private fun own(t: Title, n: SourceNames) = t.read || n.provider(t.source) == null
    fun profileGone(id: String) { if (on) put("p|$id", null) }
    /** Every episode's place in the profile in use. */
    fun placesGone() { if (on && store.space == null) { val pre = "h|${prefix(store.saved.profile)}EP_"; val now = platform.now(); put(state.at.keys.filter { it.startsWith(pre) }.associateWith { Out(now) }) } }

    // Sending and taking

    private fun headers(code: String) = mapOf("x-app" to "streamlah", "authorization" to "Bearer $code", "x-device-id" to state.device, "x-device-name" to enc(nameOf(state.device, platform.deviceName)))
    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
    private fun dec(x: String): String { val out = ArrayList<Byte>(); var i = 0; while (i < x.length) { val h = if (x[i] == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null; if (h != null) { out += h.toByte(); i += 3 } else { out += x[i].toString().encodeToByteArray().toList(); i++ } }; return out.toByteArray().decodeToString() }
    private suspend fun ask(path: String, code: String, body: String? = null) = withTimeout(20_000) { store.untilSpace { platform.send(server + path, headers(code), body) } }

    private var lastTurn = 0L
    private var lastSent = 0L
    /** Players open now ([PlayerScreen]): their places wait [PLAYING_EVERY]. */
    var playing = 0
    /**
     * Its turn while the app is open: at once when there is something to send, else a minute apart (asked every few seconds, a phone's radio never rested).
     * Places in what is playing or read (saved every ten seconds) wait [PLACES_EVERY], or [PLAYING_EVERY] while the player is open: sent each time,
     * they were most of the server's writes. Meanwhile what the others did still comes a minute apart. Leaving the player or the app sends them at once ([run]).
     */
    suspend fun turn() {
        val now = platform.now(); val ready = state.kitSent && state.keysSent
        val placesWait = if (playing > 0 || state.pending.keys.all(::onlyHeard)) PLAYING_EVERY else PLACES_EVERY
        if (ready && state.pending.isNotEmpty() && state.pending.keys.all { onlyPlace(it) } && now - lastSent < placesWait) {
            if (now - lastTurn >= 60_000L) { lastTurn = now; run(send = false) }
            return
        }
        if (ready && state.pending.isEmpty() && now - lastTurn < 60_000L) return
        lastTurn = now; run()
    }

    /**
     * What came for a kind of entry the app before didn't know was noted as had and passed over (the owner's iPhone: nine of twelve
     * favourite channels). Once this app knows more kinds than the last did, those known of here without what they say are read again.
     */
    private fun passedOver() {
        if (state.kinds == kitKinds) return
        val lost = state.at.keys.filterTo(HashSet()) { id -> id.startsWith("k|") && id !in state.pending && id.removePrefix("k|").let { it.substringBefore('|') in kitKinds && it !in state.kits } }
        set(if (lost.isEmpty()) state.copy(kinds = kitKinds) else state.copy(kinds = kitKinds, cursor = 0, at = state.at - lost))
    }
    /**
     * Keep watching kept [WATCHING_KEPT_ONCE] titles of all categories; those over it were dropped here, never taken away at the server
     * ([noticed]). Once, for each profile whose list was full, those still standing there are read again. Not what was finished since.
     */
    private suspend fun pushedOut() {
        if (state.wide) return
        val s = store.saved; val lost = HashSet<String>()
        for (p in store.profiles) {
            val had = store.shelfOf(p.id).history; if (had.size < WATCHING_KEPT_ONCE) continue
            val pre = "h|${prefix(p.id)}"; val read = "k|SLh|${p.id}|"
            fun theirs(t: Title) = pre + syncKey(t.url)
            fun ours(t: Title) = "k|" + readKey(p.id, t)
            val here = HashSet<String>(); for (x in had) { here += theirs(x.title); here += ours(x.title) }
            val over = HashMap<String, Long>(); for ((k, d) in s.done) if (k.startsWith(p.id + "|")) { over[theirs(d.title)] = d.at; over[ours(d.title)] = d.at }
            for ((id, at) in state.at) {
                val its = id.startsWith(read) || id in state.raw && id.startsWith("h|") && split(id.substring(2)).first == p.id
                if (its && id !in here && id !in state.pending && id !in state.done && over[id].let { it == null || at > it + 60_000 }) lost += id
            }
        }
        set(if (lost.isEmpty()) state.copy(wide = true) else state.copy(wide = true, cursor = 0, at = state.at - lost))
    }
    /** Sends what changed here (unless [send] is false: places waiting their turn), then takes what changed elsewhere. */
    suspend fun run(send: Boolean = true) {
        // Not while a private space is open: what comes would land in it, and it is sent once it is locked.
        if (!on || one.isLocked || store.space != null || store.spaceComing || store.spaceGoing) return
        one.withLock {
            busy = true
            try {
                passedOver(); pushedOut()
                if (send) {
                    if (!state.kitSent) { kitUnsent(store.kitEntriesAll(), store.joining); set(state.copy(kitSent = true)) }
                    // Names given before they were entries of their own (in the settings' entry): sent as the oldest, so a name given since stands.
                    kitUnsent(nameEntries(store.prefs.deviceNames))
                    // Each profile's own part of Live TV, one set for all before: the oldest too.
                    kitUnsent(liveOwnEntries(store.saved))
                    // Keys an older app heard of but couldn't take (it passed over them): read again from the start, once.
                    if (!state.keysSent) { set(state.copy(cursor = 0, at = state.at - LATER_KEYS)); keysUnsent(); set(state.copy(keysSent = true)) }
                    sendFiles()
                    push(); lastSent = platform.now()
                }
                pull(); set(state.copy(lastAt = platform.now())); error = null }
            catch (e: TimeoutCancellationException) { error = tr("The server didn't answer") }
            catch (e: CancellationException) { throw e }
            // What was on its way is sent, and asked for, again at the next turn.
            catch (_: SpaceFirst) { return }
            catch (e: Throwable) { error = if (e is EngineError) e.message else if (e.message?.contains("resolve host") == true) tr("There is no connection") else tr("The server can't be reached") }
            finally { busy = false }
        }
        // Taken again only when something came or changed, or a while after the last time (what couldn't be installed then is
        // tried again): every entry is read and weighed against what is here, on the main thread, and a TV's remote waited on it
        // each turn (a fifth of a projector's main thread as Home was moved along).
        val kits = state.kits; val now = platform.now()
        if (store.spaceComing || store.space != null) return
        if (!on || kits.isEmpty() || (kits == takenKits && now - takenAt < TAKE_AGAIN)) return
        takenKits = kits; takenAt = now
        // What needs nothing installed (friends, handles, frames, sign-ins, settings): taken in this turn, as each turn ends.
        try { store.takeNow() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        // What the others added or took away: brought here, apart from sync's own turn, as it fetches and installs.
        store.scope.launch { runCatching { store.takeKit() } }
    }
    private var takenKits: Map<String, String>? = null; private var takenAt = 0L
    private suspend fun push() {
        while (true) {
            val code = state.code ?: return
            // A private space is being opened, and waits for this turn: the rest goes in a later one.
            if (store.spaceComing) return
            // Pieces of files go one at a time, after the rest: one the server won't take is let go, and sync goes on.
            val small = state.pending.entries.filter { !it.key.startsWith("k|SLf|") }
            val batch = (small.ifEmpty { state.pending.entries.take(1) }).take(300).associate { it.key to it.value }
            if (batch.isEmpty()) return
            val piece = if (small.isEmpty()) batch.keys.single() else null
            val body = withContext(Dispatchers.Default) { buildJsonObject { put("entries", buildJsonArray { for ((id, o) in batch) add(buildJsonObject { put("kind", id.substringBefore('|')); put("key", id.substringAfter('|')); put("updatedAt", o.at); put("deleted", o.data == null); o.data?.let { put("data", it) } }) }) }.toString() }
            val a = ask("/v1/push", code, body)
            if (a.code == 404) over(a)
            if (!a.ok && piece != null && a.code in 400..499) { set(state.copy(pending = state.pending - piece)); continue }
            if (!a.ok) { platform.note("Sync: sending ${batch.size} failed, HTTP ${a.code}"); throw EngineError(tr("The server answered {1}", a.code)) }
            // In the log (Settings, Advanced, Logs): how many went and of what, and those the server wouldn't take (too big), by key alone.
            val skipped = runCatching { (json.parseToJsonElement(a.text).jsonObject["skipped"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrDefault(emptyList())
            platform.note("Sync: sent ${batch.size} (" + batch.keys.groupingBy { kindOfEntry(it) }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" } + ")" + if (skipped.isEmpty()) "" else ", not taken by the server: " + skipped.take(5).joinToString(", ") { kindOfEntry(it) })
            // Changed again on its way: it goes once more.
            set(state.copy(pending = state.pending.filter { (id, o) -> batch[id] != o }))
        }
    }
    /** What an entry ("k|SLN…|…") is, for the log: its kind and the start of its key, never what is in it ("k|SLN"). */
    private fun kindOfEntry(id: String) = id.substringBefore('|') + "|" + id.substringAfter('|').takeWhile { it != '|' && it != ':' }.take(5)
    /** Each page of what changed: the server gives so many at a time ([PAGE]). */
    private suspend fun pull() { var pages = 0; while (!store.spaceComing && pullPage() && ++pages < 40) Unit }
    private suspend fun pullPage(): Boolean {
        val code = state.code ?: return false
        val a = ask("/v1/changes?since=${state.cursor}", code)
        if (a.code == 404) over(a)
        if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
        val o = withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject }
        val seq = o.long("seq") ?: return false
        if (state.code != code) return false
        val all = (o["entries"] as? JsonArray).orEmpty().map { it.jsonObject }
        if (all.isNotEmpty()) platform.note("Sync: got ${all.size} since ${state.cursor} (" + all.groupingBy { kindOfEntry(it.text("kind") + "|" + it.text("key")) }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" } + ")")
        // A part left out here: put aside as it came, taken when it is back ([resume]).
        val off = state.off
        val (aside, taking) = if (off.isEmpty()) emptyList<JsonObject>() to all else all.partition { e -> partOf("${e.text("kind")}|${e.text("key")}") in off }
        if (aside.isNotEmpty()) set(state.copy(heldIn = aside.fold(state.heldIn) { m, e -> val id = "${e.text("kind")}|${e.text("key")}"; if ((e.long("updatedAt") ?: 0) > (m[id]?.long("updatedAt") ?: -1)) m + (id to e) else m }))
        take(taking, code)
        set(state.copy(cursor = seq))
        return all.size >= PAGE
    }
    /** Entries that came ("kind", "key", "updatedAt", "data"): each newer than what is known of it, taken here. */
    private suspend fun take(all: List<JsonObject>, code: String) {
        val at = HashMap(state.at); val raw = HashMap(state.raw); val learned = HashMap(state.names); val done = HashSet(state.done); val kits = HashMap<String, String>()
        val by = LinkedHashMap<String, Arrived>(); val profiles = LinkedHashMap<String, JsonObject?>(); var keys = store.saved.keys; val lists = LinkedHashMap<String, Lists>(); val music = LinkedHashMap<String, LinkedHashMap<String, String?>>()
        var people = 0; var titles = 0
        for (e in all) {
            val kind = e.text("kind") ?: continue; val key = e.text("key") ?: continue; val id = "$kind|$key"
            val theirs = e.long("updatedAt") ?: 0
            if (theirs <= (at[id] ?: 0)) continue
            at[id] = theirs
            val data = (e["data"] as? JsonObject)?.takeIf { (e["deleted"] as? JsonPrimitive)?.booleanOrNull != true }
            if (data != null && store.joining) when {
                kind == "p" -> people++
                kind == "h" && !split(key).second.startsWith("EP_") || kind == "b" || kind == "k" && (key.startsWith("SLh|") || key.startsWith("SLb|")) -> titles++
            }
            val provider = data?.text("provider"); SourceNames.short(provider)?.let { learned[it] = provider!! }
            when (kind) {
                "h", "b" -> {
                    val (profile, own) = split(key); val to = by.getOrPut(profile) { Arrived() }
                    if (kind == "h" && own.startsWith("EP_")) { if (data != null) to.marks += data }
                    else { (if (kind == "h") to.history else to.library)[own] = data; if (data != null) raw[id] = data else raw.remove(id); done.remove(id) }
                }
                "p" -> profiles[key] = data
                "k" -> { val v = if (data == null) "" else unseal(code, data.text("v").orEmpty()) ?: continue
                    if (key.substringBefore('|') in kitKinds) { kits[key] = v; continue }
                    // A piece of a playlist file: kept in a file of its own until the rest is here.
                    if (key.startsWith("SLf|")) { val p = key.split('|'); if (p.size == 3) { val f = "syncpart-${p[1]}-${p[2]}.txt"; if (v.isEmpty()) platform.dropPart(f) else platform.write(f, v) }; continue }
                    if (key.startsWith("SLh|") || key.startsWith("SLb|") || key.startsWith("SLm|")) {
                        val p = key.split('|'); if (p.size < 3) continue
                        val to = by.getOrPut(p[1]) { Arrived() }
                        when (p[0]) {
                            "SLh" -> to.readings[p[2]] = if (data == null) null else runCatching { json.decodeFromString(Progress.serializer(), v) }.getOrNull() ?: continue
                            "SLb" -> to.books[p[2]] = if (data == null) null else runCatching { json.decodeFromString(Title.serializer(), v) }.getOrNull() ?: continue
                            else -> if (data != null) runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()?.let { o -> val k = o.text("key") ?: return@let
                                to.pages[k] = (o["marks"] as? JsonObject)?.mapNotNull { (e, x) -> (x as? JsonPrimitive)?.floatOrNull?.let { e to it.coerceIn(0f, 1f) } }?.toMap().orEmpty() }
                        }
                        continue
                    }
                    if (isMusicKey(key)) { musicProfile(key)?.let { p -> music.getOrPut(p) { LinkedHashMap() }[key] = v.takeIf { data != null } }; continue }
                    if (key.startsWith("SLc|") || key.startsWith("SLi|")) {
                        val p = key.split('|'); if (p.size < 3) continue
                        val l = lists.getOrPut(p[1]) { Lists() }
                        if (p[0] == "SLc") l.names[p[2]] = v.takeIf { data != null }
                        else if (p.size >= 4) l.items.getOrPut(p[2]) { LinkedHashMap() }[p[3]] = if (data == null) null else runCatching { json.decodeFromString(Title.serializer(), v) }.getOrNull() ?: continue
                        continue
                    }
                    keys = when (key) { "tmdb_api_key" -> keys.copy(tmdb = v); "player_os_key" -> keys.copy(osKey = v); "player_subdl_key" -> keys.copy(subdl = v); "player_ss_key" -> keys.copy(subsource = v)
                        "SLk|os_name" -> keys.copy(osName = v); "SLk|os_password" -> keys.copy(osPassword = v); "SLk|rd" -> keys.copy(rd = v); "SLk|ad" -> keys.copy(ad = v); "SLk|torbox" -> keys.copy(torbox = v); "SLk|introdb" -> keys.copy(introDb = v)
                        "SLk|ai_address" -> keys.copy(aiAddress = v); "SLk|ai_model" -> keys.copy(aiModel = v); "SLk|ai_key" -> keys.copy(aiKey = v); else -> keys } }
            }
        }
        val n = SourceNames(store.saved.installed, learned)
        store.arrived(profiles, by, keys, n)
        if (lists.isNotEmpty()) store.arrivedLists(lists)
        if (music.isNotEmpty()) store.arrivedMusic(music)
        set(state.copy(at = at + state.at.filter { (id, t) -> t > (at[id] ?: 0) }, raw = raw + state.pending.mapNotNull { (id, p) -> p.data?.takeIf { keeps(id) }?.let { id to it } }, names = learned, done = done, kits = state.kits + kits))
        if (store.joining) came = came.copy(profiles = came.profiles + people, titles = came.titles + titles)
    }

    // Parts left out (What syncs)

    /** Leaves [part] out of sync here, or brings it back ([resume]). */
    fun setPart(part: SyncPart, on: Boolean): Job? {
        if (on == (part !in state.off)) return null
        if (!on) { set(state.copy(off = state.off + part)); return null }
        return store.scope.launch { one.withLock { resume(part) }; takenKits = null; run() }
    }
    /** Every part back at once (What syncs: Everything). */
    fun everything(): List<Job> = state.off.mapNotNull { setPart(it, true) }
    /**
     * [part] back: what came for it meanwhile is taken, then what changed here goes, each as of when it was so. Newest wins either way: one changed
     * here on Monday gives way to the same changed elsewhere on Tuesday, and one changed only here goes to the others; one taken away here stays away.
     */
    private suspend fun resume(part: SyncPart) {
        var s = state
        var held = s.held.filterKeys { partOf(it) == part }; var came = s.heldIn.filterKeys { partOf(it) == part }
        // Settings changed both here and elsewhere: put together setting by setting, and that goes as newest.
        val code = s.code
        if (code != null) for ((id, mine) in held) {
            if (!id.startsWith("k|SLv|")) continue
            val e = came[id] ?: continue; val key = id.removePrefix("k|")
            val theirs = (e["data"] as? JsonObject)?.takeIf { (e["deleted"] as? JsonPrimitive)?.booleanOrNull != true }?.text("v")?.let { unseal(code, it) } ?: continue
            val ours = mine.data?.text("v")?.let { unseal(code, it) } ?: continue
            val merged = mergedSettings(s.heldFrom[key], ours, theirs, mine.at > (e.long("updatedAt") ?: 0)) ?: continue
            held = held + (id to Out(maxOf(mine.at, e.long("updatedAt") ?: 0, platform.now()), sealed(merged))); came = came - id
            s = s.copy(kits = s.kits + (key to merged))
        }
        // What changed here is known as of then, so what came before it is passed over.
        set(s.copy(off = s.off - part, held = s.held - held.keys, heldIn = s.heldIn.filterKeys { partOf(it) != part }, heldFrom = s.heldFrom.filterKeys { partOf("k|$it") != part }, at = s.at + held.mapValues { (id, o) -> maxOf(o.at, s.at[id] ?: 0) }))
        s.code?.let { take(came.values.sortedBy { it.long("updatedAt") ?: 0 }, it) }
        // What nothing newer came over goes.
        val going = held.filter { (id, o) -> (state.at[id] ?: 0) <= o.at }
        if (going.isNotEmpty()) put(going)
    }
    /** What stands for [profile] and isn't shown yet, as its source only came now. */
    fun standing(profile: String): Arrived {
        val out = Arrived()
        if (on) for ((id, o) in state.raw) { val (p, key) = split(id.substring(2)); if (p == profile && id !in state.done) (if (id.startsWith("h|")) out.history else out.library)[key] = o }
        return out
    }

    // Joining

    private fun deviceId() { if (state.device.isEmpty()) set(state.copy(device = newCode().take(16))) }
    suspend fun create(): String? = tried {
        deviceId(); val code = newCode()
        if (!ask("/v1/spaces", code, "{}").ok) return@tried tr("The server didn't take it. Try again")
        enable(code); null
    }
    /** What went wrong, or null. */
    suspend fun join(typed: String): String? = tried {
        deviceId()
        // Six digits: a code a device that syncs shows ([offer]), for the sync code itself.
        val digits = typed.filter { it.isDigit() }
        if (digits.length == 6 && typed.none { it.isLetter() }) {
            val a = withTimeout(20_000) { platform.send("$server/v1/pair/$digits", emptyMap(), null) }
            val got = if (a.ok) runCatching { json.parseToJsonElement(a.text).jsonObject.text("code") }.getOrNull() else null
            return@tried if (got == null) tr("That code wasn't found, or is over. Show a new one on your other device") else join(got)
        }
        val code = plainCode(typed)
        if (code.length != 20) return@tried tr("A code has 6 digits, or 20 letters and digits")
        val a = ask("/v1/changes?since=0", code)
        if (a.code == 404 || a.code == 400) tr("That code wasn't found. Check it and try again") else if (!a.ok) tr("The server answered {1}", a.code) else {
            // What the others call the sources, so that ours are called the same.
            val calls = runCatching { withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject["entries"]!!.jsonArray.mapNotNull { e -> (e.jsonObject["data"] as? JsonObject)?.text("provider")?.let { p -> SourceNames.short(p)?.let { it to p } } }.toMap() } }.getOrDefault(emptyMap())
            // Extensions here, and others there: first asked whether they are to be put together. Nothing goes nor is installed till then.
            asking = question(code, calls, a.text)
            // What comes is shown coming, then who's watching is asked: a profile with a PIN isn't simply opened.
            came = Came(); store.joining = true
            if (asking == null) enable(code, calls); null
        }
    }
    /** What is asked on joining, till it is answered ([JoinAsk]); null where nothing is. */
    var asking by mutableStateOf<JoinAsk?>(null); private set
    /**
     * The question for a device that has extensions of its own where the others have some it lacks (Neko Daioh, Discord: those taken off
     * a new computer came back with the old phone's sync). Null where there is nothing to ask: none here, nothing new there, or
     * extensions left out of sync already.
     */
    private suspend fun question(code: String, calls: Map<String, String>, first: String): JoinAsk? {
        if (SyncPart.Sources in state.off || store.space != null) return null
        val kit = store.saved.kitId(); val own = store.saved.kit(); val here = kitEntries(kit, own).keys
        val mine = own.installed.map { JoinExt(it.info.name, it.info.iconUrl?.replace("%size%", "128")) } + own.addons.map { JoinExt(it.name, it.logo) } + own.nuvio.map { JoinExt(it.name, null) }
        if (mine.isEmpty()) return null
        val more = LinkedHashMap<String, JoinExt>(); var text = first; var pages = 0
        while (true) {
            val (next, size) = withContext(Dispatchers.Default) {
                val o = json.parseToJsonElement(text).jsonObject; val all = (o["entries"] as? JsonArray).orEmpty().map { it.jsonObject }
                for (e in all) {
                    val key = e.text("key") ?: continue
                    if (e.text("kind") != "k" || key in here || JOIN_KINDS.none { key.startsWith("$it|$kit|") }) continue
                    val x = (e["data"] as? JsonObject)?.takeIf { (e["deleted"] as? JsonPrimitive)?.booleanOrNull != true }?.text("v")?.let { unseal(code, it) }
                        ?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                    val ext = x?.let { joinExt(it, own) }
                    if (ext == null) more.remove(key) else more[key] = ext
                }
                o.long("seq") to all.size
            }
            if (size < PAGE || next == null || ++pages >= 40) break
            val a = ask("/v1/changes?since=$next", code); if (!a.ok) throw EngineError(tr("The server answered {1}", a.code)); text = a.text
        }
        return if (more.isEmpty()) null else JoinAsk(code, calls, more.values.sortedBy { it.icon == null }, mine.sortedBy { it.icon == null })
    }
    /** An extension, add-on or Nuvio list of the others' as the question shows it, by the lists here where they have it; null for what can't run on this device ([Store.takeKit] passes it over). */
    private fun joinExt(x: JsonObject, own: Kit): JoinExt? {
        val repo = x.text("repo") ?: return (x.text("base") ?: x.text("url"))?.let { JoinExt(it.substringAfter("://").substringBefore('/').removePrefix("www."), null) }
        if ((isMangaList(repo) || KotatsuParts.isPlugin(repo)) && !store.platform.reads) return null
        val name = x.text("name") ?: return null; val list = own.repos.firstOrNull { it.url.trimEnd('/') == repo.trimEnd('/') }
        if (list?.aidoku == true && !store.platform.runsAidoku) return null
        val info = list?.plugins?.firstOrNull { it.internalName == name }
        return JoinExt(info?.name ?: name.substringAfterLast('.'), info?.iconUrl?.replace("%size%", "128"))
    }
    /** [asking] answered: the others' extensions come here and these go to them ([add]), or this device keeps its own, that part left out of sync (What syncs). */
    fun answer(add: Boolean): Job? {
        val a = asking ?: return null
        if (!add) set(state.copy(off = state.off + SyncPart.Sources))
        error = null; asking = null
        return store.scope.launch { tried { enable(a.code, a.calls); null }?.let { error = it } }
    }
    /** Left without an answer: not joined, nothing of here has gone. Having looked at what is there put this device on the others' list: it is taken off again. */
    fun notNow() {
        val a = asking ?: return
        asking = null; shownPin = null; store.joining = false
        store.scope.launch { runCatching { withTimeout(20_000) { platform.send("$server/v1/devices/${state.device}", headers(a.code), null, "DELETE") } } }
    }
    private suspend fun tried(f: suspend () -> String?): String? = try { f() } catch (e: TimeoutCancellationException) { tr("The server didn't answer") } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("The server can't be reached") }
    private suspend fun enable(code: String, calls: Map<String, String> = emptyMap()) {
        // The keys go up below with the rest: nothing of them is left to send.
        set(SyncState(code = code, device = state.device, names = calls, keysSent = true, kinds = kitKinds, off = state.off))
        val all = LinkedHashMap<String, Out>()
        fun add(id: String, data: JsonObject, at: Long) { all[id] = Out(at, data) }
        // Everything here goes up once; the newer of each stands.
        val n = names(); val s = store.saved
        fun shelf(profile: String, x: Shelf) {
            val pre = prefix(profile)
            for (p in x.history) form(p, null, n)?.let { add("h|$pre${syncKey(p.title.url)}", it, p.at.coerceAtLeast(1)) }
            for (t in x.library) form(t, null, n)?.let { add("b|$pre${syncKey(t.url)}", it, 1) }
            for (p in x.history) if (own(p.title, n)) add("k|" + readKey(profile, p.title), sealed(json.encodeToString(Progress.serializer(), p)), p.at.coerceAtLeast(1))
            for (t in x.library) if (own(t, n)) add("k|" + bookKey(profile, t), sealed(json.encodeToString(Title.serializer(), t)), 1)
            for ((key, m) in x.marks) if (n.provider(key.substringBefore('|')) == null) add("k|" + pagesKey(profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString()), 1)
            for ((key, m) in x.marks) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, 1)?.let { add("h|$pre${marksKey(url)}", it, 1) } } }
        }
        shelf(s.profile, s.shelf())
        lists(s.profile, emptyList(), s.collections, all)
        fun music(profile: String, m: MusicSaved) = musicEntries(profile, m).forEach { (k, v) -> all["k|$k"] = Out(1, sealed(v)) }
        music(s.profile, s.music)
        for (p in store.profiles) if (p.id != s.profile) music(p.id, store.shelfOf(p.id).music)
        for (p in store.profiles) if (p.id != s.profile) lists(p.id, emptyList(), store.shelfOf(p.id).collections, all)
        for (p in store.profiles) { if (p.id != s.profile) shelf(p.id, store.shelfOf(p.id)); add(
                // A first profile with no name or picture of its own gives way to the one the others have, whatever its colours; not one whose player's look was chosen.
                "p|${p.id}", form(p), if (p.id == MAIN && p.name.isBlank() && p.avatar == ROBOT && p.pin == null && PlayerStyle.read(p.player).let { it == null || it == PlayerStyle() }) 1 else p.updatedAt) }
        sealedKeys(s.keys).forEach { (k, v) -> if (v.isNotEmpty()) add("k|$k", sealed(v), 1) }
        put(all)
        run()
    }
    /** Stops here; what is here stays, and the other devices go on. */
    fun stop(removed: Boolean = false) { set(SyncState(device = state.device, off = state.off, removed = removed, copies = state.copies + if (on) store.profiles.map { it.id } else emptyList())); error = null; knownDevices = null; shownPin = null; store.scope.launch { runCatching { keepLast() } } }
    /**
     * The devices last heard of, and a PIN shown here with till when it is good: Sync's page shows them at once when it is drawn
     * again (on a TV, each time Settings' list goes over it) rather than an empty list, or a new PIN, that fill in a moment later.
     */
    var knownDevices: List<SyncDevice>? = null
    var shownPin: Pair<String, Long>? = null

    /** None where the server can't be reached (offline): Sync's page asks from its own effects, where what is thrown closed the app. */
    suspend fun devices(): List<SyncDevice> { val code = state.code ?: return emptyList()
        val a = try { ask("/v1/devices", code) } catch (e: TimeoutCancellationException) { return emptyList() } catch (e: CancellationException) { throw e } catch (_: Throwable) { return emptyList() }
        return if (!a.ok) emptyList() else runCatching { json.parseToJsonElement(a.text).jsonObject["devices"]!!.jsonArray.map { val o = it.jsonObject; SyncDevice(o.text("id")!!, dec(o.text("name")!!), o.long("lastSeen") ?: 0) } }.getOrDefault(emptyList()) }
    /** The name the person gave a device, else its own. */
    fun nameOf(id: String, own: String) = store.prefs.deviceNames[id] ?: own
    /** The tabs of [profile] open here, as sync's entry: this device's (its name with them). */
    fun tabsEntries(profile: String, t: OpenTabs?): Map<String, String> = if (state.device.isEmpty()) emptyMap() else mapOf(tabsKey(profile, state.device) to tabsEntry(nameOf(state.device, platform.deviceName), t))
    /** A device's new name (on all of them); empty gives it back its own. */
    fun rename(id: String, name: String) { val n = name.trim().take(40); store.setPrefs { it.copy(deviceNames = if (n.isEmpty()) it.deviceNames - id else it.deviceNames + (id to n)) } }
    /** Removes a device: the server tells it so when it next asks, and it stops syncing. False where the server can't be reached, and it goes on. */
    suspend fun forget(id: String): Boolean {
        val c = state.code ?: return false
        val ok = try { withTimeout(20_000) { platform.send("$server/v1/devices/$id", headers(c), null, "DELETE") }.ok } catch (e: TimeoutCancellationException) { false } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
        if (ok) rename(id, "")
        return ok
    }
    /** The sync is gone, or this device was removed from it: it stops here, and what is here stays. */
    private fun over(a: Answer): Nothing {
        val removed = runCatching { json.parseToJsonElement(a.text).jsonObject.text("error") }.getOrNull() == "removed"
        stop(removed)
        throw EngineError(if (removed) tr("This device was removed from sync") else tr("That sync isn't there any more"))
    }
    /** Removed, and what is here is kept, as a copy of its own: its friends stay with the other devices, which have the same key. */
    suspend fun keepHere() { store.friends.resetHere(store.profiles.map { it.id }); ownNow() }
    /** The profiles here are this device's own: started fresh, or their friends' keys reset. */
    fun ownNow() { set(state.copy(removed = false, copies = emptySet())) }
    /** A PIN to show here, for a device that syncs already. */
    suspend fun pin(): String? = runCatching { withTimeout(20_000) { platform.send("$server/v1/pair", emptyMap(), "{}") }.takeIf { it.ok }?.let { json.parseToJsonElement(it.text).jsonObject.text("pin") } }.getOrNull()
    /** True once joined, null when the PIN is over. */
    suspend fun checkPin(pin: String): Boolean? {
        val a = try { withTimeout(20_000) { platform.send("$server/v1/pair/$pin", emptyMap(), null) } } catch (e: TimeoutCancellationException) { return false } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        if (a.code == 404) return null
        val code = if (a.ok) runCatching { json.parseToJsonElement(a.text).jsonObject.text("code") }.getOrNull() else null
        return code != null && join(code) == null
    }
    /** Six digits to show here for a new device to type: it is given the sync code once. Shown for [OFFER_MS] (the server keeps it ten minutes). Null where the server can't be reached. */
    suspend fun offer(): String? { if (state.code == null) return null; val p = pin() ?: return null; return p.takeIf { approve(it) } }
    /** Lets the device that shows [pin] in. */
    suspend fun approve(pin: String): Boolean { val code = state.code ?: return false; return runCatching { ask("/v1/pair/${pin.filter { it.isDigit() }}", code, "{}").ok }.getOrDefault(false) }
}

package com.streamlah

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.math.abs

// Watch party: a room on a server says what plays and where it is; each device plays it from its own source and follows.
// The room is StreamLah's own party server, party/ (room.js its rules, worker.js its rooms).

const val PARTY_SERVER = "https://streamlah-party.airroom.workers.dev"
/** Where the rooms were before they moved (the same rooms, for apps from before): its links are still taken. */
const val OLD_PARTY_SERVER = "https://skystream-party.airroom.workers.dev"
/** StreamLah Assistant (bot/): puts a party in the watch party channel of StreamLah's Discord. */
const val ASSISTANT = "https://streamlah-assistant.airroom.workers.dev"
val reactions = listOf("❤️", "😂", "😮", "😢", "👏", "🔥", "👍", "👀")
val phrases = listOf("Haha", "Wow!", "Pause please", "Brb", "I'm back", "So good", "Nooo", "I love this")
const val CHAT_LENGTH = 120

/** A room's code, as people type and scan it. */
fun partyCode(raw: String?): String? = raw?.trim()?.substringAfter("/p#")?.substringAfterLast("/party/")?.substringBefore('?')?.trimEnd('/')?.uppercase()?.filter { it != ' ' && it != '-' }?.takeIf { Regex("[A-HJ-NP-Z2-9]{6}").matches(it) }
fun partyLink(code: String) = "$PARTY_SERVER/p#$code"
/** StreamLah's invite: a page of the Assistant's that opens the app in the party (streamlah://party?code=…), which chat apps don't make a link of. */
fun partyInvite(code: String) = "$ASSISTANT/party/$code"
fun prettyParty(code: String) = if (code.length == 6) code.take(3) + " " + code.drop(3) else code

/** A title as it compares: letters and digits only, in lower case. */
fun normalTitle(t: String) = t.lowercase().replace(Regex("[(\\[（【]\\s*\\d{4}\\s*[)\\]）】]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), "")

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
private fun JsonObject.yes(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

/**
 * What a party plays, so that each can find it on their own device. [source]: its name, the same everywhere.
 * [repo] and [plugin]: the list the host's extension came from and its name there, for one who hasn't it to install it (StreamLah's own; SkyStream Dev passes over them).
 * [byId]: played through Nuvio or a Stremio add-on, [itemUrl] its kind and id there ("movie|tt123"), which any add-on or Nuvio scraper of the others may have.
 * [itemUrl] may be a place on the source's own site ("/anime/naruto": Aniyomi's extensions and Vega's name their titles so): it goes
 * as a [token], as the episode's data does, so that it isn't taken for a file on a device.
 * [imdb]: its IMDb id where [itemUrl]'s is another (an add-on's catalogue by TMDB's, "movie|tmdb:123"), for those whose add-ons know it only by that.
 */
data class PartyMedia(val title: String, val source: String, val itemUrl: String, val videoUrl: String, val year: Int? = null, val poster: String? = null, val movie: Boolean = false, val season: Int? = null, val episode: Int? = null, val episodeName: String? = null,
    val repo: String? = null, val plugin: String? = null, val byId: Boolean = false, val imdb: String? = null) {
    /** Where its extension can be had, as the host said. */
    val installable get() = repo != null && plugin != null
    /** The same on every source that has it. */
    val key get() = normalTitle(title) + "|" + if (movie) "movie" else "${season ?: 1}x${episode ?: normalTitle(episodeName.orEmpty())}"
    val label get() = if (movie) title else listOfNotNull(title, episode?.let { if ((season ?: 1) > 1) "S$season E$it" else "E$it" } ?: episodeName?.ifEmpty { null }).joinToString("  ·  ")
    fun json() = buildJsonObject {
        put("key", key); put("title", title); put("source", source); put("itemUrl", if (itemUrl.startsWith("/")) token(itemUrl) else itemUrl); put("videoUrl", videoUrl); year?.let { put("year", it) }; poster?.let { put("poster", it) }
        put("movie", movie); season?.let { put("season", it) }; episode?.let { put("episode", it) }; episodeName?.let { put("episodeName", it) }
        if (repo != null && plugin != null) { put("repo", repo); put("plugin", plugin) }
        if (byId) put("ids", true)
        imdb?.let { put("imdb", it) }
    }
    companion object {
        // Another's word: a file on this device is not theirs to name.
        private val idForm = Regex("^[a-z]{2,12}\\|[^\\s/|]{1,200}$")
        private val imdbForm = Regex("^tt\\d{1,12}$")
        private fun own(u: String) = u.startsWith("/") || u.startsWith("file:") || u.startsWith("content:") || u.startsWith("magnet:") || Regex("^[A-Za-z]:[\\\\/].*").matches(u)
        fun of(e: JsonElement?): PartyMedia? {
            val o = e as? JsonObject ?: return null
            val item = o.str("itemUrl") ?: return null; val video = o.str("videoUrl") ?: return null
            if (own(item) || own(video)) return null
            val place = untoken(item)?.takeIf { it.startsWith("/") } ?: item
            return PartyMedia(o.str("title") ?: return null, o.str("source") ?: return null, place, video, o.num("year")?.toInt(), o.str("poster")?.takeIf { it.startsWith("http") }, o.yes("movie") == true, o.num("season")?.toInt(), o.num("episode")?.toInt(), o.str("episodeName"),
                o.str("repo")?.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length <= 500 }, o.str("plugin")?.takeIf { it.isNotBlank() && it.length <= 200 }, o.yes("ids") == true && idForm.matches(item),
                o.str("imdb")?.takeIf { o.yes("ids") == true && imdbForm.matches(it) && it != item.substringAfter('|') })
        }
    }
}
data class PartyMember(val id: String, val name: String, val avatar: Int = 0, val ready: Boolean = false, val away: Boolean = false, val slow: Boolean = false, val watching: Boolean = true, val look: PartyLook = PartyLook())
/** The frame and moving picture a member wears (their ids, Frames.kt), as the room passes them on. */
/** [key] and [proof]: for a team frame (Founder, Moderator), the profile's friend key and its signature of
 * "streamlah-team|<room code>|<frame>", which the party server checks against the team list; never passed on to others. */
data class PartyLook(val frame: String? = null, val picture: String? = null, val key: String? = null, val proof: String? = null) {
    companion object {
        private val id = Regex("[a-z]{1,16}")
        fun of(e: JsonElement?): PartyLook { val o = e as? JsonObject ?: return PartyLook(); return PartyLook(o.str("f")?.takeIf { id.matches(it) }, o.str("p")?.takeIf { id.matches(it) }) }
    }
    fun json() = buildJsonObject { frame?.let { put("f", it) }; picture?.let { put("p", it) }; key?.let { put("k", it) }; proof?.let { put("s", it) } }
}
/** Which video of a title it is: the same episode comes in versions of different lengths, where the same time isn't the same picture. */
data class PartyCut(val stream: String, val length: Double) { fun matches(o: PartyCut) = abs(length - o.length) <= 3 }
/**
 * The host's own link, lent to the room where the host lets it (Share my stream link), for a guest who would rather play it than
 * find their own; [m]: what the room plays, as it was lent for that alone.
 */
data class PartyLink(val m: Int, val name: String, val url: String, val type: String = "", val quality: Int = 0, val headers: Map<String, String> = emptyMap(), val subtitles: List<Subtitle> = emptyList()) {
    fun stream() = Stream(name, url, quality, type, headers, false)
    fun json() = buildJsonObject {
        put("name", name); put("url", url); put("type", type); put("quality", quality)
        if (headers.isNotEmpty()) put("headers", buildJsonObject { headers.forEach { (k, v) -> put(k, v) } })
        if (subtitles.isNotEmpty()) put("subs", buildJsonArray { subtitles.forEach { t -> add(buildJsonObject { put("lang", t.lang); put("url", t.url); if (t.headers.isNotEmpty()) put("headers", buildJsonObject { t.headers.forEach { (k, v) -> put(k, v) } }) }) } })
    }
    companion object {
        private fun web(u: String?) = u?.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length <= 4000 && !nearbyUrl(it) }
        private fun heads(e: JsonElement?) = (e as? JsonObject)?.entries?.take(16)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { k to it } }?.toMap().orEmpty()
        fun of(e: JsonElement?, m: Int): PartyLink? {
            val o = e as? JsonObject ?: return null
            if (o.num("m")?.toInt() != m) return null
            val subs = (o["subs"] as? JsonArray).orEmpty().take(12).mapNotNull { it as? JsonObject }.mapNotNull { t -> Subtitle(t.str("lang")?.take(40) ?: return@mapNotNull null, web(t.str("url")) ?: return@mapNotNull null, heads(t["headers"])) }
            return PartyLink(m, o.str("name").orEmpty().take(80), web(o.str("url")) ?: return null, o.str("type").orEmpty().take(16), o.num("quality")?.toInt() ?: 0, heads(o["headers"]), subs)
        }
    }
}
/** The host of [url], as [nearby] takes it: on this device or its own network (TorrServer, a relay of the app's), nobody else's to open. */
fun nearbyUrl(url: String) = nearby(url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').let { h -> if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':') })
private val debridWords = listOf("debrid", "premiumize", "torbox", "offcloud", "put.io", "easynews", "/rd/", "/ad/", "/pm/", "/tb/")
private val debridMarks = Regex("""\[(RD|AD|PM|TB|DL|OC|ED|PIO)\b|\b(RD|AD|PM|TB)\+|⚡""", RegexOption.IGNORE_CASE)
/**
 * Whether [s] may be lent to a party: an address of the web anybody can open, not a torrent, nor a debrid service's (a link made
 * for the host's account, and its key in it: [secrets]), nor one through an add-on set up with the host's own settings ([configured]:
 * the addresses of such add-ons, their key or account in their path), nor one behind the host's sign-in.
 */
fun lendable(s: Stream, secrets: List<String>, configured: List<String>): Boolean {
    if (s.torrent || s.drm || s.audio.isNotEmpty() || s.url.startsWith("magnet:")) return false
    if (!(s.url.startsWith("https://") || s.url.startsWith("http://")) || nearbyUrl(s.url)) return false
    val low = s.url.lowercase()
    if (debridWords.any { it in low } || debridMarks.containsMatchIn(s.name)) return false
    if (secrets.any { it.length >= 8 && it in s.url } || configured.any { s.url.startsWith(it) }) return false
    return s.headers.keys.none { it.equals("authorization", true) }
}
/** A line of the room's chat; [frame]: not words but the room saying [name] got the frame [text]. */
data class PartyChat(val n: Int, val from: String, val name: String, val text: String, val avatar: Int = 0, val look: PartyLook = PartyLook(), val frame: Boolean = false) {
    companion object { fun of(e: JsonElement?): PartyChat? { val o = e as? JsonObject ?: return null; val x = o.str("x")?.ifEmpty { null } ?: return null
        val frame = o.str("k") == "frame"; if (frame && (frameKind(x) == null || isTeamFrame(x))) return null
        return PartyChat(o.num("n")?.toInt() ?: return null, o.str("from") ?: return null, o.str("name").orEmpty(), x, o.num("avatar")?.toInt() ?: 0, PartyLook.of(o["look"]), frame) } }
}
/** A room as the server last told it. [position] in seconds, at [at] of the server's clock. */
data class PartyRoom(
    val you: String, val host: String? = null, val everyone: Boolean = false, val hostIdle: Boolean = false, val media: PartyMedia? = null, val cut: PartyCut? = null, val m: Int = 0,
    val playing: Boolean = false, val position: Double = 0.0, val at: Long = 0, val waiting: Set<String> = emptySet(), val members: List<PartyMember> = emptyList(),
    /** The host's link, where the host lends it, for what plays now. */ val link: PartyLink? = null,
) {
    val isHost get() = you == host
    val mayControl get() = isHost || everyone || hostIdle
    val running get() = playing && waiting.isEmpty()
    val me get() = members.firstOrNull { it.id == you }
    fun positionAt(serverNow: Long) = if (running) position + (serverNow - at).coerceAtLeast(0) / 1000.0 else position
    companion object {
        fun of(o: JsonObject): PartyRoom? {
            val cut = (o["cut"] as? JsonObject)?.let { c -> c.num("length")?.takeIf { it > 0 }?.let { PartyCut(c.str("stream").orEmpty(), it) } }
            return PartyRoom(
                o.str("you") ?: return null, o.str("host"), o.yes("everyone") == true, o.yes("hostIdle") == true, PartyMedia.of(o["media"]), cut, o.num("m")?.toInt() ?: 0, o.yes("playing") == true, o.num("pos") ?: return null, o.num("at")?.toLong() ?: return null,
                (o["waiting"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
                (o["members"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { p -> PartyMember(p.str("id") ?: return@mapNotNull null, p.str("name").orEmpty(), p.num("avatar")?.toInt() ?: 0, p.yes("ready") == true, p.yes("away") == true, p.yes("slow") == true, p.yes("watching") != false, PartyLook.of(p["look"])) },
                PartyLink.of(o["link"], o.num("m")?.toInt() ?: 0),
            )
        }
    }
}

/** What this device's player does. [position] in seconds; [playing] or stalled, rather than paused; [loading]: no picture though there should be. */
data class PartyLocal(val position: Double, val playing: Boolean = false, val loading: Boolean = false, val seeking: Boolean = false, val ended: Boolean = false, val speed: Float = 1f)
data class PartyStep(val play: Boolean? = null, val seekTo: Double? = null, val speed: Float? = null) { companion object { val none = PartyStep() } }

/** Keeps a player in step: a small difference is run down a touch faster or slower, only a large one is jumped, as a jump loads again. */
class PartyFollow {
    private var jumpedAt: Long? = null; private var nudging = false; private var holding = false; private var offFor = 0
    /** How long the last jump took to show pictures: the next aims that far ahead. */
    private var cost = 0.5; private var landing = false
    fun step(local: PartyLocal, target: Double, running: Boolean, now: Long): PartyStep {
        if (local.loading || local.seeking || local.ended) { if (nudging) { nudging = false; return PartyStep(speed = 1f) }; return PartyStep.none }
        val jumped = jumpedAt
        if (landing && jumped != null) { landing = false; cost = (cost * .5 + (now - jumped) / 1000.0 * .5).coerceIn(.2, 5.0) }
        val play = if (local.playing == running) null else running
        val drift = local.position - target
        val resting = jumped != null && now - jumped < REST
        if (!running) {
            holding = false
            val speed = even(local)
            if (abs(drift) > 1.5 && !resting) { jump(now); return PartyStep(play, target, speed) }
            return PartyStep(play, speed = speed)
        }
        // Ahead: it waits where it is, with what it has loaded.
        if (if (holding) drift > CLOSE else drift > FAR && drift <= LONGEST) { holding = true; return PartyStep(if (local.playing) false else null, speed = even(local)) }
        holding = false
        if (abs(drift) > FAR && !resting) { jump(now); return PartyStep(play, target + cost, even(local)) }
        // For a second and more, not for one look.
        offFor = if (abs(drift) > OFF) offFor + 1 else 0
        if (if (nudging) abs(drift) > CLOSE else offFor >= 3) { nudging = true; val speed = if (drift > 0) SLOWER else FASTER; return PartyStep(play, speed = if (near(local, speed)) null else speed) }
        return PartyStep(play, speed = even(local))
    }
    private fun jump(now: Long) { jumpedAt = now; landing = true; nudging = false; holding = false }
    private fun even(local: PartyLocal): Float? { nudging = false; return if (near(local, 1f)) null else 1f }
    private fun near(local: PartyLocal, speed: Float) = abs(local.speed - speed) < .01f
    companion object { const val CLOSE = .2; const val OFF = .6; const val FAR = 2.5; const val FASTER = 1.08f; const val SLOWER = .92f; const val LONGEST = 12.0; const val REST = 6000L }
}
/** The party this device is in, to come back to after a restart. */
/** Someone who came into the party ([joined]) or left it. */
data class PartyComing(val name: String, val avatar: Int, val joined: Boolean)
/** How long one who dropped out may take to come back before they are said to have left. */
const val BACK_MS = 5_000L

@Serializable data class PartyMemory(val code: String, val secret: String, val hostKey: String? = null, val at: Long)

/** The episode [m] means, by its numbers; sources without seasons number them all the same. */
fun partyEpisode(all: List<Episode>, m: PartyMedia): Episode? { val n = m.episode ?: return null; return all.firstOrNull { it.number == n && (it.season ?: 1) == (m.season ?: 1) } ?: all.filter { it.number == n }.singleOrNull() }

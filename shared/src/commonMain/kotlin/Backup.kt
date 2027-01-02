package com.streamlah

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

/**
 * Everything this app keeps, in one file a person keeps elsewhere: for another device, or after the app is installed anew.
 * [saved] is as the app keeps it (the profile in use, its extensions, the settings); [shelves] are the other profiles' lists
 * and history, by id; [kits] the other extensions' files, by name. The extensions' own files aren't in it: they are installed
 * again from their lists. The passwords of media servers aren't either.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class Backup(@kotlinx.serialization.EncodeDefault val app: String = BACKUP_APP, val version: String = "", val made: Long = 0, val saved: Saved = Saved(),
    val shelves: Map<String, Shelf> = emptyMap(), val kits: Map<String, Kit> = emptyMap(),
    /** Live TV's playlists kept from a file, and profiles' own pictures ([photoFile]): their text, by file name. */
    val files: Map<String, String> = emptyMap(),
    /** Only in one locked with a password (as are the subtitle sites' and debrid services' keys in [saved], [Keys.unlocked]): the sign-ins to trackers ([trackerSecrets]) and media servers ("server-<id>"), as kept apart here. */
    val secrets: Map<String, String> = emptyMap(),
    /** Each profile's friends, requests sent and come, blocks, and what it says of itself, by profile; its key for friends goes in [secrets] ("friend-key-<profile>"), so only in a locked one. */
    val friends: Map<String, FriendBook> = emptyMap(),
    /** Made on a television; null in one from before this was said. */
    val tv: Boolean? = null) {
    /** [id]'s lists and history, as the backup has them. */
    fun shelfOf(id: String) = if (id == saved.profile) saved.shelf() else shelves[id]
    /** [p]'s extensions, as the backup has them; null where they were kept apart and aren't in it. */
    fun kitOf(p: Profile): Kit? {
        val now = ordered(saved.profiles).firstOrNull { it.id == saved.profile } ?: Profile(MAIN)
        return if (kitFile(p) == kitFile(now)) saved.kit() else kits[kitFile(p)]
    }
}

/**
 * The settings of a backup as they are taken on a device with [here]. Asked once of each TV, its look stays answered: unanswered in a
 * phone's backup, the question came up over the restoring and ended it, no extension installed (Deco, Discord). From another kind of
 * device ([same] false: a phone's on a TV, a TV's on a phone), what suits this one's screen, player and speed stays its own too: a phone's
 * full look and reading ahead made a TV slow.
 */
internal fun Prefs.takenOn(here: Prefs, same: Boolean): Prefs = copy(downloadPlace = here.downloadPlace, lookAsked = here.lookAsked, turning = turning.copy(langAsked = here.turning.langAsked)).let { q ->
    if (same) q else q.copy(turning = q.turning.copy(tvRows = here.turning.tvRows), graphics = here.graphics, moves = here.moves, solid = here.solid, glassy = here.glassy, textSize = here.textSize, posterSize = here.posterSize, compact = here.compact,
        quality = here.quality, upscale = here.upscale, upscaleAll = here.upscaleAll, upscaleHinted = here.upscaleHinted, buffer = here.buffer, keepBehind = here.keepBehind,
        software = here.software, secondPlayer = here.secondPlayer, surround = here.surround, player = here.player, livePlayer = here.livePlayer) }

const val BACKUP_APP = "StreamLah"
internal val backupJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

/** [b]'s JSON, packed (gzip). On Android and computers written as a stream: all of it as one text, 100 MB with many extensions' lists, was more than a phone's memory held. */
expect fun packBackup(b: Backup): ByteArray
/** What [packBackup] made; throws where [bytes] aren't one. */
expect fun unpackBackup(bytes: ByteArray): Backup

/** A backup's file since 1.5.1: its JSON packed, as Base64. [saved] is a number so that an app from before says it isn't a backup, instead of restoring nothing. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
private data class PackedBackup(@kotlinx.serialization.EncodeDefault val app: String = BACKUP_APP, @kotlinx.serialization.EncodeDefault val packed: Int = 1, @kotlinx.serialization.EncodeDefault val saved: Int = 0, val data: String)
/** One locked with a password: sealed (AES-GCM) with a key made from the password (PBKDF2, [rounds] of HMAC-SHA256). [locked] 1, to 1.5.0: its JSON as text; 2: packed. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class LockedBackup(@kotlinx.serialization.EncodeDefault val app: String = BACKUP_APP, @kotlinx.serialization.EncodeDefault val locked: Int = 1, val salt: String, val rounds: Int, val data: String)
const val BACKUP_ROUNDS = 210_000

/** [b] as its file's text, locked where there is a [password]. */
fun writeBackup(b: Backup, password: String? = null, rounds: Int = BACKUP_ROUNDS): String {
    if (password.isNullOrEmpty()) return withData(backupJson.encodeToString(PackedBackup(data = "")), packBackup(b))
    val salt = randomBytes(16)
    val key = passwordKey(password, salt, rounds)
    return withData(backupJson.encodeToString(LockedBackup(locked = 2, salt = Base64.encode(salt), rounds = rounds, data = "")), sealBytes(key, packBackup(b)))
}
/** [empty], whose last field is "data":"", with [bytes] there: put in by hand, as the JSON writer copies so long a text many times over. */
private fun withData(empty: String, bytes: ByteArray): String { val data = Base64.encode(bytes); return StringBuilder(empty.length + data.length).append(empty, 0, empty.length - 2).append(data).append("\"}").toString() }

/** A packed or locked backup's file: what it says of itself, and where its data is in the text. Only its start is read as JSON, however long it is. */
private class Outside(val says: JsonObject, private val text: String, private val from: Int, private val to: Int) { fun bytes() = Base64.decode(text, from, to) }
private fun outside(text: String): Outside? = runCatching {
    val mark = "\"data\":\""
    val at = text.take(1000).indexOf(mark); if (at < 0) return null
    val from = at + mark.length; val to = text.indexOf('"', from); if (to < 0) return null
    val o = backupJson.parseToJsonElement(text.substring(0, from) + text.substring(to)).jsonObject
    o.takeIf { it["app"]?.jsonPrimitive?.contentOrNull == BACKUP_APP && ("locked" in it || "packed" in it) }?.let { Outside(it, text, from, to) }
}.getOrNull()

/** Null when [text] isn't a backup of this app's, or is locked ([lockedBackup]). Reads those from before they were packed too. */
fun parseBackup(text: String): Backup? = runCatching {
    outside(text)?.let { x -> return if ("locked" in x.says) null else unpackBackup(x.bytes()) }
    val o = backupJson.parseToJsonElement(text.trim()).jsonObject
    if (o["app"]?.jsonPrimitive?.contentOrNull != BACKUP_APP || "locked" in o || "packed" in o) null else backupJson.decodeFromJsonElement<Backup>(o)
}.getOrNull()

/** Whether [text] is a backup of this app's locked with a password. */
fun lockedBackup(text: String): Boolean = outside(text)?.let { "locked" in it.says } == true
/** What a password opened; no [backup] where what is inside can't be read. */
class Unlocked(val backup: Backup?)
/** The backup inside a locked one; null for a wrong password. */
fun unlockBackup(text: String, password: String): Unlocked? = runCatching {
    val x = outside(text) ?: return null
    fun of(k: String) = x.says.getValue(k).jsonPrimitive
    val packed = of("locked").int > 1
    val b = unsealBytes(passwordKey(password, Base64.decode(of("salt").content), of("rounds").int.coerceIn(1, 10_000_000)), x.bytes()) ?: return null
    Unlocked(if (packed) runCatching { unpackBackup(b) }.getOrNull() else parseBackup(b.decodeToString()))
}.getOrNull()

/** What is here, with what [b] has that isn't: a title, list or mark is never lost by restoring. */
fun Shelf.merged(b: Shelf, /** What is too many of Keep watching taken off ([Store.kept]). */ kept: (List<Progress>) -> List<Progress> = { it }): Shelf {
    val keys = library.map { it.key }.toHashSet()
    val history = kept((history.filter { h -> b.history.none { it.title.key == h.title.key && it.at > h.at } } +
        b.history.filter { n -> history.none { it.title.key == n.title.key && it.at >= n.at } }).sortedByDescending { it.at })
    val lists = collections.map { own -> b.collections.firstOrNull { it.id == own.id }?.let { o -> own.copy(items = own.items + o.items.filter { t -> own.items.none { it.key == t.key } }) } ?: own } +
        b.collections.filter { o -> collections.none { it.id == o.id } }
    val m = LinkedHashMap(marks)
    for ((k, got) in b.marks) { val own = m[k].orEmpty(); m[k] = own + got.mapValues { (e, v) -> maxOf(v, own[e] ?: 0f) } }
    return Shelf(library + b.library.filter { it.key !in keys }, history, m, (searches + b.searches).distinctBy { it.lowercase() }.take(50), lists, music.merged(b.music), plans + b.plans.filter { o -> plans.none { it.id == o.id } })
}

/** How much more [after] holds than [before]: titles in My list, in Keep watching, in the other lists. */
fun gained(before: Shelf, after: Shelf) = Triple(after.library.size - before.library.size,
    after.history.count { a -> before.history.none { it.title.key == a.title.key } },
    after.collections.sumOf { it.items.size } - before.collections.sumOf { it.items.size })

/** The extensions' lists, add-ons and Nuvio lists of [b] that aren't here. Installed extensions are left out: their files are got again. */
fun Kit.merged(b: Kit) = copy(
    repos = repos + b.repos.filter { r -> repos.none { it.url.trimEnd('/') == r.url.trimEnd('/') } },
    addons = addons + b.addons.filter { a -> addons.none { it.base == a.base } },
    nuvio = nuvio + b.nuvio.filter { l -> nuvio.none { it.url == l.url } },
)

/** What a backup without a password keeps of [Keys]: TMDB's key only. The subtitle sites' sign-ins and keys and the debrid services' keys go only in one locked with a password. */
fun Keys.unlocked() = Keys(tmdb = tmdb)

/** A key set here stays; one only the backup has is taken. */
fun Keys.filled(b: Keys) = Keys(osKey.ifEmpty { b.osKey }, osName.ifEmpty { b.osName }, osPassword.ifEmpty { b.osPassword }, subdl.ifEmpty { b.subdl },
    subsource.ifEmpty { b.subsource }, tmdb.ifEmpty { b.tmdb }, rd.ifEmpty { b.rd }, ad.ifEmpty { b.ad }, torbox.ifEmpty { b.torbox }, introDb.ifEmpty { b.introDb },
    aiAddress.ifEmpty { b.aiAddress }, aiModel.ifEmpty { b.aiModel }, aiKey.ifEmpty { b.aiKey })

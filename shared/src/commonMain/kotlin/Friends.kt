package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

/*
 * Friends, without accounts. Each profile has a key of its own, made here the first time it is wanted: a secret of 32
 * bytes ([Identity]) that is an Ed25519 key, whose public half is the profile's friend id. Its X25519 half, for sealing,
 * comes from the same secret (as libsodium does it), so a friend is one key. The secret goes to the person's other
 * devices through sync (a secret entry, "friend-key-<profile>") and into backups locked with a password only.
 *
 * The server (sync/friends.js) keeps handles, six-digit codes and an inbox per key. Every change there is signed; what
 * goes between friends is sealed for the friend alone and signed by the sender inside, so the server can neither read
 * it nor forge it. The friends list, requests and blocks are this person's: they sync and back up (SLd, SLj entries).
 */

/** The most a profile says of itself to its friends, as Discord's "About me" allows. */
const val ABOUT_MOST = 190
/** A friend not heard from in this long is taken as gone (a word comes every [BEAT] while they are here). */
const val QUIET = 13 * 60_000L
const val BEAT = 10 * 60_000L
/**
 * A friend gone quiet without saying they were away (both apps sure the other was gone, each waiting for a word: neither
 * said one) is asked again for this long, less often each time, in case they are still here.
 */
const val LINGER = 24 * 60 * 60_000L
/** The app used, a friend gone quiet is asked again: not more often than this. */
const val STIR_EVERY = 30 * 60_000L
/** An invitation to a watch party older than this is let go unsaid. */
const val INVITE_FRESH = 30 * 60_000L
/** An ask to be let into a friend's watch party waits this long. */
const val KNOCK_FRESH = 10 * 60_000L

const val FRIEND_LINK = "$SYNC_SERVER/friend#"
fun friendSecret(profile: String) = "friend-key-$profile"

private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
fun b64u(b: ByteArray) = b64u.encode(b)
fun unb64u(s: String): ByteArray? = runCatching { b64u.decode(s) }.getOrNull()

/** A profile's own key: [seed] is the secret, [key] (the public key, base64url) its friend id. */
class Identity(val seed: ByteArray) {
    init { require(seed.size == 32) }
    val key: String = b64u(Curve.publicKey(seed))
    fun sign(text: String): String = b64u(Curve.sign(text.encodeToByteArray(), seed))
    companion object {
        fun new() = Identity(randomBytes(32))
        /**
         * Kept once made: its public key is curve arithmetic, in Kotlin, slow on a TV's processor, and [Friends.identity] is
         * asked for many times a minute (each turn, each profile, the frames). Made each time, on the main thread, a projector
         * spent seconds a minute on it and the remote waited.
         */
        // Replaced whole, never changed in place: two threads at once at worst make the same one twice.
        @kotlin.concurrent.Volatile private var made = emptyMap<String, Identity>()
        fun of(secret: String?): Identity? {
            secret ?: return null
            made[secret]?.let { return it }
            val id = unb64u(secret)?.takeIf { it.size == 32 }?.let(::Identity) ?: return null
            made = (if (made.size >= 32) emptyMap() else made) + (secret to id)
            return id
        }
    }
}
fun Identity.secret() = b64u(seed)

/** Why a handle can't be one. The same rules as the server's (friends.js). */
enum class HandleProblem(val word: String) {
    Short("At least 3 letters"), Long("At most 20 letters"), Letters("Only a–z, 0–9, _ and ."), Dots("A dot can't start, end or follow a dot"), Reserved("That handle is kept for Streamlah");
    val label get() = tr(word)
}
private val RESERVED = setOf("streamlah", "admin", "administrator", "support", "help", "mod", "mods", "moderator", "staff", "team", "official",
    "system", "root", "owner", "security", "skystream", "api", "www", "app", "null", "undefined", "me", "you", "everyone", "friends", "party", "bot")
fun cleanHandle(typed: String) = typed.trim().removePrefix("@").lowercase()
fun handleProblem(h: String): HandleProblem? {
    val bare = h.replace(".", "").replace("_", "")
    return when {
        h.length < 3 -> HandleProblem.Short
        h.length > 20 -> HandleProblem.Long
        !h.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '.' } -> HandleProblem.Letters
        h.startsWith('.') || h.endsWith('.') || ".." in h -> HandleProblem.Dots
        h in RESERVED || bare in RESERVED || "streamlah" in bare -> HandleProblem.Reserved
        else -> null
    }
}

/** A watch party's code as friends are told it in presence: enough to know which party, not to join it. */
fun partyTag(code: String) = b64u(Sha512.of("streamlah-party|$code".encodeToByteArray())).take(11)

/** A signed request's body and signature, for [path] on the server. */
fun signedRequest(id: Identity, path: String, fields: Map<String, JsonElement>, at: Long): Pair<String, String> {
    val body = JsonObject(mapOf("key" to JsonPrimitive(id.key), "at" to JsonPrimitive(at)) + fields).toString()
    return body to id.sign("streamlah-friends|$path|$body")
}

/** The key that seals between an ephemeral and a friend's key: SHA-512 of what was agreed and both public halves, its first 32 bytes. */
private fun sealKey(shared: ByteArray, ephemeral: ByteArray, theirs: ByteArray) = Sha512.of("streamlah-friends-seal".encodeToByteArray() + shared + ephemeral + theirs).copyOf(32)
/** [plain] for the owner of [key] alone: an ephemeral X25519 key, then AES-GCM. Null for a key that is no key. */
fun sealFor(key: String, plain: String, random: (Int) -> ByteArray = ::randomBytes): String? {
    val theirs = unb64u(key)?.takeIf { it.size == 32 }?.let(Curve::agreeKey) ?: return null
    val e = random(32); val ephemeral = Curve.x25519Base(e)
    val shared = Curve.x25519(e, theirs)
    if (shared.all { it == 0.toByte() }) return null
    return b64u(ephemeral) + "." + sealWith(sealKey(shared, ephemeral, theirs), plain)
}
fun openSealed(id: Identity, sealed: String): String? {
    val ephemeral = unb64u(sealed.substringBefore('.', ""))?.takeIf { it.size == 32 } ?: return null
    val shared = Curve.x25519(Curve.agreeSecret(id.seed), ephemeral)
    if (shared.all { it == 0.toByte() }) return null
    val mine = Curve.x25519Base(Curve.agreeSecret(id.seed))
    return unsealWith(sealKey(shared, ephemeral, mine), sealed.substringAfter('.'))
}

/** A message for a friend: what it says signed by [from] (who, to whom, what, when), then sealed for [to]. */
fun letter(from: Identity, to: String, kind: String, id: String, at: Long, says: Map<String, JsonElement>): String? {
    val inner = JsonObject(says + mapOf("from" to JsonPrimitive(from.key), "to" to JsonPrimitive(to), "kind" to JsonPrimitive(kind), "id" to JsonPrimitive(id), "at" to JsonPrimitive(at))).toString()
    return sealFor(to, buildJsonObject { put("m", inner); put("s", from.sign("streamlah-letter|$inner")) }.toString())
}
/** What a message says, where it was sealed for [me] and signed by [from] as the same kind; null otherwise. */
fun readLetter(me: Identity, from: String, kind: String, body: String): JsonObject? = runCatching {
    val o = Json.parseToJsonElement(openSealed(me, body) ?: return null).jsonObject
    val inner = o.text("m") ?: return null; val sig = unb64u(o.text("s") ?: return null) ?: return null
    val pk = unb64u(from)?.takeIf { it.size == 32 } ?: return null
    if (!Curve.verify("streamlah-letter|$inner".encodeToByteArray(), sig, pk)) return null
    Json.parseToJsonElement(inner).jsonObject.takeIf { it.text("from") == from && it.text("to") == me.key && it.text("kind") == kind }
}.getOrNull()

/** A row of friends' things that Home can show. */
enum class FriendRow { Plans, Watched, Picks; val label get() = when (this) { Plans -> tr("Watch parties planned"); Watched -> tr("Friends watched lately"); Picks -> tr("Your friends like") } }
/** Where on Home friends' rows go: after Keep watching, after the categories, or after the source's own rows. */
enum class RowsAt { AfterWatching, AfterCategories, End; val label get() = when (this) { AfterWatching -> tr("After Keep watching"); AfterCategories -> tr("After the categories"); End -> tr("At the end") } }
/** [FriendMe.homeOrder] with any row it hasn't (one added since) at the end. */
fun FriendMe.rows() = (homeOrder + FriendRow.entries).distinct().filter { it in homeOn }

/** What a profile says of itself to friends, and what it lets them see. */
@Serializable
data class FriendMe(
    /** As the server has it; null until one is claimed. */
    val handle: String? = null, val about: String = "",
    /** Can be added by handle; off, only by QR or code. */
    val findable: Boolean = true,
    /** Friends see when the app is open, and what plays. */
    val showOnline: Boolean = true, val showWatching: Boolean = true,
    /** On its page, for friends (off until turned on): hours and titles watched, the kinds it watches most, and My list. */
    val showStats: Boolean = false, val showTaste: Boolean = false, val showList: Boolean = false,
    /** On its page too (off until turned on): what it watched lately, each title once, with the episode last at. */
    val showRecent: Boolean = false,
    /** And how many hours it has listened: a choice of its own, as those who show the hours watched never said so of their music. */
    val showHeard: Boolean = false,
    /** Friends' rows on this profile's Home, in their order, and which are on (Friends online always first, then Live TV and Keep watching). */
    val homeOrder: List<FriendRow> = FriendRow.entries, val homeOn: Set<FriendRow> = setOf(FriendRow.Plans),
    /** Where on Home they go. */
    val homeAt: RowsAt = RowsAt.AfterWatching,
    /** Handles it gave up, and when: the server keeps each for it a while ([HANDLE_HELD]), so it can take one back. */
    val left: Map<String, Long> = emptyMap(),
)
/** As the server holds a handle given up for the one who had it (friends.js HOLD). */
const val HANDLE_HELD = 14 * 86_400_000L

/** This profile's friends' rows for Home's lines: none where it has no friends. */
fun Store.friendLines(): FriendLines { val b = friends.book(); return if (b.friends.isEmpty()) FriendLines.None else FriendLines((b.me.homeOrder + FriendRow.entries).distinct(), b.me.homeOn, b.me.homeAt) }
enum class Bond { Friend, Sent, Received, Blocked }
/** Someone this profile knows by their key: a friend, a request either way, or blocked. */
@Serializable
data class Contact(
    val key: String, val bond: Bond, val handle: String? = null,
    /** As they publish them: their name, picture and words. */
    val name: String = "", val avatar: Int = ROBOT, val about: String = "",
    /** What this person calls them. */
    val nickname: String = "",
    /** Friends since; when a request was sent or came. */
    val since: Long = 0, val at: Long = 0,
    /** What they show friends on their page (their choice; null: nothing, or not heard yet). */
    val shown: Shown? = null,
    /** The frame and moving picture they wear (Frames.kt), as they publish them. */
    val frame: String? = null, val picture: String? = null,
) {
    val label get() = nickname.trim().ifEmpty { name.trim().ifEmpty { handle?.let { "@$it" } ?: tr("Someone") } }
    val face get() = Profile(id = key, name = label, avatar = avatar)
}
/** [this] as sent by someone else: no more than a page shows. */
fun Shown.clean() = copy(v = v.take(20), hours = hours?.coerceIn(0, 1_000_000), heard = heard?.coerceIn(0, 1_000_000), titles = titles?.coerceIn(0, 1_000_000), taste = taste?.take(5)?.map { it.copy(kind = it.kind.take(30), share = it.share.coerceIn(0f, 1f)) },
    list = list?.take(12)?.map { ShownTitle(it.name.take(80), it.poster?.takeIf { p -> p.startsWith("https://") || p.startsWith("http://") }?.take(300), it.type?.take(30)) }, listCount = listCount?.coerceIn(0, 100_000),
    recent = recent?.distinctBy { it.name.trim().lowercase() }?.take(8)?.map { ShownWatch(it.name.take(80), it.poster?.takeIf { p -> p.startsWith("https://") || p.startsWith("http://") }?.take(300), it.type?.take(30), it.place?.take(30), it.at.coerceAtLeast(0)) })
/** What a friend shows on their page, as they last sent it: each part only if they turned it on. [v] names this version (the card says the newest). */
@Serializable
data class Shown(val v: String = "", val hours: Int? = null, val titles: Int? = null, val taste: List<ShownKind>? = null, val list: List<ShownTitle>? = null, val listCount: Int? = null,
    /** Watched lately, newest first. */ val recent: List<ShownWatch>? = null,
    /** Finished (Completed), newest first, with watched lately; how many in all. */ val done: List<ShownTitle>? = null, val doneCount: Int? = null,
    /** Hours listened (music, radio, audiobooks). */ val heard: Int? = null)
/** A title watched lately: where in it ("S1 E3"), and about when (to the hour). */
@Serializable data class ShownWatch(val name: String, val poster: String? = null, val type: String? = null, val place: String? = null, val at: Long = 0)
@Serializable data class ShownKind(val kind: String, val share: Float)
@Serializable data class ShownTitle(val name: String, val poster: String? = null, val type: String? = null)

/** A title sent in a chat: enough to show it, and to open it where its source is here (else it is looked for by name). */
@Serializable data class SentTitle(val name: String, val url: String = "", val source: String = "", val poster: String? = null, val type: String? = null, val year: Int? = null) {
    fun clean() = SentTitle(name.take(120), url.take(600), source.take(120), poster?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.take(400), type?.take(30), year?.takeIf { it in 1800..3000 })
}
/** A moment of a video: the episode (by its source's data) and the place in it. */
@Serializable data class Moment(val season: Int? = null, val number: Int? = null, val episode: String? = null, val data: String = "", val ms: Long = 0) {
    fun clean() = Moment(season?.coerceIn(0, 10_000), number?.coerceIn(0, 100_000), episode?.take(120), data.take(1500), ms.coerceIn(0, 100L * 3_600_000))
}
/**
 * One message of a chat with a friend: words, a title (a moment of it), a planned watch party, or these together. [mine]: this
 * profile sent it. [reply]: the message it answers. Each side's reaction to it ([myReact], [theirReact]).
 */
@Serializable data class ChatLine(val id: String, val mine: Boolean, val at: Long, val text: String = "", val title: SentTitle? = null,
    val reply: String? = null, val moment: Moment? = null, val plan: String? = null, val myReact: String? = null, val theirReact: String? = null)
/** The reactions a message can have. */
val REACTS = listOf("❤️", "😂", "😮", "😢", "🔥", "👍")
/** A chat with a friend: its messages, oldest first ([CHAT_MOST] at most), when it was last read here, and up to when they read this profile's. */
@Serializable data class Chat(val lines: List<ChatLine> = emptyList(), val read: Long = 0, val seen: Long = 0) {
    val unread get() = lines.count { !it.mine && it.at > read }
    val last get() = lines.lastOrNull()
}
/** The messages kept of a chat: older ones go. */
const val CHAT_MOST = 200
/** The longest message. */
const val SAY_MOST = 1000

/** How a friend answered a planned watch party. */
enum class Rsvp { Going, Maybe, No }
/**
 * A watch party planned for a time: [host] the friend's key who planned it ("" for this profile), what, when, the friends asked
 * ([who], keys), how each answered, and this profile's own answer ([mine], as a guest). Called off: [off]. Kept until a while after it.
 */
@Serializable data class Plan(val id: String, val host: String, val title: SentTitle, val at: Long, val who: List<String> = emptyList(),
    val answers: Map<String, Rsvp> = emptyMap(), val mine: Rsvp? = null, val off: Boolean = false) {
    val hosting get() = host.isEmpty()
    fun clean() = copy(id = id.take(40), title = title.clean(), who = who.take(12).map { it.take(60) }, answers = answers.entries.take(12).associate { it.key.take(60) to it.value })
}
/** A plan is kept this long after its time (its card in the chat), then let go. */
const val PLAN_KEPT = 6 * 3_600_000L
/** A plan is shown among those to come (Home, a friend's page) this long after its time: while it is starting, not once it is past. */
const val PLAN_SHOWN = 30 * 60_000L
/** Watching a series along with a friend: where each is in it ("S1 E5"), theirs as they last said. */
@Serializable data class WatchAlong(val friend: String, val title: SentTitle, val mine: String? = null, val theirs: String? = null, val theirSeason: Int? = null, val theirNumber: Int? = null, val at: Long = 0) {
    val id get() = alongId(friend, title.name)
}
fun alongId(friend: String, name: String) = friend + "|" + name.trim().lowercase()

@Serializable data class FriendBook(val me: FriendMe = FriendMe(), val contacts: List<Contact> = emptyList(),
    /** Chats, by the friend's key: only with friends (one removed or blocked, the chat goes). */
    val chats: Map<String, Chat> = emptyMap(),
    /** Watch parties planned, by id. */
    val plans: Map<String, Plan> = emptyMap(),
    /** Series watched along with friends, by [WatchAlong.id]. */
    val alongs: Map<String, WatchAlong> = emptyMap()) {
    fun of(key: String) = contacts.firstOrNull { it.key == key }
    fun chat(key: String) = chats[key] ?: Chat()
    /** Unread messages, from friends. */
    val unread get() = chats.entries.sumOf { (k, c) -> if (of(k)?.bond == Bond.Friend) c.unread else 0 }
    /** Chats only with friends. */
    fun pruned(): FriendBook {
        fun friend(k: String) = of(k)?.bond == Bond.Friend
        return if (chats.keys.all(::friend) && plans.values.all { it.hosting || friend(it.host) } && alongs.values.all { friend(it.friend) }) this
            else copy(chats = chats.filterKeys(::friend), plans = plans.filterValues { it.hosting || friend(it.host) }, alongs = alongs.filterValues { friend(it.friend) })
    }
    val friends get() = contacts.filter { it.bond == Bond.Friend }.sortedBy { it.label.lowercase() }
    val received get() = contacts.filter { it.bond == Bond.Received }.sortedByDescending { it.at }
    val sent get() = contacts.filter { it.bond == Bond.Sent }.sortedByDescending { it.at }
    val blocked get() = contacts.filter { it.bond == Bond.Blocked }
}
/** Every profile's, by id. */
@Serializable data class FriendsSaved(val books: Map<String, FriendBook> = emptyMap())

private val whole = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
/** Sync's entries for a profile's friends: who it knows (SLd, by an md5 of the key) and what it says of itself (SLj). */
fun contactKey(profile: String, key: String) = "SLd|$profile|" + md5(key)
fun meKey(profile: String) = "SLj|$profile"
/** A chat's messages, one entry each (so two devices adding to it don't undo each other), and when it was read ("r"). */
fun chatKey(profile: String, key: String, id: String) = "SLC|$profile|" + md5(key) + "|" + id
/** A planned party ("SLP"), and a series watched along with a friend ("SLW"): one entry each. */
fun planKey(profile: String, id: String) = "SLP|$profile|$id"
fun alongKey(profile: String, id: String) = "SLW|$profile|" + md5(id)
fun friendEntries(profile: String, b: FriendBook): Map<String, String> =
    b.plans.entries.associate { (id, p) -> planKey(profile, id) to whole.encodeToString(Plan.serializer(), p) } +
    b.alongs.entries.associate { (id, a) -> alongKey(profile, id) to whole.encodeToString(WatchAlong.serializer(), a) } +
    (if (b.me != FriendMe()) mapOf(meKey(profile) to whole.encodeToString(FriendMe.serializer(), b.me)) else emptyMap()) +
        b.contacts.associate { contactKey(profile, it.key) to whole.encodeToString(Contact.serializer(), it) } +
        b.chats.flatMap { (k, c) -> c.lines.map { chatKey(profile, k, it.id) to buildJsonObject { put("k", k); put("l", whole.encodeToJsonElement(ChatLine.serializer(), it)) }.toString() } +
            (if (c.read > 0 || c.seen > 0) listOf(chatKey(profile, k, "r") to buildJsonObject { put("k", k); put("r", c.read); if (c.seen > 0) put("s", c.seen) }.toString()) else emptyList()) }
/** [b] as [want] (all sync's entries) says it is: entries that came, and those taken away (""). */
fun FriendBook.taking(profile: String, want: Map<String, String>): FriendBook {
    val me = want[meKey(profile)]?.let { v -> if (v.isEmpty()) FriendMe() else runCatching { whole.decodeFromString(FriendMe.serializer(), v) }.getOrNull() } ?: me
    val pre = "SLd|$profile|"
    val came = want.filterKeys { it.startsWith(pre) }
    val people = if (came.isEmpty()) contacts else {
        val kept = contacts.filter { came[contactKey(profile, it.key)] != "" }.associateBy { it.key }.toMutableMap()
        for ((_, v) in came) if (v.isNotEmpty()) runCatching { whole.decodeFromString(Contact.serializer(), v) }.getOrNull()?.let { kept[it.key] = it }
        kept.values.sortedBy { it.at }
    }
    // Chats: each message as it came, or gone; the time read only ever later.
    val said = want.filterKeys { it.startsWith("SLC|$profile|") }
    var chats = chats
    if (said.isNotEmpty()) {
        val byHash = (chats.keys + people.map { it.key }).associateBy { md5(it) }
        for ((k, v) in said) {
            val parts = k.split('|'); if (parts.size != 4) continue
            if (v.isEmpty()) { val key = byHash[parts[2]] ?: continue; val c = chats[key] ?: continue; if (parts[3] != "r") chats = chats + (key to c.copy(lines = c.lines.filter { it.id != parts[3] })); continue }
            val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: continue
            val key = o.text("k") ?: continue; val c = chats[key] ?: Chat()
            val read = (o["r"] as? JsonPrimitive)?.longOrNull
            if (read != null) { val seen = (o["s"] as? JsonPrimitive)?.longOrNull ?: 0L; if (read > c.read || seen > c.seen) chats = chats + (key to c.copy(read = maxOf(read, c.read), seen = maxOf(seen, c.seen))); continue }
            val line = (o["l"] as? JsonObject)?.let { runCatching { whole.decodeFromJsonElement(ChatLine.serializer(), it) }.getOrNull() } ?: continue
            // New, or changed (a reaction): as it came.
            chats = chats + (key to c.copy(lines = (c.lines.filter { it.id != line.id } + line).sortedBy { it.at }.takeLast(CHAT_MOST)))
        }
    }
    var plans = plans
    for ((k, v) in want) if (k.startsWith("SLP|$profile|")) { val id = k.removePrefix("SLP|$profile|")
        plans = if (v.isEmpty()) plans - id else runCatching { whole.decodeFromString(Plan.serializer(), v) }.getOrNull()?.let { plans + (id to it) } ?: plans }
    var alongs = alongs
    for ((k, v) in want) if (k.startsWith("SLW|$profile|")) {
        if (v.isEmpty()) { val h = k.removePrefix("SLW|$profile|"); alongs = alongs.filterKeys { md5(it) != h } }
        else runCatching { whole.decodeFromString(WatchAlong.serializer(), v) }.getOrNull()?.let { alongs = alongs + (it.id to it) }
    }
    return FriendBook(me, people, chats, plans, alongs).pruned()
}
/** What is here, with what [b] has that isn't: a friend is never lost by restoring. */
fun FriendBook.merged(b: FriendBook) = FriendBook(if (me == FriendMe()) b.me else me, contacts + b.contacts.filter { c -> contacts.none { it.key == c.key } },
    (chats.keys + b.chats.keys).associateWith { k -> val x = chat(k); val y = b.chat(k)
        Chat((x.lines + y.lines.filter { l -> x.lines.none { it.id == l.id } }).sortedBy { it.at }.takeLast(CHAT_MOST), maxOf(x.read, y.read), maxOf(x.seen, y.seen)) },
    b.plans + plans, b.alongs + alongs).pruned()

/** Someone found by handle or code. */
data class Someone(val key: String, val handle: String?, val since: Long?)
/** A handle as it is typed: whether it can be this profile's. */
sealed interface HandleState {
    data object Free : HandleState; data object Yours : HandleState; data object Taken : HandleState
    data class Bad(val problem: HandleProblem) : HandleState; data object Unknown : HandleState
}

class Friends(private val store: Store, private val server: String = SYNC_SERVER) {
    private val platform get() = store.platform
    var saved by mutableStateOf(FriendsSaved()); private set
    /** The page that shows them is open: the inbox is looked at more often. */
    var looking by mutableStateOf(false)
    private val saving = Mutex()
    private val one = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    suspend fun start() {
        saved = withContext(Dispatchers.Default) { platform.read("friends.json")?.let { runCatching { json.decodeFromString<FriendsSaved>(it) }.getOrNull() } ?: FriendsSaved() }
    }
    private fun persist() { store.scope.launch { saving.withLock { val now = saved; withContext(Dispatchers.Default) { platform.write("friends.json", json.encodeToString(now)) } } } }

    val profile get() = store.saved.profile
    fun book(profile: String = this.profile) = saved.books[profile] ?: FriendBook()
    /** A change of this person's: kept, and sent to their other devices. */
    fun change(profile: String = this.profile, f: (FriendBook) -> FriendBook) {
        val was = book(profile); val now = f(was).pruned()
        if (now == was) return
        saved = saved.copy(books = saved.books + (profile to now)); persist()
        store.sync.friendsChanged(friendEntries(profile, was), friendEntries(profile, now))
    }
    /** From the other devices: kept, not sent back. */
    fun taking(want: Map<String, String>) {
        var books = saved.books
        for (p in store.profiles) { val b = books[p.id] ?: FriendBook(); val t = b.taking(p.id, want); if (t != b) books = books + (p.id to t) }
        if (books != saved.books) { saved = saved.copy(books = books); persist() }
    }
    /** From a backup: what isn't here is added. */
    fun restoring(from: Map<String, FriendBook>) {
        for ((id, b) in from) if (store.profiles.any { it.id == id }) change(id) { it.merged(b) }
    }
    /** A profile taken away on another device: its friends and key go here too (that device told the server). */
    suspend fun dropHere(id: String) {
        withContext(Dispatchers.Default) { platform.keepSecret(friendSecret(id), null) }
        if (id in saved.books) { saved = saved.copy(books = saved.books - id); persist() }
    }
    /** Everything kept goes, here only: the keys too (the other devices keep theirs, and the server what it has). */
    suspend fun resetHere(profiles: List<String>) {
        for (id in profiles) withContext(Dispatchers.Default) { platform.keepSecret(friendSecret(id), null) }
        saved = FriendsSaved(); persist()
    }
    /** Every profile's, as sync's entries. */
    fun entriesAll() = store.profiles.fold(emptyMap<String, String>()) { a, p -> a + friendEntries(p.id, book(p.id)) }

    /** [profile]'s key; made (and kept, and synced) where there is none and [make]. */
    suspend fun identity(profile: String = this.profile, make: Boolean = false): Identity? {
        val name = friendSecret(profile)
        withContext(Dispatchers.Default) { Identity.of(platform.secret(name)) }?.let { return it }
        if (!make) return null
        val id = withContext(Dispatchers.Default) { Identity.new() }
        withContext(Dispatchers.Default) { platform.keepSecret(name, id.secret()) }
        store.sync.secretChanged(name)
        return id
    }
    /** A profile taken away: what the server has of it goes, and its key. */
    suspend fun forgetProfile(id: String) {
        // A copy left by a sync that stopped here: the profile goes on on the other devices with the same key, so the server keeps what it has.
        if (id !in store.sync.state.copies) identity(id)?.let { me -> runCatching { post(me, "/v1/friends/forget") } }
        withContext(Dispatchers.Default) { platform.keepSecret(friendSecret(id), null) }
        store.sync.secretChanged(friendSecret(id))
        if (id in saved.books) { val was = book(id); saved = saved.copy(books = saved.books - id); persist(); store.sync.friendsChanged(friendEntries(id, was), emptyMap()) }
    }

    // Supporting StreamLah: the server credits tips (Buy Me a Coffee's) to a profile's key, for the supporters' frames.

    /** How many tips are credited to [profile], or null where it can't be told (no key yet, no network). */
    suspend fun tips(profile: String = this.profile): Int? {
        val me = identity(profile) ?: return null
        val a = tried { post(me, "/v1/support/tips") }.getOrNull()?.takeIf { it.ok } ?: return null
        return o(a)?.long("tips")?.toInt()
    }
    /** The StreamLah team: a friend key to the team frame it wears ("founder", "moderator"), and the frames given to keys by
     * hand (only frames there are, never a team one), and the server's time (null from a server before it said it); null where it can't be told. */
    suspend fun team(): Team? {
        val a = tried { get("/v1/support/team") }.getOrNull()?.takeIf { it.ok } ?: return null
        val all = o(a) ?: return null
        val t = all["team"] as? JsonObject ?: return null
        val roles = t.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { isTeamFrame(it) }?.let { k to it } }.toMap()
        val given = (all["given"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
            (v as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { id -> frameKind(id) != null && !isTeamFrame(id) } }
                .distinct().takeIf { it.isNotEmpty() }?.let { k to it }
        }.toMap()
        return Team(roles, given, (all["now"] as? JsonPrimitive)?.longOrNull)
    }
    class Team(val roles: Map<String, String>, val given: Map<String, List<String>>, val now: Long?)
    /** The code to put in a tip's message so the tip comes to the profile in use, or what went wrong. */
    suspend fun tipCode(): Pair<String?, String?> {
        val me = identity(make = true) ?: return null to tr("The server can't be reached")
        val a = tried { post(me, "/v1/support/code") }.getOrElse { return null to failed(it) }
        if (a.code == 429) return null to tr("Too many tries. Try again later")
        return (o(a)?.takeIf { a.ok }?.text("code") ?: return null to tr("The server answered {1}", a.code)) to null
    }
    /** The tips made with [email] come to the profile in use: how many it has now, or what went wrong. */
    suspend fun claimTips(email: String): Pair<Int?, String?> {
        val me = identity(make = true) ?: return null to tr("The server can't be reached")
        val a = tried { post(me, "/v1/support/claim", mapOf("email" to JsonPrimitive(email.trim()))) }.getOrElse { return null to failed(it) }
        return when (a.code) {
            200 -> (o(a)?.long("tips")?.toInt() ?: 0) to null
            404 -> null to tr("No tips were made with that email")
            409 -> null to tr("Those tips already went to another profile")
            400 -> null to tr("That isn't an email address")
            429 -> null to tr("Too many tries. Try again later")
            else -> null to tr("The server answered {1}", a.code)
        }
    }

    // The server

    private suspend fun post(me: Identity, path: String, fields: Map<String, JsonElement> = emptyMap()): Answer {
        val (body, sig) = withContext(Dispatchers.Default) { signedRequest(me, path, fields, platform.now()) }
        return withTimeout(20_000) { platform.send(server + path, mapOf("x-app" to "streamlah", "content-type" to "application/json", "x-sig" to sig), body) }
    }
    /** A signed call of this profile's for what else friends share ([SharedLists]). */
    internal suspend fun ask(me: Identity, path: String, fields: Map<String, JsonElement> = emptyMap()) = post(me, path, fields)
    private suspend fun get(path: String) = withTimeout(20_000) { platform.send(server + path, mapOf("x-app" to "streamlah"), null) }
    private fun o(a: Answer) = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull()
    private fun failed(e: Throwable) = if (e is TimeoutCancellationException) tr("The server didn't answer") else tr("The server can't be reached")
    private suspend fun <T> tried(f: suspend () -> T): Result<T> = try { Result.success(f()) } catch (e: TimeoutCancellationException) { Result.failure(e) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

    /** Whether [typed] can be this profile's handle, as it is typed. */
    suspend fun check(typed: String): HandleState {
        val h = cleanHandle(typed)
        handleProblem(h)?.let { return HandleState.Bad(it) }
        if (h == book().me.handle) return HandleState.Yours
        val a = tried { get("/v1/friends/handle/$h") }.getOrNull() ?: return HandleState.Unknown
        val x = o(a) ?: return HandleState.Unknown
        return when (x.text("state")) {
            "free" -> HandleState.Free
            "found" -> if (x.text("key") == identity()?.key) HandleState.Yours else HandleState.Taken
            // Given up by this profile lately: held for it, so it can be taken back.
            "taken" -> if ((book().me.left[h] ?: 0) > platform.now() - HANDLE_HELD) HandleState.Free else HandleState.Taken
            else -> HandleState.Unknown
        }
    }
    /** Takes [typed] as this profile's handle (empty gives it up); what went wrong, or null. */
    suspend fun claim(typed: String): String? {
        val h = cleanHandle(typed).takeIf { it.isNotEmpty() }
        if (h != null) handleProblem(h)?.let { return it.label }
        val me = identity(make = true) ?: return tr("The server can't be reached")
        val a = tried { post(me, "/v1/friends/handle", mapOf("handle" to (h?.let(::JsonPrimitive) ?: JsonNull), "findable" to JsonPrimitive(book().me.findable))) }.getOrElse { return failed(it) }
        return when {
            a.ok -> { val t = platform.now(); change { b -> val was = b.me.handle
                b.copy(me = b.me.copy(handle = h, left = (b.me.left + listOfNotNull(was?.takeIf { it != h }?.to(t))).filter { (k, at) -> k != h && at > t - HANDLE_HELD })) }; null }
            a.code == 409 -> tr("That handle is taken")
            a.code == 429 -> if (o(a)?.text("what") == "handle") tr("A handle can be changed 3 times a month. Try again later") else tr("Too many tries. Try again later")
            else -> tr("The server answered {1}", a.code)
        }
    }
    /** What this profile says of itself, and lets friends see. Whether it can be found by handle goes to the server too. */
    suspend fun setMe(f: (FriendMe) -> FriendMe): String? {
        val was = book().me; val now = f(was).let { it.copy(about = it.about.take(ABOUT_MOST)) }
        change { it.copy(me = now) }
        if (now.findable != was.findable && now.handle != null) {
            val me = identity() ?: return null
            val a = tried { post(me, "/v1/friends/handle", mapOf("handle" to JsonPrimitive(now.handle), "findable" to JsonPrimitive(now.findable))) }.getOrElse { change { it.copy(me = was) }; return failed(it) }
            if (!a.ok) { change { it.copy(me = was) }; return tr("The server answered {1}", a.code) }
        }
        return null
    }
    /** Someone by their exact handle; null with what went wrong. */
    suspend fun find(typed: String): Pair<Someone?, String?> {
        val h = cleanHandle(typed)
        handleProblem(h)?.let { return null to tr("Nobody has that handle") }
        val a = tried { get("/v1/friends/handle/$h") }.getOrElse { return null to failed(it) }
        if (a.code == 429) return null to tr("Too many tries. Try again later")
        val x = o(a) ?: return null to tr("The server answered {1}", a.code)
        if (x.text("state") != "found") return null to tr("Nobody has that handle")
        val key = x.text("key") ?: return null to tr("Nobody has that handle")
        if (key == identity()?.key) return null to tr("That is you")
        return Someone(key, h, x.long("since")) to null
    }
    /** Someone by the code they show; null with what went wrong. */
    suspend fun byCode(code: String): Pair<Someone?, String?> {
        val digits = code.filter { it.isDigit() }
        if (digits.length != 6) return null to tr("A code has 6 digits")
        val a = tried { get("/v1/friends/code/$digits") }.getOrElse { return null to failed(it) }
        if (a.code == 429) return null to tr("Too many tries. Try again later")
        if (!a.ok) return null to tr("That code wasn't found, or is over")
        val x = o(a) ?: return null to tr("That code wasn't found, or is over")
        val key = x.text("key") ?: return null to tr("That code wasn't found, or is over")
        if (key == identity()?.key) return null to tr("That is your own code")
        return Someone(key, x.text("handle"), x.long("since")) to null
    }
    /** A code for others to add this profile with, and when it is over; null with what went wrong. */
    suspend fun newCode(): Pair<Pair<String, Long>?, String?> {
        val me = identity(make = true) ?: return null to tr("The server can't be reached")
        val a = tried { post(me, "/v1/friends/code") }.getOrElse { return null to failed(it) }
        if (a.code == 429) return null to tr("Too many tries. Try again later")
        val x = o(a)?.takeIf { a.ok } ?: return null to tr("The server answered {1}", a.code)
        val code = x.text("code") ?: return null to tr("The server answered {1}", a.code)
        return (code to platform.now() + (x.long("expiresIn") ?: 600) * 1000) to null
    }

    /** What this profile publishes to a friend: its handle, name, picture and words. */
    private fun card(profile: String): Map<String, JsonElement> {
        val p = store.profiles.firstOrNull { it.id == profile } ?: store.profile; val me = book(profile).me
        val look = store.saved.looks[profile]
        return mapOf("handle" to (me.handle?.let(::JsonPrimitive) ?: JsonNull), "name" to JsonPrimitive(p.label), "avatar" to JsonPrimitive(p.avatar), "about" to JsonPrimitive(me.about),
            "frame" to JsonPrimitive(look?.shownFrame.orEmpty()), "pic" to JsonPrimitive(look?.shownPicture.orEmpty())) +
            // Which version of its page it shows ("": nothing): a friend with another asks for it.
            (if (profile == this.profile) mapOf("sv" to JsonPrimitive(shownNow()?.v.orEmpty())) else emptyMap())
    }

    // A profile's page for friends: what it chose to show (FriendMe.showStats, showTaste, showList), asked for by a friend
    // whose copy is older than the card says, and kept by them on their Contact (so it syncs on their devices).

    /** What the profile in use shows friends now, or null for nothing. */
    fun shownNow(): Shown? {
        val me = book().me
        if (!me.showStats && !me.showTaste && !me.showList && !me.showRecent && !me.showHeard) return null
        val s = store.saved
        val stats = me.showStats; val taste = me.showTaste; val list = me.showList
        var titles = if (list) s.library.take(12).map { ShownTitle(it.name.take(80), it.poster?.takeIf { p -> p.startsWith("http") && p.length <= 300 }, it.type?.take(30)) } else null
        // Kept small enough for one letter: without pictures when they make it too big.
        if (titles != null && titles.sumOf { it.name.length + (it.poster?.length ?: 0) } > 2600) titles = titles.map { it.copy(poster = null) }
        val x = Shown("", if (stats) (store.watchedMs(store.profile.id) / 3_600_000L).toInt() else null, if (stats) titlesWatched(s.marks) else null,
            if (taste) tasteOf(s.library + s.history.map { it.title }).map { (k, f) -> ShownKind(k.take(30), (f * 100).toInt() / 100f) }
                // None of 0: a friend's app of 1.5.2 or before closes on one.
                .filter { it.share > 0f } else null,
            titles, if (list) s.library.size else null,
            // To the hour, so a video playing doesn't make a new version every few seconds.
            if (me.showRecent) s.history.sortedByDescending { it.at }.distinctBy { it.title.key }.filter { it.title.type != "Live" }
                // One a name: the same film from two sources is one to a friend.
                .distinctBy { it.title.name.trim().lowercase() }.take(8).map { h ->
                ShownWatch(h.title.name.take(80), h.title.poster?.takeIf { p -> p.startsWith("http") && p.length <= 300 }, h.title.type?.take(30), place(h.season, h.number), h.at / 3_600_000L * 3_600_000L) } else null,
            if (me.showRecent) store.completed().take(8).map { ShownTitle(it.title.name.take(80), it.title.poster?.takeIf { p -> p.startsWith("http") && p.length <= 300 }, it.title.type?.take(30)) } else null,
            if (me.showRecent) store.completed().size else null,
            if (me.showHeard) (store.listenedMs(store.profile.id) / 3_600_000L).toInt() else null)
        // One letter holds it all (the server takes 7000 characters, sealed): without pictures where it would be more.
        var y = x
        if (whole.encodeToString(Shown.serializer(), y).length > 4000) y = y.copy(recent = y.recent?.map { it.copy(poster = null) })
        if (whole.encodeToString(Shown.serializer(), y).length > 4000) y = y.copy(list = y.list?.map { it.copy(poster = null) })
        if (whole.encodeToString(Shown.serializer(), y).length > 4000) y = y.copy(done = y.done?.map { it.copy(poster = null) })
        return y.copy(v = whole.encodeToString(Shown.serializer(), y).hashCode().toUInt().toString(36))
    }
    /** When each friend's page was last asked for (by profile and their key): not more than every two minutes. */
    private val shownAsked = HashMap<Pair<String, String>, Long>()
    /** Asks [key] (a friend of [profile]) for their page, where [sv] says it is newer than the one kept. */
    private suspend fun askShown(profile: String, key: String, sv: String?) {
        if (sv.isNullOrEmpty()) return
        val c = book(profile).of(key)?.takeIf { it.bond == Bond.Friend } ?: return
        if (c.shown?.v == sv) return
        val now = platform.now(); if (now - (shownAsked[profile to key] ?: 0L) < 120_000) return
        shownAsked[profile to key] = now
        val me = identity(profile) ?: return
        runCatching { tell(me, key, "profile", profile, mapOf("ask" to JsonPrimitive(true))) }
    }
    /** A friend's page opened: asked for again if what is kept may be old. */
    suspend fun freshen(c: Contact) { val sv = lastSv[profile to c.key] ?: return; askShown(profile, c.key, sv) }
    /** The version each friend's card last named. */
    private val lastSv = HashMap<Pair<String, String>, String>()
    private fun Contact.withCard(x: JsonObject) = copy(handle = x.text("handle") ?: handle, name = x.text("name")?.take(40) ?: name,
        avatar = x.long("avatar")?.toInt()?.mod(PICTURES) ?: avatar, about = x.text("about")?.take(ABOUT_MOST) ?: about,
        // Only frames there are: one this version doesn't know shows none.
        frame = if (x.containsKey("frame")) x.text("frame")?.takeIf { frameKind(it)?.picture == false } else frame,
        picture = if (x.containsKey("pic")) x.text("pic")?.takeIf { frameKind(it)?.picture == true } else picture,
        // Showing nothing now: what was kept of their page goes.
        shown = if (x.text("sv") == "") null else shown)
    private suspend fun tell(me: Identity, to: String, kind: String, profile: String, more: Map<String, JsonElement> = emptyMap(), id: String = b64u(randomBytes(12))): String? {
        val sealed = withContext(Dispatchers.Default) { letter(me, to, kind, id, platform.now(), card(profile) + more) } ?: return tr("That isn't someone Streamlah can reach")
        val a = tried { post(me, "/v1/friends/send", mapOf("to" to JsonPrimitive(to), "id" to JsonPrimitive(id), "kind" to JsonPrimitive(kind), "body" to JsonPrimitive(sealed))) }.getOrElse { return failed(it) }
        return when { a.ok -> null; a.code == 429 -> tr("Too many requests today. Try again tomorrow"); else -> tr("The server answered {1}", a.code) }
    }

    /** A friend request to [f]; they see it and choose. Where they asked first, they are a friend at once. */
    suspend fun request(f: Someone): String? {
        val c = book().of(f.key)
        if (c?.bond == Bond.Friend) return tr("{1} is already your friend", c.label)
        if (c?.bond == Bond.Received) return accept(c)
        val me = identity(make = true) ?: return tr("The server can't be reached")
        if (c?.bond == Bond.Blocked) unblock(c)
        tell(me, f.key, "request", profile)?.let { return it }
        change { b -> b.copy(contacts = b.contacts.filter { it.key != f.key } + Contact(f.key, Bond.Sent, f.handle, at = platform.now())) }
        return null
    }
    suspend fun accept(c: Contact): String? {
        val me = identity(make = true) ?: return tr("The server can't be reached")
        tell(me, c.key, "accept", profile)?.let { return it }
        set(c.copy(bond = Bond.Friend, since = platform.now(), at = platform.now()))
        return null
    }
    /** A request that came, let go: they aren't told. */
    fun decline(c: Contact) = drop(c)
    /** A request sent, taken back. */
    suspend fun cancel(c: Contact): String? { identity()?.let { tell(it, c.key, "cancel", profile) }; drop(c); return null }
    suspend fun remove(c: Contact): String? { identity()?.let { tell(it, c.key, "remove", profile) }; drop(c); return null }
    /** They are no friend, and what they send goes nowhere. */
    suspend fun block(c: Contact): String? {
        val me = identity(make = true) ?: return tr("The server can't be reached")
        if (c.bond == Bond.Friend || c.bond == Bond.Sent) tell(me, c.key, if (c.bond == Bond.Friend) "remove" else "cancel", profile)
        val a = tried { post(me, "/v1/friends/block", mapOf("them" to JsonPrimitive(c.key))) }.getOrElse { return failed(it) }
        if (!a.ok) return tr("The server answered {1}", a.code)
        set(c.copy(bond = Bond.Blocked, nickname = "", at = platform.now()))
        return null
    }
    suspend fun unblock(c: Contact): String? {
        val me = identity() ?: return null
        val a = tried { post(me, "/v1/friends/block", mapOf("them" to JsonPrimitive(c.key), "blocked" to JsonPrimitive(false))) }.getOrElse { return failed(it) }
        if (!a.ok) return tr("The server answered {1}", a.code)
        drop(c); return null
    }
    fun rename(c: Contact, nickname: String) = book().of(c.key)?.let { set(it.copy(nickname = nickname.trim().take(40))) }
    private fun set(c: Contact) = change { b -> b.copy(contacts = b.contacts.filter { it.key != c.key } + c) }
    private fun drop(c: Contact) = change { b -> b.copy(contacts = b.contacts.filter { it.key != c.key }) }

    // Chats: words and titles between friends, sealed like every letter ("say"), kept per profile (they sync and back up).

    /** The chat open now (its friend's key): what comes in it isn't said over the app, and it is read. */
    var chatting by mutableStateOf<String?>(null)
    /** Says [text] and/or sends [title] (a [moment] of it, a [plan]) to [c], answering [reply]; kept in the chat once the server has it. */
    suspend fun say(c: Contact, text: String, title: SentTitle? = null, reply: String? = null, moment: Moment? = null, plan: Plan? = null): String? {
        val words = text.trim().take(SAY_MOST)
        if (words.isEmpty() && title == null) return null
        if (book().of(c.key)?.bond != Bond.Friend) return tr("{1} isn't your friend", c.label)
        val me = identity() ?: return tr("The server can't be reached")
        val id = b64u(randomBytes(12)); val t = title?.clean(); val m = moment?.clean()
        // Writing back reads what they said: they see it was.
        val theirs = book().chat(c.key).lines.lastOrNull { !it.mine }?.at
        tell(me, c.key, "say", profile, buildMap {
            if (theirs != null) put("seen", JsonPrimitive(theirs))
            if (words.isNotEmpty()) put("text", JsonPrimitive(words)); if (t != null) put("title", whole.encodeToJsonElement(SentTitle.serializer(), t))
            if (reply != null) put("reply", JsonPrimitive(reply)); if (m != null) put("moment", whole.encodeToJsonElement(Moment.serializer(), m))
            if (plan != null) put("plan", whole.encodeToJsonElement(Plan.serializer(), plan.copy(host = me.key, mine = null)))
        }, id)?.let { return it }
        val line = ChatLine(id, true, platform.now(), words, t, reply, m, plan?.id)
        change { b -> val ch = b.chat(c.key); b.copy(chats = b.chats + (c.key to ch.copy(lines = (ch.lines + line).takeLast(CHAT_MOST), read = maxOf(ch.read, line.at)))) }
        typedAt.remove(c.key)
        return null
    }
    /** A letter that isn't a message of its own (a reaction, read, typing, an answer, a plan changed, where one is in a series). */
    private suspend fun signal(to: String, what: Map<String, JsonElement>, of: String = profile): String? {
        val me = identity(of) ?: return tr("The server can't be reached")
        return tell(me, to, "say", of, what)
    }
    /** [key]'s chat read, up to now; they are told (once for each new one read). */
    fun readChat(key: String) {
        val c = book().chats[key] ?: return
        val last = c.lines.lastOrNull { !it.mine }?.at ?: return
        if (last > c.read) { change { b -> b.copy(chats = b.chats + (key to c.copy(read = last))) }
            store.scope.launch { runCatching { signal(key, mapOf("seen" to JsonPrimitive(last))) } } }
    }
    /** This profile's reaction to [line] of [key]'s chat (the same again takes it back); they see it. */
    suspend fun react(key: String, line: ChatLine, e: String): String? {
        val now = if (line.myReact == e) null else e
        signal(key, mapOf("react" to JsonPrimitive(line.id), "e" to JsonPrimitive(now.orEmpty())))?.let { return it }
        change { b -> val ch = b.chat(key); b.copy(chats = b.chats + (key to ch.copy(lines = ch.lines.map { if (it.id == line.id) it.copy(myReact = now) else it }))) }
        return null
    }
    /** Writing to [key] now: told at most every four seconds while it goes on. */
    private val typedAt = HashMap<String, Long>()
    fun typing(key: String) {
        val now = platform.now(); if (now - (typedAt[key] ?: 0L) < 4_000) return
        typedAt[key] = now; store.scope.launch { runCatching { signal(key, mapOf("typing" to JsonPrimitive(true))) } }
    }
    /** Friends writing to this profile now, until when (by profile and key). */
    private var typers by mutableStateOf(mapOf<String, Long>())
    fun isTyping(key: String) = (typers["$profile|$key"] ?: 0L) > platform.now()

    // Watch parties planned for a time: asked in a chat, answered Going, Maybe or No; a reminder as it starts, when the host
    // starts the party and asks in those going and maybe.

    /** Plans this profile is in, not called off and not past (starting now at most), soonest first. */
    fun plans(): List<Plan> = book().plans.values.filter { !it.off && platform.now() < it.at + PLAN_SHOWN }.sortedBy { it.at }
    /** Plans [title] at [at] with [who]: each is asked in their chat. */
    suspend fun plan(title: SentTitle, at: Long, who: List<Contact>): String? {
        if (who.isEmpty()) return null
        val p = Plan(b64u(randomBytes(9)), "", title.clean(), at, who.map { it.key })
        change { b -> b.copy(plans = b.plans + (p.id to p)) }
        var err: String? = null
        for (c in who) say(c, "", p.title, plan = p)?.let { err = it }
        return err
    }
    /** This profile's answer to [p] (as a guest): the host hears it, and tells the others. */
    suspend fun answer(p: Plan, a: Rsvp): String? {
        signal(p.host, mapOf("rsvp" to JsonPrimitive(p.id), "a" to JsonPrimitive(a.name)))?.let { return it }
        change { b -> b.copy(plans = b.plans + (p.id to p.copy(mine = a))) }
        return null
    }
    /** [p] called off by its host: those asked are told. */
    suspend fun callOff(p: Plan) { val now = p.copy(off = true); change { b -> b.copy(plans = b.plans + (p.id to now)) }; tellPlan(now) }
    private suspend fun tellPlan(p: Plan) { val me = identity() ?: return
        for (k in p.who) runCatching { signal(k, mapOf("planned" to whole.encodeToJsonElement(Plan.serializer(), p.copy(host = me.key, mine = null)))) } }
    /** The host starts [p]: a party, those going or maybe asked into it, and the title's page to play it. */
    suspend fun startPlan(p: Plan): String? {
        val party = store.party
        if (!party.active) party.start(store.profile.name, store.profile.avatar)?.let { return it }
        val code = party.code ?: return null
        for (k in p.who) if (p.answers[k] != Rsvp.No) book().of(k)?.let { c -> runCatching { invite(c, code, p.title.name) } }
        NavHolder.nav?.let { openSent(store, it, p.title) }
        return null
    }
    /** Plans already said as starting here (by id). */
    private val reminded = HashSet<String>()
    private fun remind() {
        val now = platform.now()
        if (!store.entered) return // At Who's watching: said once the profile is entered.
        for (p in plans()) if (now >= p.at - 60_000 && now < p.at + PLAN_SHOWN && reminded.add(p.id)) {
            if (p.hosting) store.tell(tr("{1} starts now. Start the watch party", p.title.name)) { store.scope.launch { startPlan(p)?.let { store.notice = it } } }
            else if (p.mine != Rsvp.No) { val host = book().of(p.host)
                store.tell(tr("{1} with {2} starts now", p.title.name, host?.label ?: tr("Someone"))) { NavHolder.nav?.push(Screen.Chat(p.host)) } }
        }
        // Long past: let go.
        val old = book().plans.values.filter { now > it.at + PLAN_KEPT }
        if (old.isNotEmpty()) change { b -> b.copy(plans = b.plans - old.map { it.id }.toSet()) }
    }

    // A series watched along with a friend: each says where they are in it as it changes, and the other sees it on its page.

    /** Watching [title] along with [c]: they are told, and see it too. */
    suspend fun watchAlong(c: Contact, title: SentTitle): String? {
        val t = title.clean(); val mine = placeIn(t.name)
        signal(c.key, mapOf("along" to whole.encodeToJsonElement(SentTitle.serializer(), t), "on" to JsonPrimitive(true)) + placeOf(t.name))?.let { return it }
        val a = WatchAlong(c.key, t, mine?.first, at = platform.now())
        change { b -> b.copy(alongs = b.alongs + (a.id to (b.alongs[a.id]?.copy(mine = mine?.first) ?: a))) }
        return null
    }
    /** No longer watching it along with them: told too. */
    suspend fun stopAlong(a: WatchAlong) { change { b -> b.copy(alongs = b.alongs - a.id) }; runCatching { signal(a.friend, mapOf("along" to whole.encodeToJsonElement(SentTitle.serializer(), a.title), "on" to JsonPrimitive(false))) } }
    /** [a]'s friend further in it than this profile. */
    fun ahead(a: WatchAlong): Boolean { val me = placeIn(a.title.name) ?: return a.theirs != null
        val (ts, tn) = (a.theirSeason ?: 0) to (a.theirNumber ?: return false); val (ms, mn) = (me.second ?: 0) to (me.third ?: return false)
        return ts > ms || ts == ms && tn > mn }
    /** Those [title] is watched along with. */
    fun alongsOf(name: String): List<WatchAlong> = book().alongs.values.filter { it.title.name.trim().equals(name.trim(), true) && book().of(it.friend)?.bond == Bond.Friend }
    /** Where this profile is in [name] (the episode last at): its words, season and number. */
    private fun placeIn(name: String): Triple<String, Int?, Int?>? = store.saved.history.filter { it.title.name.trim().equals(name.trim(), true) }.maxByOrNull { it.at }
        ?.let { h -> place(h.season, h.number)?.let { Triple(it, h.season, h.number) } }
    private fun placeOf(name: String): Map<String, JsonElement> = placeIn(name)?.let { (w, se, n) -> buildMap { put("place", JsonPrimitive(w)); se?.let { put("s", JsonPrimitive(it)) }; n?.let { put("n", JsonPrimitive(it)) } } } ?: emptyMap()
    /** Each series watched along: where this profile is now, said where it changed. */
    private suspend fun alongTurn() {
        for (a in book().alongs.values.toList()) {
            val now = placeIn(a.title.name)?.first ?: continue
            if (now == a.mine) continue
            if (signal(a.friend, mapOf("along" to whole.encodeToJsonElement(SentTitle.serializer(), a.title), "on" to JsonPrimitive(true)) + placeOf(a.title.name)) == null)
                change { b -> b.alongs[a.id]?.let { b.copy(alongs = b.alongs + (a.id to it.copy(mine = now))) } ?: b }
        }
    }

    /**
     * Titles friends like (in their lists, or watched lately, as they show them) that this profile hasn't in its list or watched:
     * more friends first, and friends whose taste is nearer this profile's count for more.
     */
    fun picks(): List<Pair<ShownTitle, List<Contact>>> {
        val s = store.saved
        val had = (s.library.map { it.name } + s.history.map { it.title.name }).map { it.trim().lowercase() }.toSet()
        val mine = tasteOf(s.library + s.history.map { it.title }).toMap()
        val by = LinkedHashMap<String, Pair<ShownTitle, MutableList<Pair<Contact, Float>>>>()
        for (c in book().friends) { val sh = c.shown ?: continue
            val near = 1f + (sh.taste.orEmpty().sumOf { k -> minOf(k.share, mine[k.kind] ?: 0f).toDouble() }).toFloat()
            val theirs = sh.list.orEmpty() + sh.recent.orEmpty().map { ShownTitle(it.name, it.poster, it.type) }
            for (t in theirs.distinctBy { it.name.trim().lowercase() }) { val k = t.name.trim().lowercase(); if (k in had) continue
                by.getOrPut(k) { t to mutableListOf() }.second += c to near }
        }
        return by.values.sortedByDescending { (_, l) -> l.sumOf { it.second.toDouble() } }.take(16).map { (t, l) -> t to l.map { it.first } }
    }

    // The inbox

    private var lastTurn = 0L
    /**
     * Its turn while the app is open (every ten seconds): this profile's presence said, the wires kept open, and the inbox
     * looked at as soon as a wire rings, or now and then in case one is down: every five minutes with wires, half a minute
     * without (ten seconds while the page is open). None while a video plays: what rang then is taken once it stops.
     */
    suspend fun turn() = store.scope.async { turnNow() }.await()
    // Run in the store's scope: the app's loop is started again as the app comes to the front, and a letter half sent then was taken for sent.
    private suspend fun turnNow() {
        val playing = NavHolder.nav?.stack?.lastOrNull() as? Screen.Play
        runCatching { announce(true, playing) }
        // Something done here (a page opened or left, another tab): someone is here, whatever was quiet a while.
        val top = NavHolder.nav?.let { it.stack.lastOrNull() to it.tab }
        if (top != lastTop) { val was = lastTop; lastTop = top; if (was != null) runCatching { stir() } }
        runCatching { wire() }
        runCatching { overs() }
        runCatching { remind() }
        runCatching { alongTurn() }
        if (playing != null) return
        runCatching { stillOn() }
        val every = if (live()) 5 * 60_000L else if (looking) 10_000L else 30_000L
        if (!rang && platform.now() - lastTurn < every) return
        rang = false; lastTurn = platform.now(); runCatching { take() }
    }

    // The wires (sync/wire.js): one WebSocket for each profile here with a key, open while the app is. "m" on one: something
    // came for it, so the inbox is looked at at once. A wire that falls is opened again a little later each time.

    private val wires = HashMap<String, Socket>()
    private val wireFails = HashMap<String, Int>(); private val wireAgain = HashMap<String, Long>(); private val wireSince = HashMap<String, Long>(); private val wireHeard = HashMap<String, Long>()
    /** Every wire answering (its "." comes back): the inbox needn't be looked at often. */
    private fun live(): Boolean { val now = platform.now(); return wires.isNotEmpty() && wires.keys.all { now - (wireHeard[it] ?: 0L) < 75_000 } }
    private var rang = false; private var lastDot = 0L
    /** Whether a wire is open, for the tests. */
    internal val wired get() = wires.size
    internal val wiredLive get() = live()
    private suspend fun wire() {
        val now = platform.now()
        for (p in store.profiles) {
            val me = identity(p.id) ?: continue
            if (me.key in wires || now < (wireAgain[me.key] ?: 0L)) continue
            val (body, sig) = withContext(Dispatchers.Default) { signedRequest(me, "/v1/friends/wire", emptyMap(), now) }
            var mine: Socket? = null
            val s = runCatching { platform.socket(server.replaceFirst("http", "ws") + "/v1/friends/wire?b=" + enc(body) + "&s=" + sig,
                { t -> store.scope.launch { if (wires[me.key] === mine) {
                    // Its first word: open now, so what came while there was none is taken at once.
                    val first = wireHeard[me.key].let { it == null || it < wireSince[me.key]!! }
                    wireHeard[me.key] = platform.now(); if (t == "m" || first) rung() } } },
                { _ -> store.scope.launch { if (wires[me.key] === mine) fell(me.key) } }) }.getOrNull() ?: continue
            mine = s; wires[me.key] = s; wireSince[me.key] = now; runCatching { s.send(".") }
        }
        // One that stopped answering is let go, and opened again.
        for ((k, w) in wires.toList()) if (now - maxOf(wireSince[k] ?: 0L, wireHeard[k] ?: 0L) > 75_000) { runCatching { w.close() }; fell(k) }
        // Kept open: a word every half minute (answered by the server without waking it).
        if (now - lastDot > 30_000) { lastDot = now; for (w in wires.values.toList()) runCatching { w.send(".") } }
    }
    private fun fell(key: String) {
        wires.remove(key)
        val now = platform.now()
        // Open a while: it was the network, and it is tried again soon; at once again and again: later each time, up to five minutes.
        val n = if (now - (wireSince[key] ?: 0L) > 60_000) 0 else (wireFails[key] ?: 0) + 1
        wireFails[key] = n; wireAgain[key] = now + minOf(5 * 60_000L, 2_000L shl minOf(n, 8))
    }
    private suspend fun rung() {
        val playing = NavHolder.nav?.stack?.lastOrNull() as? Screen.Play
        if (playing != null) { rang = true; return }
        lastTurn = platform.now(); runCatching { take() }
    }
    /** The wires let go: the app is put away (they are opened again on its next turn). */
    fun unwire() { val all = wires.values.toList(); wires.clear(); wireFails.clear(); wireAgain.clear(); all.forEach { runCatching { it.close() } } }
    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }

    // Presence: who is here, and what they watch. Nothing of it is kept or synced; a word not heard again in a while goes.

    /** What a friend last said of themselves: here or not, and what plays (null: nothing, or not said). */
    data class Presence(val on: Boolean, val watching: String?, val at: Long, /** In a watch party: its tag ([partyTag]), not its code. */ val party: String? = null)
    private var heard by mutableStateOf(mapOf<String, Presence>())
    /** All that was heard, to know when it changes. */
    val heardAll: Map<String, Presence> get() = heard
    /** As if the app had just started: nothing said yet, nobody heard (for the tests). */
    internal fun restarted() { said = null; saidBy = null; saidOf = null; nudged.clear(); listeners.clear(); heard = emptyMap(); asked = emptyMap(); declined = emptySet(); knocked = emptyMap() }
    /** As if [key] had said [p] (for the looks' tests). */
    internal fun heard(key: String, p: Presence) { heard = heard + ("$profile|$key" to p) }
    /** [c] (of the profile in use) as last heard: here, and what they watch; null when gone quiet ([QUIET]) or away. */
    fun presence(c: Contact): Presence? = heard["$profile|${c.key}"]?.takeIf { it.on && platform.now() - it.at < QUIET }

    private var said: String? = null; private var saidBy: String? = null; private var saidOf: String? = null; private var lastBeat = 0L
    /**
     * Another profile taken up (or none, back at who is watching) after this one said it was here: away, to its friends,
     * so it doesn't stay here for them until it goes quiet. Tried again on the next turn if it couldn't be said.
     */
    private suspend fun leave() {
        val was = saidOf ?: return
        if (was == profile && store.entered) return
        if (said?.startsWith("true|") != true) { if (was != profile) { said = null; saidBy = null; saidOf = null }; return }
        if (was == profile) return // still this one, not entered: announce says it is away
        val me = identity(was) ?: run { said = null; saidBy = null; saidOf = null; return }
        val friends = book(was).friends
        if (!room(friends.size)) return
        var all = true
        for (f in friends) if (!presenceTo(me, f.key, false, null, of = was)) all = false
        if (all) { said = null; saidBy = null; saidOf = null }
    }
    private val sends = ArrayDeque<Long>()
    /** Room for [n] more letters this hour (the server takes 400 an hour from a key; the rest are kept for chats and requests). */
    private fun room(n: Int): Boolean { val now = platform.now(); while (sends.isNotEmpty() && sends.first() < now - 3_600_000) sends.removeFirst(); return sends.size + n <= 100 }
    /** [ask]: just come (the app started, or this profile was taken up), knowing nobody yet: those here say so back. */
    /** [listen]: not shown as here ("Online now" off), but open: they go on saying they are here, and show nothing of it. */
    private suspend fun presenceTo(me: Identity, to: String, on: Boolean, watching: String?, ask: Boolean = false, of: String = profile, listen: Boolean = false): Boolean {
        if (!room(1)) return false
        sends.addLast(platform.now())
        return tell(me, to, "presence", of, buildMap { put("on", JsonPrimitive(on)); if (watching != null) put("watching", JsonPrimitive(watching)); if (ask) put("ask", JsonPrimitive(true)); if (listen) put("listen", JsonPrimitive(true)); store.party.code?.let { put("in", JsonPrimitive(partyTag(it))) } }) == null
    }
    /** What this profile says of itself now, as its friends see it: nothing to say ("hidden") while it doesn't show it is here. */
    private fun nowOf(on: Boolean, playing: Screen.Play?): Pair<Boolean, String?> {
        val me = book().me
        // Still choosing who is watching: no profile is here yet.
        if (!on || !me.showOnline || !store.entered) return false to null
        // Never what plays in a private space.
        val watching = playing?.takeIf { me.showWatching && !store.adult }?.let { pl -> val e = pl.episodes.getOrNull(pl.index)
            listOfNotNull(pl.title.name, e?.let { place(it.season, it.number) }).joinToString(" · ") }
        return true to watching
    }
    /** Open, and a profile taken up, but "Online now" off: shown to nobody, yet it sees who is here (as Discord's invisible). */
    private fun hidden(on: Boolean) = on && store.entered && !book().me.showOnline
    /** Friends not shown as here who want to know who is (by profile and their key): when they last said so. */
    private val listeners = HashMap<String, Long>()
    private fun listening(k: String, t: Long) = t - (listeners[k] ?: 0L) < QUIET
    /**
     * Said to the friends when it changes (here, away, what plays, the card); every [BEAT] again to those heard here lately,
     * so they don't take it for gone. Friends not here aren't written to on a beat: what waits for them would only fill their inbox.
     */
    suspend fun announce(on: Boolean, playing: Screen.Play? = null) {
        leave()
        val me = identity() ?: return
        val friends = book().friends.takeIf { it.isNotEmpty() } ?: return
        val (here, watching) = nowOf(on, playing)
        val listen = !here && hidden(on)
        val state = "$here|$watching|${store.party.code}|$listen|" + card(profile).toString()
        val t = platform.now()
        if (state != said || saidBy != me.key) {
            // Not here from the start (hidden, or put away first): nothing to say yet; a card changed later is said.
            val first = said == null || saidBy != me.key
            val was = said to saidBy
            said = state; saidBy = me.key; saidOf = profile; lastBeat = t
            if (first && !here && !listen) return
            // Not sent (no room this hour, no network, or stopped half way): tried again on the next turn.
            var all = false
            try { if (room(friends.size)) { all = true; for (f in friends) if (!presenceTo(me, f.key, here, watching, ask = first, listen = listen)) all = false } else return }
            finally { if (!all && said == state) { said = was.first; saidBy = was.second } }
        } else if ((here || listen) && t - lastBeat > BEAT) {
            lastBeat = t
            for (f in friends) {
                val k = "$profile|${f.key}"
                // Hidden, it says so only to those here, so they go on telling it; shown, to those listening too.
                if (presence(f) != null || (here && listening(k, t))) { presenceTo(me, f.key, here, watching, listen = listen); continue }
                // Gone quiet, never having said away: asked (they say back at once if here), after a wait twice as long each time.
                val h = heard[k]?.takeIf { it.on && t - it.at < LINGER } ?: continue
                val last = maxOf(nudged[k] ?: h.at, h.at)
                if (t - last >= maxOf(BEAT, last - h.at) && presenceTo(me, f.key, here, watching, ask = true, listen = listen)) nudged[k] = t
            }
        }
    }
    /** When each friend gone quiet ([LINGER]) was last asked (by profile and their key). */
    private val nudged = HashMap<String, Long>()
    private var lastTop: Any? = null
    /**
     * The app used: friends gone quiet without saying away are asked again (they say back at once if here), however long
     * ago they were heard (past [LINGER] too), each not more than every [STIR_EVERY].
     */
    private suspend fun stir() {
        val me = identity() ?: return
        val (here, watching) = nowOf(true, NavHolder.nav?.stack?.lastOrNull() as? Screen.Play)
        val listen = !here && hidden(true)
        if ((!here && !listen) || said == null || saidBy != me.key) return
        val t = platform.now()
        for (f in book().friends) {
            if (presence(f) != null) continue
            val k = "$profile|${f.key}"; if (heard[k]?.on != true || t - (nudged[k] ?: 0L) < STIR_EVERY) continue
            if (presenceTo(me, f.key, here, watching, ask = true, listen = listen)) nudged[k] = t
        }
    }
    /** [c] asked into the watch party [code], with what plays there ([what]), if anything yet. */
    suspend fun invite(c: Contact, code: String, what: String?, /** To listen together, not to watch. */ music: Boolean = false): String? {
        val me = identity() ?: return tr("The server can't be reached")
        return tell(me, c.key, "invite", profile, buildMap { put("party", JsonPrimitive(code)); if (what != null) put("what", JsonPrimitive(what.take(120))); if (music) put("music", JsonPrimitive(true)) })
            ?: run { val t = Triple(profile, code, c.key); asked = asked + (t to platform.now()); declined = declined - t; null }
    }
    /** Friends asked into a party (by the profile that asked, its code, their key), and when: told when this one is no longer in it. */
    private var asked by mutableStateOf(mapOf<Triple<String, String, String>, Long>())
    /** When [c] was last asked into the party [code] by the profile in use, if they were. */
    fun invitedAt(c: Contact, code: String?): Long? = code?.let { asked[Triple(profile, it, c.key)] }
    /** Asks into a party that were put aside (by the profile that asked, its code, their key). */
    private var declined by mutableStateOf(setOf<Triple<String, String, String>>())
    /** Whether [c] put aside the last ask into the party [code] (asked again, it is forgotten). */
    fun declined(c: Contact, code: String?): Boolean = code != null && Triple(profile, code, c.key) in declined
    private suspend fun overs() {
        val rooms = setOfNotNull(store.party.code, store.music.together.code); declined = declined.filter { it.second in rooms }.toSet()
        val over = asked.keys.filter { it.second !in rooms || it.first != profile }
        if (over.isEmpty()) return
        asked = asked - over.toSet()
        for (t in over) { val me = identity(t.first) ?: continue
            runCatching { tell(me, t.third, "invite", t.first, mapOf("party" to JsonPrimitive(t.second), "over" to JsonPrimitive(true))) } }
    }
    private var lastCheck = 0L
    /** Asks into parties that are over (gone from the party's server) go; one that can't be asked about stays. */
    private suspend fun stillOn() {
        val open = invites(); if (open.isEmpty() || platform.now() - lastCheck < 30_000) return
        lastCheck = platform.now()
        for (code in open.map { it.code }.distinct()) if (runCatching { PartyClient.exists(platform, code) }.getOrNull() == false) invites = invites.filterNot { it.code == code }
    }
    /** A friend's ask into their watch party [code], with what plays there ([what]), as it came to [profile]. Nothing of it is kept or synced. */
    /** As if [from] had asked the profile in use into [code] (for the looks' tests). */
    internal fun invited(from: String, code: String, what: String?) { invites = invites + Invite(profile, from, code, what, platform.now()) }
    data class Invite(val profile: String, val from: String, val code: String, val what: String?, val at: Long, val music: Boolean = false)
    private var invites by mutableStateOf(listOf<Invite>())
    /** All asks held, to know when they change. */
    val invitesAll: List<Invite> get() = invites
    /** The asks still open for the profile in use, newest first: from friends, not yet joined or put aside, and not old. */
    fun invites(): List<Invite> = invites.filter { it.profile == profile && platform.now() - it.at < INVITE_FRESH && book().of(it.from)?.bond == Bond.Friend && it.code != store.party.code && it.code != store.music.together.code }.sortedByDescending { it.at }
    // Asking to be let into a friend's watch party (a knock), and those asking to be let into this one's.

    /** A friend asking to be let into this profile's watch party, as it came to [profile]. Kept in memory only. */
    data class Knock(val profile: String, val from: String, val at: Long)
    private var knocks by mutableStateOf(listOf<Knock>())
    val knocksAll: List<Knock> get() = knocks
    /** Those asking to be let in while the profile in use is in a party, newest first. */
    fun knocks(): List<Knock> = if (!store.party.active) emptyList() else knocks.filter { it.profile == profile && platform.now() - it.at < KNOCK_FRESH && book().of(it.from)?.bond == Bond.Friend }.sortedByDescending { it.at }
    /** When this profile asked [c] to let it in (by profile and their key). */
    private var knocked by mutableStateOf(mapOf<Pair<String, String>, Long>())
    fun knockedAt(c: Contact): Long? = knocked[profile to c.key]?.takeIf { platform.now() - it < KNOCK_FRESH }
    /** Asks [c], who is in a watch party, to let this profile in: they choose, and an invitation joins it at once. */
    suspend fun knock(c: Contact): String? {
        val me = identity() ?: return tr("The server can't be reached")
        return tell(me, c.key, "invite", profile, mapOf("knock" to JsonPrimitive(true))) ?: run { knocked = knocked + ((profile to c.key) to platform.now()); null }
    }
    /** [k] let in: asked into the party, which joins them at once. */
    suspend fun letIn(k: Knock): String? {
        knocks = knocks - k
        val c = book().of(k.from) ?: return null; val code = store.party.code ?: return null
        return invite(c, code, store.party.room?.media?.label)
    }
    fun dropKnock(k: Knock) { knocks = knocks - k }
    /** As if [from] had asked to be let in (for the looks' tests). */
    internal fun knocked(from: String) { knocks = knocks + Knock(profile, from, platform.now()) }

    /** [i] put aside: they are told (so they can ask again). */
    fun dropInvite(i: Invite) {
        invites = invites - i
        store.scope.launch { identity(i.profile)?.let { me -> runCatching { tell(me, i.from, "invite", i.profile, mapOf("party" to JsonPrimitive(i.code), "no" to JsonPrimitive(true))) } } }
    }
    /** Into the party [i] asks to, with the party open; the ask is done with. */
    fun join(i: Invite) {
        invites = invites - i
        if (i.music) { store.music.toRoom(i.code); return }
        NavHolder.nav?.let { n -> n.partyPlay = null; n.party = PartyView.Room }
        store.scope.launch { store.party.join(i.code, store.profile.name, store.profile.avatar)?.let { store.notice = it } }
    }
    /** The app put away: away, to those it said it was here to. */
    suspend fun away() {
        runCatching { announce(false) }
        // Back again, it is as if just come: those here are asked, and say so back. Otherwise, where away couldn't be said
        // (the network already gone as it was put away), nothing had changed to say on its return, and friends who had
        // taken it for gone meanwhile never heard it again.
        if (saidOf == profile) { said = null; saidBy = null; saidOf = null }
        unwire()
    }

    /** What came for every profile here that has a key: requests, answers, friends gone. */
    suspend fun take() = one.withLock {
        for (p in store.profiles) {
            val me = identity(p.id) ?: continue
            val a = post(me, "/v1/friends/inbox")
            if (!a.ok) continue
            val x = o(a) ?: continue
            // The handle as the server has it (another device may have changed it).
            val handle = x.text("handle")
            if (x.containsKey("handle") && handle != book(p.id).me.handle) change(p.id) { it.copy(me = it.me.copy(handle = handle)) }
            val read = ArrayList<String>()
            for (m in (x["messages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
                val id = m.text("id") ?: continue; read += id
                val from = m.text("from") ?: continue; val kind = m.text("kind") ?: continue
                val c = book(p.id).of(from)
                if (c?.bond == Bond.Blocked) continue
                val says = withContext(Dispatchers.Default) { m.text("body")?.let { readLetter(me, from, kind, it) } } ?: continue
                val at = m.long("at") ?: platform.now()
                val was = c?.bond
                when (kind) {
                    "request" -> when (c?.bond) {
                        // They lost this one, or asked as this one asked them: friends.
                        Bond.Friend, Bond.Sent -> { tell(me, from, "accept", p.id); change(p.id) { b -> b.copy(contacts = b.contacts.filter { it.key != from } + c.withCard(says).copy(bond = Bond.Friend, since = c.since.takeIf { c.bond == Bond.Friend && it > 0 } ?: at, at = at)) } }
                        else -> change(p.id) { b -> b.copy(contacts = b.contacts.filter { it.key != from } + (c ?: Contact(from, Bond.Received)).withCard(says).copy(bond = Bond.Received, at = at)) }
                    }
                    "accept" -> if (c?.bond == Bond.Sent || c?.bond == Bond.Friend) change(p.id) { b -> b.copy(contacts = b.contacts.filter { it.key != from } + c.withCard(says).copy(bond = Bond.Friend, since = c.since.takeIf { c.bond == Bond.Friend && it > 0 } ?: at, at = at)) }
                    "cancel" -> if (c?.bond == Bond.Received) change(p.id) { b -> b.copy(contacts = b.contacts.filter { it.key != from }) }
                    "remove" -> if (c?.bond == Bond.Friend || c?.bond == Bond.Sent) change(p.id) { b -> b.copy(contacts = b.contacts.filter { it.key != from }) }
                    // Asked into a friend's watch party: said, and a press joins it (only while it is fresh: a party doesn't wait long).
                    // Kept until joined, put aside or old ([INVITE_FRESH]), for any profile here; said at once to the one in use.
                    // A friend asks to be let into this profile's watch party: a card, while it is in one.
                    "invite" -> if (c?.bond == Bond.Friend && (says["knock"] as? JsonPrimitive)?.booleanOrNull == true) {
                        if (platform.now() - at < KNOCK_FRESH) knocks = knocks.filter { it.profile != p.id || it.from != from } + Knock(p.id, from, at)
                    } else if (c?.bond == Bond.Friend) partyCode(says.text("party"))?.let { code ->
                        // An ask of ours they put aside: said in the party's list, and they can be asked again at once.
                        if ((says["no"] as? JsonPrimitive)?.booleanOrNull == true) { val t = Triple(p.id, code, from); if (t in asked) { asked = asked - t; declined = declined + t } }
                        // Their party over, or they left it: the ask goes.
                        else if ((says["over"] as? JsonPrimitive)?.booleanOrNull == true) invites = invites.filterNot { it.profile == p.id && it.from == from && it.code == code }
                        // Kept until joined, put aside, over or old ([INVITE_FRESH]), for any profile here; shown on its own card (InviteCards).
                        else if (platform.now() - at < INVITE_FRESH) {
                            val inv = Invite(p.id, from, code, says.text("what")?.take(120), at, (says["music"] as? JsonPrimitive)?.booleanOrNull == true)
                            invites = invites.filter { it.profile != p.id || it.from != from } + inv
                            // Let in after asking: in at once.
                            val knockAt = knocked[p.id to from]
                            if (p.id == profile && knockAt != null && platform.now() - knockAt < KNOCK_FRESH) { knocked = knocked - (p.id to from); join(inv); store.notice = tr("Joining {1}'s watch party", c.label) }
                        }
                    }
                    // Words or a title from a friend: kept in their chat; said over the app unless that chat is open. Or what goes
                    // with a chat: a reaction, how far they read, that they are writing, an answer to a plan, a plan changed, a series.
                    "say" -> if (c?.bond == Bond.Friend) {
                        val who = book(p.id).of(from)?.label ?: c.label
                        fun line(f: (ChatLine) -> ChatLine, lid: String) = change(p.id) { b -> val ch = b.chat(from); b.copy(chats = b.chats + (from to ch.copy(lines = ch.lines.map { if (it.id == lid) f(it) else it }))) }
                        says.long("seen")?.let { sn -> change(p.id) { b -> val ch = b.chat(from); if (sn <= ch.seen) b else b.copy(chats = b.chats + (from to ch.copy(seen = minOf(sn, platform.now())))) } }
                        when {
                            says.text("react") != null -> line({ it.copy(theirReact = says.text("e")?.takeIf { e -> e in REACTS }) }, says.text("react")!!)
                            says.long("seen") != null && says["text"] == null && says["title"] == null -> {}
                            says["typing"] != null -> { if (platform.now() - at < 15_000) typers = typers + ("${p.id}|$from" to platform.now() + 6_000) }
                            says.text("rsvp") != null -> { val pl = book(p.id).plans[says.text("rsvp")]; val a = runCatching { Rsvp.valueOf(says.text("a").orEmpty()) }.getOrNull()
                                if (pl != null && pl.hosting && a != null && from in pl.who) { val now = pl.copy(answers = pl.answers + (from to a)); change(p.id) { b -> b.copy(plans = b.plans + (pl.id to now)) }
                                    if (p.id == profile) { tellPlan(now); store.tell(when (a) { Rsvp.Going -> tr("{1} is going to {2}", who, pl.title.name); Rsvp.Maybe -> tr("{1} might come to {2}", who, pl.title.name); Rsvp.No -> tr("{1} can't come to {2}", who, pl.title.name) }) { NavHolder.nav?.push(Screen.Chat(from)) } } } }
                            says["planned"] is JsonObject -> runCatching { whole.decodeFromJsonElement(Plan.serializer(), says["planned"]!!) }.getOrNull()?.clean()?.let { got ->
                                val had = book(p.id).plans[got.id]
                                if (had != null && had.host == from) { change(p.id) { b -> b.copy(plans = b.plans + (got.id to got.copy(host = from, mine = had.mine))) }
                                    if (got.off && !had.off && p.id == profile) store.tell(tr("{1} called off {2}", who, got.title.name)) { NavHolder.nav?.push(Screen.Chat(from)) } } }
                            says["along"] is JsonObject -> runCatching { whole.decodeFromJsonElement(SentTitle.serializer(), says["along"]!!) }.getOrNull()?.clean()?.let { t ->
                                val id = alongId(from, t.name); val on = (says["on"] as? JsonPrimitive)?.booleanOrNull != false
                                if (!on) change(p.id) { b -> b.copy(alongs = b.alongs - id) }
                                else { val was = book(p.id).alongs[id]
                                    val got = (was ?: WatchAlong(from, t, at = at)).copy(theirs = says.text("place")?.take(30), theirSeason = says.long("s")?.toInt(), theirNumber = says.long("n")?.toInt(), at = at)
                                    change(p.id) { b -> b.copy(alongs = b.alongs + (id to got)) }
                                    if (p.id == profile) {
                                        if (was == null) store.tell(tr("{1} is watching {2} along with you", who, t.name)) { NavHolder.nav?.let { openSent(store, it, t) } }
                                        // Gone further than this profile: said once for each place.
                                        else if (got.theirs != was.theirs && ahead(got)) store.tell(tr("{1} is ahead in {2}: {3}", who, t.name, got.theirs.orEmpty())) { NavHolder.nav?.let { openSent(store, it, t) } }
                                    }
                                } }
                            else -> {
                                val words = says.text("text")?.trim()?.take(SAY_MOST).orEmpty()
                                val t = (says["title"] as? JsonObject)?.let { runCatching { whole.decodeFromJsonElement(SentTitle.serializer(), it) }.getOrNull() }?.clean()
                                val moment = (says["moment"] as? JsonObject)?.let { runCatching { whole.decodeFromJsonElement(Moment.serializer(), it) }.getOrNull() }?.clean()
                                val plan = (says["plan"] as? JsonObject)?.let { runCatching { whole.decodeFromJsonElement(Plan.serializer(), it) }.getOrNull() }?.clean()?.copy(host = from, mine = null)
                                if (words.isNotEmpty() || t != null) {
                                    val open = p.id == profile && chatting == from
                                    val line = ChatLine(id, false, at, words, t, says.text("reply")?.take(40), moment, plan?.id)
                                    change(p.id) { b -> val ch = b.chat(from); if (ch.lines.any { it.id == id }) b else b.copy(chats = b.chats + (from to ch.copy(lines = (ch.lines + line).sortedBy { it.at }.takeLast(CHAT_MOST), read = if (open) maxOf(ch.read, at) else ch.read)),
                                        plans = if (plan != null && b.plans[plan.id] == null) b.plans + (plan.id to plan) else b.plans) }
                                    typers = typers - "${p.id}|$from"
                                    if (p.id == profile && !open) store.tell(when {
                                        plan != null -> tr("{1} plans {2}, {3}", who, plan.title.name, whenText(plan.at, platform.now()))
                                        t != null && words.isEmpty() -> tr("{1} sent you {2}", who, t.name)
                                        else -> tr("{1}: {2}", who, words.take(80)) }) { NavHolder.nav?.push(Screen.Chat(from)) }
                                }
                            }
                        }
                    }
                    // A friend here, or away, and what they watch; their card as it is now. One newly here, or one just come who asks, hears back at once.
                    // Their page: asked for (said back, for the profile in use), or as they show it now (kept).
                    "profile" -> if (c?.bond == Bond.Friend) {
                        if ((says["ask"] as? JsonPrimitive)?.booleanOrNull == true) { if (p.id == profile) runCatching { tell(me, from, "profile", p.id, mapOf("shown" to (shownNow()?.let { whole.encodeToJsonElement(Shown.serializer(), it) } ?: JsonNull))) } }
                        else { val got = (says["shown"] as? JsonObject)?.let { runCatching { whole.decodeFromJsonElement(Shown.serializer(), it) }.getOrNull() }?.clean()
                            change(p.id) { b -> b.copy(contacts = b.contacts.map { if (it.key == from) it.withCard(says).copy(shown = got) else it }) } }
                    }
                    "presence" -> if (c?.bond == Bond.Friend) {
                        val fresh = c.withCard(says)
                        if (fresh != c) change(p.id) { b -> b.copy(contacts = b.contacts.map { if (it.key == from) fresh else it }) }
                        says.text("sv")?.let { sv -> lastSv[p.id to from] = sv; askShown(p.id, from, sv) }
                        val on = (says["on"] as? JsonPrimitive)?.booleanOrNull == true
                        val k = "${p.id}|$from"; val before = heard[k]
                        if (before == null || at >= before.at) heard = heard + (k to Presence(on, says.text("watching")?.take(120), at, says.text("in")))
                        // The party they are in now (its tag): an ask of theirs into another one, from before, is over.
                        val inTag = says.text("in")
                        invites = invites.filterNot { it.profile == p.id && it.from == from && it.at <= at && partyTag(it.code) != inTag }
                        val asks = (says["ask"] as? JsonPrimitive)?.booleanOrNull == true
                        // Hidden ("Online now" off) and wanting to know who is here: told on each beat while they are.
                        val listens = (says["listen"] as? JsonPrimitive)?.booleanOrNull == true
                        val wasListening = listening(k, platform.now())
                        if (before == null || at >= before.at) { if (listens) listeners[k] = at else listeners.remove(k) }
                        if (p.id == profile && platform.now() - at < QUIET) {
                            val (here, w) = nowOf(true, NavHolder.nav?.stack?.lastOrNull() as? Screen.Play)
                            if (on && (asks || before == null || !before.on || platform.now() - before.at >= QUIET)) {
                                // Hidden here: not shown to them, but they are asked to go on telling this one.
                                if (here) presenceTo(me, from, true, w) else if (hidden(true)) presenceTo(me, from, false, null, listen = true)
                            } else if (listens && here && (asks || !wasListening)) presenceTo(me, from, true, w)
                        }
                    }
                }
                // Said, for the profile in use: one who asks, and one who said yes.
                if (p.id == profile) book(p.id).of(from)?.let { now ->
                    val said = when {
                        kind == "request" && now.bond == Bond.Received && was != Bond.Received -> tr("{1} wants to be your friend", now.label)
                        now.bond == Bond.Friend && was == Bond.Sent -> tr("{1} accepted your friend request", now.label)
                        else -> null
                    }
                    if (said != null) store.tell(said) { NavHolder.nav?.let { n -> if (n.stack.lastOrNull() != Screen.Friends) n.push(Screen.Friends) } }
                }
            }
            if (read.isNotEmpty()) runCatching { post(me, "/v1/friends/read", mapOf("ids" to JsonArray(read.map(::JsonPrimitive)))) }
            // Playlists shared with them: how far each is (a server from before them says nothing of it).
            (x["lists"] as? JsonObject)?.let { l -> store.scope.launch { store.music.shared.heard(p.id, l.mapValues { (_, v) -> (v as? JsonPrimitive)?.longOrNull ?: 0L }) } }
        }
    }
}

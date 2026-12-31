package com.streamlah

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

// The phone as the remote of a TV or computer (a "screen"): the phone says what to play, the screen plays it from its own
// sources and says how it goes. The two talk over a line of StreamLah's relay (remote/, worker.js), which passes on what is
// sealed with a key it never has: a screen of one's own sync by the sync code, any other by a key given when it was added.

const val REMOTE_SERVER = "https://streamlah-remote.airroom.workers.dev"
/** Whose what plays from a private title is ([Screen.Play.whose]): nobody's here, so none of it is kept ([Store.keepsFor]). */
const val REMOTE_SPACE = "remote"
/** How long a screen has to say it heard a title, before it is greeted and told again. */
private const val ANSWER_MS = 4_000L

/** A TV or computer added with its code: its line, who this person is on it, and the key both have. Synced and backed up (locked). */
@Serializable data class RemoteScreen(val room: String, val me: String, val key: String, val name: String, val tv: Boolean = true, val at: Long = 0, /** What the person calls it; empty: by its own [name]. */ val called: String = "")
/** A phone a screen lets in: added with its code ([key]). */
@Serializable data class RemotePhone(val id: String, val name: String, val key: String, val at: Long = 0, /** It can take what plays here ([RemoteHost.handOver]): a phone, not a computer that sent something. */ val takes: Boolean = false,
    /** What it is called here; empty: by the name it says. */ val called: String = "", /** Which device of a sync it is ([deviceMark]), where it is on one: the one added with a code and the one of this screen's own sync are one phone. */ val dev: String = "")
/** What a screen keeps, its own and no other device's: whether phones may control it, whether they ask first, its line, its phones; [away]: phones of its own sync turned away, by name. */
@Serializable data class RemoteKept(val on: Boolean = true, val ask: Boolean = false, /** A title's extension that isn't here is added from the list the phone has it from. */ val adds: Boolean = true, val room: String = "", val phones: List<RemotePhone> = emptyList(), val seen: List<RemotePhone> = emptyList(), val away: Set<String> = emptySet(),
    /** Which sync [seen] and [away] are of ([syncMark]). */ val of: String = "", /** On a phone: screens taken off its list that haven't been told yet. */ val leaving: List<RemoteScreen> = emptyList())

/** The keys a phone presses on a screen. */
enum class RemoteKey { Up, Down, Left, Right, Ok, Back, Home, Search, /** What holding OK does on the one in focus; in the player its panel. Only to a screen that knows it ([RemoteLive.menu]). */ Menu }
/** How opening something on a screen goes, as it says to the phone. */
enum class RemoteStep { /** The profile it is for asks its PIN on the screen. */ Locked, Finding, Adding, Loading, Missing, Failed, Asking, Declined, Away, Queued }

@OptIn(ExperimentalEncodingApi::class) internal fun remoteKeyOf(text: String): ByteArray? = runCatching { Base64.decode(text) }.getOrNull()?.takeIf { it.size == 32 }
@OptIn(ExperimentalEncodingApi::class) internal fun newRemoteKey() = Base64.encode(randomBytes(32))
private val whole = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
private fun plain(vararg x: Pair<String, JsonElement>) = JsonObject(mapOf(*x)).toString()
internal fun hexBytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
/** The line all devices of one sync meet on, and the key they seal with: both of the sync code, neither tells it. */
fun syncRoom(code: String) = sha256("streamlah-remote-line|$code").take(32)
fun syncRemoteKey(code: String) = hexBytes(sha256("streamlah-remote-key|$code"))
/** Which sync a phone's profile is of, told to a screen added with a code too: its profiles are the phone's only where this is its own. Neither the code nor its line can be told from it. */
fun syncMark(code: String) = sha256("streamlah-remote-profiles|$code").take(16)
/** Which device of a sync this is, told where it was added with a code too: known only to who has the same sync code. */
fun deviceMark(code: String, device: String) = sha256("streamlah-remote-device|$code|$device").take(16)
/** The line a screen waits on while it shows [digits], and the key there: enough to ask by, not to be let in. */
fun pairRoom(digits: String) = sha256("streamlah-remote-pair|$digits").take(32)
fun pairKey(digits: String) = hexBytes(sha256("streamlah-remote-pair-key|$digits"))
/** What the code on a screen says when scanned: its digits, and a secret the digits alone don't tell. */
fun remoteLink(digits: String, secret: String) = "streamlah://remote?code=$digits&k=$secret"

internal fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.longOf(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.real(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.isOn(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

/** One line to the relay: comes back by itself while it is wanted. What is said is an object, sealed for who it goes to. */
class RemoteLine(private val platform: Platform, private val scope: CoroutineScope, val room: String, private val screen: Boolean, val me: String,
    private val keyOf: (String) -> ByteArray?, private val server: String = REMOTE_SERVER, private val onPeer: (String, Boolean, Boolean) -> Unit, private val onSay: (String, JsonObject, Boolean) -> Unit) {
    private var socket: Socket? = null; private var beat: Job? = null; private var again: Job? = null
    private var tries = 0; private var closed = false; private var heard = 0L
    /** Those on the other side now, and whether each is on this one's network. */
    val peers = mutableStateMapOf<String, Boolean>()
    var up by mutableStateOf(false); private set
    fun open(): RemoteLine {
        if (closed) return this
        beat?.cancel(); heard = platform.now()
        var mine: Socket? = null
        val s = platform.socket(server.replaceFirst("http", "ws") + "/v1/lines/$room/ws?as=${if (screen) "screen" else "phone"}&me=$me",
            { t -> scope.launch { if (mine != null && socket === mine) took(t) } }, { scope.launch { if (mine != null && socket === mine) dropped() } })
        mine = s; socket = s
        // One that stopped answering without a word (a TV asleep, a network changed) is opened anew.
        beat = scope.launch { s.send("."); while (isActive) { delay(20_000); if (platform.now() - heard > 50_000) { runCatching { s.close() }; if (socket === s) dropped(); return@launch }; s.send(".") } }
        return this
    }
    private fun took(t: String) {
        heard = platform.now(); up = true; tries = 0
        if (t == ".") return
        val o = runCatching { Json.parseToJsonElement(t) as? JsonObject }.getOrNull() ?: return
        when (o.word("t")) {
            "in" -> { val id = o.word("id") ?: return; peers[id] = o.isOn("near"); onPeer(id, true, o.isOn("near")) }
            "out" -> { val id = o.word("id") ?: return; peers.remove(id); onPeer(id, false, false) }
            "m" -> {
                val from = o.word("from") ?: return; val key = keyOf(from) ?: return
                val said = unsealWith(key, o.word("b") ?: return)?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return
                onSay(from, said, o.isOn("near"))
            }
        }
    }
    private fun dropped() {
        socket = null; up = false; beat?.cancel(); for (p in peers.keys.toList()) { peers.remove(p); onPeer(p, false, false) }
        if (closed) return
        again?.cancel(); again = scope.launch { delay((1000L shl tries.coerceAtMost(5)).coerceAtMost(30_000)); tries++; open() }
    }
    fun say(to: String, o: JsonObject) { val key = keyOf(to) ?: return; socket?.send(buildJsonObject { put("to", to); put("b", sealWith(key, o.toString())) }.toString()) }
    fun key(id: String) = keyOf(id)
    fun close() { closed = true; again?.cancel(); beat?.cancel(); val s = socket; socket = null; runCatching { s?.close() }; peers.clear(); up = false }
}

/** The page playing, as a phone's words reach it. */
interface RemotePlayer {
    val shown: Screen.Play
    val its: Player
    val offered: Streams?
    val chosen: Int
    /** None of its streams played, or none was found: in words. */
    val failed: String?
    val loading: Boolean
    fun turn()
    fun moveTo(ms: Long)
    fun episode(i: Int)
    fun chooseStream(i: Int)
    fun subtitle(id: String?)
    fun audio(id: String)
    /** What can be Subtitle 2 (its id, its name, whether it is the one on), and the name of the one on, in that list or not. */
    val seconds: List<Triple<String, String, Boolean>> get() = emptyList()
    val second: String? get() = null
    fun subtitleTwo(id: String?) {}
    /** Subtitle 1 can be translated into another language for Subtitle 2 here ([translateTwo], a language's code); how far that is, null while it isn't. */
    val translates: Boolean get() = false
    val translating: Float? get() = null
    fun translateTwo(to: String) {}
}
/** What the app's window does for a phone. */
interface RemoteStage {
    fun play(s: Screen.Play)
    fun stop()
    fun home()
    fun search()
    /** The profile the app's window is up for (another one's window is made anew); null where it is the same for all. */
    val profile: String? get() = null
    /** There is something for Back to leave: at the first page it would close the app. */
    val canBack: Boolean
    /** What it gives takes the question away again, where it still shows. */
    fun ask(title: String, note: String, yes: () -> Unit, no: () -> Unit): () -> Unit
}

/** What plays on this screen on its way to [name]'s phone ([to]): it plays on here until it has started there. [taken]: someone there said yes. */
class RemoteHanding(val id: String, val to: String, val name: String, val title: String) { var taken by mutableStateOf(false) }
/** A phone this screen could give what plays to: [key] where Streamlah is open on it now. */
class RemoteTaker(val key: String?, val name: String)

/** What a phone asks a screen to play. [hushed]: a private title, kept nowhere on the screen. [who]: the profile the phone is in, of this screen's own sync: it plays as theirs. */
class RemoteWish(val media: PartyMedia, val at: Long, val hushed: Boolean, val who: String? = null, /** The very stream it played with there. */ val link: HandedLink? = null, /** Only looked at there: nothing of it is kept here either. */ val preview: Boolean = false)
/** The PIN or password of [profile], asked on the screen as a phone in it plays something there. */
class RemoteLock(val profile: Profile, val answer: (Boolean) -> Unit)

/** A TV or computer that phones control. */
class RemoteHost(private val store: Store, private val server: String = REMOTE_SERVER) {
    private val platform get() = store.platform; private val scope get() = store.scope
    var kept by mutableStateOf(RemoteKept()); private set
    private var read = false
    private fun keep(k: RemoteKept) { kept = k; scope.launch(Dispatchers.Default) { platform.write(FILE, whole.encodeToString(RemoteKept.serializer(), k)) } }
    var stage: RemoteStage? = null
    var player by mutableStateOf<RemotePlayer?>(null); private set
    /** What plays here goes to a phone. */
    var handing by mutableStateOf<RemoteHanding?>(null); private set
    private var handOff: Job? = null
    /** Whose phone put on the private title that plays here: it alone may have it back. */
    private var from: String? = null
    /** What waits for the end of what plays; and said on the screen for a moment: what a phone started. */
    var next by mutableStateOf<RemoteWish?>(null); internal set
    var started by mutableStateOf<PartyMedia?>(null); internal set
    /** What is shown to be scanned or typed on a phone being added: digits, the secret with them, till when. */
    var offer by mutableStateOf<Triple<String, String, Long>?>(null); private set
    /** What plays was asked for from a phone's private space: hidden extensions may play it ([Store.source]), and nothing of it is kept. */
    var hushed by mutableStateOf(false); private set
    /** The PIN asked here now. */
    var lock by mutableStateOf<RemoteLock?>(null); internal set
    /** The phones that may: those added, and those of this sync that have been here. */
    val list: List<RemotePhone> get() { val twice = kept.phones.map { it.dev }.toSet() - ""; return kept.phones + (if (store.sync.on) kept.seen.filter { markOf(it.id) !in twice } else emptyList()) }
    private fun markOf(device: String) = store.sync.state.code?.let { deviceMark(it, device) }
    /** The device of this sync that [p] is, by its id there; null: it is on another, or none. */
    fun syncIdOf(p: RemotePhone): String? = if (p.key.isEmpty()) p.id else if (p.dev.isEmpty()) null else (kept.seen.map { it.id } + kept.away + store.prefs.deviceNames.keys).firstOrNull { markOf(it) == p.dev }
    /** What it is called: the name it has in sync, the one given here, else what it says. */
    fun nameOf(p: RemotePhone) = syncIdOf(p)?.let { store.prefs.deviceNames[it] } ?: p.called.ifEmpty { p.name }
    private fun nameOf(p: On): String { val id = p.id.substringBefore('.'); return if (p.line === ours) store.sync.nameOf(id, p.name) else kept.phones.firstOrNull { it.id == id }?.let(::nameOf)?.ifEmpty { null } ?: p.name }
    /** A phone added with a code, called [name] here; empty gives it back its own. */
    fun rename(id: String, name: String) = keep(kept.copy(phones = kept.phones.map { if (it.id == id) it.copy(called = name.trim().take(40).let { n -> if (n == it.name) "" else n }) else it }))
    /** Those no longer among this sync's [devices] go from the list. */
    fun stillSynced(devices: Set<String>) { if (store.sync.state.device in devices && kept.seen.any { it.id !in devices }) keep(kept.copy(seen = kept.seen.filter { it.id in devices })) }
    private val session = sha256(newSecretWord()).take(16)
    private class On(val line: RemoteLine, val id: String) { var name = ""; /** This sitting of a phone that takes what plays here; null: it doesn't. */ var takes: String? = null; var near = false; /** It came to this screen's own door: on this network, whatever the relay sees. */ var came = false; var last = 0L; var hello = false; var told = ""; var toldAt = 0L; var toldPos = 0L; var toldGoing = false; /** Finding the episodes it asked to see. */ var finding: Job? = null }
    private val phones = mutableStateMapOf<String, On>()
    /** Phones that are controlling it now, by name. */
    val here get() = phones.values.filter { it.hello }.map(::nameOf).distinct()
    private var ours: RemoteLine? = null; private var own: RemoteLine? = null; private var pairing: RemoteLine? = null
    private var loop: Job? = null; private var opening: Job? = null; private var pairOff: Job? = null
    private var step: Pair<RemoteStep, PartyMedia?>? = null; private var stepAt = 0L
    private var showing = false
    private var door: Door? = null; private var doorAsked = false
    /** Going to another profile for a phone; and the app was left meanwhile. */
    private var turning = false; private var gone = false

    /** Whether this device can be controlled at all: a television or a computer. */
    val can get() = platform.isTv || platform.hasWindow
    /** The app is in sight here, or left: only then does it listen. Asked again as sync starts or a phone is added. */
    suspend fun shown(on: Boolean) {
        if (!read) { val k = withContext(Dispatchers.Default) { platform.read(FILE)?.let { runCatching { whole.decodeFromString(RemoteKept.serializer(), it) }.getOrNull() } }; if (!read) { read = true; if (k != null) kept = k; if (kept.leaving.isNotEmpty()) store.remote.settle() } }
        // The window made anew for another profile isn't the app left: the phone that asked for it keeps its line.
        if (turning) { gone = !on; return }
        showing = on; settle()
    }
    fun syncChanged() { if (read) settle() }
    private fun settle() {
        // Another sync's phones aren't this one's.
        store.sync.state.code?.let(::syncMark)?.let { m -> if (read && can && kept.of != m) keep(if (kept.of.isEmpty()) kept.copy(of = m) else kept.copy(of = m, seen = emptyList(), away = emptySet())) }
        val on = can && showing && kept.on
        val code = store.sync.state.code?.takeIf { on }
        if (ours?.room != code?.let(::syncRoom)) { shut(ours); ours = code?.let { c -> val key = syncRemoteKey(c); line(syncRoom(c), store.sync.state.device.ifEmpty { "screen" }) { key } } }
        val room = kept.room.takeIf { on && kept.phones.isNotEmpty() && it.isNotEmpty() }
        if (own?.room != room) { shut(own); own = room?.let { r -> line(r, "screen") { from -> kept.phones.firstOrNull { it.id == from.substringBefore('.') }?.let { remoteKeyOf(it.key) } } } }
        if (!on) { unpair(); loop?.cancel(); loop = null; shutDoor() }
    }
    private fun line(room: String, me: String, key: (String) -> ByteArray?): RemoteLine {
        lateinit var l: RemoteLine
        l = RemoteLine(platform, scope, room, true, me, key, server, { id, here, _ -> if (!here) phones.remove("$room/$id") }) { from, o, near -> heard(l, from, o, near) }
        return l.open()
    }
    private fun shut(l: RemoteLine?) { l ?: return; l.close(); phones.keys.filter { it.startsWith(l.room + "/") }.forEach { phones.remove(it) } }
    fun allow(on: Boolean) { keep(kept.copy(on = on)); settle() }
    fun askFirst(on: Boolean) = keep(kept.copy(ask = on))
    fun addMissing(on: Boolean) = keep(kept.copy(adds = on))
    /** Takes a phone away: one added with a code can't come back without another; one of this sync is turned away by its id until let in again. */
    fun remove(p: RemotePhone) {
        val synced = syncIdOf(p); val ids = setOfNotNull(p.id, synced)
        keep(kept.copy(phones = kept.phones.filter { it.id != p.id }, away = kept.away + setOfNotNull(synced), seen = kept.seen.filter { it.id != synced }))
        phones.entries.filter { it.value.id.substringBefore('.') in ids }.forEach { (k, on) -> on.line.say(on.id, buildJsonObject { put("t", "out") }); phones.remove(k) }
        settle()
    }
    fun letBack() = keep(kept.copy(away = emptySet()))
    /** On a phone: [s] is off its list and is to be told, now or once it is open ([RemoteControl.farewells]). */
    internal fun leaves(s: RemoteScreen) = keep(kept.copy(leaving = kept.leaving.filter { it.me != s.me && platform.now() - it.at < LEAVE_MS } + s.copy(at = platform.now())))
    internal fun left(s: RemoteScreen) = keep(kept.copy(leaving = kept.leaving.filter { it.me != s.me }))

    // Adding a phone
    /** The phone asking to be let in, and what takes its question away. */
    private var asker: String? = null; private var unask: (() -> Unit)? = null
    fun pair() {
        unpair()
        val digits = secureRandom().nextInt(100_000, 1_000_000).toString(); val secret = newSecretWord()
        offer = Triple(digits, secret, platform.now() + PAIR_MS)
        val key = pairKey(digits)
        lateinit var l: RemoteLine
        // Who asked has given up: nobody is left to be let in. A moment is waited, as a phone's line may only have blinked.
        l = RemoteLine(platform, scope, pairRoom(digits), true, "screen", { key }, server, { id, here, _ -> if (!here) scope.launch { delay(4000); if (id !in l.peers && asker == id) { unask?.invoke(); unask = null; asker = null } } }) { from, o, _ ->
            val theirs = o.word("key"); val name = o.word("name")?.take(60)?.trim()?.ifEmpty { null } ?: "?"
            if (o.word("t") == "ask" && theirs != null && offer?.first == digits) {
                val yes = {
                    val dev = o.word("dev")?.take(16).orEmpty(); val p = RemotePhone(newSecretWord().take(16), name, newRemoteKey(), platform.now(), dev = dev)
                    val room = kept.room.ifEmpty { sha256(newSecretWord()).take(32) }
                    val s = RemoteScreen(room, p.id, p.key, platform.deviceName.substringBefore(" · Streamlah").let { n -> screenName().ifEmpty { n } }, platform.isTv, platform.now())
                    val sealed = sealFor(theirs, whole.encodeToString(RemoteScreen.serializer(), s))
                    if (sealed != null) { l.say(from, buildJsonObject { put("t", "added"); put("screen", sealed) }); /* Added again, it is there once, and let in again on its sync too. */ keep(kept.copy(room = room, phones = kept.phones.filter { dev.isEmpty() || it.dev != dev } + p, away = kept.away.filter { dev.isEmpty() || markOf(it) != dev }.toSet())); settle(); store.notice = tr("{1} can control this screen now", nameOf(p)) }
                    scope.launch { delay(1500); unpair() }; Unit
                }
                // Scanned: it was in front of this screen. The digits alone could be guessed: someone here says yes.
                if (o.word("k") == secret) yes()
                else { asker = from; unask = stage?.ask(tr("Let {1} control this screen?", name), tr("It typed the code shown here."), yes) { l.say(from, buildJsonObject { put("t", "no") }) } }
            }
        }
        pairing = l.open()
        pairOff = scope.launch { delay(PAIR_MS); unpair() }
    }
    fun unpair() { unask?.invoke(); unask = null; asker = null; pairOff?.cancel(); pairing?.close(); pairing = null; offer = null }
    fun screenName() = store.sync.state.device.let { d -> if (d.isEmpty()) "" else store.sync.nameOf(d, "") }.ifEmpty { deviceWord(platform.deviceName) }

    // What a phone says
    private fun heard(l: RemoteLine, from: String, o: JsonObject, near: Boolean) {
        val base = from.substringBefore('.'); if (l === ours && base in kept.away) return
        val key = l.room + "/" + from
        if (o.word("t") == "took") { took(key, o); return }
        // Taken off that phone's list: off this one's too. Its key is for nothing else, so said again it does nothing.
        if (o.word("t") == "forget" && l === own) { l.say(from, buildJsonObject { put("t", "out") }); kept.phones.firstOrNull { it.id == base }?.let(::remove); return }
        // Open there, not looking at this screen: known as one that takes what plays here, told nothing of it.
        if (o.word("t") == "here") {
            val p = phones.getOrPut(key) { On(l, from) }; p.name = o.word("name")?.take(60).orEmpty(); p.takes = o.word("ps"); p.near = near || p.came; p.hello = false
            seen(l, base, p, o.word("dev")); return
        }
        if (o.word("t") == "hello") {
            val p = phones.getOrPut(key) { On(l, from) }; p.takes = o.word("ps")
            p.name = o.word("name")?.take(60).orEmpty(); p.near = near || p.came; p.hello = true; if (!p.near) openDoor(); p.told = ""; p.last = 0
            seen(l, base, p, o.word("dev")); watch(); tell(p); return
        }
        val p = phones[key] ?: return
        // Said in this sitting, and only once: a message the relay kept and sent again does nothing.
        val n = o.longOf("n") ?: return
        if (o.word("s") != session || n <= p.last) return
        p.last = n; p.near = near || p.came
        did(p, o)
        scope.launch { delay(60); for (x in phones.values) if (x.hello) tell(x) }
    }
    private fun seen(l: RemoteLine, base: String, p: On, dev: String?) {
        val now = platform.now(); val takes = p.takes != null
        if (l === ours) keep(kept.copy(seen = (listOf(RemotePhone(base, p.name, "", now, takes)) + kept.seen.filter { it.id != base }).take(12)))
        else keep(kept.copy(phones = kept.phones.map { if (it.id == base) it.copy(name = p.name.ifEmpty { it.name }, at = now, takes = takes, dev = dev?.take(16).orEmpty()) else it }))
    }

    // What plays here, gone on with on a phone
    /** The phones it could go to, those open now first; what is private only to the phone it came from. */
    val takers: List<RemoteTaker> get() {
        val here = phones.entries.filter { (_, p) -> p.takes != null && (!hushed || p.near && p.id.substringBefore('.') == from) }.sortedBy { nameOf(it.value) }
        val ids = here.map { it.value.id.substringBefore('.') }.toSet()
        // One on both lines is one phone.
        fun twice(id: String) = kept.phones.firstOrNull { it.id == id }?.let(::syncIdOf).let { it != null && it in ids }
        return here.filter { !twice(it.value.id.substringBefore('.')) }.map { (k, p) -> RemoteTaker(k, nameOf(p)) } + if (hushed) emptyList() else list.filter { it.takes && it.id !in ids && !twice(it.id) }.map { RemoteTaker(null, nameOf(it)) }
    }
    /** There is a phone that has been here, or another screen: the player has its button for it. */
    val sends get() = can && kept.on && (list.any { it.takes } || store.saved.remotes.values.any { it.key.isNotEmpty() })
    /** Offers what plays to the phone [key]: it asks there first, and this screen plays on until it has started there. */
    fun handOver(key: String, ask: RemoteAsk) {
        val p = phones[key] ?: return; val word = p.takes ?: return
        keepHere(); val x = RemoteHanding(newSecretWord().take(16), key, nameOf(p).ifEmpty { tr("a phone") }, ask.media.title); handing = x
        val pl = player?.its
        p.line.say(p.id, buildJsonObject { put("t", "take"); put("ps", word); put("id", x.id); put("from", screenName()); put("at", pl?.liveMs ?: ask.play.startMs); put("dur", pl?.durationMs ?: 0); put("going", pl?.going == true); if (ask.play.preview) put("look", true)
            if (hushed) put("hush", true) else { put("media", ask.media.json()); store.linkToHand(ask.play, p.line === ours)?.json()?.let { put("link", it) }; ask.play.art?.takeIf { it.startsWith("http") }?.let { put("art", it) } } })
        handOff = scope.launch { delay(TAKE_MS); if (handing === x && !x.taken) { keepHere(); store.notice = tr("No answer from {1}. It plays on here", x.name) } else { delay(120_000); if (handing === x) keepHere() } }
    }
    /** It stays here after all: the phone's question goes. */
    fun keepHere() { val x = handing ?: return; handing = null; handOff?.cancel(); phones[x.to]?.let { p -> p.line.say(p.id, buildJsonObject { put("t", "untake"); put("id", x.id) }) } }
    private fun took(key: String, o: JsonObject) {
        val x = handing?.takeIf { it.to == key && it.id == o.word("id") } ?: return
        if (o.word("how") == "yes") { x.taken = true; return }
        handing = null; handOff?.cancel()
        when (o.word("how")) {
            "started" -> { if (player?.shown?.title?.name == x.title) stage?.stop(); store.notice = tr("Playing on {1}", x.name) }
            "missing" -> store.notice = tr("{1} has no source with it. It plays on here", x.name)
            "failed" -> store.notice = tr("It wouldn't play on {1}. It plays on here", x.name)
            else -> store.notice = tr("Not now, says {1}. It plays on here", x.name)
        }
    }
    /**
     * The relay takes two for the same home by their addresses, and is wrong where one comes by IPv4 and the other by IPv6 (as at the owner's).
     * So a phone it doesn't know as near is told where this screen's door is, and one that comes to it with the line's key is on this network.
     */
    private fun openDoor() { if (door != null || doorAsked) return; doorAsked = true
        scope.launch { val d = withContext(Dispatchers.Default) { platform.openDoor(::knocked) }; doorAsked = false
            if (d == null || !showing || !kept.on) { d?.close(); return@launch }; door = d; for (x in phones.values) if (x.hello) tell(x) } }
    private fun shutDoor() { door?.close(); door = null }
    private suspend fun knocked(said: String): String? = withContext(scope.coroutineContext.minusKey(Job)) {
        val o = runCatching { Json.parseToJsonElement(said) as? JsonObject }.getOrNull(); val p = o?.word("who")?.let { phones[it] }?.takeIf { it.hello }; val key = p?.line?.key(p.id)
        val word = if (key == null) null else unsealWith(key, o.word("p").orEmpty())?.split('|')?.takeIf { it.size == 4 && it[0] == "near" && it[1] == session && it[2] == p.id }?.get(3)
        if (word == null) null else { p!!.came = true; p.near = true; scope.launch { tell(p) }; sealWith(key!!, "here|$session|$word") }
    }
    private fun did(p: On, o: JsonObject) {
        val pl = player
        // A private title's words come only from the same home, as it was let in only there.
        if (hushed && !p.near && o.word("t") !in setOf("stop", "bye", "forget")) return
        when (o.word("t")) {
            "bye" -> phones.remove(p.line.room + "/" + p.id)
            "forget" -> list.firstOrNull { it.id == p.id.substringBefore('.') || syncIdOf(it) == p.id.substringBefore('.') }?.let(::remove)
            // "Watch here": the stream it plays with here, for the phone to go on with that one.
            "link" -> if (!hushed) p.line.say(p.id, buildJsonObject { put("t", "link"); player?.shown?.let { s -> store.linkToHand(s, p.line === ours)?.json() }?.let { put("link", it) } })
            "play" -> { val m = PartyMedia.of(o["media"]) ?: return; wish(p, RemoteWish(m, o.longOf("at") ?: 0, o.isOn("hush"), o.word("who")?.takeIf { !o.isOn("hush") && o.word("of") == store.sync.state.code?.let(::syncMark) }, HandedLink.of(o["link"], m).takeIf { !o.isOn("hush") }, o.isOn("look")), o.isOn("next")) }
            "toggle" -> pl?.turn()
            "seek" -> o.longOf("ms")?.let { pl?.moveTo(it.coerceAtLeast(0)) }
            "go" -> o.longOf("i")?.toInt()?.let { i -> if (pl != null && i in pl.shown.episodes.indices && i != pl.shown.index) pl.episode(i) }
            "stream" -> o.longOf("i")?.toInt()?.let { i -> if (pl?.offered?.links?.indices?.contains(i) == true) pl.chooseStream(i) }
            "sub" -> pl?.subtitle(o.word("id")?.ifEmpty { null })
            "audio" -> o.word("id")?.let { pl?.audio(it) }
            "sub2" -> { translated = false; pl?.subtitleTwo(o.word("id")?.ifEmpty { null }) }
            "into" -> o.word("to")?.takeIf { pl?.translates == true && tongueOf(it) != null }?.let { store.notice = null; translated = true; pl?.translateTwo(it) }
            "eps" -> { p.finding?.cancel(); p.finding = scope.launch { episodes(p, o.longOf("p")?.toInt() ?: -1) } }
            "height" -> o.longOf("h")?.toInt()?.let { h -> pl?.its?.selectHeight(h) }
            "volume" -> o.real("v")?.toFloat()?.takeIf { platform.setsVolume }?.let { v -> platform.nudgeVolume(v.coerceIn(0f, 1f) - platform.nudgeVolume(0f)) }
            "stop" -> stop()
            "unqueue" -> next = null
            "key" -> RemoteKey.entries.firstOrNull { it.name == o.word("key") }?.let { k -> when (k) {
                RemoteKey.Home -> stage?.home(); RemoteKey.Search -> stage?.search()
                RemoteKey.Back -> if (stage?.canBack == true) platform.press(k)
                else -> platform.press(k)
            } }
            "text" -> RemoteTyping.now()?.let { t -> val w = o.word("text").orEmpty().take(500); if (t.text.toString() != w) t.setTextAndPlaceCursorAtEnd(w) }
        }
    }
    /** A phone asked for a translation: what is said of it here is said there too. */
    private var translated = false
    /** Tells [p] of a page of the episodes (-1: the one playing's): at once as they are known here, again once their pictures and scores are. */
    private suspend fun episodes(p: On, want: Int) {
        val s = player?.shown ?: return; val all = s.episodes
        if (hushed || all.size < 2) return
        val pages = episodePages(all); val page = want.takeIf { it in pages.indices } ?: pages.indexOfFirst { s.index in it }.coerceAtLeast(0)
        var told: JsonObject? = null
        fun tell() { if (hushed || player?.shown !== s) return; val o = store.remoteEpisodes(s, pages, page); if (o != told) { told = o; p.line.say(p.id, o) } }
        tell()
        val d = store.known(s.title); val near = pages[page].map { all[it] }
        try { store.findLooks(s.title, d, all, near); tell(); store.findEpisodeScores(s.title, d, all); tell(); store.findFiller(s.title, d, all); tell() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    private fun say(s: RemoteStep, m: PartyMedia?) { step = s to m; stepAt = platform.now() }
    private fun wish(p: On, w: RemoteWish, later: Boolean) {
        // Private: only from the same home, and only from a phone of this person's own sync, not one let in with a code.
        if (w.hushed && (!p.near || p.line !== ours)) { say(RemoteStep.Away, null); return }
        val busy = player != null
        if (later && busy) { next = w; say(RemoteStep.Queued, w.media); /* Added meanwhile, so it starts at once when its turn comes. */ scope.launch { if (sameKit(w)) bringSource(w) }; return }
        if (busy && kept.ask && !w.hushed) {
            say(RemoteStep.Asking, w.media)
            var answered = false; var shut: (() -> Unit)? = null
            val off = scope.launch { delay(30_000); if (!answered) { answered = true; shut?.invoke(); say(RemoteStep.Declined, w.media) } }
            shut = stage?.ask(tr("Play {1} now?", w.media.label), tr("Asked from {1}. It takes the place of what is playing.", nameOf(p).ifEmpty { tr("a phone") }), { if (!answered) { answered = true; off.cancel(); open(w, p.id.substringBefore('.')) } }) { if (!answered) { answered = true; off.cancel(); say(RemoteStep.Declined, w.media) } }
        } else open(w, p.id.substringBefore('.'))
    }
    /** What waited, now: its card's Play now, or what played has ended. */
    fun playNext() { val w = next ?: return; next = null; open(w) }
    fun dropNext() { next = null }
    /** What played has ended: what waited takes its place. False where nothing does. */
    fun ended(): Boolean { if (next == null) return false; playNext(); return true }
    private val adding = kotlinx.coroutines.sync.Mutex()
    private fun lacks(m: PartyMedia) = !m.byId && m.installable && store.sources.none { it.addon == null && it.name == m.source }
    /** The extension [w] is from, added where it isn't here. Nothing for a private title, which leaves no trace here. */
    private suspend fun bringSource(w: RemoteWish, telling: () -> Unit = {}) { if (!w.hushed) bringSource(w.media, telling) }
    /** The extension [m] is from, added where it isn't here and this device may (Settings, Phone remote): a screen for a phone, a phone for what comes to it. */
    suspend fun bringSource(m: PartyMedia, telling: () -> Unit) {
        if (!kept.adds || !lacks(m)) return
        adding.withLock { if (lacks(m)) { telling(); withTimeoutOrNull(90_000) { store.installForParty(m) }; if (!lacks(m)) store.notice = if (can) tr("{1} was added for a title chosen on a phone", m.source) else tr("{1} was added to play this here", m.source) } }
    }
    /** The profile [w] is for, where it isn't the one in use here. */
    private fun other(w: RemoteWish): Profile? = w.who?.takeIf { it != store.saved.profile }?.let { id -> store.profiles.firstOrNull { it.id == id } }
    /** It finds here what it would in its own profile: that is in use, or shares its extensions with the one that is. */
    private fun sameKit(w: RemoteWish) = other(w).let { it == null || kitFile(it) == kitFile(store.profile) }
    /**
     * This screen goes to the profile [w] is for, as if it was chosen here: a locked one asks its PIN here first, what plays goes on
     * meanwhile. It stays there after. False where nobody opened it.
     */
    private suspend fun turnFor(w: RemoteWish): Boolean {
        val p = other(w) ?: return true
        if (p.locked) {
            say(RemoteStep.Locked, w.media)
            val answer = CompletableDeferred<Boolean>(); val asked = RemoteLock(p) { answer.complete(it) }; lock = asked
            val yes = try { withTimeoutOrNull(LOCK_MS) { answer.await() } == true } finally { if (lock === asked) lock = null }
            if (!yes) { say(RemoteStep.Declined, w.media); return false }
            say(RemoteStep.Finding, w.media)
        }
        // What plays is let go of first, its place kept with whose it is.
        if (player != null) { stage?.stop(); withTimeoutOrNull(3_000) { while (player != null) delay(50) }; delay(600) }
        turning = true; gone = false
        try {
            store.enterNow(p.id)
            withTimeoutOrNull(8_000) { while (stage?.profile.let { stage == null || it != null && it != p.id }) delay(50) }
        } finally { turning = false; if (gone) { showing = false; settle() } }
        if (store.saved.profile == p.id) return true
        say(RemoteStep.Declined, w.media); return false
    }
    private fun open(w: RemoteWish, by: String? = null) {
        opening?.cancel()
        opening = scope.launch {
            say(RemoteStep.Finding, w.media)
            // Made on another device just now, that profile may not have come yet.
            if (w.who != null && store.profiles.none { it.id == w.who }) withTimeoutOrNull(10_000) { runCatching { store.sync.run() } }
            // Where both find the same, only once it is found: nothing here changes for a title that isn't.
            val same = sameKit(w)
            if (!same && !turnFor(w)) return@launch
            hushed = w.hushed; from = by
            // With the stream it played there, and its source here: opened at once, nothing is looked for.
            val s = store.handedPlay(w.link, w.at.coerceAtLeast(0), null) ?: run {
                bringSource(w) { say(RemoteStep.Adding, w.media) }
                if (step?.first == RemoteStep.Adding) say(RemoteStep.Finding, w.media)
                val found = store.findForParty(w.media, if (w.hushed) store.everySource() else store.sources)?.let { Screen.Play(it.title, it.episodes, it.index, w.at.coerceAtLeast(0), it.art, it.partial) }
                store.handedWith(w.link, found, w.at.coerceAtLeast(0), null)
            }
            if (s == null) { hushed = false; say(RemoteStep.Missing, w.media); return@launch }
            if (same && !turnFor(w)) return@launch
            // The phone's profile's, never another's here: one this screen doesn't have keeps nothing.
            s.whose = if (w.hushed) Whose(store.saved.profile, REMOTE_SPACE) else w.who?.let { Whose(it, null) }
            s.preview = w.preview
            say(RemoteStep.Loading, w.media)
            stage?.play(s)
            if (!w.hushed) { started = w.media; delay(7_000); if (started === w.media) started = null }
        }
    }
    private fun stop() { opening?.cancel(); next = null; step = null; stage?.stop(); started = null }
    fun attach(p: RemotePlayer) { player = p; hushed = p.shown.whose?.space == REMOTE_SPACE }
    fun detach(p: RemotePlayer) { if (player === p) { player = null; watchLeft(); translated = false; if (p.shown.whose?.space == REMOTE_SPACE) hushed = false } }

    /** What was on its way to a phone was left here (an episode going on to the next comes back at once): nothing is on its way any more. */
    private fun watchLeft() { if (handing != null) scope.launch { delay(3_000); if (player == null) keepHere() } }
    /** While a phone is there, it is told what changes; otherwise nothing runs. */
    private fun watch() { if (loop?.isActive == true) return
        loop = scope.launch { while (phones.values.any { it.hello }) { delay(400); for (p in phones.values.toList()) if (p.hello) tell(p) } } }
    private fun tell(p: On) {
        val st = step
        if (st != null) {
            val pl = player
            if (st.first == RemoteStep.Loading && pl != null) { if (pl.its.showing) step = null else if (pl.failed != null) say(RemoteStep.Failed, st.second) }
            else if (st.first !in setOf(RemoteStep.Locked, RemoteStep.Finding, RemoteStep.Adding, RemoteStep.Loading, RemoteStep.Asking) && platform.now() - stepAt > 12_000) step = null
        }
        val pos = player?.its?.liveMs ?: 0; val going = player?.its?.going == true
        val o = state(p); val sign = o.toString(); val now = platform.now()
        val drift = kotlin.math.abs(pos - (p.toldPos + if (p.toldGoing) now - p.toldAt else 0))
        if (sign == p.told && now - p.toldAt < 10_000 && drift < 1500) return
        p.told = sign; p.toldAt = now; p.toldPos = pos; p.toldGoing = going
        p.line.say(p.id, JsonObject(o + mapOf("pos" to JsonPrimitive(pos))))
    }
    /** All of it but where the video is, which moves by itself. */
    private fun state(p: On): JsonObject = buildJsonObject {
        put("t", "state"); put("s", session); put("name", screenName()); markOf(store.sync.state.device)?.let { put("dev", it) }; put("tv", platform.isTv); if (!p.near) door?.let { put("door", it.address) }
        put("menu", true)
        if (platform.setsVolume) put("volume", kotlin.math.round(platform.nudgeVolume(0f) * 100) / 100.0)
        RemoteTyping.now()?.let { put("typing", it.text.toString().take(500)) }
        step?.let { (s, m) -> put("step", s.name); if (m != null && !hushed) put("about", m.label) }
        next?.let { put("next", if (it.hushed) "" else it.media.label) }
        val x = player ?: return@buildJsonObject; val pl = x.its
        put("play", buildJsonObject {
            put("dur", pl.durationMs); put("going", pl.going && !pl.ended); put("wait", x.loading); if (pl.live || x.shown.title.type == "Live") put("live", true)
            if (hushed) put("hush", true) else {
                val e = x.shown.episodes[x.shown.index]
                store.partyMedia(x.shown.title, e, x.shown.episodes.size == 1 && e.number == null)?.let { put("media", it.json()) }
                put("title", x.shown.title.name); if (e.number != null) put("line", e.full().take(120))
                x.shown.title.poster?.takeIf { it.startsWith("http") }?.let { put("poster", it) }; x.shown.art?.takeIf { it.startsWith("http") }?.let { put("art", it) }
                val from = (x.shown.index - 40).coerceAtLeast(0)
                put("from", from); put("i", x.shown.index); put("of", x.shown.episodes.size)
                putJsonArray("eps") { x.shown.episodes.drop(from).take(100).forEach { add(it.full().take(80)) } }
            }
            // What is private is told only in the same home.
            if (!hushed || p.near) {
                putJsonArray("subs") { pl.subtitleTracks.take(60).forEach { t -> add(track(t)) } }; putJsonArray("subs2") { x.seconds.take(60).forEach { (id, name, on) -> add(buildJsonObject { put("id", id); put("name", name.take(80)); if (on) put("on", true) }) } }
                x.second?.let { put("sub2", it.take(80)) }
                if (x.translates) put("by", translatorName(store))
                x.translating?.let { put("into", kotlin.math.round(it * 50) / 50.0) } ?: run { if (translated) store.notice?.let { put("said", it.take(200)) } }
                putJsonArray("audio") { pl.audioTracks.take(30).forEach { t -> add(track(t)) } }
                if (pl.heights.size > 1) { putJsonArray("heights") { pl.heights.forEach { add(it) } }; put("height", pl.chosenHeight) }
                x.offered?.links?.let { l -> putJsonArray("streams") { l.take(60).forEach { add(it.name.take(80) + if (it.quality > 0 && !it.name.contains("${it.quality}")) "  ·  ${it.quality}p" else "") } }; put("stream", x.chosen) }
            }
        })
    }
    private fun track(t: Track) = buildJsonObject { put("id", t.id); put("name", t.label.take(80)); if (t.on) put("on", true) }
    companion object { const val FILE = "remote-screen.json"; const val PAIR_MS = 5 * 60_000L; /** How long a screen that isn't opened is still to be told that a phone left it. */ const val LEAVE_MS = 30 * 86_400_000L; /** How long a phone has to say yes to what a screen gives it. */ const val TAKE_MS = 30_000L; const val NEXT_MS = 15_000L; /** How long a profile's PIN is waited for. */ const val LOCK_MS = 60_000L }
}

internal fun newSecretWord() = PartyClient.newSecret()
/** "Android TV · Streamlah · Sony BRAVIA" as a person would call it: the last part. */
fun deviceWord(device: String) = device.split(" · ").filter { it.isNotBlank() && !it.equals("Streamlah", true) && !it.equals("StreamLah", true) }.let { p -> p.lastOrNull() ?: device }

/** The field being typed in on this screen, for a phone to type in: the one that has the focus, or Search's on a TV, whose own keys fill it ([TvSearchKeys]). */
object RemoteTyping {
    var tv by mutableStateOf<TextFieldState?>(null)
    var field by mutableStateOf<Typed?>(null)
    /** A password is never told to a phone. */
    fun now(): TextFieldState? = field?.takeIf { !it.secret }?.text ?: tv.takeIf { field == null }
}

/** What a phone would play on a screen, kept to go on with it here ("Watch here"). */
class RemoteAsk(val play: Screen.Play, val media: PartyMedia, val hushed: Boolean)

/** A screen as a phone knows it now. [key]: "line/who". */
class RemoteLive(val key: String, val near: Boolean, val state: JsonObject, val at: Long, /** What the person calls it, else null. */ private val called: () -> String? = { null }) {
    /** The name it says. */ val said get() = state.word("name").orEmpty(); val name get() = called() ?: said; val tv get() = state.isOn("tv")
    val play get() = state["play"] as? JsonObject
    val step get() = RemoteStep.entries.firstOrNull { it.name == state.word("step") }
    val hush get() = play?.isOn("hush") == true
    val title get() = play?.word("title"); val line get() = play?.word("line")
    val going get() = play?.isOn("going") == true; val waits get() = play?.isOn("wait") == true
    val dur get() = play?.longOf("dur") ?: 0
    fun position(now: Long): Long = ((state.longOf("pos") ?: 0) + if (going && !waits) now - at else 0).let { if (dur > 0) it.coerceIn(0, dur) else it.coerceAtLeast(0) }
    fun words(k: String) = (play?.get(k) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    fun tracks(k: String) = (play?.get(k) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { Triple(it.word("id").orEmpty(), it.word("name").orEmpty(), it.isOn("on")) }
    val typing get() = state.word("typing"); val volume get() = state.real("volume")?.toFloat(); val next get() = state.word("next")
    /** It knows the Menu key: not one of 1.5.1. */ val menu get() = state.isOn("menu")
}
/** A line on the phone's list of screens: one here now ([live]), or one added that isn't. */
class RemoteRow(val key: String?, val name: String, val tv: Boolean, val live: RemoteLive?, val added: RemoteScreen?)

/** What a screen gives this phone to go on with ([RemoteControl.taking]): said by the screen, or what this phone is the remote of ("Watch here", [own]). */
class RemoteTaking(val key: String, val id: String, val from: String, val media: PartyMedia?, val art: String?, val at: Long, val dur: Long, val going: Boolean, val hush: Boolean, val heard: Long, val own: Boolean = false, /** The stream it plays with there. */ val link: HandedLink? = null, /** Only looked at there. */ val preview: Boolean = false) {
    /** Null while it is asked about; then how it goes. */
    var step by mutableStateOf<RemoteStep?>(null)
    fun position(now: Long) = (at + if (going) now - heard else 0).let { if (dur > 0) it.coerceIn(0, dur) else it.coerceAtLeast(0) }
}
/** What plays on this device on its way to a screen: it plays on here until it has started there. */
class RemoteMoving(val key: String, val name: String) { /** It has said that it is at it: what it says after is of this title, not of what played before. */ internal var heard = false }

/** The phone's side: the screens it may control, and the one it does. A TV or computer has it too, to send what plays on it to another screen. */
class RemoteControl(private val store: Store, private val server: String = REMOTE_SERVER) {
    private val platform get() = store.platform; private val scope get() = store.scope
    private val lines = HashMap<String, RemoteLine>()
    val live = mutableStateMapOf<String, RemoteLive>()
    /** The screen being controlled. */
    var on by mutableStateOf<String?>(null); private set
    val now get() = on?.let { live[it] }
    /** What this phone last put on it, to go on with here; whether that was private. */
    var sent by mutableStateOf<RemoteAsk?>(null); private set
    /** The episodes of what plays there, the page asked for ([askEpisodes]). */
    var episodes by mutableStateOf<RemotePages?>(null); private set
    internal fun heardEpisodes(p: RemotePages) { episodes = p }
    fun askEpisodes(page: Int) = say("eps") { put("p", page) }
    private val session = HashMap<String, String>(); private var n = 0L
    private var looks = 0; private var rest: Job? = null; private var keptAt = 0L
    private val device by lazy { newSecretWord().take(8) }
    /** This sitting: what a screen gives this phone names it, so one the relay kept and says again later is nothing. */
    private val sitting by lazy { newSecretWord().take(16) }
    /** Open and in sight, this phone says so to its screens, so they can give it what plays there; it hears nothing else until it looks. */
    private var listening = false
    private val active get() = looks > 0 || on != null
    fun listen(yes: Boolean) { if (listening == yes) return; listening = yes; if (yes) settle() else if (!active) shutAll() }
    private fun shutAll() { lines.values.forEach { it.close() }; lines.clear(); byes.values.forEach { it.close() }; byes.clear(); live.clear() }
    private fun me(t: String) = buildJsonObject { put("t", t); put("name", store.sync.nameOf(store.sync.state.device, deviceWord(platform.deviceName))); myMark()?.let { put("dev", it) }; if (platform.mobile && store.remoteHost.kept.on) put("ps", sitting) }
    private fun myMark() = store.sync.state.code?.takeIf { store.sync.state.device.isNotEmpty() }?.let { deviceMark(it, store.sync.state.device) }
    /** What the person calls the screen [key]: its name in sync, or the one given it here. */
    private fun called(key: String) = if (mine(key)) store.prefs.deviceNames[key.substringAfter('/')] else store.saved.remotes[key.substringBefore('/')]?.called?.ifEmpty { null }
    private fun live(key: String, near: Boolean, state: JsonObject, at: Long) = RemoteLive(key, near, state, at) { called(key) }
    private fun greet(l: RemoteLine, id: String) = l.say(id, me(if (active) "hello" else "here"))
    /** This device itself, a screen on the same line. */
    private fun itself(room: String, id: String) = store.remoteHost.can && id == store.sync.state.device && store.sync.state.code?.let(::syncRoom) == room

    val rows: List<RemoteRow> get() {
        val mine = screens().sortedBy { it.at }
        val synced = live.values.filter { l -> mine.none { it.room == l.key.substringBefore('/') } }.sortedBy { it.name }
        // One on this sync that was added with a code too is one screen, spoken to over the sync's line.
        val code = store.sync.state.code; val marks = if (code == null) emptyMap() else synced.associateBy { deviceMark(code, it.key.substringAfter('/')) }; val twice = HashSet<String>()
        val added = mine.map { s -> val own = live.values.firstOrNull { it.key.substringBefore('/') == s.room }; val l = own?.state?.word("dev")?.let { marks[it] }?.also { twice += it.key } ?: own
            RemoteRow(l?.key, l?.name?.ifEmpty { null } ?: s.called.ifEmpty { s.name }, s.tv, l, s) }
        return synced.filter { it.key !in twice }.map { RemoteRow(it.key, it.name, it.tv, it, null) } + added
    }
    /** Those added with a code; not this screen itself, added on a phone of the same sync. */
    private fun screens() = store.saved.remotes.values.filter { it.key.isNotEmpty() && (!store.remoteHost.can || it.room != store.remoteHost.kept.room) }
    /** There is a screen to send to, or may be one: on this sync, or added. */
    val sends get() = store.sync.on || screens().isNotEmpty()
    /** A page that shows the screens is open: their lines are too, and a while after. */
    fun look() { val before = active; looks++; rest?.cancel(); settle(); if (!before) for (l in lines.values) for (id in l.peers.keys.toList()) if (!itself(l.room, id)) hello(l, id) }
    fun unlook() { looks--; rest() }
    private fun rest() { rest?.cancel(); if (looks <= 0 && on == null) rest = scope.launch { delay(20_000)
        // Still open and in sight: said so, no longer told what plays there.
        if (listening) { live.clear(); for (l in lines.values) for (id in l.peers.keys.toList()) if (!itself(l.room, id)) l.say(id, me("here")) } else shutAll() } }
    fun settle() {
        val code = store.sync.state.code
        val want = screens().associate { s -> s.room to (s.me + "." + device to remoteKeyOf(s.key)) } + (code?.let { mapOf(syncRoom(it) to (store.sync.state.device.ifEmpty { device } + "." + device to syncRemoteKey(it))) } ?: emptyMap())
        // Gone, or added again with another key.
        for (r in lines.keys.filter { want[it]?.first != lines[it]?.me }) { lines.remove(r)?.close(); live.keys.filter { it.startsWith("$r/") }.forEach { gone(it) } }
        if (!active && !listening) return
        farewells()
        for ((room, w) in want) if (room !in lines) { val key = w.second ?: continue
            lateinit var l: RemoteLine
            l = RemoteLine(platform, scope, room, false, w.first, { key }, server, { id, here, _ -> if (itself(room, id)) Unit else if (here) greet(l, id) else gone("$room/$id") }) { from, o, near -> if (!itself(room, from)) heard("$room/$from", o, near) }
            lines[room] = l; l.open() }
    }
    private val byes = HashMap<String, RemoteLine>()
    /** The screens taken off the list here are told, each over a line of its own, till they have heard: one that isn't open now, once it is. */
    private fun farewells() { for (s in store.remoteHost.kept.leaving) if (s.me !in byes) { val key = remoteKeyOf(s.key) ?: continue
        lateinit var l: RemoteLine
        l = RemoteLine(platform, scope, s.room, false, s.me + "." + device, { key }, server, { id, here, _ -> if (here) l.say(id, buildJsonObject { put("t", "forget") }) }) { _, o, _ -> if (o.word("t") == "out") { store.remoteHost.left(s); byes.remove(s.me); l.close() } }
        byes[s.me] = l; l.open() } }
    private val back = HashSet<String>()
    /** Screens this phone said bye to on a line still open: they know it again only by a new hello. */
    private val left = HashSet<String>()
    /** Screens whose own door this phone came to: on this network, whatever the relay says; and the doors tried. */
    private val nearby = HashSet<String>(); private val knocked = HashMap<String, String>()
    private fun gone(key: String) { live.remove(key); back += key; left -= key; nearby -= key; knocked -= key }
    private fun hello(key: String) { left -= key; lines[key.substringBefore('/')]?.let { hello(it, key.substringAfter('/')) } }
    private fun knock(key: String, address: String) {
        val s = session[key] ?: return; if (knocked[key] == "$s $address" || !Regex("[0-9.]{7,15}:[0-9]{1,5}").matches(address)) return
        knocked[key] = "$s $address"; val l = lines[key.substringBefore('/')] ?: return; val k = l.key(key.substringAfter('/')) ?: return; val word = newSecretWord()
        scope.launch {
            val a = withTimeoutOrNull(4_000) { try { platform.send("http://$address/", mapOf("Content-Type" to "text/plain"), buildJsonObject { put("who", l.room + "/" + l.me); put("p", sealWith(k, "near|$s|${l.me}|$word")) }.toString()) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
            if (a?.code != 200 || unsealWith(k, a.text.trim()) != "here|$s|$word" || session[key] != s) return@launch
            nearby += key; live[key]?.let { live[key] = live(key, true, it.state, it.at) }
        }
    }
    private fun hello(l: RemoteLine, id: String) = l.say(id, me("hello"))
    private fun heard(key: String, o: JsonObject, near: Boolean) {
        when (o.word("t")) {
            "out" -> { gone(key); if (on == key) leave() }
            "eps" -> if (key == on) heardEpisodes(remotePagesOf(o))
            "link" -> if (key == on) { linkAsked?.complete(o["link"]); linkAsked = null }
            "take" -> if (platform.mobile && o.word("ps") == sitting && store.remoteHost.kept.on && taking.let { it == null || it.step == null || it.step == RemoteStep.Missing }) {
                val m = PartyMedia.of(o["media"]); val hush = o.isOn("hush"); if (m == null && !hush) return
                taking = RemoteTaking(key, o.word("id") ?: return, o.word("from").orEmpty().take(60), m, o.word("art")?.takeIf { it.startsWith("http") }, o.longOf("at") ?: 0, o.longOf("dur") ?: 0, o.isOn("going"), hush, platform.now(), link = HandedLink.of(o["link"], m).takeIf { !hush }, preview = o.isOn("look"))
            }
            "untake" -> taking?.takeIf { it.key == key && it.id == o.word("id") }?.let { takingJob?.cancel(); taking = null }
            "state" -> { session[key] = o.word("s") ?: return; live[key] = live(key, near || key in nearby, o, platform.now()); if (key == on) keepPlace(); if (o.word("step").let { it != null && it != RemoteStep.Queued.name }) moving?.takeIf { it.key == key }?.heard = true
                if (!near && key !in nearby) o.word("door")?.let { knock(key, it) }
                // It says how it goes with it once it has heard; a first word after coming back that doesn't: it hasn't.
                unheard?.takeIf { it.key == key }?.let { u -> if (o.word("step") != null || platform.now() - u.at > 20_000) unheard = null else if (back.remove(key)) { val w = u.words; say("play", key) { w.forEach { (k, v) -> put(k, v) } } } }; back.remove(key) }
        }
    }
    /** Says [t] to the screen controlled, or to [to]. */
    fun say(t: String, to: String? = on, with: JsonObjectBuilder.() -> Unit = {}) {
        val key = to ?: return; val s = session[key] ?: return; val l = lines[key.substringBefore('/')] ?: return
        n = maxOf(n + 1, platform.now())
        l.say(key.substringAfter('/'), buildJsonObject { put("t", t); put("s", s); put("n", n); with() })
    }
    fun press(k: RemoteKey) { onPress?.invoke(k); say("key") { put("key", k.name) } }
    /** A test's ear. */
    internal var onPress: ((RemoteKey) -> Unit)? = null
    /** The volume just asked of the screen, till it says its own: keys pressed fast go on from here, not from what it last said. */
    var loud by mutableStateOf<Float?>(null); private set
    private var loudOff: Job? = null; private var before = 0f
    fun volume(v: Float) { if (now?.volume == null) return
        val to = v.coerceIn(0f, 1f); loud = to; say("volume") { put("v", to) }
        loudOff?.cancel(); loudOff = scope.launch { delay(1_500); loud = null } }
    fun louder(by: Float) { volume((loud ?: now?.volume ?: return) + by) }
    /** Silent, or as loud as it was. */
    fun mute() { val v = loud ?: now?.volume ?: return; if (v > 0f) { before = v; volume(0f) } else volume(before.takeIf { it > 0f } ?: .3f) }
    /** What was asked for and not answered yet: said again once the screen is back, where its line dropped just then. */
    private class Unheard(val key: String, val at: Long, val words: JsonObject)
    private var unheard: Unheard? = null
    /** [ask] played on [key]'s screen: now, or once what plays there ends. */
    fun play(ask: RemoteAsk, key: String, later: Boolean = false) {
        take(key); if (!later) sent = ask
        // Until it answers, what it is about to do is said here.
        live[key]?.let { l -> live[key] = live(key, l.near, JsonObject(l.state + mapOf("step" to JsonPrimitive((if (later) RemoteStep.Queued else RemoteStep.Finding).name))), l.at) }
        val words = buildJsonObject { put("media", ask.media.json()); put("at", ask.play.startMs); if (ask.play.preview) put("look", true); if (!ask.hushed) store.linkToHand(ask.play, mine(key))?.json()?.let { put("link", it) }; if (ask.hushed) put("hush", true) else store.sync.state.code?.let { put("who", store.saved.profile); put("of", syncMark(it)) }; if (later) put("next", true) }
        val u = Unheard(key, platform.now(), words); unheard = u
        say("play", key) { words.forEach { (k, v) -> put(k, v) } }
        // No word of it: it may not know this phone any more (its app opened anew, a line dropped unseen). Greeted again, what it says next brings the title again; at last the line is opened anew.
        scope.launch {
            repeat(4) { delay(ANSWER_MS); if (unheard !== u) return@launch; back += key; hello(key) }
            delay(ANSWER_MS); if (unheard !== u) return@launch
            unheard = null; val room = key.substringBefore('/'); lines.remove(room)?.close(); live.keys.filter { it.startsWith("$room/") }.forEach { gone(it) }; settle()
        }
    }
    fun take(key: String) { if (on != key) { sent = null; episodes = null; loudOff?.cancel(); loud = null; before = 0f; on = key }; rest?.cancel(); settle(); if (key in left) hello(key) }
    /** Leaves it playing there, this phone no longer its remote. */
    fun leave() { unheard = null; on?.let { left += it }; say("bye"); val was = on; on = null; sent = null; episodes = null; if (listening && !active) was?.let { k -> lines[k.substringBefore('/')]?.let { l -> l.say(k.substringAfter('/'), me("here")) } }; rest() }
    fun stop() { unheard = null; say("stop") }
    /** The private space it came from is locked: what it put on a screen stops too. */
    fun spaceLocked() { if (sent?.hushed == true) { stop(); leave() } }
    /** What is private is kept in no list of the screen's: where it is goes in this phone's own space, now and then. */
    private fun keepPlace() {
        val a = sent?.takeIf { it.hushed } ?: return; val l = now ?: return; val t = platform.now()
        if (!l.hush || l.dur <= 0 || t - keptAt < 10_000) return
        keptAt = t; store.watchedIn(a.play, a.play.episodes[a.play.index], l.position(t), l.dur)
    }
    /** How long a screen has to say what it plays with: one of an older version says nothing. */
    private val linkMs = 2_000L
    private var linkAsked: CompletableDeferred<JsonElement?>? = null
    /** The stream the screen controlled plays with, asked of it; null where it says none, or is of an older version, which says nothing. */
    private suspend fun askLink(media: PartyMedia?): HandedLink? {
        val x = CompletableDeferred<JsonElement?>(); linkAsked = x; say("link")
        return HandedLink.of(withTimeoutOrNull(linkMs) { x.await() }, media)
    }
    /** What plays there, to go on with here; null where this device has no source for it, even after its extension was looked for ([RemoteHost.bringSource]). */
    private suspend fun bring(t: RemoteTaking): Screen.Play? {
        val l = live[t.key]?.takeIf { t.own || t.hush }; val a = sent?.takeIf { on == t.key }
        val s = a?.play?.takeIf { if (l?.hush == true || t.hush) a.hushed else t.media != null && normalTitle(it.title.name) == normalTitle(t.media.title) && t.own }
        val link = t.link ?: if (t.own && !t.hush) askLink(t.media) else null
        if (s != null) { val i = if (t.hush || l == null) s.index else l.play?.longOf("i")?.toInt()?.let { l.words("eps").getOrNull(it - (l.play?.longOf("from")?.toInt() ?: 0)) }?.let { name -> s.episodes.indexOfFirst { it.full().take(80) == name } }?.takeIf { it >= 0 } ?: s.index
            val same = link?.takeIf { it.title.source == s.title.source && it.data == s.episodes[i].data }
            return Screen.Play(s.title, s.episodes, i, t.position(platform.now()), s.art, s.partial).let { store.handedWith(same, it, it.startMs, it.art) }?.also { it.preview = s.preview } }
        val media = t.media ?: return null
        store.handedPlay(link, t.position(platform.now()), t.art)?.let { return it }
        store.remoteHost.bringSource(media) { t.step = RemoteStep.Adding }; t.step = RemoteStep.Finding
        val found = store.findForParty(media)?.let { Screen.Play(it.title, it.episodes, it.index, t.position(platform.now()), it.art, it.partial) }
        return store.handedWith(link, found, t.position(platform.now()), t.art)
    }

    // What plays on a screen, gone on with on this phone
    /** What a screen gives, asked about here; or what this phone is the remote of, on its way here. */
    var taking by mutableStateOf<RemoteTaking?>(null); private set
    internal fun give(t: RemoteTaking) { taking = t }
    private var takingJob: Job? = null
    private fun took(t: RemoteTaking, how: String) { if (!t.own) lines[t.key.substringBefore('/')]?.say(t.key.substringAfter('/'), buildJsonObject { put("t", "took"); put("id", t.id); put("how", how) }) }
    /** "Watch here": as if the screen had given it, and someone here said yes. */
    fun watchHere(open: (Screen.Play) -> Unit) { val l = now ?: return; val k = on ?: return; if (l.play == null) return
        taking = RemoteTaking(k, "", l.name, (l.play?.get("media"))?.let { PartyMedia.of(it) }, l.play?.word("art"), l.position(platform.now()), l.dur, l.going && !l.waits, l.hush, platform.now(), own = true); takeHere(open) }
    /** Yes: looked for here, its extension added where it lacks, and opened ([open]); the screen stops only once it plays here. */
    fun takeHere(open: (Screen.Play) -> Unit) {
        val t = taking ?: return; if (t.step != null) return
        t.step = RemoteStep.Finding; took(t, "yes"); val mine = store.remoteHost
        takingJob = scope.launch {
            val s = try { bring(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (s == null) { t.step = RemoteStep.Missing; took(t, "missing"); return@launch }
            if (t.preview) s.preview = true
            t.step = RemoteStep.Loading; open(s)
            var up = false; var away = 0
            val how = withTimeoutOrNull(110_000) {
                while (true) { delay(200); val p = mine.player?.takeIf { it.shown === s }
                    if (p != null) { up = true; away = 0; if (p.its.showing) return@withTimeoutOrNull "started"; if (p.failed != null) return@withTimeoutOrNull "failed" } else if (up && ++away > 10) return@withTimeoutOrNull "no" }
                @Suppress("UNREACHABLE_CODE") ""
            } ?: "failed"
            took(t, how); taking = null
            if (how == "started") { if (t.own && on == t.key) stop(); if (on == t.key) leave() }
        }
    }
    /** Not now, or no more: it stays on the screen. */
    fun leaveThere() { val t = taking ?: return; takingJob?.cancel(); if (t.step != RemoteStep.Missing) took(t, "no"); taking = null }

    // What plays on this device, gone on with on a screen
    var moving by mutableStateOf<RemoteMoving?>(null); private set
    private var movingJob: Job? = null
    /** [ask] sent to [key]'s screen as it plays here: here it goes on until it plays there ([done]), and stays where it won't. */
    fun move(ask: RemoteAsk, key: String, done: () -> Unit) {
        val x = RemoteMoving(key, live[key]?.name.orEmpty()); movingJob?.cancel(); play(ask, key); moving = x; val first = live[key]
        movingJob = scope.launch {
            var ok = false; val from = platform.now(); var why: String? = null
            withTimeoutOrNull(120_000) { while (!ok && why == null) { delay(200); if (on != key) break; val l = live[key] ?: continue; if (l === first) continue
                when (l.step) {
                    RemoteStep.Locked, RemoteStep.Finding, RemoteStep.Adding, RemoteStep.Loading, RemoteStep.Asking, RemoteStep.Queued -> Unit
                    RemoteStep.Missing -> why = tr("{1} has no source with it. It plays on here", x.name)
                    RemoteStep.Failed -> why = tr("It wouldn't play on {1}. It plays on here", x.name)
                    RemoteStep.Declined, RemoteStep.Away -> why = tr("Not now, says {1}. It plays on here", x.name)
                    // Or so quick that it never said: the same title there, a moment after.
                    null -> if ((x.heard || platform.now() - from > 1_500 && l.title == ask.media.title) && l.play != null && !l.waits) ok = true
                } } }
            if (moving !== x) return@launch
            moving = null
            if (ok) done() else { if (on == key) leave(); store.notice = why ?: tr("No answer from {1}. It plays on here", x.name) }
        }
    }
    /** The person left it, or chose to keep it here. */
    fun moveNot() { val x = moving ?: return; moving = null; movingJob?.cancel(); if (on == x.key) { say("stop"); leave() } }

    /** On this person's own sync, not added with a code: what is private plays on no other. */
    fun mine(key: String) = store.sync.state.code?.let { key.startsWith(syncRoom(it) + "/") } == true

    /** A screen added with its code, taken off the list. */
    fun removed(s: RemoteScreen) { if (on?.substringBefore('/') == s.room) leave(); store.remoteHost.leaves(s); store.removeRemote(s); settle() }
    /** Any screen of the list: it takes this phone off its own list too, and one of this sync lets it in again only with a code (or its own button). */
    fun remove(x: RemoteRow) { x.key?.takeIf(::mine)?.let { say("forget", it); if (on == it) leave(); gone(it) }; x.added?.let(::removed) }

    // Adding a screen
    /** Asks the screen that shows [digits] to be let in ([secret] with them where its code was scanned): null once it is, else what went wrong. */
    suspend fun add(digits: String, secret: String? = null): String? {
        val me = Identity(randomBytes(32)); val key = pairKey(digits); val answer = CompletableDeferred<RemoteScreen?>(); val seen = CompletableDeferred<Unit>()
        lateinit var l: RemoteLine
        l = RemoteLine(platform, scope, pairRoom(digits), false, "p$device", { key }, server, { id, here, _ ->
            if (here) { seen.complete(Unit); l.say(id, buildJsonObject { put("t", "ask"); put("name", store.sync.nameOf(store.sync.state.device, deviceWord(platform.deviceName))); put("key", me.key); myMark()?.let { put("dev", it) }; secret?.let { put("k", it) } }) }
        }) { _, o, _ -> when (o.word("t")) {
            "added" -> o.word("screen")?.let { openSealed(me, it) }?.let { runCatching { whole.decodeFromString(RemoteScreen.serializer(), it) }.getOrNull() }?.takeIf { remoteKeyOf(it.key) != null }?.let { answer.complete(it) }
            "no" -> answer.complete(null)
        } }
        l.open()
        try {
            withTimeoutOrNull(9_000) { seen.await() } ?: return tr("No screen shows that code. Check it, or show another")
            val s = withTimeoutOrNull(60_000) { answer.await() } ?: return tr("It wasn't let in on that screen")
            // Added again: called as before, and the screen drops what it had of this phone.
            val old = store.saved.remotes[s.room]; if (old != null && old.me != s.me && old.key.isNotEmpty()) store.remoteHost.leaves(old)
            store.keepRemote(s.copy(called = old?.called.orEmpty())); settle(); return null
        } finally { l.close() }
    }
}

// Sync: a screen added with its code is the person's, on every phone of theirs.
fun remoteKey(room: String) = "SLR|" + md5(room)
fun remoteEntries(all: Map<String, RemoteScreen>) = all.values.associate { remoteKey(it.room) to plain("screen" to whole.encodeToJsonElement(RemoteScreen.serializer(), it)) }
/** [here]'s with those of [came]: the newer of each, one taken away elsewhere ("") goes. */
fun remotesWith(here: Map<String, RemoteScreen>, came: Map<String, String>): Map<String, RemoteScreen> {
    val out = LinkedHashMap(here); val gone = here.keys.associateBy(::remoteKey)
    for ((k, v) in came) { if (!k.startsWith("SLR|")) continue
        if (v.isEmpty()) { gone[k]?.let(out::remove); continue }
        val s = runCatching { whole.decodeFromJsonElement(RemoteScreen.serializer(), Json.parseToJsonElement(v).jsonObject["screen"]!!) }.getOrNull()?.takeIf { it.room.length == 32 && remoteKeyOf(it.key) != null } ?: continue
        if (s.at >= (out[s.room]?.at ?: -1)) out[s.room] = s }
    return out
}

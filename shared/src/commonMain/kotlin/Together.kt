package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.*
import kotlin.math.abs

/*
 * Listening together: a room (party/music.js) with one queue everyone adds to, each hearing it from their own sources. The music player is
 * the same as ever, but what is pressed in it goes to the room ([PlaysTogether]), and what the room says is what it plays ([Together]).
 */

/** Whom the music player asks while friends listen together: what is pressed is the room's to do. */
interface PlaysTogether {
    /** Where the room is in the song that plays, in ms; less than 0 before it begins. */
    fun place(): Long
    /** A song pressed, or a whole list played. */
    fun chosen(list: List<Song>, start: Int)
    fun add(list: List<Song>, next: Boolean)
    fun goTo(i: Int); fun next(); fun previous(); fun toggle(); fun pause(); fun resume(); fun seek(ms: Long)
    fun remove(i: Int); fun move(from: Int, to: Int); fun arrange(coming: List<Song>); fun clear()
    /** The song ended here; none of the sources here has it. */
    fun over(); fun lacks()
    /** It plays after all. */
    fun sounds()
    fun stopped()
}

/** A song in the room's queue: [id] in the room, who put it in ([by], a member's id, and [name], as they may have gone since). */
@Immutable data class RoomSong(val id: String, val by: String, val name: String, val song: Song, val from: SongFrom? = null)
@Immutable data class RoomMember(val id: String, val name: String, val avatar: Int = 0, val look: PartyLook = PartyLook(), val away: Boolean = false, /** Hears it, and isn't there only to add songs. */ val sounds: Boolean = true, /** Has no source with the song that plays. */ val lacks: Boolean = false)
@Immutable data class MusicRoom(val you: String, val host: String?, val everyone: Boolean, val now: String?, val playing: Boolean, val pos: Double, val at: Long, val members: List<RoomMember>, val queue: List<RoomSong>) {
    val isHost get() = you == host
    val mayControl get() = isHost || everyone
    fun member(id: String) = members.firstOrNull { it.id == id }
    val index get() = queue.indexOfFirst { it.id == now }
    /** In ms, by the server's clock; less than 0 before it begins. */
    fun placeAt(serverNow: Long): Long = (pos * 1000).toLong() + if (playing) serverNow - at else 0
    companion object {
        /** [was]: the queue as last told, as it is only told again when it changed. */
        fun of(o: JsonObject, was: List<RoomSong>): MusicRoom? = runCatching {
            fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
            fun JsonObject.yes(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
            MusicRoom(o.s("you")!!, o.s("host"), o.yes("everyone"), o.s("now"), o.yes("playing"), (o["pos"] as JsonPrimitive).double, (o["at"] as JsonPrimitive).long,
                (o["members"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { m -> RoomMember(m.s("id") ?: return@mapNotNull null, m.s("name").orEmpty(), m.s("avatar")?.toIntOrNull() ?: 0, PartyLook.of(m["look"]), m.yes("away"), m.yes("sounds"), m.yes("lacks")) },
                // One this app can't read stays in its place, so that the others' places are right.
                (o["queue"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { x -> val id = x.s("id") ?: return@mapNotNull null; val (s, f) = songHeard(x["song"]) ?: (Song("unread$id", tr("A song this version can't play"), FriendSongs.ID) to null)
                    RoomSong(id, x.s("by").orEmpty(), x.s("name").orEmpty(), s, f) } ?: was)
        }.getOrNull()
    }
}

class Together(private val store: Store, private val player: () -> MusicPlayer, private val server: String = PARTY_SERVER) : PlaysTogether {
    private val scope get() = store.scope; private val platform get() = store.platform
    private var client by mutableStateOf<PartyClient?>(null)
    var room by mutableStateOf<MusicRoom?>(null); private set
    /** Why the last room ended, or couldn't be entered. */
    var problem by mutableStateOf<String?>(null); private set
    /** The music sounds on this device; else it is here to add songs, and shows what plays. */
    var sounds by mutableStateOf(true); private set
    /** Paused on this device alone: a guest's pause, a call, a video. */
    var held by mutableStateOf(false); private set
    val reacted = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    val active get() = client != null
    val code get() = client?.code
    val line get() = client?.line
    /** The song that plays, as the room has it. */
    val playing: RoomSong? get() = room?.let { r -> r.queue.firstOrNull { it.id == r.now } }

    /** The room's song this player was last told of, and those it is done with (ended, or no source here). */
    private var told: String? = null; private var ended: String? = null; private var lacking: String? = null
    /** The person's own queue, put by while they are in a room. */
    private class Mine(val songs: List<Song>, val at: Int, val ms: Long)
    private var mine: Mine? = null
    /** The person's own songs as others are told them, by the key they have there: here they play from where they are. */
    private val own = HashMap<String, Song>()
    /** A room begun with what played here: it plays on, and the room is told where it is. */
    private var goesOn = false
    private var ticking: Job? = null; private var hearing: Job? = null

    // In and out

    private fun barred() = if (store.space != null) tr("Not in the private space: lock it first") else null
    /** A new room, with what plays here and what was to follow it as its queue; what went wrong in words, or null. */
    suspend fun start(): String? {
        barred()?.let { return it }
        val (code, key) = PartyClient.create(platform, server, music = true) ?: return PartyProblem.Offline.words
        val q = player().queue; val now = q.now
        val first = if (now == null || now.live || now.source == Books.SOURCE) emptyList() else q.songs.drop(q.at).filter { !it.live && it.source != Books.SOURCE && (it.key == now.key || it.key !in q.likes) }.take(50)
        enter(code, key, null, sounds = true)
        goesOn = first.isNotEmpty() && player().playing
        if (first.isNotEmpty()) whenIn { send(first, next = false) }
        return null
    }
    /** Into the room [raw]. [sounds]: to hear it here, or only to add songs to it. */
    suspend fun join(raw: String, sounds: Boolean = true): String? {
        barred()?.let { return it }
        val c = partyCode(raw) ?: return PartyProblem.Unknown.words
        if (c == code) return null
        return when (PartyClient.kind(platform, c, server)) { "music" -> { enter(c, null, store.party.secretFor(c), sounds); null }; "" -> PartyProblem.Unknown.words; null -> PartyProblem.Offline.words; else -> tr("That is a watch party's code") }
    }
    private fun enter(code: String, hostKey: String?, secret: String?, sounds: Boolean) {
        leave()
        problem = null; held = false; told = null; ended = null; lacking = null; own.clear(); goesOn = false; this.sounds = sounds; waiting.clear()
        val look = store.saved.looks[store.profile.id].let { PartyLook(it?.shownFrame, it?.shownPicture) }
        val c = PartyClient(platform, scope, code, store.profile.name, store.profile.avatar, hostKey, secret, server, look, listens = PartyClient.Listens({ this.sounds }, ::heard) { if (it == "long") store.notice = tr("The queue is full") })
        client = c
        c.onLine = { if (client === c && c.line == PartyLine.Ended) { problem = wordsOf(c.problem); leave(); problem?.let { store.notice = it } } }
        hearing = scope.launch { c.reacted.collect { reacted.tryEmit(it) } }
        val p = player(); mine = Mine(p.queue.songs.toList(), p.queue.at, p.positionMs); p.together = this
        ticking = scope.launch { while (isActive) { delay(500); step() } }
        c.open()
    }
    private fun wordsOf(p: PartyProblem?) = when (p) { PartyProblem.Full -> tr("That room is full"); PartyProblem.Over -> tr("The room is closed"); PartyProblem.Removed -> tr("You were taken out of the room"); null -> null; else -> p.words }
    /** Out of the room, the person's own queue back as it was, paused. */
    fun leave() {
        val c = client ?: return
        client = null; room = null; ticking?.cancel(); hearing?.cancel(); c.leave()
        val p = player(); p.together = null
        mine.let { m -> if (m == null || m.songs.isEmpty() || m.at < 0) p.stop() else p.putBack(m.songs, m.at, m.ms) }; mine = null
    }
    private val waiting = ArrayList<() -> Unit>()
    private fun whenIn(f: () -> Unit) { if (room != null) f() else waiting += f }

    // What the room says

    private fun heard(o: JsonObject) {
        val r = MusicRoom.of(o, room?.queue.orEmpty()) ?: return
        room = r
        if (waiting.isNotEmpty()) { val all = waiting.toList(); waiting.clear(); all.forEach { it() } }
        show(r)
    }
    private fun show(r: MusicRoom) {
        val p = player(); val list = r.queue.map { own[it.song.key] ?: it.song }; val i = r.index
        // A room just begun has nothing in it until what plays here is there: that plays on meanwhile.
        if (i < 0 && goesOn) return
        if (i < 0) { told = null; p.relist(list, list.lastIndex); p.seem(false, 0); if (sounds) p.hush(); return }
        if (r.now == told) { p.relist(list, i); settle(r); return }
        told = r.now; ended = null; lacking = null; off = 0; soughtAt = 0
        when {
            // What played here as the room began plays on, and the room goes to where it is.
            goesOn && p.queue.now?.key == list[i].key -> { goesOn = false; p.relist(list, i); client?.say("state") { put("id", r.now); put("pos", p.positionMs / 1000.0); put("playing", true) } }
            sounds && !held && r.playing -> { goesOn = false; p.lead(list, i) }
            else -> { goesOn = false; p.hush(); p.relist(list, i); p.seem(r.playing && !held, r.placeAt(now()).coerceAtLeast(0)); cold = true }
        }
        list.getOrNull(i + 1)?.let { if (sounds) p.warm(it) }
    }
    /** Shown, but not opened here yet (paused, or this device was only adding). */
    private var cold = false
    private fun now() = client?.serverNow ?: platform.now()
    /** Plays and pauses with the room. */
    private fun settle(r: MusicRoom) {
        if (!sounds) return player().seem(r.playing, r.placeAt(now()).coerceAtLeast(0))
        if (ended == told || lacking == told) return
        val p = player(); val on = r.playing && !held
        if (on && cold) { cold = false; p.lead(p.queue.songs.toList(), p.queue.at) } else if (on && !p.playing) { p.go(true); off = TIMES } else if (!on && p.playing) p.go(false)
    }

    // In step

    private var off = 0; private var soughtAt = 0L; private var lag = 0L; private var quiet = 0
    private fun step() {
        val r = room ?: return; val p = player()
        if (!sounds || held) { if (r.now != null) p.seem(r.playing && !held, r.placeAt(now()).coerceAtLeast(0)); return }
        if (!r.playing || r.now != told || ended == told || lacking == told) return
        // Paused by something else (a call, headphones pulled out): it stays so until the person plays it again.
        if (!p.playing && !p.buffering) { if (++quiet >= 3) { quiet = 0; held = true }; return }
        quiet = 0
        val here = p.soundAt() ?: return; val due = place(); if (due < 1000) return
        val d = here - due
        if (abs(d) < NEAR) { off = 0; return }
        if (++off < TIMES || soughtAt > 0 && platform.now() - soughtAt < 6_000) return
        // How long a seek takes to sound here is learnt from how far the last one was out.
        if (soughtAt > 0 && abs(d) < 3_000) lag = (lag - d).coerceIn(0, 2_500)
        soughtAt = platform.now(); off = 0
        p.soundTo(due + lag)
    }
    override fun place() = room?.placeAt(now()) ?: 0

    // What is done here

    /** False, and said, where it is the host's to do. */
    private fun may(): Boolean { if (room?.mayControl == true) return true; if (room != null) store.notice = tr("Only the host skips and arranges. You can add songs"); return false }
    private fun send(list: List<Song>, next: Boolean, play: Boolean = false) {
        val fit = list.filter { !it.live && it.source != Books.SOURCE }
        if (fit.isEmpty()) { store.notice = tr("Stations and audiobooks can't be listened to together"); return }
        val said = fit.map { s -> val (t, from) = store.tellable(s); if (t.source != s.source || t.id != s.id) own[t.key] = s; songSaid(t, from) }
        // Several messages where they are many; those to come next are sent last first, so they end in their order.
        val parts = ArrayList<MutableList<JsonObject>>(); var size = 0
        for (x in said) { val n = x.toString().length; if (n > 2_900) continue; if (parts.isEmpty() || size + n > 24_000 || parts.last().size == 50) { parts += ArrayList<JsonObject>(); size = 0 }; parts.last() += x; size += n }
        for (part in if (next) parts.asReversed() else parts) client?.say("add") { put("songs", JsonArray(part)); if (next) put("next", true); if (play) put("play", true) }
    }
    override fun add(list: List<Song>, next: Boolean) = send(list, next && room?.mayControl == true)
    /** A song pressed in any list: for everyone at once, where the person may, or to the queue. Asked, as it is heard by all of them. */
    override fun chosen(list: List<Song>, start: Int) {
        val s = list.getOrNull(start) ?: return; val nav = NavHolder.nav
        if (nav == null) { send(listOf(s), false); store.notice = tr("Added to the queue"); return }
        val may = room?.mayControl == true
        fun added(f: () -> Unit): () -> Unit = { f(); store.notice = tr("Added to the queue") }
        nav.sheet = menuOf(s.title, s.artist, listOfNotNull(
            Doing(tr("Add to queue"), MusicIcons.queue, run = added { send(listOf(s), false) }),
            if (may) Doing(tr("Play next"), Icons.next, run = added { send(listOf(s), true) }) else null,
            if (may) Doing(tr("Play it now for everyone"), Icons.play) { send(listOf(s), true, play = true) } else null,
            if (list.size > 1) Doing(tr("Add all {1} songs to the queue", list.size), Icons.plus, 2, run = added { send(list, false) }) else null,
            Doing(tr("Listening together"), Icons.people, 2, value = room?.members?.size?.let { tr("{1} people", it) }?.takeIf { room!!.members.size > 1 }) { nav.together = true },
        ), main = true) { Art(s.title, s.art, 56.dp, radius = 10.dp) }
    }
    private fun idAt(i: Int) = room?.queue?.getOrNull(i)?.id
    private fun go(id: String?) { client?.say("go") { put("id", id); put("from", room?.now) } }
    override fun goTo(i: Int) { if (may()) idAt(i)?.let(::go) }
    override fun next() { if (may()) go(null) }
    override fun previous() { if (!may()) return; val r = room ?: return; if (place() > 3_000 || r.index <= 0) seek(0) else go(r.queue[r.index - 1].id) }
    override fun toggle() { val r = room ?: return; if (held) return resume(); if (r.playing && !r.mayControl) hold() else if (may()) client?.say("state") { put("id", r.now); put("playing", !r.playing) } }
    override fun pause() { if (room?.playing == true) hold() }
    private fun hold() { held = true; if (sounds) player().go(false) }
    override fun resume() {
        val r = room ?: return
        if (held) { held = false; if (!r.playing) { if (r.mayControl) toggle(); return }; if (sounds && ended != told && lacking != told) { cold = false; player().run { lead(queue.songs.toList(), queue.at) } } }
        else if (!r.playing) toggle()
    }
    override fun seek(ms: Long) { if (!may()) return; val r = room ?: return; client?.say("state") { put("id", r.now); put("pos", ms / 1000.0); put("playing", r.playing) }; if (sounds && !held) player().soundTo(ms); off = 0; soughtAt = 0 }
    /** Whether the person may take out the song at [i]: theirs, or any as the host. */
    fun mayRemove(i: Int) = room?.let { r -> r.isHost || r.queue.getOrNull(i)?.by == r.you } == true
    override fun remove(i: Int) { if (!mayRemove(i)) { store.notice = tr("Only who added it, or the host, can take it out"); return }; idAt(i)?.let { id -> client?.say("remove") { put("id", id) } } }
    override fun move(from: Int, to: Int) { if (!may()) return; val r = room ?: return; val id = idAt(from) ?: return; val rest = r.queue.filter { it.id != id }; client?.say("move") { put("id", id); put("after", rest.getOrNull(to - 1)?.id) } }
    /** What is to come in the order of [coming]: the one moved is told. */
    override fun arrange(coming: List<Song>) {
        val r = room ?: return; if (!may()) { show(r); return }
        val left = r.queue.drop(r.index + 1).toMutableList(); val was = left.toList()
        val want = coming.mapNotNull { s -> left.firstOrNull { (own[it.song.key] ?: it.song).key == s.key }?.also { left.remove(it) } } + left
        // One song was moved: the one without which both are the same.
        val i = want.indices.firstOrNull { want[it].id != was[it].id } ?: return
        val one = if (want.getOrNull(i + 1)?.id == was[i].id) want[i] else was[i]
        val after = want.getOrNull(want.indexOf(one) - 1)?.id ?: r.now
        client?.say("move") { put("id", one.id); put("after", after) }
    }
    override fun clear() { val r = room ?: return; if (!r.isHost) { may(); return }; r.queue.drop(r.index + 1).forEach { s -> client?.say("remove") { put("id", s.id) } } }
    override fun over() { val id = told ?: return; if (ended == id) return; ended = id; client?.say("ended") { put("id", id) } }
    override fun lacks() { val id = told ?: return; if (lacking == id) return; lacking = id; client?.say("lacks") { put("id", id) } }
    override fun sounds() { val id = told ?: return; if (lacking == id) { lacking = null; client?.say("plays") { put("id", id) } } }
    /** The song no source here had, looked for again (its source was just added). */
    fun again() { val r = room ?: return; if (lacking != null && lacking == r.now && sounds && !held) player().run { lead(queue.songs.toList(), queue.at) } }
    /** Its cross: out of the room, and nothing plays. */
    override fun stopped() { leave(); player().stop() }
    /** Heard on this device, or only added to from it. */
    fun soundHere(on: Boolean) {
        if (sounds == on) return
        sounds = on; held = false; client?.say("sounds") { put("on", on) }; val r = room ?: return
        if (!on) player().hush() else { told = null }
        show(r)
    }
    fun everyone(on: Boolean) { client?.say("control") { put("everyone", on) } }
    fun kick(id: String) { client?.say("kick") { put("id", id) } }
    fun react(e: String) { client?.react(e) }
    /** As if in such a room (for the looks' tests). */
    internal fun pretend(r: MusicRoom) { client = PartyClient(platform, scope, "K7M2QX", "Ann", 0); room = r; told = r.now; player().together = this; player().relist(r.queue.map { it.song }, r.index); player().seem(r.playing, 84_000) }

    private companion object { const val NEAR = 400L; const val TIMES = 3 }
}

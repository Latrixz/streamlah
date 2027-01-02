package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/*
 * Playlists friends fill together. One is an [OwnPlaylist] like any other (so it is played, kept downloaded, pinned and shown as they
 * are), and beside it what the server (sync/lists.js) says of it: who is in it, who put each song in, and its order ([SharedList]).
 *
 * The list's key is made where it is shared, and goes to each of its people sealed for them, as a friend's letter is ([letter]); its
 * songs, name and people's names are sealed with it. What a person does to the playlist is told apart from what came from the others
 * by what it was last set to ([SharedList.shown]): see [edits]. Their own devices each have it from the server by their Friends key, so it
 * isn't in their sync, but for when they last looked at it and that they left it ([MusicSaved.sharedSeen], [MusicSaved.sharedLeft]).
 */

/** Where a song's source is had, for one who hasn't it: an extension of music in a list ([kind] 0), or one of Music's own lists of sources (1). */
@Serializable @Immutable data class SongFrom(val name: String, val list: String, val plugin: String, val kind: Int = 0)
/** A song in a shared playlist: [song] as this device has it, who put it in ([by], their Friends key) and when, and its place. */
@Serializable @Immutable data class SharedSong(val id: String, val song: Song, val by: String, val at: Long, val pos: Double, val from: SongFrom? = null)
@Serializable @Immutable data class SharedPerson(val key: String, val asked: Boolean = false, val name: String = "", val avatar: Int = ROBOT, val frame: String? = null, val picture: String? = null) {
    val look get() = PartyLook(frame, picture)
}
@Serializable @Immutable
data class SharedList(
    val id: String, /** Its key, base64url. */ val key: String, val owner: String, val arrange: Boolean = true, /** How far this device has it. */ val v: Long = 0,
    val people: List<SharedPerson> = emptyList(), /** As the server has them. */ val songs: List<SharedSong> = emptyList(),
    /** What the playlist here was last set to: songs by their ids here, and its name ([called]). What differs from it is the person's doing. */
    val shown: List<String> = emptyList(), val name: String = "", val called: String? = null,
    /** Its invite link's secret, while its maker has one on: told only to them. */ val door: String? = null,
) {
    private val byId by lazy(LazyThreadSafetyMode.PUBLICATION) { songs.associateBy { it.id } }
    private val bySong by lazy(LazyThreadSafetyMode.PUBLICATION) { songs.associateBy { it.song.key } }
    fun song(id: String) = byId[id]
    fun of(s: Song) = bySong[s.key]
    /** [s] as the list knows it: the same song is the same one whoever puts it in. */
    fun idOf(s: Song) = of(s)?.id ?: songId(key, s.key)
    val order by lazy(LazyThreadSafetyMode.PUBLICATION) { songs.sortedWith(compareBy({ it.pos }, { it.at }, { it.id })) }
    fun person(key: String) = people.firstOrNull { it.key == key }
    val here get() = people.filter { !it.asked }
}
fun songId(list: String, song: String) = b64u(Sha512.of("streamlah-list|$list|$song".encodeToByteArray())).take(22)

/** What the person did to a shared playlist since it was last set, as the server takes it. */
data class SharedEdits(val add: List<Triple<String, Song, Double>> = emptyList(), val move: List<Pair<String, Double>> = emptyList(), val gone: List<String> = emptyList(), val name: String? = null) {
    val none get() = add.isEmpty() && move.isEmpty() && gone.isEmpty() && name == null
}

/**
 * What [now] (the playlist as it is here) changes of [this] for [me]: songs put in, taken out (their own, or any where they made the list)
 * and moved, and a new name. What others did meanwhile stays: only what differs from [SharedList.shown] is the person's.
 */
fun SharedList.edits(now: OwnPlaylist, me: String): SharedEdits {
    val mine = owner == me; val may = mine || arrange
    val here = LinkedHashMap<String, Song>(); for (s in now.songs) { val id = idOf(s); if (id !in here) here[id] = s }
    val was = shown.toHashSet()
    val added = here.keys.filter { it !in was && song(it) == null }
    val gone = shown.filter { it !in here }.mapNotNull(::song).filter { mine || it.by == me }.map { it.id }
    val name = now.name.takeIf { may && it != this.name && it != called && it.isNotBlank() }
    // Both as they were shown and as they are: in another order only where the person put them so.
    val stay = here.keys.filter { it in was && song(it) != null }; val stays = stay.toHashSet()
    val moved = may && stay != shown.filter { it in stays }
    if (added.isEmpty() && !moved) return SharedEdits(gone = gone, name = name)
    val out = gone.toHashSet()
    val to = order.mapTo(ArrayList()) { it.id }; to.removeAll { it in out }
    if (moved) { val next = stay.iterator(); for (i in to.indices) if (to[i] in stays) to[i] = next.next() }
    // Those put in: at the end, or after the one they come after here.
    val ids = here.keys.toList(); val end = ids.size - ids.asReversed().takeWhile { it in added.toHashSet() }.size
    for ((i, id) in ids.withIndex()) if (id !in was && song(id) == null) {
        val after = if (i >= end) -1 else ids.take(i).lastOrNull { it in to }?.let { to.indexOf(it) + 1 } ?: 0
        if (after < 0) to.add(id) else to.add(after, id)
    }
    // Each new or moved one between its neighbours that stay where they are.
    val at = to.map { song(it)?.pos }; val keep = rising(at); val pos = arrayOfNulls<Double>(to.size)
    for (i in keep) pos[i] = at[i]
    var i = 0; var tight = false
    while (i < to.size) {
        if (pos[i] != null) { i++; continue }
        var j = i; while (j < to.size && pos[j] == null) j++
        val n = j - i; val lo = if (i > 0) pos[i - 1] else null; val hi = if (j < to.size) pos[j] else null
        for (k in 1..n) pos[i + k - 1] = when { lo != null && hi != null -> lo + (hi - lo) * k / (n + 1); lo != null -> lo + k; hi != null -> hi - (n + 1 - k); else -> k.toDouble() }
        if (lo != null && hi != null && (hi - lo) / (n + 1) < 1e-7) tight = true
        i = j
    }
    // No room left between two: all numbered again.
    if (tight && may) for (k in pos.indices) pos[k] = k + 1.0
    return SharedEdits(added.map { Triple(it, here.getValue(it), pos[to.indexOf(it)]!!) },
        if (!may) emptyList() else to.indices.filter { at[it] != null && at[it] != pos[it] }.map { to[it] to pos[it]!! }, gone, name)
}
/** Places in [l] of a longest run of it that rises: those that needn't be moved. */
internal fun rising(l: List<Double?>): Set<Int> {
    val tails = ArrayList<Int>(); val before = IntArray(l.size) { -1 }
    for ((i, x) in l.withIndex()) { if (x == null) continue
        val k = tails.binarySearch { l[it]!!.compareTo(x) }.let { if (it < 0) -it - 1 else it }
        if (k > 0) before[i] = tails[k - 1]
        if (k == tails.size) tails += i else tails[k] = i
    }
    val out = HashSet<Int>(); var i = tails.lastOrNull() ?: -1
    while (i >= 0) { out += i; i = before[i] }
    return out
}

/** Songs of a friend's that no source of theirs to be shared has: known by name, and found in this device's own sources ([SongFinder]). */
class FriendSongs(private val finder: SongFinder) : MusicSource {
    override val id = ID; override val name = "Friends"; override val catalogue get() = true
    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    override suspend fun page(item: MusicItem): MusicPage = throw MusicError(tr("It didn't answer"))
    /** Songs (by key) that none of the sources here had when they were to play: where they can be had is offered ([LackingCard]). */
    var lacking by mutableStateOf<Set<String>>(emptySet()); private set
    fun again() { lacking = emptySet() }
    override suspend fun stream(t: Song) = try { finder.stream(t).also { if (t.key in lacking) lacking = lacking - t.key } } catch (e: SongNotFound) { lacking = lacking + t.key; throw e }
    override suspend fun keep(t: Song) = finder.keep(t)
    companion object { const val ID = "friends" }
}

/** Sources that are the same for everyone: a song of theirs can be told to others as it is. */
private fun everyones(source: String) = source == Audius.ID || source == RadioBrowser.ID || source == YouTubeSound.SOURCE || source == DeezerSongs.ID || source == YouTubeRadio.ID || source == FriendSongs.ID || source.startsWith(CloudMusic.ID) || source.startsWith("plugin:")
private fun webOnly(url: String?) = url?.takeIf { it.length <= 1000 && (it.startsWith("https://") || it.startsWith("http://")) && !nearbyUrl(it) }

/**
 * [s] as others may be told it. Nothing of the person's own goes: a song of theirs (a file, their own server, a website's file) is only its
 * name, artist, album and length, with no address, as such a server's addresses carry their sign-in.
 */
fun Store.tellable(s: Song): Pair<Song, SongFrom?> {
    val plain = Song(songId("", s.key), s.title.take(200), FriendSongs.ID, s.artist?.take(200), album = s.album?.take(200), ms = s.ms, keepable = true)
    if (!everyones(s.source) || s.id.length > 1000 || s.id.startsWith("/") || s.id.startsWith("file:") || s.id.startsWith("content:")) return plain to null
    val from = when {
        s.source.startsWith(CloudMusic.ID) -> sources.firstOrNull { CloudMusic.ID + it.id == s.source }?.let { x -> saved.installed.firstOrNull { it.key == x.plugin }?.let { i -> i.repo?.let { SongFrom(x.name, it, i.info.internalName) } } }
        s.source.startsWith("plugin:") -> saved.musicPlugins.firstOrNull { it.id == s.source }?.let { SongFrom(it.info.name, it.list, it.info.id, 1) }
        else -> null
    }?.takeIf { webOnly(it.list) != null }
    return s.copy(title = s.title.take(200), artist = s.artist?.take(200), album = s.album?.take(200), art = webOnly(s.art), page = null) to from
}
fun songSaid(s: Song, from: SongFrom?): JsonObject = buildJsonObject { put("s", said.encodeToJsonElement(Song.serializer(), s)); from?.let { put("f", said.encodeToJsonElement(SongFrom.serializer(), it)) } }
/** A song as someone else told it: no more than a name and a place of everyone's, never one of this device's own. */
fun songHeard(e: JsonElement?): Pair<Song, SongFrom?>? = runCatching {
    val o = e as? JsonObject ?: return null
    val s = said.decodeFromJsonElement(Song.serializer(), o["s"] ?: return null)
    if (s.title.isBlank() || s.id.isEmpty() || s.id.length > 1000 || !everyones(s.source) || s.source.length > 300 || s.id.startsWith("/") || s.id.startsWith("file:") || s.id.startsWith("content:")) return null
    val from = o["f"]?.let { said.decodeFromJsonElement(SongFrom.serializer(), it) }?.takeIf { webOnly(it.list) != null && it.plugin.length in 1..200 }?.let { it.copy(name = it.name.take(80)) }
    Song(s.id, s.title.take(200), s.source, s.artist?.take(200), s.artistId?.take(300), s.album?.take(200), s.albumId?.take(300), webOnly(s.art), s.ms.coerceIn(0, 86_400_000), s.live, s.keepable, s.genre?.take(60)) to from
}.getOrNull()
private val said = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** A friend's ask to fill a playlist with them. */
data class SharedAsk(val id: String, val key: String, val from: String, val name: String, val songs: Int, val people: Int)

class SharedLists(private val store: Store) {
    private val platform get() = store.platform
    private val one = Mutex(); private val writing = Mutex()
    private var all by mutableStateOf<Map<String, List<SharedList>>>(emptyMap())
    private val profile get() = store.saved.profile
    /** Only the profile's own playlists: a private space's stay in it. */
    private val open get() = ready && store.space == null
    private var ready = false
    private val mine: List<SharedList> get() = all[profile].orEmpty()
    fun of(id: String): SharedList? = if (store.space != null) null else mine.firstOrNull { it.id == id }
    /** This profile's Friends key, once something is shared. */
    var me by mutableStateOf<String?>(null); private set
    var asks by mutableStateOf<List<SharedAsk>>(emptyList()); private set
    /** Asks whose card over the pages was put away: they wait with the playlists. */
    var aside by mutableStateOf<Set<String>>(emptySet()); private set
    fun putAside(id: String) { aside = aside + id }

    suspend fun start() {
        all = withContext(Dispatchers.Default) { platform.read(FILE)?.let { runCatching { said.decodeFromString<Map<String, List<SharedList>>>(it) }.getOrNull() } ?: emptyMap() }
        ready = true
        me = store.friends.identity()?.key
    }
    private fun keep(profile: String, l: SharedList) { all = all + (profile to (all[profile].orEmpty().let { a -> if (a.any { it.id == l.id }) a.map { if (it.id == l.id) l else it } else a + l })); write() }
    private fun drop(profile: String, id: String) { all = all + (profile to all[profile].orEmpty().filter { it.id != id }); write() }
    private fun write() { store.scope.launch { writing.withLock { val now = all; withContext(Dispatchers.Default) { platform.write(FILE, said.encodeToString(now)) } } } }

    // What came

    private var told: Pair<String, Map<String, Long>>? = null
    /** How far each list of [of]'s is, as its inbox said ([Friends.take]): those that moved are asked for. */
    suspend fun heard(of: String, lists: Map<String, Long>) {
        if (!ready || of != profile || store.space != null) return
        val here = mine.associate { it.id to it.v }
        if (lists.filterValues { it > 0 } == here && asks.map { it.id }.toSet() == lists.filterValues { it == 0L }.keys && told?.first == of) return
        told = of to lists
        runCatching { refresh() }
    }
    /** All this profile is in or asked into, as the server has it now. */
    suspend fun refresh() = one.withLock {
        if (!open) return@withLock
        val p = profile; val id = store.friends.identity(p) ?: return@withLock
        me = id.key
        val a = store.friends.ask(id, "/v1/lists/mine").takeIf { it.ok } ?: return@withLock
        val rows = (obj(a)?.get("lists") as? JsonArray ?: return@withLock).mapNotNull { it as? JsonObject }
        if (!still(p)) return@withLock
        val asked = ArrayList<SharedAsk>(); val inside = HashSet<String>()
        for (r in rows) {
            val lid = r.s("id") ?: continue; val by = r.s("by") ?: continue; val sealed = r.s("sealed") ?: continue
            val known = mine.firstOrNull { it.id == lid }
            val says = if (known != null) null else withContext(Dispatchers.Default) { readLetter(id, by, LETTER, sealed) }
            val key = known?.key ?: says?.s("k")?.takeIf { unb64u(it)?.size == 32 } ?: continue
            if (r.s("state") != "in") {
                if (store.friends.book(p).of(by)?.bond == Bond.Friend) asked += SharedAsk(lid, key, by, r.s("head")?.let { open(key, it) }?.take(120)?.ifBlank { null } ?: tr("My playlist"), r.n("songs").toInt(), r.n("people").toInt())
                continue
            }
            inside += lid
            // New here (joined now, or on another device): what was under this id here gives way to what the server has.
            val l = known ?: SharedList(lid, key, r.s("owner") ?: continue).let { n -> val at = store.saved.music.lists.firstOrNull { it.id == lid }; n.copy(shown = at?.songs.orEmpty().map(n::idOf), called = at?.name) }
            if (known == null) keep(p, l)
            if (known == null || r.n("v") != l.v) cycle(p, id, lid)
        }
        if (!still(p)) return@withLock
        asks = asked
        for (l in mine.filter { it.id !in inside }) over(p, l)
    }
    /** [l] is shared no more (ended by its maker, or this profile is out of it): the playlist stays, the person's own; gone where they left it so. */
    private fun over(p: String, l: SharedList) {
        drop(p, l.id)
        val left = l.id in store.saved.music.sharedLeft; val was = store.saved.music.lists.firstOrNull { it.id == l.id }
        store.changeMusic { m -> m.copy(lists = if (left) m.lists.filter { it.id != l.id } else m.lists.map { if (it.id == l.id) it.copy(shared = false) else it }, sharedSeen = m.sharedSeen - l.id) }
        if (!left && was != null) store.notice = tr("{1} isn't shared any more. You keep a copy", was.name)
    }
    private fun still(p: String) = p == profile && store.space == null

    // What is done here

    private var pushing: Job? = null
    /** The profile's playlists changed: what the person did to a shared one goes to the others, a moment later. */
    fun changed() {
        if (!open || mine.isEmpty()) return
        pushing?.cancel()
        pushing = store.scope.launch {
            delay(1_200)
            val p = profile
            // Not cut off half way by the next change.
            withContext(NonCancellable) { runCatching { one.withLock { val id = store.friends.identity(p) ?: return@withLock
                for (l in mine) { if (!still(p)) break; val now = list(l.id) ?: continue; if (!l.edits(now, id.key).none) cycle(p, id, l.id) else if (!same(l, now)) set(p, l, now) } } } }
        }
    }
    private fun list(id: String) = store.saved.music.lists.firstOrNull { it.id == id }
    private fun same(l: SharedList, now: OwnPlaylist) = now.songs.map(l::idOf) == l.order.map { it.id } && now.name == l.name
    /** The playlist here set to what the list is, [was] being as it was looked at; left where the person changed it meanwhile. */
    private fun set(p: String, l: SharedList, was: OwnPlaylist?): Boolean {
        if (!still(p)) return false
        val now = list(l.id)
        if (now != null && was != null && (now.songs != was.songs || now.name != was.name)) return false
        val here = now?.songs.orEmpty().associateBy(l::idOf)
        val songs = l.order.map { here[it.id] ?: it.song }
        keep(p, l.copy(shown = l.order.map { it.id }, called = l.name))
        if (now == null || now.songs != songs || now.name != l.name || !now.shared) store.changeMusic { m ->
            val next = (now ?: OwnPlaylist(l.id, l.name)).copy(name = l.name.ifBlank { now?.name ?: tr("My playlist") }, songs = songs, shared = true, at = platform.now())
            m.copy(lists = if (now == null) listOf(next) + m.lists else m.lists.map { if (it.id == l.id) next else it }, sharedSeen = if (l.id in m.sharedSeen) m.sharedSeen else m.sharedSeen + (l.id to platform.now()), sharedLeft = m.sharedLeft - l.id)
        }
        return true
    }
    /** Brings [id] here as the others have it, and the person's changes to them, until both are the same. False where the server couldn't be asked. */
    private suspend fun cycle(p: String, who: Identity, id: String): Boolean {
        repeat(6) {
            var l = all[p].orEmpty().firstOrNull { it.id == id } ?: return false
            while (true) {
                val a = store.friends.ask(who, "/v1/lists/get", mapOf("id" to JsonPrimitive(id), "since" to JsonPrimitive(l.v)))
                if (!a.ok) return false
                val o = obj(a) ?: return false
                l = withContext(Dispatchers.Default) { l.took(o) }
                if (!still(p)) return false
                keep(p, l)
                if (!o.yes("more")) break
            }
            val now = list(id); val e = now?.let { l.edits(it, who.key) } ?: SharedEdits()
            if (e.none) { if (set(p, l, now)) return true else return@repeat }
            if (e.name != null) { val a = store.friends.ask(who, "/v1/lists/head", mapOf("id" to JsonPrimitive(id), "head" to JsonPrimitive(shut(l.key, e.name)))); if (!a.ok && a.code != 403) return false; if (a.code == 403) { set(p, l, now); return true } }
            val jobs = withContext(Dispatchers.Default) { e.add.map { (sid, s, pos) -> "add" to buildJsonObject { put("id", sid); put("body", body(l.key, s)); put("pos", pos) } } } +
                e.move.map { (sid, pos) -> "move" to buildJsonObject { put("id", sid); put("pos", pos) } } + e.gone.map { "gone" to JsonPrimitive(it) }
            for (some in jobs.chunked(80)) {
                val a = store.friends.ask(who, "/v1/lists/put", mapOf("id" to JsonPrimitive(id)) + some.groupBy({ it.first }, { it.second }).mapValues { JsonArray(it.value) })
                if (a.code == 409) { store.notice = tr("A shared playlist holds up to {1} songs", MOST_SHARED); set(p, l, now); return true }
                if (!a.ok) return false
            }
        }
        return true
    }
    private fun body(key: String, s: Song): String {
        val (t, from) = store.tellable(s); val full = songSaid(t, from).toString()
        return shut(key, if (full.length <= 2800) full else songSaid(Song(songId("", s.key), t.title, FriendSongs.ID, t.artist, album = t.album, ms = t.ms, keepable = true), null).toString())
    }
    private fun SharedList.took(o: JsonObject): SharedList {
        val have = LinkedHashMap<String, SharedSong>(); songs.forEach { have[it.id] = it }
        for (x in (o["songs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
            val sid = x.s("id") ?: continue
            if (x.yes("gone")) { have.remove(sid); continue }
            val (s, from) = x.s("body")?.let { open(key, it) }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }?.let(::songHeard) ?: continue
            have[sid] = SharedSong(sid, s, x.s("by").orEmpty(), x.n("at"), (x["pos"] as? JsonPrimitive)?.doubleOrNull ?: 0.0, from)
        }
        // The same song told by two in two ways (a file of one's, a source's of another): each its own line, but one key here only once.
        val seen = HashSet<String>()
        return copy(owner = o.s("owner") ?: owner, arrange = o.yes("arrange"), v = o.n("v"), name = o.s("head")?.let { open(key, it) }?.take(120) ?: name, songs = have.values.filter { seen.add(it.song.key) }, door = o.s("door")?.let { open(key, it) },
            people = (o["people"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { x ->
                val c = x.s("card")?.ifEmpty { null }?.let { open(key, it) }?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                SharedPerson(x.s("key") ?: return@mapNotNull null, x.s("state") != "in", c?.s("n").orEmpty().take(40), c?.n("a")?.toInt() ?: ROBOT, c?.s("f")?.takeIf { frameKind(it)?.picture == false }, c?.s("p")?.takeIf { frameKind(it)?.picture == true })
            })
    }
    private fun card(): String { val p = store.profile; val look = store.saved.looks[p.id]
        return buildJsonObject { put("n", p.label.take(40)); put("a", p.avatar); look?.shownFrame?.let { put("f", it) }; look?.shownPicture?.let { put("p", it) } }.toString() }

    /** Shares the playlist [id] with [friends]; what went wrong in words, or null. The playlist's id may be another after it ([made]). */
    suspend fun share(id: String, friends: List<Contact>, made: (String) -> Unit = {}): String? {
        if (store.space != null) return tr("Playlists in a private space aren't shared")
        if (of(id) == null) {
            val l = list(id) ?: return null
            if (l.songs.size > MOST_SHARED) return tr("A shared playlist holds up to {1} songs", MOST_SHARED)
            val p = profile; val who = store.friends.identity(p, make = true) ?: return offline()
            // The Browser's own playlists have the same id for everyone, and go on filling by themselves: a copy is shared.
            var lid = if (id == YOUTUBE_LIST || id == BROWSER_LIST) store.music.newList(l.name, l.songs) else id
            val done = one.withLock {
                me = who.key
                val key = b64u(randomBytes(32))
                suspend fun new() = tried { store.friends.ask(who, "/v1/lists/new", mapOf("id" to JsonPrimitive(lid), "head" to JsonPrimitive(shut(key, l.name)), "sealed" to JsonPrimitive(invitation(who, who.key, key)), "card" to JsonPrimitive(shut(key, card())))) }
                var a = new() ?: return offline()
                // One of that id is another's (a playlist out of a backup someone gave).
                if (a.code == 409) { lid = store.music.newList(l.name, l.songs); a = new() ?: return offline() }
                if (!a.ok) return if (a.code == 429) tr("Too many requests today. Try again tomorrow") else tr("The server answered {1}", a.code)
                keep(p, SharedList(lid, key, who.key, name = l.name))
                store.changeMusic { m -> m.copy(lists = m.lists.map { if (it.id == lid) it.copy(shared = true) else it }, sharedSeen = m.sharedSeen + (lid to platform.now()), sharedLeft = m.sharedLeft - lid) }
                tried { cycle(p, who, lid) } == true
            }
            made(lid)
            if (!done) return offline()
            for (f in friends) invite(lid, f)?.let { return it }
            return null
        }
        for (f in friends) invite(id, f)?.let { return it }
        return null
    }
    private fun offline() = tr("The server can't be reached")
    private suspend fun invitation(who: Identity, to: String, key: String) = withContext(Dispatchers.Default) { letter(who, to, LETTER, b64u(randomBytes(12)), platform.now(), mapOf("k" to JsonPrimitive(key))) }
    suspend fun invite(id: String, f: Contact): String? {
        val l = of(id) ?: return null; val who = store.friends.identity() ?: return offline()
        val sealed = invitation(who, f.key, l.key) ?: return tr("That isn't someone Streamlah can reach")
        val a = tried { store.friends.ask(who, "/v1/lists/ask", mapOf("id" to JsonPrimitive(id), "to" to JsonPrimitive(f.key), "sealed" to JsonPrimitive(sealed))) } ?: return offline()
        if (a.code == 409) return tr("A shared playlist has up to {1} people", MOST_IN_LIST)
        if (!a.ok) return tr("The server answered {1}", a.code)
        tried { refresh() }; return null
    }
    suspend fun answer(a: SharedAsk, yes: Boolean): String? {
        val who = store.friends.identity() ?: return offline()
        val r = tried { store.friends.ask(who, "/v1/lists/answer", mapOf("id" to JsonPrimitive(a.id), "yes" to JsonPrimitive(yes)) + if (yes) mapOf("card" to JsonPrimitive(shut(a.key, card()))) else emptyMap()) } ?: return offline()
        if (!r.ok && r.code != 404) return tr("The server answered {1}", r.code)
        asks = asks.filter { it.id != a.id }
        if (r.code == 404 && yes) return tr("This playlist isn't shared any more")
        if (yes) tried { refresh() }
        return null
    }
    /** Out of it; its maker ends it for everyone, who each keep what is in it. [copy]: the playlist stays here, the person's own. */
    suspend fun leave(id: String, copy: Boolean): String? {
        of(id) ?: return null; val p = profile; val who = store.friends.identity() ?: return offline()
        return one.withLock {
            val r = tried { store.friends.ask(who, "/v1/lists/leave", mapOf("id" to JsonPrimitive(id))) } ?: return offline()
            if (!r.ok && r.code != 404) return tr("The server answered {1}", r.code)
            if (!still(p)) return null
            drop(p, id)
            store.changeMusic { m -> if (copy) m.copy(lists = m.lists.map { if (it.id == id) it.copy(shared = false) else it }, sharedSeen = m.sharedSeen - id)
                else m.copy(lists = m.lists.filter { it.id != id }, keptDown = m.keptDown - id, pinned = m.pinned - id, sharedSeen = m.sharedSeen - id, sharedLeft = (m.sharedLeft - id + id).takeLast(50)) }
            null
        }
    }
    /** The playlist's invite link turned on: whoever has it can come in. Off again ([shutDoor]), or once someone is taken out, it opens nothing. */
    suspend fun openDoor(id: String): String? { val l = of(id) ?: return null; val door = b64u(randomBytes(16)); return own(id, "/v1/lists/door", mapOf("door" to JsonPrimitive(door), "sealed" to JsonPrimitive(shut(l.key, door)))) }
    suspend fun shutDoor(id: String) = own(id, "/v1/lists/door", mapOf("door" to JsonNull))
    /** What an invite link leads to, before going into it; or why it doesn't. */
    suspend fun peek(id: String, key: String, door: String): Pair<SharedAsk?, String?> {
        if (store.space != null) return null to tr("Playlists in a private space aren't shared")
        // Only looked at: one without a Friends key isn't given one for it.
        val who = store.friends.identity() ?: withContext(Dispatchers.Default) { Identity.new() }
        val a = tried { store.friends.ask(who, "/v1/lists/peek", mapOf("id" to JsonPrimitive(id), "door" to JsonPrimitive(door))) } ?: return null to offline()
        val o = obj(a).takeIf { a.ok } ?: return null to byLink(a)
        val name = o.s("head")?.let { open(key, it) } ?: return null to tr("That link is over, or isn't whole. Ask for it again")
        return SharedAsk(id, key, "", name.take(120).ifBlank { tr("My playlist") }, o.n("songs").toInt(), o.n("people").toInt()) to null
    }
    /** Into the playlist [a], with the secret of its invite link. */
    suspend fun join(a: SharedAsk, door: String): String? {
        if (store.space != null) return tr("Playlists in a private space aren't shared")
        val who = store.friends.identity(make = true) ?: return offline()
        val r = tried { store.friends.ask(who, "/v1/lists/join", mapOf("id" to JsonPrimitive(a.id), "door" to JsonPrimitive(door), "sealed" to JsonPrimitive(invitation(who, who.key, a.key)), "card" to JsonPrimitive(shut(a.key, card())))) } ?: return offline()
        if (!r.ok) return byLink(r)
        asks = asks.filter { it.id != a.id }
        tried { refresh() }; return null
    }
    private fun byLink(a: Answer) = when {
        a.code == 404 -> tr("That link is over, or isn't whole. Ask for it again")
        a.code == 409 && obj(a)?.s("error") == "lists" -> tr("You are in {1} shared playlists, the most there can be", MOST_LISTS)
        a.code == 409 -> tr("A shared playlist has up to {1} people", MOST_IN_LIST)
        a.code == 429 -> tr("Too many requests today. Try again tomorrow")
        else -> tr("The server answered {1}", a.code)
    }
    suspend fun putOut(id: String, person: String) = own(id, "/v1/lists/out", mapOf("them" to JsonPrimitive(person)))
    suspend fun letArrange(id: String, on: Boolean) = own(id, "/v1/lists/head", mapOf("arrange" to JsonPrimitive(on)))
    private suspend fun own(id: String, path: String, more: Map<String, JsonElement>): String? {
        val who = store.friends.identity() ?: return offline()
        val r = tried { store.friends.ask(who, path, mapOf("id" to JsonPrimitive(id)) + more) } ?: return offline()
        if (!r.ok) return tr("The server answered {1}", r.code)
        tried { refresh() }; return null
    }

    // What is shown of them

    fun mayArrange(id: String) = of(id)?.let { it.arrange || it.owner == me } ?: true
    /** Whether the person may take [s] out of [id]: theirs, or any where they made the list (or it isn't shared). */
    fun mayRemove(id: String, s: Song) = of(id)?.let { l -> l.owner == me || l.of(s).let { it == null || it.by == me } } ?: true
    /** Songs others put in since the person last looked. */
    fun fresh(id: String): Set<String> { val l = of(id) ?: return emptySet(); val seen = store.saved.music.sharedSeen[id] ?: return emptySet(); return l.songs.filter { it.at > seen && it.by != me }.mapTo(HashSet()) { it.song.key } }
    fun saw(id: String) { val last = of(id)?.songs?.maxOfOrNull { it.at } ?: return; if (last > (store.saved.music.sharedSeen[id] ?: 0)) store.changeMusic { it.copy(sharedSeen = it.sharedSeen + (id to last)) } }
    /** What the person calls someone in a list: their friend as they call them, else as they call themselves. */
    fun nameOf(p: SharedPerson) = if (p.key == me) tr("You") else store.friends.book().of(p.key)?.takeIf { it.bond == Bond.Friend }?.label ?: p.name.ifBlank { tr("Someone") }

    private suspend fun <T> tried(f: suspend () -> T): T? = try { f() } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    private fun shut(key: String, text: String) = sealWith(unb64u(key)!!, text)
    private fun open(key: String, sealed: String) = runCatching { unsealWith(unb64u(key)!!, sealed) }.getOrNull()
    private fun obj(a: Answer) = runCatching { Json.parseToJsonElement(a.text) as? JsonObject }.getOrNull()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L
    private fun JsonObject.yes(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

    /** As if this were shared so (for the looks' tests). */
    internal fun show(l: SharedList, me: String, asks: List<SharedAsk> = emptyList()) { this.me = me; ready = true; all = all + (profile to (mine.filter { it.id != l.id } + l)); this.asks = asks }

    companion object { private const val FILE = "shared-lists.json"; private const val LETTER = "list"; /** As the server has them (sync/lists.js). */ const val MOST_SHARED = 1000; const val MOST_IN_LIST = 10; const val MOST_LISTS = 50 }
}

package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/*
 * What was listened to, and when: what Statistics (StatsScreen.kt) is made of, as PlayStats.kt counts it. Kept in boxes, one for each
 * profile, device and week, so that a device writes only its own and a long history goes to the others a little at a time; what was brought
 * in from another app (PlaysImport.kt) in boxes of its own. Each is one text of its own on the device, in sync (its address in an entry, the text
 * in pieces) and in a backup. Frames and the time listened on the profile (Store.addListened) never look here.
 */

/** A song as its plays know it: enough to name, draw and play it again. [key] as [Song.key]; "" for one from another app, of which only the names are known. */
@Serializable
data class PlaySong(val t: String, val a: String? = null, val b: String? = null, val ms: Long = 0, val k: String = "", val p: String? = null) {
    /** The same song, whichever source or app it was heard in. */
    val same: String by lazy(LazyThreadSafetyMode.NONE) { SongSort.plain(SongMatch.title(t)) + "|" + (lead?.let(SongSort::plain) ?: "") }
    /** Who it is by: the first of them. */
    val lead: String? by lazy(LazyThreadSafetyMode.NONE) { a?.takeIf { it.isNotBlank() }?.let { x -> SongMatch.artists(YourSongs.lead(x)).firstOrNull() ?: x.trim() } }
}
fun playSong(s: Song, ms: Long = s.ms) = PlaySong(s.title, s.artist, s.album, ms, s.key, s.art)

/** One time a song was heard: from when (seconds), and for how long (seconds). */
data class Play(val at: Long, val song: PlaySong, val heard: Int)
/** How often a song was played in an app that doesn't say when. */
data class Undated(val song: PlaySong, val plays: Int)

/** [slots]: seconds of sound in each half hour (by its number since 1970), songs and radio; empty in a box from another app. */
data class PlayBox(val plays: List<Play> = emptyList(), val slots: Map<Int, Int> = emptyMap(), val undated: List<Undated> = emptyList()) {
    val empty get() = plays.isEmpty() && slots.isEmpty() && undated.isEmpty()
}

const val HALF_HOUR = 1800L
private const val PLAYS_WEEK = 604_800L
/** A song shorter than this isn't counted as played: a jingle, a sound. */
const val PLAY_LEAST = 30_000L
/** Heard this long it counts as played, or half of it where that is less. */
const val PLAY_ENOUGH = 240_000L
fun playNeeds(ms: Long): Long? = if (ms in 1 until PLAY_LEAST) null else if (ms <= 0) PLAY_ENOUGH else minOf(ms / 2, PLAY_ENOUGH)

@Serializable private class BoxText(val s: List<PlaySong> = emptyList(), /** Each play's time, as what is added to the one before. */ val at: List<Long> = emptyList(), val n: List<Int> = emptyList(), val h: List<Int> = emptyList(), val o: Map<Int, Int> = emptyMap(), /** By a song's place in [s]. */ val c: Map<Int, Int> = emptyMap())
private val packing = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }

/** The same box is the same text on every device. */
fun boxText(b: PlayBox): String {
    val songs = LinkedHashMap<PlaySong, Int>(); fun at(s: PlaySong) = songs.getOrPut(s) { songs.size }
    val plays = b.plays.sortedWith(compareBy({ it.at }, { it.song.k }, { it.song.t }, { it.song.a }))
    val n = plays.map { at(it.song) }; val c = b.undated.associate { at(it.song) to it.plays }
    var last = 0L
    return packing.encodeToString(BoxText(songs.keys.toList(), plays.map { p -> (p.at - last).also { last = p.at } }, n, plays.map { it.heard }, b.slots.entries.sortedBy { it.key }.associate { it.key to it.value }, c))
}
fun boxOf(text: String): PlayBox? = runCatching {
    val x = packing.decodeFromString<BoxText>(text); var last = 0L
    PlayBox(x.at.mapIndexed { i, d -> last += d; Play(last, x.s[x.n[i]], x.h[i]) }, x.o, x.c.map { (i, n) -> Undated(x.s[i], n) })
}.getOrNull()
private const val PLAYS_MARK = "SLP1:"
fun packBox(text: String) = PLAYS_MARK + kotlin.io.encoding.Base64.encode(gzip(text.encodeToByteArray()))
fun unpackBox(packed: String?): PlayBox? = packed?.takeIf { it.startsWith(PLAYS_MARK) }?.let { p -> runCatching { gunzip(kotlin.io.encoding.Base64.decode(p.removePrefix(PLAYS_MARK))).decodeToString() }.getOrNull() }?.let(::boxOf)
/** Made of what is in it, not of how it was packed: that differs from one system to the next. */
fun playsUrl(text: String) = "plays:" + md5(text)

/** Two copies of one box as one: every play of either, the longer where both have it. */
fun boxesAsOne(a: PlayBox, b: PlayBox): PlayBox {
    if (a.empty) return b; if (b.empty) return a
    val plays = LinkedHashMap<Pair<Long, String>, Play>()
    for (p in a.plays + b.plays) { val k = p.at to (p.song.k + "|" + p.song.same); val was = plays[k]; if (was == null || p.heard > was.heard) plays[k] = p }
    val undated = LinkedHashMap<String, Undated>()
    for (u in a.undated + b.undated) { val was = undated[u.song.same]; if (was == null || u.plays > was.plays) undated[u.song.same] = u }
    return PlayBox(plays.values.sortedBy { it.at }, (a.slots.keys + b.slots.keys).associateWith { maxOf(a.slots[it] ?: 0, b.slots[it] ?: 0) }, undated.values.toList())
}
/** [b] without the plays that began at [gone], and the time they took. */
fun boxWithout(b: PlayBox, gone: Set<Long>): PlayBox {
    val out = b.plays.filter { it.at in gone }; if (out.isEmpty()) return b
    val slots = HashMap(b.slots)
    for (p in out) { var left = p.heard; var slot = (p.at / HALF_HOUR).toInt(); var room = (HALF_HOUR - p.at % HALF_HOUR).toInt()
        // From where it began on: as it was counted, over an hour's or a half hour's turn too.
        var tries = 0
        while (left > 0 && tries++ < 48) { val has = slots[slot] ?: 0; val take = minOf(left, has, room); if (take > 0) { if (has == take) slots.remove(slot) else slots[slot] = has - take; left -= take }; slot++; room = HALF_HOUR.toInt() } }
    return b.copy(plays = b.plays.filter { it.at !in gone }, slots = slots)
}
/** [b] since [ms] alone. */
fun boxSince(b: PlayBox, ms: Long) = PlayBox(b.plays.filter { it.at * 1000 > ms }, b.slots.filterKeys { (it + 1) * HALF_HOUR * 1000 > ms }, emptyList())

const val PLAYS_KIND = "SLPlays"
const val PLAYS_INDEX = "plays.json"
private const val CLEARED = "clear"; private const val TAKEN = "gone~"
/** Boxes from other apps: one of Musicolet's counts, one of ListenBrainz's for each month. */
const val MUSICOLET_BOX = "mc"; const val LB_BOX = "lb~"
fun importedBox(box: String) = box == MUSICOLET_BOX || box.startsWith(LB_BOX)
fun playsFile(key: String) = "plays-" + key.replace('|', '-').filter { it.isLetterOrDigit() || it in "-~_" } + ".txt"

/** [at]: each box's address as the others were told it, by "profile|box". [gone]: plays taken away, "box@second", by "profile|device". [cleared]: when a profile's statistics were. [open]: the box being written, not told yet. */
@Serializable private data class PlaysKept(val at: Map<String, String> = emptyMap(), val gone: Map<String, List<String>> = emptyMap(), val cleared: Map<String, Long> = emptyMap(), val open: String? = null)

class Plays(private val store: Store, private val platform: Platform) {
    private var kept = PlaysKept()
    private val gate = Mutex()
    private var loaded = false
    /** Goes up as what is here changes: what shows it reads it again. */
    var version by mutableIntStateOf(0); private set
    private var read: Pair<String, Map<String, PlayBox>>? = null

    private class Live(val profile: String, val box: String) { var plays = emptyList<Play>(); val slots = HashMap<Int, Long>(); val key get() = "$profile|$box"
        /** What was heard and not told yet. */ var untold = 0L; var unkept = 0L }
    private class Cur(val song: Song, val at: Long) { var ms = 0L; var counted = false; var over = false; /** Its length as the player came to know it, and its picture. */ var now = playSong(song) }
    private var live: Live? = null
    private var cur: Cur? = null
    private fun whole(l: Live): PlayBox { val c = cur?.takeIf { it.counted }
        return PlayBox(if (c == null) l.plays else l.plays + Play(c.at, c.now, (c.ms / 1000).toInt()), l.slots.mapValues { (it.value / 1000).toInt() }.filterValues { it > 0 }) }
    private fun week(ms: Long) = ms / 1000 / PLAYS_WEEK
    private val here get() = store.ownHere()
    private fun mine(box: String) = box.startsWith("$here~")

    // Counting

    private fun liveNow(): Live {
        val box = "$here~${week(platform.now())}"; val who = store.profile.id
        live?.let { if (it.profile == who && it.box == box) return it; settle(it) }
        val l = Live(who, box); live = l
        // What this week has already, kept before the app was closed.
        store.scope.launch { ready(); gate.withLock { val had = boxAt(l.key) ?: return@withLock; if (live === l) fold(l, had) } }
        return l
    }
    private fun fold(l: Live, had: PlayBox) {
        val c = cur?.takeIf { it.counted }
        val one = boxesAsOne(PlayBox(l.plays), PlayBox(had.plays.filter { c == null || it.at != c.at }))
        l.plays = one.plays
        for ((s, sec) in had.slots) l.slots[s] = maxOf(l.slots[s] ?: 0, sec * 1000L)
        version++
    }
    /** The song before is over: what was heard of it is among the plays. */
    private fun finish() { val c = cur ?: return; val l = live; if (c.counted && l != null) l.plays = l.plays + Play(c.at, c.now, (c.ms / 1000).toInt()); cur = null }
    /** What is counted for [l] is kept and told, as another box takes its place. */
    private fun settle(l: Live) { finish(); val b = whole(l); live = null; if (!b.empty) store.scope.launch { ready(); gate.withLock { keep(l.key, joined(l.key, b), tell = true) } } }
    /** With what its file has: what was heard before it could be read isn't written over it. */
    private suspend fun joined(key: String, b: PlayBox) = boxAt(key)?.let { boxesAsOne(it, b) }?.let { boxWithout(it, goneOf(key)) } ?: b
    private val counts get() = store.prefs.history && store.space == null

    /** [s] begins. */
    fun started(s: Song) { finish(); if (!counts) return; liveNow(); cur = Cur(s, platform.now() / 1000) }
    /** Nothing that counts plays now (an audiobook, a file opened from another app). */
    fun other() { finish() }
    /** [ms] more of sound, [now] playing: as the player has it by now, [length] long, at [rate]. 0 as it pauses or stops. */
    fun heard(ms: Long, now: Song?, length: Long, rate: Float) {
        if (!counts || now == null) { if (live != null) { finish(); live?.let(::settle) }; return }
        var c = cur?.takeIf { it.song.key == now.key || it.song.title == now.title } ?: return
        var l = live ?: return
        // Another profile's from here on, or a station that goes on over the week's end: the rest of it is time, not one more play.
        if (l.profile != store.profile.id || now.live && l.box != "$here~${week(platform.now())}") { l = liveNow(); c = Cur(now, platform.now() / 1000).also { it.over = true }; cur = c }
        if (ms > 0) {
            val slot = (platform.now() / 1000 / HALF_HOUR).toInt(); l.slots[slot] = (l.slots[slot] ?: 0) + ms; l.untold += ms; l.unkept += ms
            c.ms += ms
            if (!now.live && !c.over) {
                val long = now.ms.takeIf { it > 0 } ?: length
                if (!c.counted && playNeeds(long)?.let { c.ms * rate.coerceIn(.25f, 4f) >= it } == true) { c.counted = true; c.now = playSong(now, long); version++ }
                else if (c.counted && (c.now.p != now.art || c.now.b != now.album)) c.now = playSong(now, long)
            }
        }
        val stops = ms == 0L
        if (l.untold >= 10 * 60_000L || stops && l.untold >= 60_000L) write(l, true) else if (l.unkept >= 60_000L || stops && l.unkept > 0) write(l, false)
    }
    private fun write(l: Live, tell: Boolean) { val b = whole(l); l.unkept = 0; if (tell) l.untold = 0
        store.scope.launch { ready(); gate.withLock { keep(l.key, if (live === l) whole(l) else joined(l.key, b), tell) }; version++ } }

    // Keeping

    private suspend fun index() = withContext(Dispatchers.Default) { platform.write(PLAYS_INDEX, packing.encodeToString(kept)) }
    private suspend fun boxAt(key: String): PlayBox? = withContext(Dispatchers.Default) { unpackBox(platform.read(playsFile(key))) }
    private fun entry(key: String) = "$PLAYS_KIND|$key"
    private fun goneOf(key: String): Set<Long> { val p = key.substringBefore('|'); val box = key.substringAfter('|')
        return kept.gone.filterKeys { it.substringBefore('|') == p }.values.flatMap { l -> l.filter { it.substringBeforeLast('@') == box }.mapNotNull { it.substringAfterLast('@').toLongOrNull() } }.toSet() }
    /** [b] kept as [key]'s box, and with [tell] told to the other devices. An empty one is taken away. */
    private suspend fun keep(key: String, b: PlayBox, tell: Boolean) {
        read = null
        val text = if (b.empty) "" else withContext(Dispatchers.Default) { boxText(b) }
        withContext(Dispatchers.Default) { platform.write(playsFile(key), if (text.isEmpty()) "" else packBox(text)) }
        if (!tell) { if (kept.open != key) { kept = kept.copy(open = key); index() }; return }
        val url = if (text.isEmpty()) null else playsUrl(text); val was = kept.at[key]
        kept = kept.copy(at = if (url == null) kept.at - key else kept.at + (key to url), open = kept.open.takeIf { it != key })
        index()
        if (url != was || store.sync.state.kits[entry(key)].orEmpty() != url.orEmpty()) store.sync.playsChanged(mapOf(entry(key) to url))
    }
    suspend fun ready() {
        if (loaded) return
        gate.withLock {
            if (loaded) return
            kept = withContext(Dispatchers.Default) { platform.read(PLAYS_INDEX)?.takeIf { it.isNotBlank() }?.let { runCatching { packing.decodeFromString<PlaysKept>(it) }.getOrNull() } } ?: PlaysKept()
            loaded = true
            // Written as the app was closed, and the others weren't told.
            kept.open?.takeIf { it != live?.key }?.let { k -> val b = boxAt(k); if (b != null) keep(k, b, tell = true) else { kept = kept.copy(open = null); index() } }
        }
    }

    // Reading

    /** All of [profile]'s boxes, by their names, without what was taken away. */
    suspend fun of(profile: String): Map<String, PlayBox> { ready(); return gate.withLock {
        val l = live?.takeIf { it.profile == profile }
        val rest = read?.takeIf { it.first == profile }?.second ?: withContext(Dispatchers.Default) {
            (kept.at.keys + listOfNotNull(kept.open)).filter { it.substringBefore('|') == profile }.mapNotNull { k -> unpackBox(platform.read(playsFile(k)))?.let { k.substringAfter('|') to boxWithout(it, goneOf(k)) } }.toMap()
        }.also { read = profile to it }
        if (l == null) rest else rest + (l.box to whole(l).let { b -> rest[l.box]?.let { boxesAsOne(it, b) } ?: b })
    } }
    /** What was read to be shown isn't kept in memory past its page. */
    fun put() { read = null }
    fun has(profile: String) = kept.at.keys.any { it.substringBefore('|') == profile } || live?.profile == profile && live?.let { !whole(it).empty } == true
    fun hasImported(profile: String) = kept.at.keys.any { it.substringBefore('|') == profile && importedBox(it.substringAfter('|')) }

    // Taking away

    /** One play taken away, on every device. */
    suspend fun remove(profile: String, box: String, at: Long) { ready(); gate.withLock {
        val key = "$profile|$box"; val by = "$profile|$here"
        kept = kept.copy(gone = kept.gone + (by to (kept.gone[by].orEmpty() + "$box@$at").distinct())); index()
        store.sync.playsChanged(mapOf("$PLAYS_KIND|$profile|$TAKEN$here" to goneText(by)))
        if (mine(box) || importedBox(box)) without(key, setOf(at))
        read = null
    }; version++ }
    private fun goneText(by: String) = JsonArray(kept.gone[by].orEmpty().map { JsonPrimitive(it) }).toString()
    private suspend fun without(key: String, at: Set<Long>) {
        val l = live?.takeIf { it.key == key }
        if (l != null && cur?.let { it.counted && it.at in at } == true) { l.plays = whole(l).plays; cur = null }
        val b = l?.let(::whole) ?: boxAt(key) ?: return; val now = boxWithout(b, at); if (now == b) return
        l?.let { set(it, now) }
        keep(key, now, tell = true)
    }
    private fun set(l: Live, b: PlayBox) { l.plays = b.plays; l.slots.clear(); b.slots.forEach { (s, sec) -> l.slots[s] = sec * 1000L } }
    /** All of a profile's statistics taken away, on every device; with [imported] only what came from other apps. */
    suspend fun clear(profile: String, imported: Boolean = false) { ready(); gate.withLock {
        val now = platform.now()
        val keys = kept.at.keys.filter { it.substringBefore('|') == profile && (!imported || importedBox(it.substringAfter('|'))) } + listOfNotNull(kept.open?.takeIf { !imported && it.substringBefore('|') == profile })
        if (!imported) { live?.takeIf { it.profile == profile }?.let { it.plays = emptyList(); it.slots.clear(); it.unkept = 0; it.untold = 0 }; cur = null }
        withContext(Dispatchers.Default) { keys.forEach { platform.write(playsFile(it), "") } }
        val stamp = if (imported) emptyMap() else mapOf(profile to now)
        kept = kept.copy(at = kept.at - keys.toSet(), cleared = kept.cleared + stamp, open = kept.open.takeIf { it !in keys }); index(); read = null
        store.sync.playsChanged(keys.associate { entry(it) to null } + stamp.map { (p, t) -> "$PLAYS_KIND|$p|$CLEARED" to "$t" })
    }; version++ }
    /** A profile taken away takes its statistics with it. */
    suspend fun drop(profile: String) { ready(); gate.withLock {
        if (live?.profile == profile) { live = null; cur = null }
        val keys = (kept.at.keys + listOfNotNull(kept.open)).filter { it.substringBefore('|') == profile }; val told = entries().keys.filter { it.split('|').getOrNull(1) == profile }
        withContext(Dispatchers.Default) { keys.forEach { platform.write(playsFile(it), "") } }
        kept = kept.copy(at = kept.at - keys.toSet(), gone = kept.gone.filterKeys { it.substringBefore('|') != profile }, cleared = kept.cleared - profile, open = kept.open.takeIf { it !in keys }); index(); read = null
        store.sync.playsChanged(told.associateWith { null })
    } }

    /** What came from another app, in the place of what came from it before: boxes whose names begin with [of]. */
    suspend fun bring(profile: String, of: String, boxes: Map<String, PlayBox>) { ready(); gate.withLock {
        for ((box, b) in boxes) { val key = "$profile|$box"; keep(key, boxWithout(b, goneOf(key)), tell = true) }
        for (key in kept.at.keys.filter { it.startsWith("$profile|$of") && it.substringAfter('|') !in boxes }) keep(key, PlayBox(), tell = true)
    }; version++ }

    // Sync and backup

    fun entries(): Map<String, String> { val ids = store.profiles.mapTo(HashSet()) { it.id }; fun on(k: String) = k.substringBefore('|') in ids
        return kept.at.filterKeys(::on).mapKeys { entry(it.key) } + kept.gone.filterKeys(::on).keys.associate { k -> "$PLAYS_KIND|${k.substringBefore('|')}|$TAKEN${k.substringAfter('|')}" to goneText(k) } +
            kept.cleared.filterKeys(::on).entries.associate { (p, t) -> "$PLAYS_KIND|$p|$CLEARED" to "$t" } }
    /** The boxes' texts, which go in pieces: by address, the file each is in. */
    fun files(): Map<String, String> = kept.at.entries.associate { (k, url) -> url to playsFile(k) }

    suspend fun take(want: Map<String, String>, pieced: suspend (String) -> String?) {
        val these = want.filterKeys { it.startsWith("$PLAYS_KIND|") }; if (these.isEmpty()) return
        ready()
        val ids = store.profiles.mapTo(HashSet()) { it.id }; var changed = false
        fun part(id: String) = id.split('|', limit = 3).let { if (it.size == 3 && it[1] in ids) it[1] to it[2] else null }
        gate.withLock {
            for ((id, v) in these) { val (p, what) = part(id) ?: continue; if (what != CLEARED) continue
                val t = v.toLongOrNull() ?: continue; if (t <= (kept.cleared[p] ?: 0)) continue
                // Cleared on another device: what this one heard before then goes, told or not.
                kept = kept.copy(cleared = kept.cleared + (p to t))
                for (key in (kept.at.keys + listOfNotNull(kept.open, live?.key)).filter { it.substringBefore('|') == p && mine(it.substringAfter('|')) }) {
                    val l = live?.takeIf { it.key == key }; if (l != null && (cur?.at ?: 0) * 1000 <= t) cur?.let { it.counted = false; it.ms = 0 }
                    val b = l?.let(::whole) ?: boxAt(key) ?: continue; val now = boxSince(b, t); l?.let { set(it, now) }; keep(key, now, tell = true)
                }
                index(); changed = true
            }
            for ((id, v) in these) { val (p, what) = part(id) ?: continue; if (!what.startsWith(TAKEN) || what == "$TAKEN$here") continue
                val by = "$p|${what.removePrefix(TAKEN)}"
                val all = runCatching { Json.parseToJsonElement(v).jsonArray.map { it.jsonPrimitive.content } }.getOrNull() ?: continue
                val new = all - kept.gone[by].orEmpty().toSet(); if (new.isEmpty()) continue
                kept = kept.copy(gone = kept.gone + (by to all)); index(); changed = true
                // Each device takes them out of its own.
                for ((box, those) in new.groupBy({ it.substringBeforeLast('@') }, { it.substringAfterLast('@').toLongOrNull() })) if (mine(box)) without("$p|$box", those.filterNotNull().toSet())
            }
            for (id in these.keys) { val (p, box) = part(id) ?: continue; if (box == CLEARED || box.startsWith(TAKEN)) continue
                val key = "$p|$box"; val v = store.sync.state.kits[id] ?: continue; val had = kept.at[key]; if (v == had.orEmpty()) continue
                val l = live?.takeIf { it.key == key }
                if (v.isEmpty()) {
                    val b = if (mine(box)) l?.let(::whole) ?: boxAt(key) else null
                    if (b != null && !b.empty) keep(key, b, tell = true) else if (had != null) { withContext(Dispatchers.Default) { platform.write(playsFile(key), "") }; kept = kept.copy(at = kept.at - key); index(); store.sync.fileLeft(had) }
                    changed = true; continue
                }
                if (!v.startsWith("plays:")) continue
                val text = pieced(v) ?: continue; val b = unpackBox(text) ?: continue
                if (mine(box)) {
                    // Put back from a backup on another device: what both have.
                    val one = boxWithout(boxesAsOne(l?.let(::whole) ?: boxAt(key) ?: PlayBox(), b), goneOf(key)); val c = cur
                    l?.let { set(it, if (c?.counted == true) one.copy(plays = one.plays.filter { p2 -> p2.at != c.at }) else one) }
                    keep(key, one, tell = true)
                } else {
                    withContext(Dispatchers.Default) { platform.write(playsFile(key), text) }
                    kept = kept.copy(at = kept.at + (key to v)); index(); had?.let { store.sync.fileLeft(it) }
                }
                changed = true
            }
            if (changed) read = null
        }
        if (changed) version++
    }

    suspend fun backup(): Map<String, String> { ready(); return gate.withLock {
        live?.let { l -> val b = whole(l); if (!b.empty) keep(l.key, b, tell = true) }
        if (kept.at.isEmpty()) emptyMap() else withContext(Dispatchers.Default) { kept.at.keys.mapNotNull { k -> platform.read(playsFile(k))?.takeIf { it.isNotEmpty() }?.let { playsFile(k) to it } }.toMap() } + (PLAYS_INDEX to packing.encodeToString(kept))
    } }
    /** A backup's are added to what is here. */
    suspend fun restore(files: Map<String, String>, profiles: Set<String>) {
        val was = files[PLAYS_INDEX]?.let { runCatching { packing.decodeFromString<PlaysKept>(it) }.getOrNull() } ?: return
        ready(); gate.withLock { for (key in was.at.keys) { if (key.substringBefore('|') !in profiles) continue
            val b = unpackBox(files[playsFile(key)]) ?: continue; val l = live?.takeIf { it.key == key }
            val one = boxWithout(boxesAsOne(l?.let(::whole) ?: boxAt(key) ?: PlayBox(), b), goneOf(key)); val c = cur
            l?.let { set(it, if (c?.counted == true) one.copy(plays = one.plays.filter { it.at != c.at }) else one) }
            keep(key, one, tell = true)
        } }
        version++
    }
}

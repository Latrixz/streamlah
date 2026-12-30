package com.streamlah

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/*
 * The person's own files (books, songs) from one of their devices to another, over their own Wi-Fi: never through a server.
 * A device that has such files opens a small door on its network while Streamlah is open there, and says where it is in an entry of
 * sync, sealed as everything there is. Another asks it for a file, piece by piece; what is asked and what is given is sealed with a
 * key only the devices of the same sync have, so nobody else on the network gets anything from it, nor reads what passes.
 */

/** What a device said of itself: where its door is ("192.168.1.5:47123"), its name, and the books whose files it has. */
class Holder(val device: String, val name: String, val address: String?, val books: Set<String>)

/** A kind of file handed over. */
enum class Hands(val letter: String) { Book("b"), Song("s"), Cover("c"), Art("a") }

/** A file that is on another device which can't be reached now: its name. */
class AwayError(val device: String, message: String) : Exception(message)

const val HOLD = "SLHold|"
private const val PIECE = 1 shl 20
/** The door's own place, tried first each time: the address stays the same, so sync has nothing new to tell the others. */
private const val DOOR_AT = 47123

class Nearby(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    private var door: Door? = null
    private var at: String? = null
    private var job: Job? = null
    /** How far each file being fetched is, by its id. */
    val fetching = mutableStateMapOf<String, Float>()
    /** Whether each device answered when last asked, by its id; not there while it wasn't. */
    val reached = mutableStateMapOf<String, Boolean>()
    private val locks = HashMap<String, Mutex>()

    private fun key(code: String) = hexBytes(sha256("streamlah-files-key|$code"))
    private val code get() = store.sync.state.code
    val on get() = store.sync.on

    /** Whether there is anything here to give. */
    private fun has() = store.ownBooks.held().isNotEmpty() || store.ownSongs.songs.isNotEmpty()

    /** Kept open while the app runs and there is something to give, on the network it is on now; looked at again now and then. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { while (true) { try { settle() } catch (e: CancellationException) { throw e } catch (_: Throwable) { }; delay(30_000) } }
    }
    private val settling = Mutex()
    suspend fun settle() = settling.withLock {
        val here = if (on && has()) withContext(Dispatchers.Default) { platform.lanAddress() } else null
        if (here != at || door?.alive != true && here != null) {
            door?.close(); door = null; at = here
            if (here != null) door = withContext(Dispatchers.Default) { platform.openFilesDoor(DOOR_AT, ::knocked) ?: platform.openFilesDoor(0, ::knocked) }
        }
        tell()
    }
    /** What this device says of itself, where that is anything new. */
    private fun tell() {
        if (!on || store.sync.state.device.isEmpty()) return
        val id = HOLD + store.sync.state.device; val was = store.sync.state.kits[id].orEmpty()
        if (!has()) { if (was.isNotEmpty()) store.sync.friendsChanged(mapOf(id to was), emptyMap()); return }
        // Without a network for the moment: what was said stands.
        val address = door?.address ?: runCatching { Json.parseToJsonElement(was).jsonObject["a"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        val now = buildJsonObject { put("n", nameHere()); if (address != null) put("a", address); put("b", JsonArray(store.ownBooks.held().sorted().map(::JsonPrimitive))) }.toString()
        if (now != was) store.sync.friendsChanged(mapOf(id to was), mapOf(id to now))
    }
    private fun nameHere() = store.prefs.deviceNames[store.sync.state.device] ?: platform.deviceName

    /** The other devices that said they have files. */
    fun holders(): List<Holder> = store.sync.state.kits.entries.filter { it.key.startsWith(HOLD) && it.value.isNotEmpty() && it.key.removePrefix(HOLD) != store.sync.state.device }.mapNotNull { (k, v) ->
        val o = runCatching { Json.parseToJsonElement(v).jsonObject }.getOrNull() ?: return@mapNotNull null
        val device = k.removePrefix(HOLD)
        Holder(device, store.prefs.deviceNames[device] ?: (o["n"] as? JsonPrimitive)?.contentOrNull ?: tr("Another device"), (o["a"] as? JsonPrimitive)?.contentOrNull?.takeIf(::ofHome),
            (o["b"] as? JsonArray).orEmpty().mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.contentOrNull })
    }
    fun nameOf(device: String) = holders().firstOrNull { it.device == device }?.name ?: store.prefs.deviceNames[device] ?: tr("Another device")

    // Giving

    /** What one of the person's devices asks for, answered; null for anyone else. */
    internal suspend fun knocked(said: String): ByteArray? {
        val k = key(code ?: return null)
        val o = unsealWith(k, said)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
        val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return null
        val from = (o["at"] as? JsonPrimitive)?.longOrNull ?: 0L
        val path = when (o["k"]?.jsonPrimitive?.contentOrNull) {
            Hands.Book.letter -> store.ownBooks.fileOf(id)
            Hands.Cover.letter -> store.ownBooks.coverOf(id)
            Hands.Song.letter -> store.ownSongs.pathOf(id)
            Hands.Art.letter -> return store.ownSongs.artHere(id)?.takeIf { it.size <= 4 shl 20 }?.let { b -> sealBytes(k, size(b.size.toLong()) + b) }
            else -> null
        }
        // Not here (any more): said, so another device is asked instead.
        if (path == null || !platform.fileThere(path)) return sealBytes(k, size(-1))
        return withContext(Dispatchers.Default) { platform.readingAt(path) { f ->
            val b = ByteArray(minOf(PIECE.toLong(), maxOf(0, f.size - from)).toInt()); var got = 0
            while (got < b.size) { val part = ByteArray(b.size - got); val r = f.read(from + got, part, part.size); if (r <= 0) break; part.copyInto(b, got, 0, r); got += r }
            sealBytes(k, size(f.size) + if (got == b.size) b else b.copyOf(got))
        } }
    }
    private fun size(n: Long) = ByteArray(8) { (n shr (56 - 8 * it)).toByte() }

    // Taking

    /** A piece of a file at [address]: how long the whole is (-1 where it isn't there), and the piece; null where nobody answers. */
    private suspend fun ask(address: String, what: Hands, id: String, from: Long, wait: Long): Pair<Long, ByteArray>? {
        val k = key(code ?: return null)
        val body = sealWith(k, buildJsonObject { put("k", what.letter); put("id", id); put("at", from) }.toString())
        val a = withTimeoutOrNull(wait) { try { platform.send("http://$address/", mapOf("Content-Type" to "text/plain"), body) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } ?: return null
        val b = (if (a.ok) withContext(Dispatchers.Default) { unsealBytes(k, a.bytes) } else null)?.takeIf { it.size >= 8 } ?: return null
        var n = 0L; for (i in 0 until 8) n = (n shl 8) or (b[i].toLong() and 0xff)
        return n to b.copyOfRange(8, b.size)
    }

    /** Each device that has files asked whether it is there, all at once. */
    suspend fun lookAround() = coroutineScope { for (h in holders()) launch { reached[h.device] = h.address?.let { ask(it, Hands.Cover, "", 0, 3_000) } != null } }

    /** A small thing (a cover, a song's picture), from the first device that has it. */
    suspend fun small(what: Hands, id: String, of: Collection<Holder>): ByteArray? {
        for (h in of) { val (n, b) = ask(h.address ?: continue, what, id, 0, 4_000) ?: continue; if (n in 1..PIECE.toLong() && n == b.size.toLong()) return b }
        return null
    }

    /**
     * The file [id], kept at [path], from the first of [of] that can be reached; what had come before it was cut off is gone on from.
     * [whole] says whether what came is that file. Where none is reached, an [AwayError] with [away]'s words for the device it is on.
     */
    suspend fun fetch(what: Hands, id: String, path: String, of: List<Holder>, away: (String) -> String, whole: suspend (String) -> Boolean = { true }) {
        val lock = locks.getOrPut(id) { Mutex() }
        lock.withLock {
            if (platform.fileThere(path)) return
            // The others may have moved to another address since sync was last heard.
            var from: Holder? = null; var first: Pair<Long, ByteArray>? = null
            val part = "$path.part"
            suspend fun find(all: List<Holder>) { for (h in all) { val got = platform.fileSize(part).coerceAtLeast(0); val a = ask(h.address ?: continue, what, id, got, 5_000) ?: continue; if (a.first > 0) { from = h; first = a; reached[h.device] = true; return } } }
            find(of)
            if (from == null && on) { val was = of.map { it.address }; try { withTimeoutOrNull(8_000) { store.sync.run() } } catch (e: CancellationException) { throw e } catch (_: Throwable) { }; find(holders().filter { h -> of.any { it.device == h.device } && h.address !in was }) }
            if (from == null) for (h in of) reached[h.device] = false
            val h = from ?: throw AwayError(of.firstOrNull()?.device.orEmpty(), away(of.firstOrNull()?.name ?: tr("Another device")))
            try {
                fetching[id] = 0f
                var piece = first!!; val total = piece.first; var got = withContext(Dispatchers.Default) { platform.fileSize(part) }.coerceAtLeast(0)
                if (got > total) { platform.delete(part); got = 0; piece = ask(h.address!!, what, id, 0, 20_000) ?: throw AwayError(h.device, away(h.name)) }
                if (!platform.roomFor(path, total - got)) throw MusicError(tr("There isn't enough room on this device"))
                while (got < total) {
                    if (piece.second.isEmpty()) throw AwayError(h.device, away(h.name))
                    withContext(Dispatchers.Default) { platform.appendBytes(part, piece.second) }
                    got += piece.second.size; fetching[id] = got.toFloat() / total
                    if (got < total) piece = ask(h.address!!, what, id, got, 20_000)?.takeIf { it.first == total } ?: throw AwayError(h.device, away(h.name))
                }
                if (!withContext(Dispatchers.Default) { whole(part) }) { platform.delete(part); throw AwayError(h.device, away(h.name)) }
                if (!platform.moveFile(part, path)) throw MusicError(tr("It couldn't be kept on this device"))
            } finally { fetching.remove(id) }
        }
    }

    companion object {
        /** An address of a home's own network: nothing else is ever asked for the person's files. */
        fun ofHome(a: String): Boolean {
            val m = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})$").matchEntire(a) ?: return false
            val (x, y) = m.groupValues.drop(1).map { it.toInt() }
            return x == 10 || x == 192 && y == 168 || x == 172 && y in 16..31 || x == 169 && y == 254
        }
    }
}

/** Whether [bytes] more fit where the file [path] goes: asked of its folder (a computer makes what it is asked of). So where it can't be told. */
fun Platform.roomFor(path: String, bytes: Long): Boolean = freeBytes(path.replace('\\', '/').substringBeforeLast('/')).let { it < 0 || it > bytes }

/** How large a file is; 0 where there is none. */
suspend fun Platform.fileSize(path: String): Long = if (fileThere(path)) readingAt(path) { it.size } ?: 0L else 0L

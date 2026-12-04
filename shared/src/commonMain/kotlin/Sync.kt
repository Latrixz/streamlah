package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

const val SYNC_SERVER = "https://skystream-sync.airroom.workers.dev"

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
)
@Serializable data class SyncDevice(val id: String, val name: String, val lastSeen: Long)
/** What came from other devices, for one profile. */
/** Collections that came: their names (null is deleted) and the titles in and out of them (null is out), by collection. */
class Lists { val names = LinkedHashMap<String, String?>(); val items = LinkedHashMap<String, LinkedHashMap<String, Title?>>() }
/** StreamLah's own collections ride with the sealed keys: SkyStream Dev passes over keys it doesn't know, and the server takes no new kind. */
fun listKey(profile: String, id: String) = "SLc|$profile|$id"
fun itemKey(profile: String, id: String, t: Title) = "SLi|$profile|$id|" + md5(t.key)
class Arrived {
    val history = LinkedHashMap<String, JsonObject?>(); val library = LinkedHashMap<String, JsonObject?>(); val marks = ArrayList<JsonObject>()
    /** Manga, StreamLah's own, by md5 of its title's key: where it was read to, in My list, and its chapters' marks. */
    val readings = LinkedHashMap<String, Progress?>(); val books = LinkedHashMap<String, Title?>(); val pages = LinkedHashMap<String, Map<String, Float>>()
}
/** A manga's place, its being in My list, and its chapters read: entries of StreamLah's own, which SkyStream Dev passes over. */
fun readKey(profile: String, t: Title) = "SLh|$profile|" + md5(t.key)
fun bookKey(profile: String, t: Title) = "SLb|$profile|" + md5(t.key)
fun pagesKey(profile: String, key: String) = "SLm|$profile|" + md5(key)
private val reads get() = MangaParts.KIND

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** Keep watching, My list, profiles and keys, the same on every device with the code. */
class Sync(private val store: Store, private val server: String = SYNC_SERVER) {
    private val platform get() = store.platform
    var state by mutableStateOf(SyncState()); private set
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    val on get() = state.code != null
    private val one = Mutex()
    private val saving = Mutex()

    suspend fun start() {
        state = withContext(Dispatchers.Default) { platform.read("sync.json")?.let { runCatching { json.decodeFromString<SyncState>(it) }.getOrNull() } ?: SyncState() }
    }
    private fun set(s: SyncState) { state = s; store.scope.launch { saving.withLock { val now = state; withContext(Dispatchers.Default) { platform.write("sync.json", json.encodeToString(now)) } } } }
    private fun names() = SourceNames(store.saved.installed, state.names)

    // Changes made here

    private fun put(id: String, data: JsonObject?, at: Long = platform.now()) = put(mapOf(id to Out(at, data)))
    private fun put(all: Map<String, Out>) {
        if (all.isEmpty()) return
        val s = state
        set(s.copy(at = s.at + all.mapValues { it.value.at }, pending = s.pending + all, raw = s.raw - all.keys + all.mapNotNull { (id, o) -> o.data?.takeIf { keeps(id) }?.let { id to it } }, done = s.done - all.keys))
    }
    private fun keeps(id: String) = (id.startsWith("h|") || id.startsWith("b|")) && !split(id.substring(2)).second.startsWith("EP_")
    /** What is new in [now] goes out. What is missing is not taken for removed: the list is only so long. */
    fun noticed(old: Saved, now: Saved) {
        if (!on) return
        val pre = prefix(now.profile)
        if (old.profile == now.profile) {
            val n by lazy { names() }
            if (old.history !== now.history) { val had = old.history.toHashSet(); for (p in now.history) if (p !in had && p.title.type == reads) put(mapOf("k|" + readKey(now.profile, p.title) to Out(p.at.coerceAtLeast(1), sealed(json.encodeToString(Progress.serializer(), p))))) else if (p !in had) { val id = "h|$pre${syncKey(p.title.url)}"; form(p, state.raw[id], n)?.let { put(id, it) } } }
            if (old.library !== now.library) { val had = old.library.map { it.key }.toHashSet(); for (t in now.library) if (t.key !in had && t.type == reads) put("k|" + bookKey(now.profile, t), sealed(json.encodeToString(Title.serializer(), t))) else if (t.key !in had) { val id = "b|$pre${syncKey(t.url)}"; form(t, state.raw[id], n)?.let { put(id, it) } } }
            if (old.marks !== now.marks) for ((key, m) in now.marks) if (old.marks[key] != m && store.source(key.substringBefore('|'))?.manga != null) put("k|" + pagesKey(now.profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString())) else if (old.marks[key] != m) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, platform.now())?.let { put("h|$pre${marksKey(url)}", it) } } }
        }
        if (old.profiles !== now.profiles) { val had = old.profiles.associateBy { it.id }; for (p in now.profiles) if (had[p.id] != p && (had[p.id]?.updatedAt ?: 0) != p.updatedAt) put("p|${p.id}", form(p), p.updatedAt) }
        if (old.profile == now.profile && old.collections !== now.collections) lists(now.profile, old.collections, now.collections)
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
    private fun sealedKeys(k: Keys) = mapOf("tmdb_api_key" to k.tmdb, "player_os_key" to k.osKey, "player_subdl_key" to k.subdl, "player_ss_key" to k.subsource)
    private fun sealed(v: String) = buildJsonObject { put("v", seal(state.code!!, v)) }
    /** One episode's place, as SkyStream Dev keeps it. */
    fun episode(p: Progress) {
        if (!on || p.number == null) return
        val o = form(p, null, names()) ?: return
        put("h|${prefix(store.saved.profile)}EP_${syncKey(token(p.data))}", o)
    }
    /** Seen to the end: the others hear it, and here it doesn't come back by itself. */
    fun ended(p: Progress) {
        if (!on) return
        val id = "h|${prefix(store.saved.profile)}${syncKey(p.title.url)}"
        form(p, state.raw[id], names())?.let { put(id, it); set(state.copy(done = state.done + id)) }
    }
    fun gone(kind: String, t: Title) {
        if (!on) return
        if (t.type == reads) put("k|" + (if (kind == "h") readKey(store.saved.profile, t) else bookKey(store.saved.profile, t)), null)
        else put("$kind|${prefix(store.saved.profile)}${syncKey(t.url)}", null)
    }
    fun profileGone(id: String) { if (on) put("p|$id", null) }
    /** Every episode's place in the profile in use. */
    fun placesGone() { if (on) { val pre = "h|${prefix(store.saved.profile)}EP_"; val now = platform.now(); put(state.at.keys.filter { it.startsWith(pre) }.associateWith { Out(now) }) } }

    // Sending and taking

    private fun headers(code: String) = mapOf("authorization" to "Bearer $code", "x-device-id" to state.device, "x-device-name" to enc(platform.deviceName))
    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
    private fun dec(x: String): String { val out = ArrayList<Byte>(); var i = 0; while (i < x.length) { val h = if (x[i] == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null; if (h != null) { out += h.toByte(); i += 3 } else { out += x[i].toString().encodeToByteArray().toList(); i++ } }; return out.toByteArray().decodeToString() }
    private suspend fun ask(path: String, code: String, body: String? = null) = withTimeout(20_000) { platform.send(server + path, headers(code), body) }

    /** Sends what changed here, then takes what changed elsewhere. */
    suspend fun run() {
        if (!on || one.isLocked) return
        one.withLock {
            busy = true
            try { push(); pull(); set(state.copy(lastAt = platform.now())); error = null }
            catch (e: TimeoutCancellationException) { error = tr("The server didn't answer") }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = if (e is EngineError) e.message else if (e.message?.contains("resolve host") == true) tr("There is no connection") else tr("The server can't be reached") }
            finally { busy = false }
        }
    }
    private suspend fun push() {
        while (true) {
            val code = state.code ?: return
            val batch = state.pending.entries.take(300).associate { it.key to it.value }
            if (batch.isEmpty()) return
            val body = withContext(Dispatchers.Default) { buildJsonObject { put("entries", buildJsonArray { for ((id, o) in batch) add(buildJsonObject { put("kind", id.substringBefore('|')); put("key", id.substringAfter('|')); put("updatedAt", o.at); put("deleted", o.data == null); o.data?.let { put("data", it) } }) }) }.toString() }
            val a = ask("/v1/push", code, body)
            if (a.code == 404) { stop(); throw EngineError(tr("That sync isn't there any more")) }
            if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
            // Changed again on its way: it goes once more.
            set(state.copy(pending = state.pending.filter { (id, o) -> batch[id] != o }))
        }
    }
    private suspend fun pull() {
        val code = state.code ?: return
        val a = ask("/v1/changes?since=${state.cursor}", code)
        if (a.code == 404) { stop(); throw EngineError(tr("That sync isn't there any more")) }
        if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
        val o = withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject }
        val seq = o.long("seq") ?: return
        if (state.code != code) return
        val at = HashMap(state.at); val raw = HashMap(state.raw); val learned = HashMap(state.names); val done = HashSet(state.done)
        val by = LinkedHashMap<String, Arrived>(); val profiles = LinkedHashMap<String, JsonObject?>(); var keys = store.saved.keys; val lists = LinkedHashMap<String, Lists>()
        for (e in (o["entries"] as? JsonArray).orEmpty().map { it.jsonObject }) {
            val kind = e.text("kind") ?: continue; val key = e.text("key") ?: continue; val id = "$kind|$key"
            val theirs = e.long("updatedAt") ?: 0
            if (theirs <= (at[id] ?: 0)) continue
            at[id] = theirs
            val data = (e["data"] as? JsonObject)?.takeIf { (e["deleted"] as? JsonPrimitive)?.booleanOrNull != true }
            val provider = data?.text("provider"); SourceNames.short(provider)?.let { learned[it] = provider!! }
            when (kind) {
                "h", "b" -> {
                    val (profile, own) = split(key); val to = by.getOrPut(profile) { Arrived() }
                    if (kind == "h" && own.startsWith("EP_")) { if (data != null) to.marks += data }
                    else { (if (kind == "h") to.history else to.library)[own] = data; if (data != null) raw[id] = data else raw.remove(id); done.remove(id) }
                }
                "p" -> profiles[key] = data
                "k" -> { val v = if (data == null) "" else unseal(code, data.text("v").orEmpty()) ?: continue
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
                    if (key.startsWith("SLc|") || key.startsWith("SLi|")) {
                        val p = key.split('|'); if (p.size < 3) continue
                        val l = lists.getOrPut(p[1]) { Lists() }
                        if (p[0] == "SLc") l.names[p[2]] = v.takeIf { data != null }
                        else if (p.size >= 4) l.items.getOrPut(p[2]) { LinkedHashMap() }[p[3]] = if (data == null) null else runCatching { json.decodeFromString(Title.serializer(), v) }.getOrNull() ?: continue
                        continue
                    }
                    keys = when (key) { "tmdb_api_key" -> keys.copy(tmdb = v); "player_os_key" -> keys.copy(osKey = v); "player_subdl_key" -> keys.copy(subdl = v); "player_ss_key" -> keys.copy(subsource = v); else -> keys } }
            }
        }
        val n = SourceNames(store.saved.installed, learned)
        store.arrived(profiles, by, keys, n)
        if (lists.isNotEmpty()) store.arrivedLists(lists)
        set(state.copy(cursor = seq, at = at + state.at.filter { (id, t) -> t > (at[id] ?: 0) }, raw = raw + state.pending.mapNotNull { (id, p) -> p.data?.takeIf { keeps(id) }?.let { id to it } }, names = learned, done = done))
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
        deviceId(); val code = plainCode(typed)
        if (code.length != 20) return@tried tr("A code has 20 letters and digits")
        val a = ask("/v1/changes?since=0", code)
        if (a.code == 404 || a.code == 400) tr("That code wasn't found. Check it and try again") else if (!a.ok) tr("The server answered {1}", a.code) else {
            // What the others call the sources, so that ours are called the same.
            val calls = runCatching { withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject["entries"]!!.jsonArray.mapNotNull { e -> (e.jsonObject["data"] as? JsonObject)?.text("provider")?.let { p -> SourceNames.short(p)?.let { it to p } } }.toMap() } }.getOrDefault(emptyMap())
            enable(code, calls); null
        }
    }
    private suspend fun tried(f: suspend () -> String?): String? = try { f() } catch (e: TimeoutCancellationException) { tr("The server didn't answer") } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("The server can't be reached") }
    private suspend fun enable(code: String, calls: Map<String, String> = emptyMap()) {
        set(SyncState(code = code, device = state.device, names = calls))
        val all = LinkedHashMap<String, Out>()
        fun add(id: String, data: JsonObject, at: Long) { all[id] = Out(at, data) }
        // Everything here goes up once; the newer of each stands.
        val n = names(); val s = store.saved
        fun shelf(profile: String, x: Shelf) {
            val pre = prefix(profile)
            for (p in x.history) form(p, null, n)?.let { add("h|$pre${syncKey(p.title.url)}", it, p.at.coerceAtLeast(1)) }
            for (t in x.library) form(t, null, n)?.let { add("b|$pre${syncKey(t.url)}", it, 1) }
            for (p in x.history) if (p.title.type == reads) add("k|" + readKey(profile, p.title), sealed(json.encodeToString(Progress.serializer(), p)), p.at.coerceAtLeast(1))
            for (t in x.library) if (t.type == reads) add("k|" + bookKey(profile, t), sealed(json.encodeToString(Title.serializer(), t)), 1)
            for ((key, m) in x.marks) if (store.source(key.substringBefore('|'))?.manga != null) add("k|" + pagesKey(profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString()), 1)
            for ((key, m) in x.marks) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, 1)?.let { add("h|$pre${marksKey(url)}", it, 1) } } }
        }
        shelf(s.profile, s.shelf())
        lists(s.profile, emptyList(), s.collections, all)
        for (p in store.profiles) if (p.id != s.profile) lists(p.id, emptyList(), store.shelfOf(p.id).collections, all)
        for (p in store.profiles) { if (p.id != s.profile) shelf(p.id, store.shelfOf(p.id)); add(
                // A first profile with no name or picture of its own gives way to the one the others have, whatever its colours.
                "p|${p.id}", form(p), if (p.id == MAIN && p.name.isBlank() && p.avatar == ROBOT && p.pin == null) 1 else p.updatedAt) }
        sealedKeys(s.keys).forEach { (k, v) -> if (v.isNotEmpty()) add("k|$k", sealed(v), 1) }
        put(all)
        run()
    }
    /** Stops here; what is here stays, and the other devices go on. */
    fun stop() { set(SyncState(device = state.device)); error = null }

    suspend fun devices(): List<SyncDevice> { val code = state.code ?: return emptyList(); val a = ask("/v1/devices", code); return if (!a.ok) emptyList() else runCatching { json.parseToJsonElement(a.text).jsonObject["devices"]!!.jsonArray.map { val o = it.jsonObject; SyncDevice(o.text("id")!!, dec(o.text("name")!!), o.long("lastSeen") ?: 0) } }.getOrDefault(emptyList()) }
    suspend fun forget(id: String) { state.code?.let { c -> runCatching { platform.send("$server/v1/devices/$id", headers(c), null, "DELETE") } } }
    /** A PIN to show here, for a device that syncs already. */
    suspend fun pin(): String? = runCatching { withTimeout(20_000) { platform.send("$server/v1/pair", emptyMap(), "{}") }.takeIf { it.ok }?.let { json.parseToJsonElement(it.text).jsonObject.text("pin") } }.getOrNull()
    /** True once joined, null when the PIN is over. */
    suspend fun checkPin(pin: String): Boolean? {
        val a = try { withTimeout(20_000) { platform.send("$server/v1/pair/$pin", emptyMap(), null) } } catch (e: TimeoutCancellationException) { return false } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        if (a.code == 404) return null
        val code = if (a.ok) runCatching { json.parseToJsonElement(a.text).jsonObject.text("code") }.getOrNull() else null
        return code != null && join(code) == null
    }
    /** Lets the device that shows [pin] in. */
    suspend fun approve(pin: String): Boolean { val code = state.code ?: return false; return runCatching { ask("/v1/pair/${pin.filter { it.isDigit() }}", code, "{}").ok }.getOrDefault(false) }
}

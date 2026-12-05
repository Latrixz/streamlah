package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A stream that is a torrent: its url is a magnet (or a .torrent's address), made playable only as it is chosen. */
const val TORRENT = "TORRENT"
val Stream.torrent get() = type == TORRENT

/** A torrent server running on this device (TorrServer): where it answers, and the key it was started with. */
class TorrentServer(val url: String, val token: String)

/** The services that hold torrents for their members and hand them out as plain links. */
enum class Debrid(val label: String, val id: String) { RealDebrid("Real-Debrid", "rd"), AllDebrid("AllDebrid", "ad"), TorBox("TorBox", "torbox") }

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.list() = (this as? JsonArray).orEmpty()
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonElement?.long() = (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
private fun parse(text: String): JsonElement? = runCatching { lax.parseToJsonElement(text) }.getOrNull()
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** Stremio's infoHash as a magnet: the trackers its "sources" name, and the file meant (fileIdx) as BEP 53's "so". */
fun magnetOf(hash: String, name: String?, sources: List<String>, file: Int?): String =
    "magnet:?xt=urn:btih:" + hash.lowercase() + (name?.let { "&dn=" + enc(it) } ?: "") +
        sources.filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }.distinct().joinToString("") { "&tr=" + enc(it) } +
        (file?.let { "&so=$it" } ?: "")

/** The file a magnet means, where it says ("so"). */
fun soOf(magnet: String): Int? = Regex("[?&]so=(\\d+)").find(magnet)?.groupValues?.get(1)?.toIntOrNull()
fun hashOf(magnet: String): String? = Regex("(?i)urn:btih:([a-z0-9]{32,40})").find(magnet)?.groupValues?.get(1)?.lowercase()

/** How many share it, where an add-on says ("👤 12", "Seeders: 12"): of two as good, the one more share starts sooner. */
fun seedsIn(words: String): Int = Regex("(?:👤|👥|[Ss]eed(?:er)?s?:?)\\s*(\\d+)").find(words)?.groupValues?.get(1)?.toIntOrNull() ?: 0

private val videoEnds = listOf(".mkv", ".mp4", ".avi", ".mov", ".m4v", ".ts", ".webm", ".m2ts", ".wmv")
/** One of a torrent's files, as a service or the server lists it. */
class TorrentFile(val id: String, val path: String, val bytes: Long)
/**
 * Which of a torrent's files to play: the one the add-on named, else the one at the place it gave ([index], counted in the
 * torrent's own order), else the largest video that isn't a sample.
 */
fun pickFile(files: List<TorrentFile>, name: String?, index: Int?): TorrentFile? {
    if (files.isEmpty()) return null
    name?.lowercase()?.let { n -> files.firstOrNull { it.path.lowercase().substringAfterLast('/') == n }?.let { return it } }
    index?.let { i -> files.getOrNull(i)?.takeIf { f -> videoEnds.any { f.path.lowercase().endsWith(it) } }?.let { return it } }
    val videos = files.filter { f -> videoEnds.any { f.path.lowercase().endsWith(it) } }
    return (videos.filter { "sample" !in it.path.lowercase() }.ifEmpty { videos }.ifEmpty { files }).maxByOrNull { it.bytes }
}

/** Torrents made playable: through a debrid service where there is a key for one, else through this device's own server with peers. */
class Torrents(private val platform: Platform, private val keys: () -> Keys, private val peers: () -> Boolean) {
    /** What it is doing, for the player's waiting screen. */
    var doing by mutableStateOf<String?>(null); private set
    /** The torrent the server plays now; it is let go when another begins or the player closes. */
    private var playing: String? = null

    val debrid: Pair<Debrid, String>? get() = keys().let { k -> listOf(Debrid.RealDebrid to k.rd, Debrid.AllDebrid to k.ad, Debrid.TorBox to k.torbox).firstOrNull { it.second.isNotEmpty() } }
    /** Peers are asked here: it is on, and this device runs a server. */
    val withPeers get() = peers() && platform.torrents
    /** Torrents can be played here, one way or another. */
    val can get() = debrid != null || withPeers

    /** A torrent [s] as a stream the player opens. Throws [EngineError] with what went wrong. */
    suspend fun playable(s: Stream): Stream {
        if (!s.torrent) return s
        try {
            val d = debrid
            val magnet = s.url.startsWith("magnet:")
            if (d != null && magnet) {
                doing = tr("Asking {1}", d.first.label)
                val url = try { withTimeout(45_000) { viaDebrid(d.first, d.second, s) } } catch (e: TimeoutCancellationException) { null }
                if (url != null) return s.copy(url = url, type = typeOf(url), headers = emptyMap())
                if (!withPeers) throw EngineError(tr("{1} doesn't have this one ready. Try another", d.first.label))
            }
            if (!withPeers) throw EngineError(if (platform.torrents) tr("Torrents are off. Turn them on in Settings, under Services and keys") else tr("This device plays torrents only through a debrid service"))
            doing = tr("Finding peers")
            return viaServer(s)
        } finally { doing = null }
    }

    private fun typeOf(url: String) = url.substringBefore('?').lowercase().let { if (it.endsWith(".m3u8")) "M3U8" else "VIDEO" }

    private suspend fun viaServer(s: Stream): Stream {
        val server = platform.torrentServer() ?: throw EngineError(tr("The torrent server didn't start"))
        val head = mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json")
        // It answers once it knows the torrent's files, and peers have to be found for that: longer than a request is waited for.
        // A magnet's torrent is then asked after by its hash until they are known.
        val a = try { platform.send("${server.url}/torrents", head, buildJsonObject { put("action", "add"); put("link", s.url) }.toString()) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (a != null && !a.ok) throw EngineError(tr("The torrent server couldn't open this torrent ({1})", a.code))
        var o = a?.let { parse(it.text).obj() }
        val hash = o?.get("hash").str() ?: hashOf(s.url) ?: throw EngineError(tr("The torrent server couldn't open this torrent ({1})", a?.code ?: 0))
        val until = platform.now() + 90_000
        while (o?.get("file_stats").list().isEmpty()) {
            if (platform.now() > until) { drop(server, hash); throw EngineError(tr("No peers answered for this torrent. Try another")) }
            delay(1000)
            o = try { parse(platform.send("${server.url}/torrents", head, buildJsonObject { put("action", "get"); put("hash", hash) }.toString()).text).obj() } catch (e: CancellationException) { throw e } catch (_: Throwable) { o }
        }
        val files = o!!["file_stats"].list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].long()?.toString() ?: "0", it["path"].str() ?: return@mapNotNull null, it["length"].long() ?: 0) } }
        // The server counts its files from 0 or 1, as it was built: the place in its list is what the add-on means.
        val file = pickFile(files, s.file, soOf(s.url)) ?: throw EngineError(tr("This torrent has nothing to play"))
        playing?.takeIf { it != hash }?.let { old -> drop(server, old) }
        playing = hash
        return s.copy(url = "${server.url}/stream/${enc(file.path.substringAfterLast('/'))}?link=$hash&index=${file.id}&play", type = "VIDEO", headers = emptyMap())
    }

    private suspend fun drop(server: TorrentServer, hash: String) {
        runCatching { platform.send("${server.url}/torrents", mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json"), buildJsonObject { put("action", "drop"); put("hash", hash) }.toString()) }
    }
    /** The player closed: the torrent stops downloading and sharing. */
    suspend fun letGo() {
        val hash = playing ?: return
        playing = null
        // The server keeps a torrent while the player still reads it, and the player lets go a moment after it closes: asked again.
        if (platform.torrents) try { platform.torrentServer()?.let { for (wait in listOf(0L, 2_000L, 6_000L)) { delay(wait); if (playing == hash) return; drop(it, hash) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }

    // ---- Debrid services. Each takes the magnet, has the file chosen, and hands back a link once it holds it; one it would first have to fetch is not waited for.

    private suspend fun viaDebrid(d: Debrid, key: String, s: Stream): String? = when (d) {
        Debrid.RealDebrid -> realDebrid(key, s)
        Debrid.AllDebrid -> allDebrid(key, s)
        Debrid.TorBox -> torBox(key, s)
    }
    private val form = "application/x-www-form-urlencoded"
    private suspend fun ask(url: String, key: String, body: String? = null, method: String? = null, type: String = form): JsonElement? {
        val a = platform.send(url, mapOf("Authorization" to "Bearer $key", "Accept" to "application/json") + (if (body != null) mapOf("Content-Type" to type) else emptyMap()), body, method)
        if (a.code == 401 || a.code == 403) throw EngineError(tr("That key wasn't accepted"))
        return parse(a.text)
    }

    private val rd = "https://api.real-debrid.com/rest/1.0"
    private suspend fun realDebrid(key: String, s: Stream): String? {
        val id = ask("$rd/torrents/addMagnet", key, "magnet=" + enc(s.url)).obj()?.get("id").str() ?: throw EngineError(tr("{1} didn't take this torrent", "Real-Debrid"))
        var done = false
        try {
            val files = ask("$rd/torrents/info/$id", key).obj()?.get("files").list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].str() ?: return@mapNotNull null, it["path"].str() ?: "", it["bytes"].long() ?: 0) } }
            val file = pickFile(files, s.file, soOf(s.url))
            ask("$rd/torrents/selectFiles/$id", key, "files=" + (file?.id ?: "all"))
            repeat(8) { i ->
                if (i > 0) delay(1500)
                val o = ask("$rd/torrents/info/$id", key).obj()
                when (o?.get("status").str()) {
                    "downloaded" -> {
                        val link = o!!["links"].list().firstOrNull().str() ?: return null
                        done = true
                        return ask("$rd/unrestrict/link", key, "link=" + enc(link)).obj()?.get("download").str()
                    }
                    "magnet_error", "error", "virus", "dead" -> throw EngineError(tr("{1} couldn't fetch this torrent", "Real-Debrid"))
                }
            }
            return null
        } finally { if (!done) withContext(NonCancellable) { runCatching { platform.send("$rd/torrents/delete/$id", mapOf("Authorization" to "Bearer $key"), null, "DELETE") } } }
    }

    private val ad = "https://api.alldebrid.com"
    private suspend fun allDebrid(key: String, s: Stream): String? {
        fun data(e: JsonElement?): JsonObject? = e.obj()?.let { o -> if (o["status"].str() == "success") o["data"].obj() else throw EngineError(o["error"].obj()?.get("message").str() ?: tr("{1} didn't take this torrent", "AllDebrid")) }
        val m = data(ask("$ad/v4/magnet/upload?agent=streamlah", key, "magnets[]=" + enc(s.url)))?.get("magnets").list().firstOrNull().obj() ?: return null
        val id = m["id"].str() ?: return null
        var ready = (m["ready"] as? JsonPrimitive)?.booleanOrNull == true
        var done = false
        try {
            repeat(6) { i -> if (!ready) { if (i > 0) delay(1500); ready = data(ask("$ad/v4.1/magnet/status?agent=streamlah", key, "id=$id"))?.get("magnets")?.let { it.obj() ?: it.list().firstOrNull().obj() }?.get("statusCode").long() == 4L } }
            if (!ready) return null
            val files = ArrayList<Pair<TorrentFile, String>>()
            fun walk(nodes: List<JsonElement>, at: String) { for (n in nodes) { val o = n.obj() ?: continue; val name = o["n"].str() ?: continue
                if ("e" in o) walk(o["e"].list(), "$at$name/") else o["l"].str()?.let { files += TorrentFile("${files.size}", at + name, o["s"].long() ?: 0) to it } } }
            walk(data(ask("$ad/v4/magnet/files?agent=streamlah", key, "id[]=$id"))?.get("magnets").list().firstOrNull().obj()?.get("files").list(), "")
            val file = pickFile(files.map { it.first }, s.file, soOf(s.url)) ?: return null
            val link = files.first { it.first === file }.second
            return data(ask("$ad/v4/link/unlock?agent=streamlah", key, "link=" + enc(link)))?.get("link").str()?.also { done = true }
        } finally { if (!done && !ready) withContext(NonCancellable) { runCatching { ask("$ad/v4/magnet/delete?agent=streamlah", key, "id=$id") } } }
    }

    private val tb = "https://api.torbox.app/v1/api"
    private suspend fun torBox(key: String, s: Stream): String? {
        val bound = "streamlah" + platform.now()
        val body = "--$bound\r\nContent-Disposition: form-data; name=\"magnet\"\r\n\r\n${s.url}\r\n--$bound\r\nContent-Disposition: form-data; name=\"add_only_if_cached\"\r\n\r\ntrue\r\n--$bound--\r\n"
        val made = ask("$tb/torrents/createtorrent", key, body, type = "multipart/form-data; boundary=$bound").obj()
        val id = made?.get("data").obj()?.get("torrent_id").str() ?: return null
        repeat(6) { i ->
            if (i > 0) delay(1500)
            val o = ask("$tb/torrents/mylist?id=$id&bypass_cache=true", key).obj()?.get("data").obj()
            if (o?.get("download_present")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) {
                val files = o["files"].list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].str() ?: return@mapNotNull null, it["name"].str() ?: "", it["size"].long() ?: 0) } }
                val file = pickFile(files, s.file, soOf(s.url)) ?: return null
                return ask("$tb/torrents/requestdl?token=${enc(key)}&torrent_id=$id&file_id=${file.id}", key).obj()?.get("data").str()
            }
        }
        return null
    }

    /** Null is well; otherwise what is wrong with the key. */
    suspend fun check(d: Debrid, key: String): String? = try {
        withTimeout(15_000) {
            val a = when (d) {
                Debrid.RealDebrid -> platform.send("$rd/user", mapOf("Authorization" to "Bearer $key"), null)
                Debrid.AllDebrid -> platform.send("$ad/v4/user?agent=streamlah", mapOf("Authorization" to "Bearer $key"), null)
                Debrid.TorBox -> platform.send("$tb/user/me", mapOf("Authorization" to "Bearer $key"), null)
            }
            val o = parse(a.text).obj()
            val ok = a.ok && when (d) { Debrid.RealDebrid -> o?.get("username") != null; Debrid.AllDebrid -> o?.get("status").str() == "success"; Debrid.TorBox -> (o?.get("success") as? JsonPrimitive)?.booleanOrNull == true }
            if (ok) null else tr("That key wasn't accepted ({1})", a.code)
        }
    } catch (x: TimeoutCancellationException) { tr("It didn't answer") } catch (x: CancellationException) { throw x } catch (_: Throwable) { tr("It didn't answer") }
}

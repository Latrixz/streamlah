package com.streamlah

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The video cache of mpv on Java (Mac, Windows, Android): [VideoRelay] on a socket of 127.0.0.1, its addresses with a secret word. It
 * listens from the first video kept on. [asApp]: what isn't to be kept any more (the disk filled) still goes this way, only passed on,
 * as mpv by itself would ask past the app's DNS and proxy.
 */
internal class SocketKeep(override val rules: VideoCache, shelf: VideoPieces, run: Long, host: MpvHost, override val asApp: Boolean = false, private val client: (String) -> OkHttpClient) : VideoKeep {
    private val relay = VideoRelay(shelf, run, { rules.on }, host, ::fetch)
    override val others get() = relay.others
    override val stale get() = relay.lists.stale
    override suspend fun list(url: String, owner: String, headers: Map<String, String>, called: String, most: Int) = relay.lists.had(url, owner, headers, called, most)
    override fun told(owner: String) = relay.lists.told(owner)
    override fun sound(owner: String, of: String) = relay.lists.sound(owner, of)
    override fun sound(owner: String, of: String, id: String) { relay.lists.sound(owner, of, id) }
    override fun forget(owner: String) { relay.lists.forget(owner) }
    private val word = java.util.UUID.randomUUID().toString().replace("-", "")
    private var server: ServerSocket? = null

    private suspend fun fetch(url: String, headers: Map<String, String>, onHead: (Int, Map<String, String>) -> Boolean, onData: (ByteArray, Int) -> Boolean) {
        MoreLines.on(client(url), linesFor(Runtime.getRuntime().maxMemory() < 200L shl 20)).newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { r ->
            if (!onHead(r.code, r.headers.names().associate { it.lowercase() to r.header(it).orEmpty() })) return
            val b = ByteArray(128 * 1024); val s = r.body.byteStream()
            while (true) { val n = s.read(b); if (n < 0 || n > 0 && !onData(b, n)) return }
        }
    }
    @Synchronized private fun home(): String {
        val s = server?.takeIf { !it.isClosed } ?: ServerSocket(0, 64, InetAddress.getByName("127.0.0.1")).also { s ->
            server = s
            Thread({ while (!s.isClosed) runCatching { val c = s.accept(); Thread({ runCatching { serve(c) } }, "video-relay").apply { isDaemon = true; start() } } }, "video-relay").apply { isDaemon = true; start() }
        }
        return "http://127.0.0.1:${s.localPort}/$word"
    }
    private fun serve(c: Socket) = c.use { k ->
        k.soTimeout = 30_000; k.tcpNoDelay = true
        val input = k.getInputStream().bufferedReader(Charsets.UTF_8)
        val (method, target) = (input.readLine() ?: return).split(' ').let { it[0] to it.getOrElse(1) { "" } }
        val asked = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
        val out = k.getOutputStream()
        val say = { b: ByteArray, n: Int -> runCatching { out.write(b, 0, n) }.isSuccess }
        runBlocking { relay.answer(method, if (target.startsWith("/$word/")) target.removePrefix("/$word") else "/", asked, home(), say) }
    }
    override fun through(url: String, owner: String, list: Boolean, called: String, looked: Boolean, dash: Boolean): String? =
        if (!asApp && !rules.on || !url.startsWith("http", true)) null else runCatching { home() + relay.path(url, owner, VideoRelay.kind(list, looked, dash), called) }.getOrNull()
}

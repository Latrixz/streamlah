package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

actual class Guard { private val l = java.util.concurrent.locks.ReentrantLock(); actual fun lock() = l.lock(); actual fun unlock() = l.unlock() }

/** The video cache of Mac and Windows: [VideoRelay] on a socket of 127.0.0.1, its addresses with a secret word. It listens from the first video kept on. */
internal class DesktopKeep(http: OkHttpClient, private val dir: File, scope: CoroutineScope) : VideoKeep {
    private val shelf = VideoFiles(dir.toOkioPath(), FileSystem.SYSTEM, System::currentTimeMillis) { generateSequence(dir) { it.parentFile }.first { it.exists() }.usableSpace }
    override val rules = VideoCache(shelf, scope, Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis)
    // HTTP/1.1, as FFmpeg asks ([JvmHost.ranges]); a pass a server gives with the list goes with the pieces, as FFmpeg's own.
    private val client = http.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).addNetworkInterceptor(StreamCookies())
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    private val relay = VideoRelay(shelf, System.currentTimeMillis(), { rules.on }, JvmHost(client, dir), ::fetch)
    override val others get() = relay.others
    private val word = java.util.UUID.randomUUID().toString().replace("-", "")
    private var server: ServerSocket? = null

    private suspend fun fetch(url: String, headers: Map<String, String>, onHead: (Int, Map<String, String>) -> Boolean, onData: (ByteArray, Int) -> Boolean) {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { r ->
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
    override fun through(url: String, owner: String, list: Boolean, called: String, looked: Boolean): String? =
        if (!rules.on || !url.startsWith("http", true)) null else runCatching { home() + relay.path(url, owner, VideoRelay.kind(list, looked), called) }.getOrNull()
}

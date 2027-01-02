@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import platform.Foundation.*
import platform.posix.*

actual class Guard { private val l = NSRecursiveLock(); actual fun lock() = l.lock(); actual fun unlock() = l.unlock() }

/**
 * The video cache of an iPhone: [VideoRelay] on a socket of 127.0.0.1, its addresses with a secret word. iOS takes a sleeping app's
 * listening socket: it listens again at the same port, as mpv has its addresses.
 */
internal class IosKeep(dir: Path, scope: CoroutineScope) : VideoKeep {
    private val now = { (NSDate().timeIntervalSince1970 * 1000).toLong() }
    private val shelf = VideoFiles(dir, FileSystem.SYSTEM, now) {
        (NSFileManager.defaultManager.attributesOfFileSystemForPath(dir.parent.toString(), null)?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L }
    override val rules = VideoCache(shelf, scope, Dispatchers.IO.limitedParallelism(1), now)
    // At most this much asked for at a time: what comes while mpv takes no more is held in memory by iOS.
    private val relay = VideoRelay(shelf, now(), { rules.on }, IosHost(dir), ::fetch, atOnce = 16L * 1024 * 1024)
    override val others get() = relay.others
    override val stale get() = relay.lists.stale
    override suspend fun list(url: String, owner: String, headers: Map<String, String>, called: String, most: Int) = relay.lists.had(url, owner, headers, called, most)
    override fun told(owner: String) = relay.lists.told(owner)
    override fun sound(owner: String, of: String) = relay.lists.sound(owner, of)
    override fun sound(owner: String, of: String, id: String) { relay.lists.sound(owner, of, id) }
    override fun forget(owner: String) { relay.lists.forget(owner) }
    private val word = NSUUID().UUIDString.replace("-", "")
    private val guard = Guard()
    private var server = -1
    private var port = 0
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun fetch(url: String, headers: Map<String, String>, onHead: (Int, Map<String, String>) -> Boolean, onData: (ByteArray, Int) -> Boolean) =
        Net.stream(Net.request(url, headers, seconds = 25.0), onHead) { b -> onData(b, b.size) }

    /** A socket listening at [at] (0: any); its port, 0 where there is none. */
    private fun listenAt(at: Int): Int {
        val fd = socket(AF_INET, SOCK_STREAM, 0); if (fd < 0) return 0
        return memScoped {
            val one = alloc<IntVar>().apply { value = 1 }
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, one.ptr, sizeOf<IntVar>().convert())
            val a = alloc<sockaddr_in>(); memset(a.ptr, 0, sizeOf<sockaddr_in>().convert())
            fun turned(n: Int) = ((n and 0xff) shl 8) or ((n shr 8) and 0xff)
            // 127.0.0.1, as the network writes it.
            a.sin_len = sizeOf<sockaddr_in>().convert(); a.sin_family = AF_INET.convert(); a.sin_port = turned(at).convert(); a.sin_addr.s_addr = 0x0100007fu
            if (bind(fd, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0 || listen(fd, 64) != 0) { close(fd); return@memScoped 0 }
            val len = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
            getsockname(fd, a.ptr.reinterpret(), len.ptr)
            server = fd; turned(a.sin_port.toInt())
        }
    }
    private fun home(): String? = guard.hold {
        if (port == 0) { port = listenAt(0); if (port == 0) return null; work.launch { listening() } }
        "http://127.0.0.1:$port/$word"
    }
    private suspend fun listening() {
        while (true) {
            val c = accept(server, null, null)
            if (c >= 0) { work.launch { try { serve(c) } catch (_: Throwable) {} finally { close(c) } }; continue }
            if (errno == EINTR || errno == ECONNABORTED) { delay(20); continue }
            close(server); server = -1
            while (listenAt(port) == 0) delay(300)
        }
    }
    private suspend fun serve(c: Int) {
        memScoped {
            val one = alloc<IntVar>().apply { value = 1 }
            setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, one.ptr, sizeOf<IntVar>().convert())
            val t = alloc<timeval>().apply { tv_sec = 30; tv_usec = 0 }
            setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, t.ptr, sizeOf<timeval>().convert())
        }
        val lines = head(c)?.split("\r\n") ?: return
        val (method, target) = lines.first().split(' ').let { it[0] to it.getOrElse(1) { "" } }
        val asked = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
        relay.answer(method, if (target.startsWith("/$word/")) target.removePrefix("/$word") else "/", asked, home() ?: return) { b, n -> sent(c, b, n) }
    }
    private fun head(c: Int): String? {
        val b = ByteArray(32 * 1024); var n = 0
        while (n < b.size) {
            val got = b.usePinned { recv(c, it.addressOf(n), (b.size - n).convert(), 0).toInt() }
            if (got < 0 && errno == EINTR) continue
            if (got <= 0) return null
            n += got
            val t = b.decodeToString(0, n); val end = t.indexOf("\r\n\r\n"); if (end >= 0) return t.substring(0, end)
        }
        return null
    }
    private fun sent(c: Int, b: ByteArray, count: Int): Boolean {
        if (count <= 0) return true
        var at = 0
        b.usePinned { p -> while (at < count) { val n = send(c, p.addressOf(at), (count - at).convert(), 0).toInt(); if (n < 0 && errno == EINTR) continue; if (n <= 0) return false; at += n } }
        return true
    }
    override fun through(url: String, owner: String, list: Boolean, called: String, looked: Boolean, dash: Boolean): String? =
        if (!rules.on || !url.startsWith("http", true)) null else home()?.let { it + relay.path(url, owner, VideoRelay.kind(list, looked, dash), called) }
}

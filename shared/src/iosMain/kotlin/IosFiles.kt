@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.IO
import platform.posix.*

/** An iPhone's music: in the folders of Files the person added, as iOS shows an app nothing else. */
internal class IosSongs(private val p: IosPlatform, private val on: IosVideos) : SongFiles {
    override val all get() = false
    override val adds get() = true
    override fun addFolder(onAdded: (String?) -> Unit) = on.addFolder(onAdded)
    override suspend fun forgetFolder(id: String) = on.forgetFolder(id)
    override suspend fun list() = withContext(Dispatchers.IO) {
        val f = on.folders()
        SongsThere(f.map { it.first }, f.flatMap { (r, path) -> if (path == null) emptyList() else songsAmong(r.id, path, p.filesUnder(path)).map { s -> if (r.id != path) s else SongFound("${r.id}/" + s.path.removePrefix(path).trimStart('/'), s.path, s.dir, s.size, s.at) } })
    }
}

/**
 * The door an iPhone gives the person's other devices their files through ([Nearby]), on its Wi-Fi's address. iOS takes a sleeping app's
 * listening socket: it is closed then, and [Nearby] opens another once the app is back.
 */
internal fun openIosDoor(host: String, port: Int, answer: suspend (String) -> ByteArray?): Door? {
    val fd = socket(AF_INET, SOCK_STREAM, 0); if (fd < 0) return null
    fun turned(n: Int) = ((n and 0xff) shl 8) or ((n shr 8) and 0xff)
    val at = memScoped {
        val one = alloc<IntVar>().apply { value = 1 }
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, one.ptr, sizeOf<IntVar>().convert())
        val a = alloc<sockaddr_in>(); memset(a.ptr, 0, sizeOf<sockaddr_in>().convert())
        a.sin_len = sizeOf<sockaddr_in>().convert(); a.sin_family = AF_INET.convert(); a.sin_port = turned(port).convert()
        a.sin_addr.s_addr = host.split('.').map { it.toUInt() }.let { (w, x, y, z) -> w or (x shl 8) or (y shl 16) or (z shl 24) }
        if (bind(fd, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0 || listen(fd, 16) != 0) { close(fd); return null }
        val len = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
        getsockname(fd, a.ptr.reinterpret(), len.ptr)
        turned(a.sin_port.toInt())
    }
    val work = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(4))
    val door = object : Door {
        var open = true
        override val address = "$host:$at"
        override val alive get() = open
        override fun close() { if (open) { open = false; close(fd); work.cancel() } }
    }
    CoroutineScope(Dispatchers.IO).launch {
        while (door.open) {
            val c = accept(fd, null, null)
            if (c >= 0) { work.launch { try { serve(c, answer) } catch (_: Throwable) { } finally { close(c) } }; continue }
            if (errno == EINTR || errno == ECONNABORTED) { delay(20); continue }
            door.close()
        }
    }
    return door
}
private suspend fun serve(c: Int, answer: suspend (String) -> ByteArray?) {
    memScoped {
        val one = alloc<IntVar>().apply { value = 1 }
        setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, one.ptr, sizeOf<IntVar>().convert())
        val t = alloc<timeval>().apply { tv_sec = 5; tv_usec = 0 }
        setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, t.ptr, sizeOf<timeval>().convert())
    }
    val b = ByteArray(9 * 1024); var n = 0; var from = -1; var size = 0
    while (n < b.size && (from < 0 || n < from + size)) {
        val got = b.usePinned { recv(c, it.addressOf(n), (b.size - n).convert(), 0).toInt() }
        if (got < 0 && errno == EINTR) continue
        if (got <= 0) return
        n += got
        if (from < 0) { val t = b.decodeToString(0, n); val end = t.indexOf("\r\n\r\n"); if (end >= 0) { from = end + 4; size = Regex("(?im)^content-length:\\s*(\\d{1,5})\\s*$").find(t.substring(0, end))?.groupValues?.get(1)?.toInt() ?: 0; if (size !in 1..4096) break } }
    }
    val body = if (from < 0 || size !in 1..4096 || n < from + size) null else withTimeoutOrNull(20_000) { answer(b.decodeToString(from, from + size)) }
    val head = "HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n".encodeToByteArray()
    for (x in listOfNotNull(head, body)) { var at = 0
        x.usePinned { p -> while (at < x.size) { val s = send(c, p.addressOf(at), (x.size - at).convert(), 0).toInt(); if (s < 0 && errno == EINTR) continue; if (s <= 0) return; at += s } } }
}

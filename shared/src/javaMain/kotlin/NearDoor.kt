package com.streamlah

import java.net.InetAddress
import java.net.ServerSocket

/**
 * A small door on this device's own network, for a phone to show it is really there (Remote.kt): [answer] is given what it posts and
 * says what goes back, or null for nobody it knows. It gives nothing else away, and is open only while such a phone is about.
 */
fun openNearDoor(answer: suspend (String) -> String?): Door? {
    val host = CastRelay { throw IllegalStateException() }.here() ?: return null
    val s = runCatching { ServerSocket(0, 8, InetAddress.getByName(host)) }.getOrNull() ?: return null
    // One at a time, each a few seconds at most: more isn't needed.
    Thread({ while (!s.isClosed) runCatching { s.accept().use { k ->
        k.soTimeout = 3_000
        val input = k.getInputStream(); val head = StringBuilder()
        while (head.length < 4096 && !head.endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0) break; head.append(c.toChar()) }
        val size = Regex("(?im)^content-length:\\s*(\\d{1,5})\\s*$").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        val said = if (size in 1..4096) String(input.readNBytesOf(size), Charsets.UTF_8) else ""
        val back = if (said.isEmpty()) null else kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(3_000) { answer(said) } }
        val body = back.orEmpty().toByteArray()
        k.getOutputStream().apply { write("HTTP/1.1 ${if (back == null) "404 Not Found" else "200 OK"}\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() }
    } } }, "near-door").apply { isDaemon = true; start() }
    return object : Door { override val address = "$host:${s.localPort}"; override fun close() { runCatching { s.close() } } }
}
/** [n] bytes, or as many as come (Android 6 to 12 have no readNBytes). */
private fun java.io.InputStream.readNBytesOf(n: Int): ByteArray { val b = ByteArray(n); var got = 0; while (got < n) { val r = read(b, got, n - got); if (r < 0) break; got += r }; return b.copyOf(got) }

/**
 * The door the person's other devices take their files through ([Nearby]): at [port] (0: any), a few at once. It gives only what [answer]
 * says, which is nothing to anyone whose words aren't sealed with their key.
 */
fun openFilesDoorAt(port: Int, answer: suspend (String) -> ByteArray?): Door? {
    val host = lanHere() ?: return null
    val s = runCatching { ServerSocket(port, 16, InetAddress.getByName(host)) }.getOrNull() ?: return null
    val pool = java.util.concurrent.ThreadPoolExecutor(0, 4, 20, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(16)) { r -> Thread(r, "files-door").apply { isDaemon = true; priority = 4 } }.apply { corePoolSize = 4; allowCoreThreadTimeOut(true) }
    fun serve(k: java.net.Socket) = k.use {
        k.soTimeout = 5_000
        val input = k.getInputStream(); val head = StringBuilder()
        while (head.length < 4096 && !head.endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0) break; head.append(c.toChar()) }
        val size = Regex("(?im)^content-length:\\s*(\\d{1,5})\\s*$").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        val said = if (size in 1..4096) String(input.readNBytesOf(size), Charsets.UTF_8) else ""
        val body = if (said.isEmpty()) null else kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(20_000) { answer(said) } }
        k.getOutputStream().apply { write("HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray()); if (body != null) write(body); flush() }
    }
    Thread({ while (!s.isClosed) runCatching { val k = s.accept(); try { pool.execute { runCatching { serve(k) } } } catch (_: java.util.concurrent.RejectedExecutionException) { k.close() } } }, "files-door").apply { isDaemon = true; start() }
    return object : Door { override val address = "$host:${s.localPort}"; override fun close() { runCatching { s.close() }; pool.shutdown() } }
}
fun lanHere(): String? = CastRelay { throw IllegalStateException() }.here()
/** [bytes] at the end of [path]. */
suspend fun appendTo(path: String, bytes: ByteArray) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { val f = java.io.File(path); f.parentFile?.mkdirs(); java.io.FileOutputStream(f, true).use { it.write(bytes) } }

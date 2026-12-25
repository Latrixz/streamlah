package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * [Platform.fetchTo] on Android and computers: [url] into [path] from the byte it has, up to [total]. A server that doesn't
 * answer from that byte (200 in place of 206) is read from the start, the file begun again. Told every half second or MB, whichever comes first.
 */
suspend fun fetchResuming(http: OkHttpClient, url: String, path: String, total: Long, told: (Long) -> Boolean): Long = withContext(Dispatchers.IO) {
    val f = File(path); f.parentFile?.mkdirs()
    var have = if (f.isFile) f.length() else 0L
    if (have > total) { f.delete(); have = 0L }
    if (have == total) return@withContext have
    // Hugging Face and ModelScope send it on to their CDNs, which a long read needs time for.
    val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()
    val ask = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
    client.newCall(ask).execute().use { r ->
        if (r.code == 416) return@withContext have
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        val from = if (r.code == 206) have else 0L
        FileOutputStream(f, from > 0).use { out ->
            if (from == 0L) out.channel.truncate(0)
            var n = from; var last = 0L; var lastN = from
            val b = ByteArray(256 * 1024)
            r.body.byteStream().use { i ->
                while (true) {
                    ensureActive()
                    val k = i.read(b); if (k < 0) break
                    out.write(b, 0, k); n += k
                    val t = System.currentTimeMillis()
                    if (t - last > 500 || n - lastN >= 1 shl 20) { last = t; lastN = n; if (!told(n)) return@withContext n }
                    if (n >= total) break
                }
            }
            told(n)
            n
        }
    }
}

/** A file's SHA-256 in hex, read a MB at a time; null where it can't be read. */
suspend fun sha256File(path: String): String? = withContext(Dispatchers.IO) {
    runCatching {
        val d = MessageDigest.getInstance("SHA-256")
        File(path).inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }
        d.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

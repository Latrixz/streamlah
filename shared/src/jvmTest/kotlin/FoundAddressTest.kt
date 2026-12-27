package com.streamlah

import com.sun.net.httpserver.HttpServer
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetSocketAddress
import kotlin.test.*

/** A resolver's link (PenguPlay's) is worked out once for a file, not at each of the player's openings of it. */
class FoundAddressTest {
    @Test fun workedOutOnce() {
        var resolved = 0; var gone = false; var kind = "video/x-matroska"; val cookies = ArrayList<String?>()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val cdn = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/play") { x -> resolved++; x.responseHeaders.add("Location", "http://127.0.0.1:${cdn.address.port}/file$resolved"); x.sendResponseHeaders(302, -1); x.close() }
        cdn.createContext("/") { x -> cookies += x.requestHeaders.getFirst("Cookie")
            if (gone && x.requestURI.path == "/file1") { x.sendResponseHeaders(403, -1); x.close(); return@createContext }
            val b = (x.requestURI.path + " " + x.requestHeaders.getFirst("Range")).toByteArray(); x.responseHeaders.add("Content-Type", kind); x.sendResponseHeaders(206, b.size.toLong()); x.responseBody.use { it.write(b) } }
        s.start(); cdn.start()
        try {
            val link = "http://127.0.0.1:${s.address.port}/play".toHttpUrl(); var playing: HttpUrl? = link
            val c = OkHttpClient.Builder().addInterceptor(FoundAddress { playing }).build()
            fun ask(from: Int) = c.newCall(Request.Builder().url(link).header("Range", "bytes=$from-").header("Cookie", "a=b").build()).execute().use { it.body.string() }
            assertEquals("/file1 bytes=0-", ask(0)); assertEquals("/file1 bytes=900-", ask(900)); assertEquals("/file1 bytes=5-", ask(5)); assertEquals(1, resolved)
            assertNull(cookies[1], "the first server's cookie isn't told to the other")
            // The address found is no longer good: worked out again, and kept from then on.
            gone = true; assertEquals("/file2 bytes=7-", ask(7)); assertEquals("/file2 bytes=8-", ask(8)); assertEquals(2, resolved)
            // Not what isn't playing, nor a playlist.
            playing = null; ask(0); ask(0); assertEquals(4, resolved)
            playing = link; kind = "application/vnd.apple.mpegurl"; ask(0); val before = resolved; ask(0); assertEquals(before + 1, resolved)
        } finally { s.stop(0); cdn.stop(0) }
    }
}

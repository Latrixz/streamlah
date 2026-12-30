package com.streamlah

import com.sun.net.httpserver.HttpServer
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.InetSocketAddress
import kotlin.test.*

/** A list a source's hook has made longer is read to its end (AnimePahe's episodes were taken for live streams). */
class OwnLengthTest {
    private val list = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n" + (1..20).joinToString("") { "#EXTINF:10,\nsegment-$it-v1.jpg\n" } + "#EXT-X-ENDLIST\n"
    /** As Phisher's AnimePahe does: a key before each piece, in a new body, the headers left as they were. */
    private val hook = Interceptor { c -> val r = c.proceed(c.request()); val t = r.body.string()
        r.newBuilder().body(t.replace("#EXTINF", "#EXT-X-KEY:METHOD=AES-128,URI=\"k\",IV=0x00000000000000000000000000000001\n#EXTINF").toResponseBody(r.body.contentType())).build() }

    private fun <T> asked(vararg hooks: Interceptor, method: String = "GET", read: (Response) -> T): T {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x -> val b = list.toByteArray(); if (x.requestMethod == "HEAD") { x.responseHeaders.add("Content-Length", "${b.size}"); x.sendResponseHeaders(200, -1) } else { x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; x.close() }
        s.start()
        try {
            val c = OkHttpClient.Builder().apply { hooks.forEach(::addInterceptor) }.build()
            return c.newCall(Request.Builder().url("http://127.0.0.1:${s.address.port}/uwu.m3u8").header("Accept-Encoding", "identity").method(method, null).build()).execute().use(read)
        } finally { s.stop(0) }
    }
    /** What Media3 reads of an answer: as far as its header says (OkHttpDataSource). */
    private fun asMedia3(r: Response) = r.body.bytes().let { b -> b.copyOf(minOf(b.size, r.header("Content-Length")?.toInt() ?: b.size)).decodeToString() }
    private val right = Interceptor { c -> hook.intercept(c).withOwnLength() }

    @Test fun readToItsEnd() {
        assertFalse("#EXT-X-ENDLIST" in asked(hook, read = ::asMedia3), "without it the end is lost: what made it live")
        val t = asked(right, read = ::asMedia3)
        assertTrue(t.endsWith("#EXT-X-ENDLIST\n")); assertEquals(20, Regex("#EXTINF").findAll(t).count())
    }
    @Test fun leftAloneOtherwise() {
        asked(read = { r -> assertSame(r, r.withOwnLength()) })
        asked(method = "HEAD", read = { r -> assertEquals("${list.length}", r.withOwnLength().header("Content-Length")) })
        // Of a length nobody knows: the server's stays.
        val unknown = Interceptor { c -> val r = c.proceed(c.request()); val b = r.body; r.newBuilder().body(object : ResponseBody() { override fun contentLength() = -1L; override fun contentType() = b.contentType(); override fun source() = b.source() }).build() }
        asked(unknown, read = { r -> assertEquals("${list.length}", r.withOwnLength().header("Content-Length")) })
    }
}

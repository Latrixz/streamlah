package com.streamlah

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.test.*

/** ClearKey's keys a playlist gives only the address of (a JioTV list: #KODIPROP license_key=http://…), and the pass its pieces want. */
class LicenseKeysTest {
    private val list = """
        #EXTM3U
        #EXTINF:-1 tvg-id="235" group-title="News",India TV
        #KODIPROP:inputstream.adaptive.manifest_type=mpd
        #KODIPROP:inputstream.adaptive.license_type=clearkey
        #KODIPROP:inputstream.adaptive.license_key=http://keys.example/keylicense/300007
        http://keys.example/Sflex-Jio/300007/manifest.mpd
        #EXTINF:-1,Widevine
        #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
        #KODIPROP:inputstream.adaptive.license_key=https://licence.example/wv
        https://c.example/wv/manifest.mpd
    """.trimIndent()
    private val set = """{"status":"success","keys":[{"kty":"oct","k":"FDc9NsGHPzE0OSgSD1cz7g","kid":"xDnQfxFAVxmple34xZZYjA"},{"kty":"oct","k":"C_2r7mSv7qF-hLR9G6j5VA","kid":"pHQnplXRXai3UZqFHy8eLw"}],"type":"temporary"}"""

    private class Site(real: Platform, val answer: (url: String, agent: String, body: String?) -> Answer) : Platform by real {
        val asked = ArrayList<String>(); var clock = 1_000_000L
        override fun now() = clock
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += (if (body != null) "POST " else "GET ") + url
            return answer(url, headers["User-Agent"].orEmpty(), body)
        }
    }
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
    private fun site(answer: (String, String, String?) -> Answer) = Site(DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), scope), answer)

    @Test fun askedForAsOpened() = runBlocking {
        val c = parseM3u(list, "u", "Jio")
        assertEquals("http://keys.example/keylicense/300007", licenseOf(c[0].title.url)); assertNull(licenseOf(c[1].title.url))
        assertEquals("http://keys.example/Sflex-Jio/300007/manifest.mpd", directUrl(c[0].title.url))
        // A browser is turned away there.
        val p = site { _, agent, _ -> if ("Mozilla" in agent) Answer(404, "<html>".encodeToByteArray()) else Answer(200, set.encodeToByteArray()) }
        val keys = LicenseKeys(p)
        val s = keys.streams(c[0].title.url).links.single()
        assertEquals(2, s.keys.size); assertTrue(s.drm); assertEquals("DASH", s.type)
        assertEquals("14373d36c1873f31343928120f5733ee", s.keys[keyHex("xDnQfxFAVxmple34xZZYjA")])
        keys.streams(c[0].title.url); assertEquals(1, p.asked.size, "kept a while")
        p.clock += 600_000; keys.streams(c[0].title.url); assertEquals(2, p.asked.size, "then asked again")
        // A channel said to be asked as a browser: tried so, then as a player.
        val asBrowser = directData("http://keys.example/x.mpd", null, mapOf("User-Agent" to "Mozilla/5.0"), license = "http://keys.example/keylicense/2")
        assertEquals(2, keys.streams(asBrowser).links.single().keys.size)
    }

    @Test fun withTheListsKids() = runBlocking {
        val p = site { url, _, body -> when {
            url.endsWith(".mpd") -> Answer(200, """<MPD><ContentProtection cenc:default_KID="c439d07f-1140-5719-a995-edf8c596588c"/></MPD>""".encodeToByteArray())
            body != null && "xDnQfxFAVxmple34xZZYjA" in body -> Answer(200, set.encodeToByteArray())
            else -> Answer(405, ByteArray(0))
        } }
        assertEquals(2, LicenseKeys(p).streams(parseM3u(list, "u", "Jio")[0].title.url).links.single().keys.size, p.asked.toString())
    }

    /** Without its keys it would play as noise: nothing, so that the same channel is looked for elsewhere. */
    @Test fun noneWithoutKeys() = runBlocking {
        val url = parseM3u(list, "u", "Jio")[0].title.url
        assertEquals(emptyList(), LicenseKeys(site { _, _, _ -> Answer(500, ByteArray(0)) }).streams(url).links)
        val away = site { _, _, _ -> throw java.io.IOException("no way there") }
        assertEquals(emptyList(), LicenseKeys(away).streams(url).links); assertEquals(1, away.asked.size)
    }

    /** The pass set beside the list goes with its pieces, beside the stream's own cookie; not to another server, nor to the next stream. */
    @Test fun passGoesWithPieces() {
        val seen = java.util.concurrent.ConcurrentHashMap<String, String>()
        val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); val port = server.localPort
        Thread { while (!server.isClosed) runCatching { server.accept().use { c ->
            val r = c.getInputStream().bufferedReader(); val path = r.readLine().split(' ')[1]
            val head = generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            seen[path] = head.firstOrNull { it.startsWith("Cookie:", true) }?.substringAfter(':')?.trim().orEmpty()
            val more = when (path) { "/open" -> "302 Found\r\nLocation: /live/index.mpd\r\nSet-Cookie: way=1; Path=/"; "/live/index.mpd" -> "200 OK\r\nSet-Cookie: __hdnea__=st=1~acl=/live/*~hmac=ab; Path=/live"; else -> "200 OK" }
            c.getOutputStream().write("HTTP/1.1 $more\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        } } }.apply { isDaemon = true; start() }
        val jar = StreamCookies(); val http = OkHttpClient.Builder().addNetworkInterceptor(jar).build()
        fun get(host: String, path: String, cookie: String? = null) = http.newCall(Request.Builder().url("http://$host:$port$path").apply { cookie?.let { header("Cookie", it) } }.build()).execute().close()
        server.use {
            get("127.0.0.1", "/open"); assertEquals("way=1", seen["/live/index.mpd"])
            get("127.0.0.1", "/live/1.m4s"); assertEquals(setOf("way=1", "__hdnea__=st=1~acl=/live/*~hmac=ab"), seen["/live/1.m4s"]!!.split("; ").toSet())
            get("127.0.0.1", "/live/2.m4s", "way=mine"); assertEquals("way=mine; __hdnea__=st=1~acl=/live/*~hmac=ab", seen["/live/2.m4s"])
            get("127.0.0.1", "/else"); assertEquals("way=1", seen["/else"])
            get("localhost", "/live/3.m4s"); assertEquals("", seen["/live/3.m4s"])
            jar.clear(); get("127.0.0.1", "/live/4.m4s"); assertEquals("", seen["/live/4.m4s"])
        }
    }
}

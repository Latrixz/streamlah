package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

/** A Yorin extension's page (Comix's way): run in the app's own hidden browser, its script put in, what it posts taken. */
class PageRunTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // The Mac's helper (WebKit), as the app carries it.
    init { File("../desktopApp/native/macos").canonicalFile.takeIf { File(it, "streamlah-web").exists() }?.let { System.setProperty("streamlah.native", it.path) } }
    private val platform = DesktopPlatform(File("/tmp/sl-pagerun").apply { mkdirs() }, File("../engine-desktop/lib").canonicalFile, scope)

    private fun serve(): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            // The page fills itself in a moment after it loads, as a site's own script would.
            val body = """<html><head><title>Comics</title></head><body><div id=list></div>
                <script>setTimeout(function () { document.getElementById('list').innerHTML = '<a class=t>One</a><a class=t>Two</a>'; }, 600);</script></body></html>""".toByteArray()
            x.responseHeaders.add("Content-Type", "text/html"); x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        start()
    }

    @Test fun posts() = runBlocking {
        val server = serve()
        try {
            val url = "http://127.0.0.1:${server.address.port}/browse"
            val script = """(function () { if (window.__started) return; window.__started = true;
                var look = setInterval(function () { var a = document.querySelectorAll('a.t'); if (!a.length) return; clearInterval(look);
                  a.forEach(function (e) { __tachiyomi.post(e.textContent); }); __tachiyomi.done(); }, 100); })();"""
            val r = platform.runPage(buildJsonObject { put("url", url); put("script", script); put("timeoutMs", 20_000) })
                ?: return@runBlocking println("No browser helper here: not tried")
            assertEquals(listOf("One", "Two"), r["payloads"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertFalse(r["timedOut"]!!.jsonPrimitive.boolean)
            assertEquals(url, r["url"]!!.jsonPrimitive.content)
            assertTrue("class=\"t\"" in r["html"]!!.jsonPrimitive.content, "its HTML as it is now")

            // A poll's answer ends it; a page that never answers runs out of time.
            val polled = platform.runPage(buildJsonObject { put("url", url); put("pollScript", "document.querySelector('a.t') ? document.title : ''"); put("timeoutMs", 20_000) })!!
            assertEquals("Comics", polled["result"]!!.jsonPrimitive.content)
            val late = platform.runPage(buildJsonObject { put("url", url); put("pollScript", "''"); put("timeoutMs", 1_500) })!!
            assertTrue(late["timedOut"]!!.jsonPrimitive.boolean); assertEquals(JsonNull, late["result"])
        } finally { server.stop(0) }
    }
}

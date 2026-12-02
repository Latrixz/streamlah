package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class WebTest {
    /** WEB=1: the system's browser, out of sight, with real pages. */
    @Test fun pages() {
        if (System.getenv("WEB") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        runBlocking(Dispatchers.Main) {
            val h = WebHelper(scope, File("/tmp/slweb")); assertTrue(h.there)
            val p = h.open()!!; val asked = ArrayList<String>(); p.onAsk = { u, m -> asked += "$m $u" }
            p.load("https://myanimelist.net/login.php", emptyMap()); delay(7000)
            println("WEB title ${p.eval("document.title")} agent ${p.agent().take(40)} cookies ${p.cookies("https://myanimelist.net/").keys} asked ${asked.size} ${asked.take(2)}")
            assertEquals("[1,\"a\"]", p.eval("[1,'a']"))
            p.stopAt = "http://localhost"; var went = ""; p.onGo = { if (under(it, "http://localhost")) went = it }
            p.eval("location.href='http://localhost/?code=5#x'"); delay(1500); assertEquals("http://localhost/?code=5#x", went)
            p.close()
            val b = Browsing(h, scope, System::currentTimeMillis) { m, o -> println("WEB $m ${o.toString().take(200)}"); buildJsonObject { put("result", "m3u8" in o.toString()) } }
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":1,"op":"fetch","url":"https://myanimelist.net/robots.txt","method":"GET","headers":{"X-A":"b"}}""").jsonObject); delay(9000)
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":2,"op":"solve","url":"https://myanimelist.net/"}""").jsonObject); delay(9000)
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":3,"op":"resolve","url":"https://hlsjs.video-dev.org/demo/","timeoutMs":15000}""").jsonObject); delay(16000)
        }
        scope.cancel()
    }

    /** WATCH=<page>: what a page asks for, hidden. WATCHJS runs in it after a while. */
    @Test fun watch() {
        val url = System.getenv("WATCH") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        runBlocking(Dispatchers.Main) {
            val p = WebHelper(scope, File("/tmp/slweb")).open()!!; p.onAsk = { u, m -> println("ASK $m $u") }
            p.load(url, emptyMap()); delay(14000); System.getenv("WATCHJS")?.let { println("JS " + p.eval(it)) }; delay(14000)
            println("END ${p.eval("[document.title, location.href, [...document.querySelectorAll('video')].map(v=>[v.currentSrc,v.currentTime,v.readyState,v.error&&v.error.code])]")}")
            p.close()
        }
        scope.cancel()
    }
}

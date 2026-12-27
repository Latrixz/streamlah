package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class WebTest {
    /** A failure offers the check it came from: one whose site it names, or one just asked for; never another source's older one (a manga's failure offered fasel-hd.co's). */
    @Test fun checkOfTheFailure() {
        val now = 1_800_000_000_000L
        val old = Check("fasel-hd.co", "https://www.fasel-hd.co/", now - 20 * 60_000)
        val fresh = Check("atsu.moe", "https://atsu.moe/", now - 30_000)
        val e = "No static method toJavaInstant(Lkotlin/time/Instant;)Ljava/time/Instant; in class Lkotlin/time/jdk8/InstantConversionsJDK8Kt;"
        assertNull(checkFor(listOf(old), e, now))
        assertNull(checkFor(listOf(Check("fasel-hd.co", "https://www.fasel-hd.co/")), e, now), "one from before times were kept")
        assertEquals(old, checkFor(listOf(old), "fasel-hd.co asks whether you are a person", now))
        assertEquals(fresh, checkFor(listOf(old, fresh), e, now))
        assertEquals(old, checkFor(listOf(fresh, old), "HTTP 403 from fasel-hd.co", now))
        assertNull(checkFor(listOf(old), null, now))
    }

    /** A site that is another source's own isn't offered for this one's failure (Kayn Scans offered kenmanga.com's, issue 51), unless the failure names it. */
    @Test fun anothersCheck() {
        fun ext(name: String, site: String, own: String? = null) = Installed(PluginInfo(name, name, "u", sites = listOf(site)), "/$name", listOf(Source(name, name, site = own)))
        val all = listOf(ext("Kayn", "https://kaynscans.com"), ext("Ken", "https://www.kenmanga.com/"), ext("Copy", "https://kaynscans.com"), ext("Films", "", "https://films.example"),
            Installed(PluginInfo("Old", "Old", "u"), "/Old", listOf(Source("Old", "Old", headers = mapOf("Referer" to "https://old.example/")))))
        assertEquals(setOf("kenmanga.com", "films.example", "old.example"), othersSites(all, "Kayn/Kayn"))
        assertEquals(emptySet(), othersSites(all, "gone/Gone")); assertEquals(emptySet(), othersSites(all, null))
        val now = 1_800_000_000_000L
        val ken = Check("kenmanga.com", "https://kenmanga.com/", now - 30_000); val host = Check("streamhost.example", "https://streamhost.example/", now - 60_000); val kayn = Check("kaynscans.com", "https://kaynscans.com/", now - 90_000)
        val others = othersSites(all, "Kayn/Kayn")
        assertNull(checkFor(listOf(ken), "null object reference", now, others))
        assertEquals(kayn, checkFor(listOf(kayn, ken), "null object reference", now, others))
        assertEquals(host, checkFor(listOf(host, ken), "HTTP 403", now, others), "a site no source has as its own may be this one's")
        assertEquals(ken, checkFor(listOf(kayn, ken), "kenmanga.com asks whether you are a person", now, others))
    }

    /** A page the engine asks for as "hidden" (an extension's own browser, no screen holds it) is never shown, tells the engine what it asks for, and goes in time. */
    @Test fun hiddenPage() = runBlocking {
        class Fake : WebPage {
            override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
            override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
            var shown = false; var inside = false; var closed = false; var loaded = ""
            override fun load(url: String, headers: Map<String, String>) { loaded = url }
            override suspend fun eval(script: String): String? = null
            override suspend fun cookies(url: String) = emptyMap<String, String>()
            override suspend fun agent() = "a"; override fun agent(name: String) {}
            override fun show(title: String, inside: Boolean) { shown = true; this.inside = inside }; override fun close() { closed = true }
        }
        val made = ArrayList<Fake>()
        val pages = object : WebPages { override suspend fun open() = Fake().also { made += it }; override suspend fun forget(site: String) {} }
        val told = java.util.Collections.synchronizedList(ArrayList<JsonObject>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis, hiddenMs = 400) { m, o -> if (m == "webPage") told += o; null }
        b.event(buildJsonObject { put("rid", 7); put("op", "page"); put("url", "https://player.test/watch/1"); put("hidden", true) })
        b.event(buildJsonObject { put("rid", 8); put("op", "page"); put("url", "https://site.test/login"); put("session", 1); put("node", 2) })
        withTimeout(2000) { while (made.size < 2) delay(10) }
        val (hidden, shown) = made.sortedBy { if (it.loaded.contains("player")) 0 else 1 }
        assertEquals("https://player.test/watch/1", hidden.loaded)
        assertFalse(hidden.shown, "a hidden page is never shown"); assertTrue(shown.shown, "a screen's page is")
        hidden.onAsk!!("https://cdn.test/master.m3u8", "GET"); hidden.onAsk!!("blob:https://player.test/x", "GET")
        withTimeout(2000) { while (told.none { it["type"]?.jsonPrimitive?.content == "request" }) delay(10) }
        val asked = told.filter { it["type"]?.jsonPrimitive?.content == "request" }
        assertEquals(listOf("https://cdn.test/master.m3u8"), asked.map { it["url"]!!.jsonPrimitive.content }, "its requests reach the engine, but a blob's")
        assertEquals(7, asked.single()["rid"]!!.jsonPrimitive.int)
        withTimeout(2000) { while (!hidden.closed) delay(20) }
        withTimeout(2000) { while (told.none { it["type"]?.jsonPrimitive?.content == "closed" && it["rid"]?.jsonPrimitive?.int == 7 }) delay(10) }
        assertFalse(shown.closed, "a shown page stays: the person closes it")
        scope.cancel()
    }

    /**
     * A game an extension unpacked into its files (2048, Flappy Bird from Discover): its page is served here, as the
     * system's browser loads no file's page, under its folder's name; its HTML gets the extension's AndroidBridge first,
     * whose saves reach the extension and whose loads answer with what it returns; its addresses are told as its files'.
     */
    @Test fun servedPage() = runBlocking {
        val folder = kotlin.io.path.createTempDirectory("game").toFile()
        File(folder, "index.html").writeText("<!DOCTYPE html><html><head><title>2048</title></head><body>game</body></html>")
        File(folder, "js").mkdirs(); File(folder, "js/main.js").writeText("go()")
        var loaded = ""; var shownAs = ""; var whole = false; var page: WebPage? = null
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { loaded = url }
                override suspend fun eval(script: String): String? = null
                override suspend fun cookies(url: String) = emptyMap<String, String>()
                override suspend fun agent() = "a"; override fun agent(name: String) {}
                override fun show(title: String, inside: Boolean) { shownAs = title }; override fun close() {}
                override fun showWhole(title: String) { shownAs = title; whole = true }
            }.also { page = it }
            override suspend fun forget(site: String) {}
            override fun serve(name: String, folder: String, bridge: String, call: suspend (String) -> String) = PageServer.serve(name, File(folder), bridge, call)
        }
        val told = java.util.Collections.synchronizedList(ArrayList<JsonObject>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis) { m, o ->
            if (m == "webPage") told += o
            if (o["type"]?.jsonPrimitive?.content == "call") buildJsonObject { put("id", 1); putJsonObject("result") { put("value", "2048") } } else null
        }
        val file = "file://" + folder.toURI().rawPath.let { if (it.endsWith("/")) it else "$it/" }
        b.event(buildJsonObject {
            put("rid", 9); put("op", "page"); put("url", file + "index.html"); put("session", 1); put("node", 2)
            putJsonObject("interfaces") { putJsonArray("AndroidBridge") { add("saveData"); add("closeGame") } }
            putJsonObject("answering") { putJsonArray("AndroidBridge") { add("loadData") } }
            putJsonObject("serve") { put("name", "abc123"); put("folder", folder.path); put("path", "index.html"); put("file", file) }
        })
        withTimeout(2000) { while (loaded.isEmpty()) delay(10) }
        assertTrue(loaded.startsWith("http://127.0.0.1:") && loaded.endsWith("/abc123/index.html"), loaded)
        assertEquals(folder.name, shownAs, "its window is named for its folder, not an address")
        assertTrue(whole, "an extension's own page has the whole screen")
        val html = java.net.URI(loaded).toURL().readText()
        assertTrue(html.indexOf("AndroidBridge") in 0 until html.indexOf("<title>"), "its bridge comes before anything of its own")
        assertTrue("\"loadData\",true" in html && "\"saveData\",false" in html)
        assertTrue("window.__slAt=\"/abc123/__sl\"" in html, "its calls go beside its own address")
        assertEquals("go()", java.net.URI(loaded.replace("index.html", "js/main.js")).toURL().readText())
        fun post(body: String) = (java.net.URI(loaded.replace("index.html", "__sl")).toURL().openConnection() as java.net.HttpURLConnection).run {
            requestMethod = "POST"; doOutput = true; outputStream.write(body.toByteArray()); inputStream.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("""{"value":"2048"}""", post("""{"k":"call","name":"AndroidBridge","method":"loadData","args":["best"]}"""))
        assertEquals("{}", post("""{"k":"message","name":"AndroidBridge","method":"saveData","args":["best","4096"]}"""))
        val message = told.first { it["type"]?.jsonPrimitive?.content == "message" }
        assertEquals("""{"cs3-js":1,"name":"AndroidBridge","method":"saveData","args":["best","4096"]}""", message["message"]!!.jsonPrimitive.content)
        assertEquals(404, (java.net.URI(loaded.replace("index.html", "..%2F..%2Fetc%2Fpasswd")).toURL().openConnection() as java.net.HttpURLConnection).responseCode, "nothing outside its folder")
        page!!.onGo!!(loaded)
        withTimeout(2000) { while (told.none { it["type"]?.jsonPrimitive?.content == "started" }) delay(10) }
        assertEquals(file + "index.html", told.first { it["type"]?.jsonPrimitive?.content == "started" }["url"]!!.jsonPrimitive.content, "its address is told as its file's")
        scope.cancel(); folder.deleteRecursively(); Unit
    }

    /**
     * A source that asks to be opened in a web view first (BatCave's "Open in WebView to bypass site protection"): its page is shown to the
     * person, loaded with the extension's own User-Agent, until they close it; what it left then is given back, and the page goes.
     */
    @Test fun visit() = runBlocking {
        assertTrue(wantsSite("Open in WebView to bypass site protection")); assertTrue(wantsSite("Log in via webview")); assertFalse(wantsSite("HTTP 404")); assertFalse(wantsSite(null))
        var agent = ""; var loaded = ""; var shown = ""; var closed = false; var page: WebPage? = null
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { loaded = url }
                override suspend fun eval(script: String): String? = null
                override suspend fun cookies(url: String) = if (closed) emptyMap() else mapOf("__guard_trust" to "t1")
                override suspend fun agent() = agent; override fun agent(name: String) { agent = name }
                override fun show(title: String, inside: Boolean) { shown = title }; override fun close() { closed = true }
            }.also { page = it }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis) { _, _ -> null }
        val got = scope.async { b.visit("https://batcave.biz/1-invincible.html", "Mozilla/5.0 Ext") }
        withTimeout(2000) { while (shown.isEmpty()) delay(10) }
        assertEquals("https://batcave.biz/1-invincible.html", loaded); assertEquals("Mozilla/5.0 Ext", agent); assertEquals("batcave.biz", shown)
        delay(100); assertFalse(got.isCompleted, "it stays until the person closes it")
        page!!.onShut!!()
        assertEquals(mapOf("__guard_trust" to "t1"), withTimeout(2000) { got.await() }); assertTrue(closed)
        // What the person was let through with is the site's clearance for a CloudStream extension too, with no hidden page.
        val opened = page
        assertEquals(headersOf(mapOf("__guard_trust" to "t1"), "Mozilla/5.0 Ext"), withTimeout(2000) { b.clear("https://www.batcave.biz/page/2") })
        assertTrue(page === opened, "no page was opened for it")
        scope.cancel()
    }

    /** A search's checks in line go once nobody waits for them; one that Play needs too stays, and goes next. */
    @Test fun checksNobodyWaitsFor() = runBlocking {
        val loaded = java.util.concurrent.CopyOnWriteArrayList<String>(); val through = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                var at = ""
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { at = url; loaded += url }
                override suspend fun eval(script: String): String? = if (at in through) """["Site","$at","complete",false,false]""" else """["Just a moment...","$at","complete",true,false]"""
                override suspend fun cookies(url: String) = mapOf("cf_clearance" to at)
                override suspend fun agent() = "a"; override fun agent(name: String) {}
                override fun show(title: String, inside: Boolean) {}; override fun close() {}
            }
            override suspend fun forget(site: String) {}
        }
        val thread = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + thread)
        val answers: MutableMap<Int, JsonObject> = java.util.Collections.synchronizedMap(HashMap())
        val b = Browsing(pages, scope, System::currentTimeMillis) { m, o -> if (m == "webReply") answers[o["rid"]!!.jsonPrimitive.int] = o; null }
        fun ask(rid: Int, site: String) { b.event(buildJsonObject { put("rid", rid); put("op", "solve"); put("url", "https://$site.test/") }); Thread.sleep(50) }
        fun stop(rid: Int) { b.event(buildJsonObject { put("rid", rid); put("op", "cancel") }); Thread.sleep(50) }
        // Two pages, both busy; three more in line, then the search is left, and Play asks for one of them.
        listOf("a", "b", "c", "d", "e").forEachIndexed { i, s -> ask(i + 1, s) }
        ask(10, "c"); for (i in 1..5) stop(i)
        through += loaded; through += "https://c.test/"
        withTimeout(10_000) { while (10 !in answers) delay(20) }
        assertEquals("https://c.test/", answers[10]!!["cookies"]!!.jsonObject["cf_clearance"]!!.jsonPrimitive.content)
        delay(300)
        assertEquals(listOf("https://a.test/", "https://b.test/", "https://c.test/"), loaded.toList(), "d and e were given up in line")
        // The two that were open went on, and serve the next that asks with no page of their own.
        ask(11, "a"); withTimeout(2_000) { while (11 !in answers) delay(20) }
        assertNotNull(answers[11]!!["cookies"]); assertEquals(3, loaded.size)
        // One given up is asked for anew when wanted again.
        through += "https://d.test/"; ask(12, "d"); withTimeout(10_000) { while (12 !in answers) delay(20) }
        assertEquals("https://d.test/", loaded.last())
        scope.cancel(); thread.close()
    }

    /** A check that wants a person asks to be drawn in StreamLah's own window, where a computer can (a Mac); the person closing it ends it. */
    @Test fun checkInside() = runBlocking {
        var page: WebPage? = null
        var asked: Pair<Boolean, Boolean>? = null
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) {}
                override suspend fun eval(script: String): String? = null
                override suspend fun cookies(url: String) = emptyMap<String, String>()
                override suspend fun agent() = "a"; override fun agent(name: String) {}
                override fun show(title: String, inside: Boolean) { asked = (title.isNotEmpty()) to inside }
                override fun close() {}
            }.also { page = it }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis) { _, _ -> null }
        val shown = scope.async { b.show(Check("site.test", "https://site.test/")) }
        withTimeout(2000) { while (asked == null) delay(10) }
        assertEquals(true to true, asked, "shown inside")
        page!!.onShut!!()
        assertEquals(false, withTimeout(2000) { shown.await() }, "closed by the person: not through")
        scope.cancel()
    }

    /**
     * A page an extension resolves shows its check only while the person waits on what the sources find (a video opening);
     * it goes when they stop waiting, and a site whose check they closed isn't shown again a while.
     */
    @Test fun checkOnlyWhileWaited() = runBlocking {
        val made = java.util.Collections.synchronizedList(ArrayList<Triple<String, BooleanArray, WebPage>>())
        val pages = object : WebPages {
            override suspend fun open(): WebPage {
                val state = booleanArrayOf(false, false) // shown, closed
                val p = object : WebPage {
                    override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                    override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                    var url = ""
                    override fun load(url: String, headers: Map<String, String>) { this.url = url; made += Triple(url, state, this) }
                    // Its Cloudflare box is in sight.
                    override suspend fun eval(script: String): String? = "true"
                    override suspend fun cookies(url: String) = emptyMap<String, String>()
                    override suspend fun agent() = "a"; override fun agent(name: String) {}
                    override fun show(title: String, inside: Boolean) { state[0] = true }
                    override fun close() { state[1] = true }
                }
                return p
            }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ended = java.util.Collections.synchronizedSet(HashSet<Int>())
        val b = Browsing(pages, scope, System::currentTimeMillis, personAfterMs = 100) { m, o -> if (m == "webReply") ended += o["rid"]!!.jsonPrimitive.int; null }
        fun resolve(rid: Int, url: String) = b.event(buildJsonObject { put("rid", rid); put("op", "resolve"); put("url", url); put("timeoutMs", 60000) })
        fun page(url: String) = made.last { it.first == url }.second
        resolve(1, "https://a.test/1")
        withTimeout(2000) { while (made.isEmpty()) delay(10) }
        delay(1500)
        assertFalse(page("https://a.test/1")[0], "nobody waits on it: not shown")
        b.personWaits(true)
        withTimeout(3000) { while (!page("https://a.test/1")[0]) delay(10) }
        b.personWaits(false)
        withTimeout(3000) { while (1 !in ended) delay(10) }
        assertTrue(page("https://a.test/1")[1], "they stopped waiting: it goes")
        b.personWaits(true)
        resolve(2, "https://a.test/2")
        withTimeout(3000) { while (made.none { it.first == "https://a.test/2" } || !page("https://a.test/2")[0]) delay(10) }
        made.last { it.first == "https://a.test/2" }.third.onShut!!()
        withTimeout(3000) { while (2 !in ended) delay(10) }
        resolve(3, "https://a.test/3")
        withTimeout(2000) { while (made.none { it.first == "https://a.test/3" }) delay(10) }
        delay(1500)
        assertFalse(page("https://a.test/3")[0], "the person closed a.test's check: not shown again for a while")
        resolve(4, "https://b.test/1")
        withTimeout(3000) { while (made.none { it.first == "https://b.test/1" } || !page("https://b.test/1")[0]) delay(10) }
        b.personWaits(false)
        scope.cancel()
    }

    /**
     * A page that asks for Turnstile long before its box is in sight (IDLIX: when Play is pressed, the box after its advert)
     * isn't shown to the person until the box is: they would see an advert and nothing to answer.
     */
    @Test fun checkOnceBoxInSight() = runBlocking {
        var inSight = false
        var shown = false
        var page: WebPage? = null
        val pages = object : WebPages {
            override suspend fun open(): WebPage = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { page = this }
                override suspend fun eval(script: String): String? = inSight.toString()
                override suspend fun cookies(url: String) = emptyMap<String, String>()
                override suspend fun agent() = "a"; override fun agent(name: String) {}
                override fun show(title: String, inside: Boolean) { shown = true }
                override fun close() {}
            }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis, personAfterMs = 100) { _, _ -> null }
        b.personWaits(true)
        b.event(buildJsonObject { put("rid", 1); put("op", "resolve"); put("url", "https://idlix.test/movie/a"); put("timeoutMs", 60000) })
        withTimeout(2000) { while (page?.onAsk == null) delay(10) }
        page!!.onAsk!!("https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit", "GET")
        delay(2500)
        assertFalse(shown, "Turnstile asked for, its box not in sight (an advert first): not shown")
        inSight = true
        withTimeout(3000) { while (!shown) delay(10) }
        b.personWaits(false)
        scope.cancel()
    }

    /** INSIDE=<a page with a Cloudflare check that wants a tick, which fetches /passed once through>: drawn in StreamLah's window, ticked there with the pointer. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun inside() {
        val url = System.getenv("INSIDE") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        File("/tmp/looks").mkdirs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slinside"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        val web = WebHelper(scope, File("/tmp/slinside"))
        var passed = false
        val browsing = Browsing(web, scope, System::currentTimeMillis) { m, o -> if (m == "webCaptured" && "/passed" in o.toString()) { passed = true; buildJsonObject { put("result", true) } } else null }
        androidx.compose.ui.test.runComposeUiTest {
            setContent { androidx.compose.runtime.CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(1100.dp, 820.dp).background(Ink.base)) { web.inside?.let { InsidePanel(it) } }
            } }
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/inside-$n.png")) }
            browsing.personWaits(true)
            browsing.event(buildJsonObject { put("rid", 1); put("op", "resolve"); put("url", url); put("timeoutMs", 90000) })
            waitUntil(timeoutMillis = 40_000) { web.inside != null }
            waitUntil(timeoutMillis = 10_000) { web.inside?.frame != null }
            Thread.sleep(3000); waitForIdle(); shot("1")
            // Where Cloudflare's box is ticked, on a page that puts it first.
            onNodeWithTag("inside page").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(30f * density, 96f * density)); press(); release() }
            waitUntil(timeoutMillis = 20_000) { passed }
            waitUntil(timeoutMillis = 5_000) { web.inside == null }
            shot("2")
        }
        scope.cancel()
    }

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

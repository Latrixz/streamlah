package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * A source whose site asks whether one is a person (AnimePahe, Discord #general): Home says so and its extension's own window does it,
 * rather than "nothing to show" until someone says to look in its settings.
 */
class CheckAskTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("data", "").let { it.delete(); it.mkdirs(); it }
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    /** Whether the site has let the person through; the window that waits; whether the extension shows one when asked. */
    @Volatile private var passed = false
    @Volatile private var window: CompletableDeferred<Unit>? = null
    @Volatile private var shows = true
    private fun tell(event: String, path: String, reason: String? = null) = EngineEvents.onCheck!!.invoke(buildJsonObject { put("event", event); put("plugin", path); reason?.let { put("reason", it) } })
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        return Store(object : Platform by real {
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            override suspend fun engine(request: String): String {
                val o = Json.parseToJsonElement(request).jsonObject; val p = o["params"]!!.jsonObject; val method = o["method"]!!.jsonPrimitive.content
                fun str(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull
                fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
                val path = str("path") ?: str("plugin").orEmpty()
                asked += method + (str("by")?.let { " $it" } ?: "")
                return when (method) {
                    "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", str("url")!!); put("hasMainPage", true); putJsonArray("sections") {} } }; put("hasSettings", true) })
                    "openCheck" -> ok(buildJsonObject { if (window != null) { tell("checkGone", path, "opened"); tell("uiOpened", path); put("session", 1) } })
                    "leaveCheck" -> { window?.complete(Unit); window = null; tell("checkGone", path, "left"); ok(JsonObject(emptyMap())) }
                    "mainPage" -> {
                        if (str("provider") == "u1" && !passed) when (str("by")) {
                            "home" -> { val w = CompletableDeferred<Unit>(); window = w; tell("checkHeld", path); w.await() }
                            "person" -> if (shows) { tell("uiOpened", path); passed = true }
                            else -> tell("popupDropped", path, "check")
                        }
                        ok(buildJsonObject { putJsonArray("sections") { addJsonObject { put("name", "Popular"); put("hasNext", false); putJsonArray("items") {
                            if (passed || str("provider") != "u1") addJsonObject { put("name", "Psyren"); put("url", "/a"); put("type", "Anime") } } } } })
                    }
                    "search" -> { if (!passed && str("provider") == "u1") tell("popupDropped", path, "check"); ok(buildJsonObject { putJsonArray("items") { if (passed) addJsonObject { put("name", "Psyren"); put("url", "/a"); put("type", "Anime") } } }) }
                    else -> ok(JsonObject(emptyMap()))
                }
            }
        }, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    private suspend fun until(why: String, f: () -> Boolean) = withTimeoutOrNull(5000) { while (!f()) delay(10); true } ?: fail("$why; asked $asked")
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }
    private suspend fun two(): Store { val s = store(); s.start().join(); for (u in listOf("u1", "u2")) s.toggleInstall(PluginInfo(u, u, u, 1, tvTypes = listOf("Anime")), Repo("r", "R")).join(); s.choose(s.homeSources.first { it.name == "u1" }); return s }

    @Test fun homeHoldsItAndGoesOnOnceItIsPassed() = on {
        val s = two(); until("not held") { s.checkOf(s.current) == true }
        assertTrue(s.homeLoading && s.homeError == null, "its call waits, nothing has failed")
        s.doCheck(s.current!!).join(); assertTrue("openCheck" in asked); until("still held") { s.checkOf(s.current) == false }
        // The person passes it in that window: the same call goes on, with no Try again.
        val before = asked.count { it.startsWith("mainPage") }
        passed = true; window!!.complete(Unit); until("no rows") { s.rows.isNotEmpty() }
        assertEquals(before, asked.count { it.startsWith("mainPage") }); assertNull(s.checkOf(s.current))
    }

    @Test fun anotherSourceChosenLetsItGo() = on {
        val s = two(); until("not held") { s.checkOf(s.current) == true }
        val first = s.current!!; s.choose(s.homeSources.first { it.name == "u2" })
        until("not let go") { "leaveCheck" in asked }; until("no rows") { s.rows.isNotEmpty() }
        assertEquals(false, s.checkOf(first), "Sources still says it needs one"); assertNull(s.checkOf(s.current))
    }

    @Test fun askedAgainWhereTheWindowHasGone() = on {
        val s = two(); until("not held") { s.checkOf(s.current) == true }
        val path = s.saved.installed.first { i -> i.sources.any { it.id == s.current!!.id } }.path
        window!!.complete(Unit); window = null; tell("checkGone", path, "left"); until("no error") { s.homeError != null }
        assertEquals(false, s.checkOf(s.current))
        // An extension that asks only once a minute shows no window: its settings, where it can be passed too.
        shows = false; s.doCheck(s.current!!).join(); until("no settings") { "openSettings" in asked }
        shows = true; s.doCheck(s.current!!).join(); assertTrue("mainPage person" in asked); assertNull(s.checkOf(s.current)); assertEquals("Psyren", s.rows.single().items.single().name)
    }

    @Test fun searchSaysSoAndDoesNotStop() = on {
        val s = two(); until("not held") { s.checkOf(s.current) == true }
        val first = s.current!!; s.choose(s.homeSources.first { it.name == "u2" }); until("not let go") { s.checkOf(first) == false }
        s.leaveCheck(first); assertNull(s.checkOf(first), "Not now: nothing is said")
        assertNull(s.search(first, "psyren")); until("not said") { s.checkOf(first) == false }
        var after = false; s.doCheck(first) { after = true }.join(); assertTrue(after); assertNull(s.checkOf(first)); assertEquals("u2", s.current!!.name, "Home stays where it was")
        assertNotNull(s.search(first, "psyren"))
    }
}

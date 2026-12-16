package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * A list saved at the signed download its address led to (a GitHub release's file, from before the address given was kept),
 * beside the same list at its own address: the signed one goes as the app starts, its extensions are the real list's, and one
 * installed from both is kept once, so that it no longer says "Added twice".
 */
class SignedListsTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("plugins", "").let { it.delete(); it.mkdirs(); it }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String {
                val path = Regex("\"path\":\"([^\"]+)\"").find(request)?.groupValues?.get(1)
                if ("loadPlugin" !in request || path == null) return """{"id":1,"result":{}}"""
                val name = File(path).name.substringBefore('-')
                return """{"id":1,"result":{"providers":[{"name":"$name","hasMainPage":true,"sections":[]}]}}"""
            }
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    private val signed = Repo("https://release-assets.githubusercontent.com/github-production-release-asset/1/x?sp=r&se=2026-12-03T05%3A49%3A03Z&sig=abc", "CS Asian (test builds)")
    private val own = Repo("https://github.com/Latrixz/cloudstream-asian/releases/download/streamplay-test/repo.json", "CS Asian (test builds)")
    private val main = Repo("https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json", "CloudStream Asian")

    @Test fun signedListMended() = on {
        val s = store(); s.start().join()
        val asia = PluginInfo("Asiaflix", "Asiaflix", "u1", 1); val kiss = PluginInfo("Kisskh", "Kisskh", "u2", 1); val gimy = PluginInfo("Gimy", "Gimy", "u3", 1)
        s.toggleInstall(asia, main).join()
        s.toggleInstall(asia, signed).join(); s.toggleInstall(kiss, signed).join()
        s.toggleInstall(asia, own).join(); s.toggleInstall(gimy, own).join()
        val older = s.saved.installed.first { it.repo == signed.url && it.info.internalName == "Asiaflix" }
        s.choose(older.sources.single())
        withTimeoutOrNull(5000) { while (files["saved.json"]?.contains("\"currentSource\":\"${older.sources.single().id}\"") != true) delay(10) } ?: fail("not saved")
        // The three lists as they were saved.
        files["saved.json"] = Json.parseToJsonElement(files["saved.json"]!!).jsonObject.let { o ->
            JsonObject(o + ("repos" to JsonArray(listOf(main, signed, own).map { buildJsonObject { put("url", it.url); put("name", it.name) } }))) }.toString()

        val again = store(); again.start().join()
        withTimeoutOrNull(5000) { while (again.saved.repos.any { it.url == signed.url }) delay(10) } ?: fail("the signed list stayed")
        delay(200)
        val got = again.saved.installed
        assertEquals(listOf(main.url, own.url), again.saved.repos.map { it.url })
        assertTrue(got.none { it.repo == signed.url })
        // Asiaflix once from the test builds, the one Home shows (the older); Kisskh moved over; Gimy as it was; CloudStream Asian's own apart.
        assertEquals(listOf(older.key), got.filter { it.repo == own.url && it.info.internalName == "Asiaflix" }.map { it.key })
        assertEquals(1, got.count { it.repo == main.url })
        assertEquals(setOf("Asiaflix", "Kisskh", "Gimy"), got.filter { it.repo == own.url }.map { it.info.internalName }.toSet())
        assertEquals(older.sources.single().id, again.saved.currentSource)
    }
}

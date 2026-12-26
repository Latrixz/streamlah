package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

/**
 * What a Mihon extension keeps with a title for itself (its memo) goes back to it with whatever is asked about the title:
 * NovelSourcery's Kayn Scans, Diva Scans and Valir Scans opened none without (GitHub issue 51). The host's side: MemoTest.
 */
class TitleMemoTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val slug = buildJsonObject { put("slug", "love-zero") }
    private class Fake(real: Platform) : Platform by real {
        val asked = ConcurrentHashMap<String, JsonObject>()
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val method = o["method"]!!.jsonPrimitive.content
            asked[method] = o["params"]!!.jsonObject
            val result: JsonElement = when (method) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Diva Scans"); put("lang", "en"); put("novel", true) } } }
                "details" -> buildJsonObject {
                    putJsonObject("manga") { put("title", "Love:Zero"); if (asked["details"]!!["url"]!!.jsonPrimitive.content == "old") putJsonObject("memo") { put("slug", "found") } }
                    putJsonArray("chapters") { addJsonObject { put("url", "c1"); put("name", "Chapter 1"); put("number", 1.0) } }
                }
                else -> JsonNull
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    @Test fun givenBack() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("divascans", "Diva Scans", "d.apk", tvTypes = listOf(NovelParts.KIND)), Repo("k", "K", manga = true)).join()
        val source = store.sources.single { it.manga == "9" }
        val t = MangaParts.title(buildJsonObject { put("title", "Love:Zero"); put("url", "cm1"); put("memo", slug) }, source)!!
        assertEquals(slug, t.memo)
        assertEquals(slug, store.details(t).title.memo, "kept where the details give none")
        assertEquals(slug, fake.asked["details"]!!["memo"])
        store.openSite(source, t)
        assertEquals(slug, fake.asked["site"]!!["memo"])

        // One kept without: asked with its name, which the host finds it again by, and what it found is used after.
        val old = Title("Love:Zero", "old", source.id, type = NovelParts.KIND)
        assertEquals("found", store.details(old).title.memo!!["slug"]!!.jsonPrimitive.content)
        assertNull(fake.asked["details"]!!["memo"]); assertEquals("Love:Zero", fake.asked["details"]!!["title"]!!.jsonPrimitive.content)
        store.openSite(source, old)
        assertEquals("found", fake.asked["site"]!!["memo"]!!.jsonObject["slug"]!!.jsonPrimitive.content)
    }

    /** Written with the title wherever it is kept, synced or backed up; nothing is written for one that has none. */
    @Test fun written() {
        val t = Title("Love:Zero", "cm1", "divascans/Diva Scans", type = NovelParts.KIND, memo = slug)
        val saved = backupJson.encodeToString(Saved.serializer(), Saved(library = listOf(t)))
        assertEquals(slug, backupJson.decodeFromString(Saved.serializer(), saved).library.single().memo)
        assertFalse("memo" in Json.encodeToString(Title.serializer(), t.copy(memo = null)))
        assertNull(Json.decodeFromString(Title.serializer(), """{"name":"a","url":"b","source":"c"}""").memo)
    }
}

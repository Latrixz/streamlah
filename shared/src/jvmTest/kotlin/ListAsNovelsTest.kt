package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A list of manga imported into Novels finds their novels in the novel sources installed (Discord, Dusht: export the manga, import them as novels). */
class ListAsNovelsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** A novel site that has The Legendary Tripod, and beside it one of a name only like it. */
    private class Fake(real: Platform) : Platform by real {
        val asked = mutableListOf<String>()
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "/tmp/none/p.js"
        override suspend fun readBytes(path: String) = "exports.default = {}".encodeToByteArray()
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String {
            val v: JsonElement = when {
                "\"about\"" in call -> buildJsonObject { put("id", "lnr") }
                "\"search\"" in call -> { asked += call; if ("Tripod" in call) buildJsonArray {
                    add(buildJsonObject { put("name", "Legendary Tripod Saga"); put("path", "/n/saga") })
                    add(buildJsonObject { put("name", "THE LEGENDARY TRIPOD"); put("path", "/n/tripod") })
                } else JsonArray(emptyList()) }
                else -> JsonArray(emptyList())
            }
            return buildJsonObject { put("value", v) }.toString()
        }
    }

    @Test fun mangaListFoundAsNovels() {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val store = Store(fake, scope)
        // As Manga's shelf writes it out.
        val text = "Manga\n2 titles\n\nManga (2)\n- The Legendary Tripod\n- Golden Martial God\n"
        assertEquals(listOf(Media.Manga, Media.Manga), readTitleList(text).map { it.reads })
        runBlocking {
            store.start().join()
            store.importList(null, text, Media.Novels)
            assertEquals(tr("Install a source of novels first"), store.notice, "no novel source yet: nothing looked for")
            store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
            val (found, missed) = store.takeList(null, readTitleList(text), Media.Novels)
            assertEquals(listOf(Title("THE LEGENDARY TRIPOD", "/n/tripod", "lnr/Novel Bin", type = NovelParts.KIND)), found.map { it.copy(poster = null) })
            assertEquals(listOf("Golden Martial God"), missed)
            assertEquals(listOf("/n/tripod"), store.saved.library.filter { it.type == NovelParts.KIND }.map { it.url })
            // A manga of StreamLah's own spreadsheet isn't kept as it was in Novels: its novel is looked for.
            val manga = Title("The Legendary Tripod", "https://m/t", "lnr/Novel Bin", type = MangaParts.KIND)
            assertEquals("/n/tripod", store.findListed(readTitleList(listAsCsv(listOf(manga))).single(), Media.Novels)?.url)
            assertNull(store.findListed(ListLine("Nothing Like It"), Media.Novels))
        }
    }
}

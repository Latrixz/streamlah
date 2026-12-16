package com.streamlah

import com.streamlah.AidokuWire.chapter
import com.streamlah.AidokuWire.filterValue
import com.streamlah.AidokuWire.manga
import com.streamlah.AidokuWire.pageResult
import com.streamlah.AidokuWire.page
import com.streamlah.AidokuWire.setting
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Aidoku's sources: postcard as its SDK writes it, and real sources run on Chasm. */
class AidokuTest {
    private fun hex(s: String) = s.replace(Regex("[^0-9a-f]"), "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** Bytes from the real crate (postcard::to_allocvec), as aidoku-rs encodes them. */
    @Test fun wire() {
        val chapter = AChapter("c1", "Hi", 1.5f, null, 1700000000, listOf("G"), null, "en", null, false)
        assertEquals(hex("02 63 31 01 02 48 69 01 00 00 c0 3f 00 01 80 c4 9f d5 0c 01 01 01 47 00 01 02 65 6e 00 00").hex(), AidokuWire.encode { chapter(chapter) }.hex())
        val m = AManga("m1", "One", "u", authors = listOf("A"), tags = listOf("x", "y"), status = 1, rating = 1, viewer = 2)
        val mb = hex("02 6d 31 03 4f 6e 65 01 01 75 00 01 01 01 41 00 00 01 02 01 78 01 79 01 01 02 00 00 00")
        assertEquals(mb.hex(), AidokuWire.encode { manga(m) }.hex())
        assertEquals(m, PostcardIn(mb).manga())
        assertEquals(chapter, PostcardIn(AidokuWire.encode { chapter(chapter) }).chapter())
        assertEquals(hex("01 6b 01 54 00 00 00 00 00 00 00 00 00 00 00 01 01 01 63 00 00 00 00 00 00 00 00 00").hex(), AidokuWire.encode { manga(AManga("k", "T", chapters = listOf(AChapter("c")))) }.hex())
        val r = PostcardIn(hex("01 01 6b 01 54 00 00 00 00 00 00 00 00 00 00 00 00 01")).pageResult()
        assertEquals(listOf("k"), r.entries.map { it.key }); assertTrue(r.more)
        assertEquals(hex("02 01 01 73 01 01 02 01 63 02").hex(), AidokuWire.encode { seq(listOf(AFilterValue.Sort("s", -1, true), AFilterValue.Check("c", 1))) { filterValue(it) } }.hex())
        val p = PostcardIn(hex("00 01 75 01 01 01 61 01 62 00 01 01 01 64")).page()
        assertEquals("u", p.url); assertEquals(mapOf("a" to "b"), p.context)
        assertEquals("z" to "p", PostcardIn(hex("03 01 7a 01 70 00 00 00")).page().zip)
        val toggle = PostcardIn(hex("06 73 77 69 74 63 68 01 6b 01 54 00 00 00 00 03 00 00 01")).setting()
        assertEquals("switch", toggle.type); assertEquals("k", toggle.key); assertEquals(true, toggle.default)
        val login = PostcardIn(hex("05 6c 6f 67 69 6e 01 6b 01 54 00 00 00 00 09 05 6f 61 75 74 68 00 00 00 00 00 00 00 00 00")).apply { setting() }
        assertFalse(login.more())
        val pageIcon = PostcardIn(hex("04 70 61 67 65 01 6b 01 54 00 00 00 00 0a 00 00 00 01 03 75 72 6c 01 69 00")).apply { setting() }
        assertFalse(pageIcon.more())
    }

    @Test fun live() = runBlocking {
        val names = System.getenv("AIDOKU_LIVE") ?: return@runBlocking
        // The Mac's WebKit helper, for sites behind a check.
        if (System.getProperty("streamlah.native") == null) System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/sl-aidoku").apply { mkdirs() }, File("../engine-desktop/lib").canonicalFile, scope)
        val plugins = AidokuPlugins(platform, { setOf("en") }) { _, p -> println("  kept ${p.keys}") }
        val failed = ArrayList<String>()
        for (name in names.split(',')) try {
            val aix = File("/tmp/aidoku/aix").listFiles()!!.first { it.name.startsWith("$name-v") && it.name.endsWith(".aix") }
            val info = PluginInfo("adk-$name", name, aix.path, aidoku = true)
            val i = Installed(info, aix.path, listOf(AidokuParts.source(info, info.internalName)))
            val t0 = System.currentTimeMillis()
            println("== $name about: ${plugins.about(i)} (${System.currentTimeMillis() - t0} ms)")
            val home = plugins.call(i, "home", JsonArray(emptyList())) as JsonArray
            println("  home: " + home.joinToString(" | ") { r -> "${r.jsonObject["name"]?.jsonPrimitive?.content} (${r.jsonObject["list"]!!.jsonArray.size})" } + " (${System.currentTimeMillis() - t0} ms)")
            val first = home.flatMap { it.jsonObject["list"]!!.jsonArray }.first().jsonObject
            val found = plugins.call(i, "search", JsonArray(listOf(JsonPrimitive("one"), JsonPrimitive(1))))!!.jsonObject["list"]!!.jsonArray
            println("  search 'one': ${found.size}: " + found.take(3).joinToString { it.jsonObject["name"]!!.jsonPrimitive.content })
            val filters = plugins.call(i, "filters", JsonArray(emptyList())) as JsonArray
            println("  filters: " + filters.joinToString { "${it.jsonObject["type"]?.jsonPrimitive?.content}:${it.jsonObject["name"]?.jsonPrimitive?.content}" })
            val d = plugins.call(i, "detail", JsonArray(listOf(first["link"]!!, first["name"]!!)))!!.jsonObject
            val chapters = d["chapters"]!!.jsonArray
            println("  detail: ${d["name"]} status ${d["status"]} genres ${d["genre"]} chapters ${chapters.size}: ${chapters.take(2)}")
            val pages = plugins.call(i, "pages", JsonArray(listOf(chapters.first().jsonObject["url"]!!)))!!.jsonArray
            println("  pages: ${pages.size}: ${pages.take(2)}")
            println("  settings: " + (plugins.call(i, "settings", JsonArray(emptyList())) as JsonArray).joinToString { it.jsonObject["key"]!!.jsonPrimitive.content })
            assertTrue(home.isNotEmpty()); assertTrue(chapters.isNotEmpty()); assertTrue(pages.isNotEmpty())
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { println("  FAILED $name: ${t.message?.take(300)}"); failed += name }
        println("failed ${failed.size}: $failed")
    }
}

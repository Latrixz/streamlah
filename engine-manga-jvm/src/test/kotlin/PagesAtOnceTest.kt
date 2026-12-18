import com.streamlah.manga.jvm.JvmHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chapter's pages each asked for twice at once, as the reader does while translation reads the next chapter ahead:
 * each answer a whole picture, where a page still coming was given half written (Discord, 2026-12-17: King of Shojo's
 * pages missing online, whole when downloaded). Live: PAGES_AT_ONCE=1 (King of Shojo), or with -Dapks one jar.
 */
class PagesAtOnceTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }

    @Test fun eachPageWhole() {
        if (System.getenv("PAGES_AT_ONCE") == null) return
        val url = System.getProperty("apks").ifEmpty { null }
            ?: "https://github.com/keiyoushi/extensions/releases/download/f8f1cfa-1/tachiyomi-en.kingofshojo-v1.6.2.jar"
        val dir = File("build/manga-test").apply { mkdirs() }
        val file = File(dir, url.substringAfterLast('/')).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
        val source = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject["sources"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        val query = System.getenv("FIND") ?: "Bloodthirsty Bride"
        val found = ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", query) }).jsonObject["items"]!!.jsonArray
        println("PAGES found ${found.map { it.jsonObject["title"] }}"); assertTrue(found.isNotEmpty())
        val chapters = ask("details", buildJsonObject { put("source", source); put("url", found[0].jsonObject["url"]!!) }).jsonObject["chapters"]!!.jsonArray
        println("PAGES chapters ${chapters.size}")
        val cache = File(dir, "pages-at-once").apply { deleteRecursively(); mkdirs() }
        // The ones said to lose pages (4, 7, 10), else the first three.
        val wanted = chapters.map { it.jsonObject }.filter { c -> c["name"]!!.jsonPrimitive.content.trim().substringAfterLast(' ') in setOf("4", "7", "10") }.ifEmpty { chapters.take(3).map { it.jsonObject } }
        for (c in wanted) {
            val pages = ask("pages", buildJsonObject { put("source", source); put("chapter", c) }).jsonArray.map { it.jsonObject }
            println("PAGES ${c["name"]}: ${pages.size} pages")
            val got = runBlocking(Dispatchers.IO) {
                pages.flatMap { p -> List(2) { k -> async {
                    // The second while the first is still coming.
                    kotlinx.coroutines.delay(k * 120L)
                    p["index"]!!.jsonPrimitive.int to ask("image", buildJsonObject {
                        put("source", source); put("index", p["index"]!!); put("url", p["url"]!!); p["image"]?.let { put("image", it) }; put("dir", cache.absolutePath)
                    }).jsonPrimitive.content
                } } }.awaitAll()
            }
            for ((i, path) in got) {
                val f = File(path)
                val picture = runCatching { ImageIO.read(f) }.getOrNull()
                println("PAGES   page $i ${f.name} ${f.length()} bytes ${picture?.let { "${it.width}x${it.height}" } ?: "UNREADABLE"}")
                assertTrue(f.exists() && f.length() > 0, "page $i: $path")
                assertTrue(!f.name.endsWith(".part"), "page $i given half written: $path")
            }
            assertEquals(pages.size, got.map { it.second }.distinct().size, "one file a page")
        }
    }
}

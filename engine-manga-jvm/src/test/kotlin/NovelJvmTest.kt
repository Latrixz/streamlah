import com.streamlah.manga.jvm.JvmHost
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tsundoku's novel extensions (NovelSourcery's list, GitHub issue 25): Mihon's kind, under names of their own
 * (tachiyomi.novelextension.class), a chapter's text from fetchPageText. Live: NOVEL_EXT=1 (Baka-Tsuki), or
 * NOVEL_EXT=<package's end> for another of the list; FIND=… searches instead of the first popular one; NO_MEMO=1 asks
 * as for a title kept without its memo (issue 51: kaynscans, divascans, valirscans).
 */
class NovelJvmTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }

    @Test fun chapterText() {
        val wanted = System.getenv("NOVEL_EXT") ?: return
        val index = ask("index", buildJsonObject { put("url", "https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.pb") }).jsonObject
        val all = index["extensions"]!!.jsonArray.map { it.jsonObject }
        println("NOVEL ${index["name"]}: ${all.size} extensions, ${all.count { it["novel"]?.jsonPrimitive?.boolean == true }} novel")
        assertTrue(all.size > 100 && all.all { it["novel"]?.jsonPrimitive?.boolean == true })
        val ext = all.first { it["package"]!!.jsonPrimitive.content.endsWith("." + (if (wanted == "1") "bakatsuki" else wanted)) }
        val url = ext["jar"]!!.jsonPrimitive.content
        val dir = File("build/manga-test").apply { mkdirs() }
        val file = File(dir, url.substringAfterLast('/')).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
        val loaded = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject
        println("NOVEL loaded $loaded")
        assertEquals(true, loaded["novel"]?.jsonPrimitive?.boolean)
        val src = loaded["sources"]!!.jsonArray[0].jsonObject
        assertEquals(true, src["novel"]?.jsonPrimitive?.boolean)
        val source = src["id"]!!.jsonPrimitive.content
        val items = System.getenv("FIND")?.let { q -> ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", q) }) }
            ?: ask("popular", buildJsonObject { put("source", source); put("page", 1) })
        val titles = items.jsonObject["items"]!!.jsonArray
        println("NOVEL titles ${titles.size}: ${titles.take(3)}")
        assertTrue(titles.isNotEmpty())
        // The first of them with chapters (a wiki's page may have none yet).
        val chapters = titles.take(6).asSequence().map { t -> ask("details", buildJsonObject { put("source", source); put("url", t.jsonObject["url"]!!); put("title", t.jsonObject["title"]!!); if (System.getenv("NO_MEMO") == null) t.jsonObject["memo"]?.let { put("memo", it) } }).jsonObject["chapters"]!!.jsonArray }.firstOrNull { it.isNotEmpty() } ?: JsonArray(emptyList())
        println("NOVEL chapters ${chapters.size}: ${chapters.lastOrNull()}")
        assertTrue(chapters.isNotEmpty())
        val text = ask("text", buildJsonObject { put("source", source); put("chapter", chapters.last()) }).jsonPrimitive.content
        println("NOVEL text ${text.length}: ${text.take(300)}")
        assertTrue(text.length > 200)
    }
}

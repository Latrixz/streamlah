import com.streamlah.manga.jvm.JvmHost
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * IReader's extensions (GitHub issue 30): IReader's list read, an extension's .jar for computers loaded (its own API,
 * Ktor's client on the host's OkHttp), a title's chapters and a chapter's text. Live: IREADER=1 (FreeWebNovel), or
 * IREADER=<package's middle> (allnovel, novelbin…), or IREADER=all for a sweep of the English ones; FIND=… searches first.
 */
class IReaderJvmTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }
    private val list = "https://raw.githubusercontent.com/IReaderorg/IReader-extensions/repov2/index.min.json"

    private fun read(ext: JsonObject, apk: Boolean = false): Int {
        val url = ext[if (apk) "apk" else "jar"]!!.jsonPrimitive.content
        val dir = File("build/manga-test").apply { mkdirs() }
        val name = ext["package"]!!.jsonPrimitive.content.filter { it.isLetterOrDigit() } + "-test-" + ext["version"]!!.jsonPrimitive.content + "." + url.substringAfterLast('.')
        val file = File(dir, name).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
        val loaded = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject
        println("IREADER loaded $loaded")
        assertEquals(true, loaded["novel"]?.jsonPrimitive?.boolean)
        val src = loaded["sources"]!!.jsonArray[0].jsonObject
        val source = src["id"]!!.jsonPrimitive.content
        val filters = ask("filters", buildJsonObject { put("source", source) })
        println("IREADER filters ${filters.toString().take(400)}")
        val items = System.getenv("FIND")?.let { q -> ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", q) }) }
            ?: ask("popular", buildJsonObject { put("source", source); put("page", 1) })
        val titles = items.jsonObject["items"]!!.jsonArray
        println("IREADER titles ${titles.size}: ${titles.take(2)}")
        assertTrue(titles.isNotEmpty(), "no titles")
        val details = titles.take(4).asSequence().map { t -> ask("details", buildJsonObject { put("source", source); put("url", t.jsonObject["url"]!!) }).jsonObject }.firstOrNull { it["chapters"]!!.jsonArray.isNotEmpty() }
        val chapters = details?.get("chapters")?.jsonArray ?: JsonArray(emptyList())
        println("IREADER ${details?.get("manga")?.toString()?.take(300)}")
        println("IREADER chapters ${chapters.size}: first ${chapters.firstOrNull()} last ${chapters.lastOrNull()}")
        assertTrue(chapters.isNotEmpty(), "no chapters")
        val text = ask("text", buildJsonObject { put("source", source); put("chapter", chapters.last()) }).jsonPrimitive.content
        println("IREADER text ${text.length}: ${text.take(300)}")
        assertTrue(text.length > 200, "no text")
        return text.length
    }

    @Test fun chapterText() {
        val wanted = System.getenv("IREADER") ?: return
        val index = ask("index", buildJsonObject { put("url", list) }).jsonObject
        val all = index["extensions"]!!.jsonArray.map { it.jsonObject }
        println("IREADER ${index["name"]}: ${all.size} extensions")
        assertTrue(all.size > 100 && all.all { it["novel"]?.jsonPrimitive?.boolean == true && it["jar"] != null })
        if (wanted == "all") {
            val results = all.filter { it["lang"]?.jsonPrimitive?.content == "en" }.take(System.getenv("IREADER_SWEEP")?.toInt() ?: 200).map { e ->
                e["name"]!!.jsonPrimitive.content to runCatching { read(e) }.fold({ "ok $it" }, { "FAIL ${it.message?.take(160)}" })
            }
            results.forEach { (n, r) -> println("IREADER SWEEP $n: $r") }
            println("IREADER SWEEP ${results.count { it.second.startsWith("ok") }} of ${results.size} read")
            return
        }
        val ext = all.first { it["package"]!!.jsonPrimitive.content == "ireader." + (if (wanted == "1") "freewebnovel" else wanted) + "." + (it["lang"]!!.jsonPrimitive.content.let { l -> if (l == "tr") "tu" else if (l == "id") "in" else if (l == "ja") "jp" else l }) }
        read(ext, apk = System.getenv("IREADER_APK") != null)
    }
}

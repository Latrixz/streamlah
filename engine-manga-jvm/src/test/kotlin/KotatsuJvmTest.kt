import com.streamlah.manga.jvm.JvmHost
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A real Kotatsu plugin (UMA's, as AnymeX and Usagi read it), its DEX made JVM classes by the engine's converter: its list,
 * then its sources each loaded as the app installs them, asked their rows, a search, a title, its chapters and a page's
 * picture. Sites change and go down: what is printed says which. KOTATSU_SOURCES names those to try (ASURASCANS,…).
 */
class KotatsuJvmTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }

    @Test fun readsAPlugin() {
        val url = System.getenv("KOTATSU_URL") ?: "https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"
        val index = ask("index", buildJsonObject { put("url", url); put("kotatsu", true) }).jsonObject
        val extensions = index["extensions"]!!.jsonArray.map { it.jsonObject }
        println("KOTATSU list ${index["name"]}: ${extensions.size} sources, first ${extensions.first()}")
        assertTrue(index["kotatsu"]!!.jsonPrimitive.boolean)
        // Asked again: not fetched again where it didn't change.
        val t0 = System.currentTimeMillis(); val again = ask("index", buildJsonObject { put("url", url); put("kotatsu", true) }).jsonObject
        println("KOTATSU list again in ${System.currentTimeMillis() - t0} ms"); assertEquals(extensions.size, again["extensions"]!!.jsonArray.size)
        assertTrue(extensions.size > 50, "a plugin's sources")
        assertEquals(1, extensions.map { it["apk"] }.toSet().size, "all of them the one file")

        val file = File("build/kotatsu-test/plugin-${url.hashCode()}.jar").apply { parentFile.mkdirs(); if (!exists()) java.net.URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
        val wanted = System.getenv("KOTATSU_SOURCES")?.split(",")?.map { it.trim().lowercase() } ?: listOf("mangadex", "weebcentral", "comick", "mangapark", "asurascans", "mangafire", "bato")
        val sweep = System.getenv("KOTATSU_SWEEP")?.toIntOrNull()
        val chosen = if (sweep != null) extensions.filter { it["lang"]?.jsonPrimitive?.content == "en" && it["nsfw"]?.jsonPrimitive?.boolean != true }.take(sweep) else extensions.filter { e -> e["package"]!!.jsonPrimitive.content.substringAfterLast('.') in wanted }.ifEmpty { extensions.filter { it["lang"]?.jsonPrimitive?.content == "en" }.take(6) }
        var read = 0
        for (e in chosen) {
            val pkg = e["package"]!!.jsonPrimitive.content
            try {
                val loaded = ask("load", buildJsonObject { put("path", file.absolutePath); putJsonArray("only") { add(pkg) } }).jsonObject
                val src = loaded["sources"]!!.jsonArray.single().jsonObject
                val source = src["id"]!!.jsonPrimitive.content
                println("KOTATSU $pkg loaded ${src.toString().take(300)}")
                println("KOTATSU $pkg settings ${ask("settings", buildJsonObject { put("source", source) }).toString().take(400)}")
                println("KOTATSU $pkg filters ${ask("filters", buildJsonObject { put("source", source) }).toString().take(500)}")
                val items = ask("popular", buildJsonObject { put("source", source); put("page", 1) }).jsonObject
                val list = items["items"]!!.jsonArray
                println("KOTATSU $pkg popular ${list.size} more=${items["more"]} ${list.firstOrNull()}")
                val next = ask("popular", buildJsonObject { put("source", source); put("page", 2) }).jsonObject["items"]!!.jsonArray
                println("KOTATSU $pkg popular page 2: ${next.size}, new ${next.count { it !in list }}")
                runCatching { ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", "solo") }).jsonObject["items"]!!.jsonArray }
                    .onSuccess { println("KOTATSU $pkg search ${it.size}") }.onFailure { println("KOTATSU $pkg search failed: ${it.message}") }
                val first = list.first().jsonObject
                val details = ask("details", buildJsonObject { put("source", source); put("url", first["url"]!!) }).jsonObject
                val chapters = details["chapters"]!!.jsonArray
                println("KOTATSU $pkg details ${details["manga"].toString().take(300)} web=${details["web"]} chapters ${chapters.size}: ${chapters.firstOrNull()}")
                val chapter = chapters.lastOrNull()?.jsonObject ?: continue
                val pages = ask("pages", buildJsonObject { put("source", source); put("chapter", chapter) }).jsonArray
                println("KOTATSU $pkg pages ${pages.size}: ${pages.firstOrNull()}")
                val p = pages.firstOrNull()?.jsonObject ?: continue
                val path = ask("image", buildJsonObject { put("source", source); put("index", p["index"]!!); put("url", p["url"]!!); p["image"]?.let { put("image", it) }; put("dir", File("build/kotatsu-test/pages").absolutePath) }).jsonPrimitive.content
                println("KOTATSU $pkg picture ${File(path).length()} bytes, ${size(File(path))}")
                // Covers as the list and the title's page give them (the app asks a WordPress small copy's whole one itself).
                println("KOTATSU $pkg cover list ${first["poster"] ?: first["thumbnail"] ?: first} page ${details["manga"]?.jsonObject?.let { it["poster"] ?: it["thumbnail"] }}")
                if (File(path).length() > 1000) { read++; println("KOTATSU READ $pkg") }
            } catch (t: Throwable) { println("KOTATSU FAILED $pkg: ${t.message?.take(200)}") }
        }
        println("KOTATSU $read of ${chosen.size} read")
        assertTrue(read > 0, "no source gave a page's picture")
    }
    /** A picture's width and height, as the reader will have it (ImageIO reads JPEG, PNG and GIF; others said as unknown). */
    private fun size(f: File) = runCatching { javax.imageio.ImageIO.read(f)?.let { "${it.width}x${it.height}" } }.getOrNull() ?: "size unknown (${f.readBytes().take(12).joinToString("") { "%02x".format(it) }})"
}

import com.streamlah.manga.jvm.JvmHost
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Komga (keiyoushi's .jar) against a stand-in of a Komga server that, as the real one, answers only once signed in, and
 * its client signs in only once turned away: the host says what that sign-in is (signIn), so that covers, asked for
 * outside the extension, are let in too (Discord, 2026-12-23: a Komga library showed no covers). And its read lists.
 */
class KomgaSignInTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }
    private val basic = "Basic " + Base64.getEncoder().encodeToString("reader:secret".toByteArray())
    private val cover = ByteArray(2048) { (it % 251).toByte() }

    private fun series(id: String, name: String) = """{"id":"$id","libraryId":"L1","name":"$name","created":"2024-01-01T00:00:00Z","lastModified":"2024-01-01T00:00:00Z",
        "fileLastModified":"2024-01-01T00:00:00Z","booksCount":1,
        "metadata":{"status":"ONGOING","created":null,"lastModified":null,"title":"$name","titleSort":"$name","summary":"","summaryLock":false,"readingDirection":"LEFT_TO_RIGHT",
        "readingDirectionLock":false,"publisher":"Marvel","publisherLock":false,"ageRating":null,"ageRatingLock":false,"language":"en","languageLock":false,"genres":[],"genresLock":false,"tags":[],"tagsLock":false},
        "booksMetadata":{"authors":[],"tags":[],"releaseDate":null,"summary":"","summaryNumber":"","created":"2024-01-01T00:00:00Z","lastModified":"2024-01-01T00:00:00Z"}}"""
    private fun page(items: List<String>) = """{"content":[${items.joinToString(",")}],"empty":${items.isEmpty()},"first":true,"last":true,"number":0,"numberOfElements":${items.size},"size":20,"totalElements":${items.size},"totalPages":1}"""

    @Test fun coversSignedIn() {
        val asked = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val path = x.requestURI.path
                synchronized(asked) { asked += "${x.requestMethod} $path ${x.requestHeaders.getFirst("Authorization") != null}" }
                if (x.requestHeaders.getFirst("Authorization") != basic) {
                    x.responseHeaders.add("WWW-Authenticate", "Basic realm=\"Komga\""); x.sendResponseHeaders(401, -1); x.close(); return@createContext
                }
                val (type, body) = when {
                    path.endsWith("/thumbnail") -> "image/jpeg" to cover
                    path == "/api/v1/libraries" -> "application/json" to """[{"id":"L1","name":"Comics"}]""".toByteArray()
                    path == "/api/v1/series/list" -> "application/json" to page(listOf(series("S1", "Infinity"), series("S2", "Avengers (1998)"))).toByteArray()
                    path == "/api/v1/readlists" -> "application/json" to page(listOf("""{"id":"R1","name":"Infinity Saga","summary":"","bookIds":["B1"],"createdDate":"2024-01-01T00:00:00Z","lastModifiedDate":"2024-01-01T00:00:00Z","filtered":false}""")).toByteArray()
                    path == "/api/v1/collections" -> "application/json" to page(listOf("""{"id":"C1","name":"Marvel Events","ordered":false,"seriesIds":["S1"],"createdDate":"2024-01-01T00:00:00Z","lastModifiedDate":"2024-01-01T00:00:00Z","filtered":false}""")).toByteArray()
                    path.startsWith("/api/v1/") && x.requestMethod == "GET" -> "application/json" to "[]".toByteArray()
                    else -> { x.sendResponseHeaders(404, -1); x.close(); return@createContext }
                }
                x.responseHeaders.add("Content-Type", type); x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val address = "http://127.0.0.1:${server.address.port}"
            val url = "https://github.com/keiyoushi/extensions/releases/download/0a06b5f-0/tachiyomi-all.komga-v1.6.77.jar"
            val dir = File("build/manga-test").apply { mkdirs() }
            val file = File(dir, url.substringAfterLast('/')).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
            fun load() = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject["sources"]!!.jsonArray.map { it.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "Komga" }
            val first = load()
            val source = first["id"]!!.jsonPrimitive.content
            fun set(key: String, value: String) = ask("setting", buildJsonObject { put("source", source); put("key", key); put("value", value) })
            set("Address", address); set("Username", "reader"); set("Password", "secret")
            // Its settings closed: it starts anew, as in the app.
            ask("unload", buildJsonObject { put("path", file.absolutePath) })
            val loaded = load()
            println("KOMGA loaded $loaded")
            val signIn = assertNotNull(loaded["signIn"]?.jsonObject, "a sign-in for its server")
            assertEquals("127.0.0.1", signIn["host"]!!.jsonPrimitive.content)
            assertEquals(server.address.port, signIn["port"]!!.jsonPrimitive.int)
            assertEquals(basic, signIn["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
            // Not sent anywhere while it was found.
            assertTrue(asked.none { it.startsWith("GET / ") }, "$asked")

            val items = ask("popular", buildJsonObject { put("source", source); put("page", 1) }).jsonObject["items"]!!.jsonArray.map { it.jsonObject }
            println("KOMGA popular $items")
            assertEquals(listOf("Infinity", "Avengers (1998)"), items.map { it["title"]!!.jsonPrimitive.content })
            val coverUrl = items[0]["cover"]!!.jsonPrimitive.content
            fun fetch(headers: Map<String, String>) = (URI(coverUrl).toURL().openConnection() as HttpURLConnection).run {
                headers.forEach { (k, v) -> setRequestProperty(k, v) }; responseCode
            }
            val headers = loaded["headers"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
            // As the app asked for it before: turned away.
            assertEquals(401, fetch(headers))
            assertEquals(200, fetch(headers + signIn["headers"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }))

            // Its read lists: Type › Read lists in its filters.
            val filters = ask("filters", buildJsonObject { put("source", source) }).jsonArray
            println("KOMGA filters $filters")
            val type = filters.indexOfFirst { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.contains("Type", true) == true || it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.contains("Search for", true) == true }
            assertTrue(type >= 0, "a Type filter in $filters")
            val values = filters[type].jsonObject["values"]!!.jsonArray.map { it.jsonPrimitive.content }
            val lists = values.indexOfFirst { it.contains("Read list", true) }
            assertTrue(lists >= 0, "$values")
            val found = ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", ""); put("set", buildJsonObject { put("$type", "$lists") }) }).jsonObject["items"]!!.jsonArray.map { it.jsonObject }
            println("KOMGA read lists $found")
            assertEquals(listOf("Infinity Saga"), found.map { it["title"]!!.jsonPrimitive.content })
            // Its collections and libraries, which it fetches as its filters are first asked for: there the first time, as the app asks once.
            assertTrue(filters.any { f -> f.jsonObject["name"]?.jsonPrimitive?.contentOrNull == "Collection" && "Marvel Events" in f.jsonObject["values"]!!.jsonArray.map { it.jsonPrimitive.content } }, "$filters")
            assertTrue(filters.any { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull == "Libraries" }, "$filters")
            assertTrue(filters.none { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "header" }, "$filters")
        } finally { server.stop(0) }
    }
}

import androidx.test.platform.app.InstrumentationRegistry
import com.streamlah.manga.boot.MangaRuntime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL

/** Real extensions from a real list, through the runtime DEX as the app has it. Addresses: instrumentation argument "apks". */
class MangaHostTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val host = MangaRuntime.of(context)!!
    private fun ask(method: String, params: JSONObject): Any = runBlocking {
        val a = JSONObject(host.call(JSONObject().put("method", method).put("params", params).toString()))
        if (a.has("error")) throw AssertionError("$method: ${a.get("error")}")
        a.get("result")
    }

    @Test fun readsAChapter() {
        val apks = InstrumentationRegistry.getArguments().getString("apks")
            ?: "https://github.com/keiyoushi/extensions/releases/download/b4f9106-1/tachiyomi-en.weebcentral-v1.6.27.apk"
        for (url in apks.split(",")) {
            val file = File(context.filesDir, url.substringAfterLast('/')).apply { if (exists()) setWritable(true); delete() }
            URL(url).openStream().use { i -> file.outputStream().use { i.copyTo(it) } }
            val loaded = ask("load", JSONObject().put("path", file.absolutePath)) as JSONObject
            println("MANGA loaded $loaded")
            val all = loaded.getJSONArray("sources")
            val source = (0 until all.length()).map { all.getJSONObject(it) }.first { it.getString("lang") in listOf("en", "all") }.getString("id")
            if ((0 until all.length()).any { all.getJSONObject(it).optBoolean("settings") }) {
                val set = ask("settings", JSONObject().put("source", source)) as JSONArray
                println("MANGA settings ${set.toString().take(300)}")
                val first = (0 until set.length()).map { set.getJSONObject(it) }.firstOrNull { it.getString("type") == "switch" }
                if (first != null) {
                    val after = ask("setting", JSONObject().put("source", source).put("key", first.getString("key")).put("value", !first.getBoolean("value"))) as JSONArray
                    val now = (0 until after.length()).map { after.getJSONObject(it) }.first { it.optString("key") == first.getString("key") }.getBoolean("value")
                    println("MANGA switch ${first.getString("key")} -> $now"); assertTrue(now != first.getBoolean("value"))
                    ask("setting", JSONObject().put("source", source).put("key", first.getString("key")).put("value", first.getBoolean("value")))
                }
            }
            val filtered = (ask("search", JSONObject().put("source", source).put("page", 1).put("query", "").put("set", JSONObject().put("0", "1"))) as JSONObject).getJSONArray("items")
            println("MANGA filtered ${filtered.length()}")
            val items = (ask("popular", JSONObject().put("source", source).put("page", 1)) as JSONObject).getJSONArray("items")
            println("MANGA popular ${items.length()}: ${items.optJSONObject(0)}")
            assertTrue(items.length() > 0)
            println("MANGA filters ${ask("filters", JSONObject().put("source", source)).toString().take(200)}")
            val found = (ask("search", JSONObject().put("source", source).put("page", 1).put("query", "one piece")) as JSONObject).getJSONArray("items")
            println("MANGA search ${found.length()}")
            val details = ask("details", JSONObject().put("source", source).put("url", items.getJSONObject(0).getString("url"))) as JSONObject
            val chapters = details.getJSONArray("chapters")
            println("MANGA details ${details.getJSONObject("manga").toString().take(200)} chapters ${chapters.length()} first ${chapters.optJSONObject(0)}")
            assertTrue(chapters.length() > 0)
            val pages = ask("pages", JSONObject().put("source", source).put("chapter", chapters.getJSONObject(0))) as JSONArray
            println("MANGA pages ${pages.length()} ${pages.optJSONObject(0)}")
            assertTrue(pages.length() > 0)
            val p = pages.getJSONObject(0)
            val path = ask("image", JSONObject(p.toString()).put("source", source).put("dir", File(context.cacheDir, "manga-test").absolutePath)) as String
            println("MANGA image $path ${File(path).length()}")
            assertTrue(File(path).length() > 1000)
        }
    }

    /** Tsundoku's novel extensions (NovelSourcery's, GitHub issue 25): loaded as Mihon's are, a chapter's text from fetchPageText. Instrumentation argument "novelApks". */
    @Test fun readsANovelChapter() {
        // Argument "noMemo": as for a title kept without what its extension keeps with it (issue 51: Kayn Scans).
        val keepsMemo = InstrumentationRegistry.getArguments().getString("noMemo") == null
        val url = InstrumentationRegistry.getArguments().getString("novelApks")
            ?: "https://github.com/NovelSourcery/extensions/releases/download/9d61d08/tachiyomi-en.bakatsuki-v1.6.10.apk"
        val file = File(context.filesDir, url.substringAfterLast('/')).apply { if (exists()) setWritable(true); delete() }
        URL(url).openStream().use { i -> file.outputStream().use { i.copyTo(it) } }
        val loaded = ask("load", JSONObject().put("path", file.absolutePath)) as JSONObject
        println("NOVEL loaded $loaded")
        assertTrue(loaded.optBoolean("novel"))
        val src = loaded.getJSONArray("sources").getJSONObject(0)
        assertTrue(src.optBoolean("novel"))
        val source = src.getString("id")
        val items = (ask("popular", JSONObject().put("source", source).put("page", 1)) as JSONObject).getJSONArray("items")
        println("NOVEL popular ${items.length()}")
        // The first of them with chapters (a wiki's page may have none yet).
        val chapters = (0 until minOf(6, items.length())).asSequence().map { i -> (ask("details", JSONObject().put("source", source).put("url", items.getJSONObject(i).getString("url")).put("title", items.getJSONObject(i).getString("title")).apply { if (keepsMemo) items.getJSONObject(i).optJSONObject("memo")?.let { put("memo", it) } }) as JSONObject).getJSONArray("chapters") }.first { it.length() > 0 }
        val text = ask("text", JSONObject().put("source", source).put("chapter", chapters.getJSONObject(chapters.length() - 1))) as String
        println("NOVEL text ${text.length}: ${text.take(200)}")
        assertTrue(text.length > 200)
    }

    /** A cookie for a whole site, given by its www (Wattpad's): the runtime's OkHttp asks its list of public suffixes. */
    @Test fun readsPublicSuffixes() {
        val loader = MangaRuntime::class.java.getDeclaredField("host").apply { isAccessible = true }.get(host)!!.javaClass.classLoader!!
        val urls = loader.loadClass("okhttp3.HttpUrl"); val cookies = loader.loadClass("okhttp3.Cookie")
        assertTrue("the runtime's own OkHttp", urls != okhttp3.HttpUrl::class.java)
        val url = urls.getMethod("get", String::class.java).invoke(null, "https://www.wattpad.com/")
        fun parsed(cookie: String) = cookies.getMethod("parse", urls, String::class.java).invoke(null, url, cookie)
        assertTrue(parsed("lang=1; path=/; domain=.wattpad.com") != null)
        assertTrue("not for all of .com", parsed("lang=1; path=/; domain=.com") == null)
    }

    /** IReader's extensions (GitHub issue 30): its .apk loaded on IReader's own API, a chapter's text. Instrumentation argument "ireaderApk". */
    @Test fun readsAnIReaderChapter() {
        val url = InstrumentationRegistry.getArguments().getString("ireaderApk")
            ?: "https://raw.githubusercontent.com/IReaderorg/IReader-extensions/repov2/apk/ireader-en-allnovelfull-v2.4.apk"
        val file = File(context.filesDir, url.substringAfterLast('/')).apply { if (exists()) setWritable(true); delete() }
        URL(url).openStream().use { i -> file.outputStream().use { i.copyTo(it) } }
        val loaded = ask("load", JSONObject().put("path", file.absolutePath)) as JSONObject
        println("IREADER loaded $loaded")
        assertTrue(loaded.optBoolean("novel") && loaded.optBoolean("ireader"))
        val source = loaded.getJSONArray("sources").getJSONObject(0).getString("id")
        val items = (ask("popular", JSONObject().put("source", source).put("page", 1)) as JSONObject).getJSONArray("items")
        println("IREADER popular ${items.length()}")
        val chapters = (0 until minOf(4, items.length())).asSequence().map { i -> (ask("details", JSONObject().put("source", source).put("url", items.getJSONObject(i).getString("url"))) as JSONObject).getJSONArray("chapters") }.first { it.length() > 0 }
        val text = ask("text", JSONObject().put("source", source).put("chapter", chapters.getJSONObject(chapters.length() - 1))) as String
        println("IREADER text ${text.length}: ${text.take(200)}")
        assertTrue(text.length > 200)
    }
}

package dev.akash.cs3engine

import android.content.Context
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.plugins.Plugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

/** mainPage pages one section at a time, as CloudStream's home rows do. */
class EngineMainPageTest {
    private object TestLoader : PluginLoader {
        override fun prepare(file: File) = PreparedPlugin(EngineMainPageTest::class.java.classLoader)
    }

    private fun cs3(className: String): File {
        val file = File.createTempFile("engine-main-page", ".cs3").apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"name":"Paged","pluginClassName":"$className","version":1}""".toByteArray())
            zip.closeEntry()
        }
        return file
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun Engine.sections(vararg pairs: Pair<String, Any?>) =
        (execute("mainPage", Json.mapper.valueToTree(mapOf(*pairs))) as Map<String, Any?>)["sections"] as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun urls(section: Map<String, Any?>) = (section["items"] as List<Map<String, Any?>>).map { it["url"] }

    @Test
    fun `a section's page is the one asked for, and says whether another follows`() = runBlocking {
        val engine = Engine(TestLoader, { Context() }, "test")
        val file = cs3(PagedPlugin::class.java.name)
        engine.execute("loadPlugin", Json.mapper.valueToTree(mapOf("path" to file.path)))
        try {
            val first = engine.sections("provider" to "Paged", "section" to "Latest", "plugin" to file.path).single()
            assertEquals("Latest", first["name"])
            assertEquals(true, first["hasNext"])
            assertEquals(listOf("https://paged.invalid/Latest/1/0", "https://paged.invalid/Latest/1/1"), urls(first))

            val last = engine.sections("provider" to "Paged", "section" to "Latest", "page" to 3, "plugin" to file.path).single()
            assertEquals(false, last["hasNext"])
            assertEquals(listOf("https://paged.invalid/Latest/3/0", "https://paged.invalid/Latest/3/1"), urls(last))

            // Without a section, every section, each with its own answer's hasNext.
            val all = engine.sections("provider" to "Paged", "page" to 2, "plugin" to file.path)
            assertEquals(listOf("Latest", "Popular"), all.map { it["name"] })
            assertEquals(listOf(true, false), all.map { it["hasNext"] })
        } finally {
            engine.execute("unloadPlugin", Json.mapper.valueToTree(mapOf("path" to file.path)))
        }
        Unit
    }

    /** Rows asked at once: together, but one by one for an extension that wants them so (sequentialMainPage). */
    @Test
    fun `an extension that wants its rows one by one gets them so`() = runBlocking {
        val engine = Engine(TestLoader, { Context() }, "test")
        val file = cs3(TurnsPlugin::class.java.name)
        engine.execute("loadPlugin", Json.mapper.valueToTree(mapOf("path" to file.path)))
        try {
            for ((name, most) in listOf("In turn" to 1, "At once" to 3)) {
                TurnsApi.most.set(0)
                coroutineScope { (1..3).map { async(Dispatchers.Default) { engine.sections("provider" to name, "section" to "$it", "plugin" to file.path) } }.awaitAll() }
                assertEquals(most, TurnsApi.most.get(), name)
            }
        } finally {
            engine.execute("unloadPlugin", Json.mapper.valueToTree(mapOf("path" to file.path)))
        }
        Unit
    }

    /** A Home that ends what it does at 30 s itself (NetMirror's names) isn't cut off there; an extension's own limit is kept, within reason. */
    @Test
    fun `a Home has a minute, or as long as its extension says`() {
        assertEquals(60_000L, Engine.mainPageLimit(null))
        assertEquals(90_000L, Engine.mainPageLimit(90_000L))
        assertEquals(5_000L, Engine.mainPageLimit(10L)); assertEquals(120_000L, Engine.mainPageLimit(3_600_000L))
    }
}

class TurnsPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(TurnsApi("In turn", true))
        registerMainAPI(TurnsApi("At once", false))
    }
}

class TurnsApi(override var name: String, turns: Boolean) : MainAPI() {
    override var mainUrl = "https://turns.invalid"
    override val hasMainPage = true
    override var sequentialMainPage = turns
    override val mainPage = mainPageOf("1" to "1", "2" to "2", "3" to "3")

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
        delay(200)
        now.decrementAndGet()
        return newHomePageResponse(request.name, emptyList(), hasNext = false)
    }

    companion object {
        val now = AtomicInteger()
        val most = AtomicInteger()
    }
}

class PagedPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(PagedApi())
    }
}

/** Latest has three pages, Popular two; each page two titles. */
class PagedApi : MainAPI() {
    override var name = "Paged"
    override var mainUrl = "https://paged.invalid"
    override val hasMainPage = true
    override val mainPage = mainPageOf("latest" to "Latest", "popular" to "Popular")

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val pages = if (request.name == "Latest") 3 else 2
        val items = (0..1).map { newMovieSearchResponse("${request.name} $page.$it", "$mainUrl/${request.name}/$page/$it", TvType.Movie) }
        return newHomePageResponse(request.name, items, hasNext = page < pages)
    }
}

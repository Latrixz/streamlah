package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A CloudStream backup made on an Android TV (CloudStream 4.9.1), trimmed to what is read. */
class CloudStreamImportTest {
    private val backup = javaClass.getResource("/cs3_backup_sample.json")!!.readText()

    @Test fun reads() {
        val b = parseCloudStreamBackup(backup)!!
        val lists = b.bookmarks.associate { it.item.name to it.list }
        assertEquals(CloudStreamBackup.WATCHING, lists["Frieren: Beyond Journey's End"])
        assertEquals(CloudStreamBackup.PLAN_TO_WATCH, lists["Queen of Tears"])
        val frieren = b.resume.first { it.item.source == "Rivestream" }
        assertEquals(1, frieren.season); assertEquals(5, frieren.episode); assertEquals(207879L, frieren.positionMs); assertEquals(1469960L, frieren.durationMs)
        val queen = b.resume.first { it.item.source == "Kisskh Asia" }
        assertNull(queen.season); assertEquals(4, queen.episode); assertEquals("https://kisskh.co/Drama/Queen-of-Tears?id=8714", queen.item.url)
        // Episode ids give season and episode: Frieren S1E5, Queen of Tears E4.
        assertTrue(b.seen.any { it.title == frieren.item.id && it.season == 1 && it.episode == 5 })
        assertTrue(b.seen.any { it.title == queen.item.id && it.season == null && it.episode == 4 })
        assertEquals(listOf("https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json"), b.repos)
    }

    @Test fun refusesOthers() {
        assertNull(parseCloudStreamBackup("not json"))
        assertNull(parseCloudStreamBackup("""{"datastore":{"_String":{}}}"""))
        assertNull(parseCloudStreamBackup("""{"something":"else"}"""))
    }

    /** A backup of two accounts, [many] series in the first: numbered as a series, as anime (dubbed or subbed, with and without a season), and a film. */
    private fun two(many: Int = 0): String {
        val store = buildJsonObject {
            fun text(k: String, v: JsonElement) = put(k, v.toString())
            fun left(account: Int, id: Long, name: String, source: String, type: String, d: Long, season: Int?, episode: Int, at: Long, pos: Long = 600_000) {
                text("download_header_cache/$id", buildJsonObject { put("name", name); put("url", "/$id"); put("apiName", source); put("type", type) })
                text("$account/result_resume_watching_2/$id", buildJsonObject { put("parentId", id); put("episodeId", id + d); put("episode", episode); put("season", season); put("updateTime", at) })
                text("$account/video_pos_dur/${id + d}", buildJsonObject { put("position", pos); put("duration", 1_200_000) })
            }
            text("data_store_helper/account_key_index", JsonPrimitive(0))
            text("data_store_helper/account", buildJsonArray { addJsonObject { put("keyIndex", 0); put("name", "Ann") }; addJsonObject { put("keyIndex", 1); put("name", "Anime") }; addJsonObject { put("keyIndex", 2); put("name", "Empty") } })
            left(0, 100_000_000, "World&#039;s Show", "Site", "TvSeries", 2 * 100_000 + 4, 2, 3, 50)
            left(0, 200_000_000, "Film", "Site", "Movie", 0, null, 0, 40)
            left(0, 300_000_000, "Elsewhere", "Gone Site", "TvSeries", 2, null, 1, 30)
            left(0, 400_000_000, "Down", "Site", "TvSeries", 2, null, 1, 20)
            // Its id is within reach of the show's above it: its positions are its own.
            left(0, 100_000_000 - 5_000_000, "Near", "Site", "TvSeries", 2, null, 1, 10)
            left(1, 500_000_000, "Sub", "Site", "Anime", 1_000_002, null, 2, 60)
            left(1, 600_000_000, "Seasoned", "Site", "Anime", 10_001, 1, 1, 70)
            text("1/video_pos_dur/501000001", buildJsonObject { put("position", 1_190_000); put("duration", 1_200_000) })
            repeat(many) { left(0, 1_000_000_000L + it * 20_000_000L, "Many $it", "Site", "TvSeries", 2, null, 1, 1000L + it) }
        }
        return buildJsonObject { putJsonObject("datastore") { put("_String", store) } }.toString()
    }

    /** Each account apart, an episode's id read by how its source numbers them. */
    @Test fun accountsAndNumbers() {
        val b = parseCloudStreamBackup(two())!!
        assertEquals(listOf("Ann" to 5, "Anime" to 2), b.accounts.map { it.name to it.titles })
        assertEquals(5, b.resume.size); val by = b.resume.associateBy { it.item.id }
        assertEquals("World's Show", by[100_000_000]!!.item.name); assertNull(by[200_000_000]!!.episode)
        fun seen(x: CloudStreamBackup) = x.seen.map { Triple(it.title, it.season, it.episode) }.toSet()
        assertEquals(setOf(Triple(100_000_000L, 2, 3), Triple(300_000_000L, null, 1), Triple(400_000_000L, null, 1), Triple(95_000_000L, null, 1)), seen(b))
        val all = b.of(b.accounts); assertEquals(7, all.resume.size); assertEquals(600_000_000, all.resume.first().item.id)
        assertEquals(setOf(Triple(500_000_000L, null, 1), Triple(500_000_000L, null, 2), Triple(600_000_000L, 1, 1)), seen(b.of(listOf(b.accounts[1]))))
    }

    /** All of Keep watching is there before any page is opened; what plays each comes after, a page that fails leaves its title in place, and a second import doubles nothing. */
    @Test fun allAtOnce() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val dir = kotlin.io.path.createTempDirectory("cs").toFile()
        try {
            val kit = Installed(PluginInfo("site", "Site", "s.cs3"), "site", listOf(Source("Site", "site", types = listOf("TvSeries"))), "k")
            val files = java.util.concurrent.ConcurrentHashMap(mapOf("saved.json" to Json.encodeToString(Saved.serializer(), Saved(installed = listOf(kit)))))
            val open = CompletableDeferred<Unit>(); val opened = java.util.concurrent.ConcurrentHashMap.newKeySet<String>(); val most = java.util.concurrent.atomic.AtomicInteger(); val now = java.util.concurrent.atomic.AtomicInteger()
            val s = Store(object : Platform by DesktopPlatform(dir, dir, scope) {
                override suspend fun read(name: String): String? = files[name]
                override suspend fun write(name: String, text: String) { files[name] = text }
                override suspend fun engine(request: String): String {
                    val o = Json.parseToJsonElement(request).jsonObject; val p = o["params"]!!.jsonObject
                    if (o["method"]!!.jsonPrimitive.content != "load") return """{"id":1,"result":{"providers":[{"name":"Site","hasMainPage":false,"sections":[]}]}}"""
                    val url = p["url"]!!.jsonPrimitive.content
                    most.accumulateAndGet(now.incrementAndGet(), ::maxOf); open.await(); delay(5); now.decrementAndGet(); opened += url
                    return when (url) {
                        "/400000000" -> """{"id":1,"error":"HTTP 503"}"""
                        "/200000000" -> """{"id":1,"result":{"name":"Film","dataUrl":"film"}}"""
                        "/100000000" -> """{"id":1,"result":{"name":"Show","episodes":[{"name":"One","season":1,"episode":3,"data":"s1e3"},{"name":"Two","season":2,"episode":3,"data":"s2e3"}]}}"""
                        else -> """{"id":1,"result":{"name":"X","episodes":[{"episode":1,"data":"e1"},{"episode":2,"data":"e2"}]}}"""
                    }
                }
            }, scope); s.start().join()
            val b = parseCloudStreamBackup(two(many = 150))!!
            val said = withTimeout(20_000) { s.importCloudStream(s.planCloudStream(b)) }
            assertEquals(155, s.saved.history.size); assertTrue(opened.isEmpty(), "in before any page came")
            assertTrue("Gone Site" in said && "155" in said, said)
            fun p(id: Long) = s.saved.history.single { it.title.url == "/$id" }
            val show = p(100_000_000); assertTrue(show.unplaced); assertEquals(2, show.season); assertEquals(3, show.number); assertEquals(600_000, show.positionMs)
            assertTrue(resume(show) is Screen.DetailsOf); assertEquals(.5f, s.saved.marks[show.title.key]!!["2:3"])
            open.complete(Unit)
            withTimeout(60_000) { while (s.saved.history.count { it.unplaced } > 2 || p(400_000_000).checkedAt == 0L) delay(20) }
            assertTrue(most.get() <= 4)
            assertEquals("s2e3", p(100_000_000).data); assertEquals(600_000, p(100_000_000).positionMs); assertEquals(50, p(100_000_000).at); assertEquals("film", p(200_000_000).data)
            assertTrue(resume(p(100_000_000)) is Screen.Play)
            // One whose page failed, and one whose source isn't here, stay.
            assertEquals(setOf("Down", "Elsewhere"), s.saved.history.filter { it.unplaced }.map { it.title.name }.toSet())
            val again = s.importCloudStream(s.planCloudStream(b)); assertEquals(155, s.saved.history.size); assertEquals("s2e3", p(100_000_000).data); assertFalse("155" in again, again)
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    /** A place whose title isn't played yet goes to the other devices as it is, and comes back the same. */
    @Test fun unplacedTravels() {
        val names = SourceNames(listOf(Installed(PluginInfo("site", "Site", "s.cs3"), "site", listOf(Source("Site", "site", types = listOf("TvSeries"))), "r")), emptyMap())
        val p = Progress(Title("Show", "/1", "site/Site", type = "TvSeries"), "", null, 600_000, 1_200_000, 50, 2, 3)
        val back = progress(form(p, null, names)!!, names)!!
        assertTrue(back.unplaced); assertEquals(2, back.season); assertEquals(3, back.number); assertEquals(600_000, back.positionMs)
    }
}

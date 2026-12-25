package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** TVBox links: the services such a link names, read through their own APIs as one source, each title once ([TvBoxShelf]). */
class TvBoxTest {
    private val link = "https://tv.kept.dpdns.org/vod"
    private val a = "https://a.example/api.php/provide/vod/"; private val b = "https://b.example/api.php/provide/vod"

    /** As people write them: comments, commas at the ends, a tab inside a name, programs (csp_) that can't be read, a service twice. */
    private val config = "\uFEFF//made by hand\n" + """{"spider":"./jar/x.jar;md5;1","wallpaper":"https://x.example/w.jpg",
        "sites":[ {"key":"csp_A","name":"程序","type":3,"api":"csp_Wild"}, // a program
          {"key":"a","name":"甲｜SW采集","type":1,"api":"${a}?ac=list","categories":["短剧"],},
          {"key":"b","name":"乙资源	華哥","type":0,"api":"$b/at/xml/"}, {"key":"a2","name":"又甲","type":1,"api":"https://a.example/api.php/seaxml/vod/"},
          {"key":"d","name":"丁资源","type":1,"api":"https://dead.example/api.php/provide/vod/"}, ],
        "parses":[{"name":"x","type":0,"url":"https://jx.example/?url="}], }"""

    private fun vod(id: Int, name: String, type: String, year: String, douban: Int, line: String, more: String = "") =
        """{"vod_id":$id,"vod_name":"$name","type_name":"$type","vod_year":"$year","vod_douban_id":$douban,"vod_time":"2026-12-24 10:00:${10 + id % 50}","vod_pic":"https://p.example/$id.jpg","vod_play_from":"web$$${'$'}m3u8","vod_play_url":"第01集${'$'}https://s.example/share/$id$$${'$'}$line"$more}"""
    private fun eps(host: String, n: Int, id: Int) = (1..n).joinToString("#") { "第${it.toString().padStart(2, '0')}集${if (it == n && n > 2) "完结" else ""}${'$'}https://$host/$id/$it/index.m3u8" }
    private fun page(vararg v: String, pages: Int = 1, total: Int = v.size) = """{"code":1,"msg":"ok","page":"1","pagecount":$pages,"limit":"20","total":$total,"list":[${v.joinToString(",")}]}"""
    private fun classes(vararg c: Triple<Int, Int, String>, total: Int) = """{"code":1,"total":$total,"list":[],"class":[${c.joinToString(",") { """{"type_id":${it.first},"type_pid":${it.second},"type_name":"${it.third}"}""" }}]}"""

    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var down = setOf<String>()
    private fun net() = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += url
            // A browser gets nothing, as the real ones do.
            if (headers["User-Agent"] != "okhttp/4.12.0") return Answer(200, ByteArray(0))
            val text = if (url == link) config else if (down.any { it in url }) null else answer(url)
            return text?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(500, ByteArray(0))
        }
        override suspend fun follow(url: String): Pair<String, String> = throw Exception("HTTP 500")
        override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = null
    }
    private fun answer(url: String): String? {
        val q = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val first = url.startsWith(a); if (!first && !url.startsWith(b)) return null
        if (q["ac"] == "list") return if (first) classes(Triple(1, 0, "电视剧"), Triple(2, 0, "电影"), Triple(11, 1, "内地剧"), Triple(12, 1, "韩剧"), Triple(21, 2, "动作片"), Triple(9, 0, "伦理片"), Triple(8, 0, "短剧"), Triple(81, 8, "古装仙侠"), Triple(82, 8, "擦边短剧"), total = 900)
            else classes(Triple(1, 0, "连续剧"), Triple(13, 1, "国产剧"), Triple(6, 0, "电影片"), Triple(61, 6, "动作片"), Triple(3, 0, "综艺片"), Triple(31, 3, "大陆综艺"), total = 5000)
        val drama = if (first) vod(101, "庆余年 第二季", "内地剧", "2024", 34937650, eps("a", 2, 101), ""","vod_remarks":"更新至第02集","vod_actor":"张若昀,李沁","vod_director":"孙皓","vod_douban_score":"7.2","vod_content":"<p>范闲&nbsp;假死。</p>"""")
            else vod(7, "庆余年第2季", "国产剧", "2024–", 34937650, eps("b", 3, 7), ""","vod_remarks":"全3集"""")
        val cantonese = vod(8, "庆余年第二季粤语", "国产剧", "2024", 34937650, eps("b", 3, 8))
        val film = if (first) vod(201, "疾速：终局", "动作片", "2023", 1001, "TC${'$'}https://a/201/index.m3u8", ""","vod_remarks":"TC抢先"""") else vod(20, "疾速·终局", "动作片", "2023", 0, "国语${'$'}https://b/20/a.m3u8#粤语${'$'}https://b/20/b.m3u8")
        val nsfw = vod(301, "庆余夜", "伦理片", "2020", 0, eps("a", 1, 301))
        q["ids"]?.let { id -> return page(*listOf(drama, film, cantonese).filter { "\"vod_id\":$id," in it }.toTypedArray()) }
        q["wd"]?.let { w -> return page(*listOfNotNull(drama.takeIf { "庆余年".startsWith(w) || it.contains(w) }, cantonese.takeIf { !first && "庆余年".startsWith(w) }, nsfw.takeIf { first && "庆余".startsWith(w.take(2)) }, film.takeIf { w == "疾速" }, vod(90, "好声音", "大陆综艺", "2026", 88, "20261220期${'$'}https://b/90/1.m3u8#20261213期${'$'}https://b/90/2.m3u8").takeIf { !first && w == "好声音" }).toTypedArray()) }
        return when (q["t"]) {
            "11" -> if (q["year"] == "2023") page(vod(103, "旧剧", "内地剧", "2023", 5, eps("a", 1, 103)), total = 40) else if (q["pg"] == "2") page(vod(102, "第二页", "内地剧", "2025", 6, eps("a", 1, 102)), pages = 2, total = 400) else page(drama, pages = 2, total = 400)
            "12" -> page(vod(110, "韩国的", "韩剧", "2026", 77, eps("a", 1, 110)), total = 100)
            "13" -> page(drama, cantonese, total = 3000)
            "21", "61" -> page(film)
            "31" -> page(vod(90, "好声音", "大陆综艺", "2026", 88, "20261220期${'$'}https://b/90/1.m3u8#20261213期${'$'}https://b/90/2.m3u8"))
            "81" -> page(vod(120, "仙", "古装仙侠", "2026", 0, eps("a", 1, 120)))
            else -> page()
        }
    }
    private fun shelf(site: SiteMap? = null, p: Platform = net()) = TvBoxShelf(p, MediaServer("site-t", ServerKind.Website, "TVBox kept", link, site = site ?: SiteMap(works = true, api = TvBox.API, rows = TvBox.rows(link), boxes = listOf(BoxService("甲", a, true, 900), BoxService("乙", b, false, 5000)))))

    @Test fun reads() {
        assertTrue(TvBox.isConfig(config))
        assertEquals(listOf("甲" to a, "乙" to "$b/", "丁" to "https://dead.example/api.php/provide/vod/"), TvBox.services(config).map { it.name to it.url })
        // Base64 after a few letters, as some are given.
        assertTrue(TvBox.isConfig("abcdefgh**" + java.util.Base64.getEncoder().encodeToString("""{"sites":[{"key":"a","type":1,"api":"$a"}]}""".toByteArray())))
        // Lists of extensions, add-ons and pages aren't one.
        for (x in listOf("", "<html>sites urls</html>", """{"name":"x","pluginLists":["https://x"]}""", """{"id":"a","version":"1","name":"sites"}""", """[{"sites":[]}]""", """{"sites":[]}""")) assertFalse(TvBox.isConfig(x), x)
    }

    /** Several links told apart: whose each is, after "TVBox". */
    @Test fun names() {
        assertEquals("TVBox anbox118", TvBox.nameFor("https://tv.anbox118.dpdns.org/vod"))
        assertEquals("TVBox swhtv", TvBox.nameFor("https://raw.githubusercontent.com/swhtv/box/main/a.json"))
        assertEquals("TVBox swhtv", TvBox.nameFor("https://proxy.example/https://raw.githubusercontent.com/swhtv/box/main/a.json"))
        assertEquals("TVBox ok321", TvBox.nameFor("http://ok321.top/tv")); assertEquals("TVBox 10.0.0.2", TvBox.nameFor("http://10.0.0.2:99/tv"))
        assertTrue(TvBox.sameLink("http://x.example/tv", "https://x.example/tv/")); assertFalse(TvBox.sameLink("https://x.example/a", "https://x.example/b"))
    }

    @Test fun alikeNames() {
        assertEquals("庆余年第二季", boxName("庆余年 第2季")); assertEquals("庆余年", boxName("庆余年第一季")); assertEquals("the boys", boxName("The Boys")); assertEquals("复仇者联盟4终局之战", boxName("复仇者联盟4：终局之战"))
        assertEquals(listOf("庆余年", "庆余年第二季"), boxWords("庆余年第二季"))
        for (x in listOf("第03集", "3", "第3集完结", "第3集大结局")) assertEquals(3, BoxEpisode(x, "").number, x); assertEquals("20261220", BoxEpisode("20261220期", "").key); assertNull(BoxEpisode("20261220期", "").number)
    }

    /** Looked at: what it is, those that answer, the one with filters before the one with more. */
    @Test fun looked() = runBlocking<Unit> {
        val p = net(); val said = LinkedHashMap<SiteStep, StepSaid>()
        val map = lookAtSite(p, p.dom!!, link, { emptyList() }) { s, x -> said[s] = x }
        assertTrue(map.works && map.tvBox); assertEquals(listOf("甲", "乙", "丁"), map.boxes.map { it.name })
        assertEquals(listOf(true, false, false), map.boxes.map { it.filters }); assertEquals(0, map.boxes.last().total)
        assertEquals(tr("{1} of {2} services answer", 2, 3), said[SiteStep.Opens]!!.note)
        assertEquals(SiteStep.entries.toSet(), said.filterValues { it.state == StepState.Done }.keys)
        // Kept from a shared set as it was, but for anything that isn't such a service's address.
        assertEquals(map, map.taken())
        assertEquals(emptyList(), map.copy(boxes = listOf(BoxService("x", "file:///etc/passwd"), BoxService("y", "https://y.example/a"))).taken().boxes)
    }

    @Test fun rowsAndFolders() = runBlocking<Unit> {
        val s = shelf(); val rows = s.rows()
        assertEquals(listOf("电视剧", "电影", "综艺", "短剧"), rows.map { it.name })
        assertEquals(setOf("庆余年 第二季", "韩国的"), rows[0].items.map { it.name }.toSet()); assertTrue(rows[0].more)
        assertEquals("AsianDrama", rows[0].items[0].type); assertEquals("Movie", rows[1].items[0].type); assertEquals("Cam", rows[1].items[0].quality)
        assertEquals(listOf("第二页"), s.page(rows[0].section!!, 2).items.map { it.name }.filter { it != "韩国的" })
        val folders = s.categories(); assertEquals(listOf("drama", "movie", "variety", "short"), folders.map { it.id })
        assertEquals(listOf("国产剧", "韩国剧"), folders[0].filters[0].options.map { it.value }); assertEquals(listOf("type", "year", "end"), folders[0].filters.map { it.key })
        assertTrue(folders.flatMap { it.filters }.flatMap { it.options }.none { it.label in setOf("伦理片", "擦边短剧") })
        assertEquals(listOf("旧剧"), s.categoryPage(folders[0], mapOf("type" to "国产剧", "year" to "2023"), "", 1).items.map { it.name })
        assertEquals(listOf("韩国的"), s.categoryPage(folders[0], mapOf("type" to "韩国剧"), "", 1).items.map { it.name })
        assertEquals(emptyList(), s.categoryPage(folders[1], emptyMap(), "庆余年", 1).items)
        // The first service gone: the next one's.
        down = setOf("a.example"); assertEquals(listOf("庆余年第2季", "庆余年第二季粤语"), shelf().page(rows[0].section!!, 1).items.map { it.name }.sorted())
        down = setOf("a.example", "b.example"); assertFailsWith<ServerError> { shelf().rows() }
    }

    /** One looked at again, with a service more: its new folders are all there at once, not after a restart; a new name asks nothing again. */
    @Test fun foldersAnew() = runBlocking<Unit> {
        val dir = java.nio.file.Files.createTempDirectory("tvbox").toFile(); val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val mine = net(); val files = DesktopPlatform(dir, dir, scope)
        val store = Store(object : Platform by files {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = mine.send(url, headers, body, method)
            override suspend fun follow(url: String) = mine.follow(url)
        }, scope).also { it.start().join() }
        fun kept(all: Boolean) = MediaServer("site-t", ServerKind.Website, "TVBox kept", link, site = SiteMap(works = true, api = TvBox.API, rows = TvBox.rows(link),
            boxes = listOfNotNull(BoxService("甲", a, true, 900).takeIf { all }, BoxService("乙", b, false, 5000))))
        suspend fun folders(n: Int) = kotlinx.coroutines.withTimeoutOrNull(20_000) { while (store.categories["$SERVER_PLUGIN/TVBox kept"]?.size != n) kotlinx.coroutines.delay(20) }.let { store.categories["$SERVER_PLUGIN/TVBox kept"]?.size }
        store.keepServer(kept(false), null); store.choose(store.sources.first { it.server == "site-t" }); assertEquals(3, folders(3))
        store.keepServer(kept(true), null); store.showHome(); assertEquals(4, folders(4))
        store.websites.rename(store.saved.servers.single(), "Mine"); assertEquals(4, store.categories["$SERVER_PLUGIN/TVBox kept"]?.size)
    }

    /** One kept as films only (the add card's switch, before): everything it has, all the same. */
    @Test fun wasFilmsOnly() = runBlocking<Unit> {
        val site = SiteMap(works = true, kind = "Movie", api = TvBox.API, rows = TvBox.rows(link).filter { "movie" in it.url }, boxes = listOf(BoxService("甲", a, true, 900), BoxService("乙", b, false, 5000)))
        val s = shelf(site); assertEquals(listOf("电视剧", "电影", "综艺", "短剧"), s.rows().map { it.name }); assertEquals(4, s.categories().size)
        assertEquals("AsianDrama", s.search("庆余年").first().type); assertTrue("Anime" in site.types && "TvSeries" in site.types)
    }

    /** The service whose server gives its list soonest is played first, not the one that played most here before; one that gives none, last. */
    @Test fun soonestFirst() = runBlocking<Unit> {
        val slow = net(); val p = object : Platform by slow {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer =
                if (url.startsWith("https://a/")) { kotlinx.coroutines.delay(900); Answer(200, ByteArray(9)) } else if (url.startsWith("https://b/")) Answer(200, ByteArray(9)) else slow.send(url, headers, body, method)
        }
        val s = shelf(p = p); val d = s.details(Title("庆余年 第二季", "tvbox:s:2024:庆余年第二季", "server/TVBox kept")); kotlinx.coroutines.delay(1500)
        val l = s.streams(d.episodes[0].data).links; assertEquals(listOf("甲", "乙"), l.map { it.name }); assertTrue(l[0].waits >= 900 && l[1].waits < 600 && l.all { it.wholeList }, "$l")
        val most = { h: String -> if (h == streamHost(l[0].url)) HostRecord(0.99, false) else null }
        assertEquals(listOf("乙", "甲"), ranked(l, 0, host = most).map { it.name }); assertEquals(listOf("甲", "乙"), ranked(l.map { it.copy(waits = 0) }, 0, host = most).map { it.name })
        // None give one: as they came, neither before the other.
        val none = shelf(); none.details(Title("庆余年 第二季", "tvbox:s:2024:庆余年第二季", "server/TVBox kept")); kotlinx.coroutines.delay(300)
        assertEquals(1, none.streams(d.episodes[0].data).links.map { it.waits }.distinct().size)
    }

    /** Found on every service at once, each title once; the Cantonese one is its own; nothing NSFW. */
    @Test fun search() = runBlocking<Unit> {
        val got = shelf().search("庆余年")
        assertEquals(listOf("庆余年 第二季", "庆余年第二季粤语"), got.map { it.name }); assertEquals("tvbox:s:2024:庆余年第二季", got[0].url)
    }

    @Test fun plays() = runBlocking<Unit> {
        // Opened after a restart, from Keep watching: nothing remembered of where it is.
        val t = Title("庆余年 第二季", "tvbox:s:2024:庆余年第二季", "server/TVBox kept")
        val s = shelf(); val d = s.details(t)
        assertEquals(listOf(1, 2, 3), d.episodes.map { it.number }); assertEquals("范闲 假死。", d.plot); assertEquals(7.2, d.title.score); assertEquals("Completed", d.status)
        assertEquals(t.key, d.title.key); assertEquals(listOf("张若昀", "李沁", "孙皓"), d.cast.map { it.name })
        assertEquals(listOf("甲" to "https://a/101/1/index.m3u8", "乙" to "https://b/7/1/index.m3u8"), shelf().streams(d.episodes[0].data).links.map { it.name to it.url })
        // Only one has the newest.
        assertEquals(listOf("乙"), s.streams(d.episodes[2].data).links.map { it.name })
        down = setOf("a.example"); assertEquals(listOf("乙"), shelf().streams(d.episodes[0].data).links.map { it.name })
        down = emptySet()
        val f = shelf(); val film = f.search("疾速").single(); val fd = f.details(film)
        assertTrue(fd.episodes.isEmpty()); assertEquals(listOf("甲", "乙 · 国语", "乙 · 粤语"), f.streams(fd.movieData!!).links.map { it.name })
        val v = f.details(Title("好声音", "tvbox:s:2026:好声音", "x")); assertEquals(listOf("20261213期", "20261220期"), v.episodes.map { it.name })
    }

    /** A real link: TVBOX=https://… FIND=庆余年. */
    @Test fun live() = runBlocking<Unit> {
        val at = System.getenv("TVBOX") ?: return@runBlocking
        val dir = java.nio.file.Files.createTempDirectory("tvbox").toFile(); val p = DesktopPlatform(dir, dir, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        fun <T> timed(what: String, f: suspend () -> T): T { val t = System.nanoTime(); return runBlocking { f() }.also { println("== $what: ${(System.nanoTime() - t) / 1_000_000} ms") } }
        val store = Store(p, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)).also { it.start().join() }
        assertTrue(assertIs<LinkIs.OfSite>(timed("pasted") { store.whatIs(at) }).box)
        val map = timed("look") { lookAtSite(p, p.dom!!, at, { emptyList() }) { s, x -> if (x.state != StepState.Running) println("$s ${x.state} ${x.note}") } }
        map.boxes.forEach { println("  $it") }
        val s = shelf(map, p)
        val rows = timed("rows") { s.rows() }; rows.forEach { r -> println("${r.name} (${r.items.size}, more ${r.more}): " + r.items.take(6).joinToString { "${it.name} ${it.year} ${it.type} ${it.score} ${it.quality}" }) }
        val cats = timed("folders") { s.categories() }; cats.forEach { c -> println("${c.name}: " + c.filters.joinToString { f -> f.name + "=" + f.options.take(30).joinToString("/") { it.label } }) }
        for (n in 1..3) timed("drama 2023 page $n") { s.categoryPage(cats[0], mapOf("type" to "国产剧", "year" to "2023"), "", n) }.let { println(it.items.joinToString { t -> "${t.name} ${t.year}" }) }
        val hits = timed("search") { s.search(System.getenv("FIND") ?: "庆余年第二季") }; println(hits.take(12).joinToString("\n") { "  ${it.name} ${it.year} ${it.url}" })
        for (t in listOf(hits.first(), rows[1].items.first())) { val d = timed("details") { shelf(map, p).details(t) }
            println("${d.title.name}: ${d.episodes.size} episodes, film ${d.movieData}, ${d.status}, ${d.tags}, ${d.cast.take(4).map { it.name }}, ${d.minutes}, ${d.plot?.take(80)}")
            val l = timed("streams") { s.streams(d.movieData ?: d.episodes.first().data) }.links; l.forEach { x -> println("  ${x.name} ${runCatching { p.send(x.url, x.headers, null, null).let { "${it.code} ${it.text.take(20).replace("\n", " ")}" } }.getOrElse { it.message }} ${x.url}") } }
    }
}

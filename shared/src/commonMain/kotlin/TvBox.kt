package com.streamlah

import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** One of the services a TVBox link names, read through its own API (MacCMS's, which nearly all of them speak). */
@Serializable data class BoxService(
    val name: String,
    /** Its API's address, what is asked put after it. */
    val url: String,
    /** It gives only a year's titles, or only the finished ones, when asked (few do). */
    val filters: Boolean = false,
    /** How many titles it said it has; 0 where it didn't answer when the link was looked at. */
    val total: Int = 0,
)

/**
 * TVBox links: the JSON such apps (TVBox, OK影视, FongMi) read, naming many services at once. Those that are plain APIs are read
 * here, all as one source; those that are the apps' own programs (csp_…, a jar) can't be, and nothing of theirs is run.
 */
object TvBox {
    const val API = "tvbox"
    /** A title's address here: no page of a site, as any of the services may have it. */
    const val SCHEME = "tvbox:"
    /** These servers answer apps only: a browser gets an empty page. */
    val asApp = mapOf("User-Agent" to "okhttp/4.12.0")

    /** As people write these by hand: comments, commas at the ends, names without quotes. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    internal val json = Json { isLenient = true; ignoreUnknownKeys = true; allowComments = true; allowTrailingComma = true }

    private fun objectIn(text: String): JsonObject? {
        val t = text.trim().removePrefix("\uFEFF").trim()
        // Some are given as Base64 after a few letters and "**".
        val at = t.indexOf("**")
        val plain = if (!t.startsWith("{") && !t.startsWith("/") && at in 0..40) runCatching { Base64.Mime.decode(t.substring(at + 2)).decodeToString() }.getOrNull() ?: return null else t
        if (!plain.contains('{')) return null
        return runCatching { json.parseToJsonElement(plain.trim()) as? JsonObject }.getOrNull()
    }

    /** Whether [text] is what a TVBox link gives: its services, or other such links. */
    fun isConfig(text: String): Boolean = (text.contains("sites") || text.contains("urls") || text.contains("**")) && objectIn(text)?.let { sitesIn(it) != null || linksIn(it).isNotEmpty() } == true
    private fun sitesIn(o: JsonObject): List<JsonObject>? = o.jObjs("sites").filter { it["api"] != null && (it["key"] != null || it["name"] != null) }.takeIf { it.isNotEmpty() }
    private fun linksIn(o: JsonObject): List<String> = o.jObjs("urls").mapNotNull { it.jStr("url") }.filter { it.startsWith("http") }

    /** The services of [text] that can be read here, each once. */
    fun services(text: String): List<BoxService> = objectIn(text)?.let(::sitesIn).orEmpty().mapNotNull { s ->
        val type = s.jInt("type"); val api = s.jStr("api")?.let(::apiAddress)
        if (type != null && type != 0 && type != 1 || api == null) null
        else BoxService(shortName(s.jStr("name") ?: s.jStr("key").orEmpty()).ifEmpty { siteName(api) }, api)
    }.distinctBy { hostIn(it.url) }

    /** [u] where it is such an API's address, as its JSON is asked for: some are named by their XML, or with what is asked already on them. */
    fun apiAddress(u: String): String? {
        val a = u.trim().takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } ?: return null
        val bare = a.substringBefore('?').substringBefore('#').replace(Regex("/at/(xml|json)/?$", RegexOption.IGNORE_CASE), "/").replace("/seaxml/vod", "/provide/vod")
        return bare.takeIf { it.contains("/provide/vod", true) && hostIn(it) != null }
    }

    /** A service's own name out of what a link's maker calls it ("魔都｜SW采集", "光速资源 華哥"). */
    private fun shortName(x: String): String {
        val words = x.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val w = words.firstOrNull { it.replace(Regex("资源|采集|影视|APP", RegexOption.IGNORE_CASE), "").isNotEmpty() } ?: return ""
        return w.replace(Regex("(资源|采集)(网|站)?$"), "").take(24)
    }

    /** What the link at [address] gives, asked as such an app asks. */
    private suspend fun ask(platform: Platform, address: String): String? = try {
        withTimeoutOrNull(12_000) { platform.send(address, asApp, null).takeIf { it.ok }?.text }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** The services of [address]: a TVBox link's, or the one whose API it is; null where it is neither. */
    suspend fun at(platform: Platform, address: String): List<BoxService>? {
        apiAddress(address)?.let { return listOf(BoxService(siteName(it), it)) }
        // GitHub's files also by their mirror, where GitHub is blocked.
        val text = ask(platform, address)?.takeIf(::isConfig)
            ?: (if ("github" in address) try { platform.follow(address).second.takeIf(::isConfig) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else null) ?: return null
        val o = objectIn(text) ?: return null
        if (sitesIn(o) != null) return services(text).take(MOST)
        return linksIn(o).take(6).mapNotNull { ask(platform, it) }.flatMap(::services).distinctBy { hostIn(it.url) }.take(MOST)
    }
    private const val MOST = 24

    private val shared = setOf("dpdns", "workers", "pages", "vercel", "netlify", "eu", "github", "ddns", "duckdns", "nyc", "us", "cloudns", "onrender", "surge", "serv00", "x10")
    private val plain = setOf("www", "tv", "tvbox", "box", "vod", "api", "cdn", "m", "raw", "live", "dl", "file", "files", "static")
    /** What a link is called until the person names it: "TVBox" and whose it is, so several are told apart ("TVBox anbox118"). */
    fun nameFor(address: String): String {
        val owner = Regex("(?:raw\\.githubusercontent\\.com|github\\.com|cdn\\.jsdelivr\\.net/gh|gitee\\.com|gitlab\\.com)/([^/?#]+)", RegexOption.IGNORE_CASE).find(address)?.groupValues?.get(1)
        val host = hostIn(address) ?: return "TVBox"
        val parts = host.split('.').filter { it.isNotEmpty() }
        val word = owner ?: if (parts.all { p -> p.all { it.isDigit() } }) host else {
            val own = parts.dropLast(1)
            own.lastOrNull { it !in shared && it !in plain && it.length > 2 } ?: own.lastOrNull { it !in shared } ?: host
        }
        return "TVBox " + word.take(24)
    }

    /** Whether [a] and [b] are one link (one address may hold many, as GitHub's does). */
    fun sameLink(a: String, b: String) = a.substringAfter("://").trimEnd('/').equals(b.substringAfter("://").trimEnd('/'), true)

    /** The rows its Home has (and folders its categories are), each a [BoxFolder]. */
    fun rows(address: String) = BoxFolder.entries.map { SiteRow(it.word, "$address#$API=${it.id}") }
}

/** What the services sort their titles by, theirs named alike: [word] is theirs, said in the app's language ([said]). */
enum class BoxFolder(val id: String, val word: String) {
    Dramas("drama", "电视剧"), Movies("movie", "电影"), Anime("anime", "动漫"), Variety("variety", "综艺"), Shorts("short", "短剧")
}

/** A service's kind of title, by the name every service's is known by here. */
private class BoxType(val id: String, val name: String, val folder: BoxFolder)

/** What services call the same kind of title, as one. */
private val alike = mapOf("内地剧" to "国产剧", "大陆剧" to "国产剧", "港澳剧" to "香港剧", "港剧" to "香港剧", "台剧" to "台湾剧", "韩剧" to "韩国剧", "日剧" to "日本剧", "泰剧" to "泰国剧", "马泰剧" to "泰国剧", "美剧" to "欧美剧",
    "中国动漫" to "国产动漫", "日本动漫" to "日韩动漫", "记录片" to "纪录片", "动画电影" to "动画片", "动漫电影" to "动画片", "家庭篇" to "家庭片", "年代穿越" to "穿越年代", "国产综艺" to "大陆综艺", "内地综艺" to "大陆综艺")
private val shortKinds = setOf("古装仙侠", "现代都市", "穿越年代", "言情总裁", "重生民国", "反转爽剧", "脑洞悬疑", "AI漫剧")
/** The ones that only hold others: their own list is empty. */
private val holders = setOf("电影", "电影片", "电视剧", "连续剧", "综艺", "综艺片", "动漫", "动漫片", "短剧")
/** Not titles to watch, or NSFW: a website's titles can't be marked so, and these aren't shown at all. */
private val leftOut = Regex("伦理|里番|擦边|福利|情色|写真|成人|三级|色情|预告|解说|资讯|新闻|公告|短片|体育|赛事|足球|篮球|网球|台球|斯诺克")
/** The order their kinds come in: what most look for first. */
private val typeOrder = listOf("国产剧", "韩国剧", "欧美剧", "日本剧", "香港剧", "台湾剧", "泰国剧", "海外剧", "动作片", "喜剧片", "爱情片", "科幻片", "剧情片", "恐怖片", "悬疑片", "犯罪片", "惊悚片", "战争片", "灾难片", "奇幻片", "动画片",
    "国产动漫", "日韩动漫", "欧美动漫", "大陆综艺", "日韩综艺", "港台综艺", "欧美综艺").withIndex().associate { it.value to it.index }

private fun folderOf(name: String, parent: String?): BoxFolder? = when {
    leftOut.containsMatchIn(name) || parent != null && leftOut.containsMatchIn(parent) -> null
    "短剧" in name || parent == "短剧" || name in shortKinds -> BoxFolder.Shorts
    // Films drawn are films, whichever of the two a service has them under.
    name.endsWith("片") && name != "动漫片" && name != "综艺片" || "电影" in name -> BoxFolder.Movies
    "动漫" in name || "动画" in name || "番" in name -> BoxFolder.Anime
    "综艺" in name -> BoxFolder.Variety
    name.endsWith("剧") -> BoxFolder.Dramas
    parent != null -> folderOf(parent, null)
    else -> null
}

private fun typesIn(o: JsonObject): List<BoxType> {
    val all = o.jObjs("class").mapNotNull { c -> val id = c.jStr("type_id"); val name = c.jStr("type_name")?.trim(); if (id == null || name.isNullOrEmpty()) null else Triple(id, name, c.jStr("type_pid")) }
    val names = all.associate { it.first to it.second }
    val withChildren = all.mapNotNull { it.third }.toSet()
    val got = all.mapNotNull { (id, name, pid) -> folderOf(name, names[pid])?.let { BoxType(id, (alike[name] ?: name).let { n -> if (n == "未分类") "其他" else n }, it) to (id in withChildren || name in holders) } }
    // One that holds others is left out where they are there; a service with nothing under it keeps it.
    return got.filter { (t, holds) -> !holds || got.none { (x, h) -> !h && x.folder == t.folder } }.map { it.first }.distinctBy { it.name }.sortedBy { typeOrder[it.name] ?: 99 }
}

/** A title as one service has it. */
private class BoxVod(val at: BoxService, val id: String, val name: String, val year: Int?, val douban: String?, val folder: BoxFolder?, val type: String, val o: JsonObject) {
    val film = folder == BoxFolder.Movies
    val plain = boxName(name)
    val time = o.jStr("vod_time").orEmpty()
    /** Cut or voiced otherwise: its own title, though all that is known of it is the same. */
    val variant = variants.findAll(name).map { it.value }.sorted().joinToString("")
    val url get() = "${TvBox.SCHEME}${if (film) "f" else "s"}:${year ?: ""}:$plain"
    /** Its episodes by what each is called, in order: "3", or a day's ("20241103期"). */
    val episodes: List<BoxEpisode> by lazy {
        val from = o.jStr("vod_play_from").orEmpty().split("$$$"); val lines = o.jStr("vod_play_url").orEmpty().split("$$$").map(::boxEpisodes)
        // One of its lines is the video itself; the others are its web player's pages.
        (lines.withIndex().filter { (_, l) -> l.any { ".m3u8" in it.url } }.maxByOrNull { (i, l) -> l.size * 2 + (if ("m3u8" in from.getOrElse(i) { "" }) 1 else 0) }
            ?: lines.withIndex().firstOrNull { (_, l) -> l.any { it.url.substringBefore('?').endsWith(".mp4", true) } })?.value.orEmpty()
            .filter { ".m3u8" in it.url || ".mp4" in it.url }.let { l -> val at = l.mapNotNull { it.order }; if (at.size > 1 && at.first() > at.last()) l.reversed() else l }
    }
}
internal class BoxEpisode(val name: String, val url: String) {
    /** What it is called whichever service has it: "第03集", "3" and "第3集完结" are one. */
    val key: String = name.replace(Regex("(大结局|全剧终|完结|终|完|end)$", RegexOption.IGNORE_CASE), "").ifBlank { name }.replace(Regex("[第集期话話回\\s]"), "").trimStart('0').ifEmpty { "0" }.lowercase()
    val number: Int? = key.toIntOrNull()?.takeIf { it < 5000 }
    /** Its place among the others: its number, or its day. */
    val order: Long? = key.takeWhile { it in '0'..'9' }.toLongOrNull()
}
internal fun boxEpisodes(line: String): List<BoxEpisode> = line.split('#').mapNotNull { p ->
    val at = p.indexOf("http"); if (at < 0) return@mapNotNull null
    BoxEpisode(p.substring(0, at).trim().trimEnd('$').trim(), p.substring(at).trim())
}

private val variants = Regex("粤语|国语|普通话|英语|日语|泰语|中配|特别版|导演剪辑|未删减|番外")
private val season = Regex("第([一二三四五六七八九十]|\\d{1,2})[季部]")
private const val DIGITS = "一二三四五六七八九十"
private fun han(c: Char) = c.code >= 0x2E80
/** A name as every service would have it: no marks, no spaces between Chinese words, a season always "第二季", the first one's unsaid. */
internal fun boxName(x: String): String {
    val b = StringBuilder()
    for (c in x.trim().lowercase()) { if (c.isLetterOrDigit()) { if (b.isNotEmpty() && b.last() == ' ' && (han(c) || b.length > 1 && han(b[b.length - 2]))) b.deleteAt(b.length - 1); b.append(c) } else if (b.isNotEmpty() && b.last() != ' ') b.append(' ') }
    return season.replace(b.toString().trim()) { m ->
        val n = m.groupValues[1].toIntOrNull() ?: (DIGITS.indexOf(m.groupValues[1]) + 1)
        if (m.value.endsWith("部")) m.value else if (n == 1) "" else "第${DIGITS.getOrNull(n - 1) ?: n}季"
    }.trim()
}
/** What to search a service for to find [plain] ([boxName]) there, where a mark or a space stands in its own name: the whole, then its start. */
internal fun boxWords(plain: String): List<String> {
    val base = plain.replace(season, "").trim().ifEmpty { plain }
    val start = if (base.any(::han)) base.take(4) else base.substringBefore(' ').takeIf { it.length >= 3 } ?: base
    return listOf(base, start, plain).distinct()
}
internal fun boxPlot(x: String?): String? = x?.replace(Regex("<br\\s*/?>|</p>", RegexOption.IGNORE_CASE), "\n")?.replace(Regex("<[^>]*>"), "")
    ?.replace("&nbsp;", " ")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&#39;", "'")?.replace(Regex("&(ldquo|rdquo);"), "\"")?.replace(Regex("&(hellip|mdash|middot);"), "…")
    ?.replace(Regex("[ \\t\\u3000\\u00A0]+"), " ")?.replace(Regex("\\s*\\n\\s*"), "\n")?.trim()?.ifEmpty { null }

/**
 * A TVBox link's services as one source: its lists from the first that answers, its search over all of them with each title
 * once, and a title's video from every one that has it, so where one stops the player goes on with the next.
 */
class TvBoxShelf(private val platform: Platform, private val server: MediaServer) : ServerShelf {
    private val source get() = server.sourceId
    /** What asks the services: one that is slow is left behind, not waited for. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var services: List<BoxService> = server.site?.boxes.orEmpty()
    /** The services that didn't answer lately, with when: asked last for a while. */
    private val quiet = HashMap<String, Long>()
    private val types = HashMap<String, List<BoxType>>()
    /** Where titles shown lately are: by their address, each service's own number for it. */
    private val known = LinkedHashMap<String, Map<String, String>>()
    private val found = LinkedHashMap<String, Pair<Long, List<BoxVod>>>()
    private var readAgain = 0L
    private val room = Semaphore(8)

    private fun silent(): ServerError = ServerError(tr("{1} didn't answer", server.shown))

    /** The services to ask, those that answered before those that lately didn't. */
    private suspend fun order(): List<BoxService> = lock.withLock { val now = platform.now(); services.sortedBy { s -> if ((quiet[s.url] ?: 0) > now - QUIET_MS) 1 else 0 } }

    /** The link read again, once in a while: its maker adds services to it and takes them away. */
    private fun refresh() {
        val now = platform.now()
        if (now - readAgain < DAY_MS) return
        readAgain = now
        scope.launch {
            delay(5_000)
            val got = runCatching { TvBox.at(platform, server.address) }.getOrNull() ?: return@launch
            lock.withLock { val have = services.map { hostIn(it.url) }.toSet(); services = services + got.filter { hostIn(it.url) !in have } }
        }
    }

    /** How long each service's video server took to give a list, by its host, with when: which is played first ([Stream.waits]). */
    private val took = HashMap<String, Pair<Long, Int>>()
    /** Each of [urls]' servers timed, all at once, unless it was lately: as a title opens, so that Play begins with the soonest. */
    private fun time(urls: List<String>) = scope.launch {
        for (u in urls.filter { ".m3u8" in it }.distinctBy(::hostOf)) launch {
            val host = hostOf(u); val from = platform.now()
            if (lock.withLock { (took[host]?.first ?: 0L) > from - TOOK_MS }) return@launch
            val got = try { withTimeoutOrNull(NO_ANSWER_MS.toLong()) { platform.send(u, TvBox.asApp, null).ok } == true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            lock.withLock { took[host] = platform.now() to if (got) (platform.now() - from).toInt().coerceAtLeast(1) else NO_ANSWER_MS }
        }
    }

    private suspend fun ask(s: BoxService, what: String): JsonObject? {
        val got = try { room.withPermit { withTimeoutOrNull(9_000) { platform.send("${s.url}?$what", TvBox.asApp, null).takeIf { it.ok }?.text } }?.let { TvBox.json.parseToJsonElement(it.removePrefix("\uFEFF")) as? JsonObject } }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        lock.withLock { if (got == null) quiet[s.url] = platform.now() else quiet.remove(s.url) }
        return got
    }
    private suspend fun typesOf(s: BoxService): List<BoxType>? {
        lock.withLock { types[s.url] }?.let { return it }
        val got = ask(s, "ac=list")?.let(::typesIn)?.takeIf { it.isNotEmpty() } ?: return null
        lock.withLock { types[s.url] = got }
        return got
    }

    private fun vods(s: BoxService, o: JsonObject?): List<BoxVod> = o?.jObjs("list").orEmpty().mapNotNull { v ->
        val id = v.jStr("vod_id"); val name = v.jStr("vod_name")?.trim(); val type = v.jStr("type_name")?.trim().orEmpty()
        if (id == null || name.isNullOrEmpty() || leftOut.containsMatchIn(type) || v.jStr("vod_class")?.let { Regex("伦理|情色|里番|三级|色情").containsMatchIn(it) } == true) null
        else BoxVod(s, id, name, v.jStr("vod_year")?.let { Regex("(19|20)\\d\\d").find(it)?.value?.toInt() }, v.jStr("vod_douban_id")?.takeIf { it.length > 3 }, folderOf(type, null), alike[type] ?: type, v)
    }
    private fun more(o: JsonObject?, page: Int) = (o?.jInt("pagecount") ?: 0) > page

    private fun typeOf(v: BoxVod): String = when (v.folder) {
        BoxFolder.Movies -> if (v.type == "动画片") "AnimeMovie" else "Movie"; BoxFolder.Anime -> "Anime"
        BoxFolder.Dramas -> if (v.type == "欧美剧" || v.type == "海外剧") "TvSeries" else "AsianDrama"; else -> "TvSeries"
    }
    private fun title(v: BoxVod) = Title(v.name, v.url, source, pictureOf(v), type = typeOf(v), year = v.year,
        score = v.o.jNum("vod_douban_score")?.takeIf { it > 0 && it <= 10 }, quality = if (v.film) qualityOf(v.o.jStr("vod_remarks")) else null)
    private fun pictureOf(v: BoxVod) = v.o.jStr("vod_pic")?.trim()?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { it.startsWith("http") }
    private fun qualityOf(x: String?): String? = x?.uppercase()?.let { r -> when { Regex("\\b(TC|TS|CAM|HDTC|HDTS)|抢先|枪版").containsMatchIn(r) -> "Cam"; "4K" in r || "2160" in r -> "4K"; "HD" in r || "1080" in r || "蓝光" in r -> "HD"; else -> null } }

    private fun same(a: BoxVod, b: BoxVod): Boolean = a.film == b.film && a.variant == b.variant &&
        (a.douban != null && a.douban == b.douban || a.plain == b.plain && (a.year == null || b.year == null || kotlin.math.abs(a.year - b.year) <= 1))

    /** Each title once, as the first service that has it says it; where the others have it kept for when it is opened. */
    private suspend fun once(all: List<BoxVod>): List<Title> {
        val groups = ArrayList<MutableList<BoxVod>>()
        for (v in all) groups.firstOrNull { g -> same(g[0], v) }?.add(v) ?: groups.add(mutableListOf(v))
        lock.withLock {
            for (g in groups) { val url = g[0].url; known[url] = known.remove(url).orEmpty() + g.reversed().associate { it.at.url to it.id } }
            while (known.size > 1500) known.remove(known.keys.first())
        }
        return groups.map { title(it[0]) }.distinctBy { it.url }
    }

    /** A page of [folder] from the first service that has it: of [type] alone, or of its kinds together, the newest first. */
    private suspend fun list(folder: BoxFolder, type: String?, page: Int, extra: String = "", some: Int = 99): Page {
        val asked = order().let { l -> if (extra.isEmpty()) l else l.filter { it.filters } }
        var answered = false
        for (s in asked) {
            val here = typesOf(s)?.filter { it.folder == folder } ?: continue
            val want = if (type == null) here.take(some) else here.filter { it.name == type }
            if (want.isEmpty()) continue
            val got = want.map { t -> scope.async { ask(s, "ac=detail&t=${encodePart(t.id)}&pg=$page$extra") } }.awaitAll()
            if (got.all { it == null }) continue
            answered = true
            val vods = got.flatMap { vods(s, it) }.let { l -> if ("sort_direction=asc" in extra) l.sortedBy { it.time } else l.sortedByDescending { it.time } }
            // The first service without any may only be short of them: the next is asked, on the first page.
            if (vods.isEmpty() && page == 1 && s !== asked.last()) continue
            return Page(once(vods), got.any { more(it, page) })
        }
        if (!answered) throw silent()
        return Page(emptyList(), false)
    }

    private fun folderIn(section: String) = section.substringAfter("#${TvBox.API}=", "").let { id -> BoxFolder.entries.firstOrNull { it.id == id } }

    override suspend fun rows(): List<Row> = rows {}
    override suspend fun rows(some: (List<Row>) -> Unit): List<Row> {
        refresh()
        // The first service is found once, not by every row for itself.
        for (s in order()) if (typesOf(s) != null) break
        val out = ArrayList<Row>(); var failed: Throwable? = null
        for ((r, d) in TvBox.rows(server.address).map { r -> r to scope.async { runCatching { page(r.url, 1) } } }) {
            val p = d.await().getOrElse { failed = it; null } ?: continue
            if (p.items.isNotEmpty()) { out += Row(r.name, p.items, r.url, p.more); some(out.toList()) }
        }
        if (out.isEmpty()) throw failed ?: silent()
        return out
    }

    /** A row of Home: the three kinds most look for in it (all of a folder's are in its category). */
    override suspend fun page(section: String, page: Int): Page = list(folderIn(section) ?: return Page(emptyList(), false), null, page, some = 3)

    override suspend fun search(query: String): List<Title> = searchPage(query, 1).items
    override suspend fun searchPage(query: String, page: Int): Page = find(query, page) { true }
    private suspend fun find(query: String, page: Int, fits: (BoxVod) -> Boolean): Page {
        val q = query.trim().ifEmpty { return Page(emptyList(), false) }
        val asked = order()
        val got = gather(asked, 3_000) { s -> ask(s, "ac=detail&wd=${encodePart(q)}&pg=$page")?.let { o -> vods(s, o) to more(o, page) } }
        if (got.isEmpty()) throw silent()
        val plain = boxName(q)
        // As the link orders its services, those named so first.
        val all = asked.mapNotNull { s -> got[s]?.first }.flatten().filter(fits)
        return Page(once(all).sortedBy { t -> val n = boxName(t.name); if (n == plain) 0 else if (n.startsWith(plain)) 1 else 2 }, got.values.any { it.second })
    }

    /** What each of [from] gives to [what], all asked at once: until every one has answered, or [after] ms from the first good one. */
    private suspend fun <T : Any> gather(from: List<BoxService>, after: Long, good: (T) -> Boolean = { true }, what: suspend (BoxService) -> T?): Map<BoxService, T> {
        val waiting: MutableMap<BoxService, Deferred<T?>> = from.associateWith { s -> scope.async { what(s) } }.toMutableMap()
        val out = LinkedHashMap<BoxService, T>(); var until = Long.MAX_VALUE
        try {
            while (waiting.isNotEmpty()) {
                val left = if (until == Long.MAX_VALUE) 30_000L else until - platform.now()
                if (left <= 0) break
                val (s, r) = withTimeoutOrNull(left) { select<Pair<BoxService, T?>> { waiting.forEach { (s, d) -> d.onAwait { s to it } } } } ?: break
                waiting.remove(s)
                if (r != null) { out[s] = r; if (until == Long.MAX_VALUE && good(r)) until = platform.now() + after }
            }
        } finally { waiting.values.forEach { it.cancel() } }
        return out
    }

    /** A title's address taken apart: a film or not, its year, its name. */
    private class Sought(url: String) {
        val film = url.startsWith("${TvBox.SCHEME}f:")
        val year = url.removePrefix(TvBox.SCHEME).split(':').getOrNull(1)?.toIntOrNull()
        val plain = url.removePrefix(TvBox.SCHEME).split(':', limit = 3).getOrNull(2).orEmpty()
        fun isIt(v: BoxVod) = v.film == film && v.plain == plain && (year == null || v.year == null || kotlin.math.abs(v.year - year) <= 1)
    }

    /** [url]'s title on every service that has it and answers in time, the link's first one first. */
    private suspend fun everywhere(url: String): List<BoxVod> {
        lock.withLock { found[url]?.takeIf { platform.now() - it.first < FOUND_MS }?.second }?.let { return it }
        val t = Sought(url); val ids = lock.withLock { known[url].orEmpty() }; val asked = order()
        val got = gather<BoxVod>(asked, 2_500, { it.episodes.isNotEmpty() }) { s ->
            ids[s.url]?.let { id -> vods(s, ask(s, "ac=detail&ids=${encodePart(id)}")).firstOrNull { it.id == id }?.let { return@gather it } }
            for (w in boxWords(t.plain)) {
                val o = ask(s, "ac=detail&wd=${encodePart(w)}") ?: return@gather null
                vods(s, o).filter(t::isIt).maxByOrNull { it.episodes.size }?.let { return@gather it }
            }
            null
        }
        val all = asked.mapNotNull { got[it] }.filter { it.episodes.isNotEmpty() }
        if (all.isEmpty()) return got.values.toList()
        lock.withLock { found[url] = platform.now() to all; while (found.size > 12) found.remove(found.keys.first()) }
        return all
    }

    override suspend fun details(t: Title): Details {
        val all = everywhere(t.url)
        time(all.mapNotNull { v -> v.episodes.firstOrNull()?.url })
        val main = all.firstOrNull { it.url == t.url } ?: all.firstOrNull() ?: throw silent()
        fun first(k: String) = (listOf(main) + all).firstNotNullOfOrNull { v -> v.o.jStr(k)?.trim()?.takeIf { it.isNotEmpty() && it != "0" } }
        val longest = all.maxByOrNull { it.episodes.size } ?: main
        val shown = title(main).copy(name = t.name, url = t.url, source = t.source, poster = t.poster ?: all.firstNotNullOfOrNull(::pictureOf), type = t.type ?: typeOf(main), year = t.year ?: main.year)
        val film = main.film
        val eps = if (film) emptyList() else longest.episodes.distinctBy { it.key }.map { e -> Episode(e.name.takeIf { e.number == null && it.isNotEmpty() }, null, e.number, "${t.url}#${e.key}", null, null, null) }
        val tags = (listOf(main.type) + first("vod_class").orEmpty().split(Regex("[,，/、\\s]+"))).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 12 }.distinct().take(6)
        fun people(k: String) = first(k).orEmpty().split(Regex("[,，/、]|\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() && it != "未知" && it != "内详" }.distinct()
        val remarks = all.mapNotNull { it.o.jStr("vod_remarks") }
        val status = if (film) null else if (remarks.any { "完结" in it || Regex("^全\\d+[集期]").containsMatchIn(it) }) "Completed" else if (remarks.any { "更新" in it || "连载" in it }) "Ongoing" else null
        return Details(shown, boxPlot(first("vod_content")) ?: boxPlot(first("vod_blurb")), null, tags, first("vod_duration")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }?.takeIf { it in 5..400 },
            if (film && all.any { it.episodes.isNotEmpty() }) "${t.url}#" else null, eps, emptyList(), people("vod_actor").take(20).map { Person(it, null, null) } + people("vod_director").take(3).map { Person(it, null, tr("Director")) }, status)
    }

    /** Every service that has it, each a stream: where one stops, the player goes on with the next. */
    override suspend fun streams(data: String): Streams {
        val url = data.substringBefore('#'); val key = data.substringAfter('#', "")
        val links = everywhere(url).flatMap { v ->
            // A film's are its versions ("国语", "粤语"); an episode is one.
            val mine = if (key.isEmpty()) v.episodes.take(4) else listOfNotNull(v.episodes.firstOrNull { it.key == key })
            mine.map { e -> Stream(if (mine.size > 1 && e.name.isNotEmpty()) "${v.at.name} · ${e.name}" else v.at.name, e.url, 0, if (".m3u8" in e.url) "M3U8" else "VIDEO", emptyMap(), false, from = v.at.name, wholeList = ".m3u8" in e.url) }
        }.distinctBy { it.url }
        // The soonest first, where they were timed: one not timed (or still being) after those that answered.
        val times = lock.withLock { links.map { took[hostOf(it.url)]?.second } }
        return Streams(if (times.all { it == null }) links else links.mapIndexed { i, l -> l.copy(waits = times[i] ?: NO_ANSWER_MS) }, emptyList())
    }

    override suspend fun categories(): List<Category> {
        val got = gather(order(), 1_500) { s -> typesOf(s) }
        if (got.isEmpty()) throw silent()
        val filters = lock.withLock { services.any { it.filters } }
        val now = platform.todayAt().take(4).toIntOrNull() ?: 2026
        return BoxFolder.entries.mapNotNull { f ->
            val names = got.values.flatten().filter { it.folder == f }.map { it.name }.distinct().sortedBy { typeOrder[it] ?: 99 }
            if (names.isEmpty()) return@mapNotNull null
            Category(f.id, f.word, listOfNotNull(
                CategoryFilter("type", "类型", names.map { Choice(it, it) }).takeIf { names.size > 1 },
                CategoryFilter("year", "年份", (now downTo now - 25).map { Choice("$it", "$it") }).takeIf { filters },
                CategoryFilter("end", "状态", listOf(Choice("1", "已完结"), Choice("0", "连载中"))).takeIf { filters && f != BoxFolder.Movies },
            ), if (filters) listOf(Choice("desc", "最新"), Choice("asc", "最早")) else emptyList())
        }
    }

    override suspend fun categoryPage(category: Category, filters: Map<String, String>, query: String, page: Int): Page {
        val f = BoxFolder.entries.firstOrNull { it.id == category.id } ?: return Page(emptyList(), false)
        if (query.isNotBlank()) return find(query, page) { v -> v.folder == f && filters["type"].let { it == null || it == v.type } && filters["year"].let { it == null || it == v.year?.toString() } }
        val extra = filters["year"]?.let { "&year=${encodePart(it)}" }.orEmpty() + (filters["end"]?.let { "&isend=" + encodePart(it) } ?: "") + (if (filters["sort"] == "asc") "&sort_direction=asc" else "")
        return list(f, filters["type"], page, extra)
    }

    companion object { private const val QUIET_MS = 10 * 60_000L; private const val FOUND_MS = 10 * 60_000L; private const val DAY_MS = 24 * 60 * 60_000L
        private const val TOOK_MS = 10 * 60_000L; private const val NO_ANSWER_MS = 8_000 }
}

/**
 * A TVBox link looked at: each of its services asked at once whether it answers, how much it has and whether it can give one
 * year's titles alone; those that can come first (its folders' filters are theirs), then those with the most.
 */
internal suspend fun lookAtTvBox(platform: Platform, address: String, services: List<BoxService>, told: (SiteStep, StepSaid) -> Unit): SiteMap {
    suspend fun ask(s: BoxService, what: String): JsonObject? = try { withTimeoutOrNull(10_000) { platform.send("${s.url}?$what", TvBox.asApp, null).takeIf { it.ok }?.text }?.let { TvBox.json.parseToJsonElement(it.removePrefix("\uFEFF")) as? JsonObject } }
        catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    val seen = kotlinx.coroutines.coroutineScope { services.map { s -> async {
        val list = ask(s, "ac=list") ?: return@async s
        val t = typesIn(list).firstOrNull() ?: return@async s
        val all = ask(s, "ac=detail&t=${encodePart(t.id)}&pg=1")?.jInt("total") ?: 0
        val year = ask(s, "ac=detail&t=${encodePart(t.id)}&pg=1&year=2023")?.jInt("total") ?: 0
        // One that takes no notice gives the same; one that hardly knows its titles' years, next to none.
        s.copy(filters = year in 1 until all && year * 100 >= all, total = maxOf(list.jInt("total") ?: 0, all, 1))
    } }.awaitAll() }.sortedWith(compareByDescending<BoxService> { it.total > 0 }.thenByDescending { it.filters }.thenByDescending { it.total })
    val alive = seen.count { it.total > 0 }
    if (alive == 0) {
        told(SiteStep.Opens, StepSaid(StepState.None, tr("A TVBox link, but none of its services can be read here")))
        SiteStep.entries.drop(1).forEach { told(it, StepSaid(StepState.None)) }
        return SiteMap()
    }
    told(SiteStep.Opens, StepSaid(StepState.Done, tr("{1} of {2} services answer", alive, seen.size)))
    val map = SiteMap(search = seen.first().url + "?ac=detail&wd={q}", rows = TvBox.rows(address), works = true, episodes = true, api = TvBox.API, boxes = seen)
    val shelf = TvBoxShelf(platform, MediaServer(id = "look", name = "TVBox", address = address, kind = ServerKind.Website, site = map))
    told(SiteStep.Rows, StepSaid(StepState.Running))
    val rows = try { shelf.rows() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    told(SiteStep.Rows, if (rows.isNotEmpty()) StepSaid(StepState.Done, counted(rows.size, "row")) else StepSaid(StepState.None, tr("None on its first page")))
    told(SiteStep.Search, StepSaid(StepState.Running))
    val first = rows.firstOrNull()?.items.orEmpty().take(3)
    var word: String? = null; var hits = emptyList<Title>()
    for (t in first) { word = boxWords(boxName(t.name)).first(); hits = try { shelf.search(word) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }; if (hits.isNotEmpty()) break }
    told(SiteStep.Search, if (hits.isNotEmpty()) StepSaid(StepState.Done, tr("{1} titles found for “{2}”", hits.size, word!!)) else StepSaid(StepState.None, tr("None found")))
    told(SiteStep.Episodes, StepSaid(StepState.Running))
    var details: Details? = null
    for (t in first) { details = try { shelf.details(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }; if (details?.episodes?.isNotEmpty() == true) break }
    val episodes = details?.episodes.orEmpty()
    told(SiteStep.Episodes, if (episodes.isNotEmpty()) StepSaid(StepState.Done, tr("{1} on a title's page", episodes.size)) else StepSaid(StepState.None, tr("A film, or none found")))
    told(SiteStep.Video, StepSaid(StepState.Running))
    val links = (episodes.firstOrNull()?.data ?: details?.movieData)?.let { try { shelf.streams(it).links } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }.orEmpty()
    told(SiteStep.Video, if (links.isNotEmpty()) StepSaid(StepState.Done, counted(links.size, "stream")) else StepSaid(StepState.None, tr("None found")))
    return map.copy(works = rows.isNotEmpty() || hits.isNotEmpty())
}

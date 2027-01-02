package com.streamlah

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/**
 * LNReader's plugins (light novels and web novels): lists of .js files, each run in an engine of its own over
 * nuvio.js and lnreader.js (what they require: cheerio, htmlparser2, dayjs, LNReader's @libs). A title's url is
 * the plugin's path for it, a chapter's [Episode.data] the chapter's path.
 */
object NovelParts {
    const val KIND = "Novel"
    const val POPULAR = "popular"
    const val LATEST = "latest"
    /** LNReader's own list. */
    const val LIST = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

    /** A list of LNReader's: plugins by id, site and the address of their code. */
    fun isList(entries: List<JsonObject>) = entries.isNotEmpty() && entries.all { it["id"] != null && it["site"] != null && it["url"] != null && it["internalName"] == null && it["packageName"] == null }

    /** "2.4.1" as one number that grows with it. */
    fun version(v: String?): Int {
        val p = v.orEmpty().split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        return (p.getOrElse(0) { 0 } * 1_000_000 + p.getOrElse(1) { 0 } * 1_000 + p.getOrElse(2) { 0 }).coerceAtLeast(0)
    }

    /** Its language, which LNReader writes in itself ("Français", "Bahasa Indonesia"), as a code; null for several. */
    fun language(name: String?): String? {
        val n = name.orEmpty().filter { it != '\u200e' && it != '\u200f' }.trim().lowercase()
        return when {
            n.isEmpty() || n == "multi" -> null
            n.startsWith("english") -> "en"; n.startsWith("рус") -> "ru"; n.startsWith("español") -> "es"; n.startsWith("العربية") -> "ar"
            n.startsWith("français") -> "fr"; n.startsWith("türkçe") -> "tr"; "indonesia" in n -> "id"; n.startsWith("português") -> "pt"
            n.startsWith("中文") || "汉语" in n -> "zh"; n.startsWith("tiếng việt") -> "vi"; n.startsWith("ไทย") -> "th"; n.startsWith("日本語") -> "ja"
            "한국어" in n -> "ko"; n.startsWith("українська") -> "uk"; n.startsWith("বাংলা") -> "bn"; n.startsWith("polski") -> "pl"
            n.startsWith("deutsch") -> "de"; n.startsWith("italiano") -> "it"; "filipino" in n || "tagalog" in n -> "fil"; n.startsWith("melayu") || "malay" in n -> "ms"
            else -> n.take(2)
        }
    }

    fun plugin(o: JsonObject): PluginInfo? {
        val id = o.s("id") ?: return null
        return PluginInfo(id, o.s("name") ?: id, o.s("url") ?: return null, version(o.s("version")), 1, o.s("site"), language(o.s("lang")), o.s("iconUrl"), listOf(KIND), sites = listOfNotNull(o.s("site")))
    }

    fun repo(url: String, entries: List<JsonObject>) = Repo(
        url, if ("lnreader" in url.lowercase()) "LNReader" else url.substringAfter("://").substringBefore('/'), null,
        entries.mapNotNull(::plugin).distinctBy { it.internalName }, null, novel = true,
    )

    fun source(info: PluginInfo, key: String) = Source(info.name, key, info.language, true, listOf(POPULAR, LATEST), info.iconUrl, listOf(KIND), novel = true)

    fun title(o: JsonObject, source: Source): Title? =
        Title(plainLabel(o.s("name") ?: return null), o.s("path") ?: return null, source.id, o.s("cover")?.takeIf { it.startsWith("http") }, null, KIND)

    fun page(value: JsonElement?, source: Source) = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> title(o, source) } }.distinctBy { it.url }.let { Page(it, it.isNotEmpty()) }

    private fun status(x: String?): String? {
        val s = x?.lowercase() ?: return null
        return when {
            listOf("complet", "finish", "cancel", "ended").any { it in s } -> "Completed"
            listOf("ongoing", "hiatus").any { it in s } -> "Ongoing"
            else -> null
        }
    }

    /** Text a site wrote as HTML, as lines: its paragraphs kept apart. */
    fun plain(html: String?): String? = html?.let { h ->
        h.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</h\\d>"), "\n").let(::plainLines).ifEmpty { null }
    }
    private fun plainLines(s: String) = s.split('\n').map { plainLabel(it) }.filter { it.isNotEmpty() }.joinToString("\n")

    fun details(value: JsonElement?, t: Title, source: Source): Details {
        val o = value as? JsonObject ?: throw EngineError(tr("The source gave nothing for this title"))
        val chapters = (o["chapters"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapIndexedNotNull { i, c ->
            val path = c.s("path") ?: return@mapIndexedNotNull null
            val n = c.n("chapterNumber")
            // When it was put up, as a date where it can be read; else in the site's own words ("3 days ago"). 1970 is a plugin's none.
            val put = c.s("releaseTime")?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Invalid Date", ignoreCase = true) }; val at = put?.let(::releasedAt)
            Episode(c.s("name")?.let(::plainLabel), null, n?.takeIf { it > 0 && it == kotlin.math.floor(it) }?.toInt() ?: (i + 1).takeIf { n == null }, path, null, put.takeIf { at == null }, c.s("scanlator"), at?.takeIf { it > DAY_MS })
        }.distinctBy { it.data }
        // Numbered in the order given where the source numbers none, and only if that makes them all different.
        val episodes = if (chapters.map { it.number }.distinct().size == chapters.size) chapters else chapters.map { it.copy(number = null) }
        val people = listOfNotNull(o.s("author")?.let { Person(plainLabel(it), null, tr("Story")) }, o.s("artist")?.takeIf { it != o.s("author") }?.let { Person(plainLabel(it), null, tr("Art")) })
        return Details(
            t.copy(name = o.s("name")?.let(::plainLabel) ?: t.name, poster = o.s("cover")?.takeIf { it.startsWith("http") } ?: t.poster, type = KIND,
                score = o.n("rating")?.takeIf { it > 0 }?.let { it * 2 } ?: t.score),
            plain(o.s("summary"))?.replace("\n", "  "), null,
            o.s("genres")?.split(',', ';')?.map { plainLabel(it) }?.filter { it.isNotEmpty() }.orEmpty().distinct(),
            null, null, episodes, emptyList(), people, status(o.s("status")),
            ids = listOfNotNull(o.s("url")?.let { "web" to it }).toMap(),
        )
    }
}

private val isoTime = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[T ](\\d{1,2}):(\\d{2})(?::(\\d{2})(?:[.,]\\d+)?)?\\s*(Z|[+-]\\d{2}:?\\d{2})?)?$", RegexOption.IGNORE_CASE)
private val wordedTime = Regex("^([A-Za-z]{3,9})\\.? (\\d{1,2}),? (\\d{4})(?:,? (\\d{1,2}):(\\d{2}) ?([AP]M))?$", RegexOption.IGNORE_CASE)
private val monthsSaid = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")

/**
 * When a novel's chapter was put up (ms), as LNReader's plugins write it: "2026-12-28T02:03:57.000Z", with a zone's hours or
 * none, a day alone, "December 28, 2026 2:03 AM" (dayjs's LL and LLL), or a number. One without a zone is by this device's
 * clock, so its day stays the one written. Null where it is anything else, a day that could be read two ways (03/04/2026) too.
 */
fun releasedAt(s: String): Long? {
    val t = s.trim()
    // A number: ms or seconds, never a year alone.
    if (t.length >= 9) uploadedAt(t)?.let { return it }
    fun at(y: Int, m: Int, d: Int, h: Int, min: Int, sec: Int, zone: String?): Long? {
        if (m !in 1..12 || d !in 1..31 || h !in 0..23 || min !in 0..59) return null
        val clock = epochDay(y, m, d) * DAY_MS + ((h * 60L + min) * 60 + sec) * 1000
        if (zone.isNullOrEmpty()) return clock - zoneOffsetMs(clock)
        if (zone.equals("Z", ignoreCase = true)) return clock
        val digits = zone.filter { it.isDigit() }
        val away = (digits.take(2).toInt() * 60L + digits.drop(2).toInt()) * 60_000
        return if (zone[0] == '-') clock + away else clock - away
    }
    isoTime.find(t)?.groupValues?.let { g -> return at(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toIntOrNull() ?: 0, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0, g[7]) }
    wordedTime.find(t)?.groupValues?.let { g ->
        val month = monthsSaid.indexOfFirst { it == g[1].lowercase() || it.take(3) == g[1].lowercase() } + 1
        val hour = g[4].toIntOrNull()?.let { it % 12 + (if (g[6].equals("PM", ignoreCase = true)) 12 else 0) } ?: 0
        return at(g[3].toInt(), month, g[2].toInt(), hour, g[5].toIntOrNull() ?: 0, 0, null)
    }
    return null
}

/** Read, not played: a manga or a novel. */
val Title.read get() = type == MangaParts.KIND || type == NovelParts.KIND

/** A chapter's text as the reader shows it: paragraphs, headings, and pictures between them. */
sealed interface Passage {
    data class Text(val text: String, val heading: Boolean = false) : Passage
    data class Picture(val url: String) : Passage
}

/** A chapter's HTML, as passages: what a site wraps its words in goes, what scripts and styles it has with it too. [here]: the folder of a
 *  downloaded chapter's page ([novelPage]), whose pictures are named beside it. */
fun passages(html: String, base: String? = null, here: String? = null): List<Passage> {
    val out = ArrayList<Passage>()
    // A downloaded chapter's page: its words alone, not its name in its head.
    val body = (if (here != null) html.substringAfter("<body>", html) else html).replace(Regex("(?is)<(script|style|noscript|iframe|svg|template)\\b.*?</\\1\\s*>"), " ").replace(Regex("(?s)<!--.*?-->"), " ")
    val word = StringBuilder(); var heading = false
    fun flush() {
        val lines = word.toString().split('\n').map { plainLabel(it) }.filter { it.isNotEmpty() }
        for (l in lines) out += Passage.Text(l, heading)
        word.clear(); heading = false
    }
    val tag = Regex("<(/?)([a-zA-Z][a-zA-Z0-9]*)([^>]*)>")
    var at = 0
    for (m in tag.findAll(body)) {
        word.append(body, at, m.range.first); at = m.range.last + 1
        val close = m.groupValues[1] == "/"; val name = m.groupValues[2].lowercase()
        when (name) {
            "p", "div", "li", "blockquote", "section", "article", "tr", "hr", "dd", "dt", "pre", "figure", "figcaption", "ul", "ol", "table" -> flush()
            "br" -> word.append('\n')
            "h1", "h2", "h3", "h4", "h5", "h6" -> { flush(); heading = !close }
            "img" -> if (!close) {
                val a = m.groupValues[3]
                val src = listOf("data-src", "data-lazy-src", "src").firstNotNullOfOrNull { k -> Regex("(?i)\\b$k\\s*=\\s*[\"']([^\"']+)[\"']").find(a)?.groupValues?.get(1) }
                    ?.replace("&amp;", "&")?.let { s -> if (here != null && Regex("^[0-9]+\\.[a-z]+$").matches(s)) "file://$here/$s" else if (s.startsWith("//")) "https:$s" else if (s.startsWith("/") && base != null) base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + s else s }
                if (src != null && (src.startsWith("http") || here != null && src.startsWith("file://$here/"))) { flush(); out += Passage.Picture(src) }
            }
        }
    }
    word.append(body, at, body.length); flush()
    return out
}

/** Runs installed LNReader plugins: a call at a time each, in an engine of its own ([Platform.sky]). */
class NovelPlugins(private val platform: Platform, private val keep: (key: String, prefs: Map<String, String>) -> Unit) {
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
    private var nuvioJs: String? = null; private var env: String? = null
    private val code = HashMap<String, String>()
    private val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else NOVELS_AT_ONCE + 2)
    private val lock = kotlinx.coroutines.sync.Mutex()

    private suspend fun codeOf(path: String): String = lock.withLock {
        code[path] ?: (platform.readBytes(path)?.decodeToString()?.takeIf { it.isNotBlank() } ?: throw EngineError(tr("Its extension is not installed"))).also { code[path] = it }
    }
    fun forget(path: String) { code.remove(path) }

    /** CommonJS, as LNReader runs a plugin: its exports kept for [lnreader.js]'s calls. */
    private fun module(js: String) = "globalThis.__ln_module = { exports: {} };\n(function (module, exports) {\n$js\n}).call(globalThis, globalThis.__ln_module, globalThis.__ln_module.exports);"

    /** What [fn] answered. What the plugin keeps (its storage) is handed to [keep]. */
    suspend fun call(i: Installed, fn: String, args: JsonArray, timeoutMs: Long): JsonElement? = run(i.path, i.key, i.info.internalName, i.prefs, fn, args, timeoutMs)

    /** A plugin's file tried before it is installed: what it is called and where. */
    suspend fun about(path: String, id: String): JsonObject = run(path, null, id, emptyMap(), "about", JsonArray(emptyList()), 30_000) as? JsonObject ?: throw EngineError(tr("The source failed"))

    private suspend fun run(path: String, key: String?, id: String, prefs: Map<String, String>, fn: String, args: JsonArray, timeoutMs: Long): JsonElement? {
        val js = codeOf(path)
        val nuvio = nuvioJs ?: com.streamlah.res.Res.readBytes("files/nuvio.js").decodeToString().also { nuvioJs = it }
        val ln = env ?: com.streamlah.res.Res.readBytes("files/lnreader.js").decodeToString().also { env = it }
        val setup = listOf(
            nuvio.replace("__NUVIO_SCRAPER_ID__", JsonPrimitive(id).toString()).replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""),
            "globalThis.__LN_STORE__ = ${JsonObject(prefs.mapValues { JsonPrimitive(it.value) })};",
            ln,
        )
        val call = "__ln_call(${JsonPrimitive(fn)}, $args);"
        val text = room.withPermit { platform.sky(setup, module(js), call, timeoutMs) }
        val o = runCatching { lax.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw EngineError(tr("The source failed"))
        if (key != null) (o["prefs"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { set ->
            val now = LinkedHashMap(prefs)
            set.forEach { (k, v) -> val t = (v as? JsonPrimitive)?.contentOrNull; if (t == null) now.remove(k) else now[k] = t }
            keep(key, now)
        }
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw EngineError(it.lineSequence().first().take(200)) }
        return o["value"]?.takeIf { it !is JsonNull }
    }
}

/** The name of a downloaded novel chapter's page, in its folder. */
const val NOVEL_PAGE = "chapter.html"
/** A downloaded chapter's page: its [passages] as HTML that [passages] reads again, and a browser or an e-book app opens; a picture
 *  kept beside it by its file's name in [files], else its address. */
fun novelPage(title: String, chapter: String, got: List<Passage>, files: Map<String, String>): String {
    fun esc(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val b = StringBuilder("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>").append(esc("$title · $chapter")).append("</title></head><body>\n")
    for (x in got) when (x) {
        is Passage.Text -> b.append(if (x.heading) "<h2>" else "<p>").append(esc(x.text)).append(if (x.heading) "</h2>\n" else "</p>\n")
        is Passage.Picture -> b.append("<img src=\"").append(esc(files[x.url] ?: x.url)).append("\">\n")
    }
    return b.append("</body></html>\n").toString()
}

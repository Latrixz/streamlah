package com.streamlah

import com.streamlah.AidokuWire.chapter
import com.streamlah.AidokuWire.filter
import com.streamlah.AidokuWire.filterValue
import com.streamlah.AidokuWire.home
import com.streamlah.AidokuWire.homePartial
import com.streamlah.AidokuWire.listing
import com.streamlah.AidokuWire.manga
import com.streamlah.AidokuWire.page
import com.streamlah.AidokuWire.pageResult
import com.streamlah.AidokuWire.setting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.io.encoding.Base64

/** Aidoku's sources (aidoku-community's list and others like it): each an .aix, a zip of its main.wasm and what it says of itself. */
object AidokuParts {
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    /** Aidoku's list: {name, sources: [{id, name, version, downloadURL, iconURL, languages, contentRating, baseURL}]}. */
    fun isList(o: JsonObject?) = o != null && (o["sources"] as? JsonArray)?.let { a -> a.isNotEmpty() && a.all { (it as? JsonObject)?.let { x -> x.s("id") != null && x.s("downloadURL") != null } == true } } == true

    fun plugin(x: JsonObject, list: String): PluginInfo? {
        val id = x.s("id") ?: return null
        val file = x.s("downloadURL") ?: return null
        val dir = list.substringBefore('?').substringBeforeLast('/')
        fun at(path: String) = if (path.startsWith("http")) path else "$dir/${path.trimStart('/')}"
        val langs = (x["languages"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return PluginInfo(
            "adk-$id", x.s("name") ?: id, at(file), x.i("version") ?: 0, 1, null, langs.singleOrNull()?.lowercase(),
            x.s("iconURL")?.let(::at), listOf(MangaParts.KIND), (x.i("contentRating") ?: 0) >= 2,
            sites = listOfNotNull(x.s("baseURL")), aidoku = true,
        )
    }

    fun repo(url: String, o: JsonObject): Repo {
        val name = o.s("name") ?: Regex("""https?://([^/]+)""").find(url)?.groupValues?.get(1) ?: url
        return Repo(url, name, null, (o["sources"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { x -> plugin(x, url) } }.distinctBy { it.internalName }, null, aidoku = true)
    }

    /** Its one source, as the app shows the Yorin ones (they share their way of being read). */
    fun source(info: PluginInfo, key: String): Source =
        Source(info.name, key, info.language, true, listOf(MangayomiParts.POPULAR), info.iconUrl, listOf(MangaParts.KIND), myo = true, yorin = 0)
}

/** An installed Aidoku source's files: its main.wasm and the JSON beside it. */
internal class AidokuFiles(val wasm: ByteArray, val source: JsonObject, val filters: JsonArray?, val settings: JsonArray?)

/**
 * Aidoku's sources run here: each through [AidokuHost], answering what the app asks of a Yorin manga source (about,
 * home and rows, search with filters, a title and its chapters, a chapter's pages, settings), so that the same pages show them.
 */
class AidokuPlugins(private val platform: Platform, private val reads: () -> Set<String>, private val keep: (key: String, prefs: Map<String, String>) -> Unit) {
    /** [given]: the settings it was last given as the person's (from sync or a backup too), to see when they change. */
    private class Loaded(val host: AidokuHost, val files: AidokuFiles, val lock: Mutex = Mutex(), var prefs: Map<String, String>, var given: Map<String, String>) {
        /** The chapters last seen of each title, so that a chapter is given back to its source whole. */
        val chapters = HashMap<String, AChapter>()
        var home: List<AHomePart>? = null
    }
    private val loaded = HashMap<String, Loaded>()
    private val loading = Mutex()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun forget(path: String) { loaded.remove(path) }

    private suspend fun files(path: String): AidokuFiles {
        val zip = platform.readBytes(path) ?: throw EngineError(tr("Its extension is not installed"))
        val all = platform.unzip(zip).associate { (n, b) -> n.substringAfterLast('/') to b }
        val wasm = all["main.wasm"] ?: throw EngineError(tr("It failed: {1}", "main.wasm"))
        fun j(n: String) = all[n]?.let { runCatching { json.parseToJsonElement(it.decodeToString()) }.getOrNull() }
        return AidokuFiles(wasm, j("source.json") as? JsonObject ?: JsonObject(emptyMap()), j("filters.json") as? JsonArray, j("settings.json") as? JsonArray)
    }

    private suspend fun load(i: Installed): Loaded = loading.withLock {
        loaded[i.path]?.let { l ->
            // Its settings changed elsewhere (synced, restored): given to it as they now are.
            if (l.given != i.prefs) { val p = HashMap(i.prefs).also { seed(it, l.files, i.info) }; l.prefs = p; l.host.prefs(p); l.given = i.prefs }
            return l
        }
        val f = files(i.path)
        val prefs = HashMap(i.prefs).also { seed(it, f, i.info) }
        val world = platform.aidokuWorld { p -> loaded[i.path]?.let { it.prefs = p; it.given = p }; keep(i.key, p) } ?: throw EngineError(tr("{1} isn't made for this device", i.info.name))
        val host = withContext(Dispatchers.IO) { AidokuHost(f.wasm, i.info.internalName, prefs, world) }
        Loaded(host, f, prefs = prefs, given = i.prefs).also { loaded[i.path] = it }
    }

    /** What its settings start as, where the person hasn't set them: their defaults; its address and languages as Aidoku sets them. */
    private fun seed(p: MutableMap<String, String>, f: AidokuFiles, info: PluginInfo) {
        fun put(k: String, kind: Int, v: Postcard.() -> Unit) { if (k !in p) p[k] = "$kind:" + Base64.encode(AidokuWire.encode(v)) }
        val about = f.source["info"] as? JsonObject
        val urls = (about?.get("urls") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull((about?.get("url") as? JsonPrimitive)?.contentOrNull)
        urls.firstOrNull()?.let { u -> put("url", 4) { s(u) } }
        val langs = (about?.get("languages") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (langs.isNotEmpty()) {
            val mine = langs.filter { it.substringBefore('-').lowercase() in reads() }.ifEmpty { langs.take(1) }
            put("languages", 5) { seq(mine) { s(it) } }
        }
        fun walk(all: List<JsonObject>) {
            for (x in all) {
                val key = (x["key"] as? JsonPrimitive)?.contentOrNull
                val d = x["default"]
                if (key != null && d != null && d !is JsonNull) when ((x["type"] as? JsonPrimitive)?.contentOrNull) {
                    "switch" -> (d as? JsonPrimitive)?.booleanOrNull?.let { b -> put(key, 1) { b(b) } }
                    "select", "picker", "text" -> (d as? JsonPrimitive)?.contentOrNull?.let { t -> put(key, 4) { s(t) } }
                    "multi-select", "editable-list" -> (d as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.let { l -> put(key, 5) { seq(l) { s(it) } } }
                    "segment" -> (d as? JsonPrimitive)?.intOrNull?.let { n -> put(key, 2) { i(n.toLong()) } }
                    "stepper" -> (d as? JsonPrimitive)?.doubleOrNull?.let { n -> put(key, 3) { f32(n.toFloat()) } }
                }
                (x["items"] as? JsonArray)?.let { walk(it.mapNotNull { it as? JsonObject }) }
            }
        }
        f.settings?.let { walk(it.mapNotNull { it as? JsonObject }) }
    }

    /** What [fn] of a Yorin manga source answers, as this one answers it. */
    suspend fun call(i: Installed, fn: String, args: JsonArray): JsonElement? {
        val l = load(i)
        return l.lock.withLock { withContext(Dispatchers.IO) { answer(l, i, fn, args) } }
    }
    suspend fun about(i: Installed): JsonObject = call(i, "about", JsonArray(emptyList())) as JsonObject

    private fun JsonArray.str(k: Int) = (getOrNull(k) as? JsonPrimitive)?.contentOrNull
    private fun JsonArray.int(k: Int) = (getOrNull(k) as? JsonPrimitive)?.intOrNull

    private fun answer(l: Loaded, i: Installed, fn: String, a: JsonArray): JsonElement? {
        val h = l.host
        val base = baseOf(l)
        return when (fn) {
            "about" -> buildJsonObject {
                put("supportsLatest", false); putJsonObject("headers") {}; put("settings", settingsOf(l).isNotEmpty())
                putJsonArray("sources") { add(buildJsonObject { put("index", 0); put("name", i.info.name); put("lang", i.info.language); put("baseUrl", base); put("supportsLatest", false); put("settings", settingsOf(l).isNotEmpty()) }) }
            }
            "home" -> JsonArray(rows(l))
            "row" -> page(rowPage(l, a.str(0).orEmpty(), a.int(1) ?: 1))
            "popular", "latest" -> {
                val first = listingsOf(l).firstOrNull()
                page(if (first != null && h.has("get_manga_list")) h.call("get_manga_list", listOf(AidokuWire.encode { listing(first) }, a.int(0) ?: 1)) { it.pageResult() } else search(l, "", a.int(0) ?: 1, emptyList()))
            }
            "search" -> page(search(l, a.str(0).orEmpty(), a.int(1) ?: 1, emptyList()))
            "filters" -> JsonArray(filtersOf(l).map(::mihonFilter))
            "filtered" -> page(search(l, a.str(1).orEmpty(), a.int(0) ?: 1, values(filtersOf(l), a.getOrNull(2) as? JsonObject ?: JsonObject(emptyMap()))))
            "detail" -> {
                val key = a.str(0).orEmpty()
                val m = h.call("get_manga_update", listOf(AidokuWire.encode { manga(AManga(key, a.str(1).orEmpty())) }, true, true)) { it.manga() }
                m.chapters.orEmpty().forEach { l.chapters[key + SEP + it.key] = it }
                buildJsonObject {
                    put("name", m.title.ifBlank { null }); put("imageUrl", m.cover); put("description", m.description)
                    put("author", m.authors?.joinToString(", ")?.ifBlank { null }); put("artist", m.artists?.joinToString(", ")?.ifBlank { null })
                    // Aidoku's: 1 ongoing, 2 completed, 3 cancelled, 4 hiatus; Mangayomi's 0, 1, 3, 2.
                    put("status", when (m.status) { 1 -> 0; 2 -> 1; 3 -> 3; 4 -> 2; else -> null })
                    putJsonArray("genre") { m.tags.orEmpty().forEach { add(JsonPrimitive(it)) } }
                    put("link", m.url ?: base)
                    putJsonArray("chapters") {
                        m.chapters.orEmpty().filter { !it.locked }.forEach { c ->
                            add(buildJsonObject {
                                put("name", c.title?.takeIf { it.isNotBlank() } ?: c.number?.let { tr("Chapter {1}", numberText(it)) })
                                put("url", key + SEP + c.key); put("dateUpload", c.date?.let { (it * 1000).toString() }); put("scanlator", c.scanlators?.joinToString(", ")?.ifBlank { null })
                                put("number", c.number?.toDouble())
                            })
                        }
                    }
                }
            }
            "pages" -> {
                val data = a.str(0).orEmpty()
                val mangaKey = data.substringBefore(SEP); val chapterKey = data.substringAfter(SEP)
                val chapter = l.chapters[data] ?: AChapter(chapterKey)
                val pages = h.call("get_page_list", listOf(AidokuWire.encode { manga(AManga(mangaKey, "")) }, AidokuWire.encode { chapter(chapter) })) { r -> r.seq { page() } }
                val asks = h.has("get_image_request")
                buildJsonArray {
                    for (p in pages) {
                        val url = p.url ?: continue
                        var at = url; var headers: Map<String, String> = base?.let { mapOf("Referer" to "$it/") }.orEmpty()
                        if (asks) runCatching {
                            val rid = h.call("get_image_request", listOf(AidokuWire.encode { s(url) }, p.context?.let { c -> AidokuWire.encode { map(c) } })) { it.i().toInt() }
                            h.requestOf(rid)?.let { (u, hs) -> at = u ?: url; headers = hs }
                        }
                        add(buildJsonObject { put("url", at); putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } } })
                    }
                }
            }
            "settings" -> JsonArray(settingsOf(l).flatMap { flatten(it) }.mapNotNull { settingJson(l, it) })
            "setting" -> { set(l, i, a.str(0).orEmpty(), a.getOrNull(1)); JsonArray(settingsOf(l).flatMap { flatten(it) }.mapNotNull { settingJson(l, it) }) }
            "transform" -> JsonNull
            else -> throw EngineError(tr("This source asks for something Streamlah doesn't do yet"))
        }
    }

    private fun numberText(n: Float) = if (n == n.toLong().toFloat()) n.toLong().toString() else n.toString()
    private fun baseOf(l: Loaded): String? {
        val about = l.files.source["info"] as? JsonObject
        val kept = l.prefs["url"]?.substringAfter(':')?.let { runCatching { PostcardIn(Base64.decode(it)).s() }.getOrNull() }
        return kept ?: (about?.get("url") as? JsonPrimitive)?.contentOrNull ?: (about?.get("urls") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
    }

    private fun item(m: AManga) = buildJsonObject { put("name", m.title); put("link", m.key); put("imageUrl", m.cover) }
    private fun page(r: APageResult) = buildJsonObject { putJsonArray("list") { r.entries.filter { it.key.isNotEmpty() && it.title.isNotBlank() }.forEach { add(item(it)) } }; put("hasNextPage", r.more) }

    private fun search(l: Loaded, query: String, n: Int, values: List<AFilterValue>) =
        l.host.call("get_search_manga_list", listOf(query.encodeToByteArray().takeIf { query.isNotEmpty() }, n, AidokuWire.encode { seq(values) { filterValue(it) } })) { it.pageResult() }

    private fun listingsOf(l: Loaded): List<AListing> {
        val fixed = (l.files.source["listings"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { x ->
            val id = (x["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            AListing(id, (x["name"] as? JsonPrimitive)?.contentOrNull ?: id, (x["kind"] as? JsonPrimitive)?.intOrNull ?: 0)
        }
        val more = if (l.host.has("get_listings")) runCatching { l.host.call("get_listings", emptyList()) { r -> r.seq { listing() } } }.getOrDefault(emptyList()) else emptyList()
        return (fixed + more).distinctBy { it.id }
    }

    /** Its Home's rows: its own home where it has one, else its listings, else its search as it comes. */
    private fun rows(l: Loaded): List<JsonObject> {
        val h = l.host
        if (h.has("get_home")) {
            var parts: MutableList<AHomePart>? = null
            h.partial = { bytes -> runCatching { PostcardIn(bytes).homePartial() }.getOrNull()?.let { (all, one) -> if (all != null) parts = all.toMutableList() else if (one != null) (parts ?: ArrayList<AHomePart>().also { parts = it }).let { p -> val at = p.indexOfFirst { it.title == one.title }; if (at >= 0) p[at] = one else p += one } } }
            val got = try { runCatching { h.call("get_home", emptyList()) { it.home() } }.getOrNull() } finally { h.partial = null }
            val home = (got?.takeIf { it.isNotEmpty() } ?: parts.orEmpty()).also { l.home = it }
            val out = home.mapIndexedNotNull { k, p ->
                val titles = p.links.mapNotNull { it.manga }
                if (titles.isEmpty()) return@mapIndexedNotNull null
                buildJsonObject {
                    put("name", p.title ?: ""); put("section", p.listing?.let { LISTING + it.id + SEP + it.name } ?: (HOME + k))
                    putJsonArray("list") { titles.forEach { add(item(it)) } }; put("hasNextPage", p.listing != null)
                }
            }
            if (out.isNotEmpty()) return out
        }
        val listings = if (h.has("get_manga_list")) listingsOf(l) else emptyList()
        if (listings.isNotEmpty()) return listings.mapNotNull { x ->
            val r = runCatching { h.call("get_manga_list", listOf(AidokuWire.encode { listing(x) }, 1)) { it.pageResult() } }.getOrNull() ?: return@mapNotNull null
            buildJsonObject { put("name", x.name); put("section", LISTING + x.id + SEP + x.name); putJsonArray("list") { r.entries.forEach { add(item(it)) } }; put("hasNextPage", r.more) }
        }
        val r = search(l, "", 1, emptyList())
        return listOf(buildJsonObject { put("name", tr("Popular")); put("section", SEARCH); putJsonArray("list") { r.entries.forEach { add(item(it)) } }; put("hasNextPage", r.more) })
    }
    private fun rowPage(l: Loaded, section: String, n: Int): APageResult = when {
        section.startsWith(LISTING) -> section.removePrefix(LISTING).let { s -> l.host.call("get_manga_list", listOf(AidokuWire.encode { listing(AListing(s.substringBefore(SEP), s.substringAfter(SEP))) }, n)) { it.pageResult() } }
        section.startsWith(HOME) -> l.home?.getOrNull(section.removePrefix(HOME).toIntOrNull() ?: -1)?.takeIf { n == 1 }?.let { p -> APageResult(p.links.mapNotNull { it.manga }, false) } ?: APageResult(emptyList(), false)
        else -> search(l, "", n, emptyList())
    }

    // ------------------------------------------------------------------ filters
    private fun filtersOf(l: Loaded): List<AFilter> {
        val fixed = l.files.filters.orEmpty().mapNotNull { it as? JsonObject }.mapNotNull(::filterOf)
        val more = if (l.host.has("get_filters")) runCatching { l.host.call("get_filters", emptyList()) { r -> r.seq { filter() } } }.getOrDefault(emptyList()) else emptyList()
        return fixed + more
    }
    private fun filterOf(x: JsonObject): AFilter? {
        fun s(k: String) = (x[k] as? JsonPrimitive)?.contentOrNull
        fun b(k: String) = (x[k] as? JsonPrimitive)?.booleanOrNull
        fun l(k: String) = (x[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val type = s("type") ?: return null
        val d = x["default"]
        return AFilter(
            s("id"), s("title"), type, l("options").orEmpty(), l("ids"), b("canAscend") ?: true, b("canExclude") ?: false, s("name") ?: s("text"),
            (d as? JsonPrimitive)?.contentOrNull?.takeIf { type == "select" || type == "text" },
            ((d as? JsonObject)?.get("index") as? JsonPrimitive)?.intOrNull, ((d as? JsonObject)?.get("ascending") as? JsonPrimitive)?.booleanOrNull == true,
            l("defaultIncluded").orEmpty(), l("defaultExcluded").orEmpty(), (d as? JsonPrimitive)?.booleanOrNull == true, b("isGenre") ?: false,
        )
    }
    /** As MangaParts.category reads a Mihon source's: select, check, tri, sort, text, group; a note or range is a header. */
    private fun mihonFilter(f: AFilter): JsonObject = buildJsonObject {
        val name = f.title ?: f.name ?: f.id ?: ""
        when (f.type) {
            "select" -> { put("type", "select"); put("name", name); putJsonArray("values") { f.options.forEach { add(JsonPrimitive(it)) } } }
            "sort" -> { put("type", "sort"); put("name", name); putJsonArray("values") { f.options.forEach { add(JsonPrimitive(it)) } } }
            "check" -> { put("type", if (f.canExclude) "tri" else "check"); put("name", f.name ?: name) }
            "text" -> { put("type", "text"); put("name", name) }
            "multi-select" -> { put("type", "group"); put("name", name); putJsonArray("items") { f.options.forEach { o -> add(buildJsonObject { put("type", if (f.canExclude) "tri" else "check"); put("name", o) }) } } }
            else -> { put("type", "header"); put("name", name) }
        }
    }
    /** The filters' values as the person set them on the category page (by place: "3", "5.12" in a group); the rest as they start. */
    private fun values(all: List<AFilter>, set: JsonObject): List<AFilterValue> = all.mapIndexedNotNull { k, f ->
        val id = f.id ?: return@mapIndexedNotNull null
        fun at(p: String) = (set[p] as? JsonPrimitive)?.contentOrNull
        val v = at("$k")
        when (f.type) {
            "text" -> (v ?: f.defaultText)?.takeIf { it.isNotEmpty() }?.let { AFilterValue.Text(id, it) }
            "select" -> {
                val place = v?.toIntOrNull() ?: f.defaultText?.let { d -> (f.ids ?: f.options).indexOf(d).takeIf { it >= 0 } } ?: 0
                (f.ids ?: f.options).getOrNull(place)?.let { AFilterValue.Select(id, it) }
            }
            "sort" -> {
                val index = v?.substringBefore('|')?.toIntOrNull() ?: f.defaultIndex
                index?.let { AFilterValue.Sort(id, it, if (v != null) v.substringAfter('|', "") == "asc" else f.defaultAscending) }
            }
            "check" -> when (v) { "1", "true" -> AFilterValue.Check(id, 1); "2" -> AFilterValue.Check(id, -1); null -> if (f.defaultCheck) AFilterValue.Check(id, 1) else null; else -> null }
            "multi-select" -> {
                val ids = f.ids ?: f.options
                val inc = ArrayList<String>(); val exc = ArrayList<String>()
                var any = false
                ids.forEachIndexed { j, o -> when (at("$k.$j")) { "1", "true" -> { inc += o; any = true }; "2" -> { exc += o; any = true } } }
                if (!any) { inc += f.defaultIncluded; exc += f.defaultExcluded }
                if (inc.isEmpty() && exc.isEmpty()) null else AFilterValue.Multi(id, inc, exc)
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ settings
    private fun settingsOf(l: Loaded): List<ASetting> {
        val fixed = l.files.settings.orEmpty().mapNotNull { it as? JsonObject }.mapNotNull(::settingOf)
        val more = if (l.host.has("get_settings")) runCatching { l.host.call("get_settings", emptyList()) { r -> r.seq { setting() } } }.getOrDefault(emptyList()) else emptyList()
        return fixed + more
    }
    private fun settingOf(x: JsonObject): ASetting? {
        fun s(k: String) = (x[k] as? JsonPrimitive)?.contentOrNull
        fun l(k: String) = (x[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val type = s("type") ?: return null
        return ASetting(type, s("key"), s("title"), s("subtitle"), l("values") ?: l("options").orEmpty(), l("titles"), x["default"],
            (x["items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::settingOf) }, s("footer"), s("placeholder"), secure = (x["secure"] as? JsonPrimitive)?.booleanOrNull == true)
    }
    private fun flatten(s: ASetting): List<ASetting> = if (s.type == "group" || s.type == "page") s.items.flatMap(::flatten) else listOf(s)
    private fun kept(l: Loaded, key: String): PostcardIn? = l.prefs[key]?.substringAfter(':')?.let { runCatching { PostcardIn(Base64.decode(it)) }.getOrNull() }
    private fun settingJson(l: Loaded, s: ASetting): JsonObject? {
        val key = s.key ?: return null
        val labels = s.titles ?: s.values
        return when (s.type) {
            "switch" -> buildJsonObject { put("key", key); put("type", "switch"); put("title", s.title); put("summary", s.subtitle); put("value", kept(l, key)?.let { runCatching { it.b() }.getOrNull() } ?: false) }
            "select", "picker" -> buildJsonObject {
                put("key", key); put("type", "list"); put("title", s.title); put("summary", null)
                put("value", kept(l, key)?.let { runCatching { it.s() }.getOrNull() }); putJsonArray("entries") { labels.forEach { add(JsonPrimitive(it)) } }; putJsonArray("values") { s.values.forEach { add(JsonPrimitive(it)) } }
            }
            "multi-select" -> buildJsonObject {
                put("key", key); put("type", "multi"); put("title", s.title); put("summary", null)
                putJsonArray("value") { kept(l, key)?.let { runCatching { it.seq { s() } }.getOrNull() }.orEmpty().forEach { add(JsonPrimitive(it)) } }
                putJsonArray("entries") { labels.forEach { add(JsonPrimitive(it)) } }; putJsonArray("values") { s.values.forEach { add(JsonPrimitive(it)) } }
            }
            "text" -> buildJsonObject { put("key", key); put("type", "text"); put("title", s.title ?: s.placeholder); put("summary", null); put("message", null); put("value", kept(l, key)?.let { runCatching { it.s() }.getOrNull() } ?: "") }
            else -> null
        }
    }
    private fun set(l: Loaded, i: Installed, key: String, v: JsonElement?) {
        val s = settingsOf(l).flatMap(::flatten).firstOrNull { it.key == key } ?: return
        val p = HashMap(l.prefs)
        fun put(kind: Int, f: Postcard.() -> Unit) { p[key] = "$kind:" + Base64.encode(AidokuWire.encode(f)) }
        when {
            v == null || v is JsonNull -> p.remove(key)
            s.type == "switch" -> put(1) { b((v as? JsonPrimitive)?.booleanOrNull == true) }
            s.type == "multi-select" -> put(5) { seq((v as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }) { s(it) } }
            else -> put(4) { s((v as? JsonPrimitive)?.contentOrNull.orEmpty()) }
        }
        l.prefs = p; l.given = p
        l.host.prefs(p)
        keep(i.key, p)
    }

    private companion object {
        const val SEP = "#adk#"
        const val LISTING = "l:"
        const val HOME = "h:"
        const val SEARCH = "s:"
    }
}

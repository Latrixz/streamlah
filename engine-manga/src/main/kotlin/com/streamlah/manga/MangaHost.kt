package com.streamlah.manga

import android.app.Application
import android.content.Context
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs Tachiyomi (Mihon) manga extensions, as Mihon's ExtensionLoader does: the .apk's DEX loaded with the app's
 * classes beside it, its `tachiyomi.extension.class` made, and each of its sources asked as JSON.
 *
 * Asked as `{"method": ..., "params": {...}}`; answers `{"result": ...}` or `{"error": "..."}`.
 */
class MangaHost(private val app: Application, hooks: Map<String, Any>, private val opener: Opener) {
    private val sources = ConcurrentHashMap<Long, Source>()
    private val bySource = ConcurrentHashMap<String, List<Long>>()
    private val lock = Mutex()
    /** Filters a source last gave, so a search sends back the same objects with their states set. */
    private val filters = ConcurrentHashMap<Long, FilterList>()

    init { Hooks.take(hooks); started(app) }

    /** For [MangaRuntime], which reaches this through another class loader: on its own thread. */
    fun ask(request: String): String = kotlinx.coroutines.runBlocking { call(request) }

    suspend fun call(request: String): String = withContext(Dispatchers.IO) {
        try {
            val o = Json.parseToJsonElement(request).jsonObject
            val method = o["method"]!!.jsonPrimitive.content
            val p = o["params"]?.jsonObject ?: JsonObject(emptyMap())
            buildJsonObject { put("result", execute(method, p)) }.toString()
        } catch (t: Throwable) {
            buildJsonObject { put("error", (t.message ?: t.javaClass.simpleName).take(500)); put("kind", t.javaClass.simpleName) }.toString()
        }
    }

    private suspend fun execute(method: String, p: JsonObject): JsonElement = when (method) {
        "index" -> Index.read(Injekt.get<NetworkHelper>().client, p.s("url"))
        "load" -> load(File(p.s("path")))
        "unload" -> { unload(File(p.s("path"))); JsonNull }
        "popular" -> page(timed { catalogue(p).getPopularManga(p.i("page")) })
        "latest" -> page(timed { catalogue(p).getLatestUpdates(p.i("page")) })
        "search" -> {
            val s = catalogue(p)
            // Fresh each time, set as asked: by their place ("3", "5.12" in a group), or as [described] gave them.
            val list = s.getFilterList().also { set(it, p["filters"] as? JsonArray); setPaths(it, p["set"] as? JsonObject) }
            page(timed { s.getSearchManga(p.i("page"), p.s("query"), list) })
        }
        "filters" -> { val s = catalogue(p); filters.remove(s.id); described(filtersOf(s)) }
        "details" -> details(source(p), p.s("url"), p["memo"] as? JsonObject)
        "pages" -> pages(source(p), p["chapter"] as? JsonObject ?: buildJsonObject { put("url", p.s("url")) })
        "image" -> image(source(p), p)
        "settings" -> settings(source(p) as? ConfigurableSource ?: error("No settings"))
        "setting" -> { setting(source(p) as? ConfigurableSource ?: error("No settings"), p.s("key"), p["value"] ?: JsonNull); settings(source(p) as ConfigurableSource) }
        else -> throw IllegalArgumentException("unknown method '$method'")
    }

    // ---- Extensions ----

    private suspend fun load(file: File): JsonElement = lock.withLock {
        unload(file)
        val o = opener.open(file, MangaHost::class.java.classLoader!!)
        val meta = o.meta
        val lib = meta["tachiyomix.extensionLib"]?.toDoubleOrNull()
        if (lib == null || lib < 1.4 || lib >= 2) error("Made for another version of the app (lib $lib)")
        val classes = meta["tachiyomi.extension.class"] ?: error("Not a Tachiyomi extension")
        val made = classes.split(";").map { it.trim() }.filter { it.isNotEmpty() }.flatMap { c ->
            val name = if (c.startsWith(".")) o.packageName + c else c
            when (val x = Class.forName(name, false, o.loader).getDeclaredConstructor().newInstance()) {
                is Source -> listOf(x)
                is SourceFactory -> x.createSources()
                else -> error("Unknown source class $name")
            }
        }
        val label = meta["tachiyomix.name"] ?: o.label?.removePrefix("Tachiyomi: ") ?: o.packageName.substringAfterLast('.')
        val warning = meta["tachiyomix.contentWarning"]?.toIntOrNull() ?: if (meta["tachiyomi.extension.nsfw"] == "1") 1 else 0
        val info = o
        made.forEach { sources[it.id] = it }
        bySource[file.absolutePath] = made.map { it.id }
        buildJsonObject {
            put("name", label); put("package", info.packageName); put("version", info.versionName ?: ""); put("lib", lib); put("nsfw", warning != 0)
            putJsonArray("sources") {
                made.forEach { s ->
                    addJsonObject {
                        put("id", s.id.toString()); put("name", s.name); put("lang", s.lang)
                        put("latest", (s as? CatalogueSource)?.supportsLatest ?: false)
                        put("baseUrl", (s as? HttpSource)?.baseUrl)
                        put("settings", s is ConfigurableSource)
                        runCatching { (s as? HttpSource)?.headers }.getOrNull()?.let { h -> putJsonObject("headers") { h.forEach { (k, v) -> put(k, v) } } }
                    }
                }
            }
        }
    }

    private fun unload(file: File) {
        bySource.remove(file.absolutePath)?.forEach { sources.remove(it); filters.remove(it) }
    }

    private fun source(p: JsonObject): Source = sources[p.s("source").toLong()] ?: throw IllegalStateException("Source not loaded")
    private fun catalogue(p: JsonObject): CatalogueSource = source(p) as? CatalogueSource ?: error("Can't be browsed")

    // ---- Calls ----

    private suspend fun <T> timed(block: suspend () -> T): T = withTimeout(CALL_MS) { block() }

    private fun page(m: MangasPage) = buildJsonObject {
        putJsonArray("items") { m.mangas.forEach { add(manga(it)) } }
        put("more", m.hasNextPage)
    }

    private fun manga(m: SManga) = buildJsonObject {
        put("url", m.url); put("title", m.title); put("cover", m.thumbnail_url)
        if (m.initialized || m.description != null) {
            put("author", m.author); put("artist", m.artist); put("description", m.description)
            put("genres", JsonArray(m.getGenres().orEmpty().map(::JsonPrimitive)))
            put("status", m.status)
        }
        if (m.memo.isNotEmpty()) put("memo", m.memo)
    }

    private suspend fun details(s: Source, url: String, memo: JsonObject?): JsonElement {
        val start = SManga.create().also { it.url = url; it.title = ""; if (memo != null) it.memo = memo }
        val update = timed { s.getMangaUpdate(start, emptyList(), fetchDetails = true, fetchChapters = true) }
        val m = update.manga.also { if (it.url.isEmpty()) it.url = url }
        return buildJsonObject {
            put("manga", manga(m.also { it.initialized = true }))
            put("web", runCatching { (s as? HttpSource)?.getMangaUrl(m) }.getOrNull())
            putJsonArray("chapters") {
                update.chapters.forEach { c ->
                    (s as? HttpSource)?.let { h -> runCatching { h.prepareNewChapter(c, m) } }
                    addJsonObject {
                        put("url", c.url); put("name", c.name); put("number", c.chapter_number.toDouble())
                        put("scanlator", c.scanlator); put("date", c.date_upload)
                        if (c.memo.isNotEmpty()) put("memo", c.memo)
                    }
                }
            }
            if (s is HttpSource) putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }
        }
    }

    /** [c] as [details] gave it: some sources need more of the chapter than its address. */
    private suspend fun pages(s: Source, c: JsonObject): JsonElement {
        val chapter = SChapter.create().also {
            it.url = c.s("url"); it.name = c.s("name")
            c["number"]?.jsonPrimitive?.floatOrNull?.let { n -> it.chapter_number = n }
            it.scanlator = c["scanlator"]?.jsonPrimitive?.contentOrNull
            c["date"]?.jsonPrimitive?.longOrNull?.let { d -> it.date_upload = d }
            (c["memo"] as? JsonObject)?.let { m -> it.memo = m }
        }
        val list = timed { s.getPageList(chapter) }
        return buildJsonArray { list.forEach { pg -> addJsonObject { put("index", pg.index); put("url", pg.url); put("image", pg.imageUrl) } } }
    }

    /**
     * A page's picture, kept in [dir]: through the source's own client, which may undo what the site did to it
     * (pictures cut up and shuffled). Its path.
     */
    private suspend fun image(s: Source, p: JsonObject): JsonElement {
        val http = s as? HttpSource ?: error("No pictures here")
        val page = Page(p.i("index"), p.s("url"), p["image"]?.jsonPrimitive?.contentOrNull)
        val dir = (p.s("dir").ifEmpty { null }?.let(::File) ?: File(app.cacheDir, "manga-pages").also(::trim)).apply { mkdirs() }
        val key = md5("${s.id}|${page.url}|${page.imageUrl}")
        dir.listFiles()?.firstOrNull { it.name.startsWith("$key.") && it.length() > 0 }?.let { return JsonPrimitive(it.absolutePath) }
        if (page.imageUrl.isNullOrEmpty()) page.imageUrl = timed { http.getImageUrl(page) }
        val out = File(dir, "$key.part")
        timed {
            http.getImage(page).use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                r.body.byteStream().use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
        val done = File(dir, "$key.img"); out.renameTo(done)
        return JsonPrimitive(done.absolutePath)
    }

    private var trimmed = 0L
    /** Pages kept for a while: the oldest go past 300 MB, looked at once in ten minutes. */
    private fun trim(dir: File) {
        val now = System.currentTimeMillis()
        if (now - trimmed < 600_000) return
        trimmed = now
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for (f in files) { total += f.length(); if (total > 300L * 1024 * 1024) f.delete() }
    }

    // ---- Filters ----

    private fun filtersOf(s: CatalogueSource) = filters.getOrPut(s.id) { s.getFilterList() }

    private fun described(list: FilterList): JsonElement = buildJsonArray { list.forEach { add(describe(it)) } }

    private fun describe(f: Filter<*>): JsonObject = buildJsonObject {
        put("name", f.name)
        when (f) {
            is Filter.Header -> put("type", "header")
            is Filter.Separator -> put("type", "separator")
            is Filter.Select<*> -> { put("type", "select"); put("values", JsonArray(f.values.map { JsonPrimitive(it.toString()) })); put("state", f.state) }
            is Filter.Text -> { put("type", "text"); put("state", f.state) }
            is Filter.CheckBox -> { put("type", "check"); put("state", f.state) }
            is Filter.TriState -> { put("type", "tri"); put("state", f.state) }
            is Filter.Sort -> {
                put("type", "sort"); put("values", JsonArray(f.values.map(::JsonPrimitive)))
                f.state?.let { put("index", it.index); put("ascending", it.ascending) }
            }
            is Filter.Group<*> -> { put("type", "group"); put("items", JsonArray(f.state.filterIsInstance<Filter<*>>().map(::describe))) }
        }
    }

    /** Sets [list] as [states] says, in the order [described] gave them. */
    @Suppress("UNCHECKED_CAST")
    private fun set(list: FilterList, states: JsonArray?) {
        if (states == null) return
        list.zip(states).forEach { (f, j) -> setOne(f, j) }
    }

    /** [paths]: a filter's place to its value: a Select's choice, "1" for a CheckBox, 1 or 2 for a TriState, "i|asc" for a Sort. */
    @Suppress("UNCHECKED_CAST")
    private fun setPaths(list: FilterList, paths: JsonObject?) {
        paths ?: return
        for ((path, v) in paths) {
            val value = v.jsonPrimitive.contentOrNull ?: continue
            val at = path.split('.').mapNotNull { it.toIntOrNull() }
            var f: Filter<*> = list.getOrNull(at.firstOrNull() ?: continue) ?: continue
            for (i in at.drop(1)) f = (f as? Filter.Group<*>)?.state?.getOrNull(i) as? Filter<*> ?: break
            when (f) {
                is Filter.Select<*> -> value.toIntOrNull()?.let { (f as Filter<Int>).state = it }
                is Filter.CheckBox -> f.state = value == "1"
                is Filter.TriState -> value.toIntOrNull()?.let { f.state = it }
                is Filter.Text -> f.state = value
                is Filter.Sort -> f.state = value.split('|').let { s2 -> s2[0].toIntOrNull()?.let { Filter.Sort.Selection(it, s2.getOrNull(1) != "desc") } }
                else -> {}
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOne(f: Filter<*>, j: JsonElement) {
        val o = j as? JsonObject ?: return
        when (f) {
            is Filter.Select<*> -> o.int("state")?.let { (f as Filter<Int>).state = it }
            is Filter.Text -> o["state"]?.jsonPrimitive?.contentOrNull?.let { f.state = it }
            is Filter.CheckBox -> o["state"]?.jsonPrimitive?.booleanOrNull?.let { f.state = it }
            is Filter.TriState -> o.int("state")?.let { f.state = it }
            is Filter.Sort -> f.state = o.int("index")?.let { Filter.Sort.Selection(it, o["ascending"]?.jsonPrimitive?.booleanOrNull ?: true) }
            is Filter.Group<*> -> (o["items"] as? JsonArray)?.let { items -> f.state.filterIsInstance<Filter<*>>().zip(items).forEach { (a, b) -> setOne(a, b) } }
            else -> {}
        }
    }

    // ---- Settings ----

    /** The source's own settings screen, made as Mihon makes it, its preferences kept where the source reads them. */
    private fun screenOf(s: ConfigurableSource): androidx.preference.PreferenceScreen {
        val manager = androidx.preference.PreferenceManager(app)
        manager.sharedPreferencesName = "source_${s.id}"
        val screen = manager.createPreferenceScreen(app)
        s.setupPreferenceScreen(screen)
        return screen
    }

    /** As the app draws them: each preference with its kind, words, choices and value; groups by their titles. */
    private fun settings(s: ConfigurableSource): JsonElement {
        val screen = screenOf(s)
        fun text(c: CharSequence?) = c?.toString()?.trim()?.ifEmpty { null }
        fun of(p: androidx.preference.Preference): JsonObject? {
            if (!p.isVisible) return null
            return buildJsonObject {
                put("key", p.key); put("title", text(p.title)); put("summary", runCatching { text(p.summary) }.getOrNull()); put("enabled", p.isEnabled)
                when (p) {
                    is androidx.preference.PreferenceGroup -> { put("type", "group"); putJsonArray("items") { for (i in 0 until p.preferenceCount) of(p.getPreference(i))?.let { add(it) } } }
                    is androidx.preference.TwoStatePreference -> { put("type", "switch"); put("value", p.isChecked) }
                    is androidx.preference.ListPreference -> { put("type", "list"); put("value", p.value)
                        putJsonArray("entries") { p.entries.orEmpty().forEach { add(it.toString()) } }; putJsonArray("values") { p.entryValues.orEmpty().forEach { add(it.toString()) } } }
                    is androidx.preference.MultiSelectListPreference -> { put("type", "multi"); putJsonArray("value") { p.values.orEmpty().forEach { add(it) } }
                        putJsonArray("entries") { p.entries.orEmpty().forEach { add(it.toString()) } }; putJsonArray("values") { p.entryValues.orEmpty().forEach { add(it.toString()) } } }
                    is androidx.preference.EditTextPreference -> { put("type", "text"); put("value", p.text); put("message", text(p.dialogMessage)) }
                    else -> put("type", "info")
                }
            }
        }
        return buildJsonArray { for (i in 0 until screen.preferenceCount) of(screen.getPreference(i))?.let { add(it) } }
    }

    /** Set as the screen sets it: the source's own listener first, which may say no. */
    private fun setting(s: ConfigurableSource, key: String, value: JsonElement) {
        val p = screenOf(s).findPreference<androidx.preference.Preference>(key) ?: error("No such setting")
        when (p) {
            is androidx.preference.TwoStatePreference -> { val v = value.jsonPrimitive.boolean; if (p.callChangeListener(v)) p.isChecked = v }
            is androidx.preference.ListPreference -> { val v = value.jsonPrimitive.content; if (p.callChangeListener(v)) p.value = v }
            is androidx.preference.MultiSelectListPreference -> { val v = value.jsonArray.map { it.jsonPrimitive.content }.toSet(); if (p.callChangeListener(v)) p.values = v }
            is androidx.preference.EditTextPreference -> { val v = value.jsonPrimitive.content; if (p.callChangeListener(v)) p.text = v }
            else -> error("Can't be set")
        }
    }


    /** The source's own settings, for the app to draw them. */
    fun configurable(id: Long): ConfigurableSource? = sources[id] as? ConfigurableSource

    companion object {
        const val CALL_MS = 60_000L
        @Volatile private var ready = false

        /** What extensions take from Injekt: the app, its network and Json. */
        fun started(app: Application) = synchronized(this) {
            if (ready) return@synchronized
            Injekt.addSingleton<Application>(app)
            Injekt.addSingleton<Context>(app)
            Injekt.addSingletonFactory { NetworkHelper(app) }
            Injekt.addSingletonFactory { Json { ignoreUnknownKeys = true; explicitNulls = false } }
            ready = true
        }

        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
        private fun JsonObject.i(k: String) = this[k]?.jsonPrimitive?.intOrNull ?: 1
        private fun JsonObject.int(k: String) = this[k]?.jsonPrimitive?.intOrNull
    }
}

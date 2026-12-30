package com.streamlah.manga

import android.app.Application
import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jsoup.Jsoup
import tsuki.MangaLoaderContext
import tsuki.MangaParser
import tsuki.bitmap.Bitmap
import tsuki.bitmap.Rect
import tsuki.config.ConfigKey
import tsuki.config.MangaSourceConfig
import tsuki.model.ContentRating
import tsuki.model.ContentType
import tsuki.model.Demographic
import tsuki.model.Manga
import tsuki.model.MangaChapter
import tsuki.model.MangaListFilter
import tsuki.model.MangaListFilterOptions
import tsuki.model.MangaPage
import tsuki.model.MangaSource
import tsuki.model.MangaState
import tsuki.model.MangaTag
import tsuki.model.SortOrder
import tsuki.network.UserAgents
import tsuki.util.generateUid
import tsuki.util.toAbsoluteUrl
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Kotatsu's sources, as its forks' plugins carry them (Usagi's form, which AnymeX reads too): a .jar of DEX, built against
 * Tsuki (src/main/kotlin/tsuki), naming its sources in an enum of its own (tsuki.model.MangaParserSource) and making each
 * one's parser (tsuki.MangaParserFactoryKt.newParser). Each source is shown to the app as a Mihon one ([KotatsuSource]):
 * its rows, search, filters, titles, chapters, pages and settings go the way Mihon's do.
 */
object Kotatsu {
    /** Whether [file] is such a plugin: DEX with no Android manifest around it (an extension's .apk has one). */
    fun isPlugin(file: File): Boolean = runCatching {
        ZipFile(file).use { z -> z.getEntry("classes.dex") != null && z.getEntry("AndroidManifest.xml") == null }
    }.getOrDefault(false)

    /**
     * The plugin's own name for itself (its Kotlin module's, "plugins", "plugin-source"), the same in each of its builds: a
     * source's id is made with it, so the same site in two plugins is two sources, and one build after another the same.
     */
    fun moduleOf(file: File): String = runCatching {
        ZipFile(file).use { z -> z.entries().asSequence().map { it.name }.firstOrNull { it.startsWith("META-INF/") && it.endsWith(".kotlin_module") } }
            ?.removePrefix("META-INF/")?.removeSuffix(".kotlin_module")
    }.getOrNull() ?: "kotatsu"

    /** Its build, by when its DEX was made: minutes since 2020, which grow with each build. */
    fun versionOf(file: File): Int = runCatching {
        ZipFile(file).use { z -> z.getEntry("classes.dex")?.time }?.let { ((it - EPOCH_2020) / 60_000L).toInt().coerceAtLeast(1) }
    }.getOrNull() ?: 1
    /** The same of a plugin whose DEX says no date (Sheby's builds: 1970), by when the server says the file was made ([lastModified]). */
    fun versionOf(file: File, lastModified: String?): Int = versionOf(file).takeIf { it > 1 }
        ?: lastModified?.takeIf { it.isNotBlank() }?.let { runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(it) }.getOrNull() }
            ?.let { ((it.time - EPOCH_2020) / 60_000L).toInt().coerceAtLeast(1) } ?: 1
    private const val EPOCH_2020 = 1577836800000L

    /** A source's id: from its plugin's name and its own, as Mihon's are made from theirs. */
    fun idOf(module: String, name: String): Long {
        val bytes = MessageDigest.getInstance("MD5").digest("kotatsu/$module/$name".toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
    }

    /** What the app calls the package of one of [module]'s sources: an extension of its own in the list. */
    fun packageOf(module: String, name: String) = "kotatsu.$module.${name.lowercase()}"

    /**
     * The list at [url], a plugin's address: it is fetched (kept in [dir] by its address) and opened, and each of its sources
     * is an extension of the list, all of them the same file. As Mihon's index reads ([Index.read]).
     */
    fun index(url: String, client: OkHttpClient, dir: File, open: (File) -> KotatsuPlugin): JsonElement {
        dir.mkdirs()
        val file = File(dir, md5(url) + ".jar")
        val part = File(dir, md5(url) + ".part")
        // Asked again only if it changed since (its tag and date, as the server last gave them): a plugin is megabytes, and lists are refreshed often.
        val tags = File(dir, md5(url) + ".tags")
        val had = if (file.isFile && tags.isFile) tags.readLines() else emptyList()
        val ask = Request.Builder().url(url).apply {
            had.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { header("If-None-Match", it) }
            had.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { header("If-Modified-Since", it) }
        }.build()
        val same = client.newCall(ask).execute().use { r ->
            if (r.code == 304 && file.isFile) return@use true
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body.byteStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            tags.writeText((r.header("ETag") ?: "") + "\n" + (r.header("Last-Modified") ?: ""))
            false
        }
        if (!same) {
            if (!isPlugin(part)) { part.delete(); tags.delete(); error("Not a Kotatsu plugin") }
            file.delete(); if (!part.renameTo(file)) { part.copyTo(file, overwrite = true); part.delete() }
        }
        val plugin = open(file)
        val version = versionOf(file, runCatching { tags.readLines().getOrNull(1) }.getOrNull())
        val named = nameOf(url)
        return buildJsonObject {
            put("name", named); put("kotatsu", true)
            putJsonArray("extensions") {
                for (s in plugin.entries) addJsonObject {
                    put("package", packageOf(plugin.module, s.name)); put("name", s.title)
                    put("apk", url); put("jar", url); put("version", version)
                    put("versionName", java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(java.util.Date(EPOCH_2020 + version * 60_000L)))
                    put("lang", s.locale.ifEmpty { "all" }); put("nsfw", s.contentType == ContentType.HENTAI || s.contentType == ContentType.DOUJINSHI)
                    put("kotatsu", true); if (s.isBroken) put("broken", true)
                    put("kind", s.contentType.name)
                }
            }
        }
    }

    /** A plugin's list's name: its GitHub repository's ("UMA"), else its file's. */
    fun nameOf(url: String): String {
        val path = url.substringBefore('?').substringAfter("://").split('/')
        // Sheby's repository has several makers' plugins: named by the maker, as the file is.
        if (path.firstOrNull() == "github.com" && path.size > 2 && path[2] != "kotatsu-multi-parsers") return path[2]
        return path.lastOrNull()?.removeSuffix(".jar")?.replaceFirstChar { it.uppercase() }?.ifEmpty { null } ?: "Kotatsu"
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** A plugin opened: its sources, and each one's parser made when first asked for. */
class KotatsuPlugin(val file: File, loader: ClassLoader) {
    val module = Kotatsu.moduleOf(file)
    /** The file as it was opened: another build at the same place is opened anew. */
    val stamp = "${file.length()}|${file.lastModified()}"
    private val enumClass = Class.forName("tsuki.model.MangaParserSource", true, loader)
    val entries: List<MangaSource> = enumClass.enumConstants.orEmpty().map { it as MangaSource }
    private val factory = Class.forName("tsuki.MangaParserFactoryKt", true, loader).getMethod("newParser", enumClass, MangaLoaderContext::class.java)
    fun parser(s: MangaSource): MangaParser = factory.invoke(null, s, KotatsuContext) as MangaParser
}

/**
 * What a Kotatsu parser is given, as Kotatsu's app gives it: the host's own web (Mihon's client: its cookies, its bot
 * checks passed in the app's browser), each request carrying its source's headers and going through the parser itself
 * (which may undo a scrambled picture), its settings kept where a Mihon source keeps its own.
 */
object KotatsuContext : MangaLoaderContext() {
    /** Parsers made, by their source (an enum's constant, so the same site in two plugins is two). */
    val parsers = ConcurrentHashMap<MangaSource, MangaParser>()
    /** Each source's id, which its settings are kept by. */
    val ids = ConcurrentHashMap<MangaSource, Long>()
    val plugins = ConcurrentHashMap<String, KotatsuPlugin>()

    private val network get() = Injekt.get<NetworkHelper>()

    /** The source's headers, where the request doesn't set them, then the source's own say over the request. */
    private object Own : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val asked = chain.request()
            val parser = asked.tag(MangaSource::class.java)?.let { parsers[it] } ?: return chain.proceed(asked)
            val headers = asked.headers.newBuilder()
            runCatching { parser.getRequestHeaders() }.getOrNull()?.forEach { (k, v) -> if (asked.header(k) == null) headers[k] = v }
            val sent = asked.newBuilder().headers(headers.build()).build()
            return parser.intercept(object : Interceptor.Chain by chain {
                override fun request(): Request = sent
            })
        }
    }

    override val httpClient: OkHttpClient by lazy { network.client.newBuilder().apply { interceptors().add(0, Own) }.build() }
    override val cookieJar get() = network.cookieJar

    override fun newParserInstance(source: MangaSource): MangaParser = parsers[source]
        ?: plugins.values.firstOrNull { source in it.entries }?.parser(source)?.also { parsers[source] = it }
        ?: error("Source not loaded")

    override fun getParserSources(): List<MangaSource> = plugins.values.flatMap { it.entries }

    @Deprecated("Provide a base url")
    override suspend fun evaluateJs(script: String): String? = js(script)
    /** Run where the app's JavaScript runs for extensions (QuickJS's stand-in), not in the site's page. */
    override suspend fun evaluateJs(baseUrl: String, script: String): String? = js(script)
    private fun js(script: String): String? = app.cash.quickjs.QuickJs.create().use { it.evaluate(script)?.toString() }

    override fun requestBrowserAction(parser: MangaParser, url: String): Nothing =
        throw java.io.IOException("The site's bot check wasn't passed: open it in the app's browser")

    override fun getConfig(source: MangaSource): MangaSourceConfig = Config(source)
    override fun getDefaultUserAgent(): String = Hooks.agent()?.takeIf { it.isNotBlank() } ?: UserAgents.CHROME_MOBILE

    override fun redrawImageResponse(response: Response, redraw: (image: Bitmap) -> Bitmap): Response {
        val body = response.body
        val bytes = body.bytes()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return response.newBuilder().body(bytes.toResponseBody(body.contentType())).build()
        val out = (redraw(Picture(decoded)) as Picture).bitmap
        val png = ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return response.newBuilder().body(png.toResponseBody("image/png".toMediaTypeOrNull())).removeHeader("Content-Length").build()
    }

    override fun createBitmap(width: Int, height: Int): Bitmap = Picture(android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888))

    private class Picture(val bitmap: android.graphics.Bitmap) : Bitmap {
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height
        override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
            android.graphics.Canvas(bitmap).drawBitmap((sourceBitmap as Picture).bitmap,
                android.graphics.Rect(src.left, src.top, src.right, src.bottom), android.graphics.Rect(dst.left, dst.top, dst.right, dst.bottom), null)
        }
    }

    /** A source's settings, as its screen ([KotatsuSource.setupPreferenceScreen]) keeps them. */
    private class Config(private val source: MangaSource) : MangaSourceConfig {
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: ConfigKey<T>): T {
            val id = ids[source] ?: return key.defaultValue
            val prefs = Injekt.get<Application>().getSharedPreferences("source_$id", 0)
            if (!prefs.contains(key.key)) return key.defaultValue
            return when (key.defaultValue) {
                is Boolean -> prefs.getBoolean(key.key, key.defaultValue as Boolean) as T
                else -> {
                    val v = runCatching { prefs.getString(key.key, null) }.getOrNull()
                    when {
                        // A site's address can't be nothing.
                        key is ConfigKey.Domain -> (v?.trim()?.removePrefix("https://")?.removePrefix("http://")?.trimEnd('/')?.ifEmpty { null } ?: key.defaultValue) as T
                        key is ConfigKey.PreferredImageServer -> v?.ifEmpty { null } as T
                        else -> (v?.ifEmpty { null } ?: key.defaultValue) as T
                    }
                }
            }
        }
    }
}

/** What the filters of a Kotatsu source are named by: the app's own words (it says them in each language), not the source's. */
interface KotatsuWords

/** Those whose choices are the app's own words too (a status, a kind), not the source's (its genres). */
interface KotatsuValues

/** A Kotatsu source's sorts: those it has only one way, and those whose usual way is upwards (names, A to Z). */
interface KotatsuSorts { val oneWay: List<Int>; val upFirst: List<Int> }

/** One of Kotatsu's sources as a Mihon source: what the host asks of a source, made of what its parser does. */
class KotatsuSource(private val plugin: KotatsuPlugin, private val entry: MangaSource) : HttpSource(), ConfigurableSource {
    override val name: String = entry.title
    /** Its name in its plugin (ASURASCANS). */
    val entryName: String get() = entry.name
    override val lang: String = entry.locale.ifEmpty { "all" }
    override val id: Long = Kotatsu.idOf(plugin.module, entry.name).also { KotatsuContext.ids[entry] = it }
    val parser: MangaParser by lazy { KotatsuContext.newParserInstance(entry) }
    override val baseUrl: String get() = "https://" + parser.domain
    override val supportsLatest: Boolean get() = runCatching { SortOrder.UPDATED in parser.availableSortOrders }.getOrDefault(false)
    override val client: OkHttpClient get() = KotatsuContext.httpClient
    val nsfw get() = entry.contentType == ContentType.HENTAI || entry.contentType == ContentType.DOUJINSHI

    override fun headersBuilder(): Headers.Builder = Headers.Builder().apply {
        runCatching { parser.getRequestHeaders() }.getOrNull()?.forEach { (k, v) -> set(k, v) }
        if (get("User-Agent") == null) set("User-Agent", KotatsuContext.getDefaultUserAgent())
        set("Referer", "$baseUrl/")
    }

    // ---- Lists ----

    /** Where each page of a list begins: Kotatsu asks by how many came before, Mihon by page. */
    private val offsets = ConcurrentHashMap<String, Int>()

    private suspend fun list(page: Int, order: SortOrder, filter: MangaListFilter): MangasPage {
        val key = "$order|$filter"
        val offset = if (page <= 1) 0 else offsets["$key|$page"] ?: return MangasPage(emptyList(), false)
        val got = parser.getList(offset, order, filter)
        offsets["$key|${page + 1}"] = offset + got.size
        return MangasPage(got.map(::manga), got.isNotEmpty())
    }

    private fun preferred(vararg wanted: SortOrder): SortOrder {
        val have = parser.availableSortOrders
        return wanted.firstOrNull { it in have } ?: have.firstOrNull() ?: SortOrder.POPULARITY
    }

    override suspend fun getPopularManga(page: Int) = list(page, preferred(SortOrder.POPULARITY, SortOrder.POPULARITY_WEEK, SortOrder.POPULARITY_MONTH, SortOrder.RATING, SortOrder.UPDATED), MangaListFilter.EMPTY)
    override suspend fun getLatestUpdates(page: Int) = list(page, preferred(SortOrder.UPDATED, SortOrder.NEWEST, SortOrder.ADDED), MangaListFilter.EMPTY)

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        val caps = parser.filterCapabilities
        val q = query.trim().ifEmpty { null }
        if (q != null && !caps.isSearchSupported) return MangasPage(emptyList(), false)
        val b = MangaListFilter.Builder().query(q)
        var order: SortOrder? = null
        // A search with filters, where the source can't do both, is a search alone.
        val withFilters = q == null || caps.isSearchWithFiltersSupported
        for (f in filters) when (f) {
            is Sorts -> order = f.chosen()
            is Tags -> if (withFilters) f.state.forEach { t ->
                when (t) {
                    is TagTri -> when (t.state) { Filter.TriState.STATE_INCLUDE -> b.addTag(t.tag); Filter.TriState.STATE_EXCLUDE -> b.excludeTag(t.tag); else -> {} }
                    is TagCheck -> if (t.state) b.addTag(t.tag)
                    else -> {}
                }
            }
            is OneTag -> if (withFilters) f.chosen()?.let(b::addTag)
            is States -> if (withFilters) f.chosen()?.let(b::addState)
            is Ratings -> if (withFilters) f.chosen()?.let(b::addContentRating)
            is Kinds -> if (withFilters) f.chosen()?.let(b::addType)
            is Demographics -> if (withFilters) f.chosen()?.let(b::addDemographic)
            is Locales -> if (withFilters) f.chosen()?.let(b::locale)
            else -> {}
        }
        val sort = order?.takeIf { it in parser.availableSortOrders }
            ?: if (q != null && SortOrder.RELEVANCE in parser.availableSortOrders) SortOrder.RELEVANCE else preferred(SortOrder.POPULARITY, SortOrder.UPDATED)
        return list(page, sort, b.build())
    }

    // ---- Filters: each the app's own words ----

    private class Sorts(val orders: List<SortOrder>, val reverse: Map<SortOrder, SortOrder>) : Filter.Sort("Sort", orders.map { label(it) }.toTypedArray(), Selection(0, orders.firstOrNull() == SortOrder.ALPHABETICAL)), KotatsuWords, KotatsuValues, KotatsuSorts {
        /** Each the usual way round (most, newest first; names A to Z), or its reverse where it has one. */
        fun chosen(): SortOrder? {
            val o = state?.let { orders.getOrNull(it.index) } ?: return null
            val reversed = if (o == SortOrder.ALPHABETICAL) state?.ascending == false else state?.ascending == true
            return if (reversed) reverse[o] ?: o else o
        }
        override val oneWay: List<Int> get() = orders.indices.filter { reverse[orders[it]] == null }
        /** Names go A to Z upwards; the rest most or newest first, downwards. */
        override val upFirst: List<Int> get() = orders.indices.filter { orders[it] == SortOrder.ALPHABETICAL }
    }
    private class TagTri(val tag: MangaTag) : Filter.TriState(tag.title)
    private class TagCheck(val tag: MangaTag) : Filter.CheckBox(tag.title)
    private class Tags(tags: List<Filter<*>>) : Filter.Group<Filter<*>>("Genres", tags), KotatsuWords
    private open class Choose<T>(name: String, val items: List<T>, labels: List<String>) : Filter.Select<String>(name, (listOf("") + labels).toTypedArray()), KotatsuWords {
        fun chosen(): T? = items.getOrNull(state - 1)
    }
    private class OneTag(tags: List<MangaTag>) : Choose<MangaTag>("Genre", tags, tags.map { it.title })
    private class States(s: List<MangaState>) : Choose<MangaState>("Status", s, s.map { label(it) }), KotatsuValues
    private class Ratings(s: List<ContentRating>) : Choose<ContentRating>("Content rating", s, s.map { label(it) }), KotatsuValues
    private class Kinds(s: List<ContentType>) : Choose<ContentType>("Type", s, s.map { label(it) }), KotatsuValues
    private class Demographics(s: List<Demographic>) : Choose<Demographic>("Demographic", s, s.map { label(it) }), KotatsuValues
    /** Its languages, by their codes: the app names them. */
    class Locales(s: List<Locale>) : Filter.Select<String>("Language", (listOf("") + s.map { it.toLanguageTag() }).toTypedArray()), KotatsuWords {
        private val items = s
        fun chosen(): Locale? = items.getOrNull(state - 1)
    }

    override fun getFilterList(): FilterList {
        val options = runCatching { runBlocking { withTimeoutOrNull(30_000) { parser.getFilterOptions() } } }.getOrNull() ?: MangaListFilterOptions()
        val caps = parser.filterCapabilities
        val out = ArrayList<Filter<*>>()
        // The usual way of each (newest, most first), its reverse beside it where there is one.
        val all = parser.availableSortOrders
        val shown = SHOWN.filter { it in all } + all.filter { it !in SHOWN && it !in REVERSES.values }
        if (shown.isNotEmpty()) out += Sorts(shown, shown.mapNotNull { o -> REVERSES[o]?.takeIf { it in all }?.let { o to it } }.toMap())
        val tags = options.availableTags.sortedBy { it.title.lowercase() }
        if (tags.isNotEmpty()) out += if (!caps.isMultipleTagsSupported) OneTag(tags) else Tags(tags.map { if (caps.isTagsExclusionSupported) TagTri(it) else TagCheck(it) })
        if (options.availableStates.isNotEmpty()) out += States(MangaState.entries.filter { it in options.availableStates })
        if (options.availableContentRating.isNotEmpty()) out += Ratings(ContentRating.entries.filter { it in options.availableContentRating })
        if (options.availableContentTypes.isNotEmpty()) out += Kinds(ContentType.entries.filter { it in options.availableContentTypes })
        if (options.availableDemographics.isNotEmpty()) out += Demographics(Demographic.entries.filter { it in options.availableDemographics })
        if (options.availableLocales.isNotEmpty()) out += Locales(options.availableLocales.sortedBy { it.toLanguageTag() })
        return FilterList(out)
    }

    // ---- Titles ----

    private fun manga(m: Manga) = SManga.create().also {
        it.url = m.url; it.title = m.title; it.thumbnail_url = m.largeCoverUrl ?: m.coverUrl
        it.author = m.authors.joinToString(", ").ifEmpty { null }
        it.description = m.description?.let(::plain)
        it.genre = m.tags.joinToString(", ") { t -> t.title }.ifEmpty { null }
        it.status = when (m.state) { MangaState.ONGOING -> SManga.ONGOING; MangaState.FINISHED -> SManga.COMPLETED; MangaState.ABANDONED -> SManga.CANCELLED; MangaState.PAUSED -> SManga.ON_HIATUS; else -> SManga.UNKNOWN }
        it.memo = buildJsonObject { put("public", m.publicUrl); if (m.contentRating == ContentRating.ADULT) put("adult", true) }
    }

    /** A description may be HTML: its text, its lines kept. */
    private fun plain(s: String): String? = (if ('<' in s) Jsoup.parse(s.replace(Regex("(?i)<br\\s*/?>|</p>"), "\n")).wholeText() else s).trim().ifEmpty { null }

    /** A title as the parser knows it, from its address alone (as the app keeps it): its id and page made as Kotatsu makes them. */
    private fun mangaOf(url: String, title: String = "") = Manga(
        parser.generateUid(url), title, emptySet(), url, publicOf(url), -1f, null, null, emptySet(), null, emptySet(), null, null, null, entry,
    )
    private fun publicOf(url: String) = if (url.startsWith("http://") || url.startsWith("https://")) url else url.toAbsoluteUrl(parser.domain)

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val m = parser.getDetails(mangaOf(manga.url, manga.title))
        val made = manga(m).also { it.url = manga.url; it.initialized = true }
        val list = m.chapters.orEmpty()
        // Kotatsu's are oldest first, Mihon's newest first; a branch (a translation of its own) is a group's.
        val out = list.asReversed().map { c ->
            SChapter.create().also {
                it.url = c.url; it.name = c.title?.trim().orEmpty()
                it.chapter_number = if (c.number > 0f) c.number else -1f
                it.scanlator = c.branch?.ifEmpty { null } ?: c.scanlator
                it.date_upload = c.uploadDate
                it.memo = buildJsonObject {
                    put("id", c.id); put("volume", c.volume); c.branch?.let { b -> put("branch", b) }; c.scanlator?.let { s -> put("by", s) }
                    c.title?.let { t -> put("title", t) }; put("n", c.number)
                }
            }
        }
        return SMangaUpdate(made, out)
    }

    private fun chapterOf(c: SChapter): MangaChapter {
        val memo = c.memo
        fun s(k: String) = (memo[k] as? JsonPrimitive)?.contentOrNull
        return MangaChapter(
            (memo["id"] as? JsonPrimitive)?.longOrNull ?: parser.generateUid(c.url), s("title") ?: c.name.ifEmpty { null },
            (memo["n"] as? JsonPrimitive)?.floatOrNull ?: c.chapter_number.coerceAtLeast(0f), (memo["volume"] as? JsonPrimitive)?.intOrNull ?: 0,
            c.url, s("by"), c.date_upload, s("branch"), entry,
        )
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        parser.getPages(chapterOf(chapter)).mapIndexed { i, p -> Page(i, p.url, null) }

    override suspend fun getImageUrl(page: Page): String = parser.getPageUrl(MangaPage(parser.generateUid(page.url), page.url, null, entry))

    /** Through the parser (its headers, and what it undoes of a scrambled picture), as Kotatsu fetches a page. */
    override fun imageRequest(page: Page): Request = Request.Builder().url(page.imageUrl!!)
        .header("Accept", "image/webp,image/png;q=0.9,image/jpeg,*/*;q=0.8").header("Referer", "$baseUrl/")
        .tag(MangaSource::class.java, entry).build()

    override fun getMangaUrl(manga: SManga): String = (manga.memo["public"] as? JsonPrimitive)?.contentOrNull ?: publicOf(manga.url)
    override fun getChapterUrl(chapter: SChapter): String = publicOf(chapter.url)

    // ---- Settings, as the app draws a Mihon source's: their names are the app's own words ----

    override fun setupPreferenceScreen(screen: androidx.preference.PreferenceScreen) {
        val keys = ArrayList<ConfigKey<*>>()
        runCatching { parser.onCreateConfig(keys) }
        val c = screen.context
        for (k in keys.distinctBy { it.key }) {
            val p: androidx.preference.Preference = when (k) {
                is ConfigKey.Domain -> if (k.presetValues.size > 1) androidx.preference.ListPreference(c).apply {
                    entries = k.presetValues.map { it as CharSequence }.toTypedArray(); entryValues = entries; setDefaultValue(k.defaultValue)
                } else androidx.preference.EditTextPreference(c).apply { setDefaultValue(k.defaultValue) }
                is ConfigKey.UserAgent -> androidx.preference.EditTextPreference(c).apply { setDefaultValue(k.defaultValue) }
                is ConfigKey.ShowSuspiciousContent -> androidx.preference.SwitchPreferenceCompat(c).apply { setDefaultValue(k.defaultValue) }
                is ConfigKey.SplitByTranslations -> androidx.preference.SwitchPreferenceCompat(c).apply { setDefaultValue(k.defaultValue) }
                is ConfigKey.PreferredImageServer -> androidx.preference.ListPreference(c).apply {
                    entries = k.presetValues.values.map { (it ?: "") as CharSequence }.toTypedArray()
                    entryValues = k.presetValues.keys.map { (it ?: "") as CharSequence }.toTypedArray()
                    setDefaultValue(k.defaultValue ?: "")
                }
                is ConfigKey.UserInput -> androidx.preference.EditTextPreference(c)
            }
            p.key = k.key; p.title = SETTING_NAMES[k.key.substringBefore('.')] ?: k.key.substringAfter('.')
            screen.addPreference(p)
        }
    }

    companion object {
        /** The orders shown, in this order: each the usual way round. */
        private val SHOWN = listOf(SortOrder.POPULARITY, SortOrder.POPULARITY_TODAY, SortOrder.POPULARITY_WEEK, SortOrder.POPULARITY_MONTH, SortOrder.POPULARITY_YEAR,
            SortOrder.POPULARITY_HOUR, SortOrder.UPDATED, SortOrder.NEWEST, SortOrder.ADDED, SortOrder.RATING, SortOrder.ALPHABETICAL, SortOrder.RELEVANCE)
        private val REVERSES = mapOf(SortOrder.POPULARITY to SortOrder.POPULARITY_ASC, SortOrder.UPDATED to SortOrder.UPDATED_ASC, SortOrder.NEWEST to SortOrder.NEWEST_ASC,
            SortOrder.ADDED to SortOrder.ADDED_ASC, SortOrder.RATING to SortOrder.RATING_ASC, SortOrder.ALPHABETICAL to SortOrder.ALPHABETICAL_DESC)

        /** The app's own words for them, in English (it says them in each language): the same as the app's KotatsuParts.words. */
        fun label(o: SortOrder) = when (o) {
            SortOrder.POPULARITY, SortOrder.POPULARITY_ASC -> "Popular"; SortOrder.POPULARITY_TODAY -> "Popular today"; SortOrder.POPULARITY_WEEK -> "Popular this week"
            SortOrder.POPULARITY_MONTH -> "Popular this month"; SortOrder.POPULARITY_YEAR -> "Popular this year"; SortOrder.POPULARITY_HOUR -> "Popular this hour"
            SortOrder.UPDATED, SortOrder.UPDATED_ASC -> "Recently updated"; SortOrder.NEWEST, SortOrder.NEWEST_ASC -> "Latest"; SortOrder.ADDED, SortOrder.ADDED_ASC -> "Recently added"
            SortOrder.RATING, SortOrder.RATING_ASC -> "Rating"; SortOrder.ALPHABETICAL, SortOrder.ALPHABETICAL_DESC -> "Alphabetical"; SortOrder.RELEVANCE -> "Relevance"
        }
        fun label(s: MangaState) = when (s) { MangaState.ONGOING -> "Ongoing"; MangaState.FINISHED -> "Finished"; MangaState.ABANDONED -> "Cancelled"; MangaState.PAUSED -> "On hiatus"; MangaState.UPCOMING -> "Not out yet"; MangaState.RESTRICTED -> "Restricted" }
        fun label(r: ContentRating) = when (r) { ContentRating.SAFE -> "Safe"; ContentRating.SUGGESTIVE -> "Suggestive"; ContentRating.ADULT -> "NSFW" }
        fun label(t: ContentType) = when (t) {
            ContentType.MANGA -> "Manga"; ContentType.MANHWA -> "Manhwa"; ContentType.MANHUA -> "Manhua"; ContentType.HENTAI -> "Hentai"; ContentType.COMICS -> "Comic"
            ContentType.NOVEL -> "Novel"; ContentType.ONE_SHOT -> "One-shot"; ContentType.DOUJINSHI -> "Doujinshi"; ContentType.IMAGE_SET -> "Image set"
            ContentType.ARTIST_CG -> "Artist CG"; ContentType.GAME_CG -> "Game CG"; ContentType.OTHER -> "Other"
        }
        fun label(d: Demographic) = when (d) { Demographic.SHOUNEN -> "Shounen"; Demographic.SHOUJO -> "Shoujo"; Demographic.SEINEN -> "Seinen"; Demographic.JOSEI -> "Josei"; Demographic.KODOMO -> "Kodomo"; Demographic.NONE -> "Other" }
        /** A setting's name by its key's first part: the app says it in each language. */
        val SETTING_NAMES = mapOf("domain" to "Website", "user_agent" to "User agent", "show_suspicious" to "Show suspicious content", "split_translations" to "Split chapters by translation", "img_server" to "Image server")
    }
}

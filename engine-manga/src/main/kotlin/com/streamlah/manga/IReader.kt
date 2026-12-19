package com.streamlah.manga

import android.app.Application
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.serialization.gson.gson
import ireader.core.http.BrowserEngine
import ireader.core.http.CookieSynchronizer
import ireader.core.http.HttpClientsInterface
import ireader.core.http.NetworkConfig
import ireader.core.http.SSLConfiguration
import ireader.core.prefs.Preference
import ireader.core.prefs.PreferenceStore
import ireader.core.source.CatalogSource
import ireader.core.source.Dependencies
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.ImageBase64
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.Listing
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.MangasPageInfo
import ireader.core.source.model.PageUrl
import ireader.core.source.model.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import okhttp3.Headers
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import ireader.core.source.HttpSource as IrHttpSource
import ireader.core.source.Source as IrSource
import ireader.core.source.model.Filter as IrFilter

/**
 * IReader's extensions (IReaderorg/IReader-extensions: about 165 sites of novels): an .apk on Android, its .jar of JVM
 * classes on computers and iPhone, each one source built on IReader's own API (ireader.core.source, its source-api, which
 * this host carries: build.gradle.kts) and called through Ktor's client and Ksoup. Its manifest names the class
 * (`source.class`, always tachiyomix.extension.Extension), made with the [Dependencies] IReader's app gives it: the
 * host's web ([Web], Mihon's client: its cookies, the app's browser for bot checks) and a place for its preferences.
 * Each is shown to the app as a Mihon source ([IReaderSource]), its titles novels, a chapter's text asked as Tsundoku's are.
 */
object IReader {
    /** The class its manifest names, where it is one of IReader's. */
    fun classOf(meta: Map<String, String>): String? = meta["source.class"]?.takeIf { it.isNotBlank() }

    /** An IReader extension's .jar, built for computers: its classes alone, with no manifest. */
    const val JAR_CLASS = "tachiyomix/extension/Extension.class"

    /** Made as IReader's app makes it: given [Dependencies] where it takes them, else with none. */
    fun make(loader: ClassLoader, name: String, prefs: String): IrSource {
        val c = Class.forName(name, false, loader)
        val deps = Dependencies(Web, Prefs(prefs))
        val made = runCatching { c.getDeclaredConstructor(Dependencies::class.java) }.getOrNull()?.newInstance(deps) ?: c.getDeclaredConstructor().newInstance()
        return made as? IrSource ?: error("Not an IReader source: $name")
    }

    /**
     * The web an IReader source is given: Ktor's client on the host's own OkHttp, as Mihon's sources have it (its cookies,
     * the app's browser passing a site's bot check, its DNS), the app's browser's user agent where the source sets none
     * (Ktor's own, "ktor-client", is turned away by most sites).
     */
    object Web : HttpClientsInterface {
        private val network get() = Injekt.get<NetworkHelper>()
        private val agent = createClientPlugin("StreamlahAgent") {
            onRequest { request, _ -> if (request.headers[HttpHeaders.UserAgent].isNullOrBlank()) request.headers[HttpHeaders.UserAgent] = network.defaultUserAgentProvider() }
        }
        private val client: HttpClient by lazy {
            HttpClient(OkHttp) {
                engine { preconfigured = network.client }
                install(agent)
                // Typed answers (body<T>()) read with Gson, as IReader's own client reads them.
                install(ContentNegotiation) { gson() }
                expectSuccess = false
            }
        }
        override val default: HttpClient get() = client
        override val cloudflareClient: HttpClient get() = client
        /** IReader's own browser: on Android it has no web view here and says so (isAvailable false); on computers it asks as it would. */
        override val browser: BrowserEngine by lazy { BrowserEngine() }
        override val config: NetworkConfig = NetworkConfig()
        override val sslConfig: SSLConfiguration by lazy { SSLConfiguration() }
        /** Its web view's cookies: the host's jar is the app's browser's already. */
        override val cookieSynchronizer: CookieSynchronizer get() = throw UnsupportedOperationException("No web view of IReader's here")
    }

    /** An extension's preferences, kept as a Mihon source's are: in the app's preferences, a file for each extension. */
    class Prefs(name: String) : PreferenceStore {
        private val sp = Injekt.get<Application>().getSharedPreferences("ireader_$name", 0)
        /** Which keys were just set, for those watching them ([Preference.changes]). */
        private val changed = MutableSharedFlow<String>(extraBufferCapacity = 16)

        private inner class Pref<T>(private val key: String, private val default: T, private val read: () -> T, private val write: (T) -> Unit) : Preference<T> {
            override fun key() = key
            override fun get(): T = if (sp.contains(key)) runCatching { read() }.getOrDefault(default) else default
            override fun set(value: T) { write(value); changed.tryEmit(key) }
            override fun isSet() = sp.contains(key)
            override fun delete() { sp.edit().remove(key).apply(); changed.tryEmit(key) }
            override fun defaultValue() = default
            override fun changes(): Flow<T> = changed.filter { it == key }.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<T> = changes().stateIn(scope, SharingStarted.Eagerly, get())
        }

        override fun getString(key: String, defaultValue: String): Preference<String> =
            Pref(key, defaultValue, { sp.getString(key, defaultValue) ?: defaultValue }) { sp.edit().putString(key, it).apply() }
        override fun getLong(key: String, defaultValue: Long): Preference<Long> = Pref(key, defaultValue, { sp.getLong(key, defaultValue) }) { sp.edit().putLong(key, it).apply() }
        override fun getInt(key: String, defaultValue: Int): Preference<Int> = Pref(key, defaultValue, { sp.getInt(key, defaultValue) }) { sp.edit().putInt(key, it).apply() }
        override fun getFloat(key: String, defaultValue: Float): Preference<Float> = Pref(key, defaultValue, { sp.getFloat(key, defaultValue) }) { sp.edit().putFloat(key, it).apply() }
        override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> = Pref(key, defaultValue, { sp.getBoolean(key, defaultValue) }) { sp.edit().putBoolean(key, it).apply() }
        override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
            Pref(key, defaultValue, { sp.getStringSet(key, defaultValue)?.toSet() ?: defaultValue }) { sp.edit().putStringSet(key, it).apply() }
        override fun <T> getObject(key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T): Preference<T> =
            Pref(key, defaultValue, { sp.getString(key, null)?.let(deserializer) ?: defaultValue }) { sp.edit().putString(key, serializer(it)).apply() }
        override fun <T> getJsonObject(key: String, defaultValue: T, serializer: KSerializer<T>, serializersModule: SerializersModule): Preference<T> {
            val json = Json { this.serializersModule = serializersModule; ignoreUnknownKeys = true }
            return getObject(key, defaultValue, { json.encodeToString(serializer, it) }, { json.decodeFromString(serializer, it) })
        }
    }
}

/** One of IReader's sources as a Mihon source: what the host asks of a source, made of what it does. Its titles are novels. */
class IReaderSource(val inner: IrSource, val nsfw: Boolean) : HttpSource() {
    override val name: String = inner.name
    override val lang: String = inner.lang.ifEmpty { "all" }
    override val id: Long = inner.id
    override val baseUrl: String get() = (inner as? IrHttpSource)?.baseUrl.orEmpty()
    private val catalog get() = inner as? CatalogSource ?: error("Can't be browsed")
    private val listings: List<Listing> get() = runCatching { catalog.getListings() }.getOrDefault(emptyList())
    /** Its newest ones: a listing of its own by that name, beside another for its usual list. */
    private val latest: Listing? get() = listings.takeIf { it.size > 1 }?.drop(1)?.firstOrNull { l -> LATEST.any { l.name.contains(it, true) } }
    override val supportsLatest: Boolean get() = latest != null

    override fun headersBuilder(): Headers.Builder = super.headersBuilder().apply { if (baseUrl.isNotEmpty()) set("Referer", "$baseUrl/") }

    // ---- Lists ----

    private fun page(m: MangasPageInfo) = MangasPage(m.mangas.filter { it.key.isNotBlank() }.map(::manga), m.hasNextPage)

    /** Its usual list: the first it has (IReader's app opens on it), else what it gives with none. */
    override suspend fun getPopularManga(page: Int): MangasPage = page(catalog.getMangaList(listings.firstOrNull(), page))
    override suspend fun getLatestUpdates(page: Int): MangasPage = page(catalog.getMangaList(latest ?: listings.firstOrNull(), page))

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        val q = query.trim()
        // Its filters as they were set, back in its own (fresh as it made them, each reset first: some give the same ones each time).
        val own = filters.list.mapNotNull { (it as? Holds)?.own }
        own.forEach(::reset)
        filters.list.forEach(::write)
        // Neither a search nor a filter: its usual list (a list of fetchers answers a search with none with nothing).
        if (q.isEmpty() && own.all(::untouched)) return getPopularManga(page)
        val list = own.toMutableList()
        if (q.isNotEmpty()) list.filterIsInstance<IrFilter.Title>().firstOrNull()?.let { it.value = q } ?: list.add(0, IrFilter.Title().apply { value = q })
        return page(catalog.getMangaList(list, page))
    }

    override fun getFilterList(): FilterList = FilterList(runCatching { catalog.getFilters() }.getOrDefault(emptyList()).mapNotNull(::mihon))

    /** What [IReaderSource] shows of one of its filters: the filter it is. */
    private interface Holds { val own: IrFilter<*> }
    private class Note(override val own: IrFilter<*>) : Filter.Header(own.name), Holds
    private class Words(override val own: IrFilter.Text) : Filter.Text(own.name, own.value), Holds
    private class Choice(override val own: IrFilter.Select) : Filter.Select<String>(own.name, own.options, own.value.coerceIn(0, (own.options.size - 1).coerceAtLeast(0))), Holds
    private class Tick(override val own: IrFilter.Check) : Filter.CheckBox(own.name, own.value == true), Holds
    private class InOut(override val own: IrFilter.Check) : Filter.TriState(own.name, when (own.value) { true -> Filter.TriState.STATE_INCLUDE; false -> Filter.TriState.STATE_EXCLUDE; null -> Filter.TriState.STATE_IGNORE }), Holds
    private class Order(override val own: IrFilter.Sort) : Filter.Sort(own.name, own.options, own.value?.let { Selection(it.index, it.ascending) }), Holds
    private class Of(override val own: IrFilter.Group, items: List<Filter<*>>) : Filter.Group<Filter<*>>(own.name, items), Holds

    private fun mihon(f: IrFilter<*>): Filter<*>? = when (f) {
        // The search's own box is the app's.
        is IrFilter.Title -> null
        is IrFilter.Note -> Note(f)
        is IrFilter.Text -> Words(f)
        is IrFilter.Select -> if (f.options.isEmpty()) null else Choice(f)
        is IrFilter.Check -> if (f.allowsExclusion) InOut(f) else Tick(f)
        is IrFilter.Sort -> if (f.options.isEmpty()) null else Order(f)
        is IrFilter.Group -> Of(f, f.filters.mapNotNull(::mihon))
    }

    private fun reset(f: IrFilter<*>) { f.reset(); (f as? IrFilter.Group)?.filters?.forEach(::reset) }
    private fun untouched(f: IrFilter<*>): Boolean = if (f is IrFilter.Group) f.filters.all(::untouched) else f.isDefaultValue()

    private fun write(f: Filter<*>) {
        when (f) {
            is Words -> f.own.value = f.state
            is Choice -> f.own.value = f.state
            is Tick -> f.own.value = if (f.state) true else null
            is InOut -> f.own.value = when (f.state) { Filter.TriState.STATE_INCLUDE -> true; Filter.TriState.STATE_EXCLUDE -> false; else -> null }
            is Order -> f.own.value = f.state?.let { IrFilter.Sort.Selection(it.index, it.ascending) }
            is Of -> f.state.forEach(::write)
            else -> {}
        }
    }

    // ---- A title ----

    private fun manga(m: MangaInfo) = SManga.create().also {
        it.url = m.key; it.title = m.title.trim(); it.thumbnail_url = absolute(m.cover).ifEmpty { null }
        it.author = m.author.ifBlank { null }; it.artist = m.artist.ifBlank { null }; it.description = m.description.ifBlank { null }
        it.genre = m.genres.filter { g -> g.isNotBlank() }.joinToString(", ").ifEmpty { null }
        // IReader's are Mihon's numbers (0 unknown, 1 ongoing, 2 completed, 3 licensed, 4 finished, 5 cancelled, 6 on hiatus).
        it.status = m.status.toInt().takeIf { s -> s in 0..6 } ?: SManga.UNKNOWN
    }

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val start = MangaInfo(key = manga.url, title = manga.title)
        val info = if (fetchDetails) inner.getMangaDetails(start, emptyList()).let { if (it.key.isBlank()) it.copy(key = manga.url) else it } else start
        val made = manga(info).also { it.url = manga.url; if (it.title.isEmpty()) it.title = manga.title; it.initialized = true }
        val list = if (fetchChapters) inner.getChapterList(info, emptyList()).filter { it.key.isNotBlank() } else emptyList()
        return SMangaUpdate(made, newestFirst(list).map { c ->
            SChapter.create().also {
                it.url = c.key; it.name = c.name.trim()
                it.chapter_number = c.number.takeIf { n -> n >= 0f } ?: ChapterInfo.extractChapterNumber(c.name)
                it.scanlator = c.scanlator.ifBlank { null }
                it.date_upload = c.dateUpload
            }
        })
    }

    /** Mihon's are newest first; IReader's come as each site lists them, mostly oldest first. */
    private fun newestFirst(list: List<ChapterInfo>): List<ChapterInfo> {
        if (list.size < 2) return list
        fun n(c: ChapterInfo) = c.number.takeIf { it >= 0f } ?: ChapterInfo.extractChapterNumber(c.name)
        val first = n(list.first()); val last = n(list.last())
        val upwards = if (first >= 0f && last >= 0f && first != last) first < last
            else list.first().dateUpload > 0 && list.last().dateUpload > 0 && list.first().dateUpload < list.last().dateUpload
        return if (upwards) list.asReversed() else list
    }

    // ---- A chapter ----

    private suspend fun parts(chapter: SChapter) = inner.getPageList(ChapterInfo(key = chapter.url, name = chapter.name), emptyList()).flatMap { p ->
        // A page that is only an address: asked for what is there.
        if (p is PageUrl) listOfNotNull(runCatching { (inner as? IrHttpSource)?.getPage(p) }.getOrNull()) else listOf(p)
    }

    /** Its pictures, where a chapter is of them. */
    override suspend fun getPageList(chapter: SChapter): List<Page> = parts(chapter).mapNotNull { p -> (p as? ImageUrl)?.url?.let(::absolute) }.mapIndexed { i, u -> Page(i, u, u) }

    /** A chapter's text as HTML: each of its passages a paragraph, its pictures among them. */
    suspend fun text(chapter: SChapter): String = buildString {
        for (p in parts(chapter)) when (p) {
            is Text -> p.text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { append("<p>").append(escape(it)).append("</p>\n") }
            is ImageUrl -> append("<p><img src=\"").append(escape(absolute(p.url))).append("\"></p>\n")
            is ImageBase64 -> append("<p><img src=\"").append(escape(if (p.data.startsWith("data:")) p.data else "data:image/jpeg;base64," + p.data)).append("\"></p>\n")
            else -> {}
        }
    }

    private fun absolute(u: String): String = u.trim().let { when {
        it.isEmpty() || it.startsWith("http://") || it.startsWith("https://") || it.startsWith("data:") -> it
        it.startsWith("//") -> "https:$it"
        baseUrl.isEmpty() -> it
        it.startsWith("/") -> baseUrl.trimEnd('/') + it
        else -> baseUrl.trimEnd('/') + "/" + it
    } }

    override fun getMangaUrl(manga: SManga): String = absolute(manga.url)
    override fun getChapterUrl(chapter: SChapter): String = absolute(chapter.url)

    companion object {
        private val LATEST = listOf("latest", "new", "update", "recent")
        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}

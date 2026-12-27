package com.streamlah

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/**
 * Mangayomi's extensions: lists (index.json, anime_index.json, novel_index.json beside each other: one list here) of
 * manga, anime and novel sources, each a .js file run in an engine of its own over nuvio.js and mangayomi.js (its
 * MProvider, Client, Document, SharedPreferences; its extractors are CloudStream's). Those written in Dart are listed
 * but not run. A title's url is the extension's link for it; a chapter's or an episode's [Episode.data], its url.
 */
object MangayomiParts {
    const val POPULAR = "popular"
    const val LATEST = "latest"
    /** The three kinds' lists, which sit side by side: any one of them added brings the others. */
    private val FILES = listOf("index.json", "anime_index.json", "novel_index.json")

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

    /** A list of Mangayomi's: its entries each have a number for an id and the address of their code. */
    fun isList(entries: List<JsonObject>) = entries.isNotEmpty() && entries.all { it.i("id") != null && it.s("sourceCodeUrl") != null && it.s("name") != null }

    /** A list's address and the other kinds' beside it, where it is one of the three. */
    fun siblings(url: String): List<String> {
        val file = url.substringBefore('?').substringAfterLast('/')
        if (file !in FILES) return listOf(url)
        val dir = url.substringBefore('?').substringBeforeLast('/')
        return listOf(url) + FILES.filter { it != file }.map { "$dir/$it" }
    }

    /** What its itemType is here: 0 manga, 1 anime, 2 novels (older lists say isManga). */
    fun kind(o: JsonObject): String = when (o.i("itemType")?.toInt() ?: if (o["isManga"] == null || o.b("isManga")) 0 else 1) {
        1 -> MangaParts.ANIME
        2 -> NovelParts.KIND
        else -> MangaParts.KIND
    }

    fun plugin(o: JsonObject): PluginInfo? {
        val id = o.i("id") ?: return null
        val name = o.s("name") ?: return null
        val code = o.s("sourceCodeUrl") ?: return null
        // 0 Dart, 1 JavaScript; Mihon's, LNReader's and Aidoku's (2 to 4) are lists of their own elsewhere.
        val language = o.i("sourceCodeLanguage")?.toInt() ?: if (code.substringBefore('?').endsWith(".dart")) 0 else 1
        if (language !in 0..1) return null
        val kind = kind(o)
        val lang = o.s("lang")?.lowercase()?.takeIf { it != "all" && it != "multi" }
        val source = buildJsonObject {
            put("id", id); put("name", name); put("baseUrl", o.s("baseUrl").orEmpty()); put("lang", o.s("lang").orEmpty())
            put("isFullData", o.b("isFullData")); put("hasCloudflare", o.b("hasCloudflare"))
            put("dateFormat", o.s("dateFormat").orEmpty()); put("dateFormatLocale", o.s("dateFormatLocale").orEmpty())
            put("apiUrl", o.s("apiUrl").orEmpty()); put("additionalParams", o.s("additionalParams").orEmpty()); put("notes", o.s("notes").orEmpty())
        }
        return PluginInfo(
            "myo-" + kind.lowercase() + "-" + id, name, code, NovelParts.version(o.s("version")), 1, o.s("notes"), lang, o.s("iconUrl"), listOf(kind),
            o.b("isNsfw"), sites = listOfNotNull(o.s("baseUrl")), myo = source.toString(), dart = language == 0,
        )
    }

    /** Its name: its repo.json's, Mangayomi's where it is Mangayomi's, else the place it is kept. */
    fun repo(url: String, entries: List<JsonObject>, named: String?) = Repo(
        url, named ?: if ("mangayomi" in url.lowercase()) "Mangayomi" else url.substringAfter("://").substringBefore('/'), null,
        entries.mapNotNull(::plugin).distinctBy { it.internalName }, null, myo = true,
    )

    fun source(info: PluginInfo, key: String, about: JsonObject?) = Source(
        info.name, key, info.language, true,
        listOfNotNull(POPULAR, LATEST.takeIf { (about?.get("supportsLatest") as? JsonPrimitive)?.booleanOrNull != false }),
        info.iconUrl, info.tvTypes.orEmpty(),
        headers = (about?.get("headers") as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()?.ifEmpty { null },
        myo = true,
    )
    val Source.kind get() = types.firstOrNull() ?: MangaParts.KIND
    /** Its titles are played (anime, a Yorin source's films and series), not read. */
    val Source.played get() = kind != MangaParts.KIND && kind != NovelParts.KIND

    fun title(o: JsonObject, source: Source): Title? =
        Title(plainLabel(o.s("name") ?: return null), o.s("link") ?: return null, source.id, o.s("imageUrl")?.takeIf { it.startsWith("http") }, source.headers, source.kind)

    fun page(value: JsonElement?, source: Source): Page {
        val o = value as? JsonObject ?: return Page(emptyList(), false)
        val items = (o["list"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { x -> title(x, source) } }.distinctBy { it.url }
        return Page(items, items.isNotEmpty() && o.b("hasNextPage"))
    }

    /** Mangayomi's status: 0 ongoing, 1 completed, 2 on hiatus, 3 cancelled, 4 publishing finished. */
    private fun status(n: Long?) = when (n?.toInt()) { 0, 2 -> "Ongoing"; 1, 3, 4 -> "Completed"; else -> null }
    /** "Chapter 12", "Ep. 3.5", "第12话": the number it has, where it has one. */

    fun details(value: JsonElement?, t: Title, source: Source): Details {
        val o = value as? JsonObject ?: throw EngineError(tr("The source gave nothing for this title"))
        val kind = source.kind
        val video = source.played
        // The source lists the newest first, as Mangayomi's do.
        val items = (o["chapters"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.reversed()
        val episodes = items.mapIndexed { i, c ->
            val name = c.s("name")?.let(::plainLabel)
            // Its own number where it gives one (Yorin's), else the one in its name.
            val n = (c["number"] as? JsonPrimitive)?.doubleOrNull ?: MangaParts.numberIn(name)
            val said = n?.let { if (it == kotlin.math.floor(it)) it.toInt().toString() else it.toString() }
            Episode(
                name ?: if (video) tr("Episode {1}", said ?: (i + 1)) else tr("Chapter {1}", said ?: (i + 1)), null,
                n?.takeIf { it == kotlin.math.floor(it) }?.toInt(), c.s("url")!!,
                // A chapter's group where it says, as a Mihon chapter's.
                c.s("thumbnailUrl")?.takeIf { video && it.startsWith("http") }, if (video) c.s("description") else c.s("scanlator"), null,
                uploadedAt(c.s("dateUpload")),
            )
        }.distinctBy { it.data }
        // Numbered only where that tells them all apart.
        val shown = if (episodes.mapNotNull { it.number }.let { it.size == episodes.size && it.distinct().size == it.size }) episodes else episodes.map { it.copy(number = null) }
        val people = listOfNotNull(o.s("author")?.let { Person(plainLabel(it), null, if (video) null else tr("Story")) }, o.s("artist")?.takeIf { it != o.s("author") }?.let { Person(plainLabel(it), null, if (video) null else tr("Art")) })
        return Details(
            t.copy(name = o.s("name")?.let(::plainLabel) ?: t.name, poster = o.s("imageUrl")?.takeIf { it.startsWith("http") } ?: t.poster, type = kind),
            o.s("description")?.let(::plainPlot)?.replace("\n", "  "), null,
            (o["genre"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::plainLabel)?.ifEmpty { null } }.distinct(),
            null, null, shown, emptyList(), people, status(o.i("status")),
            // A Yorin anime's MyAnimeList and AniList ids where it gives them: its trackers and skip times by them.
            ids = listOfNotNull((o.s("link") ?: t.url.takeIf { it.startsWith("http") })?.let { "web" to it }, o.i("malId")?.let { "mal" to "$it" }, o.i("anilistId")?.let { "anilist" to "$it" }).toMap(),
        )
    }
    /** A chapter's pages: each picture's address, and in [MangaPage.image] what it is asked with (JSON), where it says. */
    fun pages(value: JsonElement?): List<MangaPage> = (value as? JsonArray).orEmpty().mapIndexedNotNull { i, x ->
        val o = x as? JsonObject ?: return@mapIndexedNotNull null
        val url = o.s("url") ?: return@mapIndexedNotNull null
        MangaPage(i, url, (o["headers"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.toString(), (o["page"] as? JsonObject)?.toString())
    }

    private val height = Regex("""(\d{3,4})\s*[pP]\b""")
    /** An episode's videos as its extension found them (a magnet or a .torrent among them is a torrent). */
    fun streams(value: JsonElement?, source: Source): Streams {
        val all = (value as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val links = all.mapNotNull { v ->
            val url = v.s("url") ?: return@mapNotNull null
            val headers = (v["headers"] as? JsonObject)?.mapNotNull { (k, x) -> (x as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            val plain = url.substringBefore('?').lowercase()
            val type = when {
                url.startsWith("magnet:") || plain.endsWith(".torrent") -> TORRENT
                // What a Yorin source says it is.
                v.s("container") == "hls" -> "M3U8"
                plain.endsWith(".m3u8") || "m3u8" in url.lowercase() -> "M3U8"
                plain.endsWith(".mpd") -> "DASH"
                else -> "VIDEO"
            }
            val name = plainLabel(v.s("quality").orEmpty()).ifEmpty { source.name }
            val audio = (v["audios"] as? JsonArray).orEmpty().mapNotNull { a -> (a as? JsonObject)?.let { o -> AudioFile(o.s("label").orEmpty(), o.s("file") ?: return@mapNotNull null) } }
            Triple(Stream(name, url, height.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0, type, headers, false, audio = audio, from = source.name), headers, v)
        }
        val subtitles = links.flatMap { (_, headers, v) ->
            (v["subtitles"] as? JsonArray).orEmpty().mapNotNull { s -> (s as? JsonObject)?.let { o -> Subtitle(plainLabel(o.s("label").orEmpty()).ifEmpty { tr("Subtitle") }, o.s("file") ?: return@mapNotNull null, headers) } }
        }.distinctBy { it.url }
        return Streams(SilentSizes.withSound(links.map { it.first }.distinctBy { it.url }), subtitles)
    }

    /** Its settings as the settings page draws a Mihon extension's. */
    fun settings(value: JsonElement?) = MangaSetting.of(value as? JsonArray ?: JsonArray(emptyList()))
}

/**
 * Runs installed Mangayomi extensions: a call at a time each, in an engine of its own ([Platform.sky]). What an extension
 * keeps (its preferences) is handed to [keep]; what it asks of the app (an extractor's links) to [asked].
 */
class MangayomiPlugins(private val platform: Platform, private val keep: (key: String, prefs: Map<String, String>) -> Unit, private val reads: () -> Set<String> = { setOf("en") }, private val asked: ScriptAsk) {
    /** Aidoku's sources: asked as a Yorin manga source is. */
    val aidoku by lazy { AidokuPlugins(platform, reads, keep) }
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
    private var nuvioJs: String? = null; private var env: String? = null
    private val code = HashMap<String, String>()
    private val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
    private val lock = kotlinx.coroutines.sync.Mutex()

    private suspend fun codeOf(path: String): String = lock.withLock {
        code[path] ?: (platform.readBytes(path)?.decodeToString()?.takeIf { it.isNotBlank() } ?: throw EngineError(tr("Its extension is not installed"))).also { code[path] = it }
    }
    fun forget(path: String) { code.remove(path); aidoku.forget(path) }

    /** What [fn] answered; [at]: which of a Yorin extension's sources is asked. */
    suspend fun call(i: Installed, fn: String, args: JsonArray, timeoutMs: Long, at: Int = 0): JsonElement? =
        if (i.info.aidoku) aidoku.call(i, fn, args) else run(i.path, i.key, i.info, i.prefs, fn, args, timeoutMs, at)

    /** An extension's file tried before it is installed: whether it starts, its headers, and whether it has settings (a Yorin extension's: its sources too). */
    suspend fun about(path: String, info: PluginInfo): JsonObject = run(path, null, info, emptyMap(), "about", JsonArray(emptyList()), 30_000) as? JsonObject ?: throw EngineError(tr("The source failed"))

    private var yorinJs: String? = null; private var yorinMedia: String? = null; private var soraJs: String? = null

    private suspend fun run(path: String, key: String?, info: PluginInfo, prefs: Map<String, String>, fn: String, args: JsonArray, timeoutMs: Long, at: Int = 0): JsonElement? {
        val js = codeOf(path)
        val nuvio = nuvioJs ?: com.streamlah.res.Res.readBytes("files/nuvio.js").decodeToString().also { nuvioJs = it }
        val store = JsonObject(prefs.mapValues { JsonPrimitive(it.value) })
        val start = nuvio.replace("__NUVIO_SCRAPER_ID__", JsonPrimitive(info.internalName).toString()).replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\"")
        val setup = if (info.sora) {
            val host = soraJs ?: com.streamlah.res.Res.readBytes("files/sora.js").decodeToString().also { soraJs = it }
            // As Sora loads one: its script, its functions left about in the open (its letters beyond ASCII escaped, as QuickJS here wants).
            listOf(start, "globalThis.__SORA__ = ${SoraParts.setup(info)};\nglobalThis.__MYO_STORE__ = $store;", host, VegaPlugins.script(js.removePrefix("\uFEFF")))
        } else if (info.yorin) {
            val media = YorinParts.kindOf(info) == YorinParts.MEDIA
            val y = yorinJs ?: com.streamlah.res.Res.readBytes("files/yorin.js").decodeToString().also { yorinJs = it }
            val about = buildJsonObject { put("kind", if (media) YorinParts.MEDIA else YorinParts.MANGA); put("index", at); YorinParts.idOf(info)?.let { put("id", it) } }
            listOfNotNull(
                start, "globalThis.__YORIN__ = $about;\nglobalThis.__MYO_STORE__ = $store;", y,
                if (media) yorinMedia ?: com.streamlah.res.Res.readBytes("files/yorin-media.js").decodeToString().also { yorinMedia = it } else null,
                // As Yorin loads one: its bundle, which names what it gives (an SDK's) or leaves its functions about (Zangetsu's).
                "$js\n;globalThis.__yorin_ext = typeof __extension !== 'undefined' ? __extension : null;" +
                    "if (typeof __mediaExtension !== 'undefined') globalThis.__mediaExtension = __mediaExtension;",
            )
        } else {
            val my = env ?: com.streamlah.res.Res.readBytes("files/mangayomi.js").decodeToString().also { env = it }
            listOf(
                start, "globalThis.__MYO_SOURCE__ = ${info.myo ?: "{}"};\nglobalThis.__MYO_STORE__ = $store;", my,
                // As Mangayomi loads one: its code, then its DefaultExtension made (the name is Mangayomi's, misspelt).
                "$js\n;var extention = new DefaultExtension();",
            )
        }
        val call = "__myo_call(${JsonPrimitive(fn)}, $args);"
        val text = room.withPermit { platform.sky(setup, "", call, timeoutMs, asked) }
        val o = runCatching { lax.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw EngineError(tr("The source failed"))
        if (key != null) (o["prefs"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { set ->
            val now = LinkedHashMap(prefs)
            set.forEach { (k, v) -> val t = (v as? JsonPrimitive)?.contentOrNull; if (t == null) now.remove(k) else now[k] = t }
            keep(key, now)
        }
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw EngineError(said(it.lineSequence().first().take(200))) }
        return o["value"]?.takeIf { it !is JsonNull }
    }
    /** What mangayomi.js says it can't do, in the person's words; an extension's own error as it wrote it. */
    private fun said(error: String) = when (error.substringAfter("Error: ").trim()) {
        "streamlah:webview" -> tr("This source needs its site opened in a browser, which Streamlah doesn't do for these sources yet")
        "streamlah:epub" -> tr("This source gives its books as EPUB files, which Streamlah doesn't read yet")
        "streamlah:unsupported" -> tr("This source asks for something Streamlah doesn't do yet")
        else -> error
    }
}

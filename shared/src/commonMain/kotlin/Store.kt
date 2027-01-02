package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

class EngineError(message: String) : Exception(message)
/** What sync was asking the web is left: a private space is opening, and has waited long enough ([Store.untilSpace]). */
class SpaceFirst : Exception()
/** How long a private space waits, opening, for what sync is doing. */
private const val SPACE_WAITS = 1000L

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.int(k: String) = num(k)?.toInt()
private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.arr(k: String) = (this[k] as? JsonArray).orEmpty()
private fun JsonObject.strings(k: String) = arr(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.map(k: String) = (this[k] as? JsonObject)?.mapNotNull { (n, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { n to it } }?.toMap()

/** The app's data and everything that happens to it. Parsing is off the main thread; state changes are on it. */
/** A safe start asked for before the app starts (Android's StartTrouble): see [Store.safe]. */
object SafeStart { var asked = false }

class Store(val platform: Platform, val scope: CoroutineScope) {
    var ready by mutableStateOf(false); private set
    /** What the player asked of how the phone is held ([TurnCover]). */
    val turnAsk = TurnAsk()
    private var savedNow by mutableStateOf(Saved())
    var saved: Saved get() = savedNow; private set(v) { Features.take(v.featuresOff); savedNow = v }
    // What translates, as the person chose: Google, or their own AI.
    init { ownAi = { ownAiOf(saved.prefs, saved.keys) }; Books.here = { booksHere } }
    init { deviceModel = { models.asAi() } }
    init { if (platform.lite) Lite.on = true; Features.take(emptySet()) }
    var rows by mutableStateOf<List<Row>>(emptyList()); private set
    var homeLoading by mutableStateOf(false); private set
    var homeError by mutableStateOf<String?>(null); private set
    /**
     * A safe start (Android's page after a run that closed, [SafeStart]): no extension loads by itself this run (the ways out,
     * the library's update), and Home's source at the start isn't opened until it is asked for ([openSkippedHome]) or chosen
     * again; another one chosen opens as usual. As an extension that closed the app as Home opened it closed it at every
     * start after (Discord, Du5ht: IReader's Standard Ebooks).
     */
    val safe = SafeStart.asked
    /** Home's source a safe start didn't open; null where none was skipped. */
    var skippedHome by mutableStateOf<String?>(null); private set
    fun openSkippedHome() { skippedHome = null; showHome() }
    val busy = mutableStateMapOf<String, Boolean>()
    var notice by mutableStateOf<String?>(null)
    /** Swipe's feed found while its button shows on Home, for a press to play at once ([prepareSwipe]). */
    internal var swipeAhead by mutableStateOf<SwipeAhead?>(null)
    /** Its first title opened paused out of sight, on Wi-Fi ([WarmSwipe]): Swipe's page plays it as it opens. */
    internal var swipeWarm: SwipeWarm? = null
    /** Taken by Swipe's page as it opens, for its streams to be taken up with it. */
    internal var swipeTaken: SwipeWarm? = null
    /** Swipe used on this device before (swiped.txt), read once: One Home for everything finds its titles ahead only then. */
    internal var swipedHere: Boolean? = null
    /** What a press on the notice that says this does (a friend's request: Friends); none on any other. */
    var noticeTap by mutableStateOf<Pair<String, () -> Unit>?>(null)
    /** The mark before a notice that can be pressed: a friend's, unless this says another (a bookmark's). */
    var noticeIcon by mutableStateOf<androidx.compose.ui.graphics.vector.ImageVector?>(null)
    /** [text] said, and a press on it does [tap]. */
    fun tell(text: String, tap: () -> Unit) { if (!entered) { held = Triple(profile.id, text, tap); return }; noticeIcon = null; noticeTap = text to tap; notice = text }
    /** The same, with [icon] before it. */
    fun tell(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tap: () -> Unit) { if (!entered) return; noticeIcon = icon; noticeTap = text to tap; notice = text }
    /** Told while Who's watching (or a lock) is up: said once that profile is entered, not if another one is. */
    private var held: Triple<String, String, () -> Unit>? = null
    fun tellHeld() { val h = held ?: return; if (!entered) return; held = null; if (h.first == profile.id) tell(h.second, h.third) }
    /** Where the next profile starts, switched to from its page: that page (see App). */
    var afterTurn: Screen? = null
    /**
     * Where the person is (App's [Nav]), of the profile it is for: kept here, as long as the app runs, not by the window. Android
     * can make the window again while the app is put away (the screen locked a few seconds, on a reader's phone), and a Nav of
     * the window's own was made afresh with it: the video or the chapter on was left for Home.
     */
    internal var keptNav: Pair<String, Nav>? = null
    /** A notice of something still being done (an install): shown with [Busy] while it is the notice. */
    var doing by mutableStateOf<String?>(null)

    /**
     * [made] of what is kept now, made again only once that changes: everything in it comes of [saved]. Home read its sources six
     * times and more each time it composed, and the library once a title, each read going through every extension and add-on.
     */
    private class Kept<T>(val of: Saved, val adult: Boolean, val value: T)
    private inline fun <T> kept(at: () -> Kept<T>?, keep: (Kept<T>) -> Unit, made: () -> T): T {
        val now = saved; val a = adult
        at()?.takeIf { it.of === now && it.adult == a }?.let { return it.value }
        return made().also { keep(Kept(now, a, it)) }
    }
    /**
     * The profile's extensions that are shown here: one marked NSFW only inside a private space. Outside, one installed in the
     * profile itself (before there were spaces, or from another device) stays installed and synced, listed in Extensions to be
     * moved into the space, but brings nothing to Home, the source picker or search.
     */
    private val shownInstalled get() = saved.installed.filter { !it.off && (adult || !it.info.forAdults) }
    @kotlin.concurrent.Volatile private var sourcesKept: Kept<List<Source>>? = null
    @kotlin.concurrent.Volatile private var homeKept: Kept<List<Source>>? = null
    @kotlin.concurrent.Volatile private var mediaKept: Kept<List<Source>>? = null
    // Each once by its id, which pages key their lists by: two of one id (an extension's source listed twice for a moment) froze
    // an iPhone on the Sources page, as the owner's MovieFox did ("Key … was already used").
    val sources: List<Source> get() = kept({ sourcesKept }, { sourcesKept = it }) { (shownInstalled.flatMap { it.sources }.filter { it.manga == null || platform.reads } + addonSources() + listOfNotNull(streamsSource, nuvioSource) + library.sources()).distinctBy { it.id } }
    /** The media servers and websites of the profile in use: those that go with its extensions ([MediaServer.whose]). An open private space's websites are all its own. */
    val servers: List<MediaServer> get() { val s = saved; if (s.servers.isEmpty()) return s.servers; val kit = s.kitId(); val inside = space != null; return s.servers.filter { (inside && it.kind.web) || it.goesWith(kit) } }
    /** The sets of extensions there are, but [but]'s: the shared one always, as its file stays even while nobody shares. */
    private fun kitsBut(but: String): Set<String> = (profiles.map(::kitId) + kitId(Profile(MAIN))).toSet() - but
    /** Every profile's servers changed by [how], those waiting outside an open private space too; the passwords of those gone go. */
    private suspend fun changeServers(how: (List<MediaServer>) -> List<MediaServer>) {
        val was = saved.servers + space?.outsideSites.orEmpty()
        space?.let { space = it.with(outsideSites = how(it.outsideSites)) }
        val inside = space != null
        change { s -> s.copy(servers = if (inside) how(s.servers.filter { !it.kind.web }) + s.sites else how(s.servers)) }
        val still = (saved.servers + space?.outsideSites.orEmpty()).mapTo(HashSet()) { it.id }
        for (m in was) if (m.id !in still) library.keepSecret(m, null)
    }
    /** The person's own media servers. */
    val library = MediaLibrary(platform, { n, y, show -> explore.lookUp(n, y, show) }) { servers }.also { it.onSecret = { n -> sync.secretChanged(n) } }
    /** Websites added by their address, and what catches a video on a page ([WebsiteKeeper]). */
    val websites = WebsiteKeeper(this)
    /** The add-ons that give streams, asked together for a title known by its IMDb id: one with no catalogs is used this way. */
    private val streamsSource get() = if (addonsOn.none { a -> a.resources.any { it.name == "stream" } }) null else Source(STREMIO, "stremio", null, false, emptyList(), addonsOn.firstOrNull { a -> a.catalogs.isEmpty() && a.resources.any { it.name == "stream" } }?.logo, listOf("Movie", "TvSeries"), ADDON_STREAMS)
    /** Whether Watch on has a Stremio (an add-on with streams) and a Nuvio (a scraper on): without, its card leads to adding them. */
    val hasStremio get() = streamsSource != null
    val hasNuvio get() = nuvioSource != null
    /** Watch on's Nuvio, while any scraper is on. */
    private val nuvioSource get() = if (saved.nuvio.none { l -> l.scrapers.any { l.on(it) } }) null else Source(NUVIO, "nuvio", null, false, emptyList(), null, listOf("Movie", "TvSeries"), NUVIO_STREAMS)
    /** A title of Explore's, as Nuvio's scrapers know it: by its IMDb id, its TMDB number ([tmdb], where Explore knows it) kept so it isn't asked of Cinemeta. Null where no scraper on takes it. */
    fun viaNuvio(t: Title, imdb: String, tmdb: String?): Pair<Source, Title>? {
        if (!imdb.startsWith("tt")) return null
        val type = if (t.isFilm) "movie" else "series"
        val s = nuvioSource ?: return null
        if (nuvioFor(type).isEmpty()) return null
        if (tmdb != null) this.tmdb[imdb] = tmdb
        return s to Title(t.name, "$type|$imdb", s.id, t.poster, null, if (t.isFilm) "Movie" else "TvSeries", t.year, t.score)
    }
    /** Where [id] (a source's) is in Watch on's order: the person's own, else Nuvio, Stremio, then the rest as they came ([at]). */
    fun watchRank(id: String, at: Int = 0): Int = prefs.watchOrder.indexOf(id).takeIf { it >= 0 } ?: (prefs.watchOrder.size + when (id) { NUVIO_ID -> 0; STREMIO_ID -> 1; else -> 2 + at })
    /** Watch on's sources in the person's order. */
    fun <T> inWatchOrder(found: List<T>, id: (T) -> String): List<T> = found.withIndex().sortedBy { watchRank(id(it.value), it.index) }.map { it.value }
    /** Watch on's order as the person arranged [shown] (those on one title's page): the others they arranged before keep their places after them. */
    fun arrangeWatch(shown: List<String>) = setPrefs { it.copy(watchOrder = shown + it.watchOrder.filter { k -> k !in shown }) }
    /** A title of Explore's, as the stream add-ons know it (its IMDb id, or an anime's Kitsu id); null where none gives streams for it. */
    fun viaAddons(t: Title, id: String): Pair<Source, Title>? {
        val type = if (t.isFilm) "movie" else "series"
        val s = streamsSource ?: return null
        if (addonsOn.none { it.gives("stream", type, id) }) return null
        return s to Title(t.name, "$type|$id", s.id, t.poster, null, if (t.isFilm) "Movie" else "TvSeries", t.year, t.score)
    }
    private val kitsuIds = HashMap<String, String>()
    /**
     * An AniList anime as Kitsu numbers it ("kitsu:12"), as anime stream add-ons (Torrentio, AIOStreams) know one that has no IMDb
     * id; asked of Kitsu only where an add-on with streams takes such ids. Null where Kitsu doesn't know it.
     */
    suspend fun kitsuOf(anilist: String): String? {
        kitsuIds[anilist]?.let { return it.ifEmpty { null } }
        if (addonsOn.none { a -> a.resources.any { it.name == "stream" && (it.prefixes.isEmpty() || "kitsu" in it.prefixes || "kitsu:" in it.prefixes) } }) return null
        val text = try { withContext(Dispatchers.Default) { platform.fetch("https://kitsu.io/api/edge/mappings?filter%5BexternalSite%5D=anilist%2Fanime&filter%5BexternalId%5D=${enc(anilist)}&include=item&fields%5Banime%5D=subtype") } }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
        // Kept once Kitsu answered, known or not; not answering is asked again next time.
        return kitsuIdIn(text).also { kitsuIds[anilist] = it.orEmpty() }
    }
    /** The kinds of an add-on's rows, by [exploredAs]: one of its own word (HdHub's "HdHub") is of films and series, so it is in Movies & Dramas, not Anime alone. */
    private fun typesOf(l: List<AddonCatalog>) = l.map { exploredAs(it.type) }.distinct().map { t -> when (t) { "movie" -> "Movie"; "series" -> "TvSeries"; "tv", "channel" -> "Live"; else -> "Anime" } }.distinct()
    /**
     * An add-on's catalogs; one that [Addon.browses] has Cinemeta's too, so it is a source on Home of its own. Their search is the
     * first such add-on's alone, and only where no add-on searches films or series itself: Cinemeta's answer once, not once each.
     */
    private fun rowsOf(a: Addon): List<AddonCatalog> {
        if (!a.browses) return a.catalogs
        val search = addonsOn.none { o -> o.catalogs.any { it.search && (it.type == "movie" || it.type == "series") } } && addonsOn.firstOrNull { it.browses }?.base == a.base
        return a.catalogs + CINEMETA_ROWS.map { if (it.search) it.copy(search = search) else it }
    }
    private fun addonSource(a: Addon) = rowsOf(a).let { rows -> Source(addonName(a), "stremio", null, rows.any { !it.needs }, emptyList(), a.logo, typesOf(rows), a.base) }
    /**
     * An add-on's name as its source has it, whose id must be its own: lists are drawn by it, and two the same closed the app (a
     * user's two add-ons named "Absolute Cinema", on Home at every start). The first of a name keeps it; another of the same name,
     * or one named as the add-ons' streams are ([STREMIO]), has its place among them after it: "Absolute Cinema (2)".
     */
    private fun addonName(a: Addon): String {
        val same = saved.addons.filter { it.name == a.name }
        val n = same.indexOfFirst { it.base == a.base }.coerceAtLeast(0) + (if (a.name == STREMIO) 1 else 0)
        return if (n == 0) a.name else "${a.name} (${n + 1})"
    }
    private fun addonSources() = addonsOn.filter { rowsOf(it).isNotEmpty() }.map(::addonSource)
    /** The add-ons in a group of the person's ([Prefs.addonGroups]): on Home in it, not on their own. */
    private val grouped get() = prefs.addonGroups.flatMapTo(HashSet()) { it.addons }
    /** The person's groups of add-ons, each one source on Home: those with an add-on that is on and has rows. */
    private fun groupSources() = prefs.addonGroups.mapNotNull { g ->
        val all = g.addons.mapNotNull { b -> addonsOn.firstOrNull { it.base == b } }; val rows = all.flatMap { a -> rowsOf(a).filter { !it.needs } }
        if (rows.isEmpty()) null else Source(g.name, "stremio+" + g.id, null, true, emptyList(), all.firstNotNullOfOrNull { it.logo }, typesOf(rows), ADDON_GROUP + g.id)
    }
    /** The rows of an add-on, or of a group ([ADDON_GROUP]), by [Source.addon]: as the person arranged them, those hidden too where [hidden]. */
    fun shelves(key: String, hidden: Boolean = false): List<AddonRow> {
        val g = if (key.startsWith(ADDON_GROUP)) prefs.addonGroups.firstOrNull { it.id == key.removePrefix(ADDON_GROUP) } ?: return emptyList() else null
        val from = if (g != null) g.addons.mapNotNull { b -> addonsOn.firstOrNull { it.base == b } } else listOfNotNull(saved.addons.firstOrNull { it.base == key })
        // A group's rows know their add-on; an add-on's are keyed as they always were, so its kept rows still page.
        return arrange(from.flatMap { a -> rowsOf(a).filter { !it.needs }.map { c -> AddonRow(a, c, (if (g != null) a.base + "|" else "") + c.type + "|" + c.id) } }, prefs.catalogs[key], hidden)
    }
    /** Rows moved or shown again or hidden, on the page of [key]'s rows. */
    fun moveShelf(key: String, row: String, by: Int) { setPrefs { p -> p.copy(catalogs = p.catalogs + (key to p.catalogs[key].moved(shelves(key, true), row, by))) }; if (current?.addon == key) showHome() }
    fun hideShelf(key: String, row: String, hide: Boolean) {
        setPrefs { p -> val l = p.catalogs[key] ?: RowsLayout(); p.copy(catalogs = p.catalogs + (key to l.copy(hidden = if (hide) l.hidden + row else l.hidden - row))) }
        if (current?.addon == key) showHome()
    }
    /** As the add-ons give them, all shown. */
    fun resetShelves(key: String) { setPrefs { it.copy(catalogs = it.catalogs - key) }; if (current?.addon == key) showHome() }
    /** A new group of add-ons; its id. */
    fun newAddonGroup(name: String, addons: List<String> = emptyList()): String {
        val id = "g" + platform.now().toString(36) + (0..999).random()
        setPrefs { it.copy(addonGroups = it.addonGroups + AddonGroup(id, name.take(40), addons)) }
        return id
    }
    fun renameAddonGroup(id: String, name: String) {
        val was = groupSources().firstOrNull { it.addon == ADDON_GROUP + id }?.id
        setPrefs { p -> p.copy(addonGroups = p.addonGroups.map { if (it.id == id) it.copy(name = name.take(40)) else it }) }
        // Its source is known by its name: Home stays on it, and where it was placed.
        val now = groupSources().firstOrNull { it.addon == ADDON_GROUP + id }?.id
        if (was != null && now != null && was != now) {
            setPrefs { p -> p.copy(mediaSource = p.mediaSource.mapValues { if (it.value == was) now else it.value }, placed = p.placed[was]?.let { p.placed - was + (now to it) } ?: p.placed,
                mediaOrder = p.mediaOrder.mapValues { (_, l) -> l.map { if (it == was) now else it } }, posterSizes = p.posterSizes[was]?.let { p.posterSizes - was + (now to it) } ?: p.posterSizes,
                posters = p.posters.across[was]?.let { p.posters.copy(across = p.posters.across - was + (now to it)) } ?: p.posters) }
            if (saved.currentSource == was) change { it.copy(currentSource = now) }
        }
    }
    /** [base] put in group [id] at its end, or taken out of it. */
    fun toggleInGroup(id: String, base: String) { val was = current?.id; setPrefs { p -> p.copy(addonGroups = p.addonGroups.map { g -> if (g.id != id) g else g.copy(addons = if (base in g.addons) g.addons - base else g.addons + base) }) }; if (current?.addon == ADDON_GROUP + id || current?.id != was) showHome() }
    /** Gone, and its add-ons on Home on their own again. */
    fun deleteAddonGroup(id: String) { val was = current?.id; setPrefs { p -> p.copy(addonGroups = p.addonGroups.filter { it.id != id }, catalogs = p.catalogs - (ADDON_GROUP + id)) }; if (current?.id != was) showHome() }
    /** The add-ons that are on. */
    private val addonsOn get() = saved.addons.filter { !it.off }
    private fun addonOf(s: Source) = saved.addons.first { it.base == s.addon }
    /** SkyStream's plugins; what each keeps of its own is kept with it. */
    val sky = SkyPlugins(platform) { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }
    private suspend fun skyOf(s: Source) = whole(saved.installed.firstOrNull { it.key == s.plugin } ?: throw EngineError(tr("Its extension is not installed")))
    /** LNReader's plugins (novels); what each keeps (its storage) is kept with it, as a SkyStream plugin's is. */
    val novels = NovelPlugins(platform) { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }
    /** Mangayomi's extensions (manga, anime and novels); what each keeps (its preferences) is kept with it; its extractors are the engine's. */
    val myo = MangayomiPlugins(platform, { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }, { reads }) { what, payload ->
        when (what) {
            "extract" -> extracted(payload as? JsonObject ?: JsonObject(emptyMap()))
            "webview" -> (payload as? JsonObject)?.let { platform.runPage(it) }?.toString()
            "epub" -> (payload as? JsonObject)?.let { sourceBooks.asked(it) }
            else -> null
        }
    }
    /** Vega's providers; what each keeps (its kvStore, its settings among it) is kept with it. */
    val vega = VegaPlugins(platform) { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }
    /** A page of a Vega provider's catalog or genre ([filter]): there is more while a page has any. */
    private suspend fun vegaPage(source: Source, filter: String, page: Int): Page =
        VegaParts.titles(vega.call(skyOf(source), "posts", JsonArray(listOf(JsonPrimitive(filter), JsonPrimitive(page))), 45_000), source).let { Page(it, it.isNotEmpty()) }
    /** A Vega provider's catalog and genres; its genres are its one category. */
    private suspend fun vegaCatalog(source: Source): JsonElement? = vega.call(skyOf(source), "catalog", JsonArray(emptyList()), 45_000).also { cat ->
        val got = VegaParts.genres(cat)
        categories[source.id] = got
        if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
    }
    /** One call of a Mangayomi extension's, or of the Yorin source's of its extension. */
    /** One of Aidoku's sources (asked as a Yorin manga source is, its home its own). */
    /** One of Sora's modules: searched, its home only what an empty search gives. */
    private fun soraOf(source: Source) = source.myo && saved.installed.firstOrNull { it.key == source.plugin }?.info?.sora == true
    private fun aidokuOf(source: Source) = source.myo && saved.installed.firstOrNull { it.key == source.plugin }?.info?.aidoku == true
    private suspend fun myoCall(source: Source, fn: String, args: List<JsonElement>, timeoutMs: Long) = myo.call(skyOf(source), fn, JsonArray(args), timeoutMs, source.yorin ?: 0)
    private suspend fun myoPage(source: Source, section: String, page: Int): Page = MangayomiParts.page(
        // A row of a Yorin media source's home, by its own name for it.
        if (section.startsWith(YORIN_ROW)) myoCall(source, "row", listOf(JsonPrimitive(section.removePrefix(YORIN_ROW)), JsonPrimitive(page)), 45_000)
        else myoCall(source, if (section == MangayomiParts.LATEST) "latest" else "popular", listOf(JsonPrimitive(page)), 45_000), source)
    private suspend fun novelPage(source: Source, section: String, page: Int): Page =
        NovelParts.page(novels.call(skyOf(source), "popular", JsonArray(listOf(JsonPrimitive(page), JsonPrimitive(section == NovelParts.LATEST), JsonObject(emptyMap()))), 45_000), source)
    /** A few chapters' text, the one being read and those around it, so that turning on is at once. */
    private val chapterText = LinkedHashMap<String, List<Passage>>()
    /** A novel's chapter as passages: [Episode.data] is the chapter's path at its source. Downloaded, from this device unless [online]. */
    suspend fun novelChapter(t: Title, e: Episode, online: Boolean = false): List<Passage> {
        if (!online) downloads.passagesOf(t, e.data)?.let { return it }
        val key = t.source + "|" + e.data
        chapterText[key]?.let { return it }
        if (t.source == OWN_BOOKS) return ownBooks.chapter(t, e).also { chapterText[key] = it; while (chapterText.size > 6) chapterText.remove(chapterText.keys.first()) }
        val source = source(t.source)?.takeIf { it.novel || it.myo || it.hostNovel } ?: throw EngineError(tr("Its source is not installed"))
        // One of Tsundoku's (Mihon's kind): the manga host asks it for the chapter's text, [Episode.data] the chapter as it gave it.
        if (source.hostNovel) {
            ensure(source)
            val html = (mangaCall("text") { put("source", source.manga); put("chapter", json.parseToJsonElement(e.data)) } as? JsonPrimitive)?.contentOrNull.orEmpty()
            val got = withContext(Dispatchers.Default) { passages(html, mangaWeb(t, e) ?: siteOf(source)) }
            chapterText[key] = got
            while (chapterText.size > 6) chapterText.remove(chapterText.keys.first())
            return got
        }
        val i = skyOf(source)
        val html = if (source.myo) (myoCall(source, "html", listOf(JsonPrimitive(t.name), JsonPrimitive(e.data)), 60_000) as? JsonPrimitive)?.contentOrNull.orEmpty()
            else (novels.call(i, "chapter", JsonArray(listOf(JsonPrimitive(e.data))), 60_000) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val got = withContext(Dispatchers.Default) { passages(html, if (source.myo) e.data.takeIf { it.startsWith("http") } ?: siteOf(source) else i.info.description) }
        chapterText[key] = got
        while (chapterText.size > 6) chapterText.remove(chapterText.keys.first())
        return got
    }
    /** Streams a SkyStream plugin gave with a title, by what they play. */
    private val skyReady = HashMap<String, JsonArray>()
    private suspend fun skyStreams(source: Source, data: String): Streams {
        val i = skyOf(source)
        val value = skyReady[source.id + "|" + data] ?: sky.call(i, "loadStreams", listOf(data), 60_000)
        val got = SkyParts.streams(value, source.name, true, sky::keepPlaylist)
        if (torrents.can) return got
        leftOut(data, got.links.filter { it.torrent }.map { it.url })
        return got.copy(links = got.links.filterNot { it.torrent })
    }
    val homeSources: List<Source> get() = kept({ homeKept }, { homeKept = it }) { (shownInstalled.flatMap { i ->
        i.sources.filter { it.hasMainPage && (it.manga == null || platform.reads) }.map { s -> if (s.types.isEmpty()) s.copy(types = i.info.tvTypes.orEmpty()) else s }
    } + groupSources() + addonSources().filter { it.hasMainPage && it.addon !in grouped } + library.sources()).distinctBy { it.id }.filter { prefs.onHere(it) } }
    /** Inside a private space, those of [homeSources] that come from its extensions marked NSFW: their rows lead Explore there. Outside, none. */
    val adultSources: List<Source> get() = if (!adult) emptyList() else {
        val ids = saved.installed.filter { it.info.forAdults }.flatMapTo(HashSet()) { i -> i.sources.map { it.id } }
        homeSources.filter { it.id in ids }
    }
    /** Titles already opened or shown in the banner: they open at once. */
    private val known = LinkedHashMap<String, Details>()
    /** A source's title opened from Explore: Explore's poster and wide picture, which showed there, before the source's own (Cinemeta's for a new show is missing). */
    private val lent = HashMap<String, Pair<String?, String?>>()
    fun lend(t: Title, poster: String?, background: String?) { if (poster != null || background != null) lent[t.key] = poster to background }
    /** [t] with Explore's poster where it was opened from there. */
    private fun lentTo(t: Title) = lent[t.key]?.first?.let { t.copy(poster = it) } ?: t
    /** The category Explore was in when [t] was chosen there: it stays in that one's Keep watching, whatever its source. */
    private val started = HashMap<String, Media>()
    fun startIn(t: Title, m: Media) { if (prefs.categories) started[t.key] = m }
    private fun startedIn(t: Title, was: Progress?) = started[t.key]?.name ?: was?.media ?: playedIn(t)?.name
    /**
     * A title of a source in more than one category, first played in one of them: it stays in that one's Keep watching
     * (WatchDrama shown in Movies and in Shorts, its dramas played in Shorts), where what it says it is doesn't say otherwise.
     */
    private fun playedIn(t: Title): Media? {
        if (!prefs.categories) return null
        val s = source(t.source) ?: return null; val m = prefs.mediaNow; val kinds = prefs.mediaOf(s)
        return m.takeIf { kinds.size > 1 && it in kinds && !prefs.aside(t, s, it) }
    }
    /** Home's sources in the category in use, in the person's order. */
    val mediaSources: List<Source> get() = kept({ mediaKept }, { mediaKept = it }) { if (prefs.categories) prefs.sourcesIn(homeSources, prefs.mediaNow) else homeSources.filterNot { prefs.musicOnly(it) } }
    val current get() = mediaSources.let { l -> l.firstOrNull { it.id == saved.currentSource } ?: l.firstOrNull { it.id == prefs.mediaSource[prefs.mediaNow.name] } ?: l.firstOrNull() }
    /** A title kept from a Mihon backup whose source wasn't here opens at one of the same Mihon id installed since ([MIHON_GONE]). */
    fun source(id: String) = sources.firstOrNull { it.id == id } ?: offSource(id) ?: (if (remoteHost.hushed) everySource().firstOrNull { it.id == id } else null) ?: (if (id == OWN_BOOKS) booksSource else null) ?: goneMihonId(id)?.let { importedSource(it, goneMihonName(id)) }
    /** What the person's own books are of ([OwnBooks]): never listed among the sources, as there is nothing to look through. */
    private val booksSource get() = Source(tr("Your books"), "own", types = listOf("Novels"), key = OWN_BOOKS)
    /** Those hidden outside a private space too ([shownInstalled]): for what a phone's private space plays here ([RemoteHost.hushed]). */
    fun everySource(): List<Source> = (sources + saved.installed.filter { !it.off && it.info.forAdults }.flatMap { it.sources }.filter { it.manga == null }).distinctBy { it.id }
    /**
     * A source of an extension or website turned off ([Installed.off], [MediaServer.off]): not on Home, in Search or asked at a Play,
     * but a title saved from it (My list, Continue watching, history) still opens and plays.
     */
    private fun offSource(id: String): Source? =
        saved.installed.firstOrNull { i -> i.off && (adult || !i.info.forAdults) && i.sources.any { it.id == id } }?.sources?.firstOrNull { it.id == id }?.takeIf { it.manga == null || platform.reads }
            ?: library.offSources().firstOrNull { it.id == id }

    private val loaded = HashSet<String>()
    private val loadLock = Mutex()
    private val saveLock = Mutex()
    private var homeJob: Job? = null

    val language get() = prefs.language ?: appLanguage(platform.language)
    fun start() = scope.launch {
        val (kept, found) = withContext(Dispatchers.Default) { platform.readKept(SAVED, SAVED_LAST, aside = "saved.unread.json",
            mend = { t -> mended(json, Saved.serializer(), t) { platform.note("Saved: $it couldn't be read whole") } }) { json.decodeFromString<Saved>(it) } }
        if (found != ReadAs.Well) platform.note("Saved: not read as it was left ($found)")
        saved = kept ?: Saved()
        // Nothing was ever kept here: subtitles begin in the app's language, and go with it while it is chosen (LanguageChoice.kt).
        if (kept == null && found == ReadAs.Well) { fresh = true; saved = saved.copy(prefs = saved.prefs.copy(subtitleLang = subtitlesFor(language))) }
        saved = saved.copy(installed = saved.installed.map { i -> platform.here(i.path).let { if (it == i.path) i else i.copy(path = it) } }).let(::liveApart).let(::barsApart)
        launch { runCatching { library.warm() } }
        launch { readLooks() }
        launch { readStandIns() }
        launch { readSignIns() }
        launch { mendSignedLists() }
        platform.own?.let { o -> o.onSay = { notice = it.take(160) }; o.onPage = { platform.openPage(it) }; o.onCard = { card = true } }
        EngineEvents.onRepository = { handed.trySend(it) }
        EngineEvents.onCheck = { o -> scope.launch { tookCheck(o) } }
        EngineEvents.onLink = { o -> scope.launch { told[(o["tell"] as? JsonPrimitive)?.contentOrNull]?.invoke(o) } }
        platform.network(netPrefs); platform.letInspect(prefs.browser.inspect); limitVideo()
        Lang.use(language)
        // Older than it was, or nothing: what sync knows of is asked for again from the start.
        tidyParts()
        sync.start(again = found != ReadAs.Well); friends.start(); music.shared.start(); trackers.start(); downloads.start(); scope.launch { models.load() }; scope.launch { ownMpv.load() }; scope.launch { plays.ready() }
        // Songs of the person's that are to be here (from their other devices, lists kept downloaded) and aren't, once the downloads are read.
        music.fetchWanted()
        sweepOpened()
        tidyHomeFiles()
        // Once Home is drawn, not while it is; apart from the start, which is waited for.
        scope.launch { delay(30_000); runCatching { platform.sweepPictures() } }
        coversOnce()
        launch { readEpisodeTotals() }
        launch { knowSpaceWay() }
        // Decided once, as it starts: a PIN set later, or a profile that comes from elsewhere, asks nothing in the middle of a film.
        asked = !saved.askProfile || profiles.size < 2
        unlocked = !profile.locked
        ready = true
        if (safe) skippedHome = current?.id
        showHome()
        checkClock()
        // The person's own books and songs, once Home is drawn; what other devices may take from here, from then on.
        OwnPictures.store = this@Store
        launch { ownBooks.ready() }
        scope.launch { delay(4_000); ownBooks.ready(); ownSongs.ready(); nearby.start() }
        // With sync on and no copy, sync brings it back.
        if (found == ReadAs.Last) notice = tr("What is saved here was damaged, maybe by a loss of power. The last good copy is back")
        else if (found == ReadAs.Lost && !sync.on) notice = tr("What was saved here is damaged, maybe by a loss of power, and can't be read. Restore a backup to get it back")
        // The copy: once the app has settled, then a few times a day while it stays open.
        scope.launch { delay(30_000); while (true) { runCatching { keepLast() }; delay(6 * 60 * 60_000L) } }
        // Frames: the history read once, seasons, tips, and what is got (FrameKeeper.kt).
        frames.begin(); scope.launch { frames.run() }
        if (!safe) launch { loadWaysOut() }
        if (!safe) scope.launch { delay(4_000); fetchParts(platform) { prefs } }
        findCovers()
        // The library's update when it is due, caught-up shows, the person's shows' dates (what is new, said as notifications):
        // once the app has settled, then looked at every half hour while it is open.
        if (!safe) scope.launch { delay(20_000); while (true) { untilWatched(); lookForNew(); delay(30 * 60_000L) } }
    }

    private var clockAsked = 0L
    /** Sites that sign what is asked with the time turn away a device whose clock is wrong, and don't say why. */
    fun checkClock() {
        val asked = platform.now(); val at = saved.repos.firstOrNull()?.url ?: return
        if (kotlin.math.abs(asked - clockAsked) < 300_000) return
        clockAsked = asked
        scope.launch {
            val off = platform.clockOff(at) ?: return@launch
            if (kotlin.math.abs(off) >= 300_000) notice = tr("This device's clock is {1} minutes off, so some sources won't load. Set its time.", kotlin.math.abs(off) / 60_000)
        }
    }

    val sync = Sync(this)
    /** Each profile's friends, by its own key (Friends.kt). */
    val friends = Friends(this)
    /** This device as a TV or computer a phone controls, and as the phone that does (Remote.kt). */
    val remoteHost = RemoteHost(this)
    val remote = RemoteControl(this)
    fun keepRemote(s: RemoteScreen) = change { it.copy(remotes = it.remotes + (s.room to s)) }
    fun removeRemote(s: RemoteScreen) { change { it.copy(remotes = it.remotes - s.room) }; remote.settle() }
    val party = Party(platform, scope).also { p -> p.hosted = { code -> tally { it.copy(hosted = it.hosted + code) } }; p.hushed = { space != null }; p.toMusic = { c -> music.toRoom(c) }; p.proven = { code, l -> frames.proven(code, l) } }
    /** Frames: what is counted, got, worn and told of (FrameKeeper.kt). */
    val frames = FrameKeeper(this)
    val trackers = Trackers(platform, scope) { saved.profile }.also { it.onSecret = { n -> sync.secretChanged(n) }; it.hushed = { space != null } }
    /** Saved manga put on AniList by themselves, where that is on. */
    val mangaTrack = MangaTrack(trackers, platform, scope, { saved.profile })
    /** [quiet]: it came from another device, or isn't theirs to hear. */
    private fun change(quiet: Boolean = false, block: (Saved) -> Saved) {
        val old = saved
        saved = block(saved)
        // A private space open: the others hear only what is outside it, and it is sealed into its own file.
        val sp = space
        if (!quiet) { if (sp == null) sync.noticed(old, saved) else sync.noticed(outside(old, sp), outside(saved, sp)) }
        if (sp != null && (old.shelf() != saved.shelf() || old.kit() != saved.kit() || old.sites != saved.sites)) keepSpace()
        // A title added to My list, or sharper posters turned on: theirs are looked for.
        if (saved.prefs.hdCovers && (old.library !== saved.library || !old.prefs.hdCovers)) findCovers()
        // Writes whatever is newest when its turn comes, so a burst ends in one correct file: one write waiting at a time, as
        // each wrote the whole of it again (sync taking in another device's changes made dozens at once on a Mi Box 4).
        if (!saveWaiting) {
            saveWaiting = true
            scope.launch { saveWaiting = false; writeSaved(newest = true) }
        }
    }
    @kotlin.concurrent.Volatile private var saveWaiting = false
    private var lastKept: Saved? = null
    /** The order what is saved was looked at in: an older look never goes over a newer one. */
    @kotlin.concurrent.Volatile private var saveTurn = 0L
    @kotlin.concurrent.Volatile private var changeTurn = 0L
    private var savedTurn = 0L
    private var keptTurn = 0L
    /**
     * Writing, one at a time, let go of without the main thread: a computer's window closing holds that thread until the last save is
     * done ([leaving]), and a save under way that needed it to end kept the last one waiting until the app was gone, what was chosen
     * just before lost (jeckson, Discord: asked for the language at every start).
     */
    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.Default) { saveLock.withLock { block() } }
    /** What is saved, as it is now, written. Looked at where it is called (the main thread: a private space opening is never seen halfway). [newest]: left to a later change's, where one waits. */
    private suspend fun writeSaved(newest: Boolean = false) {
        val n = ++saveTurn; if (newest) changeTurn = n
        val s = outside(saved)
        locked { if (n > savedTurn && (!newest || n == changeTurn)) { platform.writeJson(SAVED, json, Saved.serializer(), s); savedTurn = n } }
    }
    /**
     * What is saved, as it stands, kept a second time ([SAVED_LAST]), for a start that can't read the first. Also at once where
     * something is to be gone from here (moved into a private space, all reset), so it doesn't stay in the copy.
     */
    suspend fun keepLast() {
        val n = ++saveTurn; val s = outside(saved)
        locked { if (n > keptTurn) { if (s != lastKept) { platform.writeJson(SAVED_LAST, json, Saved.serializer(), s); lastKept = s }; keptTurn = n } }
        sync.keepLast()
        downloads.keepLast()
    }

    /** The player open now keeps where it is, at once ([KeepsPlace]): the app going away. */
    @kotlin.concurrent.Volatile var placeNow: (() -> Unit)? = null
    /**
     * The app going away (to the background, or [closing] on a computer): where the player is, kept now rather than at its next ten
     * seconds, written to the device and sent to sync at once rather than at places' slower turn ([Sync.turn]), for another device to go on from there.
     */
    suspend fun leaving(closing: Boolean = false) {
        runCatching { placeNow?.invoke() }
        writeSaved()
        sync.keepNow()
        if (closing) sync.sendNow() else if (sync.on) sync.run()
    }

    /** The profile's music changed: liked, playlists, artists, played lately. */
    fun changeMusic(quiet: Boolean = false, block: (MusicSaved) -> MusicSaved) {
        val was = saved.music; change(quiet) { s -> s.copy(music = block(s.music).detailed()) }; val now = saved.music
        // Only what was played lately (at every song's start): nothing to fetch, and no list to sort the device's own songs by.
        if (was.liked === now.liked && was.lists === now.lists && was.keptDown === now.keptDown && was.choices === now.choices) return
        if (was.lists !== now.lists) music.shared.changed()
        music.fetchWanted(); ownSongs.listsChanged()
    }
    /** Music's lists of sources, and the sources turned on from them. */
    fun changeMusicSources(quiet: Boolean = false, block: (Saved) -> Saved) = change(quiet) { block(it) }

    /**
     * The engine answers that an extension isn't loaded (it was let go, or the engine started again) where the app thought it was:
     * loaded again and asked once more, as a restart of the app did, rather than failing until one.
     */
    private suspend fun call(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject = try { callOnce(method, params) } catch (e: EngineError) {
        val path = buildJsonObject(params).str("plugin")
        val plugin = path?.let { p -> saved.installed.firstOrNull { it.path == p } }
        if (plugin == null || !lost(e)) throw e
        loaded.remove(plugin.path); load(plugin)
        callOnce(method, params)
    }
    private suspend fun mangaCall(method: String, params: JsonObjectBuilder.() -> Unit): JsonElement = try { mangaOnce(method, params) } catch (e: EngineError) {
        val id = buildJsonObject(params).str("source")
        val plugin = id?.let { m -> saved.installed.firstOrNull { i -> isManga(i) && i.sources.any { it.manga == m } } }
        if (plugin == null || !lost(e)) throw e
        loaded.remove(plugin.path); load(plugin)
        mangaOnce(method, params)
    }
    private fun lost(e: EngineError) = e.message.orEmpty().let { "no loaded provider" in it || "isn't loaded" in it || "Source not loaded" in it }

    private suspend fun callOnce(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject = withContext(Dispatchers.Default) {
        val request = buildJsonObject { put("id", 1); put("method", method); put("params", buildJsonObject(params)) }
        val about = if (method in NOTED) "$method ${request["params"]?.jsonObject?.str("path")?.substringAfterLast('/')}" else null
        about?.let(::noteExtension)
        val answer = try { json.parseToJsonElement(platform.engine(request.toString())).jsonObject } catch (e: CancellationException) { throw e } catch (t: Throwable) { about?.let { noteExtension("$it failed: ${t.message ?: t::class.simpleName}") }; throw t }
        (answer["error"] as? JsonObject)?.let { about?.let { a -> noteExtension("$a failed: ${it.str("message")}") }; throw EngineError(it.str("message") ?: tr("The source failed")) }
        about?.let { noteExtension("$it: done") }
        answer["result"] as? JsonObject ?: JsonObject(emptyMap())
    }
    /** For the log (Settings → Advanced → Logs), where a crash then has the extension before it; not while a private space is open, whose extensions are its own. */
    private fun noteExtension(text: String) { if (space == null) platform.note(text) }

    /** The manga host's answer: as [call], for Tachiyomi (Mihon) extensions. */
    private suspend fun mangaOnce(method: String, params: JsonObjectBuilder.() -> Unit): JsonElement = withContext(Dispatchers.Default) {
        val request = buildJsonObject { put("method", method); put("params", buildJsonObject(params)) }
        val about = if (method == "load" || method == "unload") "manga $method ${request["params"]?.jsonObject?.str("path")?.substringAfterLast('/')}" else null
        about?.let(::noteExtension)
        val text = platform.manga(request.toString()) ?: throw EngineError(tr("Manga can't be read on this device"))
        val answer = json.parseToJsonElement(text).jsonObject
        about?.let { a -> noteExtension(answer.str("error")?.let { "$a failed: $it" } ?: "$a: done") }
        answer.str("error")?.let { e ->
            // A site's bot check the person is to pass (its button beside this): said in their language.
            val check = checkFor(platform.checks, null, platform.now())?.takeIf { "bot check" in e }
            throw EngineError(if (check != null) tr("{1} asks whether you are a person", check.site) else e)
        }
        answer["result"] ?: JsonNull
    }
    /** Run by the manga host: Mihon's manga extensions and Aniyomi's anime ones. */
    /** Run by the manga host: Mihon's manga, Aniyomi's anime and Tsundoku's novels. */
    private fun isManga(i: Installed) = i.info.tvTypes == listOf(MangaParts.KIND) || i.info.anime || i.info.hostNovel
    /** The languages manga is read in here: the app's and English. */
    private val reads get() = setOf(language.substringBefore('-').lowercase(), "en")

    /**
     * A CloudStream extension that won't load is fetched again from its address, once in a run, and tried again: its file
     * may be gone (another copy of the app on the same folder updated it and took the old file away, keeping its own list).
     */
    private val refetched = HashSet<String>()
    private suspend fun <T> orFetched(plugin: Installed, load: suspend () -> T): T = try { load() } catch (e: CancellationException) { throw e } catch (t: Throwable) {
        if (plugin.info.url.isBlank() || !refetched.add(plugin.path)) throw t
        // One that couldn't be fetched (the web slow, or busy with sync's installs) is fetched again at Try again.
        try { platform.download(plugin.info.url, plugin.path.substringAfterLast('/').substringAfterLast('\\')) } catch (e: CancellationException) { refetched.remove(plugin.path); throw e } catch (_: Throwable) { refetched.remove(plugin.path); throw t }
        load()
    }

    private val mends = HashMap<String, Deferred<Installed>>()
    private val mendLock = Mutex()
    /**
     * [i] with its file here. One whose file is gone (a private space's, from before it was sealed as it was installed, or one another
     * device installed there) is fetched again from its list, as its list has it now; where that can't be, [i] as it was, and what uses
     * it says so. CloudStream's have a way of their own ([orFetched]).
     */
    private suspend fun whole(i: Installed): Installed {
        if (platform.fileThere(i.path)) return i
        val repo = saved.repos.firstOrNull { it.url == i.repo } ?: return i
        if (cloudStream(repo)) return i
        return mendLock.withLock {
            mends.getOrPut(i.path) { scope.async {
                try {
                    val info = repo.plugins.firstOrNull { it.internalName == i.info.internalName && it.status != 0 } ?: i.info
                    val made = fetchPlugin(info, repo, i.key)
                    change { s -> s.copy(installed = s.installed.map { if (it.key == i.key && it.path == i.path) made.copy(prefs = it.prefs, off = it.off) else it }) }
                    saved.installed.firstOrNull { it.key == i.key && it.path == made.path }
                        // The space it was for was locked meanwhile.
                        ?: i.also { unload(made); if (!usedElsewhere(made.path)) platform.delete(made.path) }
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { i }
                finally { mendLock.withLock { mends.remove(i.path) } }
            } }
        }.await()
    }

    // One load per plugin at a time; a plugin that hangs while loading holds up only itself.
    private val loads = HashMap<String, Deferred<Unit>>()
    private suspend fun ensure(source: Source): String {
        if (source.sky || source.novel || source.myo || source.vega) return skyOf(source).path
        val plugin = whole(saved.installed.firstOrNull { it.key == source.plugin } ?: throw EngineError(tr("Its extension is not installed")))
        noteUsed(plugin.key)
        load(plugin)
        return plugin.path
    }

    /**
     * When a source of each CloudStream extension was last used on this device, for a device short of memory ([crowded]):
     * each extension's code takes the app's memory once it runs, and a TV box of 2 GB with 251 of them stood still and
     * restarted itself on Home. Kept on this device only (in "used-extensions.json"): how a device is used, not a choice.
     */
    private val used = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    /** Since when [used] is kept here; 0 until read. */
    var usedSince by mutableStateOf(0L); private set
    private val usedLock = Mutex()
    private var usedWritten = 0L
    suspend fun readUsed() = usedLock.withLock {
        if (usedSince != 0L) return@withLock
        val o = runCatching { platform.read("used-extensions.json")?.let { json.parseToJsonElement(it).jsonObject } }.getOrNull()
        o?.get("used")?.jsonObject?.forEach { (k, v) -> (v as? JsonPrimitive)?.longOrNull?.let { used[k] = it } }
        usedSince = o?.get("since")?.let { (it as? JsonPrimitive)?.longOrNull } ?: platform.now().also { usedSince = it; writeUsed() }
    }
    private suspend fun writeUsed() { usedWritten = platform.now(); runCatching { platform.write("used-extensions.json", buildJsonObject { put("since", usedSince); putJsonObject("used") { used.forEach { (k, v) -> put(k, v) } } }.toString()) } }
    private suspend fun noteUsed(key: String) {
        readUsed()
        val now = platform.now(); val was = used[key]; used[key] = now
        // Written at most hourly: the day it was used is what counts.
        if (was == null || now - usedWritten > 3_600_000) usedLock.withLock { writeUsed() }
    }
    /** CloudStream extensions installed (not manga, novels or the other kinds). */
    val cloudStreamCount get() = saved.installed.count { !isManga(it) && it.sources.none { s -> s.sky || s.novel || s.myo || s.vega } }
    /** More CloudStream extensions than this device holds well: one short of memory with over [CROWDED]. */
    val crowded get() = platform.lowMemory && cloudStreamCount > CROWDED
    /** The sources of what any profile here watched or saved (synced from the person's other devices too), read as the page asks ([readKeptSources]). */
    private var keptSources by mutableStateOf<Set<String>?>(null)
    suspend fun readKeptSources() {
        val others = profiles.filter { it.id != saved.profile }.map { p ->
            withContext(Dispatchers.Default) { platform.read(shelfFile(p.id))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Shelf>(it) }.getOrNull() } }
        }
        fun of(h: List<Progress>, l: List<Title>, c: List<OwnList>) = h.map { it.title.source } + l.map { it.source } + c.flatMap { it.items.map { t -> t.source } }
        keptSources = (of(saved.history, saved.library, saved.collections) + others.filterNotNull().flatMap { of(it.history, it.library, it.collections) }).toSet()
    }
    /**
     * Those nothing here comes from: no title any profile watched or saved, not a source Home shows, not used here in
     * [UNUSED_DAYS] days. A way out of every request (ByeDPI's) and those of a private space aren't among them. Null until read.
     */
    fun unusedHere(): List<Installed>? {
        val kept = keptSources ?: return null
        // The sources Home shows: each category's own, and those whose Home was arranged.
        val home = onHome()
        val since = platform.now() - UNUSED_DAYS * 86_400_000L
        return saved.installed.filter { i ->
            !isManga(i) && !i.network && !i.info.forAdults && i.sources.none { s -> s.sky || s.novel || s.myo || s.vega } &&
                i.sources.none { it.id in kept || it.id in home } && (used[i.key] ?: 0L) < since
        }
    }
    /** All of [these] taken out, as one change. */
    /**
     * All of [these] taken out, as one change: each let go and its file deleted, then the list saved and synced once. One at a
     * time, a TV box removing some 240 wrote and compared all its settings 240 times over and ran out of memory doing it.
     */
    fun forgetExtensions(these: List<Installed>) = scope.launch {
        for (i in these) { unload(i); anew(i) }
        val keys = these.map { it.key }.toSet()
        change { s -> s.copy(installed = s.installed.filter { it.key !in keys }) }
        withContext(Dispatchers.Default) { for (i in these) if (!usedElsewhere(i.path)) runCatching { platform.delete(i.path) } }
        showHome()
    }

    /**
     * Extensions load when a source of theirs is first used, but one that is the way out of every request (ByeDPI's local
     * proxy, against blocking) does nothing until it is loaded: those load as the app starts, as all do in CloudStream.
     */
    private suspend fun loadWaysOut() {
        for (i in saved.installed.filter { it.network && !it.off && !isManga(it) && it.sources.none { s -> s.sky || s.novel || s.myo || s.vega } }) runCatching { load(i) }
    }

    private suspend fun load(plugin: Installed) {
        val load = loadLock.withLock {
            if (plugin.path in loaded) return
            loads[plugin.path] ?: scope.async {
                try { withTimeout(LOAD_MS) {
                    if (isManga(plugin)) {
                        val o = mangaCall("load") { put("path", plugin.path) }.jsonObject; loaded.add(plugin.path)
                        val configurable = (o["sources"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("settings") as? JsonPrimitive)?.booleanOrNull == true }
                        if (configurable != plugin.hasSettings) change { s -> s.copy(installed = s.installed.map { if (it.key == plugin.key) it.copy(hasSettings = configurable) else it }) }
                        return@withTimeout
                    }
                    val o = orFetched(plugin) { call("loadPlugin") { put("path", plugin.path); put("url", plugin.info.url) } }; loaded.add(plugin.path)
                    takeSources(plugin, o)
                } } catch (e: TimeoutCancellationException) { throw EngineError(tr("{1} took too long to start. Try again", plugin.info.name)) }
                finally { loads.remove(plugin.path) }
            }.also { loads[plugin.path] = it }
        }
        load.await()
    }

    private fun title(o: JsonObject, source: Source): Title? {
        val url = o.str("url") ?: return null
        return Title(o.str("name") ?: return null, url, source.id, o.str("posterUrl"), o.map("posterHeaders"), o.str("type"), o.int("year"), o.num("score"), o.str("quality"), o.strings("dub").ifEmpty { null })
    }

    // Home: the last rows show at once from disk, fresh ones replace them section by section.
    /** [source] on Home: in a category it is in (one just installed from Discover may be in none of the one in use). */
    fun choose(source: Source) {
        if (source.id == skippedHome) skippedHome = null
        change { s ->
            val m = s.prefs.mediaFor(source); val turned = m != s.prefs.mediaNow
            val p = if (turned) s.prefs.copy(media = m).let { p -> m.exploring?.let { p.exploring(it) } ?: p } else s.prefs
            s.copy(currentSource = source.id, prefs = p.copy(mediaSource = p.mediaSource + (m.name to source.id)))
        }
        showHome()
    }

    /** Home, Explore and Search turn to [m]: its own source comes back, and Explore shows what it has of it. */
    fun useMedia(m: Media) {
        if (m == prefs.media) return
        change { s ->
            val p = s.prefs.copy(media = m).let { p -> m.exploring?.let { p.exploring(it) } ?: p }
            val l = p.sourcesIn(homeSources, m)
            val to = l.firstOrNull { it.id == p.mediaSource[m.name] } ?: l.firstOrNull()
            s.copy(prefs = p, currentSource = to?.id ?: s.currentSource)
        }
        if (m != Media.Music) showHome()
    }
    /** A source shown in a category or taken out of it, and put first in one. */
    fun showIn(source: Source, m: Media, on: Boolean) { val was = current?.id; setPrefs { it.showIn(source, m, on) }; if (current?.id != was) showHome() }
    fun toTop(source: Source, m: Media) = setPrefs { it.toTop(source, m) }
    fun offTop(source: Source, m: Media) = setPrefs { it.offTop(source, m) }
    /** The parts of the app in [off] off on this device, the others on ([Feature]); what this app doesn't know of stays as it is. */
    fun setFeatures(off: Set<Feature>) {
        val known = Feature.entries.mapTo(HashSet()) { it.name }
        change { s -> s.copy(featuresOff = s.featuresOff.filterTo(LinkedHashSet()) { it !in known } + off.map { it.name }) }
        if (Feature.Music in off && Feature.Audiobooks in off) music.player.stop()
        if (prefs.categories && prefs.mediaNow != prefs.media) useMedia(prefs.mediaNow)
        if (rowsOf != current?.id) showHome()
    }
    fun hideMedia(m: Media, hide: Boolean) { setPrefs { it.copy(hiddenMedia = if (hide) it.hiddenMedia + m else it.hiddenMedia - m, hiddenTabs = if (m == Media.Music && !hide) it.hiddenTabs - Tab.Music else it.hiddenTabs) }; if (hide && prefs.media == m) useMedia(prefs.mediaNow) }

    /** The source Home's rows are of. */
    var rowsOf by mutableStateOf<String?>(null); private set

    /**
     * Sites that ask whether one is a person, met by their extension (AnimePahe's, Discord #general), by its path: true while the
     * extension's own window for it waits out of sight, false once that has gone and the source must be asked again. Its own window,
     * as the pass is then kept where the extension looks for it: one passed in the app's browser isn't.
     */
    private val checksAsked = mutableStateMapOf<String, Boolean>()
    /** The extension whose window was shown last, for [doCheck] to know that one came. */
    private var windowOf: String? = null
    /** Whether [source]'s site asks for a person: true while its window waits, false where it is asked again for one, null for no check. */
    fun checkOf(source: Source?): Boolean? = if (checksAsked.isEmpty()) null else source?.let(::extensionOf)?.let { checksAsked[it.path] }
    internal fun tookCheck(o: JsonObject) {
        val path = o.str("plugin") ?: return
        when (o.str("event")) {
            "checkHeld" -> checksAsked[path] = true
            // Closed by its extension: the site let it through by itself.
            "checkGone" -> if (o.str("reason") == "closed") checksAsked.remove(path) else checksAsked[path] = false
            "popupDropped" -> if (o.str("reason") == "check") checksAsked[path] = false
            "uiOpened" -> windowOf = path
        }
    }
    /** Not now: nothing is said of [source]'s check until it is met again. */
    fun leaveCheck(source: Source) { val path = extensionOf(source)?.path ?: return; if (checksAsked.remove(path) == true) scope.launch { runCatching { call("leaveCheck") { put("path", path) } } } }
    /**
     * [source]'s check, to the person: its window where one waits; else the source is asked again, the person waiting, and shows it.
     * An extension that asks only so often (AnimePahe, once a minute) shows none: its settings then, where it can be passed too. [then]: once it has answered.
     */
    fun doCheck(source: Source, then: () -> Unit = {}) = scope.launch {
        val ext = extensionOf(source) ?: return@launch; val path = ext.path
        if (checksAsked[path] == true && runCatching { "session" in call("openCheck") { put("path", path) } }.getOrDefault(false)) return@launch
        windowOf = null
        if (current?.id == source.id) { showHome("person"); homeJob?.join() }
        else try {
            ensure(source)
            val got = call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); source.sections.firstOrNull()?.let { put("section", it) }; put("by", "person") }
            if (got.arr("sections").any { it.jsonObject.arr("items").isNotEmpty() }) checksAsked.remove(path)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
        if (checksAsked[path] == null) then() else if (windowOf != path && ext.hasSettings) openSettings(ext)
    }

    /** [by]: "person" where they pressed for a check, whose window then shows at once; else one is held for them ([checksAsked]). */
    fun showHome(by: String = "home") {
        homeJob?.cancel()
        // Home goes on to another source: what the last one's check held up goes on without it.
        val here = current?.let(::extensionOf)?.path
        for (p in checksAsked.filter { it.value && it.key != here }.keys) { checksAsked[p] = false; scope.launch { runCatching { call("leaveCheck") { put("path", p) } } } }
        val source = current ?: run { rows = emptyList(); rowsOf = null; return }
        rowsOf = source.id
        if (source.id == skippedHome) { rows = emptyList(); homeLoading = false; homeError = tr("Streamlah closed last time, so {1} wasn't opened. Open it, or choose another source.", source.name); return }
        homeJob = scope.launch {
            homeError = null; homeLoading = true
            // In a private space, its own file, sealed with it.
            val sp = space
            val file = homeFile(source.id, sp?.file?.id)
            rows = withContext(Dispatchers.Default) { platform.read(file)?.let { if (sp == null) it else unsealWith(sp.key, it) }?.let { runCatching { json.decodeFromString<List<Row>>(it).apart() }.getOrNull() }.orEmpty() }
            try {
                val (fresh, failed) = rowsFrom(source, home = this, by = by) { got -> if (rows.size <= got.size) publish(got) }
                if (fresh.isNotEmpty() && here != null) checksAsked.remove(here)
                if (fresh.isEmpty()) { checkClock(); if (rows.isEmpty()) homeError = failed ?: if (soraOf(source)) tr("{1} has no home page of its own. Search it to find its titles.", source.name) else tr("{1} has nothing to show right now.", source.name) }
                else { publish(fresh); withContext(Dispatchers.Default) { json.encodeToString<List<Row>>(fresh).let { platform.write(file, if (sp == null) it else sealWith(sp.key, it)) } } }
            } catch (e: CancellationException) { throw e } catch (t: Throwable) {
                checkClock(); if (rows.isEmpty()) homeError = t.message ?: tr("Could not load {1}", source.name)
            } finally { if (coroutineContext.isActive) homeLoading = false }
        }
    }

    /**
     * [source]'s home rows, asked of it afresh: each time more have come, [some] is told all so far; what a section failed with, said
     * where none had anything. [home]: Home's own scope, where its source's categories are asked for beside them.
     */
    private suspend fun rowsFrom(source: Source, home: CoroutineScope? = null, /** Who waits on it, for its site's check ([showHome]). */ by: String? = null, some: (List<Row>) -> Unit = {}): Pair<List<Row>, String?> = coroutineScope {
        val fresh = ArrayList<Row>()
        var failed: String? = null
        if (source.manga != null) {
            ensure(source)
            home?.launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
            for (section in source.sections) {
                val page = try { mangaPage(source, section, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (section == MangaParts.POPULAR) throw t else continue }
                if (page.items.isNotEmpty()) { fresh += Row(if (section == MangaParts.LATEST) tr("Latest") else tr("Popular"), page.items, section, page.more); some(fresh) }
            }
        } else if (source.myo && source.yorin != null && (MangayomiParts.run { source.played } || aidokuOf(source))) {
            // A Yorin media source's home, or an Aidoku source's: its own rows, each paged by its name for it where it has one.
            if (aidokuOf(source)) home?.launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
            for (r in (myoCall(source, "home", emptyList(), 45_000) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
                val page = MangayomiParts.page(r, source)
                if (page.items.isNotEmpty()) fresh += Row(r.str("name") ?: "", page.items, r.str("section")?.let { YORIN_ROW + it }, page.more)
            }
            some(fresh)
        } else if (source.myo) {
            // A Yorin one's filters: its Filters page.
            if (source.yorin != null) home?.launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
            for (section in source.sections) {
                val page = try { myoPage(source, section, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (section == MangayomiParts.POPULAR) throw t else continue }
                if (page.items.isNotEmpty()) { fresh += Row(if (section == MangayomiParts.LATEST) tr("Latest") else tr("Popular"), page.items, section, page.more); some(fresh) }
            }
        } else if (source.novel) {
            for (section in source.sections) {
                val page = try { novelPage(source, section, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (section == NovelParts.POPULAR) throw t else continue }
                if (page.items.isNotEmpty()) { fresh += Row(if (section == NovelParts.LATEST) tr("Latest") else tr("Popular"), page.items, section, page.more); some(fresh) }
            }
        } else if (source.vega) {
            // Its catalog's rows, asked a few at a time and shown in its order as they come.
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            val asked = VegaParts.catalog(vegaCatalog(source), "catalog").map { (filter, name) -> Triple(filter, name, async { gate.withPermit { try { vegaPage(source, filter, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { failed = failed ?: t.message; null } } }) }
            for ((filter, name, got) in asked) {
                val page = got.await() ?: continue
                if (page.items.isNotEmpty() && fresh.none { it.name == name }) { fresh += Row(name, page.items, filter, page.more); some(fresh) }
            }
        } else if (source.sky) {
            fresh += SkyParts.rows(sky.call(skyOf(source), "getHome", emptyList(), 45_000), source)
            some(fresh)
        } else if (source.server != null) {
            home?.launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
            // As they come (a website's, a page each), in its order.
            fresh += library.shelf(source).rows { got -> some(got) }
            some(fresh)
        } else if (source.addon != null) {
            // Asked a few at a time, as a group's can be many; shown in their order as they come.
            val gate = kotlinx.coroutines.sync.Semaphore(6)
            val asked = shelves(source.addon).map { sh -> sh to async { gate.withPermit { try { addonPage(addonSource(sh.addon), sh.catalog, 1) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } }
            val many = source.addon.startsWith(ADDON_GROUP)
            // The same name twice: which add-on's, or of what kind; every row shows (rowName).
            val shown = ArrayList<Pair<AddonRow, String>>()
            for ((sh, got) in asked) {
                val page = got.await() ?: continue
                if (page.items.isEmpty()) continue
                val label = rowName(sh, shown, many); shown += sh to label
                fresh += Row(label, page.items, sh.key, page.more); some(fresh)
            }
        } else {
        val path = ensure(source)
        home?.launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
        val sections: List<String?> = source.sections.distinct().ifEmpty { listOf(null) }
        // A few at a time, as CloudStream asks them (one that wants them one by one gets them so: the engine's mainPage),
        // shown in its order as they come. One by one on a device with little memory.
        val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 1 else 4)
        val asked = sections.map { section -> section to async(Dispatchers.Default) { gate.withPermit {
            try { Result.success(call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); section?.let { put("section", it) }; by?.let { put("by", it) } }
                .arr("sections").map { e ->
                    val o = e.jsonObject
                    val items = o.arr("items").mapNotNull { title(it.jsonObject, source) }.distinctBy { it.url }
                    o.str("error") to if (items.isEmpty()) null else Row(o.str("name") ?: "", items, section, o.flag("hasNext"))
                }) } catch (e: CancellationException) { throw e } catch (t: Throwable) { Result.failure(t) }
        } } }
        for ((_, coming) in asked) {
            for ((error, r) in coming.await().getOrThrow()) {
                failed = failed ?: error
                if (r != null && fresh.none { it.name == r.name }) fresh += r
            }
            // While cached rows show, they are replaced in one go at the end.
            some(fresh)
        }
        }
        fresh to failed
    }
    /** Rows of [source] for Swipe (Shorts): those kept from its last showing on Home, else Home's, else asked of it. */
    suspend fun rowsFor(source: Source): List<Row> {
        val sp = space
        val file = homeFile(source.id, sp?.file?.id)
        withContext(Dispatchers.Default) { platform.read(file)?.let { if (sp == null) it else unsealWith(sp.key, it) }?.let { runCatching { json.decodeFromString<List<Row>>(it).apart() }.getOrNull() } }?.takeIf { it.isNotEmpty() }?.let { return it }
        if (rowsOf == source.id && !homeLoading && rows.isNotEmpty()) return rows
        return rowsFrom(source).first.apart()
    }
    /** A home row's pages; a refreshed row starts over. */
    private val rowPages = HashMap<String, Pair<Row, Pager>>()
    /** [of]: another source's (Swipe's); [kept] false: a pager of its own, not the one Home's row and its page share. */
    fun pages(row: Row, of: Source? = null, kept: Boolean = true): Pager? {
        val source = of ?: current ?: return null
        val key = source.id + "|" + row.name
        // The same row again (Home's kept copy, then the source's fresh one): its pager, as a row's page may be using it.
        // A row that changed gets a pager of its own; the old one isn't stopped, as only its page asks it for more.
        if (kept) rowPages[key]?.let { (of, pager) -> if (of === row || (of.section == row.section && of.items.map { it.url } == row.items.map { it.url })) return pager }
        val pager = Pager(scope, Page(row.items, row.more)) { page ->
            if (source.manga != null) return@Pager mangaPage(source, row.section ?: MangaParts.POPULAR, page)
            if (source.novel) return@Pager novelPage(source, row.section ?: NovelParts.POPULAR, page)
            if (source.myo) return@Pager myoPage(source, row.section ?: MangayomiParts.POPULAR, page)
            if (source.sky) return@Pager Page(emptyList(), false)
            if (source.vega) return@Pager row.section?.let { vegaPage(source, it, page) } ?: Page(emptyList(), false)
            if (source.server != null) return@Pager library.shelf(source).page(row.section ?: "", page)
            if (source.addon != null) {
                val sh = shelves(source.addon, true).firstOrNull { it.key == row.section } ?: return@Pager Page(emptyList(), false)
                return@Pager addonPage(addonSource(sh.addon), sh.catalog, page)
            }
            val path = ensure(source)
            withContext(Dispatchers.Default) {
                val lists = call("mainPage") { put("provider", source.name); put("plugin", path); put("page", page); row.section?.let { put("section", it) } }.arr("sections").map { it.jsonObject }
                // A section can answer with several lists; a page may also name its list anew when there is one.
                val o = lists.firstOrNull { it.str("name") == row.name } ?: lists.singleOrNull()
                o?.str("error")?.let { throw EngineError(it) }
                Page(o?.arr("items").orEmpty().mapNotNull { title(it.jsonObject, source) }, o?.flag("hasNext") == true)
            }
        }
        if (kept) rowPages[key] = row to pager
        return pager
    }

    /** What goes on now that may fill the memory, for StreamLah Test's report (AndroidCrashes' beats): not shown in the app. */
    fun busyNow(): String = buildList {
        if (live.loading) add("live TV loading")
        if (live.channels.isNotEmpty()) add("${live.channels.size} channels")
        if (saved.playlists.isNotEmpty()) add("${saved.playlists.size} playlists")
        if (sync.busy) add("syncing")
        if (kitTaking) add("taking extensions")
        updating?.let { (a, b) -> add("library update $a/$b") }
    }.joinToString(", ")
    /** The sources Home shows now: the one chosen, each category's and those mixed in. */
    private fun onHome(): Set<String> = listOfNotNull(saved.currentSource, current?.id).toSet() + prefs.mediaSource.values + prefs.homeMix.keys
    /** Sources with live channels: Live TV's, besides the playlists. */
    val liveSources get() = (homeSources.filter { it.addon?.startsWith(ADDON_GROUP) != true } + addonSources().filter { it.hasMainPage && it.addon in grouped })
        .filter { "Live" in it.types && it.manga == null && it.server == null }
    /** A source's live channels, each with the row it was in, from the first page of its home: a source of only live channels gives all of it. */
    suspend fun liveChannels(source: Source): List<Pair<String, Title>> {
        val only = source.types.all { it == "Live" }
        fun mine(t: Title) = only || t.type == "Live"
        val got: List<Pair<String, Title>> = if (source.addon != null) addonOf(source).catalogs.filter { !it.needs && (it.type == "tv" || it.type == "channel") }
            .flatMap { c -> runCatching { addonPage(source, c, 1).items }.getOrDefault(emptyList()).map { c.name to it.copy(type = "Live") } }
        else if (source.sky) SkyParts.rows(sky.call(skyOf(source), "getHome", emptyList(), 45_000), source).flatMap { r -> r.items.filter(::mine).map { r.name to it.copy(type = "Live") } }
        // One run by a script (Sora's USA TV): its home's rows. The CloudStream engine can't open it, and Live TV said nothing of why it had none.
        else if (source.myo || source.vega) rowsFrom(source).first.flatMap { r -> r.items.filter(::mine).map { r.name to it.copy(type = "Live") } }
        else {
            val was = saved.installed.firstOrNull { it.key == source.plugin }?.path in loaded
            val path = ensure(source)
            withContext(Dispatchers.Default) {
                source.sections.distinct().ifEmpty { listOf(null) }.flatMap { section ->
                    runCatching { call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); section?.let { put("section", it) } } }.getOrNull()
                        ?.arr("sections").orEmpty().flatMap { e -> val o = e.jsonObject; o.arr("items").mapNotNull { title(it.jsonObject, source) }.filter(::mine).map { (o.str("name") ?: "") to it.copy(type = "Live") } }
                }
            }.also {
                // A crowded device lets go again of an extension loaded only to list its channels: Live TV asks each of them.
                // Not one Home shows, which would load it again at once.
                if (crowded && !was && source.id !in onHome() && loaded.remove(path)) runCatching { unload(path) }
            }
        }
        return got.distinctBy { it.second.url }
    }
    val live = LiveTv(this)
    /** Music: its sources, the queue and what plays. */
    val music = MusicStore(this)
    /** The sounds behind a novel as it is read. */
    val ambience by lazy {
        val f = platform.soundFiles
        AmbiencePlayer(scope, f?.let { SoundsToGet({ s -> it.here(s.key) }, { s -> it.get(s.key) }) { notice = tr("A sound didn't download. It plays once there is a connection") } }) { s ->
            platform.loop(s.key, f?.bytes(s.key) ?: com.streamlah.res.Res.readBytes("files/ambience/${s.key}.m4a"))
        }
    }
    /** Audiobooks heard in Music's player. */
    val books = BookPlayer(this)
    /** Some source is in Audiobooks: the category is offered. */
    val booksHere: Boolean get() = kept({ booksKept }, { booksKept = it }) { sources.any { Media.Audiobooks in prefs.mediaOf(it) } }
    @kotlin.concurrent.Volatile private var booksKept: Kept<Boolean>? = null
    /** Every extension there is to install, from the directory's lists. */
    val discovery = Discovery(this)
    fun setPlaylists(block: (List<Playlist>) -> List<Playlist>) = change { it.copy(playlists = block(it.playlists)) }
    /** Tests: what is saved, set as a test needs it. */
    internal fun changeForTests(block: (Saved) -> Saved) = change(quiet = true, block)

    /** The current source's own categories, by source id. */
    val categories = mutableStateMapOf<String, List<Category>>()
    /** Sources that didn't tell theirs. */
    val silent = mutableStateMapOf<String, Boolean>()

    /** A manga source's own settings, as its screen has them. */
    suspend fun mangaSettings(source: Source): List<MangaSetting> {
        if (source.myo) return MangayomiParts.settings(myoCall(source, "settings", emptyList(), 30_000))
        if (source.vega) return VegaParts.settings(vega.call(skyOf(source), "settings", JsonArray(emptyList()), 30_000))
        ensure(source)
        return ownWords(source, MangaSetting.of(mangaCall("settings") { put("source", source.manga) } as? JsonArray ?: JsonArray(emptyList())))
    }
    /** A Kotatsu source's settings are named in the app's own words ([KotatsuParts.words]), said in the language in use. */
    private fun ownWords(source: Source, list: List<MangaSetting>): List<MangaSetting> =
        if (saved.installed.firstOrNull { it.key == source.plugin }?.info?.kotatsu != true) list
        else list.map { it.copy(title = it.title?.let { t -> KotatsuParts.said(t, true) }, items = ownWords(source, it.items)) }
    /** Set as the source's own screen sets it, which may say no; its settings as they are after. */
    suspend fun setMangaSetting(source: Source, key: String, value: JsonElement): List<MangaSetting> {
        // Kept with the extension (its prefs), which sync and backups carry as a SkyStream plugin's.
        if (source.myo) return MangayomiParts.settings(myoCall(source, "setting", listOf(JsonPrimitive(key), value), 30_000))
        if (source.vega) return VegaParts.settings(vega.call(skyOf(source), "setting", JsonArray(listOf(JsonPrimitive(key), value)), 30_000))
        ensure(source)
        val now = ownWords(source, MangaSetting.of(mangaCall("setting") { put("source", source.manga); put("key", key); put("value", value) } as? JsonArray ?: JsonArray(emptyList())))
        // In a private space, kept in it (sealed, synced with it), never as the profile's.
        source.manga?.let { m -> if (space != null) { spaceManga[m] = spaceManga[m].orEmpty() + (key to value); keepSpace() } else sync.settings(mapOf(settingKey("m", m, key) to settingEntry(source.plugin, m, key, value))) }
        return now
    }
    /** Its settings closed: the extension starts anew so that they apply, as CloudStream's do. */
    fun mangaSettingsClosed(i: Installed) = scope.launch {
        // A Mangayomi extension starts anew at every call: its home is asked again, as it now is.
        if (i.sources.any { it.myo || it.vega }) { categories.keys.removeAll { k -> i.sources.any { it.id == k } }; if (i.sources.any { it.id == current?.id }) showHome(); return@launch }
        if (loaded.remove(i.path)) runCatching { mangaCall("load") { put("path", i.path) }; loaded.add(i.path) }
        anew(i)
        categories.keys.removeAll { k -> i.sources.any { it.id == k } }
        if (i.sources.any { it.id == current?.id }) showHome()
    }

    /** A chapter's pages: [Episode.data] is the chapter as its source gave it. */
    suspend fun mangaPages(t: Title, e: Episode, online: Boolean = false): List<MangaPage> {
        // Downloaded: read from this device, no source needed.
        if (!online) downloads.pagesOf(t, e.data)?.let { got -> return got.mapIndexed { i, f -> MangaPage(i, "local:$f", null) } }
        source(t.source)?.takeIf { it.myo }?.let { s -> return MangayomiParts.pages(myoCall(s, "pages", listOf(JsonPrimitive(e.data)), 60_000)) }
        // A website's of comics: its chapter's page read for its pictures.
        source(t.source)?.takeIf { it.server != null }?.let { s -> return library.shelf(s).chapterPages(e.data) }
        val source = source(t.source)?.takeIf { it.manga != null } ?: throw EngineError(tr("Its source is not installed"))
        ensure(source)
        val chapter = json.parseToJsonElement(e.data)
        return (mangaCall("pages") { put("source", source.manga); put("chapter", chapter) } as? JsonArray).orEmpty().mapNotNull { x ->
            val o = x as? JsonObject ?: return@mapNotNull null
            MangaPage(o.int("index") ?: return@mapNotNull null, o.str("url").orEmpty(), o.str("image")?.ifEmpty { null })
        }
    }
    /**
     * The source's own page for a manga's chapter, or (with no [e]) for the title, where its comments are: as its
     * extension makes it. Null where it has none, or the source isn't here.
     */
    suspend fun mangaWeb(t: Title, e: Episode?): String? {
        // A website's: its chapter's page, the title's.
        if (source(t.source)?.server != null) return (e?.data ?: t.url).takeIf { it.startsWith("http") }
        if (e == null) return (known(t) ?: runCatching { details(t) }.getOrNull())?.ids?.get("web")?.takeIf { it.startsWith("http") }
        source(t.source)?.takeIf { it.myo }?.let { s ->
            // A Yorin chapter's link is its site's path: on its site.
            if (e.data.startsWith("http") || s.yorin == null) return e.data.takeIf { it.startsWith("http") }
            return siteOf(s)?.let { it.trimEnd('/') + "/" + e.data.trimStart('/') }
        }
        val source = source(t.source)?.takeIf { it.manga != null } ?: return null
        return runCatching { ensure(source); (mangaCall("web") { put("source", source.manga); put("chapter", json.parseToJsonElement(e.data)) } as? JsonPrimitive)?.contentOrNull }
            .getOrNull()?.takeIf { it.startsWith("http") }
    }
    /**
     * A manga or anime source that asks to be opened in a web view first (Mihon's way: "Open in WebView…", a check of
     * the site's own, as BatCave's): [t]'s page on its site (the site's, with none) shown to the person, loaded as its
     * extension loads it, and what it left given to the extension's requests. True once they have been there.
     */
    suspend fun openSite(source: Source, t: Title?): Boolean {
        if (source.manga == null) return false
        val url = runCatching { ensure(source); (mangaCall("site") { put("source", source.manga); put("url", t?.url.orEmpty()); (t?.memo ?: t?.let(::known)?.title?.memo)?.let { put("memo", it) } } as? JsonPrimitive)?.contentOrNull }
            .getOrNull()?.takeIf { it.startsWith("http") } ?: return false
        return visitFor(source, url)
    }
    /** Where [source]'s own site is known, to be visited ([visitSource]): a Mihon source's by its extension, a CloudStream one's (its mainUrl), a Mangayomi one's and an LNReader plugin's by their list. */
    fun hasSite(source: Source): Boolean = platform.visits && (source.manga != null || source.site != null || ((source.myo || source.novel) && runCatching { siteOf(source) }.getOrNull() != null))
    /**
     * [source]'s own site in the app's own browser, from its menu on Sources or where its Home didn't load (issue 34: a
     * site behind Cloudflare's check): what the check gave the person then goes with the source's requests. True once they have been there.
     */
    suspend fun visitSource(source: Source): Boolean {
        if (source.manga != null) return openSite(source, null)
        val url = source.site ?: (if (source.myo || source.novel) runCatching { siteOf(source) }.getOrNull() else null) ?: return false
        return visitFor(source, url)
    }
    /** [url] in the app's own browser as [source]'s extension would load it, until the person closes it; what it left then goes with the source's requests. */
    private suspend fun visitFor(source: Source, url: String): Boolean {
        val agent = source.headers?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val cookies = visitPage(url, agent) ?: return false
        // Where the browser's cookies aren't the extensions' own (a computer's, an iPhone's engine).
        if (source.manga != null && platform.readsJars && cookies.isNotEmpty()) runCatching { mangaCall("cookies") { put("url", url); putJsonObject("cookies") { cookies.forEach { (k, v) -> put(k, v) } } } }
        return true
    }
    /**
     * [url] shown to the person for a source, asked for as [agent] (its extension's), until they close it: its cookies then, null where
     * nothing could show it. In the Browser's own page (Lims, Discord: its bar, Back through the site's pages before it closes, ⋮'s
     * Reload, Open in your browser and Clear cookies), where this device has one; else the platform's plain page ([Platform.visit]).
     */
    suspend fun visitPage(url: String, agent: String?): Map<String, String>? {
        val nav = keptNav?.second
        if (nav != null) {
            val visit = SiteVisit(agent); val s = Screen.Site(url, visit = visit)
            nav.sheet = null; nav.visiting = s
            // Taken away without its page having been drawn to close (the profile changed): been there all the same.
            while (!visit.done.isCompleted) { if (nav.visiting !== s) { kotlinx.coroutines.delay(1500); visit.done.complete(emptyMap()) }; kotlinx.coroutines.delay(300) }
            visit.done.await()?.let { return it }
        }
        return platform.visit(url, agent)
    }
    /** The cookies of [url]'s site gone from the browser, and what the sources held of its check (⋮ › Clear cookies). */
    suspend fun forgetCookies(url: String) { runCatching { platform.forgetSite(url) }; platform.passed(url, emptyMap(), null) }
    /**
     * A chapter's own page on its source's site (the title's where the extension gives none) in the app's own browser, from
     * the reader (Mihon's Open in WebView, Lims on Discord): for a check met mid-chapter, or pages that wouldn't load. True
     * once the person has been there, false where it couldn't be shown, null where the source gives no address.
     */
    suspend fun visitChapter(t: Title, e: Episode): Boolean? {
        val source = source(t.source) ?: return null
        val url = mangaWeb(t, e) ?: mangaWeb(t, null) ?: return null
        return visitFor(source, url)
    }
    /** A page's picture, kept on this device for a while: its file. */
    suspend fun mangaImage(t: Title, p: MangaPage, dir: String? = null, /** Which of the chapter's it is, from 0: a download's is named by it, so its folder alone says their order. */ nth: Int? = null): String {
        if (p.url.startsWith("local:")) return p.url.removePrefix("local:")
        source(t.source)?.takeIf { it.myo || it.server != null }?.let { s -> return myoImage(s, p, dir) }
        val source = source(t.source)?.takeIf { it.manga != null } ?: throw EngineError(tr("Its source is not installed"))
        ensure(source)
        return (mangaCall("image") { put("source", source.manga); put("index", p.index); put("url", p.url); p.image?.let { put("image", it) }; dir?.let { put("dir", it) }; nth?.let { put("name", (it + 1).toString().padStart(4, '0')) } } as JsonPrimitive).content
    }

    /**
     * A Mangayomi chapter's picture, or a website's of comics: asked for with its source's headers and its own
     * ([MangaPage.image]: a website's, its chapter's page), the site's address as where it was seen where neither says; kept
     * in [dir] (a download) or with the app's passing files.
     */
    private suspend fun myoImage(source: Source, p: MangaPage, dir: String?): String {
        val end = p.url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "avif") } ?: "jpg"
        val path = if (dir != null) "$dir/" + (p.index + 1).toString().padStart(4, '0') + "." + end
            else platform.pagePath(md5(source.id + "|" + p.url) + "." + end) ?: throw EngineError(tr("This device can't keep pictures"))
        // Written whole or not at all: one a download has from before it was stopped is not asked for again.
        if (platform.fileThere(path)) return path
        val own = p.image?.let { runCatching { json.parseToJsonElement(it).jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content } }.getOrNull() }.orEmpty()
        val headers = LinkedHashMap(source.headers.orEmpty()).apply { putAll(own) }
        if (headers.keys.none { it.equals("Referer", true) }) (if (source.myo) siteOf(source) else null)?.let { headers["Referer"] = it }
        // Where its extension names none: the app's own name ([PICTURE_AGENT]), as covers are asked for.
        if (headers.keys.none { it.equals("User-Agent", true) }) headers["User-Agent"] = PICTURE_AGENT
        val got = platform.send(p.url, headers, null)
        if (!got.ok || got.bytes.isEmpty()) throw EngineError(tr("The page's picture couldn't be had"))
        val page = p.tiles?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        if (page == null) { platform.writeBytes(path, got.bytes); return path }
        // Scrambled: kept as it came a moment, its size read, its extension asked where each tile goes, then kept put back together.
        val came = "$path.came"
        platform.writeBytes(came, got.bytes)
        try {
            val (w, h) = pageDims(came) ?: throw EngineError(tr("The page's picture couldn't be had"))
            val u = untangleOf(myoCall(source, "transform", listOf(page, JsonPrimitive(w), JsonPrimitive(h)), 30_000))
            platform.writeBytes(path, if (u == null) got.bytes else untangle(came, u) ?: throw EngineError(tr("The page's picture couldn't be had")))
        } finally { platform.delete(came) }
        return path
    }
    /** A Mangayomi source's site, as its list says. */
    private fun siteOf(source: Source) = saved.installed.firstOrNull { it.key == source.plugin }?.info?.let { i ->
        // An LNReader plugin's is its description too: all there is of one installed before its sites were kept.
        i.sites.firstOrNull() ?: i.description?.takeIf { source.novel && it.startsWith("http") }
    }?.trimEnd('/')?.plus("/")

    private suspend fun mangaPage(source: Source, section: String, page: Int): Page {
        ensure(source)
        val o = mangaCall(if (section == MangaParts.LATEST) "latest" else "popular") { put("source", source.manga); put("page", page) }
        return MangaParts.page(o.jsonObject, source)
    }

    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
    private var skipOf = HashMap<String, Int>()
    private suspend fun addonPage(source: Source, c: AddonCatalog, page: Int, /** One of its genres alone, by its own word. */ genre: String? = null): Page = withContext(Dispatchers.Default) {
        val key = source.addon + c.type + c.id + (genre?.let { "|$it" } ?: "")
        if (page == 1) skipOf[key] = 0
        val skip = if (page == 1) 0 else skipOf[key] ?: 0
        val got = parseMetas(platform.fetch("${c.at ?: source.addon}/catalog/${enc(c.type)}/${enc(c.id)}" + listOfNotNull(genre?.let { "genre=" + enc(it) }, if (skip > 0) "skip=$skip" else null).joinToString("&").let { if (it.isEmpty()) "" else "/$it" } + ".json"), source.id)
        skipOf[key] = skip + got.size
        Page(got, c.skip && got.isNotEmpty())
    }
    private suspend fun addonSearch(source: Source, query: String): Page = coroutineScope {
        // A group's: each of its add-ons', each title of its own add-on.
        val from = source.addon.orEmpty().let { k -> if (k.startsWith(ADDON_GROUP)) prefs.addonGroups.firstOrNull { it.id == k.removePrefix(ADDON_GROUP) }?.addons.orEmpty().mapNotNull { b -> addonsOn.firstOrNull { it.base == b } } else listOf(addonOf(source)) }
        Page(from.flatMap { a -> rowsOf(a).filter { it.search }.map { a to it } }.map { (a, c) -> async(Dispatchers.Default) { runCatching { parseMetas(platform.fetch("${c.at ?: a.base}/catalog/${enc(c.type)}/${enc(c.id)}/search=${enc(query)}.json"), addonSource(a).id) }.getOrDefault(emptyList()) } }.awaitAll().let { lists -> (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } } }.distinctBy { it.url }.sortedByDescending { it.name.equals(query.trim(), true) }, false)
    }
    private suspend fun addonDetails(t: Title): Details = withContext(Dispatchers.Default) {
        val type = t.url.substringBefore('|'); val id = t.url.substringAfter('|')
        // The add-on that listed it first; another may know the title better than one that only lists.
        val own = saved.addons.filter { a -> source(t.source)?.addon == a.base }
        val from = (own + addonsOn).distinct().filter { it.gives("meta", type, id) }
        for (a in from) runCatching { parseMeta(platform.fetch("${a.base}/meta/${enc(type)}/${enc(id)}.json"), t) }.getOrNull()?.let { return@withContext it }
        // An add-on with streams alone knows nothing of the title: Cinemeta does, by its IMDb id.
        if (id.startsWith("tt") && from.none { "cinemeta" in it.base }) runCatching { parseMeta(platform.fetch("$CINEMETA/meta/${enc(type)}/${enc(id)}.json"), t) }.getOrNull()?.let { return@withContext it }
        // An anime by its Kitsu id: Anime Kitsu does, with its episodes as the add-ons know them ("kitsu:12:1").
        if (id.startsWith("kitsu:") && from.none { "anime-kitsu" in it.base }) runCatching { parseMeta(platform.fetch("https://anime-kitsu.strem.fun/meta/${enc(type)}/${enc(id)}.json"), t) }.getOrNull()?.let { return@withContext it }
        Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList(), ids = Regex("^tt\\d+").find(id)?.let { mapOf("imdb" to it.value) }.orEmpty())
    }
    /** An add-on's answer: its streams, or a subtitle add-on's subtitles; [refused] where it would not answer (401, 403). */
    private class AddonAnswer(val name: String, val got: AddonStreams?, val subtitles: List<Subtitle>, /** Why it gave nothing, where asking it failed. */ val failed: Throwable? = null, val scraper: Boolean = false, /** Which source answered ([FirstSource.id]). */ val by: String? = null, /** When, where it was asked ahead. */ val at: Long = 0)

    private val AddonAnswer.refused get() = failed?.message?.let { Regex("HTTP 40[13]").containsMatchIn(it) } == true
    /**
     * Why an add-on gave nothing to play for a title: [why], as its line in the player's Sources and Which stream? says it;
     * [torrents] it gave that can't play here; [broke]: it failed, rather than having none.
     */
    data class AddonSaid(val name: String, val why: String, val torrents: Int = 0, val broke: Boolean = false)
    /** What the add-ons that gave nothing said, by what they were asked for: one that failed beside Nuvio's streams was never told of (Cookie.Dept, Discord: AIOStreams "doesn't show up at all"). */
    val addonsSaid = mutableStateMapOf<String, List<AddonSaid>>()
    private fun gaveNothing(data: String, a: AddonAnswer) {
        val g = a.got ?: return
        if (a.scraper || g.links.isNotEmpty() || g.tubes.isNotEmpty() || torrents.can && g.torrents.isNotEmpty()) return
        val code = a.failed?.message?.let { Regex("HTTP (\\d{3})").find(it)?.groupValues?.get(1) }
        val why = when {
            g.errors.isNotEmpty() -> g.errors.joinToString("\n")
            g.torrents.isNotEmpty() -> tr("Only gave torrents ({1})", g.torrents.size)
            a.refused -> tr("Refused to answer. Set it up again on its own page")
            code != null -> tr("The server answered {1}", code)
            a.failed is TimeoutCancellationException -> tr("It took too long to answer")
            a.failed != null -> tr("It didn't answer")
            else -> tr("Has no streams for this title")
        }
        if (addonsSaid.size > 40 && data !in addonsSaid) addonsSaid.clear()
        val said = AddonSaid(a.name, why, g.torrents.size, g.errors.isNotEmpty() || a.failed != null)
        addonsSaid[data].orEmpty().let { if (said !in it) addonsSaid[data] = it + said }
    }
    /** How many of [data]'s torrents that can't play here came from others than the add-ons whose own lines say so ([addonsSaid]). */
    fun leftOutBeside(data: String) = (leftOutOf(data) - addonsSaid[data].orEmpty().sumOf { it.torrents }).coerceAtLeast(0)
    /** Nuvio's titles opened by its own card of Watch on ([choseCard]), until the app closes: its streams are then the ones meant. */
    private val choseNuvio = HashSet<String>()
    /** [t] was opened by pressing its source's card in Watch on. */
    fun choseCard(t: Title) { if (source(t.source)?.addon == NUVIO_STREAMS) choseNuvio += t.key }
    /**
     * Which of the two the person chose for [t]: true Nuvio's scrapers, false the add-ons, null neither. Watch on's Stremio is always
     * chosen (Nuvio goes before it by itself); Nuvio only where its card was pressed; an add-on opened on Home that has streams and no rows of its own ([Addon.browses]),
     * unless the person put the two in an order of their own. It was Nuvio's that played whichever was chosen (Cookie.Dept, Discord).
     */
    private fun chosenSide(source: Source, t: Title, data: String): Boolean? = when (source.addon) {
        ADDON_STREAMS -> false
        NUVIO_STREAMS -> if (t.key in choseNuvio) true else null
        else -> if (NUVIO_ID !in prefs.watchOrder && STREMIO_ID !in prefs.watchOrder && addonsOn.any { it.base == source.addon && it.browses && it.gives("stream", data.substringBefore('|'), data.substringAfter('|')) }) false else null
    }

    private suspend fun askStreams(a: Addon, type: String, id: String) = runCatching { withTimeout(ADDON_MS) { parseStreams(withContext(Patience(ADDON_MS + 5000)) { platform.fetch("${a.base}/stream/${enc(type)}/${enc(id)}.json") }, a.name).by(addonKey(a)) } }
    private suspend fun askSubtitles(a: Addon, type: String, id: String) = runCatching { withTimeout(9000) { parseAddonSubtitles(platform.fetch("${a.base}/subtitles/${enc(type)}/${enc(id)}.json")) } }
    /**
     * The add-ons asked before Play is pressed ([prepare]), each by itself: Play takes those that have answered and waits for the rest
     * no longer than it would have. Asked as one, Play waited for the slowest of them, up to 25 s, and with a Nuvio scraper on none
     * was asked at all (Discord: Stremio loads slowly). [data]: "type|id". Main thread.
     */
    private class AddonsAhead(val data: String, val at: Long, val streams: Map<String, Deferred<Pair<Result<AddonStreams>, Long>>>, val subtitles: Map<String, Deferred<Pair<Result<List<Subtitle>>, Long>>>) {
        fun cancel() { streams.values.forEach { it.cancel() }; subtitles.values.forEach { it.cancel() } }
    }
    private var addonsAhead: AddonsAhead? = null
    private fun aheadFor(data: String) = addonsAhead?.takeIf { it.data == data && platform.now() - it.at < 180_000 }
    private fun askAhead(data: String) {
        if (aheadFor(data)?.let { platform.now() - it.at < 150_000 } == true) return
        addonsAhead?.cancel()
        val type = data.substringBefore('|'); val id = data.substringAfter('|')
        addonsAhead = AddonsAhead(data, platform.now(),
            addonsOn.filter { it.gives("stream", type, id) }.associate { a -> a.base to scope.async(Dispatchers.Default) { askStreams(a, type, id) to platform.now() } },
            addonsOn.filter { it.gives("subtitles", type, id) }.associate { a -> a.base to scope.async(Dispatchers.Default) { askSubtitles(a, type, id) to platform.now() } })
    }
    /** What was asked ahead, once it answers; null where it failed or was let go, to be asked anew. */
    private suspend fun <T> Deferred<Pair<Result<T>, Long>>.came(): Pair<Result<T>, Long>? = try { await().takeIf { it.first.isSuccess } } catch (_: CancellationException) { currentCoroutineContext().ensureActive(); null }

    /**
     * The add-ons are asked together, each answer taken as it comes, as Stremio shows them; the Nuvio scrapers that are on
     * beside them, as Nuvio shows its own ([addons], [scraped]: which of the two are asked). To play ([quick]), the one first
     * in Watch on's order (Nuvio, unless the person put Stremio first) goes first; where the person put them in that order themselves,
     * it is given [FIRST_GRACE] ms to have a stream that plays at once. Once either has one, the others are given [STREAM_GRACE] ms more, and what the other found, and those still asking, come
     * as [lateScrapers]: the slowest is no longer waited for. The one the person chose ([side], [chosenSide]) goes first whatever the
     * order, given [CHOSEN_GRACE], and the other's play only where it has none. Otherwise (a list to pick from) all are waited for, each told to
     * [heard] as it answers.
     */
    private suspend fun addonStreams(data: String, heard: ((Stream?, Subtitle?) -> Unit)? = null, quick: Boolean = false, addons: Boolean = true, scraped: Boolean = true, t: Title? = null, side: Boolean? = null): Streams {
        val type = data.substringBefore('|'); val id = data.substringAfter('|')
        val asked = if (scraped) nuvioFor(type) else emptyList(); val scrapers = asked.isNotEmpty()
        // The link it last played with came from this one, and may have aged (six of the owner's fourteen had, within hours): its fresh one goes first.
        val gave = gaveLast?.takeIf { quick && it.first == data }?.second; if (quick) gaveLast = null
        val gaveAddon = gave?.takeIf { g -> addons && addonsOn.any { addonKey(it) == g && it.gives("stream", type, id) } }
        val streamsFrom = if (addons) addonsOn.filter { it.gives("stream", type, id) } else emptyList()
        val chosen = side?.takeIf { quick && scrapers && streamsFrom.isNotEmpty() }
        // Under the add-ons chosen, a scraper the title only began with by itself isn't waited for; one picked by hand is.
        val favoured = (if (chosen == false && t?.let(::picked)?.chosen != true) emptySet() else favouredScrapers(t, asked)) + asked.map { (l, s) -> scraperKey(l, s) }.filter { it == gave }; val favouredNames = asked.filter { (l, s) -> scraperKey(l, s) in favoured }.map { it.second.name }.toSet()
        var favouredLeft = favoured.size + if (gaveAddon != null) 1 else 0; var favouredHit = false
        // The sources the person put first (Player → Streams), of those asked: waited for together, not one after another. Not where
        // the title has a pick (what it last played from): a title goes on from where it was watched.
        val put = if (quick && wantedPick(t) == null) firstAmong(if (chosen == false) emptyList() else asked, if (chosen == true) emptyList() else streamsFrom) else emptyList()
        val settled = HashSet<String>(); val hits = HashSet<String>()
        // Decided: the first of them has streams, none before it still being asked.
        fun putPlays() = put.firstOrNull { it in hits || it !in settled }?.let { it in hits } == true
        fun putLeft() = put.any { it !in settled } && !putPlays()
        if (!scrapers) tallyLock.withLock { tallies.remove(data) }
        if (addons) addonsSaid.remove(data)
        val subtitlesFrom = if (addons) addonsOn.filter { it.gives("subtitles", type, id) } else emptyList()
        val canTorrent = torrents.can
        if (quick) stopScrapers()
        val ahead = aheadFor(data)
        // Used once: tried again, they are asked again, as links age.
        if (quick && ahead != null) addonsAhead = null
        val scrapersFirst = if (scrapers) scrapersAhead?.takeIf { it.data == data && platform.now() - it.at < 180_000 } else null
        if (quick && scrapersFirst != null) scrapersAhead = null
        val found = kotlinx.coroutines.channels.Channel<AddonAnswer>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val job = scope.launch {
            // One that refuses (401, 403) is usually one still to be set up on its own page, as ElfHosted's Comet is.
            for (a in streamsFrom) launch(Dispatchers.Default) {
                val (r, at) = ahead?.streams?.get(a.base)?.came() ?: (askStreams(a, type, id) to 0L)
                found.send(AddonAnswer(a.name, r.getOrNull() ?: AddonStreams(emptyList(), emptyList()), emptyList(), r.exceptionOrNull(), by = addonKey(a), at = at))
            }
            for (a in subtitlesFrom) launch(Dispatchers.Default) {
                found.send(AddonAnswer(a.name, null, (ahead?.subtitles?.get(a.base)?.came()?.first ?: askSubtitles(a, type, id)).getOrDefault(emptyList())))
            }
            // Each scraper as one more add-on: what it finds joins the rest as it comes.
            if (scrapers) launch(Dispatchers.Default) { scrape(type, id, asked, favoured, scrapersFirst) { s, got, at -> found.send(AddonAnswer(at = at, name = s.name, got = AddonStreams(got.links, emptyList(), got.subtitles), subtitles = emptyList(), scraper = true, by = got.links.firstOrNull()?.by ?: asked.firstOrNull { it.second === s }?.let { scraperKey(it.first, s) })) } }
        }
        if (quick) { scraping = job; if (scrapersFirst != null) job.invokeOnCompletion { scrapersFirst.job.cancel() } }
        // The add-ons' and the scrapers' kept apart: which plays first is the person's order's.
        val links = ArrayList<Stream>(); val torrentsGot = ArrayList<Stream>(); val fromScrapers = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); val refused = ArrayList<String>()
        // What an add-on said went wrong, in its own words (AIOStreams' error streams): told where it gave nothing that plays.
        val said = ArrayList<String>()
        var left = streamsFrom.size + subtitlesFrom.size + asked.size
        var streamsLeft = streamsFrom.size + asked.size
        // A scraper is given a minute, as Nuvio gives it, and only so many run at once: a list to pick from waits for every one
        // (each stops itself), as they wait their turn; to play, what came first in 70 s plays and the rest come late.
        val most = if (scrapers && !quick) Long.MAX_VALUE / 2 else if (scrapers) 70_000L else ADDON_MS + 1000
        var addonsLeft = streamsFrom.size + subtitlesFrom.size
        var addonStreamsLeft = streamsFrom.size; var scrapersLeft = asked.size
        fun take(a: AddonAnswer) {
            left--; if (a.got != null) streamsLeft--; if (!a.scraper) addonsLeft--
            if (a.scraper) scrapersLeft-- else if (a.got != null) addonStreamsLeft--
            gaveNothing(data, a)
            a.got?.let { if (a.scraper) fromScrapers += it.links else { links += it.links; torrentsGot += it.torrents } }
            subs += a.subtitles + a.got?.subtitles.orEmpty()
            if (a.refused) refused += a.name
            if (a.got != null && a.by != null) { settled += a.by; if (a.got.links.isNotEmpty() || canTorrent && a.got.torrents.isNotEmpty()) hits += a.by }
            a.got?.errors?.forEach { said += tr("{1} answered: {2}", a.name, it) }
            if (!canTorrent) a.got?.torrents?.let { t -> leftOut(data, t.map { it.url }) }
            a.got?.tubes?.let { tubes(data, it) }
            heard?.let { h -> a.got?.links?.forEach { h(it, null) }; if (canTorrent) a.got?.torrents?.forEach { h(it, null) }; (a.subtitles + a.got?.subtitles.orEmpty()).forEach { h(null, it) } }
        }
        // Torrents after the links, and only where this device can play them.
        fun ofAddons(): List<Stream> = (links + (if (canTorrent) torrentsGot.distinctBy { it.url }.sortedByDescending { seedsIn(it.name) } else emptyList())).distinctBy { it.url }
        fun ofScrapers(): List<Stream> = fromScrapers.distinctBy { it.url }
        // Which goes first: Nuvio's, unless the person put Stremio's before it; the other is waited for only where it has none.
        val nuvioFirst = chosen ?: (!scrapers || streamsFrom.isEmpty() || watchRank(NUVIO_ID) <= watchRank(STREMIO_ID))
        // All of the first's have answered, with nothing: the other's needn't wait for them.
        fun firstHasNone() = if (nuvioFirst) scrapersLeft == 0 && fromScrapers.isEmpty() else addonStreamsLeft == 0 && ofAddons().isEmpty()
        // Only where the person put them in order is the first waited for: in the app's own order, a Stremio add-on that answered in a
        // second was held 8 s for scrapers that had nothing (Discord: Stremio loads slowly).
        val orderSet = NUVIO_ID in prefs.watchOrder || STREMIO_ID in prefs.watchOrder
        var firstReady = 0L; var otherReady = 0L
        try {
            val start = platform.now()
            while (left > 0) {
                // One the person put first has it, and none before it may yet: it plays at once.
                if (quick && (favouredHit || putPlays())) break
                val until = when {
                    !quick -> start + most
                    // The scraper the title last played from is waited for a while before the rest are taken.
                    favouredLeft > 0 && platform.now() - start < FAVOURED_WAIT -> maxOf(start + FAVOURED_WAIT, firstReady.takeIf { it != 0L }?.plus(grace) ?: 0L)
                    putLeft() && platform.now() - start < FAVOURED_WAIT -> maxOf(start + FAVOURED_WAIT, firstReady.takeIf { it != 0L }?.plus(grace) ?: 0L)
                    // Those asked ahead may have had their while before Play: a moment, for all that have answered to be taken.
                    (firstReady != 0L || otherReady != 0L) && !orderSet && chosen == null -> maxOf(listOf(firstReady, otherReady).filter { it != 0L }.min() + grace, start + 300)
                    firstReady != 0L -> maxOf(firstReady + grace, start + 300)
                    // The other's plays, but the first is given its few seconds to have one of its own.
                    otherReady != 0L -> maxOf(otherReady + grace, if (!firstHasNone() && (nuvioFirst && scrapers || !nuvioFirst && streamsFrom.isNotEmpty())) start + (if (chosen != null) CHOSEN_GRACE else FIRST_GRACE) else 0L)
                    else -> start + most
                }
                val a = withTimeoutOrNull((until - platform.now()).coerceAtLeast(1)) { found.receive() }
                    // Those waited for first didn't come and nothing else has yet: the rest are waited for as ever.
                    ?: if (put.isNotEmpty() && firstReady == 0L && otherReady == 0L && hits.none { it in put } && platform.now() < start + most) continue else break
                take(a)
                if (if (a.scraper) a.name in favouredNames else a.got != null && gaveAddon != null && a.by == gaveAddon) { favouredLeft--; if (a.got?.links?.isNotEmpty() == true) favouredHit = true }
                // Beside scrapers none of which was asked ahead, the while begins at Play, for them to have theirs.
                val now = if (a.at != 0L && (!scrapers || scrapersFirst != null)) a.at else platform.now()
                val plays = a.got?.links?.any(::playsAtOnce) == true
                // To play, the add-ons are taken as they are once every one has answered with something (only torrents, say).
                val addonsDone = !a.scraper && addonsLeft == 0 && (links.isNotEmpty() || canTorrent && torrentsGot.isNotEmpty())
                if (plays && a.scraper == nuvioFirst || addonsDone && !nuvioFirst) { if (firstReady == 0L) firstReady = now }
                else if (plays || addonsDone) { if (otherReady == 0L) otherReady = now }
            }
        } catch (e: CancellationException) { job.cancel(); if (scraping === job) stopScrapers(); throw e }
        if (quick && favoured.isNotEmpty()) pickCame(t, favouredHit)
        val first = if (nuvioFirst) ofScrapers() else ofAddons(); val second = if (nuvioFirst) ofAddons() else ofScrapers()
        // To play: the first's where one of them plays (or the other has none), the other's joining after; else the other's.
        // The pick's scraper answered: all found so far, its among them, for the player to find the pick again.
        val putHit = hits.any { it in put }
        val own = if (chosen != null && putHit && !favouredHit) first else if (!quick || favouredHit || putHit) first + second else if (firstReady != 0L || second.isEmpty()) first.ifEmpty { second } else second
        val rest = if (!quick) emptyList() else (first + second).filter { s -> own.none { it.url == s.url } }
        if (quick && (left > 0 || rest.isNotEmpty()) && (firstReady != 0L || otherReady != 0L || favouredHit || putHit) && own.isNotEmpty()) {
            // The rest go on, told as they answer; they are let go once the player is.
            val late = ArrayList<Stream>(rest); val lateSubs = ArrayList<Subtitle>(); val known = (own + rest).map { it.url }.toMutableSet()
            if (late.isNotEmpty()) lateScrapers = data to Streams(late.toList(), emptyList())
            fun told() = if (scrapers) tr("Still finding streams") else tr("{1} of {2} add-ons answered", streamsFrom.size - streamsLeft, streamsFrom.size)
            if (streamsLeft > 0) lateAsking = told()
            if (left > 0) {
                val collect = scope.launch {
                    try {
                        while (left > 0) {
                            val a = found.receive()
                            left--; if (a.got != null) streamsLeft--
                            gaveNothing(data, a)
                            if (!canTorrent) a.got?.torrents?.let { t -> leftOut(data, t.map { it.url }) }
                            a.got?.tubes?.let { tubes(data, it) }
                            val new = (a.got?.links.orEmpty() + (if (canTorrent) a.got?.torrents.orEmpty() else emptyList())).filter { known.add(it.url) }
                            val subsToo = a.subtitles + a.got?.subtitles.orEmpty()
                            if (new.isNotEmpty() || subsToo.isNotEmpty()) { late += new; lateSubs += subsToo; lateScrapers = data to Streams(late.toList(), lateSubs.distinctBy { it.url }) }
                            if (scraping === job) lateAsking = if (streamsLeft > 0) told() else null
                        }
                    } finally { if (scraping === job) { scraping = null; lateAsking = null } }
                }
                job.invokeOnCompletion { if (it is CancellationException) collect.cancel() }
            } else { job.cancel(); if (scraping === job) scraping = null }
            return Streams(own, subs.distinctBy { it.url })
        }
        job.cancel(); if (scraping === job) scraping = null
        val got = if (quick) first + second.filter { s -> first.none { it.url == s.url } } else own
        val why = said.distinct().joinToString("\n").ifEmpty { null }
        if (got.isEmpty() && torrentsGot.isEmpty() && why != null) throw EngineError(why)
        // Others' streams in their place: still said, so that the add-on isn't thought to have nothing.
        if (ofAddons().isEmpty() && why != null) notice = why
        if (got.isEmpty() && torrentsGot.isNotEmpty()) throw EngineError(tr("The add-ons only gave torrents ({1}). Turn torrents on, or add a debrid service, in Settings under Services and keys.", torrentsGot.distinctBy { it.url }.size))
        if (got.isEmpty() && refused.isNotEmpty()) throw EngineError(tr("{1} refused to answer. Set it up on its own page first, then add it again by the address that gives you.", refused.joinToString(", ")))
        if (got.isEmpty() && !scrapers && streamsFrom.isEmpty()) throw EngineError(tr("None of your add-ons gives streams for this title."))
        return Streams(got, subs.distinctBy { it.url })
    }

    /** Scrapers that are on, for films ("movie") or series. */
    private fun nuvioFor(type: String): List<Pair<NuvioList, Scraper>> { val t = if (type == "movie") "movie" else "tv"; return saved.nuvio.flatMap { l -> l.scrapers.filter { l.on(it) && t in it.types && (it.platforms.isEmpty() || "android" in it.platforms) && "android" !in it.not }.map { l to it } } }
    private val tmdb = HashMap<String, String?>()
    /** Cinemeta knows each title's TMDB number. */
    private suspend fun tmdbOf(type: String, imdb: String): String? {
        val kind = if (type == "movie") "movie" else "series"
        tmdb[imdb]?.let { return it }
        val n = try { withTimeout(8000) { parseMeta(platform.fetch("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json"), Title("", "$kind|$imdb", ""))?.ids?.get("tmdb") } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (n != null) tmdb[imdb] = n
        return n
    }
    private val animeOnImdb = HashMap<String, AnimeOnImdb>()
    /**
     * What the scrapers are asked for [id]: they know a title by its TMDB number alone. An anime of Kitsu's catalogue ("kitsu:44081:3")
     * goes by the IMDb id and episode Anime Kitsu has for it: they were never asked for one (Eclipsia's developer).
     */
    private suspend fun aimOf(type: String, id: String): Aim? {
        val p = id.split(':')
        val at = animeIdIn(id)?.let { anime ->
            val known = animeOnImdb[anime] ?: try { withTimeout(15_000) { AnimeOnImdb.of(platform.fetch("https://anime-kitsu.strem.fun/meta/${if (type == "movie") "movie" else "series"}/${enc(anime)}.json")) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            known?.also { animeOnImdb[anime] = it }?.aim(id, type == "movie")
        } ?: p[0].takeIf { it.startsWith("tt") }?.let { Aim(it, p.getOrNull(1)?.toIntOrNull(), p.getOrNull(2)?.toIntOrNull()) } ?: return null
        return tmdbOf(type, at.id)?.let { at.copy(id = it) }
    }
    /** How a search of many is getting on. */
    var asking by mutableStateOf<String?>(null); internal set
    /** Not all of the person's other sources are being asked ([elsewhere]): said, as "2 of 10" read as a fault to one with 107 (GitHub issue 68). */
    var askingSome by mutableStateOf(false); internal set
    private val scripts = HashMap<String, Pair<Long, String>>()
    /** How many Nuvio scrapers are asked at once: the person's ([Turning.scrapers]), else what the device bears. */
    /** How many of the person's other sources are asked at once for a title: theirs ([Turning.sources]), else what the device bears. */
    val sourcesAtOnce get() = prefs.turning.sources.takeIf { it > 0 } ?: platform.sourcesAtOnce
    val scrapersAtOnce get() = prefs.turning.scrapers.takeIf { it > 0 } ?: platform.scriptsAtOnce
    private var scriptRoom = kotlinx.coroutines.sync.Semaphore(platform.scriptsAtOnce); private var scriptRoomOf = platform.scriptsAtOnce
    /** The room scrapers wait for, made anew when the person changed how many go at once (those already in it finish in the old one). */
    private fun scriptRoom(): kotlinx.coroutines.sync.Semaphore { val n = scrapersAtOnce; if (n != scriptRoomOf) { scriptRoom = kotlinx.coroutines.sync.Semaphore(n); scriptRoomOf = n }; return scriptRoom }
    private var polyfill: String? = null
    private suspend fun script(url: String): String = scripts[url]?.takeIf { platform.now() - it.first < 3_600_000 }?.second ?: platform.fetch(url).also { scripts[url] = platform.now() to it }

    /** Scrapers still answering after the player was given what came first, and what they have found since: by "type|id". */
    var lateScrapers by mutableStateOf<Pair<String, Streams>?>(null); private set
    /** How those still asking are getting on, while they are. */
    var lateAsking by mutableStateOf<String?>(null); internal set
    private var scraping: Job? = null
    /** The player has gone, or moved to another episode: the scrapers still asking are let go. */
    fun stopScrapers() { if (scraping != null) asking = null; scraping?.cancel(); scraping = null; lateScrapers = null; lateAsking = null }

    private fun pinnedIn(x: JsonObject) = (x["pinned"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    /** Whether [name] is one of the person's words for streams to play first ([last]: last), as written. */
    fun says(name: String, last: Boolean = false) = Wanted.split(if (last) prefs.playLast else prefs.playFirst).any { it.trim().equals(name.trim(), true) }
    /** [name] (what gave a stream: a scraper, an add-on) put among the words to play first ([last]: last), or taken out ([on] false); never in both. */
    fun playFirst(name: String, on: Boolean, last: Boolean = false) = setPrefs { p ->
        fun without(words: String) = Wanted.split(words).map { it.trim() }.filter { it.isNotEmpty() && !it.equals(name.trim(), true) }
        fun with(words: String) = (without(words) + name.trim()).joinToString(", ")
        if (last) p.copy(playLast = if (on) with(p.playLast) else without(p.playLast).joinToString(", "), playFirst = if (on) without(p.playFirst).joinToString(", ") else p.playFirst)
        else p.copy(playFirst = if (on) with(p.playFirst) else without(p.playFirst).joinToString(", "), playLast = if (on) without(p.playLast).joinToString(", ") else p.playLast)
    }
    /** What gave [l], as one of the sources to play first: its add-on or scraper, else the server its extension named. Null where nothing says. */
    fun firstSourceOf(l: Stream): FirstSource? { val f = l.from?.trim()?.ifEmpty { null } ?: return null; return FirstSource(l.by?.takeIf { it.startsWith("N:") || it.startsWith(ADDON_KEY) } ?: streamServerKey(f), f) }
    /** Whether what gave [l] plays first: among the sources put first, or by the person's words. */
    fun playsFirst(l: Stream) = firstSourceOf(l)?.let { f -> prefs.orders.first.any { it.id == f.id } || says(f.name) } == true
    /** What gave [l] put after the sources that play first, or taken out of them ([on] false) and of the words that said it; no longer last. */
    fun putFirst(l: Stream, on: Boolean) { val f = firstSourceOf(l) ?: return
        playFirst(f.name, false); if (on) playFirst(f.name, false, last = true)
        setPrefs { p -> p.copy(orders = p.orders.copy(first = p.orders.first.filter { it.id != f.id } + if (on) listOf(f) else emptyList())) } }
    /** The ids of the sources put first that are among those asked now, in the person's order. */
    private fun firstAmong(scrapers: List<Pair<NuvioList, Scraper>>, addons: List<Addon>): List<String> { if (prefs.orders.first.isEmpty()) return emptyList()
        val here = scrapers.map { (l, s) -> scraperKey(l, s) }.toSet() + addons.map(::addonKey); return prefs.orders.first.map { it.id }.filter { it in here } }
    /** All that can be put first: extensions and add-ons with streams, scrapers that are on, servers that have played here, and those already put first. */
    suspend fun firstOffers(): List<FirstOffer> {
        val played = worked.plays(); val seen = saved.history.groupingBy { it.title.source }.eachCount()
        fun plays(id: String) = (played[id] ?: 0) + (seen[id] ?: 0)
        val out = LinkedHashMap<String, FirstOffer>()
        fun add(id: String, name: String, kind: FirstKind, lang: String? = null, logo: String? = null) { if (id !in out) out[id] = FirstOffer(FirstSource(id, name), kind, lang, logo, plays(id)) }
        for (s in sources) if (s.addon == null && s.manga == null && !s.novel && !s.myo) add(s.id, s.name, FirstKind.Extension, s.lang, s.iconUrl)
        for (a in addonsOn) if (a.resources.any { it.name == "stream" }) add(addonKey(a), a.name, FirstKind.Addon, logo = a.logo)
        for (l in saved.nuvio) for (x in l.scrapers) if (l.on(x)) add(scraperKey(l, x), x.name, FirstKind.Scraper, logo = x.logo)
        for (id in played.keys) if (id.startsWith(SERVER_KEY)) add(id, id.removePrefix(SERVER_KEY), FirstKind.Server)
        // One put first on another device, or no longer installed: still here to be taken out.
        for (f in prefs.orders.first) add(f.id, f.name, firstKind(f.id))
        return out.values.sortedBy { it.source.name.lowercase() }
    }
    /** A scraper as [worked] knows it: by its list and its id. */
    fun scraperKey(l: NuvioList, s: Scraper) = "N:" + l.url + "#" + s.id
    private fun scraperKind(type: String) = if (type == "movie") "movie" else "series"
    /** [st] played: a scraper's (as its name says, among those on) is told so, to be asked sooner next time. */
    fun streamPlayed(st: Stream, type: String?) {
        val from = st.from ?: return
        // What Player → Streams offers to play first: add-ons and servers that have played here.
        if (st.by?.startsWith("N:") != true && from != PAGE_FROM) worked.played(st.by?.takeIf { it.startsWith(ADDON_KEY) } ?: streamServerKey(from), kindOf(type))
        saved.nuvio.firstNotNullOfOrNull { l -> l.scrapers.firstOrNull { it.name == from && l.on(it) }?.let { l to it } }?.let { (l, x) -> worked.played(scraperKey(l, x), if (type == "Movie" || type == "AnimeMovie") "movie" else "series") }
    }
    /**
     * [asked] in the order they are asked: each list's pinned first ([NuvioList.pinned], the person's order), then the rest by how
     * they have done for [kind] here ([Worked.scores]: streams that played count most, one never asked comes between), else as listed.
     */
    suspend fun scraperOrder(asked: List<Pair<NuvioList, Scraper>>, kind: String): List<Pair<NuvioList, Scraper>> {
        val score = worked.scores(asked.map { (l, s) -> scraperKey(l, s) }, kind)
        fun pin(l: NuvioList, s: Scraper) = l.pinned.indexOf(s.id).let { if (it < 0) Int.MAX_VALUE else it }
        return asked.withIndex().sortedWith(compareBy({ pin(it.value.first, it.value.second) }, { -(score[scraperKey(it.value.first, it.value.second)] ?: .5) }, { it.index })).map { it.value }
    }
    /** How each of [l]'s scrapers has done here, of every kind: by its id. */
    suspend fun scraperTallies(l: NuvioList): Map<String, Tally> = worked.tallies(l.scrapers.map { scraperKey(l, it) }).mapKeys { it.key.substringAfterLast('#') }
    /**
     * [l]'s scrapers as the person arranged them ([order], all of them): those up to the last that moved are theirs, in that order;
     * the rest keep going as they have done. An empty [order] gives them all back to that.
     */
    fun pinScrapers(l: NuvioList, before: List<String>, order: List<String>) {
        // Those that kept their order among themselves stayed (the longest such run); the others were moved.
        val at = order.map { before.indexOf(it) }
        val run = IntArray(at.size) { 1 }; val prev = IntArray(at.size) { -1 }
        for (i in at.indices) for (j in 0 until i) if (at[j] < at[i] && run[j] + 1 > run[i]) { run[i] = run[j] + 1; prev[i] = j }
        val stayed = HashSet<Int>(); var k = run.indices.maxByOrNull { run[it] } ?: return
        while (k >= 0) { stayed += k; k = prev[k] }
        val last = order.indices.lastOrNull { it !in stayed } ?: return
        change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(pinned = order.take(last + 1)) }) }
    }
    fun unpinScrapers(l: NuvioList) = change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(pinned = emptyList()) }) }

    /** The person's TMDB key, else the one StreamLah comes with: as playback asks the scrapers, so does Try it and a scraper's settings. */
    private val tmdbKey get() = saved.keys.tmdb.ifEmpty { TrackerIds.tmdb }

    /** How the scrapers last asked for a title did ("type|id"): to say why none found anything, not only that nothing was found. */
    private class ScrapeTally(val asked: Int) { var noNumber = false; var answered = 0; var failed = 0; var found = 0 }
    private val tallies = HashMap<String, ScrapeTally>()
    private val tallyLock = Mutex()
    /** Why there is nothing for [data]: which add-ons failed, and the Nuvio scrapers where they were asked and found nothing. */
    fun scrapersWhy(data: String): String? = (addonsSaid[data].orEmpty().filter { it.broke }.map { tr("{1} answered: {2}", it.name, it.why) }.distinct() + listOfNotNull(noneScraped(data))).joinToString("\n").ifEmpty { null }
    private fun noneScraped(data: String): String? {
        val t = tallies[data]?.takeIf { it.found == 0 && it.asked > 0 } ?: return null
        if (t.noNumber) return tr("Nuvio's scrapers weren't asked: this title's TMDB number couldn't be found")
        val bad = t.failed + (t.asked - t.answered)
        return if (bad > 0) tr("None of your Nuvio scrapers found a stream for this title. {1} of {2} failed or took too long.", bad, t.asked)
            else tr("None of your Nuvio scrapers found a stream for this title")
    }

    /**
     * The scrapers of [asked] that [t]'s pick came from ([picked]: a scraper's streams are named by it, "Kisskh  1080p"): asked
     * first and waited for a while ([FAVOURED_WAIT]), so a drama that played from Kisskh plays from it again on every device
     * rather than from whichever of a hundred answered first (the owner's sister's Bittersweet Love). By [scraperKey].
     */
    fun favouredScrapers(t: Title?, asked: List<Pair<NuvioList, Scraper>>): Set<String> {
        val name = wantedPick(t)?.name?.trim() ?: return emptySet()
        fun word(s: Scraper) = s.name.trim().takeIf { it.length >= 3 }
        val starts = asked.filter { (_, s) -> word(s)?.let { name.startsWith(it, true) } == true }
        val hits = starts.ifEmpty { asked.filter { (_, s) -> word(s)?.let { w -> w.length >= 4 && Regex("(^|\\W)" + Regex.escape(w) + "(\\W|$)", RegexOption.IGNORE_CASE).containsMatchIn(name) } == true } }
        return hits.take(3).map { (l, s) -> scraperKey(l, s) }.toSet()
    }
    /** One scraper's answer: what it found, whether it failed, and when it came. */
    private class Scraped(val got: Streams, val failed: Boolean, val at: Long)
    /** One scraper asked for [type] [id], which is [aim] on TMDB; it takes its turn in [gate], where given. */
    private suspend fun scrapeOne(l: NuvioList, s: Scraper, type: String, aim: Aim, js: String, key: String, gate: kotlinx.coroutines.sync.Semaphore?): Scraped {
        val none = Streams(emptyList(), emptyList())
        // A scraper that says it takes "series" is asked for one by that word, as Nuvio asks it.
        val call = if (type == "movie") nuvioCall(aim.id, "movie", null, null) else nuvioCall(aim.id, if (s.series) "series" else "tv", aim.season ?: 1, aim.episode ?: 1)
        gate?.acquire()
        var failed = false
        val got = try { platform.nuvio(js, script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), key, call, 60_000).let { text -> Streams(parseNuvioStreams(text, s.name).map { it.copy(by = scraperKey(l, s)) }, parseNuvioSubtitles(text)).also { if (it.links.isEmpty() && nuvioError(text) != null) failed = true } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = true; none } finally { gate?.release() }
        return Scraped(got, failed, platform.now())
    }
    /** [asked], those the title last played from first, then those the person put first in what plays, then those that have found streams and played before. */
    private suspend fun scrapeOrder(asked: List<Pair<NuvioList, Scraper>>, favoured: Set<String>, kind: String): List<Pair<NuvioList, Scraper>> {
        val put = prefs.orders.first.withIndex().associate { it.value.id to it.index }
        return scraperOrder(asked, kind).sortedWith(compareBy({ (l, s) -> scraperKey(l, s) !in favoured }, { (l, s) -> put[scraperKey(l, s)] ?: Int.MAX_VALUE }))
    }
    /**
     * The best few scrapers, asked before Play is pressed ([prepare]): ten on a computer, two on a phone, none on a TV or where
     * memory is short. Play takes theirs and asks the rest. All of them (some have a hundred on) for a title only looked at would be too much.
     */
    private class ScrapersAhead(val data: String, val at: Long) { lateinit var job: Job; val each = CompletableDeferred<Map<String, Deferred<Scraped>>>() }
    private var scrapersAhead: ScrapersAhead? = null
    val scrapersEarly get() = if (!streamsEarly) 0 else if (platform.hasWindow) 10 else 2
    private fun askScrapersAhead(t: Title, data: String) {
        if (scrapersAhead?.let { it.data == data && platform.now() - it.at < 150_000 } == true) return
        scrapersAhead?.job?.cancel(); scrapersAhead = null
        val type = data.substringBefore('|'); val id = data.substringAfter('|'); val asked = nuvioFor(type)
        if (scrapersEarly == 0 || asked.isEmpty()) return
        val favoured = favouredScrapers(t, asked); val a = ScrapersAhead(data, platform.now())
        scrapersAhead = a
        a.job = scope.launch(Dispatchers.Default) {
            try {
                val aim = aimOf(type, id) ?: return@launch
                val js = nuvioPolyfill(); val key = tmdbKey; val gate = scriptRoom()
                supervisorScope {
                    a.each.complete(scrapeOrder(asked, favoured, scraperKind(type)).take(scrapersEarly).associate { (l, s) -> scraperKey(l, s) to async { scrapeOne(l, s, type, aim, js, key, gate.takeIf { scraperKey(l, s) !in favoured }) } })
                }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { } finally { a.each.complete(emptyMap()) }
        }
    }
    /** A title's page has gone: its scrapers are let go, unless Play took them by then. */
    fun leftPage(data: String) { val a = scrapersAhead?.takeIf { it.data == data } ?: return; scope.launch { delay(3000); if (scrapersAhead === a) { a.job.cancel(); scrapersAhead = null } } }
    /** The scrapers [asked] for [type] [id] at once, as many as the device bears, each given a minute as Nuvio gives it: each told to [to] once, found something or not, with when it came where it was asked [ahead] (0 where not). */
    private suspend fun scrape(type: String, id: String, asked: List<Pair<NuvioList, Scraper>>, favoured: Set<String> = emptySet(), ahead: ScrapersAhead? = null, to: suspend (Scraper, Streams, Long) -> Unit) = coroutineScope {
        val none = Streams(emptyList(), emptyList())
        val tally = ScrapeTally(asked.size).also { t -> tallyLock.withLock { tallies["$type|$id"] = t } }
        val aim = aimOf(type, id)
        if (aim == null) { tally.noNumber = true; asked.forEach { to(it.second, none, 0L) }; return@coroutineScope }
        val js = nuvioPolyfill()
        val key = tmdbKey
        // Those the person put first, then those that have found streams and played before: as many at once as the device bears,
        // the best first, so the first streams come from those likely to have them rather than after dozens that never do.
        val kind = scraperKind(type)
        // The one the title last played from ([favouredScrapers]) goes before them all, without waiting its turn.
        // Then those the person put first in what plays, in their order; these take their turn, at the head of it, as there may be dozens.
        val order = scrapeOrder(asked, favoured, kind)
        val gate = scriptRoom()
        val before = ahead?.each?.await().orEmpty()
        for ((l, s) in order) launch(Dispatchers.Default) {
            // Asked ahead, it is waited for rather than asked twice; one that failed there, or was let go, is asked anew.
            val had = before[scraperKey(l, s)]?.let { d -> try { d.await().takeIf { !it.failed } } catch (_: CancellationException) { currentCoroutineContext().ensureActive(); null } }
            val one = had ?: scrapeOne(l, s, type, aim, js, key, gate.takeIf { scraperKey(l, s) !in favoured })
            val got = one.got; val failed = one.failed
            tallyLock.withLock { tally.answered++; if (failed) tally.failed++; if (got.links.isNotEmpty()) tally.found++ }
            worked.asked(scraperKey(l, s), kind, got.links.isNotEmpty())
            to(s, got, had?.at ?: 0L)
        }
    }

    /**
     * As many at once as the device bears, each given a minute as Nuvio gives it. What is found by a few seconds after the
     * first stream is answered at once; the rest keep asking and come as [lateScrapers], unless the player lets them go.
     */
    private suspend fun nuvioStreams(type: String, id: String, heard: ((Stream?, Subtitle?) -> Unit)? = null, t: Title? = null): Streams {
        val none = Streams(emptyList(), emptyList())
        val asked = nuvioFor(type)
        stopScrapers()
        if (asked.isEmpty()) return none
        val favoured = favouredScrapers(t, asked); var favouredLeft = favoured.size; var favouredHit = false
        val found = kotlinx.coroutines.channels.Channel<Pair<Boolean, Streams>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val out = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); var left = asked.size
        fun told() = if (left == 0) null else if (out.isEmpty()) tr("{1} of {2} scrapers answered", asked.size - left, asked.size) else tr("{1} of {2} scrapers answered, streams so far: {3}", asked.size - left, asked.size, out.size)
        fun say() { asking = told() }
        val keys = asked.associate { (l, s) -> s to scraperKey(l, s) }
        val job = scope.launch { scrape(type, id, asked, favoured) { s, got, _ -> found.send((keys[s] in favoured) to got) } }
        scraping = job
        say()
        try {
            val start = platform.now(); var first = 0L
            while (left > 0) {
                // A list that shows each as it comes waits for them all; it can be picked from meanwhile.
                // The pick's scraper is waited for a while, and once it has streams the rest come late.
                val since = platform.now() - start
                val wait = if (heard != null) Long.MAX_VALUE else if (favouredHit) break else if (first == 0L) 40_000 - since else maxOf(minOf(6000 - (platform.now() - first), 40_000 - since), if (favouredLeft > 0) FAVOURED_WAIT - since else 0)
                val (mine, got) = withTimeoutOrNull(wait.coerceAtLeast(1)) { found.receive() } ?: break
                left--; out += got.links; subs += got.subtitles; say()
                if (mine) { favouredLeft--; if (got.links.isNotEmpty()) favouredHit = true }
                heard?.let { h -> got.links.forEach { h(it, null) }; got.subtitles.forEach { h(null, it) } }
                if (first == 0L && out.isNotEmpty()) first = platform.now()
            }
        } catch (e: CancellationException) { if (scraping === job) stopScrapers(); throw e }
        asking = null
        if (favoured.isNotEmpty() && heard == null) pickCame(t, favouredHit)
        fun gathered() = Streams(out.distinctBy { it.url }, subs.distinctBy { it.url })
        if (left == 0) { if (scraping === job) scraping = null; return gathered() }
        // The rest go on, told as they answer; they are let go once the player is.
        val now = gathered()
        val where = "$type|$id"; val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>()
        lateAsking = told()
        val collect = scope.launch {
            try {
                while (left > 0) {
                    val got = found.receive().second
                    left--; out += got.links
                    if (got.links.isNotEmpty() || got.subtitles.isNotEmpty()) { late += got.links; lateSubs += got.subtitles; lateScrapers = where to Streams(late.toList(), lateSubs.distinctBy { it.url }) }
                    if (scraping === job) lateAsking = told()
                }
            } finally { if (scraping === job) { scraping = null; lateAsking = null } }
        }
        job.invokeOnCompletion { if (it is CancellationException) collect.cancel() }
        return now
    }
    fun addNuvio(input: String) = scope.async {
        if (input.isBlank() || busy["nuvio"] == true) return@async false
        busy["nuvio"] = true
        var took = false
        try {
            // A short code or a page's address, or the list itself.
            val url = nuvioAddress(input)
            val l = withContext(Dispatchers.Default) { parseNuvio(url, platform.fetch(url)) }
            if (l == null) notice = tr("That address is not a Nuvio list")
            else {
                took = true
                val had = saved.nuvio.firstOrNull { it.url == url }
                change { s -> s.copy(nuvio = if (had != null) s.nuvio.map { if (it.url == url) l.copy(turned = had.turned, values = had.values.filterKeys { id -> l.scrapers.any { it.id == id } }, pinned = had.pinned.filter { id -> l.scrapers.any { it.id == id } }) else it } else s.nuvio + l) }
                scripts.clear(); notice = if (had != null) tr("{1} refreshed", l.name) else tr("{1} added, {2} scrapers", l.name, l.scrapers.size)
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { notice = if (ownAddress(nuvioAddress(input))) tr("That address is the device's own (127.0.0.1): the list is only on the device where it was made") else tr("That list didn't answer") } finally { busy.remove("nuvio") }
        took
    }
    private suspend fun nuvioPolyfill() = polyfill ?: com.streamlah.res.Res.readBytes("files/nuvio.js").decodeToString().also { polyfill = it }

    /** The settings a scraper describes for itself. */
    suspend fun scraperForm(l: NuvioList, s: Scraper): Result<List<ScraperField>> = runCatching {
        withContext(Dispatchers.Default) { platform.nuvio(nuvioPolyfill(), script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), tmdbKey, nuvioFormCall, 15_000) }
    }.mapCatching { parseScraperForm(it).getOrThrow() }
    /** A scraper's settings as set; empty is as it came. */
    fun setScraper(l: NuvioList, s: Scraper, values: JsonObject) {
        change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(values = if (values.isEmpty()) it.values - s.id else it.values + (s.id to values)) }) }
        tested.remove(l.url + "|" + s.id); testFound.remove(l.url + "|" + s.id)
    }

    /** What the last try of each scraper found, by list and scraper. */
    val tested = mutableStateMapOf<String, String>()
    /** Whether that try found streams. */
    val testFound = mutableStateMapOf<String, Boolean>()
    /** Asks a scraper for a well known title, as Play would: The Matrix, or Breaking Bad's first episode. */
    fun testScraper(l: NuvioList, s: Scraper) = scope.launch {
        val k = l.url + "|" + s.id
        if (busy["test:$k"] == true) return@launch
        busy["test:$k"] = true; tested.remove(k); testFound.remove(k)
        try {
            val film = "movie" in s.types
            val call = if (film) nuvioCall("603", "movie", null, null) else nuvioCall("1396", "tv", 1, 1)
            val text = withContext(Dispatchers.Default) { platform.nuvio(nuvioPolyfill(), script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), tmdbKey, call, 30_000) }
            val error = nuvioError(text)
            val found = parseNuvioStreams(text, s.name)
            val name = if (film) "The Matrix" else "Breaking Bad"
            testFound[k] = found.isNotEmpty()
            tested[k] = when {
                found.isNotEmpty() -> found.maxOf { it.quality }.let { q -> if (q > 0) tr("{1} for {2}, best {3}p", counted(found.size, "stream"), name, q) else tr("{1} for {2}", counted(found.size, "stream"), name) }
                error != null -> tr("It failed: {1}", error)
                else -> tr("It found nothing for {1}", name)
            }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { testFound[k] = false; tested[k] = tr("It failed: {1}", t.message ?: t::class.simpleName.orEmpty()) } finally { busy.remove("test:$k") }
    }

    fun removeNuvio(l: NuvioList) = change { s -> s.copy(nuvio = s.nuvio.filter { it.url != l.url }) }
    fun turn(l: NuvioList, s: Scraper) = change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(turned = if (s.id in it.turned) it.turned - s.id else it.turned + s.id) }) }
    fun turnAll(l: NuvioList, on: Boolean) = change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(turned = it.scrapers.filter { s -> s.enabled != on }.map { s -> s.id }) }) }

    private suspend fun loadCategories(source: Source) {
        if (categories.containsKey(source.id)) return
        if (source.vega) { vegaCatalog(source); return }
        // A server's (a website's lists, with its filters).
        if (source.server != null) {
            val got = library.shelf(source).categories()
            categories[source.id] = got
            if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
            return
        }
        // A Yorin manga source's filters, as Mihon's are: its Filters page.
        if (source.myo && source.yorin != null && !MangayomiParts.run { source.played }) {
            val got = listOfNotNull((myoCall(source, "filters", emptyList(), 45_000) as? JsonArray)?.let { MangaParts.category(it) })
            categories[source.id] = got
            if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
            return
        }
        if (source.sky || source.novel || source.myo) { categories[source.id] = emptyList(); return }
        if (source.manga != null) {
            ensure(source)
            val got = listOfNotNull((mangaCall("filters") { put("source", source.manga) } as? JsonArray)?.let { MangaParts.category(it) })
            categories[source.id] = got
            if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
            return
        }
        val path = ensure(source)
        val got = withContext(Dispatchers.Default) {
            fun choices(o: JsonObject, k: String) = o.arr(k).map { it.jsonObject }.mapNotNull { c -> Choice(c.str("value") ?: return@mapNotNull null, c.str("label") ?: "") }
            call("categories") { put("provider", source.name); put("plugin", path) }.arr("categories").map { it.jsonObject }.mapNotNull { c ->
                Category(
                    c.str("id") ?: return@mapNotNull null, c.str("name") ?: return@mapNotNull null,
                    c.arr("filters").map { it.jsonObject }.mapNotNull { f -> CategoryFilter(f.str("key") ?: return@mapNotNull null, f.str("name") ?: "", choices(f, "options")) },
                    choices(c, "sorts"),
                )
            }
        }
        categories[source.id] = got
        if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
    }

    /** A category's titles as last seen (by source, category, filters and search), newest last: opened again within a while, they show at once. */
    private val categoryKept = LinkedHashMap<String, Pair<Long, Pager>>()

    /** [categoryPages], kept a while: the same category, filters and search again bring what was loaded, unless it failed. */
    fun keptCategoryPages(source: Source, category: Category, filters: Map<String, String>, query: String): Pager {
        val key = listOf(source.id, category.id, filters.entries.sortedBy { it.key }.joinToString(", ", "{", "}") { "${it.key}=${it.value}" }, query).joinToString("\u0000")
        val now = platform.now()
        categoryKept.remove(key)?.let { (at, pager) -> if (now - at < CATEGORY_KEPT_MS && pager.failed == null) { categoryKept[key] = at to pager; return pager } }
        val pager = categoryPages(source, category, filters, query).also { it.next() }
        categoryKept[key] = now to pager
        while (categoryKept.size > if (platform.lowMemory) 4 else 12) categoryKept.remove(categoryKept.keys.first())?.second?.stop()
        return pager
    }

    fun categoryPages(source: Source, category: Category, filters: Map<String, String>, query: String) = Pager(scope, null) { page ->
        if (source.myo && source.yorin != null) return@Pager MangayomiParts.page(myoCall(source, "filtered", listOf(JsonPrimitive(page), JsonPrimitive(query), buildJsonObject { filters.forEach { (k, v) -> if (k == "sort") put(v.substringBefore('|'), v.substringAfter('|')) else put(k, v) } }), 45_000), source)
        if (source.server != null) return@Pager library.shelf(source).categoryPage(category, filters, query, page)
        if (source.sky || source.novel || source.myo) return@Pager Page(emptyList(), false)
        if (source.vega) return@Pager (filters["genre"] ?: category.filters.firstOrNull()?.options?.firstOrNull()?.value)?.let { vegaPage(source, it, page) } ?: Page(emptyList(), false)
        if (source.manga != null) {
            ensure(source)
            return@Pager MangaParts.page(mangaCall("search") {
                put("source", source.manga); put("page", page); put("query", query)
                // The sort says its own place.
                put("set", buildJsonObject { filters.forEach { (k, v) -> if (k == "sort") put(v.substringBefore('|'), v.substringAfter('|')) else put(k, v) } })
            }.jsonObject, source)
        }
        val path = ensure(source)
        withContext(Dispatchers.Default) {
            val o = call("categoryPage") {
                put("provider", source.name); put("plugin", path); put("category", category.id); put("page", page); put("query", query)
                put("filters", buildJsonObject { filters.forEach { (k, v) -> put(k, v) } })
            }
            Page(o.arr("items").mapNotNull { title(it.jsonObject, source) }, o.flag("hasNext"))
        }
    }

    private fun publish(fresh: List<Row>) { val next = fresh.toList().apart(); if (next != rows) rows = next }

    val finder = Finder(scope, minOf(if (platform.lowMemory) 4 else 8, platform.engineAtOnce)) { s, q -> if (inEngine(s)) { var n = 0; while (!platform.engineRoom && n++ < 20) delay(1_000); if (!platform.engineRoom) throw EngineError(tr("No answer")) }; search(s, q) }.apply { calm = platform.isTv }

    /** Searches [only], or every source with the one in use first. */
    /** [text] looked for in [only], or the category's sources ([everywhere]: all of them), the one in use first. */
    fun find(text: String, only: Source?, other: String? = null, everywhere: Boolean = false) {
        val now = current
        val m = prefs.mediaNow
        val pool = if (everywhere || m == Media.Music || !prefs.categories) sources.filter { !prefs.musicOnly(it) && prefs.onHere(it) } else sources.filter { m in prefs.mediaOf(it) }
        finder.run(text, if (only != null) listOf(only) else listOfNotNull(now?.takeIf { n -> pool.any { it.id == n.id } }) + pool.filter { it.id != now?.id }, other)
    }

    /** How quick each source answers a search here ([bestFirst]). */
    val answers = AnswerTimes(platform, scope)
    /**
     * The new Search's (each title once): phones and computers ask all the best at once and then the others, as nothing but a poster a
     * title is drawn. A TV, or a phone short of memory, asks few at once, and the others only as the end of what was found is come to:
     * each extension takes memory once it runs. So on a connection that is paid for by what comes, too.
     */
    val titles: TitleFinder = TitleFinder(scope, platform::now, bestAtOnce = if (platform.lowMemory) 4 else if (platform.isTv) 6 else BEST_SOURCES, restAtOnce = if (platform.lowMemory) 3 else if (platform.isTv) 4 else if (platform.hasWindow) 12 else 8,
        showMs = if (platform.isTv) CALM_MS else 300L, kept = if (platform.lowMemory) 2 else 6, goesOn = { !platform.lowMemory && !platform.isTv && !platform.metered },
        // Not where nothing answers (no connection), nor what a private space searches.
        engineAtOnce = platform.engineAtOnce, engineRoom = { platform.engineRoom }, inEngine = { platform.engineAtOnce != Int.MAX_VALUE && inEngine(it) },
        timed = { s, ms -> if (space == null && (ms != null || foundNow())) answers.note(s.id, ms) }) { s, q -> search(s, q) }
    /** Whether [s] runs in the extensions' engine (CloudStream's, Mihon's, Kotatsu's), not as a script or a server of its own. */
    private fun inEngine(s: Source) = !s.sky && !s.novel && !s.myo && !s.vega && s.addon == null && s.server == null && !s.byId
    private fun foundNow(): Boolean = titles.run?.arrivals?.any { it.source != null } == true
    /** The sources a search of [m] ([everywhere]: of all) asks, in the order it asks them. */
    suspend fun searchOrder(m: Media, everywhere: Boolean): List<Source> {
        readChecks(); answers.load()
        val pool = (if (everywhere || m == Media.Music || !prefs.categories) sources.filter { !prefs.musicOnly(it) && prefs.onHere(it) } else sources.filter { m in prefs.mediaOf(it) }).filter { !it.byId }.distinctBy { it.id }
        val used = HashMap<String, Int>(); for (p in saved.history.sortedByDescending { it.at }.take(60)) used[p.title.source] = (used[p.title.source] ?: 0) + 1
        val worth = worked.scores(pool.map { it.id }, when (m) { Media.Anime -> "anime"; else -> "other" })
        return bestFirst(pool, current?.id, used, worth) { answers.of(it)?.ms ?: 0 }
    }
    private var ranks: Map<String, Int> by mutableStateOf(emptyMap())
    /** Where [id] is in the order sources are searched in, as the last search had it. */
    fun searchRank(id: String) = ranks[id] ?: if (id == current?.id) -1 else 999
    /** That order, before anything was searched: for Search where. */
    fun rankSources(everywhere: Boolean) { scope.launch { ranks = searchOrder(prefs.mediaNow, everywhere).withIndex().associate { it.value.id to it.index } } }
    private var finding: Job? = null
    /** [text] looked for as the new Search does; [other], the same in the letters it was typed in, where a suggestion was picked. */
    fun findTitles(text: String, other: String? = null, everywhere: Boolean = false, what: Exploring?, explores: Boolean) {
        finding?.cancel(); val m = prefs.mediaNow; val typed = other ?: text
        titles.pause()
        if (text.isBlank()) { titles.clearNow(); return }
        finding = scope.launch {
            val order = searchOrder(m, everywhere); ranks = order.withIndex().associate { it.value.id to it.index }
            val (out, on) = order.partition { it.id != current?.id && (resting(it.id) || answers.down(it.id)) }
            // All of them failing says more of the connection than of them.
            val ask = on.ifEmpty { order }; val best = if (ask.size <= BEST_SOURCES + 2) ask.size else BEST_SOURCES
            titles.find(typed, (if (everywhere) "*" else m.name) + "|" + saved.profile, ask.take(best), ask.drop(best), if (on.isEmpty()) emptyList() else out, if (other != null) text else null, explores,
                if (other == null) ({ explore.inEnglish(what, typed) }) else null)
        }
    }
    /** The names [query]'s titles have in the app's language (for their posters) and in those its sources write them in, for one title to be told the same. True where any came. */
    suspend fun nameTitles(query: String, found: List<Title>): Boolean = coroutineScope {
        // All it asks, not those that have answered: the names are there as the others come.
        // Those with the most sources first, whatever they are; what is left out has its names of [learnNames].
        val pool = sources.filter { it.id in ranks }.mapNotNull { it.lang?.lowercase()?.substringBefore('-')?.takeIf { l -> l.length == 2 && l != "en" } }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        val also = async { explore.learnNames(found) }
        (listOfNotNull(tmdbLanguage(Lang.code)) + pool.flatMap { when (it) { "zh" -> listOf("zh-CN", "zh-TW"); "pt" -> listOf("pt-BR"); "in" -> listOf("id"); "iw" -> listOf("he"); else -> listOf(it) } }).distinct().take(if (platform.lowMemory) 3 else 10)
            .map { l -> async { explore.nameIn(query, l) } }.awaitAll().any { it } or also.await()
    }
    /**
     * Where a title found opens: the source it was last watched or read from, else the best that has it: one with the whole show before one that has a season by itself, the first of those first. What is read, first
     * in the app's language: a manga's chapters are in its source's, as a video's words needn't be.
     */
    fun placesOf(f: OneTitle): List<TitleAt> {
        val here = Lang.code.substringBefore('-').let { if (it == "fil") "tl" else it }
        fun tongue(s: Source?) = when (s?.lang?.lowercase()?.substringBefore('-')) { here -> 0; null, "", "en", "all", "multi" -> 1; else -> 2 }
        return f.at.withIndex().sortedWith(compareBy<IndexedValue<TitleAt>>({ if (it.value.source == null) 1 else 0 }, { if (placeMark(f.title, it.value.title).let { m -> m?.say == PlaceMark.WRONG || m?.say != PlaceMark.RIGHT && reports.wrong(f.title, it.value.title) }) 1 else 0 }, { -(progress(it.value.title)?.at ?: 0L) }, { if (it.value.title.read) tongue(it.value.source) else 0 },
            { if (it.value.source?.id?.let(::notWorking) == true) 1 else 0 }, { it.value.season ?: 0 }, { ranks[it.value.source?.id] ?: 999 }, { it.index })).map { it.value }
    }
    /** What the person has that is named so ([q]): their Nuvio folders and their add-ons' catalogs, by names already here. */
    fun shelvesNamed(q: String, english: String?): List<NamedShelf> {
        val asked = listOfNotNull(q, english).map(::plainTitle).filter { it.length >= 3 || foreign(q) && it.isNotEmpty() }
        if (asked.isEmpty() || adult) return emptyList()
        fun named(n: String) = plainTitle(n).let { p -> asked.any { it in p } }
        val folders = nuvioShown().flatMap { it.folders }.filter { named(it.name) }.map { NamedShelf(it.name, null, folder = it) }
        val rows = addonShelves(setOf("movie", "series", "anime")).filter { named(it.catalog.name) || asked.any { q -> q == plainTitle(it.addon.name) } }.map { NamedShelf(it.name, when (exploredAs(it.catalog.type)) { "movie" -> tr("Films"); "series" -> tr("Shows"); else -> tr("Anime") }, row = it) }
        return (folders + rows).distinctBy { it.name.lowercase() to it.note }.take(12)
    }

    /** A source's answer to [query], or null when it has none. */
    suspend fun search(source: Source, query: String): Pager? {
        if (source.manga != null) {
            suspend fun manga(n: Int): Page { ensure(source); return MangaParts.page(mangaCall("search") { put("source", source.manga); put("page", n); put("query", query) }.jsonObject, source) }
            val first = manga(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::manga)
        }
        if (source.byId) return null
        if (source.myo) {
            suspend fun found(n: Int) = MangayomiParts.page(myoCall(source, "search", listOf(JsonPrimitive(query), JsonPrimitive(n)), 45_000), source)
            val first = found(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::found)
        }
        if (source.vega) {
            suspend fun found(n: Int) = VegaParts.titles(vega.call(skyOf(source), "search", JsonArray(listOf(JsonPrimitive(query), JsonPrimitive(n))), 45_000), source).let { Page(it, it.isNotEmpty()) }
            val first = found(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::found)
        }
        if (source.novel) {
            suspend fun novel(n: Int) = NovelParts.page(novels.call(skyOf(source), "search", JsonArray(listOf(JsonPrimitive(query), JsonPrimitive(n))), 45_000), source)
            val first = novel(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::novel)
        }
        if (source.sky) return SkyParts.titles(sky.call(skyOf(source), "search", listOf(query), 45_000), source).let { got -> if (got.isEmpty()) null else Pager(scope, Page(got, false)) { Page(emptyList(), false) } }
        if (source.addon != null) return addonSearch(source, query).let { p -> if (p.items.isEmpty()) null else Pager(scope, p) { Page(emptyList(), false) } }
        // A website's results over pages go on as they are scrolled to; other servers give all at once.
        if (source.server != null) { val shelf = library.shelf(source); return shelf.searchPage(query, 1).let { p -> if (p.items.isEmpty()) null else Pager(scope, p) { n -> shelf.searchPage(query, n) } } }
        suspend fun page(n: Int): Page {
            val path = ensure(source)
            return withContext(Dispatchers.Default) {
                val o = call("search") { put("provider", source.name); put("plugin", path); put("query", query); put("page", n) }
                Page(o.arr("items").mapNotNull { title(it.jsonObject, source) }, o.flag("hasNext"))
            }
        }
        val first = page(1)
        if (first.items.isNotEmpty()) extensionOf(source)?.let { checksAsked.remove(it.path) }
        return if (first.items.isEmpty()) null else Pager(scope, first, ::page)
    }

    fun known(t: Title) = known[t.key]

    /** [t]'s page asked for before it is opened; one that fails is asked for again, and says why, as it opens. */
    suspend fun readyPage(t: Title) { if (prefs.early) try { details(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { } }

    suspend fun details(t: Title): Details = known[t.key] ?: try {
        // A poster given as its wide picture isn't one: its real one is looked for, as where a source gives none.
        shared(t).let { if (Shapes.poster(it.background)) it.copy(background = null) else it }.also {
            known[t.key] = it
            shelveSeen(t, it)
            noteEpisodes(t, it)
            coverAgain(t, it.title)
            if (known.size > 20) known.remove(known.keys.first())
            arriving.remove(t.key)?.complete(it)
        }
    } catch (e: Throwable) { arriving.remove(t.key)?.complete(null); throw e }
    /** [t]'s details to tell it by, without its page being opened: not kept, nor its episodes noted. */
    suspend fun glance(t: Title): Details = known[t.key] ?: shared(t)
    /** Those asked for by whoever waits on them ([detailsHere]), without asking the source again. */
    private val arriving = HashMap<String, CompletableDeferred<Details?>>()
    /** [t]'s details once its page has them: none if they couldn't be had, or don't come within a minute. */
    private suspend fun detailsHere(t: Title): Details? = known[t.key] ?: withTimeoutOrNull(60_000) { arriving.getOrPut(t.key) { CompletableDeferred() }.await() }

    /** The models that translate on this device ([Prefs.translator] "device"). */
    val models = Models(this, platform, scope)
    val downloads = Downloads(this, platform, scope)
    /** Videos already on this device, in their folders (Downloads › On device): never synced, nor in Keep watching. */
    val deviceVideos = DeviceVideos(this, platform, scope)
    /** The person's own ebooks and the music on this device; and the way their files go from device to device. */
    val ownBooks = OwnBooks(this, platform, scope)
    /** The person's own files for mpv (Settings › Player › Your mpv files). */
    val ownMpv = OwnMpv(this, platform)
    /** What was listened to, and when: Statistics. */
    val plays = Plays(this, platform)
    val playsImport by lazy { PlaysImport(this) }
    private val sourceBooks = SourceBooks(platform)
    val ownSongs = OwnSongs(this, platform, scope)
    val nearby = Nearby(this, platform, scope)
    fun forgetKnown(key: String) { known.remove(key); chapterText.keys.removeAll { it.startsWith(OWN_BOOKS) } }
    val selfUpdate = Updates(this, platform, scope)
    /**
     * A TV running uncompiled, installed by hand ([Platform.uncompiled]): Make Streamlah faster offered ([FasterBanner]), once a version
     * after Not now. Looked at a while after it starts, once Android's profile installer has done its part.
     */
    var slowHere by mutableStateOf(false); private set
    init { if (platform.isTv) scope.launch { kotlinx.coroutines.delay(15_000); lookIfSlow() } }
    internal suspend fun lookIfSlow() { slowHere = platform.isTv && platform.read(FASTER_ASKED)?.trim() != APP_VERSION && platform.uncompiled() }
    fun makeFaster() { slowHere = false; platform.compileHere() }
    fun fasterNotNow() { slowHere = false; scope.launch { platform.write(FASTER_ASKED, APP_VERSION) } }
    val explore = Explore(platform, scope) { saved.keys.tmdb }.also { x -> x.adult = { adult }; x.dnsOff = { platform.hasDns && netPrefs.dns == Resolver.Off }; x.catalogs.trackers = trackers }
    /** For you: what the profile in use may like next (ForYou.kt). */
    val forYou = ForYou(this)
    val trailers = Trailers(platform)
    /** Its streams just found, for the player to begin with. */
    private var trailerJust: Triple<String, Long, Streams>? = null
    /**
     * [t]'s trailer, to play here: IMDb's by the IMDb id it has or is found to have (as for skip times); the source's own;
     * TMDB's or AniList's; Cinemeta's; else what YouTube finds for its name. The first that has a video that plays without
     * signing in. A YouTube video that plays only on YouTube's own page is given as [TrailerFound.page].
     */
    suspend fun trailer(t: Title, d: Details?, guess: Deferred<String?>? = null): TrailerFound {
        val film = t.isFilm || d != null && d.episodes.isEmpty() && d.movieData != null
        // Said to be a show, but without episodes (a new one Cinemeta knows nothing of yet): either. TMDB numbers films and shows apart, so its number alone doesn't say which title.
        val either = film && !t.isFilm && t.type != null
        val anime = t.type == "Anime" || t.type == "OVA" || t.type == "AnimeMovie" || t.source == ANILIST
        var page: String? = null
        suspend fun tryIt(data: String?): TrailerFound? {
            if (data == null) return null
            // IMDb's videos play: its addresses are asked for when it is played, not to show that there is one.
            if (data.startsWith("imdb:")) { keepTrailer(t, data); return TrailerFound(data, null, null) }
            val got = try { trailers.streams(data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
            if (got.links.isEmpty()) { if (data.startsWith("yt:") && page == null) page = "https://www.youtube.com/watch?v=" + data.removePrefix("yt:"); return null }
            keepTrailer(t, data); trailerJust = Triple(data, platform.now(), got)
            return TrailerFound(data, got, null, platform.now())
        }
        fun yt(url: String?) = url?.let { youTubeId(it) }?.let { "yt:$it" }
        suspend fun quietly(f: suspend () -> String?): String? = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val imdb = d?.ids?.get("imdb")?.takeIf { it.startsWith("tt") } ?: guess?.let { quietly { it.await() } } ?: quietly { if (t.explored && d == null) null else idsOf(t, d, film)["imdb"] }
            // Anime known by its MyAnimeList id isn't matched for skip times; its name is, for this.
            ?: if (anime && prefs.matchNames) quietly { surely(t.name, t.year ?: d?.title?.year, film, matches(lookupName(t.name), film))?.imdb } else null
        imdb?.let { i -> tryIt(quietly { trailers.imdbVideo(i) }?.let { "imdb:$it" }) }?.let { return it }
        for (own in d?.trailers.orEmpty()) tryIt(yt(own) ?: own.takeIf { it.startsWith("http") && youTubeId(it) == null })?.let { return it }
        tryIt(yt(explore.about(t)?.trailer))?.let { return it }
        val tmdb = d?.ids?.get("tmdb") ?: t.url.substringAfter('/').takeIf { t.source == TMDB }
        if (tmdb != null && t.source != TMDB && !either) tryIt(yt(quietly { explore.youTubeOf(tmdb, film) }))?.let { return it }
        val mal = d?.ids?.get("mal"); val anilist = d?.ids?.get("anilist") ?: t.url.takeIf { t.source == ANILIST }
        if ((mal != null || anilist != null) && t.source != ANILIST) tryIt(yt(quietly { explore.animeTrailer(anilist, mal) }))?.let { return it }
        if (imdb != null) tryIt(yt(quietly { cinemetaTrailer(imdb, film, either, listOfNotNull(d?.title?.name, t.name, t.full)) }))?.let { return it }
        for (id in several(listOf(d?.title?.name, t.name, t.full)) { trailers.youTubeSearch(it, t.year ?: d?.title?.year, anime) }) tryIt("yt:$id")?.let { return it }
        return TrailerFound(null, null, page)
    }
    /**
     * [t]'s trailer dubbed into [lang] ([languagesOf]' name), not the language it was made in (issue 37): TMDB's in that language; what YouTube finds
     * for its name and the language; else, where clips are wanted ([TrailerLook.clips]), TMDB's or YouTube's scene of it so. None where it was
     * made in [lang] (its own trailer is then in it already), nor where none is found; one that only YouTube's page plays is given so ([TrailerFound.outside]). [clip]: a scene alone, to choose beside its trailer (issue 53).
     */
    suspend fun dubbedTrailer(t: Title, d: Details?, lang: String, clip: Boolean = false): TrailerFound {
        val none = TrailerFound(null, null, null)
        val codes = languagesOf[lang] ?: return none
        val film = t.isFilm || d != null && d.episodes.isEmpty() && d.movieData != null
        // Said to be a show, but without episodes (a new one Cinemeta knows nothing of yet): either. TMDB numbers films and shows apart, so its number alone doesn't say which title.
        val either = film && !t.isFilm && t.type != null
        val anime = t.type == "Anime" || t.type == "OVA" || t.type == "AnimeMovie" || t.source == ANILIST
        suspend fun <T> quietly(f: suspend () -> T?): T? = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val alone = clip
        // The first found that doesn't play here: on YouTube's own page (issue 53: nearly every one).
        var page: String? = null
        suspend fun tryIt(data: String?, clip: Boolean): TrailerFound? {
            if (data == null) return null
            val got = try { trailers.streams(data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
            if (got.links.isEmpty()) { if (page == null) page = "https://www.youtube.com/watch?v=" + data.removePrefix("yt:"); return null }
            keepTrailer(t, data, lang, clip, alone); trailerJust = Triple(data, platform.now(), got)
            return TrailerFound(data, got, null, platform.now(), lang, clip)
        }
        fun yt(url: String?) = url?.let { youTubeId(it) }?.let { "yt:$it" }
        val ref = t.url.takeIf { t.source == TMDB } ?: d?.ids?.get("tmdb")?.takeIf { !either }?.let { (if (film) "movie/" else "tv/") + it }
            ?: (d?.ids?.get("imdb") ?: quietly { if (t.explored && d == null) null else idsOf(t, d, film)["imdb"] })?.let { quietly { explore.tmdbOfImdb(it) } }
        val tmdb = ref?.let { quietly { explore.dubbedOf(it, codes.first()) } }
        // Made in that language: its own trailer is what is wanted.
        val own = tmdb?.original ?: if (anime) "ja" else null
        if (own != null && own in codes) return none
        // TMDB's own name for it, where it is known there: a source's may have its year and more in it, or be another of its names.
        val names = listOf(tmdb?.name, d?.title?.name, t.name, t.full); val year = t.year ?: d?.title?.year
        fun outside(clip: Boolean) = page?.let { TrailerFound(null, null, it, lang = lang, clip = clip) }
        if (!alone) {
            tryIt(yt(tmdb?.trailer), false)?.let { return it }
            for (id in several(names) { trailers.youTubeDubbed(it, year, lang, false) }) tryIt("yt:$id", false)?.let { return it }
            outside(false)?.let { return it }
        }
        if (!prefs.trailer.clips) return none
        tryIt(yt(tmdb?.clip), true)?.let { return it }
        for (id in several(names) { trailers.youTubeDubbed(it, year, lang, true) }) tryIt("yt:$id", true)?.let { return it }
        return outside(true) ?: none
    }
    /** The first two of what a search finds (one that won't play here gives way to the next), by the first of [names] that finds any: a page's name may be another of a title's ("Show Business", Tantara's on Cinemeta). */
    private suspend fun several(names: List<String?>, f: suspend (String) -> List<String>): List<String> {
        for (n in names.filterNotNull().distinctBy { trailerNames(it) }) try { f(n).take(2).takeIf { it.isNotEmpty() }?.let { return it } } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
        return emptyList()
    }
    /** [t]'s trailer and clip in [trailerLanguage] that only YouTube's page plays, where one in it is wanted: none where its dubbed trailer plays here. */
    suspend fun trailersOutside(t: Title, d: Details?): List<TrailerFound> {
        val lang = trailerLanguage()?.takeIf { prefs.trailer.dubbed } ?: return emptyList()
        val dub = trailerSoon(t, d, lang).await().takeIf { it.outside } ?: return emptyList()
        return listOfNotNull(dub, if (!dub.clip && prefs.trailer.clips) trailerSoon(t, d, lang, clip = true).await().takeIf { it.any } else null)
    }
    /** The language a title's trailer may be dubbed into: the first sound language set (Settings, Player, Sound), as [languagesOf] names it. */
    fun trailerLanguage(): String? = soundLanguages(prefs).firstOrNull()?.let(::languageOf)
    /** [t]'s trailer as the person wants it: in [trailerLanguage] where one is found and wanted ([TrailerLook.dubbed]), else its own. */
    suspend fun trailerChosen(t: Title, d: Details?): TrailerFound {
        val lang = trailerLanguage()
        if (lang != null && prefs.trailer.dubbed) trailerSoon(t, d, lang).await().takeIf { it.data != null }?.let { return it }
        return trailerSoon(t, d).await()
    }
    /** [trailer] (and [dubbedTrailer] into a language), looked for once a title while the app is open, by its page's button and its picture alike. */
    internal val trailerLooks = HashMap<String, Deferred<TrailerFound>>()
    /**
     * Begun as the page opens, before its details are there: one found before (kept on the device) at once; else its name is
     * matched on IMDb while the source is still asked, and the rest once the page has the details. [lang]: dubbed into that language ([dubbedTrailer]), or with [clip] a scene so.
     */
    fun trailerSoon(t: Title, d: Details? = null, lang: String? = null, clip: Boolean = false): Deferred<TrailerFound> = run { if (d != null) arriving.remove(t.key)?.complete(d) }.let { trailerLooks.getOrPut(keptAs(t, lang, clip)) {
        scope.async {
            try {
                trailersKept.await()[keptAs(t, lang, clip)]?.takeIf { !it.startsWith(OLD_CLIP) }?.let { return@async TrailerFound(it.removePrefix(CLIP), null, null, lang = lang, clip = it.startsWith(CLIP)) }
                if (lang != null) return@async shownHere(dubbedTrailer(t, d ?: detailsHere(t), lang, clip))
                val film = t.isFilm
                val guess = if (d == null && !t.explored && prefs.matchNames) async { try { surely(t.name, t.year, film, matches(lookupName(t.name), film))?.imdb } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } else null
                shownHere(trailer(t, d ?: detailsHere(t), guess))
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { TrailerFound(null, null, null) }
        }
    } }
    /** [f] with whether YouTube's player may show it in the app ([TrailerFound.embeds]), where it is one only YouTube plays. */
    private suspend fun shownHere(f: TrailerFound): TrailerFound =
        if (f.outside && platform.playsTube && f.page?.let { youTubeId(it) }?.let { trailers.embeds(it) } == true) TrailerFound(null, null, f.page, f.at, f.lang, f.clip, embeds = true) else f
    /** What a trailer is kept by: the title, the language it is dubbed into, and whether it is a scene looked for beside its trailer. */
    private fun keptAs(t: Title, lang: String?, alone: Boolean = false) = if (lang == null) t.key else if (alone) "${t.key}|$lang|clip" else "${t.key}|$lang"
    /** Trailers found, by title: the latest 400, on the device (not synced: found again anywhere). */
    private val trailersKept: Deferred<LinkedHashMap<String, String>> = scope.async {
        LinkedHashMap(withContext(Dispatchers.Default) { platform.read("trailers.json")?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } }.orEmpty())
    }
    private fun keepTrailer(t: Title, data: String, lang: String? = null, clip: Boolean = false, alone: Boolean = false) {
        // Not what is looked at in a private space.
        if (space != null) return
        val key = keptAs(t, lang, alone); val kept = if (clip) CLIP + data else data
        scope.launch {
            val all = trailersKept.await()
            if (all[key] == kept) return@launch
            all.remove(key); all[key] = kept
            while (all.size > 400) all.remove(all.keys.first())
            val text = json.encodeToString(all.toMap())
            withContext(Dispatchers.Default) { runCatching { platform.write("trailers.json", text) } }
        }
    }
    /** What [t]'s trailer plays now: as found, else asked again once that is a while ago (its addresses age). */
    suspend fun trailerStreams(t: Title, d: Details?): Streams? = trailerStreams(trailerSoon(t, d).await())
    suspend fun trailerStreams(f: TrailerFound): Streams? {
        val data = f.data ?: return null
        return f.streams?.takeIf { platform.now() - f.at < 120_000 } ?: trailers.streams(data)
    }
    /**
     * The YouTube trailer Cinemeta names for an IMDb id. Asked as the other kind too, as a source may have a film for a show; but then, and
     * where it may be [either], only one of [names]: asked for a show as a film, it answers with TMDB's film of the same number (Scottish Mussel for Chasing Shadows, both 346145).
     */
    private suspend fun cinemetaTrailer(imdb: String, film: Boolean, either: Boolean, names: List<String>): String? {
        for (kind in if (film) listOf("movie", "series") else listOf("series", "movie")) {
            val m = runCatching { Json.parseToJsonElement(platform.fetch("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json")).jsonObject["meta"] as? JsonObject }.getOrNull() ?: continue
            if ((either || (kind == "movie") != film) && names.none { com.streamlah.sameName(it, (m["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()) }) continue
            val id = (m["trailerStreams"] as? JsonArray)?.firstNotNullOfOrNull { ((it as? JsonObject)?.get("ytId") as? JsonPrimitive)?.contentOrNull }
                ?: (m["trailers"] as? JsonArray)?.firstNotNullOfOrNull { ((it as? JsonObject)?.get("source") as? JsonPrimitive)?.contentOrNull }
            if (id != null) return "https://www.youtube.com/watch?v=$id"
        }
        return null
    }
    val torrents = Torrents(platform, { saved.keys }, { prefs.torrents })
    /**
     * Torrents a source gave that this device can't play (no debrid key, peers off), by what they play: left out of the
     * list, but told of there (and when they were all it gave), so that they aren't thought missing.
     */
    val leftOut = mutableStateMapOf<String, Set<String>>()
    private fun leftOut(data: String, urls: Collection<String>) {
        if (urls.isEmpty()) return
        if (leftOut.size > 40 && data !in leftOut) leftOut.clear()
        leftOut[data] = leftOut[data].orEmpty() + urls
    }
    /** YouTube videos the add-ons gave (Streailer's trailers), by what they were asked for: in the list of streams, but never played in the title's place. */
    val tubes = mutableStateMapOf<String, List<TubeStream>>()
    private fun tubes(data: String, all: List<TubeStream>) {
        if (all.isEmpty()) return
        if (tubes.size > 40 && data !in tubes) tubes.clear()
        tubes[data] = (tubes[data].orEmpty() + all).distinctBy { it.id }
    }
    /** Where the add-ons gave nothing but videos on YouTube: that, and where they are. */
    fun onlyTubes(data: String): String? = tubes[data]?.takeIf { it.isNotEmpty() }?.let { l ->
        tr("{1} only gave a video on YouTube, a trailer most likely. It is under Choose the stream.", l.map { it.from }.distinct().joinToString(", ")) }
    /** How many of [data]'s torrents were left out, where they still can't play here. */
    fun leftOutOf(data: String) = if (torrents.can) 0 else leftOut[data]?.size ?: 0
    /** Where a source gave nothing but torrents that can't play here: that, and how they would. */
    fun onlyTorrents(data: String): String? = leftOutOf(data).takeIf { it > 0 }?.let { n ->
        if (platform.torrents) tr("This source only gave torrents ({1}). Turn torrents on, or add a debrid service, in Settings under Services and keys.", n)
        else tr("This source only gave torrents ({1}). Add a debrid service in Settings, under Services and keys.", n)
    }
    /** Why [leftOut]'s torrents aren't listed, and how they would be. */
    fun leftOutWhy() = if (platform.torrents) tr("Torrents play through a debrid service, or with peers once that is on: both under Settings, Services and keys.") else tr("This device plays torrents only through a debrid service")
    /** The sources as this person is likely to want them: the one in use, then those watched lately. */
    fun order(): Map<String, Int> = (listOfNotNull(current?.id) + saved.history.map { it.title.source } + sources.map { it.id }).distinct().withIndex().associate { it.value to it.index }
    /**
     * [t]'s details as [loadDetails] has them, one asking at a time: who asks while it is asked waits on the same answer.
     * Some sources refuse a title asked twice at once (Mihon's BatCave: "getMangaUpdate must not be called concurrently
     * for same manga"), as its page, the banner, the reader and [checkNew] may. The asking goes on should one stop waiting.
     */
    private suspend fun shared(t: Title): Details {
        val job = detailsLock.withLock {
            // Its failure is given to those waiting, not to [scope] (which a failed child would end).
            detailsAsked[t.key]?.takeIf { it.isActive } ?: scope.async {
                try { runCatching { loadDetails(t) } } finally { withContext(NonCancellable) { detailsLock.withLock { detailsAsked.remove(t.key) } } }
            }.also { detailsAsked[t.key] = it }
        }
        return job.await().getOrThrow()
    }
    private val detailsLock = Mutex()
    private val detailsAsked = HashMap<String, Deferred<Result<Details>>>()
    private suspend fun loadDetails(t: Title): Details {
        if (t.explored) return explore.details(t)
        if (t.source == DIRECT) return Details(t, null, null, emptyList(), null, directData(t.url, null), emptyList(), emptyList())
        if (t.source == OWN_BOOKS) return ownBooks.details(t)
        if (t.source == LIVE) return Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList())
        if (t.source == TRAILER) return Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList())
        val source = source(t.source) ?: throw missing(t)
        if (source.addon != null) return addonDetails(t)
        if (source.server != null) return library.shelf(source).details(t)
        if (source.sky) {
            val value = sky.call(skyOf(source), "load", listOf(t.url), 45_000)
            SkyParts.ready(value).forEach { (k, v) -> skyReady[source.id + "|" + k] = v }
            return SkyParts.details(value, t, source)
        }
        if (source.novel) return NovelParts.details(novels.call(skyOf(source), "novel", JsonArray(listOf(JsonPrimitive(t.url))), 90_000), t, source)
        if (source.myo) return MangayomiParts.details(myoCall(source, "detail", listOf(JsonPrimitive(t.url), JsonPrimitive(t.name)), 90_000), t, source)
        if (source.vega) {
            val i = skyOf(source)
            val value = vega.call(i, "meta", JsonArray(listOf(JsonPrimitive(t.url))), 60_000)
            // Each season's (or size's) episodes, a few at a time; one that fails is left out.
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            val episodes = coroutineScope { VegaParts.episodeLinks(value).map { l -> async { gate.withPermit { runCatching { l to (vega.call(i, "episodes", JsonArray(listOf(JsonPrimitive(l))), 60_000) as? JsonArray) }.getOrNull() } } }.awaitAll() }
                .mapNotNull { p -> p?.second?.let { p.first to it } }.toMap()
            return VegaParts.details(value, episodes, t, source)
        }
        if (source.manga != null) {
            ensure(source)
            val o = mangaCall("details") { put("source", source.manga); put("url", t.url); put("title", t.name); t.memo?.let { put("memo", it) } }.jsonObject
            return if (source.anime) MangaParts.animeDetails(t, o, source) else MangaParts.details(t, o, source)
        }
        val path = ensure(source)
        return withContext(Dispatchers.Default) {
            val asked = platform.now()
            val o = call("load") { put("provider", source.name); put("plugin", path); put("url", t.url) }
            // A slow one is told in the log, with no title's name.
            (platform.now() - asked).let { if (it >= 3000) noteExtension("${source.name}: a title's page took ${it / 1000}.${it % 1000 / 100} s") }
            Details(
                t.copy(name = o.str("name") ?: t.name, poster = o.str("posterUrl") ?: t.poster, posterHeaders = o.map("posterHeaders") ?: t.posterHeaders,
                    year = o.int("year") ?: t.year, score = o.num("score") ?: t.score, type = o.str("type") ?: t.type),
                o.str("plot"), o.str("backgroundPosterUrl"), o.strings("tags"), o.int("duration"), o.str("dataUrl"),
                o.arr("episodes").map { it.jsonObject }.mapNotNull { e ->
                    Episode(e.str("name"), e.int("season"), e.int("episode"), e.str("data") ?: return@mapNotNull null, e.str("posterUrl"), e.str("description"), e.str("dub")?.takeIf { it != "None" })
                },
                o.arr("recommendations").mapNotNull { title(it.jsonObject, source) }.distinctBy { it.url },
                o.arr("actors").mapNotNull { it as? JsonObject }.mapNotNull { a ->
                    Person(a.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null, a.str("image")?.takeIf { it.startsWith("http") }, a.str("roleString")?.takeIf { it.isNotBlank() } ?: (a["voiceActor"] as? JsonObject)?.str("name")?.let { tr("Voice: {1}", it) } ?: a.str("role"),
                        voice = (a["voiceActor"] as? JsonObject)?.str("name")?.trim()?.takeIf { it.isNotEmpty() })
                }.distinctBy { it.name }.take(30),
                o.str("showStatus"), o["nextAiring"] is JsonObject, o.map("syncIds").orEmpty(),
                o.str("contentRating")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 12 }, o.str("logoUrl")?.takeIf { it.startsWith("http") },
                o.arr("trailers").mapNotNull { (it as? JsonObject)?.str("url")?.takeIf { u -> u.startsWith("http") } }.distinct(),
            )
        }
    }

    /** Why a title can't be opened here: its source isn't installed, or is a media server this device doesn't have (Keep watching from another). */
    private fun missing(t: Title) = EngineError(if (t.source.startsWith("$SERVER_PLUGIN/")) t.source.substringAfter('/').let { name ->
        // A website's titles are its pages, on an address with its name in it (kubb's on kubb.tv); a media server's are ids.
        if (t.url.startsWith(TvBox.SCHEME) || hostIn(t.url)?.lowercase()?.contains(name.lowercase().removePrefix("www.")) == true) tr("{1} is no longer one of your websites. Add it again in Extensions, Websites", name)
        else tr("{1} is one of your media servers. Add it on this device in Settings, Media servers", name)
    } else if (goneMihonId(t.source)?.let { cameFrom(it) } == CameFrom.Other) tr("It came from {1}, a source of another app that Streamlah can't open. It stays in your library", goneMihonName(t.source))
    else tr("Its source is not installed"))

    /** Links asked for before Play is pressed; what they found so far, and who hears the rest as it comes. Main thread. */
    private class Early(val key: String, val at: Long) {
        lateinit var job: Deferred<Streams?>
        val links = mutableListOf<Stream>(); val subtitles = mutableListOf<Subtitle>()
        val hearing = mutableListOf<(Stream?, Subtitle?) -> Unit>()
        /** When the first that plays at once was found; 0 while none is. */
        var playsAt = 0L
        /** Still looking, or it found something. */
        val gives get() = !job.isCompleted || links.isNotEmpty() || !job.isCancelled && job.getCompleted()?.links?.isNotEmpty() == true
        fun heard(l: Stream?, s: Subtitle?, now: Long) { l?.let { links += it; if (playsAt == 0L && playsAtOnce(it)) playsAt = now }; s?.let { subtitles += it }; hearing.toList().forEach { it(l, s) } }
    }
    private var early: Early? = null
    /**
     * Whether pages look ahead for small things (a logo, a wide picture, a title's details): not where memory is short, where it slowed
     * what is drawn. Streams, which run extensions' scripts, by [streamsEarly].
     */
    val earlyOnPages get() = !platform.lowMemory
    /**
     * Whether Home and a title's page ask for streams before Play. Not on a TV: tried there in 1.5.1, a source's scripts took two or three
     * cores while a remote went along Home (11 to 24 s of processor time in 26 presses, half a second without; Deco, Discord, went back to 1.5.0).
     */
    val streamsEarly get() = earlyOnPages && !platform.isTv
    val earlyAfterMs get() = if (platform.isTv) 2_000L else 900L
    /**
     * Asks for the streams of what will likely be played next. One at a time: what was asked before is let go. [onPage]: for
     * a title's page only looked at, which a TV or a device short of memory leaves until Play (the next episode is asked for still).
     */
    fun prepare(t: Title, data: String, onPage: Boolean = false) {
        if (!prefs.early || t.read || downloads.local(t, data) != null) return
        if (onPage && !streamsEarly) return
        letHomeGo(t.source + "|" + data)
        // The add-ons, and the best few scrapers.
        if (source(t.source)?.addon != null) { early?.job?.cancel(); early = null; askAhead(data); askScrapersAhead(t, data); return }
        val key = t.source + "|" + data
        if (early?.let { it.key == key && platform.now() - it.at < 150_000 } == true || homeHeld(key) != null) return
        early?.job?.cancel(); addonsAhead?.cancel(); addonsAhead = null; scrapersAhead?.job?.cancel(); scrapersAhead = null
        early = ask(key, t, data)
    }
    private fun ask(key: String, t: Title, data: String) = Early(key, platform.now()).also { e ->
        e.job = scope.async { try { find(t, data, heard = { l, s -> e.heard(l, s, platform.now()) }) } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } }
    }
    /** Streams found for what Home's Keep watching goes on with ([readyNext]), by source and episode: kept [HOME_LINKS_MS], a title's page and another title's search leaving them. Main thread. */
    private val atHome = LinkedHashMap<String, Early>()
    private fun homeHeld(key: String) = atHome[key]?.takeIf { platform.now() - it.at < HOME_LINKS_MS && it.gives }
    /** Something else is wanted now: Home's own that are still looking are let go, but [key]'s; what is found stays. */
    private fun letHomeGo(key: String) { atHome.values.filter { it.key != key && !it.job.isCompleted }.forEach { it.job.cancel(); atHome.remove(it.key) } }
    /**
     * [t]'s page opens: streams still being looked for early for other titles are let go, as they hold up its details (an iPhone runs
     * extensions without compiling them, where one search is a minute of its processor). What is found stays.
     */
    fun opensPage(t: Title) {
        val key = t.source + "|" + progress(t)?.data
        letHomeGo(key)
        early?.takeIf { it.key != key && !it.job.isCompleted }?.let { it.job.cancel(); early = null }
    }
    /** What was asked for early for [key], while fresh. */
    private fun askedEarly(key: String) = early?.takeIf { it.key == key && platform.now() - it.at < 180_000 } ?: homeHeld(key)
    /**
     * Home is looked at: the streams of the first titles of its Keep watching are found out of sight, one title after the other, so
     * that one pressed starts at once (the owner's ANTM on an iPhone looked for its streams each time the app had been closed). One on
     * mobile data. Not one whose kept link still plays ([lastLink]), nor what is read, downloaded, live or on the person's own servers
     * and websites (a website's is a page opened out of sight); nothing in a private space, in a party, on a TV, or where memory is short ([streamsEarly]).
     */
    suspend fun readyNext(media: Media = prefs.mediaNow) {
        if (!prefs.early || !streamsEarly || space != null || spaceComing || party.active) return
        atHome.values.filter { it.job.isCompleted && homeHeld(it.key) == null }.forEach { atHome.remove(it.key) }
        var addon = false
        for (p in watchingIn(media, false).filter { (p, from) -> from == null && !p.caughtUp && !p.title.read && !p.unplaced }.take(if (platform.countsData) 1 else 2).map { it.first }) {
            val t = p.title; val from = source(t.source) ?: continue; val key = t.source + "|" + p.data
            if (t.source == DIRECT || t.source == LIVE || t.trailer || t.onDevice || t.type == "Live" || from.server != null || downloads.local(t, p.data) != null) continue
            if (askedEarly(key) == null && lastLink(t, p.data) != null) continue
            // The add-ons alone, one title's: they answer in a moment, where scrapers each run a script.
            if (from.addon != null) { if (!addon && addonsAhead?.let { platform.now() - it.at < 150_000 } != true) askAhead(p.data); addon = true; continue }
            val e = askedEarly(key) ?: ask(key, t, p.data).also { atHome[key] = it }
            e.job.join()
        }
    }
    /** How long others are given once one that plays is found: longer where the person chose languages, qualities, sources or words to go by, or picks for themselves. */
    private val grace get() = if (prefs.audio == null && !prefs.chooseStream && mineOf(prefs) == null && wantedOf(prefs, platform) == null) STREAM_GRACE_ANY else STREAM_GRACE
    /** Links age: ones asked for a while ago, or tried once, are asked for anew. */
    suspend fun streams(t: Title, data: String): Streams {
        val key = t.source + "|" + data
        letHomeGo(key)
        downloads.localToPlay(t, data)?.let { return it }
        val e = askedEarly(key)
        if (e != null) {
            if (early === e) early = null
            atHome.remove(key)
            soonest(e, t, data)?.let { return it }
        }
        // Where the source found nothing, its page on the site may still play the episode: looked in, out of sight.
        // What add-ons asked ahead had nothing of is asked for once more (not beside scrapers, which would all run again).
        val ahead = source(t.source)?.addon != null && aheadFor(data) != null && nuvioFor(data.substringBefore('|')).isEmpty()
        val soon = if (!ahead) null else try { find(t, data, quick = true).takeIf { it.links.isNotEmpty() } } catch (x: CancellationException) { throw x } catch (_: Throwable) { null }
        val got = soon ?: try { find(t, data, quick = true) } catch (x: CancellationException) { throw x } catch (x: Throwable) { return websites.onPage(t, data, source(t.source)) ?: throw x }
        if (got.links.isEmpty()) websites.onPage(t, data, source(t.source))?.let { return it }
        return got
    }
    /**
     * What was asked for early, to play: from the first that plays at once, as when it is asked for at Play ([soonest]), the rest
     * joining as they come. Waiting for the whole search, a CloudStream source's 30 s and more, made Play slower for having been
     * asked early (the owner: CloudStream has its links sooner). Null where it failed or found nothing.
     */
    private suspend fun soonest(e: Early, t: Title, data: String): Streams? {
        val want = wantedPick(t)?.takeIf { it.from == null }?.stream()
        fun wanted() = want != null && e.links.any { sameAs(listOf(it), want) == 0 }
        val came = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val hears: (Stream?, Subtitle?) -> Unit = { _, _ -> came.trySend(Unit) }
        val began = platform.now()
        e.hearing += hears
        try {
            while (!e.job.isCompleted) {
                val now = platform.now()
                val until = when {
                    wanted() -> 0L
                    want != null && now - began < FAVOURED_WAIT -> began + FAVOURED_WAIT
                    e.playsAt != 0L -> e.playsAt + grace
                    else -> now + 60_000
                }
                if (until <= now) break
                withTimeoutOrNull(until - now) { kotlinx.coroutines.selects.select<Unit> { e.job.onJoin { }; came.onReceive { } } }
            }
        } catch (x: CancellationException) { e.job.cancel(); throw x } finally { e.hearing -= hears }
        if (want != null && e.links.isNotEmpty()) pickCame(t, wanted())
        if (e.job.isCompleted) return (try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null })?.takeIf { it.links.isNotEmpty() }
        // It plays from these; the rest join the list as they are found.
        stopScrapers()
        val first = Streams(e.links.distinctBy { it.url }, e.subtitles.distinctBy { it.url }, more = true)
        val known = first.links.map { it.url }.toMutableSet(); val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>()
        fun send(more: Boolean = true) { lateScrapers = data to Streams(late.toList(), lateSubs.distinctBy { it.url }, more) }
        val after: (Stream?, Subtitle?) -> Unit = { l, sub -> if (l != null && known.add(l.url)) { late += l; send() }; if (sub != null) { lateSubs += sub; send() } }
        e.hearing += after
        lateAsking = tr("Still finding streams")
        scraping = scope.launch {
            try { e.job.await()?.let { w -> late += w.links.filter { known.add(it.url) }; lateSubs += w.subtitles; send(w.more) } }
            finally { e.hearing -= after; if (!e.job.isCompleted) e.job.cancel(); if (scraping === coroutineContext[Job]) { scraping = null; lateAsking = null } }
        }
        return first
    }
    /** Which sources found streams for others' titles, and which played: those that do are asked first. */
    val worked = Worked(platform, scope)
    /**
     * The installed sources, searched for the same title and episode: a few at a time, those that found streams for others
     * before (of this kind of title) first, then those of the same language. Each one's streams are given to [heard] as it
     * answers (on the caller's thread), until all have or two minutes have passed; all of them at the end.
     */
    suspend fun elsewhere(t: Title, d: Details?, e: Episode, film: Boolean, heard: (Source, Streams) -> Unit = { _, _ -> }): Streams = coroutineScope {
        // A trailer is the title's, not one to look for in the sources; nor a live channel, whose name another source has for something
        // else altogether (a channel of its own, a film), as a user found a failed channel playing another's.
        if (t.trailer || t.source == LIVE || t.type == "Live") return@coroutineScope Streams(emptyList(), emptyList())
        val from = source(t.source)
        val names = listOfNotNull(t.name, d?.title?.name, found(t)?.name).distinct()
        val year = t.year ?: d?.title?.year
        val kind = kindOf(t.type ?: d?.title?.type)
        // Those that failed lately as they were used or checked are left out a day: most of a search's waiting was theirs.
        readChecks()
        val them = sources.filter { it.addon == null && it.manga == null && !it.novel && !it.myo && it.id != t.source && !resting(it.id) && mayHave(it, film) }
        val score = worked.scores(them.map { it.id }, kind)
        // Those the person put in Watch on's order first, in it; then those that found streams before, those of the same language.
        val put = prefs.orders.first.withIndex().associate { it.value.id to it.index }
        // Before them all, those put first in what plays (Player → Streams).
        val all = them.withIndex().sortedWith(compareBy({ put[it.value.id] ?: Int.MAX_VALUE }, { prefs.watchOrder.indexOf(it.value.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { -(score[it.value.id] ?: 0.0) }, { if (it.value.lang == from?.lang) 0 else 1 }, { it.index }))
            .map { it.value }.take(if (platform.lowMemory) 10 else 24)
        if (all.isEmpty()) return@coroutineScope Streams(emptyList(), emptyList())
        noteExtension("${from?.name ?: "A source"}: ${all.size} other sources are asked for one of its titles")
        askingSome = sources.any { s -> s.addon == null && s.manga == null && !s.novel && !s.myo && s.id != t.source && all.none { it.id == s.id } }
        val room = kotlinx.coroutines.sync.Semaphore(sourcesAtOnce)
        val found = kotlinx.coroutines.channels.Channel<Pair<Source, Streams?>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val runs = all.map { s -> launch(Dispatchers.Default) {
            room.acquire()
            val got = try { lookIn(s, names, year, film, e, kind) } finally { room.release() }
            found.send(s to got)
        } }
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); var left = runs.size; val start = platform.now()
        // What the others find waits for those put first, together at most [FAVOURED_WAIT]; then it is told, theirs before the rest.
        val first = all.map { it.id }.filter { it in put }; val settled = HashSet<String>(); val waiting = ArrayList<Pair<Source, Streams>>(); var open = first.isEmpty()
        fun decided(late: Boolean): Boolean = late || first.firstOrNull { k -> k !in settled || waiting.any { it.first.id == k } }.let { k -> k == null || k in settled }
        fun tell(late: Boolean = false) { if (!open && decided(late)) { open = true; waiting.sortedBy { put[it.first.id] ?: Int.MAX_VALUE }.forEach { heard(it.first, it.second) }; waiting.clear() } }
        try {
            while (left > 0) {
                tell(platform.now() - start >= FAVOURED_WAIT)
                asking = tr("Looking in your other sources, {1} of {2}", runs.size - left, runs.size)
                val got = withTimeoutOrNull(((if (open) 120_000L else FAVOURED_WAIT) - (platform.now() - start)).coerceAtLeast(1)) { found.receive() } ?: if (open) break else { tell(true); continue }
                left--; settled += got.first.id
                got.second?.let { links += it.links; subs += it.subtitles; if (open) heard(got.first, it) else waiting += got.first to it }
            }
            tell(true)
        } finally { runs.forEach { it.cancel() }; asking = null; askingSome = false }
        Streams(links.distinctBy { it.url }, subs.distinctBy { it.url })
    }
    /** How long one of the other sources is given to find the title and its streams. */
    internal var lookInMs = 22_000L
    /**
     * [s]'s streams for the same title and episode, found by name ([names], [year]); null where it has none (in [lookInMs]). Those
     * it told of by then are its answer though it hasn't finished: JustPlay (Telegram) tells its links within 3 s, but ends only when
     * the slowest of its sites gives up, a dead one after 30 s or more, and Runner played from Xperience found nothing there.
     */
    private suspend fun lookIn(s: Source, names: List<String>, year: Int?, film: Boolean, e: Episode, kind: String): Streams? {
        // Told on the main thread, read there.
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>()
        fun named(x: Streams) = x.copy(links = x.links.distinctBy { it.url }.map { l -> (if (l.name.contains(s.name, true)) l else l.copy(name = s.name + "  " + l.name, lines = l.lines?.let { s.name + "  " + it })).copy(by = s.id) })
        val got = try {
            withTimeout(lookInMs) {
                var hit: Title? = null
                for (n in names) { hit = search(s, n)?.items?.firstOrNull { same(names, year, film, it) }; if (hit != null) break }
                if (hit == null) null else {
                    val o = details(hit)
                    val data = if (film) o.movieData ?: o.episodes.singleOrNull()?.data else sameEpisode(e, o.episodes)?.data
                    if (data == null) null else named(find(hit, data, heard = { l, sub -> l?.let { links += it }; sub?.let { subs += it } }))
                }
            }
        } catch (x: TimeoutCancellationException) {
            withContext(Dispatchers.Main) { if (links.isEmpty()) null else named(Streams(links.toList(), subs.distinctBy { it.url })) }
        } catch (x: CancellationException) { throw x } catch (x: Throwable) { used(s.id, x); null }
        if (!got?.links.isNullOrEmpty()) used(s.id, null)
        worked.asked(s.id, kind, !got?.links.isNullOrEmpty())
        return got?.takeIf { it.links.isNotEmpty() }
    }
    /**
     * The episode before played from another of the person's sources ([Picked.from]): that one, asked for this episode first, so
     * the person goes on where they watched (a drama whose first episode played from Kisskh, its second there too). Null where
     * it isn't installed any more or hasn't it.
     */
    suspend fun stillFrom(t: Title, d: Details?, e: Episode, film: Boolean, from: String): Streams? {
        if (from == t.source || t.trailer || t.source == LIVE || t.type == "Live") return null
        val s = source(from)?.takeIf { it.addon == null && it.manga == null && !it.novel && !it.myo } ?: return null
        val names = listOfNotNull(t.name, d?.title?.name, found(t)?.name).distinct()
        return withContext(Dispatchers.Default) { lookIn(s, names, t.year ?: d?.title?.year, film, e, kindOf(t.type ?: d?.title?.type)) }
    }
    /** The Nuvio list a scraper named [name] is on in (its streams' [Stream.from]); null for any other source. */
    fun scraperList(name: String): String? = saved.nuvio.firstOrNull { l -> l.scrapers.any { it.name == name && l.on(it) } }?.name
    /** The others: where a source looks for a title elsewhere, or the scrapers beside add-ons. */
    suspend fun others(t: Title, data: String): Streams {
        if (t.source == LIVE) return live.alike(t)
        val source = source(t.source) ?: return Streams(emptyList(), emptyList())
        if (source.addon != null) return nuvioStreams(data.substringBefore('|'), data.substringAfter('|'), t = t)
        return find(t, data, own = false)
    }
    /** Its source's, wherever it is kept. */
    suspend fun links(t: Title, data: String) = find(t, data)
    val lastLinks = LastLinks(platform, scope).also { it.hushed = { space != null }; it.others = { sync.linksOfOthers() } }
    /**
     * The link [data] last played with, to play again at once, where the person wants it so: not for live channels, files and
     * the person's own servers (found at once anyway; a website is one in form only, its video caught in a page out of sight,
     * which takes a while), nor where a download of it plays.
     */
    suspend fun lastLink(t: Title, data: String): Streams? {
        if (t.source == DIRECT || t.source == LIVE || t.trailer || t.type == "Live" || source(t.source)?.server?.let { id -> saved.servers.firstOrNull { it.id == id }?.site == null } == true || downloads.local(t, data) != null) return null
        val key = t.source + "|" + data
        // Given by another of the person's devices as it plays there: that very stream, whatever is kept or picked.
        lastLinks.handed(key)?.let { return it }
        if (!prefs.reuseLinks) return null
        // This device's own; else what it played with on another of theirs (a show from the computer, gone on with on the phone).
        lastLinkHere(t, key)?.let { return it }
        return lastLinks.ofOthers(key, prefs.reuseHours)?.let { k -> Streams(listOf(k.stream), k.subtitles).takeIf { goesWithPick(t, it, k.pick) } }
    }
    private suspend fun lastLinkHere(t: Title, key: String): Streams? {
        val kept = lastLinks.of(key, prefs.reuseHours) ?: return null
        // A website's, kept before its trailers, ads and previews were told from its video (a YouTube trailer, an ad's clip): looked for anew.
        if (source(t.source)?.server != null && kept.links.any { it.from == PAGE_FROM && !isVideoAddress(it.url) }) { lastLinks.forget(key); return null }
        return kept.takeIf { goesWithPick(t, it, lastLinks.pickOf(key)) }
    }
    /** Whether [kept] is still what [t] goes on with; [then]: the name of the pick there was as it played. */
    private fun goesWithPick(t: Title, kept: Streams, then: String?): Boolean {
        // Another stream than the title's pick (one this device started by itself, the pick chosen on another since): the pick is looked for,
        // as the owner's sister's TV kept going back to FrameX's link for Your Sky of Us where her phone played Kisskh.
        val pick = picked(t)?.takeIf { it.from == null }?.stream()
        // By its name alone: the same server at another quality is still the pick.
        // Played with that same pick known, it was looked for then and didn't come or didn't play: what played in its place goes on
        // (the owner's Hope and Train to Busan were looked for anew each time), until another is picked.
        return pick == null || kept.links.firstOrNull()?.let { sameAs(listOf(it), pick.copy(quality = 0)) } == 0 || then == pick.name
    }
    private var sharing: Job? = null
    /** The links last played with go to the person's other devices, a moment after the last change: with the subtitles that came late, and not for what was only looked at. */
    private fun shareLinks() {
        if (!sync.on || space != null) return
        sharing?.cancel(); sharing = scope.launch { delay(SHARE_LINKS_MS); if (space == null) sync.linksChanged(lastLinks.travelling()) }
    }
    /** The stream [e] of [t] plays with here, for another device to play it at once ([mine]: the person's own; another's only where it may be lent). */
    fun linkToHand(t: Title, e: Episode, mine: Boolean = true): HandedLink? = lastLinks.toHand(t.source + "|" + e.data, prefs.reuseHours)?.takeIf { mine || lendable(it.stream) }
        ?.let { k -> HandedLink(t.copy(poster = t.poster?.takeIf { it.startsWith("http") }), e.data, e.name, e.season, e.number, if (mine) k else k.copy(pick = null)) }
    fun linkToHand(s: Screen.Play, mine: Boolean): HandedLink? = if (s.unkept) null else linkToHand(s.title, s.episodes[s.index], mine)
    /** What another device gave to go on with here: opened as from Keep watching, its stream at once, where this device has its source. */
    suspend fun handedPlay(h: HandedLink?, at: Long, art: String?): Screen.Play? {
        if (h == null || source(h.title.source) == null) return null
        lastLinks.hand(h.title.source + "|" + h.data, h.link); return h.play(at, art)
    }
    /** The same where it was [found] here on another source; or on none: its stream plays by itself. */
    suspend fun handedWith(h: HandedLink?, found: Screen.Play?, at: Long, art: String?): Screen.Play? {
        if (h == null) return found
        val s = found ?: h.play(at, art)
        lastLinks.hand(s.title.source + "|" + s.episodes[s.index].data, h.link); return s
    }
    /** The stream [t] last played with, on any of the person's devices ([Saved.picks]). */
    fun picked(t: Title): Picked? = saved.picks[saved.profile + "|" + t.key]
    /** Where in [list] the server is that [t]'s source plays from most ([usualIn]), for a title with no pick of its own; -1 for none, or where the person set their own order. */
    fun usualFor(t: Title, list: List<Stream>, asked: RaceFor): Int {
        if (list.size < 2 || prefs.orders.first.isNotEmpty() || prefs.orders.fileSize != FileSize.Auto) return -1
        val of = saved.profile + "|" + t.source + "|"
        return usualIn(list, saved.picks.entries.filter { it.key.startsWith(of) && it.value.from == null && !it.value.torrent }.sortedByDescending { it.value.at }.map { it.value.name }, asked)
    }
    /** The pick a title goes on with: where the person set what plays first (their sources, the file's size), only one they picked themselves; one that began by itself gives way to their order. */
    fun keptPick(t: Title): Picked? = picked(t)?.takeIf { it.chosen || prefs.orders.first.isEmpty() && prefs.orders.fileSize == FileSize.Auto }
    /**
     * The other source asked first for [t]'s episodes, as it played from there before; null for its own. A website's title only
     * where the person picked that stream: its own page's video comes slowly and may fail once (a page that was busy, a server
     * down), and what another source then played by itself went before the website's own ever after (Neko Daioh, Discord).
     */
    fun pickedFrom(t: Title): String? = picked(t)?.let { p -> p.from?.takeIf { it != t.source && (p.chosen || source(t.source)?.server?.let { id -> saved.servers.any { s -> s.id == id && s.kind == ServerKind.Website } } != true) } }
    /** Titles whose pick didn't come when last waited for ([wantedPick]), on this device till the app closes: not waited for again till it plays. */
    private var pickMissed: Set<String> = emptySet()
    /** [t]'s pick, to be waited for as streams are found; none where it didn't come last time (a site gone), so that costs one slow start, not one an episode. */
    fun wantedPick(t: Title?): Picked? = t?.let { x -> keptPick(x)?.takeIf { saved.profile + "|" + x.key !in pickMissed } }
    /** Whether [t]'s pick came ([came]) when it was waited for. */
    fun pickCame(t: Title?, came: Boolean) { val k = saved.profile + "|" + (t ?: return).key; pickMissed = if (came) pickMissed - k else pickMissed + k }
    /** [t] played with [stream]: kept for its next episode, and synced, where it is another than before. Not in a private space, nor a download, a trailer or live. */
    /**
     * [stream] played for [t]; [from] the other source it was found in, where it wasn't [t]'s own. One the person [chosen] is kept
     * as the pick; one that began by itself only where there is none yet: a device that couldn't find the stream chosen on another
     * (the owner's sister's Kisskh link of Bittersweet Love, on her phone) played its own first one, and that became every device's.
     */
    fun pickedFor(t: Title, stream: Stream, from: String? = null, chosen: Boolean = true) {
        if (space != null || t.trailer || t.type == "Live" || t.source == LIVE || t.source == DIRECT || stream.url.startsWith("file:")) return
        val k = saved.profile + "|" + t.key; val was = saved.picks[k]; val away = from?.takeIf { it != t.source }
        // The pick played (or one chosen in its place): waited for again from now on.
        if (chosen || was == null || sameAs(listOf(stream), was.stream().copy(quality = 0)) == 0) pickCame(t, true)
        if (!chosen && was != null) return
        if (was != null && was.name == stream.name && was.quality == stream.quality && was.torrent == stream.torrent && was.from == away && was.chosen == chosen) return
        val p = Picked(stream.name.take(300), stream.quality, stream.torrent, platform.now(), away, chosen)
        change { s -> val all = s.picks - k + (k to p); s.copy(picks = if (all.size <= PICKS_MOST) all else all.entries.sortedByDescending { it.value.at }.take(PICKS_MOST).associate { it.key to it.value }) }
    }
    fun playedWith(t: Title, data: String, stream: Stream, subtitles: List<Subtitle>) {
        if (t.source == DIRECT || t.source == LIVE || t.trailer || t.type == "Live" || stream.url.startsWith("file:")) return
        val key = t.source + "|" + data
        val kept = lastLinks.keep(key, stream, subtitles.filter { !it.url.startsWith("file:") }, picked(t)?.name, goes = mediaOf(t) != Media.Shorts)
        shareLinks()
        // Of an extension's own server: what it stands for is kept with it, to play once the app has been closed.
        if (isLocal(stream.url)) scope.launch {
            kept.join()
            val o = runCatching { call("behind") { put("url", stream.url) } as? JsonObject }.getOrNull() ?: return@launch
            val url = (o["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") } ?: return@launch
            lastLinks.standsFor(key, stream.url, OutThere(url, (o["headers"] as? JsonObject).orEmpty().mapNotNull { (n, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { n to it } }.toMap()))
        }
    }
    /** The link [data] last played with didn't play: forgotten, and told in the log, without the title. */
    fun lastLinkFailed(t: Title, data: String) {
        noteExtension("${source(t.source)?.name ?: "A source"}: the link last played with didn't play")
        lastLinks.forget(t.source + "|" + data); shareLinks()
    }
    /** What gave the link that plays again ([Stream.by]), by what it is of: should it have aged, that one's answer is waited for, not the first of the others'. */
    private var gaveLast: Pair<String, String>? = null
    /**
     * [t]'s streams, asked for beside the link it last played with ([kept]). One that comes through an extension's own server on
     * the device (Eclipsia's) has the engine to itself till it shows or fails ([settled]), [LOCAL_LINK_ALONE] at most: its lists are
     * asked for one after another, 7 to 11 s by itself with an iPhone's engine, and the search made each many times slower, so it
     * always lost to another stream. On an iPhone, whose engine is slow, any other has [LAST_LINK_ALONE].
     */
    suspend fun streamsBeside(t: Title, data: String, kept: Stream, settled: suspend () -> Unit): Streams {
        gaveLast = kept.by?.let { data to it }
        val alone = if (isLocal(kept.url)) LOCAL_LINK_ALONE else if (platform.engineAtOnce != Int.MAX_VALUE) LAST_LINK_ALONE else 0
        if (alone > 0) {
            val began = platform.now(); val done = withTimeoutOrNull(alone) { settled(); true } == true
            noteExtension("${source(t.source)?.name ?: "A source"}: the link last played with ${if (done) "settled" else "still opening"} after ${(platform.now() - began) / 1000} s")
        }
        return streams(t, data)
    }
    /** [lastLink], as it is about to play; told in the log where there is one that can't be. */
    suspend fun lastLinkToPlay(t: Title, data: String): Streams? = lastLink(t, data)?.takeIf { l -> l.links.none { standsIn(it.url) } }.also { l ->
        if (l == null) lastLinks.unused(t.source + "|" + data)?.let { noteExtension("${source(t.source)?.name ?: "A source"}: the link last played with isn't used: $it") }
    }
    /**
     * How a video started, told in the log by its source, never its title: when its streams came, when each one opened gave its
     * list, its first bytes and its picture, and how many were known by then ("local" by an extension's own server).
     */
    suspend fun tellStart(t: Title, links: () -> List<Stream>?, on: () -> Int, player: Player) {
        val began = platform.now(); fun s() = ((platform.now() - began) / 100).let { "${it / 10}.${it % 10}" }
        val said = StringBuilder(); var url: String? = null; var length = false; var bytes = false; var far = false
        val tell: (String) -> Unit = { said.append("; ${s()} $it") }; raceTold = tell
        try {
            while (platform.now() - began < 120_000) {
                val l = links()?.getOrNull(on())
                if (!far) links()?.indexOfFirst { !isLocal(it.url) }?.takeIf { it >= 0 }?.let { far = true; said.append(" | ${s()} first far one, ${it + 1}") }
                if (l != null) {
                    if (l.url != url) { url = l.url; length = false; bytes = false; said.append(" | ${s()} opens ${on() + 1} of ${links()?.size} (${if (isLocal(l.url)) "local" else "far"} ${l.type})") }
                    if (!length && player.durationMs > 0) { length = true; said.append(", ${s()} length") }
                    if (!bytes && player.bufferedMs > 0) { bytes = true; said.append(", ${s()} bytes") }
                    if (player.showing) { said.append(", ${s()} shows of ${links()?.size}"); player.startNote()?.let { said.append(" ($it)") }; break }
                }
                delay(100)
            }
        } finally { if (raceTold === tell) raceTold = null; if (said.isNotEmpty()) noteExtension("${source(t.source)?.name ?: "A source"} started:$said") }
    }
    /** Another stream started sooner than the link last played with, and took over. */
    fun lastLinkPassed(t: Title) = noteExtension("${source(t.source)?.name ?: "A source"}: the link last played with was too slow, another took over")
    /** Subtitles that came once [stream] was playing ([LateSubtitles]): kept with it, where it is the link kept for [data]. */
    fun moreSubtitles(t: Title, data: String, stream: Stream, subtitles: List<Subtitle>) {
        if (t.source == DIRECT || t.source == LIVE || t.trailer || t.type == "Live") return
        lastLinks.more(t.source + "|" + data, stream.url, subtitles.filter { !it.url.startsWith("file:") }); shareLinks()
    }
    /** To choose one to download: those asked for early, while fresh (and left there for Play), else asked for now. */
    suspend fun linksSoon(t: Title, data: String): Streams {
        val e = askedEarly(t.source + "|" + data)
        if (e != null) {
            val got = try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null }
            if (got != null && got.links.isNotEmpty()) return got
        }
        return find(t, data)
    }
    /**
     * To pick one before anything plays: each link as it is found ([heard]; main thread), and all of them at the end.
     * Those asked for early for Play are used while fresh: what they found already, then the rest as it comes.
     */
    suspend fun linksAsFound(t: Title, data: String, heard: (Stream?, Subtitle?) -> Unit): Streams {
        val e = askedEarly(t.source + "|" + data)
        if (e != null) {
            e.links.forEach { heard(it, null) }; e.subtitles.forEach { heard(null, it) }
            e.hearing += heard
            val got = try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null } finally { e.hearing -= heard }
            if (got != null && got.links.isNotEmpty()) return got
        }
        return find(t, data, heard = heard)
    }
    /** Searches for links told as they are found, by the word the engine was given. Main thread. */
    private val told = HashMap<String, (JsonObject) -> Unit>()
    private var tells = 0
    /** Episodes none of whose streams played: asked for again, theirs go by the addresses the extension gave, its own server's too ([streamOf]). */
    val asGiven = HashSet<String>()
    private fun streamOf(l: JsonObject, data: String): Stream? {
        val headers = LinkedHashMap(l.map("headers").orEmpty())
        l.str("referer")?.takeIf { it.isNotBlank() }?.let { r -> if (headers.keys.none { it.equals("referer", true) }) headers["Referer"] = r }
        val s = Stream(l.str("name")?.let(::plainLabel)?.ifEmpty { null } ?: tr("Stream"), l.str("url") ?: return null, (l.int("quality") ?: 0).takeIf { it != 400 } ?: 0 /* 400 is CloudStream's "quality unknown", not 400p */, l.str("type") ?: "VIDEO", headers, l["drm"] is JsonObject, from = l.str("source")?.let(::plainLabel)?.ifEmpty { null },
            // Its sound in files of their own (CloudStream's audioTracks: Bilibili's picture comes silent).
            audio = (l["audio"] as? JsonArray).orEmpty().mapNotNull { a -> (a as? JsonObject)?.str("url")?.takeIf { it.isNotBlank() }?.let { AudioFile(a.str("lang").orEmpty(), it) } },
            // ClearKey's key, given with the link (SkTech's live DASH): played with it, as SkyStream does.
            keys = (l["drm"] as? JsonObject)?.let { d -> clearKeys(d.str("kid"), d.str("key"), d.str("uuid")) }.orEmpty())
        val t = if (s.type == "MAGNET" || s.type == TORRENT) s.copy(type = TORRENT).takeIf { torrents.can } ?: run { if (!s.drm) leftOut(data, listOf(s.url)); null } else s
        // By the address out there, where the extension gave one of its own server's here that only passes it on: that is as busy as the search
        // (its first bytes took 9 to 12 s on an iPhone, where the address itself answers within 1).
        val out = if (data in asGiven) null else (l["out"] as? JsonObject)?.let { o -> o.str("url")?.takeIf { it.startsWith("http", true) }?.let { OutThere(it, o.map("headers").orEmpty()) } }
        // Protected otherwise (Widevine, from a licence server): no player here plays it.
        return t?.takeIf { !it.drm || it.keys.isNotEmpty() }?.let { if (out != null) outside(it, out) else it }
    }
    /** What CloudStream's extractors said their links are (an HLS list without .m3u8 in its address), by the link. */
    private val extractedTypes = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    /**
     * A Mangayomi extension's extractor (doodExtractor, streamTapeExtractor…) asked for: CloudStream's own extractors find the
     * link's videos, given back as Mangayomi's (JSON): url, quality ("720p"), headers, subtitles. None where none is found.
     */
    private suspend fun extracted(o: JsonObject): String {
        val url = o.str("url")?.takeIf { it.startsWith("http") } ?: return "[]"
        val got = try { call("extract") { put("url", url); o.str("referer")?.let { put("referer", it) } } } catch (e: CancellationException) { throw e } catch (t: Throwable) { noteExtension("No extractor answered for $url: ${t.message}"); return "[]" }
        val subtitles = got.arr("subtitles").mapNotNull { it as? JsonObject }.mapNotNull { s -> s.str("url")?.let { u -> buildJsonObject { put("file", u); put("label", s.str("lang") ?: "") } } }
        return JsonArray(got.arr("links").mapNotNull { it as? JsonObject }.mapNotNull { l ->
            val link = l.str("url") ?: return@mapNotNull null
            if (l["drm"] is JsonObject) return@mapNotNull null
            l.str("type")?.let { type -> extractedTypes.update { m -> (m - link + (link to type)).let { if (it.size > 200) it.entries.drop(it.size - 200).associate { e -> e.key to e.value } else it } } }
            val headers = LinkedHashMap(l.map("headers").orEmpty())
            l.str("referer")?.takeIf { it.isNotBlank() }?.let { r -> if (headers.keys.none { it.equals("referer", true) }) headers["Referer"] = r }
            buildJsonObject {
                put("url", link); put("quality", (l.int("quality") ?: 0).takeIf { it in 144..4320 }?.let { "${it}p" } ?: l.str("name").orEmpty())
                putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } }
                put("subtitles", JsonArray(subtitles))
            }
        }).toString()
    }
    /**
     * The videos of a player put in a website's page ([url]: Dailymotion's, Rumble's, OK.ru's…), as CloudStream's own extractors
     * find them. None where none knows it.
     */
    suspend fun extract(url: String, referer: String?): Streams {
        val got = try { call("extract") { put("url", url); referer?.let { put("referer", it) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { return Streams(emptyList(), emptyList()) }
        return Streams(got.arr("links").mapNotNull { (it as? JsonObject)?.let { l -> streamOf(l, url) } }, got.arr("subtitles").mapNotNull { (it as? JsonObject)?.let(::subtitleOf) })
    }
    /** A Mangayomi episode's videos, those its extractors found as CloudStream's said they are. */
    private fun extractedAs(s: Streams) = s.copy(links = s.links.map { l -> extractedTypes.value[l.url]?.takeIf { l.type == "VIDEO" && it in setOf("M3U8", "DASH") }?.let { l.copy(type = it) } ?: l })
    private fun subtitleOf(s: JsonObject): Subtitle? = Subtitle(s.str("lang")?.let(::plainLabel)?.ifEmpty { null } ?: tr("Subtitle"), s.str("url") ?: return null, s.map("headers").orEmpty())
    /**
     * A YouTube video's own link (played or kept from the Browser, or a link pasted): its streams as CloudStream's YouTube extractor
     * finds them now, each size with its sound beside it (their addresses last a few hours), else as a trailer's are. Null where it isn't one.
     */
    private suspend fun youTubeVideo(url: String): Streams? {
        val id = hostIn(url)?.takeIf { youTube(it) }?.let { youTubeId(url) } ?: return null
        extract("https://www.youtube.com/watch?v=$id", null).takeIf { it.links.isNotEmpty() }?.let { return it }
        return trailers.streams("yt:$id").takeIf { it.links.isNotEmpty() }
    }
    /** [quick]: to play, from what comes first (see [addonStreams], [soonest]); else all that is found. */
    private suspend fun find(t: Title, data: String, own: Boolean = true, heard: ((Stream?, Subtitle?) -> Unit)? = null, quick: Boolean = false): Streams {
        worked.load()
        if (t.onDevice) return deviceVideos.streams(data)
        if (t.source == DIRECT) youTubeVideo(directUrl(data))?.let { return it }
        if (t.source == DIRECT) return directStreams(data)
        // A channel that doesn't play is looked for in the playlists ([others]).
        if (t.source == LIVE) return live.licenses.streams(data).copy(more = true)
        if (t.trailer) {
            trailerJust?.takeIf { it.first == data && platform.now() - it.second < 60_000 }?.let { trailerJust = null; return it.third }
            return trailers.streams(data)
        }
        val source = source(t.source) ?: throw missing(t)
        // A list to pick from under Watch on's Stremio or Nuvio has that one's alone; to play, both are asked, the first in the person's order first.
        if (source.addon != null) return addonStreams(data, heard, quick && heard == null, addons = heard == null || source.addon != NUVIO_STREAMS, scraped = heard == null || source.addon != ADDON_STREAMS, t = t, side = chosenSide(source, t, data))
        if (source.server != null) return library.shelf(source).streams(data)
        if (source.sky) return skyStreams(source, data)
        if (source.vega) {
            val (type, ways) = VegaParts.played(data)
            val got = vegaStreams(ways, source) { w -> vega.call(skyOf(source), "stream", JsonArray(listOf(JsonPrimitive(w.link), JsonPrimitive(type))), 60_000) }
            if (torrents.can) return got
            leftOut(data, got.links.filter { it.type == TORRENT }.map { it.url })
            return got.copy(links = got.links.filterNot { it.type == TORRENT })
        }
        if (source.anime) return animeStreams(source, data)
        if (source.myo) {
            if (!MangayomiParts.run { source.played }) throw EngineError(tr("This is read, not played"))
            val got = extractedAs(MangayomiParts.streams(myoCall(source, "videos", listOf(JsonPrimitive(data)), 90_000), source))
            if (torrents.can) return got
            leftOut(data, got.links.filter { it.type == TORRENT }.map { it.url })
            return got.copy(links = got.links.filterNot { it.type == TORRENT })
        }
        if (source.manga != null || source.novel) throw EngineError(tr("This is read, not played"))
        val path = ensure(source)
        if (quick && own && heard == null) return soonest(source, path, data, wantedPick(t)?.takeIf { it.from == null }?.stream(), t)
        // Each one heard as it is found, where it is wanted so.
        val tell = heard?.let { h -> "t${++tells}".also { told[it] = { o -> (o["link"] as? JsonObject)?.let { streamOf(it, data) }?.let { s -> h(s, null) }; (o["subtitle"] as? JsonObject)?.let(::subtitleOf)?.let { s -> h(null, s) } } } }
        try {
            return withContext(Dispatchers.Default) {
                val o = call("loadLinks") { put("provider", source.name); put("plugin", path); put("data", data); put("timeoutMs", if (own) 30000 else 45000); put("backups", if (own) "later" else "now"); tell?.let { put("tell", it) } }
                Streams(
                    o.arr("links").map { it.jsonObject }.mapNotNull { streamOf(it, data) }.distinctBy { it.url },
                    o.arr("subtitles").map { it.jsonObject }.mapNotNull(::subtitleOf),
                    more = own && (o["backups"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            }
        } catch (e: CancellationException) { tell?.let(::stopLinks); throw e } finally { tell?.let { told.remove(it) } }
    }
    /** The engine's search for links told by [tell] ends now with what it found: nobody waits on the rest. */
    private fun stopLinks(tell: String) { scope.launch(Dispatchers.Default) { runCatching { call("stopLinks") { put("tell", tell) } } } }

    /**
     * A CloudStream source's links to play: each told as it is found, and once one plays at once the rest are given
     * [STREAM_GRACE] ms more, rather than the whole search's 30 s (up to two minutes once some are found: the engine's
     * LINKS_LIMIT_MS); leaving the player stops it (stopLinks). What it finds after that comes as [lateScrapers]; whether
     * it has backups to look in is known only at the end, so until then it is said that it may.
     */
    private suspend fun soonest(source: Source, path: String, data: String, want: Stream? = null, t: Title? = null): Streams {
        stopScrapers()
        val tell = "t${++tells}"
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>()
        val first = CompletableDeferred<Unit>()
        // The stream the title last played with ([want], its pick: Kisskh's among StreamPlay's dozens): waited for a while before
        // the first that plays is taken, as the owner's sister's TV started FrameX's, quicker there, for her Your Sky of Us.
        val wanted = CompletableDeferred<Unit>()
        // Main thread, as [told] is; once returned, what comes is sent on as late.
        var after: ((Stream?, Subtitle?) -> Unit)? = null
        told[tell] = { o ->
            val l = (o["link"] as? JsonObject)?.let { streamOf(it, data) }?.takeIf { x -> links.none { it.url == x.url } }
            val sub = (o["subtitle"] as? JsonObject)?.let(::subtitleOf)
            l?.let { links += it; if (playsAtOnce(it)) first.complete(Unit); if (want != null && sameAs(listOf(it), want) == 0) wanted.complete(Unit) }; sub?.let { subs += it }
            after?.invoke(l, sub)
        }
        // Its failure is given to whoever awaits it, not to the scope.
        val call = scope.async(Dispatchers.Default) {
            runCatching { call("loadLinks") { put("provider", source.name); put("plugin", path); put("data", data); put("timeoutMs", 30000); put("backups", "later"); put("tell", tell) } }
        }
        fun whole(o: JsonObject) = Streams(
            o.arr("links").map { it.jsonObject }.mapNotNull { streamOf(it, data) }.distinctBy { it.url },
            o.arr("subtitles").map { it.jsonObject }.mapNotNull(::subtitleOf),
            more = (o["backups"] as? JsonPrimitive)?.booleanOrNull == true,
        )
        try {
            if (want != null) {
                val r = withTimeoutOrNull(FAVOURED_WAIT) { kotlinx.coroutines.selects.select<Boolean> { call.onAwait { true }; wanted.onAwait { false } } }
                pickCame(t, wanted.isCompleted)
                if (r == true) { told.remove(tell); return whole(call.await().getOrThrow()) }
            }
            val done = !wanted.isCompleted && kotlinx.coroutines.selects.select<Boolean> { call.onAwait { true }; first.onAwait { false } }
            if (done || !wanted.isCompleted && withTimeoutOrNull(grace) { call.join() } != null || links.isEmpty()) { told.remove(tell); return whole(call.await().getOrThrow()) }
        } catch (e: CancellationException) { told.remove(tell); if (!call.isCompleted) stopLinks(tell); call.cancel(); throw e } catch (e: Throwable) { told.remove(tell); throw e }
        // It plays from these; the rest join the list as they are found.
        val now = Streams(links.toList(), subs.distinctBy { it.url }, more = true)
        val known = now.links.map { it.url }.toMutableSet()
        val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>()
        fun send(more: Boolean = true) { lateScrapers = data to Streams(late.toList(), lateSubs.distinctBy { it.url }, more) }
        after = { l, sub -> if (l != null && known.add(l.url)) { late += l; send() }; if (sub != null) { lateSubs += sub; send() } }
        lateAsking = tr("Still finding streams")
        val job = scope.launch {
            try {
                call.await().getOrNull()?.let { o -> val w = whole(o); late += w.links.filter { known.add(it.url) }; lateSubs += w.subtitles; send(w.more) }
            } finally { told.remove(tell); if (!call.isCompleted) stopLinks(tell); call.cancel(); if (scraping === coroutineContext[Job]) { scraping = null; lateAsking = null } }
        }
        scraping = job
        return now
    }

    /** An Aniyomi episode's videos: [data] is the episode as the host gave it. Torrents as the app's own, where it can. */
    private suspend fun animeStreams(source: Source, data: String): Streams {
        ensure(source)
        val episode = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: buildJsonObject { put("url", data) }
        val got = MangaParts.streams(mangaCall("videos") { put("source", source.manga); put("episode", episode) } as? JsonArray ?: JsonArray(emptyList()))
        return got.copy(links = got.links.mapNotNull { s -> if (s.type == "MAGNET") s.copy(type = TORRENT).takeIf { torrents.can } ?: run { leftOut(data, listOf(s.url)); null } else s })
    }

    // Player
    val prefs get() = saved.prefs
    /** The voices that read novels aloud: the online ones only where the person turned them on. */
    val voice: Voice? get() = platform.voice?.also { it.online = prefs.onlineVoices }
    /**
     * Nothing moves that doesn't need to. What suits a TV is this too (Calm): on a TV each press redraws the whole screen, so a
     * picture behind the page turning to each poster reached, and posters growing, are paid in full on every press.
     */
    val light get() = when (prefs.graphics) { Graphics.Auto -> platform.lowMemory || platform.isTv || platform.lightByDefault; Graphics.Light -> true; Graphics.Full -> false }
    /**
     * A computer's window not the one in use (another app in front, or the window put away): what moves for ever (the frame in
     * the corner, Home's banner, placeholders breathing) stands still meanwhile. Each drew the whole window again 60 or 120 times
     * a second behind other windows, and a Mac's fans ran with it (the owner, 2026-12-16).
     */
    var away by mutableStateOf(false)
    /**
     * A TV asks once, before Home, which look it is to have (LookChoice.kt): on a fresh install and on the first start after the
     * version that brought it, where Graphics is still on what suits the device. One chosen in Settings is never asked about.
     */
    val asksLook get() = platform.isTv && !prefs.lookAsked && prefs.graphics == Graphics.Auto
    /** The look chosen: [full], or what suits a TV (light), which is what Back and OK at once keep. Where to change it is said a moment. */
    fun chooseLook(full: Boolean) {
        setPrefs { it.copy(graphics = if (full) Graphics.Full else it.graphics, lookAsked = true) }
        notice = tr("You can change this any time in {1}.", listOf(tr("Settings"), tr("Appearance"), tr("Graphics")).joinToString(" › "))
    }
    /** Nothing moves for ever: light graphics, or a window not in use. */
    val still get() = light || away
    /** Live TV's channels kept with the groups they are in ([Saved.liveKept]). */
    fun keepLive(block: (Map<String, Channel>) -> Map<String, Channel>) = change { it.copy(liveKept = block(it.liveKept)) }
    /** The settings as the network is asked with them: an open private space's own Secure DNS over the profile's ([SpaceOwn.dns]). */
    val netPrefs: Prefs get() = space?.own?.let { o -> o.dns?.let { prefs.copy(dns = it, dnsUrl = o.dnsUrl) } } ?: prefs
    /**
     * A theme chosen ([how]) is seen at once: where Light by day, dark at night would show another now, that is turned off, and said
     * (Fallingsky, Discord #general: Dark ticked at one in the afternoon and the app still light, as if no theme worked).
     */
    fun wear(how: (Prefs) -> Prefs) {
        val q = how(prefs); val off = q.clockHides(platform.hour in 7..18)
        setPrefs { how(it).let { n -> if (off) n.copy(timed = false) else n } }
        if (off) clockOff()
    }
    private fun clockOff() { notice = tr("Light by day, dark at night is off now, to show this theme") }
    fun setPrefs(block: (Prefs) -> Prefs) {
        change { s ->
            val p = block(s.prefs)
            // Colours are the profile's own.
            // Its look too (cards, banner, spacing, letters), as a look code, which is how it goes to the profile's other devices.
            val look = LookCode.write(p)
            // And the player's look (PlayerStyle), the same on the profile's every device.
            val player = p.playerStyle().takeIf { it != s.prefs.playerStyle() }?.code()
            sharedNow(s.prefs, s.copy(prefs = p)).copy(profiles = if (p.room == s.prefs.room && p.accent == s.prefs.accent && look == LookCode.write(s.prefs) && player == null) s.profiles else profiles.map { if (it.id == s.profile) it.copy(room = p.room, accent = p.accent, look = look, player = player ?: it.player, updatedAt = platform.now()) else it })
        }
        platform.network(netPrefs); platform.letInspect(prefs.browser.inspect); limitVideo()
    }
    private fun limitVideo() { platform.videoCache?.limit(prefs.videoCacheMb(platform.isTv) * 1_000_000L, prefs.videoKeptMs()) }
    /** Finished, or marked as watched: what is kept of it goes; in a private space, what was kept there. */
    private fun videoDone(t: Title, data: List<String>) { platform.videoCache?.let { c -> c.finish(data.map { d -> ownerHere(c, t, d) }) } }
    private fun ownerHere(c: VideoCache, t: Title, data: String) = videoOwner(t, data).let { if (space == null) it else c.hiddenOwner(it) }
    /** The episode of each title that last showed in this run: Keep watching knows none where history is off. */
    private val lastShown = LinkedHashMap<String, String>()
    /** [t]'s [data] shows its picture: the episode watched before it is left for it, and what is kept of that goes (Neko, Discord), as does the stream this one had before. */
    private fun videoShown(t: Title, data: String) {
        val c = platform.videoCache ?: return
        val before = lastShown.put(t.key, data) ?: progress(t)?.data
        if (lastShown.size > 100) lastShown.remove(lastShown.keys.first())
        c.shown(ownerHere(c, t, data))
        if (before != null && before != data) videoDone(t, listOf(before))
    }
    /**
     * [stream], about to be opened for [t]'s [data]: kept on the disk while it is watched ([VideoCache]). As with [lastLink] not a live channel, a file,
     * a trailer or one of the person's own servers; nor a torrent (its own server keeps it). In a private space until it locks ([VideoCache.forgetHidden]).
     */
    fun cached(t: Title, data: String, stream: Stream): Stream {
        val c = platform.videoCache ?: return stream
        val not = t.source == DIRECT || t.source == LIVE || t.trailer || t.onDevice || t.type == "Live" || stream.torrent || !stream.url.startsWith("http") || fromPeers(stream.url) ||
            source(t.source)?.server?.let { id -> saved.servers.firstOrNull { it.id == id }?.site == null } == true
        if (!not && space != null) c.belongsHidden(stream.url, c.hiddenOwner(videoOwner(t, data))) else c.belongs(stream.url, if (not) null else videoOwner(t, data))
        return stream
    }

    // Profiles
    val profiles get() = ordered(saved.profiles)
    val profile get() = profiles.firstOrNull { it.id == saved.profile } ?: profiles.first()
    /** Past "Who's watching?", and past the PIN of the one in use. */
    var asked by mutableStateOf(false); private set
    private var unlocked by mutableStateOf(false)
    val entered get() = asked && unlocked && prefs.turning.langAsked
    /**
     * Each device asks once, before Home and past Who's watching, which languages the app and subtitles are to be in (LanguageChoice.kt):
     * on a fresh install, and on the first start after the version that brought it (the owner), as they are set then.
     */
    val asksLanguages get() = asked && unlocked && !prefs.turning.langAsked
    /** Nothing was kept here before this start, and no subtitles have been chosen: they follow the app's language. */
    private var fresh = false
    /** Chosen as it asks: seen at once. */
    fun chooseLanguages(l: Languages) {
        val follows = fresh && l.app != prefs.language && l.subs == prefs.languages.subs
        if (l.subs != prefs.languages.subs) fresh = false
        setPrefs { it.speaking(if (follows) l.copy(subs = subtitlesFor(l.app ?: appLanguage(platform.language))) else l) }
    }
    fun languagesChosen() { fresh = false; setPrefs { it.copy(turning = it.turning.copy(langAsked = true)) } }
    /** The languages of the profile [id] (null: of a new one, which begins with those in use). */
    fun languagesOfProfile(id: String?): Languages = (if (id == null || id == saved.profile) prefs else saved.ownPrefs[id]?.let { withOwn(prefs, it) } ?: prefs).languages
    fun askAgain() { asked = false; scope.launch { lockSpace() } }
    /**
     * Come back to after [awayMs] put away: a phone or a television keeps the app, so it isn't started again. A locked profile
     * that says so ([Profile.lockAgain], off unless chosen) asks its PIN again, as the owner was told a locked profile stayed open
     * to whoever picked the phone up. True where it was locked.
     */
    fun cameBack(awayMs: Long): Boolean {
        if (!locksBack(awayMs)) return false
        unlocked = false; scope.launch { lockSpace() }
        return true
    }
    /** Come back to after [awayMs]: the locked profile in use asks its PIN again (a video on is closed first). */
    fun locksBack(awayMs: Long) = entered && profile.locked && profile.lockAgain > 0 && awayMs >= profile.lockAgain * 60_000L
    fun askAtStart(on: Boolean) = change { it.copy(askProfile = on) }
    fun lookOf(p: Profile): Pair<Room, Accent> = if (p.id == saved.profile) prefs.room to prefs.accent else (p.room ?: Room.Ink) to (p.accent ?: Accent.Lime)
    private var turning: Job? = null
    /** To the profile [id], with what it kept. */
    fun enter(id: String) {
        if (turning?.isActive == true) return
        if (id == saved.profile) { asked = true; unlocked = true; return }
        turning = scope.launch { turnTo(id); asked = true; unlocked = true }
    }
    /** To the profile [id], and there once this is done. */
    suspend fun enterNow(id: String) { turning?.join(); enter(id); turning?.join() }
    private suspend fun turnTo(id: String) {
        lockSpace()
        // Its files are written before the one that says it isn't in use any more.
        val from = saved.profile
        val leaving = profile; val coming = profiles.firstOrNull { it.id == id } ?: return
        val swap = kitFile(leaving) != kitFile(coming)
        val (mine, kit) = withContext(Dispatchers.Default) {
            platform.write(shelfFile(from), json.encodeToString(saved.shelf()))
            if (swap) platform.write(kitFile(leaving), json.encodeToString(saved.kit()))
            (platform.read(shelfFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Shelf>(it) }.getOrNull() } ?: Shelf()) to (if (swap) readKit(kitFile(coming)) else null)
        }
        change { s ->
            val leftLook = LookCode.write(s.prefs); val leftPlayer = s.prefs.playerStyle()
            val all = profiles.map { if (it.id == from && (it.room == null || it.accent == null || it.look != leftLook || PlayerStyle.read(it.player) != leftPlayer)) it.copy(room = it.room ?: s.prefs.room, accent = it.accent ?: s.prefs.accent, look = leftLook, player = leftPlayer.code(), updatedAt = if (it.look != leftLook || PlayerStyle.read(it.player) != leftPlayer) platform.now() else it.updatedAt) else it }
            val to = all.first { it.id == id }
            // The one coming has its own look, where it has had one; its theme and colour are its own either way.
            val looked = (to.look?.let { LookCode.read(it) }?.let { LookCode.apply(s.prefs, it) } ?: s.prefs).let { q -> PlayerStyle.read(to.player)?.let { q.withStyle(it) } ?: q }
            // Its own settings (how it watches and reads, its Home, its language), where it has had them; one never left yet starts with those in use, as all had before.
            val settings = looked.copy(room = to.room ?: s.prefs.room, accent = to.accent ?: s.prefs.accent, timed = if (to.look != null) looked.timed else s.prefs.timed).let { q -> if (!s.prefs.profileSettings) q else s.ownPrefs[id]?.let { withOwn(q, it) } ?: q }
                .let { q -> if (!s.prefs.profileSettings) q else s.ownLive[id]?.let { withLive(q, it) } ?: q }
            s.with(mine).let { if (kit != null) it.with(kit) else it }.copy(profiles = all, profile = id, prefs = settings, ownPrefs = if (!s.prefs.profileSettings) s.ownPrefs else s.ownPrefs - id + (from to own(s.prefs)),
                ownLive = if (!s.prefs.profileSettings) s.ownLive else s.ownLive - id + (from to liveOwn(s.prefs)))
        }
        // What the one left searched isn't on the search page of the one coming, as a user saw.
        finder.clear(); titles.clear(); forgetMoves()
        live.turned(swap)
        if (swap) turnedKit()
        takeStanding(); trackers.load(); knowSpaceWay()
        // Extensions of its own the others haven't heard of, and what they did with them.
        if (sync.on) { sync.kitUnsent((if (swap) kitEntries(saved.kitId(), saved.kit()) else emptyMap()) + (searchKey(id) to searchEntry(saved.searches))); scope.launch { runCatching { takeKit() } } }
    }
    // Private spaces (Space.kt)
    /** The profile's private space while it is open; null otherwise, which is nearly always. */
    var space by mutableStateOf<OpenSpace?>(null); private set
    /** Closes the space's video, whole or small ([Nav.closeSpaceVideo]): true where one was on. Set by the app's window. */
    var closeSpaceVideo: (() -> Boolean)? = null
    /** Who is in now: what is opened to play is theirs. */
    val whose get() = Whose(saved.profile, space?.file?.id)
    /** [w] is who is in now (null: never asked, so it is). */
    fun isHere(w: Whose?) = w == null || w == whose
    private val waiting = LinkedHashMap<String, () -> Unit>()
    /**
     * What played keeps its place with whose it is ([w]), as a video goes on in a corner while a private space is opened or locked (Du5ht,
     * Discord: each was in the other's Keep watching). The profile's own, played on inside its space, waits (the last for each [key]) and
     * is kept as the space locks; a space's is never kept outside it.
     */
    fun keepsFor(w: Whose?, key: String, keep: () -> Unit) {
        if (isHere(w)) keep()
        else if (w?.space == null && w?.profile == saved.profile) { waiting.remove(key); waiting[key] = keep }
    }
    /** The profile back from its space: the places that waited are kept. */
    private fun keepWaiting() { val all = waiting.values.toList(); waiting.clear(); for (k in all) runCatching(k) }
    fun watchedIn(s: Screen.Play, e: Episode, positionMs: Long, durationMs: Long) { val t = s.title; if (s.unwanted || s.preview) return; if (t.onDevice) deviceVideos.watched(e, positionMs, durationMs) else keepsFor(s.whose, t.key + "|" + e.id) { watched(t, e, positionMs, durationMs) } }
    fun openedIn(s: Screen.Play, e: Episode) { if (s.preview) return; val t = s.title; keepsFor(s.whose, "open|" + t.key) { opened(t, e) } }
    /** What is for adults is shown: only inside a private space. */
    val adult get() = space != null
    /** What is saved and synced: the profile's own shelf and extensions while a space has taken their place. */
    private fun outside(s: Saved, sp: OpenSpace? = space) = if (sp == null) s else s.with(sp.outside).with(sp.outsideKit).copy(servers = s.servers.filter { !it.kind.web } + sp.outsideSites)
    /** The websites in use: a space's own while one is open. */
    private val Saved.sites get() = servers.filter { it.kind.web }
    private val spaceLock = Mutex()
    private suspend fun spaceIds(): List<String> = withContext(Dispatchers.Default) { platform.read(SPACES)?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty() }
    private suspend fun spaceIds(ids: List<String>) = withContext(Dispatchers.Default) { platform.write(SPACES, json.encodeToString(ids.distinct())) }
    private suspend fun readSpace(id: String) = withContext(Dispatchers.Default) { spaceOf(platform.read(spaceFileName(id))) }
    /** The spaces here of [profile]. */
    private suspend fun spacesOf(profile: String): List<SpaceFile> { val of = spaceOwner(profile); return spaceIds().mapNotNull { readSpace(it) }.filter { it.of == of } }
    /** How the profile in use opens its spaces: the way of the one changed last, holding the source's name where there is none. */
    var spaceWay by mutableStateOf(SpaceWay.Hold); private set
    private suspend fun knowSpaceWay() { val mine = spacesOf(saved.profile); spaceWay = mine.maxByOrNull { it.at }?.way ?: SpaceWay.Hold; knowSpacePins(mine) }
    /** The profile in use's spaces that have a PIN on this device. */
    var spacePinIds by mutableStateOf(emptySet<String>()); private set
    private suspend fun spacePins(profile: String = saved.profile): SpacePins = spacePinsOf(platform.secret(spacePinSecret(profile)))
    private suspend fun spacePins(p: SpacePins, profile: String = saved.profile) {
        platform.keepSecret(spacePinSecret(profile), if (p.pins.isEmpty()) null else spacePinsText(p))
        if (profile == saved.profile) spacePinIds = p.pins.map { it.id }.toSet()
    }
    /** PINs of spaces no longer here go. */
    private suspend fun knowSpacePins(mine: List<SpaceFile>) {
        val p = spacePins(); val left = p.pins.filter { e -> mine.any { it.id == e.id } }
        if (left.size != p.pins.size) spacePins(p.copy(pins = left)) else spacePinIds = left.map { it.id }.toSet()
        knowBio()
        bioHere.spaces[spaceOwner(saved.profile)]?.let { id -> if (mine.none { it.id == id }) dropSpaceFace() }
    }

    /** This phone's finger or face ([BioHere]): never synced nor backed up. */
    var bioHere by mutableStateOf(BioHere()); private set
    private var bioKnown = false
    private suspend fun knowBio() { if (bioKnown) return; bioHere = platform.secret(BIO_SECRET)?.let { runCatching { json.decodeFromString(BioHere.serializer(), it) }.getOrNull() } ?: BioHere(); bioKnown = true }
    private suspend fun keepBio(b: BioHere) { bioHere = b; platform.keepSecret(BIO_SECRET, if (b == BioHere()) null else json.encodeToString(BioHere.serializer(), b)) }
    /** The kinds of finger or face this phone has set up, asked now: null where it has none, or is a TV. */
    val biometric get() = if (platform.isTv) null else platform.biometric()
    /** The profile [id] opens with the finger or face on this phone; turned on, it is asked for first. False where it wasn't the person's. */
    suspend fun bioProfile(id: String, on: Boolean): Boolean {
        knowBio()
        val p = profiles.firstOrNull { it.id == id } ?: return false
        if (on && !platform.askBiometric(tr("Unlock {1}", p.label), tr("Cancel"))) return false
        keepBio(bioHere.copy(profiles = if (on) bioHere.profiles + id else bioHere.profiles - id, offered = bioHere.offered + id)); return true
    }
    /** The locked profile [p], opened by the finger or face where it does on this phone: true where it was the person's. */
    suspend fun openProfileByBiometric(p: Profile): Boolean = p.id in bioHere.profiles && biometric != null && platform.askBiometric(tr("Unlock {1}", p.label), if (p.password) tr("Use password") else tr("Use PIN"))
    /** Offered once, after a PIN opened something, on a phone that can. */
    var bioOffer by mutableStateOf<BioOffer?>(null)
    /** The PIN opened [p]: the finger or face is offered for it, once on this phone. */
    fun pinOpened(p: Profile) { scope.launch { knowBio(); if (biometric != null && p.id !in bioHere.profiles && p.id !in bioHere.offered) bioOffer = BioOffer(profile = p.id) } }
    /** The offer was shown: never again here, whatever is answered. */
    fun offerShown(o: BioOffer) { if (bioOffer == o) bioOffer = null; scope.launch { keepBio(bioHere.copy(offered = bioHere.offered + o.key)) } }
    /** Inside a space: the finger or face opens it on this phone from now on, asked for first (the profile's other space here no longer does); off, it doesn't. False where it wasn't turned on. */
    suspend fun setSpaceBiometric(on: Boolean): Boolean {
        val sp = space ?: return false
        knowBio()
        if (!on) { dropSpaceFace(); return true }
        if (biometric?.strong == null) return false
        if (!platform.keepBehindBiometric(spaceFaceSecret(saved.profile), sp.file.id + "|" + b64u(sp.key), tr("Private space"), tr("Cancel"))) return false
        keepBio(bioHere.copy(spaces = bioHere.spaces + (spaceOwner(saved.profile) to sp.file.id), offered = bioHere.offered + BioOffer(space = sp.file.id).key))
        // Made theirs: kept when it locks, even with nothing in it yet.
        setSpace()
        return true
    }
    /** The space in use opens with the finger or face here. */
    val spaceByFace get() = space?.file?.id?.let { bioHere.spaces[spaceOwner(saved.profile)] == it } == true
    private suspend fun dropSpaceFace() {
        val owner = spaceOwner(saved.profile)
        platform.keepBehindBiometric(spaceFaceSecret(saved.profile), null, "", "")
        if (owner in bioHere.spaces) keepBio(bioHere.copy(spaces = bioHere.spaces - owner))
    }
    /** The space's PIN opened it: the finger or face is offered for it, once on this phone. */
    fun spacePinOpened() { val id = space?.file?.id ?: return; scope.launch { knowBio(); val o = BioOffer(space = id); if (biometric?.strong != null && !spaceByFace && o.key !in bioHere.offered) bioOffer = o } }
    /**
     * Use Face ID in the space's box: the phone asks whether or not a space here opens with it, and a miss is told the same
     * either way. True where it opened one.
     */
    suspend fun openSpaceByBiometric(): Boolean {
        if (space != null) return true
        knowBio()
        val text = platform.takeBehindBiometric(spaceFaceSecret(saved.profile), tr("Private space"), tr("Cancel")) ?: return false
        return opening({ true }) { openWithFace(text) }
    }
    private suspend fun openWithFace(text: String): Boolean {
        return spaceLock.withLock {
            if (space != null) return true
            val key = unb64u(text.substringAfter('|')) ?: return false
            val f = spacesOf(saved.profile).firstOrNull { it.id == text.substringBefore('|') } ?: run { dropSpaceFace(); return false }
            // Its password changed on another device: the key kept no longer opens it.
            val d = withContext(Dispatchers.Default) { f.open(key) } ?: run { dropSpaceFace(); return false }
            pinGuesses = 0
            entering { enterSpace(f, key, d) }; true
        }
    }
    /** Wrong PINs typed in this run where the profile has none here: the box says the same after as many as where it has. */
    private var pinGuesses = 0
    /**
     * Four digits typed into the box: they open the profile's space they are this device's PIN of. The box asks the same whether
     * there is a PIN here or not; after [SPACE_PIN_TRIES] wrong ones the PINs here are forgotten, and the password is asked for.
     */
    suspend fun openSpaceByPin(pin: String): PinOpened = opening({
        val mine = spacesOf(saved.profile)
        withContext(Dispatchers.Default) { spacePins().pins.any { e -> val f = mine.firstOrNull { it.id == e.id }; f != null && e.unwrap(pin)?.let { f.open(it) } != null } }
    }) { openWithPin(pin) }
    private suspend fun openWithPin(pin: String): PinOpened = spaceLock.withLock {
        if (space != null) return PinOpened.Opened
        val p = spacePins(); val mine = spacesOf(saved.profile)
        for (e in p.pins) {
            val f = mine.firstOrNull { it.id == e.id } ?: continue
            val key = withContext(Dispatchers.Default) { e.unwrap(pin) } ?: continue
            // The PIN is right, but the password was changed on another device: its key no longer opens it.
            val d = withContext(Dispatchers.Default) { f.open(key) } ?: run { spacePins(p.copy(pins = p.pins - e)); return PinOpened.Changed }
            if (p.wrong > 0) spacePins(p.copy(wrong = 0))
            pinGuesses = 0
            entering { enterSpace(f, key, d) }; return PinOpened.Opened
        }
        // As long as where there is one to try.
        if (p.pins.isEmpty()) withContext(Dispatchers.Default) { passwordKey(pin, randomBytes(16), SPACE_ROUNDS) }
        val wrong = maxOf(p.wrong, pinGuesses) + 1
        pinGuesses = wrong
        if (wrong >= SPACE_PIN_TRIES) { pinGuesses = 0; spacePins(SpacePins()); return PinOpened.Forgotten }
        if (p.pins.isNotEmpty()) spacePins(p.copy(wrong = wrong))
        PinOpened.Wrong
    }
    /** Inside a space: [pin] opens it on this device from now on; null, it no longer does. */
    suspend fun setSpacePin(pin: String?) {
        val sp = space ?: return
        val p = spacePins(); val others = p.pins.filter { it.id != sp.file.id }
        spacePins(SpacePins(if (pin == null) others else others + withContext(Dispatchers.Default) { spacePinOf(sp.file.id, pin, sp.key) }, 0))
        // Made theirs: one with a PIN is kept when it locks, even with nothing in it yet.
        if (pin != null) setSpace()
    }
    private suspend fun writeSpace(f: SpaceFile) {
        val text = spaceText(f)
        withContext(Dispatchers.Default) { platform.write(spaceFileName(f.id), text) }
        if (f.id !in spaceIds()) spaceIds(spaceIds() + f.id)
        sync.spaceChanged(f.id, spaceUrl(f.id, text))
    }
    private suspend fun dropSpace(id: String, tell: Boolean = true) {
        withContext(Dispatchers.Default) { platform.write(spaceFileName(id), ""); platform.write(spaceDownloadsFile(id), ""); platform.write(spaceChaptersFile(id), "") }
        sweepSealed(id, emptySet())
        spaceIds(spaceIds() - id)
        if (tell) sync.spaceChanged(id, null)
    }

    /**
     * The password typed into the box: it opens the profile's space it is the password of, else, typed [again], makes a new one.
     * False where it opened none (and, typed once, asks for it again: the box says the same either way).
     */
    suspend fun openSpace(password: String, again: Boolean = false): Boolean = opening({
        val mine = spacesOf(saved.profile)
        withContext(Dispatchers.Default) { mine.any { it.open(spaceKeyOf(password, it)) != null } }
    }) { openWithPassword(password, again) }
    private suspend fun openWithPassword(password: String, again: Boolean): Boolean = spaceLock.withLock {
        if (space != null) return true
        val mine = spacesOf(saved.profile)
        for (f in mine) {
            val key = withContext(Dispatchers.Default) { spaceKeyOf(password, f) }
            val d = withContext(Dispatchers.Default) { f.open(key) } ?: continue
            pinGuesses = 0; spacePins().let { if (it.wrong > 0) spacePins(it.copy(wrong = 0)) }
            entering { enterSpace(f, key, d) }; return true
        }
        if (!again || password.length < SPACE_SHORTEST) return false
        val (f, key) = withContext(Dispatchers.Default) { newSpace(saved.profile, password, mine.maxByOrNull { it.at }?.way ?: SpaceWay.Hold, platform.now()) }
        withContext(Dispatchers.Default) { platform.write(spaceFileName(f.id), spaceText(f)) }
        spaceIds(spaceIds() + f.id)
        entering { enterSpace(f, key, SpaceData()) }; true
    }
    /**
     * Sync stops first, so none of what it brings lands in the space: its installs for the profile (those under way end, the rest
     * wait till it locks), and a turn under way, whose titles, lists and searches would otherwise be the space's and gone from the profile.
     */
    var spaceComing by mutableStateOf(false); private set
    /** A space locking: sync's own turns wait, as what came while it was open is put together with it ([sealedElsewhere]). */
    var spaceGoing = false; private set
    private suspend fun entering(go: suspend () -> Unit) {
        val mine = wanted()
        // Called off (the box closed, more typed) while it waits, but not halfway in.
        try { kitting.withLock { }; sync.waited(); resting.withLock { }; withContext(NonCancellable) { go() } } finally { if (mine) opened() }
    }
    /**
     * Let go of [SPACE_WAITS] after a space is asked for by its own password, PIN or face: what sync, or a space that locks, still
     * waits for on the web ([untilSpace]). A server that didn't answer held the space shut for as long, with nothing said, most
     * of all just come back to the app: a phone's connections from before are dead then (Shadow Monarch: it sometimes doesn't open).
     */
    @kotlin.concurrent.Volatile private var letGo = CompletableDeferred<Unit>()
    private var hurry: Job? = null
    /** False where one is wanted already: whoever asked first says when it is [opened]. */
    private fun wanted(): Boolean {
        if (hurry != null) return false
        spaceComing = true; val go = letGo
        hurry = scope.launch { delay(SPACE_WAITS); go.complete(Unit) }
        return true
    }
    /** Open, or called off: sync waits for its answers again. */
    private fun opened() {
        hurry?.cancel(); hurry = null; spaceComing = false
        if (letGo.isCompleted) letGo = CompletableDeferred()
        sync.takeAgain()
        if (space == null) tellUntold()
    }
    /** [go] opens a space. While one still locks, what opens is known first ([matches]): only that hurries it, never a wrong password. */
    private suspend fun <T> opening(matches: suspend () -> Boolean, go: suspend () -> T): T {
        var mine = false
        try { if (spaceLock.isLocked && matches()) mine = wanted(); return go() } finally { if (mine) opened() }
    }
    /** [what] asks the web for sync's sake: left at once ([SpaceFirst]) where a private space has waited long enough, even in a call that can't be cut short (Android's). */
    suspend fun <T> untilSpace(what: suspend () -> T): T {
        val go = letGo
        if (go.isCompleted) throw SpaceFirst()
        val asked = CoroutineScope(currentCoroutineContext().minusKey(Job) + Job()).async { runCatching { what() } }
        try { return kotlinx.coroutines.selects.select { asked.onAwait { it.getOrThrow() }; go.onAwait { throw SpaceFirst() } } } finally { asked.cancel() }
    }
    /** Search's way in: what was searched for opens a space it is the password of, where the profile's spaces open so. */
    suspend fun openSpaceBySearch(q: String): Boolean = q.length >= SPACE_SHORTEST && space == null && spaceWay == SpaceWay.Search && spacesOf(saved.profile).isNotEmpty() && openSpace(q)
    private suspend fun enterSpace(f: SpaceFile, key: ByteArray, d: SpaceData) {
        val s = saved
        // Written as it stands first: what is saved from now on is this, until the space is locked.
        withContext(Dispatchers.Default) { platform.writeJson(SAVED, json, Saved.serializer(), s) }
        // Its extensions' files, out of their sealed ones, where this device kept them.
        val kit = d.kit.copy(installed = d.kit.installed.map { i -> spacePath(i.path).let { if (it == i.path) i else i.copy(path = it) } })
        unsealPlugins(f.id, key, kit)
        // Its extensions' own settings, back in the engine before they load; Mihon's once their sources are there.
        spaceSettings = HashMap(d.settings); spaceManga = HashMap(d.mangaSettings); spaceMarks = d.marks; spaceAcross = emptyMap(); spaceTerms = d.terms; spaceBooks = d.books; BrowserSession.privately()
        for ((st, v) in d.settings) runCatching { platform.setExtensionPrefs(st, v) }
        // Its drop box: made the first time it is opened since there were drop boxes, its public half in its file for outside.
        val boxSeed = d.box?.let(::unb64u)?.takeIf { it.size == 32 } ?: randomBytes(32)
        space = OpenSpace(f.copy(box = Identity(boxSeed).key), key, s.shelf(), s.kit(), d.lockAfter, d.kept, d.pauseAway, boxSeed, s.sites, d.own)
        // Its own Secure DNS, before anything of it is asked for.
        platform.network(netPrefs)
        // Opened again before sync was told of what it held: still put together with what it was then.
        spaceBase = untold?.takeIf { it.sp.file.id == f.id }?.let { untold = null; it.base } ?: SpaceBase(f, d, key)
        finder.clear(); titles.clear(); forgetMoves()
        // Its own websites in place of the profile's; media servers stay as they are.
        change(quiet = true) { it.with(d.shelf).with(kit).copy(servers = it.servers.filter { x -> !x.kind.web } + d.sites) }
        platform.secure(true)
        // Pictures aren't kept on disk while it is open; a party under way goes on without this one.
        SpacePictures.hushed = true
        if (party.active) party.leave()
        music.together.leave()
        downloads.keepSpace = ::keepSpaceDownloads
        downloads.enter(f.id, spaceDownloads(f.id, key))
        takeSpaceChapters(f.id, key)
        turnedKit()
        // Its lists, whole again.
        if (saved.repos.isNotEmpty()) refreshRepos(quiet = true, brings = false)
        // A box made just now is kept; then what waits in it goes in.
        if (d.box == null) keepSpace()
        // Its NSFW titles from outside too: not into one just made, which a mistyped password makes, or someone trying.
        scope.launch { runCatching { takeDrops() }; if (!d.empty && space?.file?.id == f.id && space?.own?.bringNsfw == true) runCatching { bringNsfwIn(sure = true); bringLeftBooks() } }
        if (d.mangaSettings.isNotEmpty()) scope.launch { for ((m, keys) in d.mangaSettings) runCatching { val src = sources.firstOrNull { it.manga == m } ?: return@runCatching; ensure(src); for ((k, v) in keys) mangaCall("setting") { put("source", m); put("key", k); put("value", v) } } }
    }
    /** The space as this device opened it: what another device seals meanwhile is put together with it as it locks. */
    private class SpaceBase(val file: SpaceFile, val data: SpaceData, val key: ByteArray)
    private var spaceBase: SpaceBase? = null
    /**
     * A copy of the open space another device sealed since it was opened here (sync brings it, but doesn't put it in while it
     * is open; any but the one it was opened from, whatever the devices' clocks say), with what it holds: null where there is none; what it holds null where it no longer opens with its key here
     * (its password changed there). The key it was opened with is tried too, for a password changed here meanwhile.
     */
    private suspend fun sealedElsewhere(base: SpaceBase, key: ByteArray): Pair<SpaceFile, SpaceData?>? {
        val id = base.file.id
        val v = sync.state.kits[spaceKey(id)]?.takeIf { it.isNotEmpty() } ?: return null
        val f = pieced(v)?.takeIf { spaceUrl(id, it) == v }?.let(::spaceOf)?.takeIf { it.id == id && it != base.file } ?: return null
        return f to withContext(Dispatchers.Default) { f.open(key) ?: f.open(base.key) }
    }
    /** Sealed again and put away: the profile's own shelf and extensions back. One that holds nothing goes. */
    /** Whatever goes wrong while it is sealed (a sync that fails, a full disk), once it is shut the screen can be recorded again:
     *  a screen left secure refuses recordings and screenshots ("security policy") with no space open (Neko's report). */
    /** Never cut short: come back to while it locked, the app called it off halfway, its downloads and lists between the two (a user: opening it is glitchy). */
    suspend fun lockSpace() = withContext(kotlinx.coroutines.NonCancellable) { lockSpaceWhole() }
    private suspend fun lockSpaceWhole() { val was = space != null; try { lockingSpace() } finally { if (space == null) platform.secure(false) }; if (was) runCatching { keepLast() } }
    private suspend fun lockingSpace() { if (space != null) spaceLock.withLock {
        if (space == null) return
        // Its video closes and its book's place is kept while it is still open: theirs go into it, not into the profile.
        videoClosed()
        spacePlaces.clear()
        // What was streamed in it goes first, before anything slower.
        platform.videoCache?.forgetHidden()
        runCatching { books.save() }
        val sp = space ?: return
        // Its downloads stop, and their list is sealed away; one with downloads is kept.
        val got = downloads.leave(); downloads.keepSpace = null
        // Its extensions' own settings, as they are now, kept in it and taken out of the engine.
        val prefsNow = if (spaceSettings.isEmpty()) null else runCatching { platform.extensionPrefs() }.getOrNull()
        for (st in spaceSettings.keys.toList()) { val v = prefsNow?.get(st) ?: continue; spaceSettings[st] = v; runCatching { platform.setExtensionPrefs(st, v.keys.associateWith { null }) } }
        locked { platform.write(spaceDownloadsFile(sp.file.id), if (got.isEmpty()) "" else sealWith(sp.key, json.encodeToString(got))) }
        var d = sp.data(saved.shelf(), saved.kit().slim(), sp.kept || got.isNotEmpty() || saved.installed.isNotEmpty() || saved.shelf() != Shelf() || saved.sites.isNotEmpty() || spaceMarks.isNotEmpty() || spaceTerms.isNotEmpty() || spaceBooks.isNotEmpty(), spaceSettings.toMap(), spaceManga.toMap(), saved.sites, spaceMarks, spaceTerms, spaceBooks)
        spaceSettings = HashMap(); spaceManga = HashMap(); spaceMarks = emptyList(); spaceAcross = emptyMap(); spaceTerms = emptyMap(); spaceBooks = emptyMap(); BrowserSession.privately()
        val were = sources.map { it.id }.toSet()
        // Shut first, in the same step: the profile's own coming back aren't the space's to keep (they were sealed into it, as a user found).
        space = null; spaceOwed = false; platform.videoCache?.forgetHidden(); platform.network(netPrefs); change(quiet = true) { outside(it, sp) }; finder.clear(); titles.clear(); forgetMoves()
        leftSpace(were)
        forgetSpaceChapters()
        // Its extensions' files sealed, now nothing uses them.
        if (!d.empty) {
            d = d.copy(kit = sealPlugins(sp.file.id, sp.key, d.kit))
            // Their names as they are now, kept before sync is waited for: the app may be stopped there.
            val now = d; withContext(Dispatchers.Default) { platform.write(spaceFileName(sp.file.id), spaceText(sp.file.sealed(sp.key, now, platform.now()))) }
        }
        // Sealed on another device since it was opened here: the two put together, not this one over all the other did.
        val base = spaceBase?.takeIf { it.file.id == sp.file.id }; spaceBase = null
        telling(Untold(sp, d, base))
    } }
    /** A space locked here, sealed in its file, that sync hasn't been told of: it was asked for again first. Its base stays, for when it is. */
    private class Untold(val sp: OpenSpace, val d: SpaceData, val base: SpaceBase?)
    private var untold: Untold? = null
    /** Asked for again, but not opened after all: sync is told now. */
    private fun tellUntold() {
        if (untold == null) return
        // Sync's own turns wait, or an older copy of the space could take its file's place meanwhile.
        spaceGoing = true
        scope.launch { spaceLock.withLock { val u = untold; if (u != null && space == null) { untold = null; telling(u) } else spaceGoing = false } }
    }
    /** What another device sealed since is asked for and put together with it, and sync told of the whole. */
    private suspend fun telling(u: Untold) {
        val sp = u.sp; var d = u.d; val base = u.base; var file = sp.file
        var whole = true
        val there = base?.let { spaceGoing = true; try { whole = sync.caughtUp(); if (whole) sealedElsewhere(it, sp.key) else null } finally { spaceGoing = false } }
        // Asked for again meanwhile: it opens first, from its file as it is, and this is done as it locks next.
        if (!whole && !d.empty) { untold = u; platform.secure(false); turnedKit(); if (!spaceComing) tellUntold(); return }
        if (there != null) {
            val (f, theirs) = there
            if (theirs == null) {
                // Its password was changed there: that one stays, as it is, and this device's changes since go with this.
                withContext(Dispatchers.Default) { platform.write(spaceFileName(f.id), spaceText(f)) }
                platform.secure(false); turnedKit(); knowSpaceWay(); return
            }
            d = d.mergedWith(base.data, theirs)
            file = file.copy(way = merged(base.file.way, file.way, f.way), drops = mergedList(base.file.drops, file.drops, f.drops, { it }))
        }
        if (d.empty) dropSpace(sp.file.id, tell = sp.file.id in sync.state.kits.keys.map { it.removePrefix("SLV|") })
        else writeSpace(withContext(Dispatchers.Default) { file.sealed(sp.key, d, platform.now()) })
        if (there != null) knowSpaceWay()
        platform.secure(false)
        turnedKit()
    }
    /** The space's video closed, and its player gone (it keeps its place as it goes); a second at most, as nothing is drawn while the app is away. */
    private suspend fun videoClosed() { if (closeSpaceVideo?.invoke() == true) { var n = 0; while (placeNow != null && n++ < 20) delay(50) } }
    /** Out of a space: pictures kept on disk again, the links it played with forgotten, and Home's rows of its sources from before
     *  they were sealed ([were], those the profile hasn't) gone. */
    private suspend fun leftSpace(were: Set<String>) {
        keepWaiting()
        SpacePictures.hushed = false
        // Its websites' cookies and storage, kept apart from the profile's, let go (as a browser's private window when it closes).
        runCatching { PrivatePages.forget() }
        // Its music stops: what plays on would be told the lock screen by name now.
        if (music.player.playing) music.player.stop()
        lastLinks.dropSpace()
        val still = sources.map { it.id }.toSet()
        withContext(Dispatchers.Default) { for (id in were - still) runCatching { platform.dataPath(homeFile(id, null))?.let { if (platform.fileThere(it)) platform.delete(it) } } }
    }
    /** Its own settings, inside it: how it is opened, and how soon it locks. */
    fun setSpace(way: SpaceWay? = null, lockAfter: Int? = null, pauseAway: Boolean? = null, own: SpaceOwn? = null) {
        val sp = space ?: return
        space = sp.with(sp.file.copy(way = way ?: sp.file.way), lockAfter = lockAfter ?: sp.lockAfter, kept = true, pauseAway = pauseAway ?: sp.pauseAway, own = own ?: sp.own)
        if (own != null) platform.network(netPrefs)
        if (way != null) spaceWay = way
        keepSpace()
    }
    /** The space as it is now, sealed into its file: on every change while it is open. */
    private fun keepSpace() {
        val sp = space ?: return
        val d = sp.data(saved.shelf(), saved.kit().slim(), sp.kept || saved.installed.isNotEmpty() || saved.shelf() != Shelf() || saved.sites.isNotEmpty() || spaceMarks.isNotEmpty() || spaceTerms.isNotEmpty() || spaceBooks.isNotEmpty(), spaceSettings.toMap(), spaceManga.toMap(), saved.sites, spaceMarks, spaceTerms, spaceBooks)
        // Still open, asked here and not on the thread that writes, where the space may have been locked meanwhile.
        scope.launch { locked { if (space?.file?.id == sp.file.id) platform.write(spaceFileName(sp.file.id), spaceText(sp.file.sealed(sp.key, d, platform.now()))) } }
    }
    /** Taken away from inside it, with all it holds; the profile's own come back. */
    suspend fun removeSpace() {
        val sp = space ?: return
        videoClosed()
        spaceLock.withLock {
            val had = saved.installed; val were = sources.map { it.id }.toSet()
            // Its downloads, files and all; its extensions' own settings out of the engine.
            downloads.forget(downloads.leave()); downloads.keepSpace = null
            if (spaceSettings.isNotEmpty()) { val now = runCatching { platform.extensionPrefs() }.getOrNull(); for (st in spaceSettings.keys) now?.get(st)?.let { v -> runCatching { platform.setExtensionPrefs(st, v.keys.associateWith { null }) } } }
            spaceSettings = HashMap(); spaceManga = HashMap(); spaceMarks = emptyList(); spaceAcross = emptyMap(); spaceTerms = emptyMap(); spaceBooks = emptyMap(); BrowserSession.privately()
            space = null; spaceOwed = false; platform.videoCache?.forgetHidden(); platform.network(netPrefs); change(quiet = true) { outside(it, sp) }; finder.clear(); titles.clear(); forgetMoves()
            leftSpace(were)
            dropSpace(sp.file.id)
            // Its extensions' files go with it, but those the profile or another has too.
            for (i in had) if (saved.installed.none { it.path == i.path } && !usedElsewhere(i.path)) runCatching { if (loaded.remove(i.path)) unload(i.path); withContext(Dispatchers.Default) { platform.delete(i.path) } }
            platform.secure(false)
            turnedKit()
        }
        knowSpaceWay()
    }
    /** Changes the password: sealed anew with the new one. */
    suspend fun respace(password: String) {
        val sp = space ?: return
        val (f, key) = withContext(Dispatchers.Default) { newSpace(saved.profile, password, sp.file.way, platform.now()) }
        // Its drop box and what waits in it stay: they aren't sealed with the password.
        space = sp.with(f.copy(id = sp.file.id, box = sp.file.box, drops = sp.file.drops), key, kept = true)
        keepSpace()
        // Its PIN here sealed the old key: set again with the new.
        if (sp.file.id in spacePinIds) { val p = spacePins(); spacePins(p.copy(pins = p.pins.filter { it.id != sp.file.id })) }
        // So was what the finger or face keeps.
        if (spaceByFace) dropSpaceFace()
    }
    /** Extensions of the profile's own, outside the space: those that can be moved in. */
    val outsideExtensions get() = space?.outsideKit?.installed.orEmpty()
    /** Extensions moved from the profile into its space (each with its list): gone from outside, there and on the other devices. */
    fun moveIn(all: List<Installed>) {
        val sp = space ?: return
        if (all.isEmpty()) return
        val keys = all.map { it.key }.toSet()
        val k = sp.outsideKit
        val repos = all.mapNotNull { i -> k.repoOf(i)?.let { u -> k.repos.firstOrNull { it.url == u } } }.distinctBy { it.url }
        val out = k.copy(installed = k.installed.filter { it.key !in keys },
            repos = k.repos.filter { r -> r !in repos || k.installed.any { i -> i.key !in keys && k.repoOf(i) == r.url } })
        val now = sp.with(outsideKit = out, kept = true)
        // The profile's own kit changed: the others hear it, as though done outside.
        sync.noticed(outside(saved, sp), outside(saved, now))
        space = now
        change(quiet = true) { s -> s.copy(installed = s.installed + all.filter { i -> s.installed.none { it.key == i.key } }, repos = s.repos + repos.filter { r -> s.repos.none { it.url == r.url } }) }
        scope.launch { writeSaved() }
        showHome()
    }
    private fun titlesOf(s: Shelf) = (s.library + s.collections.flatMap { it.items }).distinctBy { it.key }
    /**
     * The profile's saved titles that are NSFW, while its space is open: by their source (an extension installed, or one of its
     * lists that gives a source not here), or by their genres as the library's update last read them ([Shelved.nsfw]).
     */
    suspend fun nsfwOutside(/** Only what is NSFW beyond doubt ([PluginInfo.onlyAdults]): what goes in without being asked. */ sure: Boolean = false): List<Title> {
        val sp = space ?: return emptyList()
        return nsfwOf(titlesOf(sp.outside), saved.installed + sp.outsideKit.installed, saved.repos + sp.outsideKit.repos, sure)
    }
    /** The open space's titles that nothing says are NSFW: those 1.5.1 took in for a mark on their whole source among them. */
    suspend fun othersInside(): List<Title> {
        val sp = space ?: return emptyList()
        val all = titlesOf(saved.shelf())
        val nsfw = nsfwOf(all, saved.installed + sp.outsideKit.installed, saved.repos + sp.outsideKit.repos).mapTo(HashSet()) { it.key }
        return all.filter { it.key !in nsfw }
    }
    /** Those of [titles] that are NSFW, by [installed]'s sources, [repos]' lists and their genres; [sure]: a source's mark counts only where it can't mean "has some". */
    internal suspend fun nsfwOf(titles: List<Title>, installed: List<Installed>, repos: List<Repo>, sure: Boolean = false): List<Title> {
        readChapterLog()
        val log = chapterLog
        return withContext(Dispatchers.Default) {
            fun counts(p: PluginInfo) = if (sure) p.onlyAdults else p.forAdults
            // As its list says now, where it is here: the mark it was installed with may be older.
            val adults = installed.filter { counts(listed(it, repos) ?: it.info) }.flatMap { it.sources }
            val ids = adults.mapTo(HashSet()) { it.id }; val lists = repos.distinctBy { it.url }
            val gone = HashMap<String, Boolean>()
            fun goneNsfw(source: String) = gone.getOrPut(source) { val key = goneMihonId(source) ?: return@getOrPut false; val name = goneMihonName(source)
                cameFrom(key) != CameFrom.Other && (adults.any { isImported(it, key, name) } || importedExtension(key, name, true, repos = lists)?.second?.let { counts(it) && isNamed(it, key, name) } == true) }
            titles.filter { it.source in ids || log.titles[it.key]?.nsfw == true || goneNsfw(it.source) }
        }
    }
    /**
     * Those moved from the profile into its open space, with their collections, where each was left and what was read of it; the
     * extensions they open with come too: an NSFW one moves in, one with other titles outside is installed here as well.
     */
    suspend fun bringNsfwIn(/** By itself, as the space opens: only what is NSFW beyond doubt. */ sure: Boolean = false) {
        val sp = space ?: return
        val these = nsfwOutside(sure)
        if (space?.file?.id != sp.file.id) return
        if (bringAllIn(these, emptySet())) notice = tr("{1} NSFW titles moved in", these.size)
    }
    /** [these], chosen by the person ([BringInPanel]), moved in as [bringNsfwIn] does; a collection all of whose titles go goes with them, as it is. */
    suspend fun bringIn(these: List<Title>) {
        val keys = these.mapTo(HashSet()) { it.key }
        val whole = space?.outside?.collections.orEmpty().filter { c -> c.items.isNotEmpty() && c.items.all { it.key in keys } }.mapTo(HashSet()) { it.id }
        if (bringAllIn(these, whole)) notice = tr("{1} moved in", counted(these.size, "title"))
    }
    /** The profile's bookmarks of the titles [keys] into its open space: sealed in it first, then gone from outside (the other devices too), with their pictures, which would show them there. */
    private fun bringBooksIn(keys: Set<String>) {
        if (space == null) return
        val pre = saved.profile + "|"
        val told = saved.bookmarks.filter { (k, b) -> k.startsWith(pre) && b.title.key in keys }
        if (told.isEmpty()) return
        // One it has of a chapter's start already, as a backup brought it, isn't there twice.
        spaceBooks = joinedBookmarks(told, spaceBooks)
        keepSpace()
        change { s -> s.copy(bookmarks = s.bookmarks - told.keys) }
        scope.launch { for (k in told.keys) BookmarkPictures.forget(platform, k) }
    }
    /** Bookmarks left outside by titles moved into the open space before it kept any: they named them there. Not those of a title the profile has too. */
    private fun bringLeftBooks() {
        val o = space?.outside ?: return
        val out = (titlesOf(o) + o.history.map { it.title }).mapTo(HashSet()) { it.key }
        bringBooksIn(titlesOf(saved.shelf()).mapTo(HashSet()) { it.key } - out)
    }
    /** Whether they went. [whole]: collections that go themselves, their order and the rest with them, and are no more outside. */
    private suspend fun bringAllIn(these: List<Title>, whole: Set<String>): Boolean {
        val now = space ?: return false
        if (these.isEmpty()) return false
        val keys = these.mapTo(HashSet()) { it.key }; val out = now.outside
        change { s ->
            var lists = s.collections
            for (c in out.collections) { val some = c.items.filter { it.key in keys }; if (some.isEmpty()) continue
                val had = lists.firstOrNull { it.name == c.name }
                lists = if (had != null) lists.map { l -> if (l === had) l.copy(items = l.items + some.filter { t -> l.items.none { it.key == t.key } }) else l }
                    else lists + ("c" + platform.now().toString(36) + lists.size).let { id -> if (c.id in whole) c.copy(id = id, place = 0) else OwnList(id, c.name, some, grid = c.grid, updates = c.updates) } }
            val here = s.library.mapTo(HashSet()) { it.key }; val placed = out.collections.flatMapTo(HashSet()) { c -> c.items.map { it.key } }
            val mine = out.library.mapTo(HashSet()) { it.key }
            s.copy(library = these.filter { it.key !in here && (it.key in mine || it.key !in placed) } + s.library, collections = lists,
                history = kept((s.history + out.history.filter { h -> h.title.key in keys && s.history.none { it.title.key == h.title.key } }).sortedByDescending { it.at }),
                marks = s.marks + out.marks.filterKeys { it in keys }.mapValues { (k, m) -> m + s.marks[k].orEmpty() })
        }
        // Their glossaries too, which would name them outside.
        val pre = saved.profile + "|"
        val told = saved.glossary.filterKeys { k -> k.startsWith(pre) && k.removePrefix(pre).substringBeforeLast('|') in keys }
        spaceTerms = told.mapKeys { it.key.removePrefix(pre) } + spaceTerms
        // Kept, sealed, before anything goes from outside; what the update knew of them is the space's now.
        keepSpace(); takeOut(these, whole); bringBooksIn(keys); keepChapterLog()
        if (told.isNotEmpty()) change { s -> s.copy(glossary = s.glossary - told.keys) }
        val sources = these.mapTo(HashSet()) { it.source }
        val with = now.outsideKit.installed.filter { i -> i.sources.any { it.id in sources } && saved.installed.none { it.key == i.key } }
        // One that other titles outside open with stays there, whatever its mark.
        val left = space?.let { titlesOf(it.outside) }.orEmpty().mapTo(HashSet()) { it.source }
        val (go, stay) = with.partition { i -> (listed(i, now.outsideKit.repos) ?: i.info).forAdults && i.sources.none { it.id in left } }
        moveIn(go)
        val both = stay.mapNotNull { i -> now.outsideKit.repoOf(i)?.let { u -> now.outsideKit.repos.firstOrNull { it.url == u } }?.let { it to i.info } }
        if (both.isNotEmpty()) {
            change { s -> s.copy(repos = s.repos + both.map { it.first }.distinctBy { it.url }.filter { r -> s.repos.none { it.url == r.url } }) }
            installAll(both)
        }
        // The add-ons and websites they were saved from as well: in both places, as an extension with other titles is.
        val addons = now.outsideKit.addons.filter { a -> saved.addons.none { it.base == a.base } && runCatching { addonSource(a).id }.getOrNull() in sources }
        val sites = now.outsideSites.filter { m -> m.sourceId in sources && saved.servers.none { it.id == m.id } }
        if (addons.isNotEmpty() || sites.isNotEmpty()) change { s -> s.copy(addons = s.addons + addons, servers = s.servers + sites) }
        return true
    }
    /**
     * [these] from the open space back into the profile, with their collections, where each was left and what was read of them;
     * the extensions they open with are there again too. On the other devices as well.
     */
    fun bringOut(these: List<Title>, say: Boolean = true, /** Extensions that go with them, by name, where the space has no other title of theirs. */ with: Set<String> = emptySet()): Job {
        val sp = space
        if (sp == null || these.isEmpty()) return Job().also { it.complete() }
        val keys = these.mapTo(HashSet()) { it.key }; val s = saved; val o = sp.outside
        // One the profile has already, by a source installed there and not here (or the other way round), is that one: not there twice.
        val ids = HashMap<String, String>()
        for (i in s.installed + sp.outsideKit.installed) for (x in i.sources) x.manga?.let { ids[x.id] = (if (x.anime) "ANIYOMI_" else "") + it }
        fun same(t: Title) = (goneMihonId(t.source) ?: ids[t.source])?.let { it.replace('/', '_') + "|" + t.url } ?: t.key
        val theirs = (titlesOf(o) + o.history.map { it.title }).associateBy(::same)
        fun outer(t: Title) = theirs[same(t)] ?: t
        val outerKey = (these + titlesOf(s.shelf()) + s.history.map { it.title }).filter { it.key in keys }.associate { it.key to outer(it).key }
        var lists = o.collections
        for (c in s.collections) { val some = c.items.filter { it.key in keys }.map(::outer); if (some.isEmpty()) continue
            val had = lists.firstOrNull { it.name == c.name }
            lists = if (had != null) lists.map { l -> if (l === had) l.copy(items = l.items + some.filter { t -> l.items.none { it.key == t.key } }) else l }
                else lists + OwnList("c" + platform.now().toString(36) + lists.size, c.name, some, grid = c.grid, updates = c.updates) }
        val there = o.library.mapTo(HashSet()) { it.key }
        val shelf = o.copy(library = s.library.filter { it.key in keys }.map(::outer).filter { it.key !in there } + o.library, collections = lists,
            history = kept((o.history + s.history.filter { it.title.key in keys }.map { it.copy(title = outer(it.title)) }.filter { h -> o.history.none { it.title.key == h.title.key } }).sortedByDescending { it.at }),
            marks = o.marks + s.marks.filterKeys { it in keys }.map { (k, m) -> val at = outerKey[k] ?: k; at to m + o.marks[at].orEmpty() })
        val sources = these.mapTo(HashSet()) { it.source }; val k = sp.outsideKit
        val kits = s.installed.filter { i -> i.sources.any { it.id in sources } && k.installed.none { it.key == i.key } }
        val repos = kits.mapNotNull { i -> s.repos.firstOrNull { it.url == i.repo } }.distinctBy { it.url }.filter { r -> k.repos.none { it.url == r.url } }
        val now = sp.with(outside = shelf, outsideKit = k.copy(installed = k.installed + kits, repos = k.repos + repos), kept = true)
        sync.noticed(outside(s, sp), outside(s, now))
        space = now
        val told = spaceTerms.filterKeys { it.substringBeforeLast('|') in keys }
        if (told.isNotEmpty()) { change { x -> x.copy(glossary = told.entries.associate { (k, v) -> val t = k.substringBeforeLast('|'); "${x.profile}|${outerKey[t] ?: t}|${k.substringAfterLast('|')}" to v } + x.glossary) }; spaceTerms = spaceTerms - told.keys; keepSpace() }
        // Their bookmarks, of the title as the profile has it; one it has of the same chapter's start isn't there twice.
        val books = spaceBooks.filterValues { it.title.key in keys }
        if (books.isNotEmpty()) {
            val own = books.values.associate { b -> outer(b.title).let { t -> b.copy(title = t, changed = maxOf(platform.now(), b.changed + 1)) }.let { bookmarkKeyOf(it) to it } }
            change { x -> x.copy(bookmarks = joinedBookmarks(own, x.bookmarks)) }
            spaceBooks = spaceBooks - books.keys; keepSpace()
        }
        // Written outside before they go from the space: stopped between the two, they are in both, never in neither.
        // What the library's update knew of them too, so their new chapters are still told.
        val known = chapterLog.let { l -> ChapterLog(l.titles.filterKeys { it in keys }, l.news.filter { it.key in keys }, l.at, asked = l.asked.filterKeys { it in keys }) }
        return scope.launch {
            writeSaved()
            locked {
                if (known.titles.isNotEmpty() || known.news.isNotEmpty()) {
                    val l = platform.read(CHAPTER_LOG)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<ChapterLog>(it) }.getOrNull() } ?: ChapterLog()
                    platform.write(CHAPTER_LOG, json.encodeToString(l.copy(titles = known.titles + l.titles, news = (l.news + known.news).distinctBy { it.key + "|" + it.id }, asked = known.asked + l.asked)))
                }
            }
            if (space?.file?.id != sp.file.id) return@launch
            change { x ->
                val y = x.copy(library = x.library.filter { it.key !in keys }, collections = x.collections.map { it.without(keys) }.filter { c -> c.items.isNotEmpty() || x.collections.first { it.id == c.id }.items.isEmpty() },
                    history = x.history.filter { it.title.key !in keys }, marks = x.marks - keys)
                val used = (titlesOf(y.shelf()) + y.history.map { it.title }).mapTo(HashSet()) { it.source }
                y.copy(installed = y.installed.filter { i -> i.info.internalName !in with || i.info.forAdults || i.sources.any { it.id in used } })
            }
            if (say) notice = tr("{1} titles moved out", these.size)
        }
    }
    /** [these] out of the profile while its space is open, there and on the other devices: saved nowhere, and not in its Keep watching. */
    private fun takeOut(these: List<Title>, /** Collections that go too, empty now. */ whole: Set<String> = emptySet()) {
        val sp = space ?: return
        val keys = these.mapTo(HashSet()) { it.key }
        val o = sp.outside
        if (titlesOf(o).none { it.key in keys } && o.history.none { it.title.key in keys }) return
        for (t in o.library) if (t.key in keys) sync.gone("b", t, outside = true)
        for (p in o.history) if (p.title.key in keys) sync.gone("h", p.title, outside = true)
        val now = sp.with(outside = o.copy(library = o.library.filter { it.key !in keys }, collections = o.collections.filter { it.id !in whole }.map { it.without(keys) },
            history = o.history.filter { it.title.key !in keys }, marks = o.marks - keys), kept = true)
        sync.noticed(outside(saved, sp), outside(saved, now))
        space = now
        scope.launch { writeSaved() }
    }
    /** The app was left at [awayAt]: whether the space is to lock now. */
    /** A space's downloads on this device: their list, sealed with its key; never synced (the files are this device's). */
    private fun spaceDownloadsFile(id: String) = "space-$id-here.txt"
    /** A space's titles' chapters as its library's update found them ([ChapterLog]): sealed with its key, this device's only. */
    private fun spaceChaptersFile(id: String) = "space-$id-chapters.txt"
    /** The open space's extensions' own settings ([SpaceData.settings], [SpaceData.mangaSettings]). */
    private var spaceSettings = HashMap<String, Map<String, String>>()
    private var spaceManga = HashMap<String, Map<String, JsonElement>>()
    /** An open space's own bookmarks ([SpaceData.marks]). */
    private var spaceMarks by mutableStateOf<List<SitePin>>(emptyList())
    /** Which way posters lie, chosen in an open space: until it locks, as its sources' names are never said outside it. */
    private var spaceAcross by mutableStateOf<Map<String, Boolean>>(emptyMap())
    /** Whether [of]'s titles (a source's id, or [everywhereIn]) were chosen to be laid out for landscape pictures; null, as their pictures are. */
    fun acrossOf(of: String): Boolean? = (if (space != null) spaceAcross[of] else null) ?: prefs.posters.across[of]
    /** Chosen above what Search found; the same as its pictures are ([asTheyAre]), it goes by them again. */
    fun choseAcross(of: String, across: Boolean, asTheyAre: Boolean) {
        if (space != null) spaceAcross = spaceAcross + (of to across)
        else setPrefs { p -> p.copy(posters = p.posters.copy(across = if (asTheyAre) p.posters.across - of else p.posters.across + (of to across))) }
    }
    /** An open space's novels' glossaries ([SpaceData.terms]). */
    private var spaceTerms by mutableStateOf<Map<String, Term>>(emptyMap())
    /** An open space's titles' bookmarks ([SpaceData.books]). */
    private var spaceBooks by mutableStateOf<Map<String, Bookmark>>(emptyMap())

    /** The Browser's tabs open here, the profile's (a private space's are its own, in memory only, gone when it locks). */
    val openTabs: OpenTabs get() = if (space != null) BrowserSession.privateTabs else saved.tabs[saved.profile] ?: OpenTabs()
    fun keepTabs(f: (OpenTabs) -> OpenTabs) {
        if (space != null) BrowserSession.privateTabs = f(BrowserSession.privateTabs)
        else change { s -> s.copy(tabs = s.tabs + (s.profile to f(s.tabs[s.profile] ?: OpenTabs()))) }
    }
    /** The tabs open on the profile's other devices: each device's name and its tabs; none inside a private space. */
    val tabsElsewhere: List<Pair<String, List<SitePin>>> get() = if (space != null) emptyList() else tabsThere(saved.tabsElsewhere, saved.profile, sync.state.device)
    /** The Browser's bookmarks: the profile's, a private space's its own. */
    val marks: List<SitePin> get() = if (space != null) spaceMarks else prefs.browser.marks
    fun keepMarks(f: (List<SitePin>) -> List<SitePin>) {
        if (space != null) { spaceMarks = f(spaceMarks).take(MARKS_MOST); keepSpace() }
        else setPrefs { it.copy(browser = it.browser.copy(marks = f(it.browser.marks).take(MARKS_MOST))) }
    }
    /** Home's rows of a space's source, kept sealed with it. */
    /** Home's rows of [source] kept from its last showing, in the folder of what can be thrown away ([CACHE]); a private space's ([space]) sealed. */
    private fun homeFile(source: String, space: String?) =
        if (space == null) "$CACHE/home-${source.hashCode()}.json" else "$CACHE/space-$space-home-" + sha256("$space:$source").take(16) + ".txt"
    /** Home's rows kept where they were before the [CACHE] folder (beside the app's own files, hundreds of them on a computer
     *  with many sources: Neko on Discord) moved into it once; those of sources taken away (left empty) just gone. */
    private suspend fun tidyHomeFiles() = withContext(Dispatchers.Default) {
        val dir = platform.dataPath("") ?: return@withContext
        for (f in platform.filesIn(dir)) runCatching {
            val name = fileOf(f)
            if (!OLD_HOME.matches(name)) return@runCatching
            val text = platform.read(name)
            if (!text.isNullOrEmpty() && platform.read("$CACHE/$name") == null) platform.write("$CACHE/$name", text)
            platform.delete(f)
        }
    }
    /** Pieces sync had put together or was told are gone, which were emptied but left (to 1.5.1). Before sync starts: it writes such files. One with something in it may still wait for the others. */
    private suspend fun tidyParts() = withContext(Dispatchers.Default) {
        val dir = platform.dataPath("") ?: return@withContext
        for (f in platform.filesIn(dir)) runCatching { val name = fileOf(f); if (isPart(name) && platform.read(name)?.isEmpty() == true) platform.delete(f) }
    }
    /** Home's kept rows' files (every source's, a space's too). */
    private suspend fun homeFiles() = platform.dataPath(CACHE)?.let { platform.filesIn(it) }.orEmpty().filter { OLD_HOME.matches(fileOf(it)) }
    /** Home's rows of [were] that are no longer among the sources (their extension or add-on taken away), gone with them. */
    private suspend fun dropHomeRows(were: List<String>) {
        val sp = space?.file?.id
        for (id in were - sources.map { it.id }.toSet()) runCatching { platform.dataPath(homeFile(id, sp))?.let { if (platform.fileThere(it)) platform.delete(it) } }
    }
    /** What [clearCache] would free, but for Home's kept rows (a few MB): pictures and pages read online. */
    suspend fun cacheBytes(): Long = platform.pictureBytes() + platform.pagesDirs.sumOf { platform.treeBytes(it) } + (platform.videoCache?.used() ?: 0L)
    /** Everything that loads again by itself, gone; nothing the person keeps or chose, nor downloads. */
    suspend fun clearCache() {
        platform.clearPictures()
        platform.videoCache?.clear()
        for (f in platform.pagesDirs.flatMap { platform.filesIn(it) } + homeFiles()) runCatching { platform.delete(f) }
        music.pages.clear()
    }
    private fun keepSpaceDownloads(list: List<Download>) {
        val sp = space ?: return
        val text = if (list.isEmpty()) "" else sealWith(sp.key, json.encodeToString(list))
        scope.launch { locked { if (space?.file?.id == sp.file.id) platform.write(spaceDownloadsFile(sp.file.id), text) } }
    }
    private suspend fun spaceDownloads(id: String, key: ByteArray): List<Download> = withContext(Dispatchers.Default) { platform.read(spaceDownloadsFile(id)) }
        ?.takeIf { it.isNotBlank() }?.let { unsealWith(key, it) }?.let { runCatching { json.decodeFromString<List<Download>>(it) }.getOrNull() }.orEmpty()
    /** Inside a space that pauses what plays once the app is left. */
    val pausesAway get() = space?.pauseAway == true
    fun spaceDue(awayAt: Long) = space?.let { spaceOwed || platform.now() - awayAt >= it.lockAfter * 60_000L } == true
    /** When the app was left with a space open; 0 while it is in sight ([LocksSpaceAway]). */
    internal var spaceLeftAt = 0L
    /** The screen locked while the space's video played on a TV: it locks as the app is come back to. */
    private var spaceOwed = false
    /** The video open now: this device's player, or the TV's it is cast to. Set by its page ([KeepsPlace]). */
    internal var videoNow: CastAware? = null
    /**
     * The device's screen went off or was locked: an open space locks there and then, with the app in sight or not, however long it
     * may be left otherwise (someone on Discord: After 5 minutes chosen, the phone locked and unlocked, and the space still open).
     * Its video stops too, but not one a TV plays: a phone's screen goes off by itself under that.
     */
    fun screenLocked() {
        val sp = space ?: return
        if (!sp.own.lockWithScreen) return
        val nav = keptNav?.second
        if (videoNow?.casting == true && (nav == null || nav.spaceVideo)) { spaceOwed = true; return }
        scope.launch {
            // Its place kept and its sound gone now: put away, the page isn't drawn again, nor its player let go, until the app is back.
            runCatching { placeNow?.invoke() }
            if (nav?.spaceVideo == true) runCatching { videoNow?.pause() }
            nav?.closeSpaceVideo(); nav?.spaceShut()
            lockSpace()
        }
    }
    /** Spaces of a profile taken away go with it. */
    private suspend fun dropSpacesOf(profile: String) { for (f in spacesOf(profile)) dropSpace(f.id) }
    /** Its password forgotten: the profile's private spaces taken away, here and on the other devices, without opening them. */
    suspend fun forgetSpaces() { lockSpace(); dropSpacesOf(saved.profile); knowSpaceWay() }
    /** For sync: each space here, by the address of its text. */
    suspend fun spaceEntries(): Map<String, String> = spaceIds().mapNotNull { id -> withContext(Dispatchers.Default) { platform.read(spaceFileName(id)) }?.takeIf { it.isNotBlank() }?.let { spaceKey(id) to spaceUrl(id, it) } }.toMap()
    /** Each space's text here, for sync's pieces. */
    suspend fun spaceFiles(): Map<String, String> = spaceIds().mapNotNull { id -> withContext(Dispatchers.Default) { platform.read(spaceFileName(id)) }?.takeIf { it.isNotBlank() }?.let { spaceUrl(id, it) to spaceFileName(id) } }.toMap()
    // A Nuvio collection (Kaptain's Collection makes them): each profile's own, kept packed in its file, in Explore among films and shows.

    /** The collection of the profile in use, as its file has it. */
    var nuvio by mutableStateOf<List<NuvioRow>>(emptyList()); private set
    private var nuvioOf: String? = null
    /** Read for the profile in use, once (again, where [again]). */
    suspend fun loadNuvio(again: Boolean = false) {
        val p = saved.profile
        if (!again && nuvioOf == p) return
        nuvioOf = p; val at = ++nuvioKept
        // A profile that never had one of its own has the one StreamLah comes with; one taken away stays away (its file empty).
        val read = withContext(Dispatchers.Default) { platform.read(nuvioFile(p))?.let(::unpackNuvio) ?: if (platform.read(nuvioFile(p)) == null) builtInNuvio() else null }.orEmpty()
        // One imported or taken away while this was read (Explore opening as it is imported) is what stays: not the one read before it.
        if (at == nuvioKept) nuvio = read
    }
    /** Counts what set [nuvio]: a reading finished after a newer one, or after a collection was kept, is left out. */
    private var nuvioKept = 0
    private var builtIn: List<NuvioRow>? = null
    /** The collection StreamLah comes with (files/nuvio/collection.txt), for a profile with none of its own: never written, synced or backed up. */
    suspend fun builtInNuvio(): List<NuvioRow> = builtIn ?: (runCatching { unpackNuvio(com.streamlah.res.Res.readBytes("files/nuvio/collection.txt").decodeToString()) }.getOrNull().orEmpty()).also { builtIn = it }
    /** A collection file of Nuvio's, for the profile in use, in place of one it had: its rows, null when it isn't one. */
    suspend fun importNuvio(text: String): List<NuvioRow>? {
        val rows = withContext(Dispatchers.Default) { parseNuvioCollection(text) } ?: return null
        keepNuvio(saved.profile, rows); return rows
    }
    /** The profile's collection taken away, here and on the other devices. */
    suspend fun dropNuvio() = keepNuvio(saved.profile, null)
    private suspend fun keepNuvio(profile: String, rows: List<NuvioRow>?, tell: Boolean = true) {
        val packed = withContext(Dispatchers.Default) { rows?.let(::packNuvio) }
        withContext(Dispatchers.Default) { platform.write(nuvioFile(profile), packed.orEmpty()) }
        if (profile == saved.profile) { nuvio = rows.orEmpty(); nuvioOf = profile; nuvioKept++ }
        if (tell) sync.nuvioChanged(profile, packed?.let(::nuvioUrl))
    }
    private suspend fun nuvioTexts(): Map<String, String> = withContext(Dispatchers.Default) { profiles.mapNotNull { p -> platform.read(nuvioFile(p.id))?.takeIf { it.isNotBlank() }?.let { p.id to it } }.toMap() }
    /** For sync: each profile's collection here, by the address of its text. */
    suspend fun nuvioEntries(): Map<String, String> = nuvioTexts().entries.associate { (p, text) -> nuvioRowsKey(p) to nuvioUrl(text) }
    /** Each collection's text here, for sync's pieces. */
    suspend fun nuvioFiles(): Map<String, String> = nuvioTexts().entries.associate { (p, text) -> nuvioUrl(text) to nuvioFile(p) }
    /** Collections from the other devices: taken away, or put together here once all their pieces have come. */
    private suspend fun takeNuvio(want: Map<String, String>) {
        // Nothing of collections came: no file is read.
        if (want.keys.none { it.startsWith("SLM|") }) return
        for (p in profiles) {
            val v = want[nuvioRowsKey(p.id)] ?: continue
            val here = withContext(Dispatchers.Default) { platform.read(nuvioFile(p.id)) }?.takeIf { it.isNotBlank() }
            if (v.isEmpty()) { if (here != null) keepNuvio(p.id, null, tell = false); continue }
            if (here != null && nuvioUrl(here) == v) continue
            val text = pieced(v)?.takeIf { nuvioUrl(it) == v } ?: continue
            val rows = withContext(Dispatchers.Default) { unpackNuvio(text) } ?: continue
            keepNuvio(p.id, rows, tell = false)
        }
    }

    // Subtitles' letters: StreamLah's own fonts and the person's own font file, written as files the players are given ([SubFont]).

    /** The font file the players use now ([readySubFont]); null for the three every device has, or where it isn't here. */
    var subFont by mutableStateOf<SubFont?>(null); private set
    /**
     * A font file of the person's own, one for all profiles, on every device: kept as [file], its [entry] in sync saying which font it is, its text going in
     * pieces (one over [SUB_FONT_MOST] stays on its device), and in backups.
     */
    inner class OwnFont(private val file: String, private val entry: String) {
        /** The one here: the address of its text ([subFontUrl]) and its family's name; null for none. */
        var font by mutableStateOf<Pair<String, String>?>(null); private set
        /** Whether the one chosen is on this device: the one the others last said, where it isn't still coming. */
        val here get() = font != null && (!sync.on || sync.state.kits[entry].let { it.isNullOrEmpty() || it == font?.first })
        private fun of(text: String?): Pair<String, String>? = text?.takeIf { it.isNotBlank() }?.let { t ->
            runCatching { fontFamilyName(kotlin.io.encoding.Base64.decode(t)) }.getOrNull()?.let { subFontUrl(t) to it } }
        /** [font] as its file has it, read once. */
        suspend fun load() { if (font == null) font = withContext(Dispatchers.Default) { of(platform.read(file)) } }
        suspend fun bytes(): ByteArray? = platform.read(file)?.let { t -> runCatching { kotlin.io.encoding.Base64.decode(t) }.getOrNull() }
        suspend fun keep(text: String, family: String, tell: Boolean = true) {
            withContext(Dispatchers.Default) { platform.write(file, text) }
            val url = subFontUrl(text)
            font = url to family
            if (tell) sync.ownFontChanged(entry, url)
        }
        /** For sync: the one here, by the address of its text. */
        suspend fun entries(): Map<String, String> { load(); return font?.let { mapOf(entry to it.first) }.orEmpty() }
        /** Its text here, for sync's pieces. */
        suspend fun files(): Map<String, String> { load(); return font?.let { mapOf(it.first to file) }.orEmpty() }
        /** One from another device, put together here once all its pieces have come (one too big for sync never does: it is chosen there again). True where it is new here. */
        suspend fun take(want: Map<String, String>): Boolean {
            val v = want[entry]?.takeIf { it.isNotEmpty() } ?: return false
            load()
            if (font?.first == v) return false
            // The same file may be the other's here already (subtitles and novels in one font): its pieces came once.
            val text = listOf(SUB_FONT_FILE, BOOK_FONT_FILE).filter { it != file }.firstNotNullOfOrNull { f -> withContext(Dispatchers.Default) { platform.read(f)?.takeIf { subFontUrl(it) == v } } }
                ?: pieced(v)?.takeIf { subFontUrl(it) == v } ?: return false
            keep(text, withContext(Dispatchers.Default) { of(text) }?.second ?: return false, tell = false)
            return true
        }
        suspend fun backup(): Map<String, String> = withContext(Dispatchers.Default) { platform.read(file)?.takeIf { it.isNotBlank() }?.let { mapOf(file to it) }.orEmpty() }
        suspend fun restore(files: Map<String, String>) { files[file]?.let { text -> withContext(Dispatchers.Default) { of(text) }?.let { keep(text, it.second) } } }
    }
    /** Subtitles' own font, and novels'. */
    val subtitleFont = OwnFont(SUB_FONT_FILE, SUB_FONT_ENTRY); val bookFont = OwnFont(BOOK_FONT_FILE, BOOK_FONT_ENTRY)
    val ownFont get() = subtitleFont.font
    val ownFontHere get() = subtitleFont.here
    suspend fun loadOwnFont() = subtitleFont.load()
    private val subFonts = Mutex()
    /** [subFont] made ready for [l]: its files written into [SUB_FONT_DIR] where they aren't yet. */
    suspend fun readySubFont(l: Letters) { loadOwnFont(); subFonts.withLock { subFont = withContext(Dispatchers.Default) { subFontFor(l) } } }
    private suspend fun subFontFor(l: Letters): SubFont? {
        // A folder for each font: mpv reads a folder once when it is given it, so another font is another folder.
        val base = platform.dataPath(SUB_FONT_DIR) ?: return null
        suspend fun file(path: String, bytes: suspend () -> ByteArray?): String? {
            if (platform.fileThere(path)) return path
            val b = bytes() ?: return null
            return runCatching { platform.writeBytes(path, b); path }.getOrNull()
        }
        bundledSubFont(l)?.let { (plain, bold) ->
            val dir = "$base/${l.name.lowercase()}"
            fun res(n: String): suspend () -> ByteArray? = { runCatching { com.streamlah.res.Res.readBytes("font/$n.ttf") }.getOrNull() }
            val r = file("$dir/$plain.ttf", res(plain)) ?: return null
            val b = file("$dir/$bold.ttf", res(bold)) ?: return null
            return platform.readBytes(r)?.let(::fontFamilyName)?.let { SubFont(it, r, b, dir) }
        }
        if (l != Letters.Own || !ownFontHere) return null
        val (url, family) = ownFont ?: return null
        val dir = "$base/own/" + url.removePrefix("font:").take(16)
        val path = "$dir/own.font"
        // An own font chosen before is taken away first.
        if (!platform.fileThere(path)) platform.deleteTree("$base/own")
        file(path) { subtitleFont.bytes() } ?: return null
        return SubFont(family, path, path, dir)
    }
    /** [bytes] as the person's own font for subtitles, chosen now, on every device; what is wrong with it where it can't be ([SUB_FONT_MOST] is only for sync). */
    suspend fun keepOwnFont(bytes: ByteArray): String? {
        val family = withContext(Dispatchers.Default) { fontFamilyName(bytes) } ?: return tr("That isn't a TTF or OTF font")
        val text = withContext(Dispatchers.Default) { kotlin.io.encoding.Base64.encode(bytes) }
        subtitleFont.keep(text, family)
        setPrefs { it.copy(font = Letters.Own) }
        readySubFont(Letters.Own)
        return null
    }
    /** Novels' own font, to draw with ([readyBookFamily]); null where there is none here, or it can't be drawn. */
    var bookFamily by mutableStateOf<androidx.compose.ui.text.font.FontFamily?>(null); private set
    private var bookFamilyOf: String? = null
    private val bookFonts = Mutex()
    /** [bookFamily] made ready from the own font here, once for each. */
    suspend fun readyBookFamily() = bookFonts.withLock {
        bookFont.load()
        val url = bookFont.font?.first?.takeIf { bookFont.here }
        if (url == null) { bookFamily = null; bookFamilyOf = null; return@withLock }
        if (bookFamilyOf == url) return@withLock
        bookFamily = withContext(Dispatchers.Default) { bookFont.bytes()?.let { bookFamilyFrom(url, it) } }; bookFamilyOf = url
    }
    /** The font of [bytes], its file written for Android to letter from; one chosen before is taken away. */
    private suspend fun bookFamilyFrom(url: String, bytes: ByteArray): androidx.compose.ui.text.font.FontFamily? {
        val base = platform.dataPath(BOOK_FONT_DIR) ?: return null
        val path = "$base/" + url.removePrefix("font:").take(16) + "/own.font"
        if (!platform.fileThere(path)) { platform.deleteTree(base); runCatching { platform.writeBytes(path, bytes) }.getOrElse { return null } }
        return subFontFamily(path, bytes)
    }
    /** [bytes] as the person's own font for novels, chosen now, on every device; what is wrong with it where it can't be. */
    suspend fun keepBookFont(bytes: ByteArray): String? {
        val wrong = tr("That isn't a TTF or OTF font")
        val family = withContext(Dispatchers.Default) { fontFamilyName(bytes) } ?: return wrong
        val text = withContext(Dispatchers.Default) { kotlin.io.encoding.Base64.encode(bytes) }
        val url = subFontUrl(text)
        // Tried before it is kept: a broken one would leave novels without the font chosen before.
        bookFonts.withLock {
            val drawn = withContext(Dispatchers.Default) { bookFamilyFrom(url, bytes) } ?: run { bookFamilyOf = null; return wrong }
            bookFont.keep(text, family); bookFamily = drawn; bookFamilyOf = url
        }
        setPrefs { it.withBookLetters(BookLetters.Own) }
        return null
    }
    /** Whether this device can ask [a]: TMDB with a key, Trakt with this app's id for it, an add-on that is installed and on. */
    fun canAsk(a: NuvioAsk) = if (a.tmdb) explore.hasKey else if (a.trakt != null) TrackerIds.trakt.isNotEmpty() else a.addonFor(addonsOn) != null
    /** The collection's rows as they show here: only the folders with a search this device can ask, and only what they can. */
    fun nuvioShown(rows: List<NuvioRow> = nuvio): List<NuvioRow> = rows.map { r -> r.copy(folders = r.folders.mapNotNull { f -> f.asks.filter(::canAsk).takeIf { it.isNotEmpty() }?.let { f.copy(asks = it) } }) }.filter { it.folders.isNotEmpty() }
    /** Folders of [rows] that need an add-on this device hasn't, and nothing else. */
    fun nuvioWanting(rows: List<NuvioRow>) = rows.sumOf { r -> r.folders.count { f -> f.asks.none(::canAsk) && f.asks.any { it.catalog != null } } }
    /** A page of one of a folder's searches. */
    suspend fun nuvioPage(a: NuvioAsk, n: Int): Page {
        if (a.catalog == null) return explore.nuvioPage(a, n)
        val addon = a.addonFor(addonsOn) ?: return Page(emptyList(), false)
        val c = addon.catalogs.first { it.id == a.catalog && (it.type == a.kind || a.kind.isEmpty()) }
        return addonPage(addonSource(addon), c, n)
    }
    /**
     * Explore's Add-ons: the rows of [types] of each add-on that is on, as its source on Home has them (Cinemeta's for one that only
     * plays, so Pengu Play's titles are its own and play through it), each with its add-on.
     */
    fun addonShelves(types: Set<String>): List<AddonRow> = addonsOn.flatMap { a -> rowsOf(a).filter { !it.needs && exploredAs(it.type) in types }.map { c -> AddonRow(a, c, a.base + "|" + c.type + "|" + c.id) } }
    /** A tracker's title ([TRACKED]) as AniList, TMDB or MangaBaka has it: by its number there or MyAnimeList's, else the very same name near its year. Null where neither has it. */
    suspend fun catalogued(t: Title): Title? {
        val anime = t.type == "Anime" || t.type == "AnimeMovie" || t.type == "OVA"
        fun ani(id: Any) = t.copy(source = ANILIST, url = "$id")
        if (t.url.startsWith("anilist-manga/")) return ani(t.url.substringAfter('/'))
        if (t.url.startsWith("mal/") || t.url.startsWith("mal-manga/")) t.url.substringAfter('/').toIntOrNull()?.let { mal -> aniIds(platform, listOf(mal), t.read)[mal]?.let { return ani(it) }; if (t.read) return bakaOfMal(platform, mal) }
        if (t.ofBaka) return t.copy(source = BAKA, url = t.url.substringAfter('/'))
        if (t.read) return null
        if (anime) return explore.animeNamed(t.name, t.year)?.let { ani(it) }
        return explore.lookUp(t.name, t.year, !t.isFilm)?.let { t.copy(source = TMDB, url = (if (t.isFilm) "movie/" else "tv/") + it.tmdb) }
    }

    /** A page of one of [addonShelves]. */
    suspend fun addonShelfPage(r: AddonRow, n: Int): Page = addonPage(addonSource(r.addon), r.catalog, n, r.genre)
    /** The add-ons' catalogs that can be asked by a genre, by the add-on's address, each with the genres it lists: as their manifests say now, read once a run. */
    var addonGenres by mutableStateOf<Map<String, List<Pair<AddonRow, List<String>>>>>(emptyMap()); private set
    suspend fun loadAddonGenres() = coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val cinemeta = if (addonsOn.none { it.browses && it.base !in addonGenres }) null else async(Dispatchers.Default) { runCatching { platform.fetch("$CINEMETA/manifest.json") }.getOrNull() }
        for (a in addonsOn) if (a.base !in addonGenres && (a.browses || a.catalogs.isNotEmpty())) launch {
            val got = try { gate.withPermit { withContext(Dispatchers.Default) {
                // One that only plays has Cinemeta's rows here, and its genres with them.
                if (a.browses) cinemeta?.await()?.let(::parseGenres)?.map { (c, g) -> c.copy(at = CINEMETA) to g } else parseGenres(platform.fetch("${a.base}/manifest.json"))
            } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@launch
            addonGenres = addonGenres + (a.base to got.map { (c, g) -> AddonRow(a, c, a.base + "|" + c.type + "|" + c.id) to g })
        }
    }
    /** Those of [types], as [addonShelves] has the rows. */
    fun addonAsked(types: Set<String>): List<Pair<AddonRow, List<String>>> = addonsOn.flatMap { a -> addonGenres[a.base].orEmpty().filter { exploredAs(it.first.catalog.type) in types } }
    /** One of a CloudStream source's rows by its name, its first page; null where nothing came. */
    suspend fun sectionRow(source: Source, section: String): Row? {
        if (!inEngine(source)) return null
        var n = 0; while (!platform.engineRoom && n++ < 5) delay(1_000); if (!platform.engineRoom) return null
        val path = ensure(source)
        return withContext(Dispatchers.Default) {
            call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); put("section", section) }.arr("sections").map { it.jsonObject }.mapNotNull { o ->
                val items = o.arr("items").mapNotNull { title(it.jsonObject, source) }.distinctBy { it.url }
                if (items.isEmpty()) null else Row(o.str("name") ?: section, items, section, o.flag("hasNext"))
            }.let { l -> l.firstOrNull { it.name == section } ?: l.firstOrNull() }
        }
    }

    /** Spaces from the other devices: taken away, or put together here once all their pieces have come. Not while one is open. */
    private suspend fun takeSpaces(want: Map<String, String>) {
        if (space != null || spaceGoing) return
        for ((k, v) in want) {
            if (!k.startsWith("SLV|")) continue
            val id = k.removePrefix("SLV|")
            val here = withContext(Dispatchers.Default) { platform.read(spaceFileName(id)) }?.takeIf { it.isNotBlank() }
            if (v.isEmpty()) { if (here != null) dropSpace(id, tell = false); continue }
            if (here != null && spaceUrl(id, here) == v) continue
            val text = pieced(v)?.takeIf { spaceUrl(id, it) == v && spaceOf(it)?.id == id } ?: continue
            withContext(Dispatchers.Default) { platform.write(spaceFileName(id), text) }
            if (id !in spaceIds()) spaceIds(spaceIds() + id)
        }
        knowSpaceWay()
    }
    /** A locked backup carries the spaces, sealed as they are; one without a password, nothing of them. */
    private suspend fun spaceBackup(): Map<String, String> = spaceIds().mapNotNull { id -> withContext(Dispatchers.Default) { platform.read(spaceFileName(id)) }?.takeIf { it.isNotBlank() }?.let { spaceFileName(id) to it } }.toMap()

    // A space's extension files: sealed with its key while it is locked, under names that say nothing (its own start, then a hash
    // of the file's name), and the file itself gone; opened again as the space is. One installed there is sealed as it is installed
    // ([sealNow]): the app may be stopped before the space locks, as Android does, and its open file goes at the next start. While open, those installed there are named
    // "sp" and 16 letters, which nothing else is: any of those found as the app starts (it stopped while one was open) go.
    private fun fileOf(path: String) = path.substring(maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1)
    private fun folderOf(path: String) = path.substring(0, maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1)
    private fun sealedStart(id: String) = "x" + sha256("streamlah-space-files:$id").take(12)
    private fun sealedPath(id: String, path: String) = folderOf(path) + sealedStart(id) + sha256("streamlah-space-file:$id:${fileOf(path)}").take(20) + ".slp"
    /** A new extension's file inside a space: a name that says nothing of it. */
    private fun hiddenPluginName(ext: String) = "sp" + randomBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } + ext
    private val openedFile = Regex("sp[0-9a-f]{16}\\.(cs3|apk|jar|sky|js|vega|aix)")
    private suspend fun unload(path: String) { if (path.endsWith(".apk") || path.endsWith(".jar")) mangaCall("unload") { put("path", path) } else call("unloadPlugin") { put("path", path) } }
    /** An extension just installed in the open space: a sealed copy of its file kept from now on, not only once it locks. */
    private suspend fun sealNow(path: String) {
        val sp = space ?: return
        if (!openedFile.matches(fileOf(path))) return
        try { withContext(Dispatchers.Default) { platform.readBytes(path)?.let { platform.writeBytes(sealedPath(sp.file.id, path), sealBytes(sp.key, it)) } } }
        catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    /** On locking: each of the space's own extension files sealed and taken away, named anew where its name said what it is. One the
     *  profile or another has too stays as it is. The kit, with the names they have now. */
    private suspend fun sealPlugins(id: String, key: ByteArray, k: Kit): Kit {
        val kept = HashSet<String>()
        val installed = k.installed.map { i ->
            if (saved.installed.any { it.path == i.path } || usedElsewhere(i.path)) return@map i
            try {
                runCatching { if (loaded.remove(i.path)) unload(i.path) }
                val bytes = withContext(Dispatchers.Default) { platform.readBytes(i.path) }
                if (bytes == null) { if (platform.fileThere(sealedPath(id, i.path))) kept += sealedPath(id, i.path); return@map i }
                val now = if (openedFile.matches(fileOf(i.path))) i.path else folderOf(i.path) + hiddenPluginName("." + fileOf(i.path).substringAfterLast('.'))
                withContext(Dispatchers.Default) { platform.writeBytes(sealedPath(id, now), sealBytes(key, bytes)); platform.delete(i.path) }
                kept += sealedPath(id, now)
                i.copy(path = now)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { i }
        }
        sweepSealed(id, kept)
        return k.copy(installed = installed)
    }
    /** A space's extension file where this device keeps it: one installed on another (a Mac's path on an iPhone) is put in this
     *  one's folder under the same name, and fetched there again when used (orFetched), as it was never sealed here. */
    private fun spacePath(path: String): String {
        val p = platform.here(path); val dir = platform.pluginDir ?: return p
        val folder = folderOf(p).trimEnd('/', '\\')
        return if (folder.isEmpty() || folder == dir.trimEnd('/', '\\') || platform.fileThere(p)) p else dir.trimEnd('/', '\\') + (if ('\\' in dir && '/' !in dir) "\\" else "/") + fileOf(p)
    }
    /** On opening: each extension file of the space's that isn't here, out of its sealed one. One that can't be is fetched again when used. */
    private suspend fun unsealPlugins(id: String, key: ByteArray, k: Kit) {
        for (i in k.installed) if (!platform.fileThere(i.path)) try {
            val b = withContext(Dispatchers.Default) { platform.readBytes(sealedPath(id, i.path)) } ?: continue
            unsealBytes(key, b)?.let { withContext(Dispatchers.Default) { platform.writeBytes(i.path, it) } }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    /** The space's sealed files but those [kept]. */
    private suspend fun sweepSealed(id: String, kept: Set<String>) {
        val dir = platform.pluginDir ?: return
        withContext(Dispatchers.Default) { for (f in platform.filesIn(dir)) if (fileOf(f).startsWith(sealedStart(id)) && f !in kept && kept.none { fileOf(it) == fileOf(f) }) runCatching { platform.delete(f) } }
    }
    /** Extension files left open by a space when the app stopped: none is open as it starts. */
    private suspend fun sweepOpened() {
        val dir = platform.pluginDir ?: return
        withContext(Dispatchers.Default) { for (f in platform.filesIn(dir)) if (openedFile.matches(fileOf(f))) runCatching { platform.delete(f) } }
    }

    private suspend fun readKit(file: String): Kit {
        val k = platform.read(file)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Kit>(it) }.getOrNull() } ?: return Kit()
        return k.copy(installed = k.installed.map { i -> platform.here(i.path).let { if (it == i.path) i else i.copy(path = it) } })
    }
    /** [p]'s extensions, wherever they are kept now. */
    private suspend fun kitOf(p: Profile): Kit = if (kitFile(p) == kitFile(profile)) saved.kit() else withContext(Dispatchers.Default) { readKit(kitFile(p)) }
    /** Other extensions are in use: what was found and shown with the last ones goes. */
    private fun turnedKit() {
        known.clear()
        val now = saved.installed.map { it.path }.toSet()
        val gone = loaded.filter { it !in now }
        scope.launch { for (path in gone) runCatching { if (loaded.remove(path)) unload(path) } }
        showHome()
    }
    /** An extension's file is shared by every profile that has it: it goes only with the last. */
    private suspend fun usedElsewhere(path: String): Boolean {
        // Those that share keep theirs in their file even while nobody does.
        val files = profiles.map { kitFile(it) }.toSet() + SHARED_KIT - kitFile(profile)
        if (space?.outsideKit?.installed?.any { it.path == path } == true) return true
        return withContext(Dispatchers.Default) { files.any { f -> readKit(f).installed.any { it.path == path } } }
    }
    /** Takes away a kit that isn't in use, and the files of extensions nobody else has. */
    private suspend fun dropKit(file: String) {
        val k = withContext(Dispatchers.Default) { readKit(file).also { platform.write(file, "") } }
        val still = saved.installed.map { it.path }.toSet()
        for (i in k.installed) if (i.path !in still && !usedElsewhere(i.path)) withContext(Dispatchers.Default) { platform.delete(i.path) }
    }
    suspend fun shelfOf(id: String): Shelf = if (id == saved.profile) saved.shelf() else withContext(Dispatchers.Default) { platform.read(shelfFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Shelf>(it) }.getOrNull() } ?: Shelf() }
    private fun Shelf.taking(a: Arrived, n: SourceNames): Shelf {
        var h = history; var l = library
        for ((key, o) in a.history) {
            val p = o?.let { progress(it, n) }
            h = h.filter { x -> if (p != null) x.title.key != p.title.key else syncKey(x.title.url) != key || o != null && n.source(o.text("provider"))?.id != x.title.source } + listOfNotNull(p?.let { new -> val old = history.firstOrNull { it.title.key == new.title.key }; new.copy(title = old?.title ?: new.title, art = keptArt(new, old), backdrop = new.backdrop ?: old?.backdrop) })
        }
        for ((key, o) in a.library) {
            val t = o?.let { bookmark(it, n) }
            if (t != null) { if (l.none { it.key == t.key }) l = listOf(t) + l } else if (o == null) l = l.filter { syncKey(it.url) != key }
        }
        // Manga, which only StreamLah keeps: whole, by its title's key.
        for ((k, p) in a.readings) h = if (p == null) h.filter { md5(it.title.key) != k } else if (h.any { it.title.key == p.title.key && it.at >= p.at }) h else h.filter { it.title.key != p.title.key } + p
        for ((k, t) in a.books) l = if (t == null) l.filter { md5(it.key) != k } else if (l.any { it.key == t.key }) l else listOf(t) + l
        val m = LinkedHashMap(marks)
        for ((key, got) in a.pages) { val own = m[key].orEmpty(); m[key] = own + got.mapValues { (k, v) -> maxOf(v, own[k] ?: 0f) } }
        for (o in a.marks) marks(o, n)?.let { (key, got) -> val own = m[key].orEmpty(); m[key] = own + got.mapValues { (k, v) -> maxOf(v, own[k] ?: 0f) } }
        return copy(history = kept(h.sortedByDescending { it.at }), library = l, marks = m)
    }
    /** From other devices. */
    suspend fun arrived(people: Map<String, JsonObject?>, by: Map<String, Arrived>, keys: Keys, n: SourceNames) {
        if (people.isNotEmpty()) {
            val lost = people.filterValues { it == null }.keys - MAIN
            val ownKits = profiles.filter { it.id in lost && it.ownExtensions }
            val lostPhotos = profiles.filter { it.id in lost }.mapNotNull { it.photo }
            if (saved.profile in lost) turnTo(MAIN)
            change(quiet = true) { s ->
                var all = profiles
                for ((id, o) in people) if (o != null) profile(o, all.firstOrNull { it.id == id })?.let { p -> all = all.filter { it.id != p.id } + p } else if (id != MAIN) all = all.filter { it.id != id }
                val mine = all.firstOrNull { it.id == s.profile }
                // Its look, as changed on another device.
                val looked = (mine?.look?.takeIf { it != LookCode.write(s.prefs) }?.let { LookCode.read(it) }?.let { LookCode.apply(s.prefs, it) } ?: s.prefs)
                    // Its player's look too.
                    .let { q -> PlayerStyle.read(mine?.player)?.takeIf { it != q.playerStyle() }?.let { q.withStyle(it) } ?: q }
                s.copy(profiles = ordered(all), prefs = looked.copy(room = mine?.room ?: s.prefs.room, accent = mine?.accent ?: s.prefs.accent))
            }
            for (id in lost) { withContext(Dispatchers.Default) { platform.write(shelfFile(id), "") }; trackers.forgetProfile(id); mangaTrack.forgetProfile(id); friends.dropHere(id) }
            for (p in ownKits) dropKit(kitFile(p))
            lostPhotos.forEach(::dropPhoto)
        }
        for ((id, a) in by) {
            if (id == saved.profile) change(quiet = true) { s -> s.with(s.shelf().taking(a, n)) }
            else { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.taking(a, n))) } }
        }
        if (keys != saved.keys) change(quiet = true) { it.copy(keys = keys) }
    }
    suspend fun arrivedLists(by: Map<String, Lists>) {
        fun apply(cs: List<OwnList>, l: Lists): List<OwnList> {
            val m = LinkedHashMap<String, OwnList>(); cs.forEach { m[it.id] = it }
            for ((id, name) in l.names) if (name == null) m.remove(id) else m[id] = m[id]?.copy(name = name) ?: OwnList(id, name)
            for ((id, items) in l.items) {
                if (id in l.names && l.names[id] == null) continue
                var c = m[id] ?: OwnList(id, "")
                for ((k, t) in items) c = if (t == null) c.copy(items = c.items.filter { md5(it.key) != k }) else if (c.items.any { it.key == t.key }) c else c.copy(items = listOf(t) + c.items)
                m[id] = c
            }
            return m.values.toList()
        }
        for ((id, l) in by) {
            if (id == saved.profile) change(quiet = true) { s -> s.copy(collections = apply(s.collections, l)) }
            else if (profiles.any { it.id == id }) { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.copy(collections = apply(s.collections, l)))) } }
        }
    }
    /** Music that came from other devices, by profile: entries by key, null for gone. */
    suspend fun arrivedMusic(by: Map<String, Map<String, String?>>) {
        for ((id, came) in by) {
            if (id == saved.profile) { change(quiet = true) { s -> s.copy(music = s.music.taking(came)) }; music.fetchWanted(); ownSongs.listsChanged() }
            else if (profiles.any { it.id == id }) { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.copy(music = s.music.taking(came)))) } }
        }
    }
    /** Everything here that brings titles, of every profile, as sync's entries. */
    suspend fun kitEntriesAll(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in profiles.distinctBy { kitFile(it) }) out += kitEntries(kitId(p), kitOf(p))
        for (p in profiles) shelfOf(p.id).let { out += orderEntries(p.id, it.collections); out += planEntries(p.id, it.plans) }
        val s = saved
        val secrets = withContext(Dispatchers.Default) { secretNames(profiles, s.servers).mapNotNull { n -> platform.secret(n)?.let { secretKey(n) to secretEntry(n, it) } } }
        return out + playlistEntries(s.playlists) + musicListEntries(s.musicLists, s.musicPlugins) + (LIVE_ENTRY to liveEntry(s)) + liveOwnEntries(s) + liveKeptEntries(s.liveKept) + serverEntries(s.servers) + secrets + (PREFS_ENTRY to personal(prefs)) + profilePrefsEntries(s) + nameEntries(prefs.deviceNames) +
            matchEntries(s.matches) + ownCoverEntries(s.ownCovers) + ownEntries(profiles) + photoEntries(profiles) + (searchKey(s.profile) to searchEntry(s.searches)) + watchEntries(s.watched) + listenEntries(s.listened) + pickEntries(s.picks) + doneEntries(s.done) + bookmarkEntries(s.bookmarks) + termEntries(s.glossary) + remoteEntries(s.remotes) + tasteEntries(s.taste) + placeMarkEntries(s.placeMarks) + forYouEntries(profiles, s.forYouOff) + rateEntries(s.rateAway) + friends.entriesAll() +
            tallyEntries(s.tallies) + lookEntries(s.looks) + spaceEntries() + nuvioEntries() + subtitleFont.entries() + bookFont.entries() + ownMpv.entries() + plays.entries() + ownBooks.entries() + ownSongs.entries() + s.tabs.entries.fold(emptyMap<String, String>()) { m, (p, t) -> m + sync.tabsEntries(p, t) }
    }
    private val kitting = kotlinx.coroutines.sync.Mutex()
    private var kitWaits = false
    /** Bringing here what the other devices have of extensions and the rest ([takeKit]); and the extension being installed: its name, which, of how many. */
    var kitTaking by mutableStateOf(false); private set
    var kitStep by mutableStateOf<Triple<String, Int, Int>?>(null); private set
    /** A device that has just joined sync: what comes is shown coming ([JoiningScreen]), then who's watching is asked. */
    var joining by mutableStateOf(false)
    /** Done with what came: who's watching, unless there is only one, open to all. */
    fun joined() {
        joining = false
        val all = profiles
        if (all.size == 1 && !all[0].locked) enter(all[0].id) else { asked = false; unlocked = false }
    }
    /** When something from another device last couldn't be had here: asked again after a while, not at every sync. */
    private val kitFailed = HashMap<String, Long>()
    /**
     * What the other devices added to the extensions in use, or took away, done here too: lists first, then their extensions,
     * add-ons, Nuvio lists and playlists, each fetched here. Quiet, as it came from them. Manga extensions where manga can't be read wait.
     */
    suspend fun takeKit() {
        // One at a time, and one more after it for what came meanwhile.
        if (!sync.on || kitWaits || space != null || spaceComing) return
        kitWaits = true
        kitting.withLock { kitTaking = true; try {
            kitWaits = false
            val want = sync.state.kits
            val kit = saved.kitId(); val now = platform.now()
            fun mine(kind: String) = want.filterKeys { it.startsWith("$kind|$kit|") }.filterValues { it.isNotEmpty() }
            fun due(id: String) = now - (kitFailed[id] ?: Long.MIN_VALUE / 2) > 30 * 60_000L
            fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
            var home = false
            // Another profile entered meanwhile (Who's watching as the app starts, while this runs): what was fetched for these
            // extensions isn't put into its, as the owner saw a profile with extensions of its own get the shared ones.
            fun ours(s: Saved) = s.kitId() == kit
            // Taken away elsewhere.
            for (i in saved.installed.filter { i -> saved.kit().repoOf(i)?.let { want[extKey(kit, it, i.info.internalName)] == "" } == true }) { if (!ours(saved)) return; remove(i, quiet = true); home = true }
            // Turned off or on again elsewhere ([Installed.off]).
            val turned = saved.installed.mapNotNull { i -> val r = saved.kit().repoOf(i) ?: return@mapNotNull null
                val off = want[extKey(kit, r, i.info.internalName)]?.takeIf { it.isNotEmpty() }?.let(::o)?.let { x -> (x["off"] as? JsonPrimitive)?.booleanOrNull == true } ?: return@mapNotNull null
                if (off != i.off) i.key to off else null }.toMap()
            if (turned.isNotEmpty()) { change(quiet = true) { s -> if (!ours(s)) s else s.copy(installed = s.installed.map { i -> turned[i.key]?.let { i.copy(off = it) } ?: i }) }; home = true }
            // Taken away elsewhere; changed elsewhere: an add-on on or off, a Nuvio list's scrapers, a playlist's name.
            val s0 = saved
            val repos = s0.repos.filter { want[repoKey(kit, it.url)] != "" }
            val addons = s0.addons.filter { want[addonKey(kit, it.base)] != "" }.map { a -> want[addonKey(kit, a.base)]?.let(::o)?.let { x -> (x["off"] as? JsonPrimitive)?.booleanOrNull }?.let { a.copy(off = it) } ?: a }
            val nuvio = s0.nuvio.filter { want[nuvioKey(kit, it.url)] != "" }.map { l -> want[nuvioKey(kit, l.url)]?.let(::o)?.let { x -> l.copy(turned = (x["turned"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                values = (x["values"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }.toMap(), pinned = pinnedIn(x)) } ?: l }
            val playlists = s0.playlists.filter { want[playlistKey(it.url)] != "" }.map { p -> want[playlistKey(p.url)]?.let(::o)?.text("name")?.let { p.copy(name = it) } ?: p }
            var relist = playlists != s0.playlists
            for (p in s0.playlists) if (p.kept && playlists.none { it.url == p.url }) withContext(Dispatchers.Default) { platform.write(p.url.removePrefix(KEPT), "") }
            if (repos != s0.repos || addons != s0.addons || nuvio != s0.nuvio || playlists != s0.playlists) {
                if (repos.size != s0.repos.size || addons != s0.addons) home = true
                if (nuvio != s0.nuvio) scripts.clear()
                change(quiet = true) { s -> if (!ours(s)) s else s.copy(repos = s.repos.filter { r -> repos.any { it.url == r.url } }, addons = s.addons.mapNotNull { a -> addons.firstOrNull { it.base == a.base } },
                    nuvio = s.nuvio.mapNotNull { l -> nuvio.firstOrNull { it.url == l.url } }, playlists = s.playlists.mapNotNull { p -> playlists.firstOrNull { it.url == p.url } }) }
            }
            // Added elsewhere: fetched several at a time, as each waits on its own server, and kept in the order they came.
            val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 3 else 6)
            val lists = HashMap<String, Repo?>()
            fun had(url: String) = saved.repos.firstOrNull { it.url.trimEnd('/') == url.trimEnd('/') }
            suspend fun fetchLists(urls: Collection<String>) = coroutineScope {
                urls.distinct().filter { had(it) == null && it !in lists && !((isMangaList(it) || KotatsuParts.isPlugin(it)) && !platform.reads) }
                    .map { url -> url to async { gate.withPermit { try { untilSpace { fetchRepo(url).copy(url = url) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } }
                    .forEach { (url, r) -> lists[url] = r.await() }
            }
            fun list(url: String): Repo? = had(url) ?: lists[url]
            val newLists = mine("SLr").mapNotNull { (id, v) -> o(v)?.text("url")?.let { id to it } }
                .filter { (id, url) -> saved.repos.none { repoKey(kit, it.url) == id } && due(id) && !((isMangaList(url) || KotatsuParts.isPlugin(url)) && !platform.reads) }
            fetchLists(newLists.map { it.second }); if (spaceComing) return
            for ((id, url) in newLists) {
                val r = list(url); if (r == null) { kitFailed[id] = now; continue }
                change(quiet = true) { s -> if (!ours(s) || s.repos.any { it.url == r.url }) s else s.copy(repos = s.repos + r) }
            }
            val here = kitEntries(kit, saved.kit()).keys
            class Wanted(val id: String, val url: String, val name: String, val x: JsonObject)
            val todo = mine("SLe").filter { (id, _) -> id !in here && due(id) }.mapNotNull { (id, v) -> o(v)?.let { x -> Wanted(id, x.text("repo") ?: return@mapNotNull null, x.text("name") ?: return@mapNotNull null, x) } }
                .filter { !((isMangaList(it.url) || KotatsuParts.isPlugin(it.url)) && !platform.reads) }
            fetchLists(todo.map { it.url }); if (spaceComing) return
            // Each downloaded beside the others, made ready one at a time (fetchPlugin); counted as each is done. A CloudStream extension
            // whose sources came with it, of the same version, is only downloaded: they are listed at once, and it loads when first used.
            var got = 0; var done = 0; val tally = Mutex(); val strays = ArrayList<Installed>(); val keys = HashSet<String>()
            fun show(name: String, n: Int) { notice = tr("Installing {1}, {2} of {3}", name, n, todo.size).also { doing = it }; kitStep = Triple(name, n, todo.size) }
            coroutineScope {
                for (w in todo) { val id = w.id
                    if (spaceComing) break
                    val repo = list(w.url); val info = repo?.plugins?.firstOrNull { it.internalName == w.name }
                    if (repo == null || info == null) { kitFailed[id] = now; done++; continue }
                    // Aidoku's sources where they can't run (Android 8.0): kept for the others, not installed.
                    if (repo.aidoku && !platform.runsAidoku) { done++; continue }
                    val busyId = repo.url + info.internalName
                    if (busy[busyId] == true || installed(repo, info) != null) { done++; continue }
                    busy[busyId] = true
                    if (kitStep == null) show(info.name, done + 1)
                    val key = keyFor(info, repo, keys)
                    launch {
                        if (spaceComing) { tally.withLock { busy.remove(busyId); done++ }; return@launch }
                        val made = try { gate.withPermit { if (spaceComing) throw CancellationException("space"); untilSpace { fetchPlugin(info, repo, key, w.x.takeIf { cloudStream(repo) }?.let { sourcesSent(it, info, key) }, (w.x["settings"] as? JsonPrimitive)?.booleanOrNull == true) } } }
                            catch (e: CancellationException) { busy.remove(busyId); throw e } catch (_: SpaceFirst) { tally.withLock { busy.remove(busyId); done++ }; return@launch } catch (_: Throwable) { null }
                        tally.withLock {
                            if (made != null && ours(saved)) { val off = (w.x["off"] as? JsonPrimitive)?.booleanOrNull == true; change(quiet = true) { s -> if (!ours(s)) s else s.copy(installed = s.installed + made.copy(off = off)) }; got++ } else if (made != null) strays += made else kitFailed[id] = now
                            busy.remove(busyId); done++; show(info.name, done)
                        }
                    }
                }
            }
            // A private space opening: the rest when it locks (its next sync).
            if (spaceComing) { if (kitStep != null) notice = null; return }
            // Fetched for the profile that was left: out of the engine, and its file gone where nobody has it. Its own next sync installs it there.
            for (m in strays) if (saved.installed.none { it.path == m.path }) { if (loaded.remove(m.path)) runCatching { unload(m.path) }; if (!usedElsewhere(m.path)) withContext(Dispatchers.Default) { runCatching { platform.delete(m.path) } } }
            if (!ours(saved)) { if (kitStep != null) notice = null; return }
            if (got > 0) { takeStanding(); home = true; notice = tr("{1} added", counted(got, "extension")) } else if (kitStep != null) notice = null
            // Add-ons and Nuvio lists the same way: each fetched beside the others.
            val newAddons = mine("SLa").mapNotNull { (id, v) -> o(v)?.let { x -> x.text("base")?.let { Triple(id, it, x) } } }.filter { (id, _, _) -> saved.addons.none { addonKey(kit, it.base) == id } && due(id) }
            val addonsGot = coroutineScope { newAddons.map { (_, base, _) -> async { gate.withPermit { try { untilSpace { withContext(Dispatchers.Default) { parseAddon(base, platform.fetch("$base/manifest.json")) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } }.awaitAll() }
            if (spaceComing) return
            for ((n, a) in addonsGot.withIndex()) {
                val (id, _, x) = newAddons[n]
                if (a == null) { kitFailed[id] = now; continue }
                change(quiet = true) { s -> if (!ours(s) || s.addons.any { it.base == a.base }) s else s.copy(addons = s.addons + a.copy(off = (x["off"] as? JsonPrimitive)?.booleanOrNull == true)) }; home = true
            }
            val newNuvio = mine("SLn").mapNotNull { (id, v) -> o(v)?.let { x -> x.text("url")?.let { Triple(id, it, x) } } }.filter { (id, _, _) -> saved.nuvio.none { nuvioKey(kit, it.url) == id } && due(id) }
            val nuvioGot = coroutineScope { newNuvio.map { (_, url, _) -> async { gate.withPermit { try { untilSpace { withContext(Dispatchers.Default) { parseNuvio(url, platform.fetch(url)) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } }.awaitAll() }
            if (spaceComing) return
            for ((n, l) in nuvioGot.withIndex()) {
                val (id, url, x) = newNuvio[n]
                if (l == null) { kitFailed[id] = now; continue }
                val turned = (x["turned"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val values = (x["values"] as? JsonObject).orEmpty().mapNotNull { (k, e) -> (e as? JsonObject)?.let { k to it } }.toMap()
                change(quiet = true) { s -> if (!ours(s) || s.nuvio.any { it.url == url }) s else s.copy(nuvio = s.nuvio + l.copy(url = url, turned = turned, values = values, pinned = pinnedIn(x))) }; scripts.clear()
            }
            val lives = want.filterKeys { it.startsWith("SLl|") }.filterValues { it.isNotEmpty() }.mapNotNull { (id, v) -> o(v)?.let { x -> Playlist(x.text("url") ?: return@mapNotNull null, x.text("name").orEmpty()).takeIf { playlistKey(it.url) == id } } }
                .filter { p -> saved.playlists.none { it.url == p.url } && (!p.kept || keptFile(p.url)) }
            if (lives.isNotEmpty()) { relist = true; change(quiet = true) { s -> s.copy(playlists = s.playlists + lives.filter { p -> s.playlists.none { it.url == p.url } }) } }
            // Live TV's guide, as last set on any device.
            want[LIVE_ENTRY]?.takeIf { it.isNotEmpty() && it != liveEntry(saved) }?.let(::o)?.let { x ->
                fun words(k: String) = (x[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                // From a version without the guide: what is here stays.
                fun with(p: Prefs) = p.copy(liveGuide = (x["guide"] as? JsonPrimitive)?.booleanOrNull ?: p.liveGuide, liveGuides = if (x["guides"] is JsonArray) words("guides") else p.liveGuides,
                    liveGuideOf = (x["guideOf"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: p.liveGuideOf)
                if (with(prefs) != prefs) { change(quiet = true) { s -> s.copy(prefs = with(s.prefs)) }; relist = true }
            }
            // Each profile's own part of it: the one in use's taken into its settings, the others' kept for when they are turned to.
            val apart = prefs.profileSettings
            sync.liveSaid(saved.profile, !apart)?.let { v -> val of = saved.profile
                if (withLive(prefs, v) != prefs) { change(quiet = true) { s -> if (s.profile == of) s.copy(prefs = withLive(s.prefs, v)) else s }; relist = true } }
            if (apart) for (p in profiles) { if (p.id == saved.profile) continue
                val had = saved.ownLive[p.id]
                // Nothing said of it alone, nor known here: from a version before each had its own, what all of them had.
                val v = sync.liveSaid(p.id, false) ?: if (had == null) want[LIVE_ENTRY]?.takeIf { it.isNotEmpty() } ?: continue else continue
                val now = liveOwn(withLive(had?.let { withLive(Prefs(), it) } ?: Prefs(), v))
                if (now != had) change(quiet = true) { s -> if (s.profile == p.id) s else s.copy(ownLive = s.ownLive + (p.id to now)) }
            }
            // The channels of its groups as they were kept: with the groups, nothing between, or a load would keep again those just let go of.
            if (liveKeptWith(saved.liveKept, want) != saved.liveKept) change(quiet = true) { s -> s.copy(liveKept = liveKeptWith(s.liveKept, want)) }
            if (relist && Feature.Live.on && (live.channels.isNotEmpty() || prefs.liveHome)) live.reload()
            try { untilSpace { music.takeLists(want, ::due) { if (!spaceComing) kitFailed[it] = now } } } catch (_: SpaceFirst) { return }
            // As sync has it now: what was changed here while extensions installed is in it, and isn't undone.
            if (resting.withLock { takeRest(sync.state.kits) }) home = true
            if (home && (rows.isEmpty() || current?.id != saved.currentSource || saved.currentSource == null)) showHome()
        } finally { kitTaking = false; kitStep = null } }
    }
    /** Secrets put here from other devices, by entry: each is written once, not read back at every sync. */
    private val secretsTaken = HashMap<String, String>()
    /** Profiles whose extensions are being moved, as the others said: once each. */
    private val ownTaken = HashMap<String, String>()
    /**
     * The rest the others said: media servers and their passwords, sign-ins to trackers, the person's settings, extensions' own,
     * searches, which title a video is, which profiles have extensions of their own. True where the sources changed.
     */
    private val resting = kotlinx.coroutines.sync.Mutex()
    /**
     * What the other devices say of frames (the cards already told there) taken this run: until then, with sync on, no card tells of one,
     * as a new device got from the history and hours that came what the others had long told of, before their word of it came.
     */
    var framesHeard by mutableStateOf(false); private set
    /**
     * What the others said that needs no extension installed (friends, handles, frames, sign-ins, settings, servers): taken at
     * each sync, apart from [takeKit], as the owner found a phone showing one friend of three and no handle while it was still
     * installing extensions (one slow or stuck there held everything after it back).
     */
    suspend fun takeNow() {
        if (!sync.on || space != null || spaceComing) return
        val sources = resting.withLock { if (space != null || spaceComing) false else takeRest(sync.state.kits, early = true) }
        if (sources && (rows.isEmpty() || current?.id != saved.currentSource || saved.currentSource == null)) showHome()
    }
    /** [early]: before extensions are installed, so without what belongs to one (their settings, and which profiles have their own). */
    private suspend fun takeRest(want: Map<String, String>, early: Boolean = false): Boolean {
        fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
        var sources = false
        // Servers: added, changed, taken away.
        val s0 = saved
        val servers = s0.servers.filter { want[serverKey(it.id)] != "" }.map { x -> want[serverKey(x.id)]?.takeIf { it.isNotEmpty() }?.let(::serverOf) ?: x } +
            want.filter { (k, v) -> k.startsWith("SLs|") && v.isNotEmpty() && s0.servers.none { serverKey(it.id) == k } }.values.mapNotNull(::serverOf)
        if (servers != s0.servers) { sources = true; change(quiet = true) { s -> s.copy(servers = servers, currentSource = s.currentSource.takeIf { c -> c?.startsWith("$SERVER_PLUGIN/") != true || servers.any { it.sourceId == c } }) }; listsAnew(s0.servers) }
        // Secrets: those that came, and those the others took away.
        var signIns = false
        for (n in secretNames(profiles, saved.servers)) {
            val id = secretKey(n); val v = want[id] ?: continue
            if (secretsTaken[id] == v) continue
            val value = if (v.isEmpty()) null else o(v)?.text("v") ?: continue
            if (withContext(Dispatchers.Default) { platform.secret(n) } != value) {
                val server = saved.servers.firstOrNull { "server-${it.id}" == n }
                if (server != null) { library.keepSecret(server, value); sources = true } else { withContext(Dispatchers.Default) { platform.keepSecret(n, value) }; if (n in trackerSecrets(saved.profile)) signIns = true }
            }
            secretsTaken[id] = v
        }
        if (signIns) trackers.load()
        if (!early) takeSettings(want)
        // Friends, requests and blocks, and what each profile says of itself.
        friends.taking(want)
        // The person's settings.
        want[PREFS_ENTRY]?.takeIf { it.isNotEmpty() && it != personal(prefs) }?.let { p -> change(quiet = true) { s -> sharedNow(s.prefs, s.copy(prefs = withPersonal(s.prefs, p))) } }
        // Each profile's own: the one in use's taken into its settings, the others' kept for when they are turned to.
        val s1 = saved
        want[profilePrefsKey(s1.profile)]?.takeIf { it.isNotEmpty() && it != own(s1.prefs) }?.let { p -> change(quiet = true) { s -> if (s.profile == s1.profile) s.copy(prefs = withOwn(s.prefs, p)) else s } }
        val others = ordered(s1.profiles).filter { it.id != s1.profile }.mapNotNull { p -> want[profilePrefsKey(p.id)]?.takeIf { it.isNotEmpty() }?.let { barKept(it, s1.ownPrefs[p.id] ?: own(s1.prefs)) }?.takeIf { it != s1.ownPrefs[p.id] }?.let { p.id to it } }.toMap()
        if (others.isNotEmpty() && s1.prefs.profileSettings) change(quiet = true) { s -> s.copy(ownPrefs = s.ownPrefs + others.filterKeys { it != s.profile }) }
        // What each device is called.
        if (namesWith(prefs.deviceNames, want) != prefs.deviceNames) change(quiet = true) { s -> s.copy(prefs = s.prefs.copy(deviceNames = namesWith(s.prefs.deviceNames, want))) }
        // What extensions keep of their own.
        if (!early) {
        val kit = saved.kitId(); val k = saved.kit()
        val kept = saved.installed.map { i -> val r = k.repoOf(i); val v = r?.let { want[pluginKey(kit, it, i.info.internalName)] }
            if (v == null) i else { val p = if (v.isEmpty()) emptyMap() else (o(v)?.get("prefs") as? JsonObject)?.mapNotNull { (a, b) -> (b as? JsonPrimitive)?.contentOrNull?.let { a to it } }?.toMap() ?: i.prefs; if (p == i.prefs) i else i.copy(prefs = p).also { sky.forget(i.path); novels.forget(i.path) } } }
        if (kept != saved.installed) change(quiet = true) { s -> s.copy(installed = kept) }
        }
        // The tabs open on the other devices, to list in the Browser's.
        val tabsCame = want.filterKeys { it.startsWith("SLTabs|") && !it.endsWith("|" + sync.state.device) }
        if (tabsCame.isNotEmpty()) { val now = (saved.tabsElsewhere + tabsCame).filterValues { it.isNotEmpty() }; if (now != saved.tabsElsewhere) change(quiet = true) { s -> s.copy(tabsElsewhere = now) } }
        // Searches of the profile in use.
        want[searchKey(saved.profile)]?.let { v -> runCatching { json.parseToJsonElement(v.ifEmpty { "[]" }).jsonArray.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull() }
            ?.takeIf { it != saved.searches }?.let { l -> change(quiet = true) { s -> s.copy(searches = l) } }
        // How long each profile has watched, as the other devices count it: only for profiles that are here (one taken away meanwhile stays away).
        fun counts(s: Saved) = watchedWith(s.watched, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (counts(saved) != saved.watched) change(quiet = true) { s -> s.copy(watched = counts(s)) }
        fun heard(s: Saved) = listenedWith(s.listened, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (heard(saved) != saved.listened) change(quiet = true) { s -> s.copy(listened = heard(s)) }
        // The stream each title last played with, for the next episode.
        fun picks(s: Saved) = picksWith(s.picks, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (picks(saved) != saved.picks) change(quiet = true) { s -> s.copy(picks = picks(s)) }
        // What each profile finished (Completed).
        fun done(s: Saved) = doneWith(s.done, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (done(saved) != saved.done) change(quiet = true) { s -> s.copy(done = done(s)) }
        // Each profile's bookmarks.
        fun bookmarks(s: Saved) = bookmarksWith(s.bookmarks, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (bookmarks(saved) != saved.bookmarks) change(quiet = true) { s -> s.copy(bookmarks = bookmarks(s)) }
        // The novels' glossaries.
        fun words(s: Saved) = termsWith(s.glossary, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (words(saved) != saved.glossary) change(quiet = true) { s -> s.copy(glossary = words(s)) }
        // TVs and computers added to be controlled.
        if (remotesWith(saved.remotes, want) != saved.remotes) change(quiet = true) { s -> s.copy(remotes = remotesWith(s.remotes, want)) }
        // What each profile said of For you's suggestions.
        fun taste(s: Saved) = tasteWith(s.taste, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (taste(saved) != saved.taste) change(quiet = true) { s -> s.copy(taste = taste(s)) }
        fun placeMarks(s: Saved) = placeMarksWith(s.placeMarks, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (placeMarks(saved) != saved.placeMarks) change(quiet = true) { s -> s.copy(placeMarks = placeMarks(s)) }
        fun forYouOff(s: Saved) = forYouWith(s.forYouOff, ordered(s.profiles), want)
        if (forYouOff(saved) != saved.forYouOff) change(quiet = true) { s -> s.copy(forYouOff = forYouOff(s)) }
        if (rateWith(saved.rateAway, saved.profiles, want) != saved.rateAway) change(quiet = true) { s -> s.copy(rateAway = rateWith(s.rateAway, s.profiles, want)) }
        // What frames count, as the other devices count it, and what each profile wears and has got.
        fun here(s: Saved, k: String) = ordered(s.profiles).any { it.id == k.substringBefore('|') }
        fun tallies(s: Saved) = talliesWith(s.tallies, want).filterKeys { here(s, it) }
        fun looks(s: Saved) = looksWith(s.looks, want).filterKeys { here(s, it) }
        if (tallies(saved) != saved.tallies || looks(saved) != saved.looks) change(quiet = true) { s -> s.copy(tallies = tallies(s), looks = looks(s)) }
        framesHeard = true
        // Each collection's Up next and how it opens, for every profile here.
        if (ordersWith(saved.profile, saved.collections, want) != saved.collections) change(quiet = true) { s -> s.copy(collections = ordersWith(s.profile, s.collections, want)) }
        if (plansWith(saved.profile, saved.plans, want) != saved.plans) change(quiet = true) { s -> s.copy(plans = plansWith(s.profile, s.plans, want)) }
        for (p in profiles) if (p.id != saved.profile && want.keys.any { it.startsWith("SLN|${p.id}|") }) {
            val sh = shelfOf(p.id); val cs = ordersWith(p.id, sh.collections, want); val ps = plansWith(p.id, sh.plans, want)
            if (cs != sh.collections || ps != sh.plans) withContext(Dispatchers.Default) { platform.write(shelfFile(p.id), json.encodeToString(sh.copy(collections = cs, plans = ps))) }
        }
        // Which title a video is.
        val m0 = saved.matches
        val matches = m0.filterKeys { want[matchKey(it)] != "" } + want.filter { (k, v) -> k.startsWith("SLt|") && v.isNotEmpty() }.values.mapNotNull(::matchOf)
        if (matches != m0) change(quiet = true) { s -> s.copy(matches = matches) }
        // Whose source's own poster is kept.
        ownCoversWith(saved.ownCovers, want).let { o -> if (o != saved.ownCovers) change(quiet = true) { s -> s.copy(ownCovers = ownCoversWith(s.ownCovers, want)) } }
        // Profiles with extensions of their own: started empty here (the others' come as theirs), or back to those everyone shares.
        if (!early) for (p in profiles) {
            val own = want[ownKey(p.id)]?.takeIf { it.isNotEmpty() } ?: continue
            if ((own == "1") == p.ownExtensions || ownTaken[p.id] == own) continue
            ownTaken[p.id] = own
            val (room, accent) = lookOf(p)
            saveProfile(p, p.name, p.avatar, room, accent, null, p.pin != null, p.password, if (own == "1") Kits.Fresh else Kits.Shared, said = true)
        }
        takeSpaces(want)
        takeNuvio(want)
        if (subtitleFont.take(want) && prefs.font == Letters.Own) readySubFont(Letters.Own)
        bookFont.take(want)
        ownMpv.take(want, ::pieced)
        plays.take(want, ::pieced)
        ownBooks.take(want)
        ownSongs.heard()
        // Profiles' own pictures: taken away, or put together here once all their pieces have come.
        // As sync has it now, not as [want] had it when this began: one chosen here meanwhile is already in it, and isn't undone.
        for (p in profiles) {
            val v = sync.state.kits[photoKey(p.id)] ?: continue
            val id = v.ifEmpty { null }
            if (id == p.photo) continue
            if (id != null && !withContext(Dispatchers.Default) { !platform.read(photoFile(id)).isNullOrEmpty() || pieced(photoUrl(id))?.takeIf { photoId(it) == id }?.let { platform.write(photoFile(id), it) } != null }) continue
            // Only over the picture it was: one chosen here while its pieces were read stands.
            if (sync.state.kits[photoKey(p.id)] != v || profiles.firstOrNull { it.id == p.id }?.photo != p.photo) continue
            change(quiet = true) { s -> s.copy(profiles = s.profiles.map { if (it.id == p.id) it.copy(photo = id) else it }) }
            dropPhoto(p.photo)
        }
        return sources
    }
    /**
     * Extensions' own settings from elsewhere: a Mihon source's set as its screen sets them, and the extension started anew;
     * a CloudStream extension's into its store (on Android at once, and it starts anew; on computers and iPhone at the engine's next start).
     * Those of extensions not here wait until they are.
     */
    private suspend fun takeSettings(want: Map<String, String>) {
        val todo = want.filter { (id, v) -> id.startsWith("SLg|") && v.isNotEmpty() && sync.state.taken[id] != v }
        if (todo.isEmpty()) return
        fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
        val done = HashMap<String, String>(); val restart = LinkedHashSet<Installed>()
        // Mihon's, one by one through the source.
        for ((id, v) in todo.filterKeys { it.startsWith("SLg|m|") }) {
            val x = o(v) ?: continue; val m = x.text("store") ?: continue; val key = x.text("key") ?: continue
            val src = sources.firstOrNull { it.manga == m } ?: continue
            val ok = try { ensure(src); mangaCall("setting") { put("source", m); put("key", key); put("value", x["value"] ?: JsonNull) }; true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            // One the source turns down isn't asked again.
            done[id] = v; if (ok) saved.installed.firstOrNull { it.key == src.plugin }?.let { restart += it }
        }
        for (i in restart) mangaSettingsClosed(i)
        // CloudStream's, by store; only where the extension is here.
        val cs = todo.filterKeys { it.startsWith("SLg|c|") }.mapNotNull { (id, v) -> o(v)?.let { x -> Triple(id, v, x) } }
            .filter { (_, _, x) -> saved.installed.any { it.info.internalName == x.text("of") } }
        for ((store, items) in cs.groupBy { it.third.text("store").orEmpty() }) {
            if (store.isEmpty()) continue
            val now = platform.setExtensionPrefs(store, items.mapNotNull { (_, _, x) -> x.text("key")?.let { k -> k to (x["value"] as? JsonPrimitive)?.contentOrNull } }.toMap())
            items.forEach { (id, v, _) -> done[id] = v }
            if (now) for (name in items.mapNotNull { it.third.text("of") }.toSet()) saved.installed.firstOrNull { it.info.internalName == name && it.path in loaded }?.let { i ->
                runCatching { takeSources(i, call("reloadPlugin") { put("path", i.path); put("url", i.info.url) }) }; anew(i) }
        }
        sync.took(done)
    }
    /** A playlist kept from a file on another device: here already (the same text has the same name), or put together from its pieces once they are all in. */
    private suspend fun keptFile(url: String): Boolean = withContext(Dispatchers.Default) {
        val file = url.removePrefix(KEPT)
        if (!platform.read(file).isNullOrEmpty()) return@withContext true
        // Its name is made from its text: what was put together is what was sent.
        val text = pieced(url)?.takeIf { file == "playlist-${it.hashCode().toUInt().toString(16)}.m3u" } ?: return@withContext false
        platform.write(file, text); true
    }
    /** A file that came from another device in pieces, once they are all here: they go, and don't go up again from here. */
    private suspend fun pieced(url: String): String? = withContext(Dispatchers.Default) {
        val first = platform.read(partFile(url, 0))?.takeIf { it.isNotEmpty() } ?: return@withContext null
        val of = runCatching { json.parseToJsonElement(first).jsonObject["of"]!!.jsonPrimitive.int }.getOrNull() ?: return@withContext null
        val text = StringBuilder()
        for (i in 0 until of) text.append(platform.read(partFile(url, i))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it).jsonObject.text("t") }.getOrNull() } ?: return@withContext null)
        for (i in 0 until of) platform.dropPart(partFile(url, i))
        sync.fileTaken(url, of)
        text.toString()
    }
    /** Titles of sources that came only now, for the profile in use. */
    internal fun takeStanding() {
        if (!sync.on) return
        val a = sync.standing(saved.profile); if (a.history.isEmpty() && a.library.isEmpty()) return
        val n = SourceNames(saved.installed, sync.state.names); val had = saved.history.map { it.title.key }.toSet()
        a.history.entries.removeAll { (_, o) -> o?.let { progress(it, n) }?.title?.key?.let { it in had } ?: true }
        change(quiet = true) { s -> s.with(s.shelf().taking(a, n)) }
    }
    /** What [e] is to a party; null for what others can't have. */
    fun partyMedia(t: Title, e: Episode, film: Boolean): PartyMedia? {
        val s = source(t.source)?.takeIf { t.type != "Live" } ?: return null
        // Nuvio's and the add-ons' are known by their ids ("movie|tt123"), the same on every device that has an add-on or scraper for them.
        val byId = s.addon != null
        val from = if (byId) null else saved.installed.firstOrNull { it.key == s.plugin }
        return PartyMedia(t.name, s.name, t.url, token(e.data), t.year, t.poster?.takeIf { it.startsWith("http") }, film, if (film) null else e.season, if (film) null else e.number, if (film) null else e.name,
            from?.repo, from?.info?.internalName, byId, if (byId) imdbOf(t) else null).let { PartyMedia.of(it.json()) }
    }
    /** An add-on's title's IMDb id where its own id is another (a catalogue's by TMDB's): from its page, as it was opened. */
    internal fun imdbOf(t: Title) = known[t.key]?.ids?.get("imdb")?.takeIf { it != t.url.substringAfter('|') }
    /** Whether [s] may be lent to a party ([lendable]): add-ons whose address has a path carry the person's settings, keys among them, in it. */
    fun lendable(s: Stream) = lendable(s, torrents.secrets, saved.addons.map { it.base.trimEnd('/') }.filter { b -> b.substringAfter("://").contains('/') }.map { "$it/" })
    /** Where a party's title by id ([PartyMedia.byId]) plays here: the same add-on, else Nuvio and the stream add-ons in Watch on's order. */
    internal fun byIdHere(m: PartyMedia): List<Title> {
        val type = m.itemUrl.substringBefore('|'); val id = m.itemUrl.substringAfter('|')
        fun found(id: String): List<Title> {
            val url = "$type|$id"
            fun title(s: Source) = Title(m.title, url, s.id, m.poster, null, if (m.movie) "Movie" else "TvSeries", m.year)
            val same = addonSources().filter { it.name == m.source && addonsOn.any { a -> a.base == it.addon && (a.gives("meta", type, id) || a.gives("stream", type, id)) } }
            val nuvio = nuvioSource?.takeIf { (id.startsWith("tt") || animeIdIn(id) != null) && nuvioFor(type).isNotEmpty() }
            val stremio = streamsSource?.takeIf { addonsOn.any { it.gives("stream", type, id) } }
            return same.map(::title) + inWatchOrder(listOfNotNull(nuvio, stremio)) { it.id }.map(::title)
        }
        // By the host's id first; where the host's add-on had it by another (TMDB's), by its IMDb id, which the others' add-ons and Nuvio know.
        return (found(id) + (m.imdb?.let(::found) ?: emptyList())).distinctBy { it.source + " " + it.url }
    }
    private fun inParty(d: Details, m: PartyMedia): Pair<List<Episode>, Int>? {
        if (m.movie) { val data = d.movieData ?: d.episodes.singleOrNull()?.data ?: return null; return listOf(Episode(d.title.name, null, null, data, null, null, null)) to 0 }
        val e = d.episodes.firstOrNull { token(it.data) == m.videoUrl } ?: partyEpisode(d.episodes, m)
        if (e == null) return if (d.movieData != null && token(d.movieData) == m.videoUrl) listOf(Episode(d.title.name, null, null, d.movieData, null, null, null)) to 0 else null
        val q = queue(d.episodes, e); return q to q.indexOf(e)
    }
    /** The host's extension for what the party plays, from the list it came from (added here where it isn't): null when it is installed, else why not. */
    suspend fun installForParty(m: PartyMedia, /** A link anyone may have sent: one marked NSFW only inside a private space, as [accept] has it, and only what this device runs. */ guarded: Boolean = false): String? {
        val url = m.repo ?: return tr("{1} could not be installed", m.source); val name = m.plugin ?: return tr("{1} could not be installed", m.source)
        val fresh = try { readList(url) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return tr("{1} didn't answer. Try again in a moment", host(url)) }
        val info = fresh.plugins.firstOrNull { it.internalName == name } ?: return tr("{1} has no extension called {2}", fresh.name, m.source)
        if (guarded && info.forAdults && !adult) return tr("{1} is NSFW, so it isn't installed here", info.name)
        if (guarded && !opensHere(kindOfList(fresh))) return tr("{1} could not be installed", info.name)
        val repo = keepRepo(fresh)
        if (installed(repo, info) == null) toggleInstall(info, repo).join()
        return if (installed(repo, info) != null) null else tr("{1} could not be installed", info.name)
    }
    /** What a party plays, on one of this device's sources: the same one, else by its name on another. */
    suspend fun findForParty(m: PartyMedia, among: List<Source> = sources): Screen.Play? = coroutineScope {
        if (m.byId) for (t in byIdHere(m)) {
            val d = withTimeoutOrNull(20_000) { runCatching { details(t) }.getOrNull() }
            if (d != null) inParty(d, m)?.let { (q, i) -> return@coroutineScope Screen.Play(t.copy(name = d.title.name.ifEmpty { m.title }, type = d.title.type ?: t.type), q, i, 0, d.background) }
            // A film by its IMDb id is that id's; an episode's own data is the host's id's.
            (if (m.movie && t.url != m.itemUrl) t.url else if (t.url == m.itemUrl) untoken(m.videoUrl) else null)
                ?.let { data -> return@coroutineScope Screen.Play(t, listOf(Episode(m.episodeName, m.season, m.episode, data, null, null, null)), 0, 0) }
        }
        // Two extensions may each have a source of that name (4KHDHub, Vega's and CloudStream's): the host's own first. Another's knows
        // neither a place on the site by itself nor the host's episode data: it is searched by the title's name, as the rest are.
        val named = among.filter { it.addon == null && it.name == m.source }
        fun hosts(s: Source) = m.plugin == null || saved.installed.any { it.key == s.plugin && it.info.internalName == m.plugin }
        val same = named.firstOrNull(::hosts) ?: named.firstOrNull()?.takeIf { m.itemUrl.startsWith("http") }
        same?.let { s ->
            val t = Title(m.title, m.itemUrl, s.id, m.poster, null, if (m.movie) "Movie" else "TvSeries", m.year)
            val d = withTimeoutOrNull(20_000) { runCatching { details(t) }.getOrNull() }
            if (d != null) inParty(d, m)?.let { (q, i) -> return@coroutineScope Screen.Play(t.copy(name = d.title.name.ifEmpty { m.title }, type = d.title.type ?: t.type), q, i, 0, d.background) }
            // Its page may be down while its video isn't.
            untoken(m.videoUrl)?.takeIf { hosts(s) }?.let { data -> return@coroutineScope Screen.Play(t, listOf(Episode(m.episodeName, m.season, m.episode, data, null, null, null)), 0, 0) }
        }
        val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 5)
        val found = kotlinx.coroutines.channels.Channel<Screen.Play?>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val all = among.filter { it.addon == null && (it.name != m.source || !hosts(it)) }
        val runs = all.map { s -> launch(Dispatchers.Default) {
            room.acquire()
            val got = try { withTimeout(20_000) {
                var hit: Screen.Play? = null
                for (t in search(s, m.title)?.items.orEmpty().filter { normalTitle(it.name) == normalTitle(m.title) }.take(2)) {
                    val d = details(t); val year = t.year ?: d.title.year
                    if (year != null && m.year != null && year != m.year) continue
                    val (q, i) = inParty(d, m) ?: continue
                    hit = Screen.Play(t, q, i, 0, d.background); break
                }
                hit
            } } catch (x: TimeoutCancellationException) { null } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } finally { room.release() }
            found.send(got)
        } }
        val hit = withTimeoutOrNull(40_000) { var h: Screen.Play? = null; for (i in all.indices) { h = found.receive(); if (h != null) break }; h }
        runs.forEach { it.cancel() }
        hit
    }
    /** What a tracker would know this as; null where it can't be told which title it is. */
    suspend fun watchOf(t: Title, d: Details?, e: Episode, film: Boolean): Watch? {
        if (t.type == "Live" || t.trailer || !trackers.any) return null
        val anime = t.type == "Anime" || t.type == "OVA" || t.type == "AnimeMovie"
        var ids = idsOf(t, d, film)
        // An anime's own numbers alone: Trakt knows it by IMDb's. A later season's name isn't the show's ([lookOnTrackers]).
        if ("imdb" !in ids && "tmdb" !in ids && (Tracker.Trakt in trackers.logins || film && Tracker.Tmdb in trackers.logins) && ("mal" in ids || "anilist" in ids || anime) && (seasonInName(t.name) ?: 1) == 1)
            try { namedImdb(t, t.year ?: d?.title?.year, film)?.let { ids = ids + ("imdb" to it) } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        return if (ids.keys.none { it in setOf("imdb", "tmdb", "mal", "anilist", "simkl") } && !anime) null else Watch(t.name, film, anime, t.year ?: d?.title?.year, e.season, e.number, ids)
    }
    /** A picture of the person's own, in base64, kept as a file: its name ([Profile.photo]), or null where it couldn't be. */
    suspend fun keepPhoto(text: String): String? = withContext(Dispatchers.Default) {
        val id = photoId(text)
        runCatching { platform.write(photoFile(id), text) }.getOrNull() ?: return@withContext null
        id.takeIf { platform.read(photoFile(id)) == text }
    }
    /** A picture no profile wears any more goes. */
    private fun dropPhoto(id: String?) { if (id != null && profiles.none { it.photo == id }) scope.launch(Dispatchers.Default) { platform.write(photoFile(id), "") } }
    /** [password]: [newPin] is a password rather than four digits. [kits]: how it comes by its extensions; null leaves them as they are. [photo]: its own picture ([keepPhoto]), or none. */
    fun saveProfile(old: Profile?, name: String, avatar: Int, room: Room, accent: Accent, newPin: String?, pinned: Boolean, password: Boolean = false, kits: Kits? = null, photo: String? = old?.photo, lockAgain: Int = old?.lockAgain ?: 0, /** Its languages, where they were changed. */ languages: Languages? = null, /** As another device said: its websites and servers come from there as they are. */ said: Boolean = false) {
        val id = old?.id ?: newProfileId()
        val wasOwn = old?.ownExtensions == true
        val own = when (kits) { null -> wasOwn; Kits.Shared -> false; Kits.Fresh, Kits.Copy -> true }
        val p = (old ?: Profile(id, createdAt = platform.now())).copy(
            name = name, avatar = avatar, room = room, accent = accent, updatedAt = platform.now(), ownExtensions = own, photo = photo,
            pin = if (newPin != null) pinHash(id, newPin) else if (pinned) old?.pin else null,
            password = if (newPin != null) password else pinned && old?.password == true,
            lockAgain = if (newPin != null || pinned) lockAgain else 0,
        )
        // Another theme for the one in use is seen at once, as in Appearance ([wear]).
        val unclock = id == saved.profile && room != prefs.room && prefs.copy(room = room).clockHides(platform.hour in 7..18)
        fun put() { change { s -> s.copy(profiles = profiles.filter { it.id != id } + p, prefs = if (id == s.profile) s.prefs.copy(room = room, accent = accent, timed = s.prefs.timed && !unclock).let { q -> languages?.let(q::speaking) ?: q } else s.prefs,
            // A new one starts with the settings of the one in use, NSFW off: it is turned on in a profile of its own (a child's never takes it from a parent's).
            ownPrefs = if (old == null) s.ownPrefs + (id to own(s.prefs.copy(adult = false).let { q -> if (kits == Kits.Fresh) q.startingEmpty() else q }.let { q -> languages?.let(q::speaking) ?: q }))
                else if (languages != null && id != s.profile && s.prefs.profileSettings) s.ownPrefs + (id to own((s.ownPrefs[id]?.let { withOwn(s.prefs, it) } ?: s.prefs).speaking(languages))) else s.ownPrefs,
            // Its Live TV has no favourites or groups yet: those are the ones of whoever chose them.
            ownLive = if (old == null && s.prefs.profileSettings) s.ownLive + (id to liveOwn(s.prefs.copy(livePinned = emptyList(), liveHidden = emptySet(), liveGroups = emptyList(), liveRowFrom = ""))) else s.ownLive) }; if (old?.photo != photo) dropPhoto(old?.photo); if (unclock) clockOff() }
        // Starting anew, or from shared to its own or back: its extensions are put where they belong before the profile says they are there.
        if (own == wasOwn && kits != Kits.Fresh) return put()
        val mine = id == saved.profile
        scope.launch {
            val had = saved.installed; val hadServers = servers
            // The websites and media servers go as the extensions do: none for one that starts empty, a copy's those of whom it copies, the shared ones' for one that shares again.
            val from = kitId(old ?: profile); val others = kitsBut(id)
            if (!said) when (kits) {
                Kits.Fresh -> changeServers { it.without(id, others) }
                Kits.Copy -> changeServers { all -> all.map { if (it.goesWith(from)) it.alsoFor(id) else it } }
                // One every profile has stays so.
                Kits.Shared -> changeServers { all -> all.filter { it.whose != null }.without(id, others).associateBy { it.id }.let { left -> all.mapNotNull { if (it.whose == null) it else left[it.id] } } }
                null -> {}
            }
            when {
                mine && own -> {
                    // What it had stays with those who share it, or, starting anew from its own, goes.
                    if (!wasOwn) withContext(Dispatchers.Default) { platform.write(SHARED_KIT, json.encodeToString(saved.kit())) }
                    if (kits == Kits.Fresh) change { s -> s.with(Kit()) }
                }
                own -> {
                    if (wasOwn) dropKit(kitFile(p))
                    // A new one copies the profile in use; one that shared keeps what it had.
                    val k = if (kits == Kits.Fresh) Kit() else kitOf(old ?: profile)
                    withContext(Dispatchers.Default) { platform.write(kitFile(p), json.encodeToString(k)) }
                }
                // From its own to those everyone shares: its own go.
                mine -> { val k = withContext(Dispatchers.Default) { readKit(SHARED_KIT) }; change { s -> s.with(k) } }
                else -> dropKit(kitFile(old!!))
            }
            put()
            if (mine) {
                if (wasOwn) withContext(Dispatchers.Default) { platform.write(kitFile(old!!), "") }
                val still = saved.installed.map { it.path }.toSet()
                for (i in had) if (i.path !in still && !usedElsewhere(i.path)) withContext(Dispatchers.Default) { platform.delete(i.path) }
                if (saved.installed != had || servers != hadServers) turnedKit()
            }
        }
    }
    fun removeProfile(id: String) {
        if (id == MAIN) return
        scope.launch {
            if (saved.profile == id) turnTo(MAIN)
            val gone = profiles.firstOrNull { it.id == id }
            plays.drop(id)
            sync.profileGone(id)
            change { s -> s.copy(profiles = s.profiles.filter { it.id != id }, watched = s.watched.filterKeys { it.substringBefore('|') != id }, listened = s.listened.filterKeys { it.substringBefore('|') != id }, tallies = s.tallies.filterKeys { it.substringBefore('|') != id }, done = s.done.filterKeys { it.substringBefore('|') != id }, bookmarks = s.bookmarks.filterKeys { it.substringBefore('|') != id }, glossary = s.glossary.filterKeys { it.substringBefore('|') != id }, taste = s.taste.filterKeys { it.substringBefore('|') != id }, placeMarks = s.placeMarks.filterKeys { it.substringBefore('|') != id }, forYouOff = s.forYouOff - id, rateAway = s.rateAway - id, looks = s.looks - id, ownPrefs = s.ownPrefs - id, ownLive = s.ownLive - id) }
            dropPhoto(gone?.photo); live.dropRow(id)
            withContext(Dispatchers.Default) { platform.write(shelfFile(id), "") }
            if (gone?.ownExtensions == true) { dropKit(kitFile(gone)); changeServers { all -> val others = kitsBut(id); all.map { if (it.whose == null) it else listOf(it).without(id, others).firstOrNull() }.filterNotNull() } }
            dropSpacesOf(id)
            platform.keepSecret(spacePinSecret(id), null)
            platform.keepBehindBiometric(spaceFaceSecret(id), null, "", ""); knowBio(); keepBio(bioHere.copy(profiles = bioHere.profiles - id, spaces = bioHere.spaces - spaceOwner(id)))
            if (!withContext(Dispatchers.Default) { platform.read(nuvioFile(id)) }.isNullOrBlank()) keepNuvio(id, null)
            trackers.forgetProfile(id); mangaTrack.forgetProfile(id)
            friends.forgetProfile(id)
        }
    }

    /** Intro, recap and credits, from AniSkip (by MyAnimeList id) and IntroDB (by IMDb id); none where the source gives no id. */
    suspend fun skips(ids: Map<String, String>, e: Episode, durationMs: Long): List<Skip> = withContext(Dispatchers.Default) {
        val n = e.number ?: return@withContext emptyList()
        suspend fun ask(url: String) = try { withTimeout(8000) { platform.fetch(url) } } catch (x: TimeoutCancellationException) { "" } catch (x: CancellationException) { throw x } catch (_: Throwable) { "" }
        val anime = ids["mal"]?.takeIf { prefs.aniSkip }?.let { parseAniSkip(ask("https://api.aniskip.com/v2/skip-times/$it/$n?types%5B%5D=op&types%5B%5D=ed&types%5B%5D=recap&episodeLength=0")) }.orEmpty()
        val found = anime.ifEmpty { ids["imdb"]?.takeIf { prefs.introDb }?.let { parseIntroDb(ask("https://api.introdb.app/segments?season=${e.season ?: 1}&episode=$n&imdb_id=$it")) }.orEmpty() }
        tidy(found, durationMs)
    }

    /**
     * Times a person marked, sent for everyone: anime to AniSkip (needs no key), the rest to IntroDB with the person's own key,
     * else through StreamLah's sync server with StreamLah's (sync/skips.js). Null where it was taken, else what to tell them.
     */
    suspend fun sendSkip(ids: Map<String, String>, e: Episode, film: Boolean, kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long, provider: String): String? = withContext(Dispatchers.Default) {
        skipProblem(kind, fromMs, toMs, durationMs)?.let { return@withContext it }
        val place = skipPlace(ids) ?: return@withContext tr("It isn't known which title this is. Choose it in Subtitles, Find online, then send")
        try {
            val a = withTimeout(20_000) {
                when (place) {
                    SkipPlace.AniSkip -> {
                        if (e.number == null) return@withTimeout null
                        val sender = platform.secret("skip-sender") ?: newSender().also { platform.keepSecret("skip-sender", it) }
                        platform.send("https://api.aniskip.com/v2/skip-times/${ids["mal"]}/${e.number}", mapOf("Content-Type" to "application/json"), aniSkipBody(kind, fromMs, toMs, durationMs, provider, sender), "POST")
                    }
                    SkipPlace.IntroDb -> {
                        if (!film && e.number == null) return@withTimeout null
                        val body = introDbBody(ids["imdb"]!!, film, e.season, e.number, kind, fromMs, toMs)
                        val own = saved.keys.introDb
                        if (own.isNotEmpty()) platform.send("https://api.introdb.app/submit", mapOf("X-API-Key" to own, "Content-Type" to "application/json"), body, "POST")
                        else platform.send("$SYNC_SERVER/v1/introdb", mapOf("x-app" to "streamlah", "Content-Type" to "application/json"), body, "POST")
                    }
                }
            } ?: return@withContext tr("This episode has no number to send it by")
            skipAnswer(place, a.code, a.text)
        } catch (x: TimeoutCancellationException) { tr("{1} didn't answer", place.label) } catch (x: CancellationException) { throw x } catch (_: Throwable) { tr("{1} couldn't be reached", place.label) }
    }
    /** AniSkip knows a sender by a random id of its own form: one for this device, kept. */
    private fun newSender() = secureRandom().let { r -> val h = (1..32).map { "0123456789abcdef"[r.nextInt(16)] }.toMutableList(); h[12] = '4'; h[16] = "89ab"[r.nextInt(4)]; h.joinToString("").let { "${it.take(8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" } }

    private val sure = HashMap<String, Match?>()
    /** Titles whose match was held against their details' country ([placedMatch]), this time the app is open. */
    private val placed = HashSet<String>()
    /**
     * A show's match [m] once its source's details are there: none that is from another country than they say, a namesake; and where
     * there is none and its name is two ([otherNames]), the show TMDB lists under one of them ([Explore.showNamed]).
     */
    private suspend fun placedMatch(t: Title, d: Details, year: Int?, m: Match?): Match? {
        val country = explore.countryIn(d.tags)
        if (m != null && (country == null || !explore.foreignShow(m.imdb, country))) return m
        val names = otherNames(untagged(t.name))
        if (names.isEmpty() || year == null || seasonInName(t.name) != null) return null
        val show = explore.showNamed(names.map(::lookupName).filter { it.isNotBlank() }, year, country) ?: return null
        return explore.imdbOf(show, false)?.takeIf { it.startsWith("tt") }?.let { Match(it, t.name, year.toString()) }
    }
    /** TMDB's film or show ("movie/9799") a source's title is, by its key: told by Search, which found the two to be one. While the app runs. */
    private val foundAs = HashMap<String, String>()
    fun tellFound(t: Title, found: Title) { if (t.explored || found.source != TMDB) return; if (foundAs.size > 400) foundAs.clear(); foundAs[t.key] = found.url }
    /** TMDB's number of the film [t] was found to be; null for a show, or where Search didn't say. */
    fun foundFilm(t: Title): String? = foundAs[t.key]?.takeIf { it.startsWith("movie/") }?.substringAfter('/')
    /** The ids a title's times and subtitles go by: the source's own, what the person said it is, or a match beyond doubt. */
    suspend fun idsOf(t: Title, d: Details?, film: Boolean): Map<String, String> {
        // The name of a file of the person's own isn't asked about anywhere.
        if (t.onDevice) return emptyMap()
        // Opened from Search, it is the film found there: a Chinese site's name for it needn't be matched again.
        val own = d?.ids.orEmpty().let { l -> if (l["imdb"]?.startsWith("tt") == true || "tmdb" in l) l else foundAs[t.key]?.takeIf { it.startsWith("movie/") == film }?.let { l + ("tmdb" to it.substringAfter('/')) } ?: l }
        match(t)?.let { return own + ("imdb" to it.imdb) }
        // Its TMDB number's IMDb one (a website made from TMDB's says only that): its trailer from IMDb, plays here, its scores.
        if ("imdb" !in own) own["tmdb"]?.let { tm -> try { explore.imdbOf(tm, film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }?.takeIf { it.startsWith("tt") }?.let { return own + ("imdb" to it) }
        if ("imdb" in own || "mal" in own || !prefs.matchNames) return own
        val year = t.year ?: d?.title?.year
        // Already being matched, as its page opened ([matchSoon]): that answer, unless it found nothing and the details say more.
        val early = matching[t.key]?.let { m -> try { m.await() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
        val found = early ?: if (t.key in sure) sure[t.key] else try {
            matchOf(t, year, film).also { if (it != null || d != null) sure[t.key] = it }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (d != null && !film && explore.hasKey && t.key !in placed) try { val m = placedMatch(t, d, year, found); sure[t.key] = m; placed += t.key; return if (m == null) own else own + ("imdb" to m.imdb) }
            catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        return if (found == null) own else own + ("imdb" to found.imdb)
    }
    /**
     * [t]'s logo, the name as drawn for it: its details' own, else TMDB's by its ids (its own, or those its name matched). Where
     * those find none, TMDB's show of its name ([Explore.showFor]: a later season's show, a site's own year off, its country's), looked
     * for at the same time so it waits for nothing more. Null where there is none.
     */
    suspend fun logoFor(t: Title, d: Details?, film: Boolean): String? {
        d?.logo?.let { return it }
        return coroutineScope {
            val byName = if (t.explored || !prefs.matchNames || !explore.hasKey) null
                else async { try { explore.showFor(showNames(t.name), t.year ?: d?.title?.year, seasonInName(t.name), film, d?.tags?.let { explore.countryIn(it) }) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
            val ids = if (t.explored) (d?.ids ?: emptyMap()) + listOfNotNull(if (t.source == TMDB) "tmdb" to t.url.substringAfter('/') else null)
                // Ids its page gives (a website's TMDB number, an extension's IMDb id) at once, not after its name is matched.
                else d?.ids?.takeIf { it["imdb"]?.startsWith("tt") == true || it["tmdb"] != null } ?: try { idsOf(t, d, film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d?.ids.orEmpty() }
            val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") }
            val logo = if (imdb == null && ids["tmdb"] == null) null
                else try { explore.ratingOf(imdb, ids["tmdb"], film).second } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (logo != null) { byName?.cancel(); return@coroutineScope logo }
            val show = byName?.await()?.takeIf { it != ids["tmdb"] } ?: return@coroutineScope null
            try { explore.ratingOf(null, show, film).second } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        }
    }

    /**
     * The logos of titles about to be seen (a Home row's first ones), looked for a few at a time out of sight, so their pages draw
     * them at once ([TitleLogos]). Each found is given to [found] (its picture fetched there). Not on a TV, where memory is short, or on
     * a metered network; one already known is left.
     */
    suspend fun logosAhead(titles: List<Title>, found: (String) -> Unit) {
        if (!earlyOnPages || platform.metered || !prefs.matchNames || !explore.hasKey) return
        val gate = kotlinx.coroutines.sync.Semaphore(2)
        coroutineScope {
            for (t in titles.distinctBy { it.key }) {
                if (t.read || t.type == "Live" || t.trailer || explore.logos.of(t.key) != null) continue
                launch { gate.withPermit {
                    val got = try { logoFor(t, null, t.isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                    // Without its details, only a logo found is an answer: they may still bring one.
                    if (got != null) { explore.logos.keep(t.key, got); found(got) }
                } }
            }
        }
    }

    /** [t]'s IMDb number by its name and year alone, where it is beyond doubt; null where names aren't to be matched ([Prefs.matchNames]). */
    internal suspend fun namedImdb(t: Title, year: Int?, film: Boolean): String? = if (prefs.matchNames) matchOf(t, year, film)?.imdb?.takeIf { it.startsWith("tt") } else null
    private suspend fun matchOf(t: Title, year: Int?, film: Boolean): Match? {
        // Without what a site adds of its version or country: "Buy My Boss (Uncut Version)" is Buy My Boss.
        // The first season said is the show itself, its episodes counted alike.
        val name = firstSeasonless(untagged(t.name))
        val found = matches(lookupName(name), film)
        surely(name, year, film, found)?.let { return it }
        // Two names in one: each looked up, and they must agree where the year is off by one.
        val names = otherNames(name)
        if (names.isNotEmpty() && year != null) coroutineScope { names.map { n -> async { n to runCatching { matches(lookupName(n), film) }.getOrDefault(emptyList()) } }.awaitAll().toMap() }
            .let { byOtherNames(names, year, film, it) }?.let { return it }
        return if (foreign(name) && year != null) agreed(name, year, film, found, firstSuggestion(withTimeoutOrNull(6000) { platform.fetch("https://v3.sg.media-imdb.com/suggestion/x/${enc(name)}.json") }.orEmpty())) else null
    }
    private val matching = HashMap<String, Deferred<Match?>>()
    /**
     * A show's IMDb id looked for by its name and year as its page opens, alongside its source's details rather than after them,
     * so its episodes' pictures ([findLooks]) can come as soon as its episodes do. Only what is surely a series: a film matched as
     * one would be wrong.
     */
    fun matchSoon(t: Title) {
        if (t.type !in setOf("TvSeries", "AsianDrama", "Cartoon") || t.year == null || !prefs.matchNames || t.key in sure || t.key in matching || match(t) != null) return
        if (t.source == DIRECT || t.source == TMDB || t.source == LIVE || source(t.source)?.let { it.addon != null || it.manga != null || it.novel || it.myo } == true) return
        matching[t.key] = scope.async { matchOf(t, t.year, false).also { if (it != null) sure[t.key] = it } }.also { j -> j.invokeOnCompletion { matching.remove(t.key) } }
    }

    /**
     * [d]'s age rating and logo: its source's, else TMDB's by the ids [ids] (its own, or those a name was matched to).
     * Nulls where neither has them; never a failure.
     */
    suspend fun ratingOf(t: Title, d: Details, ids: Map<String, String> = d.ids): Pair<String?, String?> {
        if (d.rating != null && d.logo != null || t.explored || t.read || t.type == "Live" || t.onDevice) return d.rating to d.logo
        val got = try { explore.ratingOf(ids["imdb"]?.takeIf { it.startsWith("tt") }, ids["tmdb"], t.isFilm || d.episodes.isEmpty()) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to null }
        return (d.rating ?: got.first) to (d.logo ?: got.second)
    }

    /** [d]'s cast with TMDB's pictures where its source names them alone, by its ids or those a name was matched to. As it was where TMDB can't say; never a failure. */
    suspend fun castOf(t: Title, d: Details): List<Person> {
        if (d.cast.all { it.picture != null } || t.explored || t.read || t.source == ANILIST || t.type == "Live") return d.cast
        val film = t.isFilm || d.episodes.isEmpty()
        return try { val ids = idsOf(t, d, film); explore.facesOf(d.cast, ids["imdb"]?.takeIf { it.startsWith("tt") }, ids["tmdb"], film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.cast }
    }

    fun searched(q: String) = change { it.copy(searches = remembered(it.searches, q)) }
    fun forgetSearch(q: String) = change { s -> s.copy(searches = s.searches.filter { it != q }) }
    fun clearSearches() = change { it.copy(searches = emptyList()) }
    private val hinted = LinkedHashMap<String, List<Hint>>()
    /** Titles known by what is typed; none where it can't be asked. */
    suspend fun known(typed: String): List<Hint> {
        val q = typed.trim().lowercase()
        if (!prefs.hints || q.length < 2 && !foreign(q)) return emptyList()
        hinted[q]?.let { return it }
        val got = try { withContext(Dispatchers.Default) { withTimeout(5000) { parseHints(platform.fetch("https://v3.sg.media-imdb.com/suggestion/x/${enc(q)}.json")) } } } catch (e: TimeoutCancellationException) { return emptyList() } catch (e: CancellationException) { throw e } catch (_: Throwable) { return emptyList() }
        hinted[q] = got; if (hinted.size > 60) hinted.remove(hinted.keys.first())
        return got
    }
    val services = SubtitleServices(platform) { saved.keys }
    fun setKeys(block: (Keys) -> Keys) = change { it.copy(keys = block(it.keys)) }
    /**
     * Services with a key come first, then the person's Stremio subtitle add-ons, then the open one, which needs none.
     * So a title from any source (a CloudStream extension too) has the add-ons' subtitles. One that fails leaves the others.
     */
    suspend fun onlineSubtitles(m: Match, season: Int, number: Int): List<Subtitle> = coroutineScope {
        val type = if (m.film) "movie" else "series"; val id = if (m.film) m.imdb else "${m.imdb}:$season:$number"
        val openBase = "https://opensubtitles-v3.strem.io"
        val own = async(Dispatchers.Default) { if (services.any) services.search(m, season, number, prefs.subtitleLang) else emptyList() }
        val addons = addonsOn.filter { it.base != openBase && it.gives("subtitles", type, id) }.map { a -> async(Dispatchers.Default) { try { withTimeout(12_000) { parseAddonFound(platform.fetch("${a.base}/subtitles/${enc(type)}/${enc(id)}.json"), a.name) } } catch (e: TimeoutCancellationException) { emptyList() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() } } }
        val open = async(Dispatchers.Default) { try { Result.success(parseOnlineSubtitles(platform.fetch("$openBase/subtitles/$type/$id.json"), prefs.subtitleLang)) } catch (e: CancellationException) { throw e } catch (t: Throwable) { Result.failure(t) } }
        val a = own.await() + addons.awaitAll().flatten(); val b = open.await()
        if (a.isEmpty() && b.isFailure) throw b.exceptionOrNull()!!
        inLanguageOrder((a + b.getOrDefault(emptyList())).distinctBy { it.url }, prefs.subtitleLang)
    }
    fun match(t: Title) = saved.matches[t.key]
    /** What it was found to be by itself, this time the app is open. */
    fun found(t: Title): Match? = match(t) ?: sure[t.key]
    /**
     * What a title's episodes look like, once found ([findLooks]): by season and number, and the season unnumbered ones are.
     * Of anime (from Kitsu, a season to a title) the season isn't asked.
     */
    class Looks(val unnumbered: Int, val by: Map<Pair<Int, Int>, EpisodeLook>, val seasons: Boolean = true,
        /** Each season's poster by its number here (TMDB's, where its seasons are this one's, else AniList's cover of it); null where never asked. */ val posters: Map<Int, String>? = null) {
        /**
         * By the number its name says where it says one ("Episode 29.1" is a part that has no picture; after a part, the count
         * a source keeps runs ahead of the episodes), else the one the source gives it.
         */
        fun of(e: Episode): EpisodeLook? {
            val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return null } ?: e.number ?: return null
            return by[(if (seasons) e.season ?: unnumbered else 0) to n]
        }
        /** Of the episode a title was left at ([Progress]): as [of] finds an episode. */
        fun of(p: Progress): EpisodeLook? = of(Episode(p.episode, p.season, p.number, p.data, null, null, null))
    }
    private val looks = mutableStateMapOf<String, Looks>()
    private val looking = HashSet<String>()
    /** The episodes whose picture was looked for from Home, while the app runs ([findStill]). */
    internal val stillsAsked = HashSet<String>()
    private val lookingAnime = Mutex()
    private val kitsu = Kitsu(platform)
    private val kitsuOf = HashMap<String, String?>()
    /** When each title's were last found: those kept are the latest 100, and one with an episode still pictureless is asked again a day on. */
    private val lookedAt = HashMap<String, Long>()
    /** Kept from before the country was looked at ([KeptLooks.v]): found anew as they open, in case they are a namesake's. */
    private val unplaced = HashSet<String>()
    /** Kept from before what an episode is about was ([KeptLooks.v]): these episodes are asked for once more, for that. */
    private val wordless = HashMap<String, Set<Pair<Int, Int>>>()
    /** The same of the day each came out ([KeptLooks.dated]). */
    private val dateless = HashMap<String, Set<Pair<Int, Int>>>()
    private val looksRead = CompletableDeferred<Unit>()
    private val looksWrite = Mutex()
    fun looks(t: Title): Looks? = looks[t.key]
    internal fun putLooks(t: Title, l: Looks) { looks[t.key] = l }
    /** The pictures found before, so a title seen already has them (and its page their layout) at once. */
    private suspend fun readLooks() {
        try {
            val kept = withContext(Dispatchers.Default) { platform.read("looks.json")?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Map<String, KeptLooks>>(it) }.getOrNull() } }.orEmpty()
            for ((k, v) in kept) {
                // Not one picture: asked again as it opens, not a day on (anime Kitsu has none of now come from TMDB too).
                if (k in looks || v.eps.none { it.pic != null }) continue
                looks[k] =Looks(v.unnumbered, v.eps.associate { (it.s to it.n) to EpisodeLook(it.name, it.pic, it.about, aired = it.out) }, v.seasons,
                    // From before AniList's covers: asked again once where a season has none.
                    v.posters?.takeIf { p -> v.v >= 2 || v.eps.all { it.s < 1 || it.s in p } })
                lookedAt[k] = v.at; if (v.kitsu != null) kitsuOf[k] = v.kitsu
                if (v.v < 1 && v.seasons) unplaced += k
                if (!v.dated) dateless[k] = v.eps.filter { it.out == null }.mapTo(HashSet()) { it.s to it.n }
                if (v.v < 3) wordless[k] = v.eps.filter { it.about == null }.mapTo(HashSet()) { it.s to it.n }
            }
        } finally { looksRead.complete(Unit) }
    }
    private fun keepLooks(t: Title, l: Looks) {
        looks[t.key] = l; lookedAt[t.key] = platform.now(); unplaced -= t.key
        // TMDB's come whole; anime's a page at a time (animeLooks).
        if (l.seasons) { wordless -= t.key; dateless -= t.key }
        writeLooks()
    }
    /** [t]'s were another show's, and its own isn't known. */
    private fun dropLooks(t: Title) { looks.remove(t.key); lookedAt.remove(t.key); unplaced -= t.key; writeLooks() }
    private fun writeLooks() {
        val keep = lookedAt.entries.sortedByDescending { it.value }.take(100).withIndex().mapNotNull { (i, x) -> val (k, at) = x; looks[k]?.let { l -> k to KeptLooks(l.unnumbered, l.seasons, at, kitsuOf[k], l.by.map { (p, e) -> KeptLook(p.first, p.second, e.name, e.picture,
            // Those of the latest titles alone: what is kept is read as the app opens.
            e.plot?.takeIf { i < 40 }?.let { if (it.length > 240) it.take(240).trimEnd() + "…" else it }, e.aired) }, l.posters, if (k in unplaced) 0 else if (i >= 40 || !wordless[k].isNullOrEmpty()) 2 else 3, dateless[k].isNullOrEmpty()) } }.toMap()
        scope.launch { looksWrite.withLock { withContext(Dispatchers.Default) { runCatching { platform.write("looks.json", json.encodeToString(keep)) } } } }
    }
    /**
     * Whether [e] has no picture yet and may be asked for again: it is numbered, and a day has gone by since the last time;
     * at once where it was never asked for ([unasked]: anime's pages that weren't fetched; TMDB's seasons come whole).
     */
    private fun lacks(t: Title, l: Looks, e: Episode, unasked: Boolean = false): Boolean {
        val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return false } ?: e.number ?: return false
        val k = (if (l.seasons) e.season ?: l.unnumbered else 0) to n
        if (k in wordless[t.key].orEmpty() && l.by[k]?.plot == null && (!l.seasons || explore.hasKey)) return true
        if (k in dateless[t.key].orEmpty() && l.by[k]?.aired == null && (!l.seasons || explore.hasKey)) return true
        return l.by[k]?.picture == null && (unasked && k !in l.by || platform.now() - (lookedAt[t.key] ?: 0) > 86_400_000)
    }
    /**
     * Finds pictures for [t]'s [episodes]. Anime known by its MyAnimeList or AniList id: on Kitsu, those [near] what is shown
     * (a long one a page at a time). Otherwise on TMDB, all at once: by its own TMDB id, the IMDb id it goes by (its source's, or
     * a match beyond doubt, as for skip times and subtitles), or for a torrent pack, the show its name says; none without a TMDB
     * key, or where nothing is sure. Unnumbered seasons are the one the title's name says, else the first. What was found
     * before is kept, and asked again only for episodes still without a picture.
     */
    suspend fun findLooks(t: Title, d: Details?, episodes: List<Episode>, near: List<Episode> = episodes) {
        if (t.type == "Live" || t.read || episodes.count { it.number != null } < 2) return
        looksRead.await()
        try {
            val mal = d?.ids?.get("mal"); val anilist = d?.ids?.get("anilist") ?: t.url.takeIf { t.source == ANILIST }
            // Found anew, once: only where it went by its name, and once its details are there.
            val anew = t.key in unplaced && d != null && explore.hasKey && t.source != TMDB && t.source != DIRECT && d.ids["imdb"] == null && d.ids["tmdb"] == null
            val had = looks[t.key]?.takeIf { !anew }
            if (t.key in kitsuOf || had?.seasons == false || (t.source != DIRECT && t.source != TMDB && (mal != null || anilist != null))) return animeLooks(t, mal, anilist, near)
            // Kept from before seasons had posters: asked again once, for them.
            if (had != null && episodes.none { lacks(t, had, it) } && (had.posters != null || !explore.hasKey)) return
            if (!looking.add(t.key)) return
            try {
                val unnumbered = seasonInName(t.name) ?: 1
                val imdb = if (t.source == DIRECT) null else (d?.ids?.get("imdb") ?: idsOf(t, d, false)["imdb"])?.takeIf { Regex("^tt\\d+$").matches(it) }
                // At once by its IMDb id, as Stremio has them: metahub's pictures are TMDB's, with no key and no asking which show
                // it is. TMDB, where there is a key, then says which have none and gives the names.
                val quick = if (imdb != null && had == null) metahubLooks(imdb, episodes, unnumbered) else emptyMap()
                if (quick.isNotEmpty()) { if (explore.hasKey) looks[t.key] = Looks(unnumbered, quick) else keepLooks(t, Looks(unnumbered, quick)) }
                if (!explore.hasKey) return
                val show = when {
                    t.source == TMDB -> t.url.takeIf { it.startsWith("tv/") }?.substringAfter('/')
                    t.source == DIRECT -> showOfPack(t.name).let { (name, year) -> explore.lookUp(name, year, true)?.tmdb }
                    else -> (d?.ids?.get("tmdb")?.takeIf { d.title.source == TMDB } ?: imdb?.let { explore.showOfImdb(it) }
                        // A season as a title of its own, without ids: its show, where TMDB's season began the year it says.
                        ?: seasonInName(t.name)?.let { n -> (t.year ?: d?.title?.year)?.let { y -> explore.showOfSeason(lookupName(t.name), n, y) } }
                        // Not on IMDb (many Chinese dramas), or on TMDB without its IMDb id (new ones): TMDB by its name, or either
                        // of its two, and its year (one off at most).
                        ?: (t.year ?: d?.title?.year)?.takeIf { seasonInName(t.name) == null && prefs.matchNames }?.let { y -> untagged(t.name).let { n -> otherNames(n).ifEmpty { listOf(n) } }.map(::lookupName).filter { it.isNotBlank() }.let { try { explore.showNamed(it, y, d?.tags?.let(explore::countryIn)) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } })
                // A show TMDB doesn't know by that id has no pictures on metahub either.
                } ?: run { wordless -= t.key; dateless -= t.key; if (anew) dropLooks(t) else if (quick.isNotEmpty()) looks.remove(t.key) else if (had != null && had.posters == null) looks[t.key] = Looks(had.unnumbered, had.by, had.seasons, emptyMap()); return }
                val all = explore.episodesOf(show, episodes.mapNotNull { if (it.number != null) it.season ?: unnumbered else null }.distinct().take(40))
                    // Those shown at once keep their address (the same picture, already loading); those TMDB has none of, none.
                    .mapValues { (k, e) -> quick[k]?.let { q -> EpisodeLook(e.name, q.picture?.takeIf { e.picture != null }, e.plot, e.vote, e.votes, e.aired) } ?: e }
                // A season the source numbers on past TMDB's last episode: counted on through TMDB's next seasons, as IMDb and metahub
                // count it, or with extras or new episodes after TMDB's last, or otherwise from the start (a film in three parts TMDB
                // has as one), where each picture would be another episode's.
                // Counted as pictures are ([Looks.of]): a part ("Episode 40.1", Kisskh's 41) has none, and is no sign of counting otherwise.
                val past = episodes.mapNotNull { e -> (numberInName(e.name)?.let { it.toIntOrNull() ?: return@mapNotNull null } ?: e.number)?.let { (e.season ?: unnumbered) to it } }
                    .groupBy({ it.first }, { it.second }).filter { (s, ns) -> all.keys.any { it.first == s } && ns.max() > all.keys.filter { it.first == s }.maxOf { it.second } }.keys
                val onward = HashMap<Pair<Int, Int>, EpisodeLook>()
                for (s in past) onward += countedOn(show, s, episodes.filter { (it.season ?: unnumbered) == s }, quick)
                // A long anime's seasons counted otherwise than TMDB's (AIOMetadata's, by TVDB's): each the one it is there.
                val moved = renumbered(all.keys, episodes, unnumbered).filterKeys { it.first !in past }.mapNotNull { (k, at) -> all[at]?.let { k to it } }.toMap()
                val by = all.filterKeys { it.first !in past } + onward + moved
                val gone = past - onward.keys.map { it.first }.toSet()
                // Seasons' posters where a season here is TMDB's of that number: not one counted on or renumbered (another's poster).
                val unlike = past + moved.keys.map { it.first }
                val own = explore.seasonPosters(show).filterKeys { it !in unlike }
                // Those without, by the day each began: AniList's cover of it, where it is an anime. Asked once the pictures are
                // there; till it has answered, too few of TMDB's aren't kept as all there are, so that it is asked again.
                val here = episodes.mapNotNull { if (it.number != null) it.season ?: unnumbered else null }.filter { it > 0 }.distinct()
                val began = if (here.size < 2) emptyMap() else here.filter { it !in own }.mapNotNull { s -> by[s to 1]?.aired?.let { s to it } }.toMap()
                val posters = own.takeIf { began.isEmpty() || seasonPosters(here, own, "") != null }
                if (by.isNotEmpty() || gone.isNotEmpty() && had != null) keepLooks(t, Looks(unnumbered, had?.by.orEmpty().filterKeys { it.first !in gone } + by, posters = posters))
                else if (had != null) keepLooks(t, Looks(had.unnumbered, had.by, had.seasons, posters))
                else if (anew) dropLooks(t)
                else if (quick.isNotEmpty()) looks.remove(t.key)
                if (began.isNotEmpty()) looks[t.key]?.let { l -> val more = explore.seasonCovers(show, began); if (posters == null || more.isNotEmpty()) keepLooks(t, Looks(l.unnumbered, l.by, l.seasons, own + more)) }
            } finally { looking.remove(t.key) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    /**
     * The episodes of a season [s] the source numbers on past TMDB's season, each the one of TMDB's it is: by its own number where
     * TMDB numbers on through its seasons too (Naruto Shippuden's 500, One Piece's: its season 20 begins at 414), else that far on
     * through them (Hunter x Hunter's 148 as 62, 74 and 12); one TMDB hasn't (new, or an extra) has none. Where both give names
     * alike, they are followed, an extra here or there moving the count; where they say nothing (none, or another translation),
     * taken where TMDB numbers them on, holds them all (not over twice as many), or all but a couple at the end of a long season. Else none: counted otherwise (Samurai Jack's film, three parts here and
     * one there), each would be another's picture.
     */
    private suspend fun countedOn(show: String, s: Int, mine: List<Episode>, quick: Map<Pair<Int, Int>, EpisodeLook>): Map<Pair<Int, Int>, EpisodeLook> {
        fun numberOf(e: Episode) = numberInName(e.name)?.toIntOrNull() ?: e.number
        val most = mine.mapNotNull(::numberOf).maxOrNull() ?: return emptyMap()
        val next = explore.episodesOf(show, (s..s + 59).toList()).entries.filter { it.key.first >= s }.sortedWith(compareBy({ it.key.first }, { it.key.second }))
        val seasons = next.groupBy { it.key.first }.values
        val numberedOn = seasons.size > 1 && seasons.drop(1).all { part -> part.first().key.second > 1 }
        val byNumber = if (numberedOn) next.associate { it.key.second to it } else next.withIndex().associate { (i, x) -> i + 1 to x }
        // The names, where both give them alike often enough to say: followed along, the count moving with them where an extra
        // here or there (a recap, 14.5) puts them one or two along. Names of another translation, never alike, say nothing.
        val names = mine.mapNotNull { e -> numberOf(e)?.let { n -> ownTitle(e.name, e.number)?.let { n to it } } }.toMap()
        fun alike(n: Int, by: Int) = names[n]?.let { ours -> byNumber[n + by]?.value?.name?.let { sameName(ours, it) } } == true
        val told = (-3..3).maxOf { by -> names.keys.count { alike(it, by) } }
        val at = if (told >= 3 && told >= names.size * 0.2) {
            var by = 0
            (1..most).mapNotNull { n ->
                // Not alike where it was: where this one and the next named one are, near; one alike nowhere, the next named one
                // alike one or two along (a recap here only), none.
                if (n in names && !alike(n, by)) {
                    val o = (by - 3..by + 3).sortedBy { kotlin.math.abs(it - by) }.firstOrNull { o -> alike(n, o) && names.keys.filter { it > n }.take(2).let { more -> more.isEmpty() || more.any { alike(it, o) } } }
                    if (o != null) by = o else if (names.keys.firstOrNull { it > n }?.let { nx -> !alike(nx, by) && (by - 3..by + 3).any { it != by && alike(nx, it) } } == true) return@mapNotNull null
                }
                byNumber[n + by]?.let { n to it }
            }
        } else if (numberedOn || next.size in most..most * 2 || most - next.size in 1..maxOf(2, most / 10) && next.size >= 20) (1..most).mapNotNull { n -> byNumber[n]?.let { n to it } }
        else return emptyMap()
        // metahub's address only where TMDB numbers it the same (its first season): past there metahub has none (404).
        return at.associate { (n, x) -> val k = s to n; k to (quick[k]?.takeIf { x.key == k }?.let { q -> EpisodeLook(x.value.name, q.picture?.takeIf { x.value.picture != null }, x.value.plot, x.value.vote, x.value.votes, x.value.aired) } ?: x.value) }
    }
    /** Two names of one episode, as a source and TMDB write them ("Naruto Shippuden, Sasuke's Story: Sunrise, Part 2: Coliseum", "Sasuke's Story, Sunrise, Part 2: Colosseum"): most of the shorter's words in the other. */
    private fun sameName(a: String, b: String): Boolean {
        fun words(x: String) = x.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 || it.any(Char::isDigit) }.toSet()
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return bareName(a) == bareName(b)
        val (few, many) = if (x.size <= y.size) x to y else y to x
        return few.count { it in many } >= few.size * 0.6
    }
    /** An episode's name to compare: its letters and digits, lower case. */
    private fun bareName(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
    /** Pictures of [episodes] as Stremio's Cinemeta gives them, by the show's IMDb id, season and number: TMDB's, through metahub. */
    private fun metahubLooks(imdb: String, episodes: List<Episode>, unnumbered: Int) = episodes.mapNotNull { e ->
        val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return@mapNotNull null } ?: e.number ?: return@mapNotNull null
        val season = e.season ?: unnumbered
        // Season 0 is the extras, which IMDb and TMDB count otherwise.
        if (season < 1 || n < 1) null else (season to n) to EpisodeLook(null, "https://episodes.metahub.space/$imdb/$season/$n/${if (platform.lowMemory) "w185" else "w300"}.jpg", null)
    }.toMap()
    private suspend fun animeLooks(t: Title, mal: String?, anilist: String?, near: List<Episode>) = lookingAnime.withLock {
        val had = looks[t.key] ?: Looks(0, emptyMap(), seasons = false)
        val numbers = near.filter { lacks(t, had, it, unasked = true) }.mapNotNull { e -> numberInName(e.name)?.toIntOrNull() ?: e.number }
        if (numbers.isEmpty()) return@withLock
        val anime = if (t.key in kitsuOf) kitsuOf[t.key] else kitsu.animeOf(mal, anilist).also { kitsuOf[t.key] = it }
        val got = HashMap(anime?.let { kitsu.episodesOf(it, numbers) }.orEmpty()); var failed = false
        // What Kitsu has no picture of (most of what is new): TMDB's, its name where Kitsu has none.
        if (numbers.any { got[it]?.picture == null } && (mal != null || anilist != null)) {
            val more = try { explore.animeEpisodes(mal, anilist, anime?.let { runCatching { kitsu.about(it) }.getOrNull() }, listOf(t.name)) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            for (n in numbers) { val k = got[n]; if (k?.picture != null) continue; val m = more?.get(n) ?: continue; got[n] = EpisodeLook(k?.name ?: m.name, m.picture, k?.plot ?: m.plot, m.vote, m.votes, k?.aired ?: m.aired) }
            // TMDB couldn't be asked (AniList's limit, no connection): only what has a picture is kept, so the rest is asked again.
            if (more == null) { failed = true; got.entries.removeAll { it.value.picture == null } }
        }
        // Asked again for what they are about: a picture had before stays.
        for ((n, x) in got.toMap()) if (x.picture == null) had.by[0 to n]?.picture?.let { got[n] = EpisodeLook(x.name, it, x.plot, x.vote, x.votes, x.aired) }
        if (!failed && got.isNotEmpty()) wordless[t.key]?.let { w -> wordless[t.key] = w - numbers.map { 0 to it }.toSet() }
        if (!failed && got.isNotEmpty()) dateless[t.key]?.let { w -> dateless[t.key] = w - numbers.map { 0 to it }.toSet() }
        if (got.isNotEmpty()) keepLooks(t, Looks(0, had.by + got.mapKeys { 0 to it.key }, seasons = false))
        else if (looks[t.key] != null && !failed) lookedAt[t.key] = platform.now()
    }
    fun setMatch(t: Title, m: Match) { looks.remove(t.key); change { it.copy(matches = (it.matches + (t.key to m)).let { all -> if (all.size > 300) all.entries.drop(1).associate { e -> e.key to e.value } else all }) } }

    /** Titles by name, series and films together, the kind asked for first. */
    suspend fun matches(name: String, film: Boolean): List<Match> = coroutineScope {
        val q = name.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c.toChar().isLetterOrDigit() && c < 128) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
        suspend fun ask(kind: String) = withContext(Dispatchers.Default) { parseMatches(platform.fetch("https://v3-cinemeta.strem.io/catalog/$kind/top/search=$q.json"), kind == "movie") }
        val both = listOf(async { runCatching { ask("series") } }, async { runCatching { ask("movie") } }).awaitAll()
        if (both.all { it.isFailure }) throw EngineError(tr("No answer"))
        val (series, films) = both.map { it.getOrDefault(emptyList()).take(6) }
        if (film) films + series else series + films
    }

    // Library
    fun isSaved(t: Title) = saved.library.any { it.key == t.key }

    /** The sharper posters shown, by title key: none where they are turned off or the person keeps the source's own. Every poster reads it; it changes only when one does. */
    private val shownCovers by androidx.compose.runtime.derivedStateOf { val s = saved; if (!s.prefs.hdCovers) emptyMap() else s.covers.filter { (k, v) -> v.isNotEmpty() && k !in s.ownCovers } }
    /** [t]'s sharper poster, where one shows in place of its source's ([Poster]). */
    fun coverOf(t: Title): String? = shownCovers[t.coverKey]
    /** Whether [t] has a sharper poster to choose, shown or not; none in a private space, whose titles stay its own. */
    fun hasCover(t: Title) = prefs.hdCovers && space == null && !saved.covers[t.coverKey].isNullOrEmpty()
    /** [t] with its source's own poster ([own]) or the sharper one, on every device. */
    fun keepOwnCover(t: Title, own: Boolean) = change { s -> s.copy(ownCovers = if (own) s.ownCovers + t.coverKey else s.ownCovers - t.coverKey) }
    /** Posters found in place of a source's own that won't load (its site lost the file), by title key: "" where none. This run only. */
    private val standIns = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** [t]'s poster found in place of its source's lost one, where one was found this run: shown first, at once, as the list scrolls. */
    fun standInOf(t: Title): String? = standIns[t.coverKey]?.ifEmpty { null }
    /**
     * Those found, kept on this device across starts (standins.json): a lost poster isn't looked up again each time the app
     * starts. Not synced: what another device finds for itself. Those none was found for are asked again next start.
     */
    private suspend fun readStandIns() {
        val kept = withContext(Dispatchers.Default) { platform.read("standins.json")?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } }.orEmpty()
        kept.forEach { (k, v) -> if (k !in standIns) standIns[k] = v }
    }
    /**
     * The sign-ins of people's own servers ([SignIns]), kept on this device alone (as the extension's settings keep them),
     * so that their covers load at start, before the extension does. Never synced or backed up.
     */
    private suspend fun readSignIns() {
        SignIns.keeping = { space == null }
        SignIns.onKept = { val all = SignIns.kept; scope.launch { runCatching { platform.write("signins.json", json.encodeToString(all)) } } }
        withContext(Dispatchers.Default) { platform.read("signins.json")?.let { runCatching { json.decodeFromString<Map<String, Map<String, String>>>(it) }.getOrNull() } }?.let(SignIns::restore)
    }
    private suspend fun writeStandIns() {
        val found = standIns.filterValues { it.isNotEmpty() }.entries.toList().takeLast(3000).associate { it.key to it.value }
        runCatching { platform.write("standins.json", json.encodeToString(found)) }
    }
    private val standInTurn = kotlinx.coroutines.sync.Mutex()
    /**
     * A poster for [t] in place of its source's own, which won't load: AniList's or TMDB's, one surely of that name
     * ([Explore.coverFor]), asked one at a time (AniList takes 90 a minute). Null where none; not in a private space, whose
     * titles aren't asked about.
     */
    suspend fun standInCover(of: Title): String? {
        val t = if (of.spoken) novelOf(of) else of
        if (space != null || SignIns.own(t.poster)) return null
        val kind = coverKind(t, source(t.source)?.addon != null) ?: return null
        standInTurn.withLock {
            standIns[t.key]?.let { return it.ifEmpty { null } }
            val kinds = if (kind == CoverKind.Either) listOf(CoverKind.Anime, CoverKind.Either) else coverKinds(t, source(t.source)?.types.orEmpty())
            var asked = false
            for (k in kinds) for (name in standInNames(t)) {
                val got = try { withTimeout(15_000) { explore.coverFor(name, t.year, k) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (got != null) asked = true
                if (k.anilist) delay(700)
                if (!got.isNullOrEmpty()) { standIns[t.key] = got; writeStandIns(); return got }
            }
            if (asked) standIns[t.key] = ""
            return null
        }
    }
    private var findingCovers: Job? = null
    /** Titles asked about this run and not answered (no TMDB key, no network): not asked again until the app starts again. */
    private val coverUnasked = HashSet<String>()
    /** Titles as their own page told them this run ([coverAgain]), by title key. */
    private val coverTold = HashMap<String, Title>()
    private fun coverKindsOf(t: Title) = source(t.source).let { o -> coverKinds(t, o?.types.orEmpty(), o != null && (o.addon != null || o.server != null)) }
    /** [t]'s page is read: where none was found for it as it was saved, and its page tells its year or another kind, it is looked for by those. */
    private fun coverAgain(t: Title, told: Title) {
        if (!prefs.hdCovers || space != null || saved.covers[t.key] != "" || t.key in coverTold) return
        val mine = saved.library.firstOrNull { it.key == t.key } ?: return
        if ((told.year == null || told.year == mine.year) && told.type == mine.type) return
        coverTold[t.key] = mine.copy(name = told.name.ifBlank { mine.name }, year = told.year ?: mine.year, type = told.type ?: mine.type)
        change(quiet = true) { s -> s.copy(covers = s.covers - t.key) }
        findCovers()
    }
    /**
     * Sharper posters for My list's titles not yet looked up ([Explore.coverFor]), one title at a time in the background, kept as
     * they come. Not in a private space, whose titles aren't to be written outside it, nor asked about.
     */
    fun findCovers() {
        if (!prefs.hdCovers || space != null || findingCovers?.isActive == true) return
        findingCovers = scope.launch {
            delay(2_000)
            // Those an older version found none for, looked for as this one does.
            if (saved.coversAsked < COVERS_ASKED && space == null) change(quiet = true) { s -> s.copy(covers = s.covers.filterValues { it.isNotEmpty() }, coversAsked = COVERS_ASKED) }
            val found = LinkedHashMap<String, String>()
            fun keep() {
                if (found.isEmpty()) return
                val f = LinkedHashMap(found); found.clear()
                change(quiet = true) { s -> s.copy(covers = (s.covers + f).let { all -> if (all.size > COVERS_MOST) all.entries.drop(all.size - COVERS_MOST).associate { it.key to it.value } else all }) }
            }
            var waits = 0
            try {
                while (prefs.hdCovers && space == null) {
                    val s = saved
                    val t = s.library.firstOrNull { it.key !in s.covers && it.key !in found && it.key !in coverUnasked && !SignIns.own(it.poster) && coverKindsOf(it).isNotEmpty() }
                    if (t == null) {
                        // Those of no kind to look up: known, so they aren't gone over again. One with no name yet may get one.
                        s.library.filter { it.name.isNotBlank() && it.key !in s.covers && it.key !in found && it.key !in coverUnasked }.forEach { found[it.key] = "" }
                        break
                    }
                    val by = coverTold[t.key] ?: t
                    val kinds = coverKindsOf(by)
                    var got: String? = ""; var wait = 0L
                    for (kind in kinds) {
                        got = try { withTimeout(20_000) { explore.coverFor(by.name, by.year, kind, match(t)?.imdb?.takeIf { !kind.anilist }) } } catch (e: CancellationException) { if (!isActive) throw e; null } catch (e: Explore.AskedToWait) { wait = e.seconds; null } catch (_: Throwable) { null }
                        // Found, or it couldn't be asked: not known to have none, so the next isn't asked in its place.
                        if (got != "") break
                    }
                    // Asked to wait: the same title again after it, not left until the app starts again.
                    if (wait > 0 && waits++ < 5) { keep(); delay(wait * 1000); continue }
                    if (wait == 0L) waits = 0
                    if (got == null) coverUnasked += t.key else found[t.key] = got
                    if (found.size >= 8) keep()
                    // AniList takes 30 a minute of late (90 before), TMDB many more.
                    delay(if (kinds.any { it.anilist }) 2_100 else 150)
                }
            } finally { withContext(NonCancellable) { keep() } }
        }
    }
    /** [titles] put at the top of My list, or of collection [id], in their order: those already there stay where they are. */
    fun addTitles(id: String?, titles: List<Title>) = change { s ->
        fun new(have: List<Title>) = have.map { it.key }.toHashSet().let { k -> titles.distinctBy { it.key }.filter { it.key !in k } }
        if (id == null) s.copy(library = new(s.library) + s.library)
        else s.copy(collections = s.collections.map { c -> if (c.id != id) c else c.copy(items = new(c.items) + c.items, left = c.left - titles.map { md5(it.key) }.toSet()) })
    }
    fun toggleSaved(t: Title) { if (isSaved(t)) sync.gone("b", t); change { s -> s.copy(library = if (s.library.any { it.key == t.key }) s.library.filter { it.key != t.key } else listOf(t) + s.library) } }
    /** In My list or in one of the person's own. */
    fun kept(t: Title) = isSaved(t) || saved.collections.any { c -> c.items.any { it.key == t.key } }

    /**
     * What is saved already, for the marks that say so (a poster's ribbon, the title page, Save to): My list, the person's
     * collections and the lists on their trackers, by key and by name, kind and year, so that the same title from another
     * source counts too, and not a film of a series' name ([SavedMarks.kind]). Every poster reads it; it changes only when
     * one of those does. A tracker's Dropped isn't saved.
     */
    val savedMarks by androidx.compose.runtime.derivedStateOf {
        val s = saved; val keys = HashSet<String>(); val names = HashMap<String, MutableList<SavedMarks.Seen>>()
        fun add(t: Title, kind: String) { keys += t.key; plainTitle(t.name).takeIf { it.isNotEmpty() }?.let { names.getOrPut(SavedMarks.named(it, kind)) { ArrayList(1) } += SavedMarks.Seen(t) } }
        for (t in s.library) add(t, SavedMarks.kind(t))
        for (c in s.collections) for (t in c.items) add(t, SavedMarks.kind(t))
        // Those of the trackers signed in to ([TrackerLists] keeps no others); none in a private space, as [Trackers.shown].
        if (space == null) for (l in trackers.lists.all.values) for (x in l) if (x.shelf != OnList.Dropped) add(x.title, SavedMarks.kind(x))
        SavedMarks(keys, names)
    }

    // What [watchedMarks] is made of, each by itself: a place in a video kept, every few seconds, makes none of it again.
    private val finishedNow by androidx.compose.runtime.derivedStateOf { if (space != null) emptyList() else saved.let { s -> val pre = s.profile + "|"; s.done.entries.filter { it.key.startsWith(pre) }.map { it.value } } }
    private val goingNow by androidx.compose.runtime.derivedStateOf { if (space != null) emptyList() else saved.history.map { it.title }.filter { !it.isFilm }.distinctBy { it.key } }
    /** What is watched, or read to its end, for the posters that say so ([SeenLook], [watchedOf]). None in a private space, as [completed]. */
    val watchedMarks by androidx.compose.runtime.derivedStateOf { watchedOf(finishedNow, goingNow, if (space == null) trackers.lists.all.values else emptyList()) }

    private val readShelf by androidx.compose.runtime.derivedStateOf { libraryAll(this).filter { it.forReading } }
    /** The saved manga and novels that are on a tracker's list, whatever shelf of it, matched as the title page does: for the Library's filter. Worked out again only when either changes. */
    val trackedKeys by androidx.compose.runtime.derivedStateOf {
        if (space != null) return@derivedStateOf emptySet()
        val keys = HashSet<String>(); val names = HashMap<String, MutableList<SavedMarks.Seen>>()
        for (l in trackers.lists.all.values) for (x in l) { keys += x.title.key; plainTitle(x.title.name).takeIf { it.isNotEmpty() }?.let { names.getOrPut(SavedMarks.named(it, SavedMarks.kind(x))) { ArrayList(1) } += SavedMarks.Seen(x.title) } }
        val on = SavedMarks(keys, names)
        // Under another name there: by its number as it was found.
        val called = trackers.lists.namesKnown()
        readShelf.filter { t -> on.has(t) || plainName(t.name) in called }.mapTo(HashSet<String>()) { it.key }
    }

    /** Where [t] is saved, this one or the same title from elsewhere: for the title page and Save to. */
    fun savedWhere(t: Title): SavedWhere {
        val s = saved; val plain = plainTitle(t.name); val kinds = SavedMarks.kinds(t)
        // Source and address compared as they are: a title's key is a new string each time, made for each of hundreds of saved titles.
        fun its(o: Title) = o.url == t.url && o.source == t.source
        fun same(o: Title, kind: String = SavedMarks.kind(o)) = its(o) || plain.isNotEmpty() && kind in kinds && plainTitle(o.name) == plain && SavedMarks.same(t.name, t.year, o.year, SavedMarks.articled(o.name))
        val mine = s.library.firstOrNull { its(it) } ?: s.library.firstOrNull { same(it) }
        val lists = if (space == null) trackers.lists.all else emptyMap()
        return SavedWhere(t, mine, s.collections.mapNotNull { c -> (c.items.firstOrNull { its(it) } ?: c.items.firstOrNull { same(it) })?.let { c to it } },
            lists.entries.sortedBy { it.key.ordinal }.mapNotNull { (tk, l) -> (l.firstOrNull { same(it.title, SavedMarks.kind(it)) }
                // Under another name there, by its number as it was found.
                ?: l.firstOrNull { it.manga == SavedMarks.reads(t) && (tk != Tracker.MangaBaka || it.novel == (t.type == NovelParts.KIND)) && trackers.lists.known(tk, it, t.name) })?.let { tk to it } })
    }
    /** In or out of collection [id]; one taken out of a collection that fills itself isn't put back by it ([OwnList.left]). */
    fun toggleIn(id: String, t: Title) = change { s -> s.copy(collections = s.collections.map { c -> if (c.id != id) c else {
        val out = c.items.any { it.key == t.key }; val k = md5(t.key)
        c.copy(items = if (out) c.items.filter { it.key != t.key } else listOf(t) + c.items, left = if (c.fill == null) c.left else if (out) (c.left + k).distinct() else c.left - k)
    } }) }
    /** Collection [id] fills itself with [code] ([fills]), or (null) no longer: what is saved from there goes in now. */
    /** Collection [id]'s titles kept out of the library's All and its categories, or shown there again. */
    fun setHidden(id: String, on: Boolean) = change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(hidden = on) else it }) }
    /** The Library's shelf [id] shown or not ([LibraryShelvesPanel]): a collection's, a kind's, Completed, a tracker's. */
    fun showShelf(id: String, on: Boolean) {
        if (saved.collections.any { it.id == id }) change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(away = !on) else it }) }
        else setPrefs { p -> p.copy(orders = p.orders.copy(shelvesOff = if (on) p.orders.shelvesOff - id else p.orders.shelvesOff + id)) }
    }
    /** The Library's shelves in the order [ids]. Collections keep their own place: a private space's are never named in the settings. */
    fun arrangeShelves(ids: List<String>) {
        val at = ids.withIndex().associate { (i, id) -> id to i + 1 }; val mine = saved.collections.mapTo(HashSet()) { it.id }
        change { s -> s.copy(collections = s.collections.map { c -> at[c.id]?.let { c.copy(place = it) } ?: c }) }
        setPrefs { p -> p.copy(orders = p.orders.copy(shelfPlaces = p.orders.shelfPlaces + at.filterKeys { it !in mine })) }
    }
    fun setOneLibrary(on: Boolean) = setPrefs { p -> p.copy(orders = p.orders.copy(oneLibrary = on)) }
    fun setFill(id: String, code: String?) { change { s -> s.copy(collections = s.collections.map { if (it.id == id && it.fill != code) it.copy(fill = code, left = emptyList()) else it }) }; fillSoon() }
    /** The ready-made collections ([readyFills]) for [codes], each filling itself; offered once. */
    fun makeFilled(codes: List<String>) {
        val now = platform.now().toString(36)
        change { s -> s.copy(collections = s.collections + codes.mapIndexed { i, code -> OwnList("c$now$i", tr(readyFills.firstOrNull { it.first == code }?.second ?: fillLabel(code)).take(40), fill = code) }) }
        setPrefs { it.copy(fillOffered = true) }; fillSoon()
    }

    /** Where each saved show is from, as TMDB says (FillOf): kept on the device (origins.json), asked once; "" where it couldn't be told, asked again in a week. */
    var origins by mutableStateOf<Map<String, Origin>>(emptyMap()); private set
    private var originsRead = false
    private val originsLock = kotlinx.coroutines.sync.Mutex()
    /** What [t] would fill ([fills]): anime, a film, else its country once known; null for what fills none, or isn't known yet. */
    fun fillOf(t: Title): String? {
        if (t.read || t.type == "Live" || t.type == "Music" || t.type == "Torrent") return null
        if (prefs.mediaOfTitleAlways(t, source(t.source)) == Media.Anime) return FILL_ANIME
        if (t.isFilm) return FILL_FILMS
        return origins[t.key]?.c?.takeIf { it.isNotEmpty() }
    }
    /** Everything saved: My list and every collection, a title once. */
    /** Every title of the person's here, those watched last first: to know a folder of downloads by ([Downloads.find]). */
    fun own(): List<Title> = (saved.history.map { it.title } + allSaved()).distinctBy { it.key }
    private fun allSaved(s: Saved = saved) = (s.library + s.collections.flatMap { it.items }).distinctBy { it.key }
    /** Whether anything wants to know where shows are from: a collection that fills itself with a country's, or the offer not yet made. */
    private fun wantsOrigins() = !prefs.fillOffered || saved.collections.any { it.fill in fills && it.fill != FILL_ANIME && it.fill != FILL_FILMS }
    /** Shows' countries asked (those not known, a few at a time), then each collection that fills itself takes in what is its. */
    fun fillSoon() { scope.launch { try { if (wantsOrigins()) refreshOrigins(allSaved()); fillCollections() } catch (e: CancellationException) { throw e } catch (_: Throwable) {} } }
    suspend fun refreshOrigins(titles: List<Title>) = originsLock.withLock {
        if (!originsRead) {
            originsRead = true
            withContext(Dispatchers.Default) { platform.read("origins.json")?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Map<String, Origin>>(it) }.getOrNull() } }?.let { origins = it + origins }
        }
        if (!explore.hasKey) return@withLock
        val now = platform.now()
        val due = titles.filter { airs(it) && fillOf(it) != FILL_ANIME }.distinctBy { it.key }.filter { origins[it.key].let { o -> o == null || o.c.isEmpty() && now - o.at > 7 * DAY_MS } }
            .take(if (platform.lowMemory) 8 else 24)
        if (due.isEmpty()) return@withLock
        for (t in due) {
            val c = try { countryOf(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: continue
            origins = origins + (t.key to Origin(c, now))
        }
        val text = json.encodeToString(origins)
        withContext(Dispatchers.Default) { platform.write("origins.json", text) }
    }
    /** [t]'s country as TMDB says ("" where it doesn't know the show); null where it couldn't be asked now. */
    private suspend fun countryOf(t: Title): String? {
        val d = try { known(t) ?: shared(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val ids = d?.ids.orEmpty()
        val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") } ?: d?.let { idsOf(t, it, false)["imdb"]?.takeIf { x -> x.startsWith("tt") } }
        val show = ids["tmdb"] ?: imdb?.let { explore.showOfImdb(it) } ?: if (prefs.matchNames) explore.lookUp(lookupName(untagged(t.name)), t.year ?: d?.title?.year, true, d?.tags?.let(explore::countryIn))?.tmdb else null
        return if (show == null) "" else explore.showCountries(show).let { cs -> cs.firstOrNull { it in fills } ?: cs.firstOrNull() ?: "" }
    }
    /** Each collection that fills itself takes in what is saved of its (or what is on its tracker's list), new ones first. */
    fun fillCollections() {
        val all = allSaved(); val lists = trackers.lists.all; val tracked = { t: Tracker -> lists[t] }
        if (saved.collections.none { it.toFill(all, ::fillOf, tracked).isNotEmpty() }) return
        change { s -> val a = allSaved(s); s.copy(collections = s.collections.map { c -> c.toFill(a, ::fillOf, tracked).takeIf { it.isNotEmpty() }?.let { c.copy(items = it + c.items) } ?: c }) }
    }
    /** Collection [id]'s goal: [perWeek] episodes a week, [by] the day to finish by (0 for none of either); none at all where both are 0. What was counted this week stays. */
    fun setGoal(id: String, perWeek: Int, by: Long) = change { s -> s.copy(collections = s.collections.map { c ->
        if (c.id != id) c else { val g = (c.goal ?: Goal()).copy(perWeek = perWeek, by = by); c.copy(goal = g.takeIf { it.on }) }
    }) }
    /** Today, as days since 1970 where the person is. */
    fun thisDay(): Long { val now = platform.now(); return (now + zoneOffsetMs(now)).floorDiv(DAY_MS) }
    /** Its id. */
    /**
     * Keep watching, My list and marks from a CloudStream backup (see CloudStreamImport.kt). Its lists of
     * extensions are added; titles of sources not installed here are named in the answer, to add and import
     * again. What is here already stays where it is newer. Returns what to tell.
     */
    // ---- Checking sources: each one's home page, a title on it, that title's links, and how its video comes ----

    /** [Slow]: working, but its video is waited on ([isSlow]). */
    enum class Health { Unchecked, Working, Slow, Partly, Broken }
    @kotlinx.serialization.Serializable @androidx.compose.runtime.Immutable
    data class SourceCheck(val health: Health, val note: String, val ms: Long = 0, val running: Boolean = false, /** When it was checked. */ val at: Long = 0,
        /** From opening a title to its video's first bytes, in ms; then the bits a second it came at, and those it plays at. 0 where not measured or told. */
        val start: Long = 0, val bits: Long = 0, val needs: Long = 0)
    /** By source id; kept in a file of their own, so they are there after a restart. */
    val checks = androidx.compose.runtime.mutableStateMapOf<String, SourceCheck>()
    private var checksRead = false
    /** How far this device's clock is off, in minutes, as found when sources were last checked. */
    var clockOffMinutes by mutableStateOf(0L)

    suspend fun readChecks() {
        if (checksRead) return
        checksRead = true
        val kept = withContext(Dispatchers.Default) { platform.read("checks.json")?.let { runCatching { json.decodeFromString<Map<String, SourceCheck>>(it) }.getOrNull() } }
        kept?.forEach { (k, v) -> if (k !in checks) checks[k] = v.copy(running = false) }
    }
    private suspend fun keepChecks() {
        val done = checks.filterValues { !it.running }
        withContext(Dispatchers.Default) { platform.write("checks.json", json.encodeToString(done)) }
    }
    /** A clock far off makes many sources answer nothing: told on the page, not taken for broken sources. */
    private suspend fun lookAtClock() {
        val at = saved.repos.firstOrNull()?.url ?: return
        clockOffMinutes = (platform.clockOff(at) ?: return) / 60_000
    }

    /**
     * The sources there are to check: those of CloudStream extensions and Vega's providers. Not one that is the way out of every request (ByeDPI's
     * local proxy): its source is only a page of its own, which found no titles and had it marked not working, to be removed.
     */
    val checkable get() = sources.filter { it.addon == null && it.manga == null && !it.sky && !it.novel && !it.myo && it.server == null && !wayOut(it.id) }
    /** [id] is the source of an extension that is the way out of every request ([Installed.network]): never checked nor marked. */
    fun wayOut(id: String) = saved.installed.any { i -> i.network && i.sources.any { it.id == id } }
    /** Found not working (checked, or as it was used), and not being checked again. */
    fun notWorking(id: String) = checks[id]?.let { it.health == Health.Broken && !it.running } == true && !wayOut(id)

    suspend fun checkSource(s: Source, alone: Boolean = false) {
        if (alone) lookAtClock()
        checks[s.id] = SourceCheck(checks[s.id]?.health ?: Health.Unchecked, tr("Checking…"), running = true)
        val start = platform.now()
        val found = Found()
        val done = try {
            val (health, note) = withTimeoutOrNull(CHECK_MS) { checkOnce(s, found) } ?: (Health.Broken to tr("Took too long"))
            SourceCheck(health, note).let { if (health == Health.Working) paced(it, found) else it }
        } catch (e: CancellationException) { checks.remove(s.id); throw e }
        catch (e: Throwable) { SourceCheck(Health.Broken, tr("It failed: {1}", why(e))) }
        checks[s.id] = done.copy(ms = platform.now() - start, at = platform.now())
        keepChecks()
    }

    /** Every source of [these] (those of one tab: CloudStream's, or Vega's), a few at a time. */
    suspend fun checkAll(these: List<Source> = checkable) = coroutineScope {
        lookAtClock()
        val room = kotlinx.coroutines.sync.Semaphore(3)
        these.map { s -> launch { room.acquire(); try { checkSource(s) } finally { room.release() } } }.joinAll()
    }

    private fun why(e: Throwable) = (e.message ?: e::class.simpleName ?: "").lineSequence().first().take(90)

    /** What a check found to play, and how long opening the title took until the first of it was told. */
    private class Found { var links: List<Stream> = emptyList(); var opened = 0L }
    /** One measured at a time, though sources are checked a few at once: they would share the connection, and all seem slow. */
    private val pacing = Mutex()
    /**
     * [c] with how its video comes: the stream the player would begin with, and where it doesn't come, two of other hosts, as the
     * player goes on to them. Those with nothing to measure (torrents alone) stay as they are.
     */
    private suspend fun paced(c: SourceCheck, found: Found): SourceCheck {
        val most = mostFor(prefs.quality, platform.lowMemory)
        val these = ranked(found.links.filter { it.url.startsWith("http", true) && !it.torrent && it.type != TORRENT }, most, platform.lowMemory, worked::hostRecord).distinctBy { streamHost(it.url) }.take(3)
        for (l in these) {
            val p = pacing.withLock { withTimeoutOrNull(PACE_LIMIT_MS) { try { platform.pace(l, most) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } ?: continue
            // DASH's is its list alone: how soon it answers, not how fast it comes.
            val start = found.opened + p.first; val bits = if (l.type == "DASH") 0 else p.bits
            return c.copy(health = if (isSlow(start, bits, p.needs, l.quality)) Health.Slow else c.health, start = start, bits = bits, needs = p.needs)
        }
        return if (these.isEmpty()) c else SourceCheck(Health.Partly, tr("Links found: {1}, but none of those tried sent a video", found.links.size))
    }

    private suspend fun checkOnce(s: Source, found: Found): Pair<Health, String> {
        val path = ensure(s)
        // A title to try: the first on its home page, else the first a search finds.
        val first: Title = if (s.vega) {
            // A Vega provider's home is its catalog's rows: up to three, so that one empty row doesn't count against it.
            val rows = try { VegaParts.catalog(vegaCatalog(s), "catalog") } catch (e: CancellationException) { throw e } catch (e: Throwable) { return Health.Broken to tr("Home page: {1}", why(e)) }
            var found: Title? = null; var failed: Throwable? = null
            for ((filter, _) in rows.take(3)) {
                found = try { vegaPage(s, filter, 1).items.firstOrNull() } catch (e: CancellationException) { throw e } catch (e: Throwable) { failed = e; null }
                if (found != null) break
            }
            found ?: (try { search(s, "love")?.items?.firstOrNull() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null })
                ?: return Health.Broken to (failed?.let { tr("Home page: {1}", why(it)) } ?: tr("Its home page is empty"))
        } else if (s.hasMainPage) {
            // Up to three of its rows, so that one empty row doesn't count against it.
            var found: Title? = null; var failed: Throwable? = null
            for (section in s.sections.take(3).ifEmpty { listOf(null) }) {
                val home = try {
                    call("mainPage") { put("provider", s.name); put("plugin", path); put("page", 1); section?.let { put("section", it) } }
                } catch (e: CancellationException) { throw e } catch (e: Throwable) { failed = e; continue }
                found = home.arr("sections").asSequence().flatMap { it.jsonObject.arr("items") }.mapNotNull { title(it.jsonObject, s) }.firstOrNull()
                if (found != null) break
            }
            found ?: return Health.Broken to (failed?.let { tr("Home page: {1}", why(it)) } ?: tr("Its home page is empty"))
        } else {
            try { search(s, "love")?.items?.firstOrNull() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                ?: return Health.Partly to tr("It has no home page, and a search found nothing")
        }
        val opening = platform.now(); var heard = 0L
        val d = try { details(first) } catch (e: CancellationException) { throw e } catch (e: Throwable) { return Health.Broken to tr("Opening {1}: {2}", first.name, why(e)) }
        val data = d.episodes.firstOrNull()?.data ?: d.movieData ?: return Health.Partly to tr("{1} has nothing to play", first.name)
        // The first told is what a person waits for: the player begins with it while the rest are still looked for.
        val got = try { find(first, data, own = true, heard = { l, _ -> if (l != null && heard == 0L) heard = platform.now() }) } catch (e: CancellationException) { throw e } catch (e: Throwable) { return Health.Partly to tr("Links for {1}: {2}", first.name, why(e)) }
        found.links = got.links; found.opened = (if (heard > 0) heard else platform.now()) - opening
        return if (got.links.isEmpty()) Health.Partly to tr("No links for {1}", first.name)
            else Health.Working to tr("Links found: {1}", got.links.size)
    }

    /** Whether anything is reached from here, asked at most each minute: a device without a connection doesn't mark its sources. */
    private var reachedAt = 0L to false
    private suspend fun online(): Boolean {
        if (platform.now() - reachedAt.first < 60_000) return reachedAt.second
        val at = saved.repos.firstOrNull()?.url ?: return false
        return (platform.clockOff(at) != null).also { reachedAt = platform.now() to it }
    }
    /**
     * How a source did as it was used (its streams asked for, or looked in for another's title), on the Check page too: one that
     * failed ([failure]: an error, not merely without the title) is marked not working where this device reaches other sites;
     * one marked so that gives links again is marked working. Not one being checked.
     */
    fun used(id: String, failure: Throwable?) {
        if (checkable.none { it.id == id } || checks[id]?.running == true) return
        if (failure == null && checks[id]?.health != Health.Broken && checksRead) return
        scope.launch {
            readChecks()
            if (checks[id]?.running == true) return@launch
            if (failure == null) {
                if (checks[id]?.health != Health.Broken) return@launch
                checks[id] = SourceCheck(Health.Working, tr("It gave links again"), at = platform.now())
            } else {
                if (!online()) return@launch
                checks[id] = SourceCheck(Health.Broken, tr("It failed while in use: {1}", why(failure)), at = platform.now())
            }
            keepChecks()
        }
    }
    /** Marked not working in the last day: left out when other sources are looked in, until it is checked or a day has passed. */
    fun resting(id: String) = checks[id]?.let { it.health == Health.Broken && !it.running && platform.now() - it.at < RESTS } == true && !wayOut(id)

    /** The extension a source comes in: what goes when it is removed, with the other sources in it. */
    fun extensionOf(s: Source) = saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }
    /** Of the sources to check, those of the same site added from more than one extension: by id, the extensions of the others. */
    val twins: Map<String, List<Installed>> get() {
        val of = checkable.mapNotNull { s -> extensionOf(s)?.let { s to it } }
        return twinsOf(of.map { (s, i) -> s.name to i.key }).mapValues { (_, keys) -> keys.mapNotNull { k -> saved.installed.firstOrNull { it.key == k } } }
            .let { by -> of.mapNotNull { (s, i) -> by[s.name]?.filter { it.key != i.key }?.takeIf { it.isNotEmpty() }?.let { s.id to it } }.toMap() }
    }
    /** When extensions were last worked on, for those added twice ([SameSourcesScreen]). */
    val dates = ExtensionDates(this)
    /** Whether anything here comes from [i]: a title any profile watched or saved, or a source Home shows ([readKeptSources] first). */
    fun usedHere(i: Installed): Boolean { val home = onHome(); return i.sources.any { it.id in home || it.id in keptSources.orEmpty() } }
    /** The extensions of [these] sources removed, each once; what is told. */
    fun forgetSources(these: List<Source>) = scope.launch {
        val gone = these.mapNotNull { extensionOf(it) }.distinctBy { it.key }
        for (i in gone) { remove(i); i.sources.forEach { checks.remove(it.id) } }
        keepChecks(); showHome(); notice = tr("{1} removed", counted(gone.size, "extension"))
    }

    /** A backup read, its lists of extensions added, and the extensions that give the sources it uses but are missing here. */
    class CloudStreamPlan(val backup: CloudStreamBackup, val install: List<Pair<Repo, PluginInfo>>, val listsAdded: Int)

    /** [b], of the accounts chosen ([CloudStreamBackup.of]). */
    suspend fun planCloudStream(b: CloudStreamBackup): CloudStreamPlan {
        var lists = 0
        for (r in b.repos) if (saved.repos.none { it.url.trimEnd('/') == r.trimEnd('/') }) {
            if (runCatching { repoAt(r) }.getOrNull() != null) lists++
        }
        val needed = (b.bookmarks.map { it.item.source } + b.resume.map { it.item.source }).distinct()
            .filter { n -> sources.none { it.addon == null && it.name == n } }
        val install = needed.mapNotNull { extensionFor(it) }.filter { (r, p) -> installed(r, p) == null }.distinctBy { it.second.url }
        return CloudStreamPlan(b, install, lists)
    }

    /**
     * The extension, in a list added here, that most likely gives the source called [name]: one whose name is in
     * the source's ("Kisskh" in "Kisskh Asia", "Olevod" in "欧乐影院 Olevod"), else one whose description starts
     * with it ("321Movies (321movies.xyz): …" for "321Movies CS"). The longest match wins.
     */
    private fun extensionFor(name: String, among: (Repo, PluginInfo) -> Boolean = { _, _ -> true }): Pair<Repo, PluginInfo>? {
        fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        val whole = norm(name)
        val core = norm(name.replace(Regex("""\s+(CS|Asia|Asian)$""", RegexOption.IGNORE_CASE), ""))
        var best: Triple<Repo, PluginInfo, Int>? = null
        for (r in saved.repos) for (p in r.plugins) {
            if (!among(r, p)) continue
            val byName = listOf(p.internalName, p.name).map(::norm).filter { it.length >= 3 }
                .maxOfOrNull { c -> if (c == whole) 1000 else if (c in whole) c.length else 0 } ?: 0
            val byAbout = if (core.length >= 4 && p.description?.let { norm(it).startsWith(core) } == true) 500 else 0
            val score = maxOf(byName, byAbout)
            if (score > 0 && (best == null || score > best.third)) best = Triple(r, p, score)
        }
        return best?.let { it.first to it.second }
    }

    /**
     * Installs [what], several downloaded at once, saying how far it is. Those [from] (a backup's extensions) has of the same version
     * are only fetched, their sources as it has them, and load when first used.
     */
    suspend fun installAll(what: List<Pair<Repo, PluginInfo>>, from: Kit? = null, /** Told each one as it is done with, installed or not; how far it is is then said there, not in a notice. */ each: (suspend (Repo, PluginInfo) -> Unit)? = null) {
        if (what.isEmpty()) return
        val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 3 else 6); val tally = Mutex(); val keys = HashSet<String>(); var done = 0
        if (each == null) notice = tr("Installing {1}, {2} of {3}", what[0].second.name, 1, what.size).also { doing = it }
        coroutineScope { for ((repo, info) in what) {
            val id = repo.url + info.internalName
            if (busy[id] == true || installed(repo, info) != null) { tally.withLock { done++ }; each?.invoke(repo, info); continue }
            busy[id] = true
            val key = keyFor(info, repo, keys)
            val was = from?.installed?.firstOrNull { it.info.internalName == info.internalName && from.repoOf(it) == repo.url }
            val known = was?.takeIf { it.info.version == info.version && sourcesSent(it) != null }?.sources?.map { it.copy(plugin = key) }
            launch {
                try { val made = gate.withPermit { fetchPlugin(info, repo, key, known, was?.hasSettings == true) }; tally.withLock { change { s -> s.copy(installed = s.installed + made) } } }
                catch (e: CancellationException) { throw e } catch (_: Throwable) {} finally { busy.remove(id) }
                if (each != null) each(repo, info) else tally.withLock { done++; notice = tr("Installing {1}, {2} of {3}", info.name, done, what.size).also { doing = it } }
            }
        } }
        takeStanding()
        if (rows.isEmpty() || current?.id != saved.currentSource) showHome()
    }

    /**
     * What a CloudStream backup has, put in at once: nothing is asked of a source. Each title's page was opened first, one after another,
     * for what plays the episode it was left at: with hundreds in Continue watching that took minutes, those whose page failed were left out,
     * and all was lost when the app was left meanwhile. An episode's season, number and place are in the backup; what plays it is found
     * afterwards ([placeAll]), or as its title is opened. One whose source isn't here is kept too, as Mihon's are.
     */
    suspend fun importCloudStream(plan: CloudStreamPlan): String {
        val b = plan.backup
        val lists = plan.listsAdded
        val missing = LinkedHashSet<String>(); val forSpace = HashSet<String>()
        // One kept before its source was here (from an import before this) stays that one: not added a second time beside it.
        val keptGone = HashMap<String, Title>()
        for (t in saved.library + saved.collections.flatMap { it.items } + saved.history.map { it.title }) goneMihonId(t.source)?.let { keptGone["$it|${t.url}"] = t }
        // Worked out once a source, not once a title.
        val ofSource = HashMap<String, Source?>()
        fun titleOf(i: CloudStreamBackup.Item): Title? {
            val key = "CLOUDSTREAM__" + i.source.replace('/', '_')
            if (i.source !in ofSource) ofSource[i.source] = importedSource(key, i.source).also { s ->
                // An NSFW one is out of sight outside a private space: its titles aren't put in the open.
                if (s == null) { if (!adult && (hiddenImported(key, i.source) || extensionFor(i.source)?.second?.let { it.forAdults && plainName(it.name) == plainName(i.source) } == true)) forSpace += i.source else missing += i.source }
            }
            if (i.source in forSpace) return null
            val src = ofSource[i.source]
            return keptGone["$key|${i.url}"] ?: Title(i.name, i.url, src?.id ?: goneMihonSource(key, i.source), i.poster, type = i.type)
        }
        val titles = HashMap<Long, Title>()
        for (i in b.resume.map { it.item } + b.bookmarks.map { it.item }) if (i.id !in titles) titleOf(i)?.let { titles[i.id] = it }
        val left = (b.resume.map { it.item } + b.bookmarks.map { it.item }).distinctBy { it.id }.count { it.source in forSpace }
        // My list (Watching, Plan to watch); Completed, On hold and Dropped each in a list of their own.
        val mine = ArrayList<Title>()
        val others = LinkedHashMap<Int, MutableList<Title>>()
        for (bm in b.bookmarks.sortedByDescending { it.at }) {
            val t = titles[bm.item.id] ?: continue
            if (bm.list == CloudStreamBackup.WATCHING || bm.list == CloudStreamBackup.PLAN_TO_WATCH) mine += t else others.getOrPut(bm.list) { mutableListOf() } += t
        }
        val progress = b.resume.sortedByDescending { it.at }.mapNotNull { r -> titles[r.item.id]?.let { Progress(it, "", null, r.positionMs, r.durationMs, r.at, r.season, r.episode) } }.distinctBy { it.title.key }
        // An episode's mark is by its season and number, which the backup has.
        val marked = b.seen.groupBy { it.title }.mapNotNull { (id, seen) -> titles[id]?.let { t -> t to seen.map { s ->
            Episode(null, s.season, s.episode, "", null, null, null) to if (finished(s.positionMs, s.durationMs)) 1f else maxOf(s.positionMs.toFloat() / s.durationMs, .01f) } } }
        val listNames = mapOf(CloudStreamBackup.COMPLETED to tr("Finished watching"), CloudStreamBackup.ON_HOLD to tr("On hold"), CloudStreamBackup.DROPPED to tr("Dropped"))
        var intoLists = 0; var newMine = 0; var newWatching = 0
        change { s ->
            var collections = s.collections
            for ((list, items) in others) {
                val name = listNames[list] ?: continue
                val had = collections.firstOrNull { it.name == name }
                val add = items.filter { t -> had?.items?.none { it.key == t.key } ?: true }
                intoLists += add.size
                collections = if (had != null) collections.map { if (it === had) it.copy(items = add + it.items) else it }
                    else collections + OwnList("c" + platform.now().toString(36) + list, name, add)
            }
            val fresh = progress.filter { p -> s.history.none { it.title.key == p.title.key && it.at >= p.at } }
            newWatching = fresh.size
            val addMine = mine.filter { m -> s.library.none { it.key == m.key } }
            newMine = addMine.size
            val history = kept((fresh +
                s.history.filter { h -> progress.none { it.title.key == h.title.key && it.at > h.at } }).sortedByDescending { it.at })
            var marks = s.marks
            // Never less than here already: the further of the two marks stays.
            for ((t, eps) in marked) for ((e, f) in eps) marks = marks.mark(t, listOf(e), maxOf(f, marks[t.key]?.get(e.id) ?: 0f))
            s.copy(library = addMine + s.library, history = history, collections = collections, marks = marks)
        }
        val said = mutableListOf<String>()
        val matched = progress.isNotEmpty() || mine.isNotEmpty() || others.isNotEmpty()
        when {
            newWatching > 0 || newMine > 0 || intoLists > 0 -> said += tr("Added from CloudStream: {1} to Keep watching, {2} to My list.", newWatching, newMine)
            matched -> said += tr("Everything in that backup is here already.")
            else -> said += tr("Nothing could be added from that backup.")
        }
        if (intoLists > 0) said += tr("{1} to the lists Finished watching, On hold and Dropped.", intoLists)
        if (lists > 0) said += tr("Lists of extensions added: {1}.", lists)
        if (missing.isNotEmpty()) said += tr("Kept, though these sources aren't installed here: {1}. Their titles open once one is.", missing.joinToString(", "))
        if (left > 0) said += tr("{1} NSFW titles weren't added here. Open your private space and import the backup again there.", left)
        scope.launch { placeAll() }
        return said.joinToString("\n\n")
    }
    private val placing = Mutex()
    private val READ_PLACED = 20
    /**
     * What plays each episode brought from another app without it ([unplaced]), from its title's page: a few pages at a time, none waited for
     * longer than half a minute, each part kept as it is done. One that fails is asked again some hours later, and as its title is opened.
     */
    suspend fun placeAll() {
        if (!placing.tryLock()) return
        try {
            val where = space?.file?.id
            // Of what is read (a Mihon history may be a thousand titles) only the newest, a few each time: the sites aren't asked for them all; the others as they are opened.
            var read = 0; val now = platform.now()
            val due = saved.history.filter { it.unplaced && now - it.checkedAt >= CHECK_EVERY_MS && (!it.title.read || read < READ_PLACED) && source(it.title.source) != null && (!it.title.read || read++ < READ_PLACED) }.map { it.title }
            for (some in due.chunked(if (platform.lowMemory) 2 else 4)) {
                untilWatched()
                val pages = coroutineScope { some.map { t -> async {
                    t to try { withTimeoutOrNull(30_000) { shared(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                } }.awaitAll() }
                if (space?.file?.id != where) return
                placeFrom(pages.toMap().mapKeys { it.key.key })
            }
        } finally { placing.unlock() }
    }
    /** Those of Keep watching still [unplaced] whose pages, by their titles' keys, are here now; null for a page that couldn't be had. */
    private fun placeFrom(pages: Map<String, Details?>) {
        fun waits(p: Progress) = p.unplaced && p.title.key in pages
        if (saved.history.none(::waits)) return
        val now = platform.now()
        change { s -> s.copy(history = s.history.mapNotNull { p -> if (!waits(p)) p else pages[p.title.key]?.let { return@mapNotNull placed(p, it, now) } ?: p.copy(checkedAt = now) }) }
    }

    /**
     * A Mihon backup read, its lists of extensions added, and the extensions that give the sources it uses but are missing here.
     * Outside a private space its NSFW titles are apart, in [nsfw] (with the same categories and lists), not in [backup]; [missing]:
     * the sources of the rest that nothing here gives.
     */
    class MihonPlan(val backup: MihonBackup, val install: List<Pair<Repo, PluginInfo>>, val listsAdded: Int, val nsfw: MihonBackup? = null, val missing: List<String> = emptyList(),
        /** Inside a private space: the part of [backup] that isn't NSFW, for the profile's own library. */ val others: MihonBackup? = null,
        /** Those read but not saved come though their source isn't here ([MihonBackup.unsaved]): the person was asked. */ val unsaved: Boolean = false) {
        /** The library's titles of sources that Streamlah can't open: kept, or left out. */
        val closed = backup.library.filter { cameFrom(it.source) == CameFrom.Other }
        fun withoutClosed() = MihonPlan(backup.copy(manga = backup.manga.filter { cameFrom(it.source) != CameFrom.Other }), install, listsAdded, nsfw, missing, others, unsaved)
        /** As the person chose of those only read: all of them, or none. */
        fun withUnsaved(keep: Boolean) = MihonPlan(if (keep) backup else backup.withoutUnsaved(), install, listsAdded, nsfw, missing, others, keep)
    }

    /** Whether [p], found for a backup's [key], has its very name: one merely like it (a name that begins as another does) says nothing of what is in it. */
    private fun isNamed(p: PluginInfo, key: String, name: String?) = cameFrom(key).let { it == CameFrom.CloudStream || it == CameFrom.LNReader || it == CameFrom.QuickNovel } || name != null && plainName(p.name) == plainName(name)
    /** The lists here, and inside a private space the profile's too: a new one has none of its own to say what is NSFW. */
    private fun everyList() = (saved.repos + space?.outsideKit?.repos.orEmpty()).distinctBy { it.url }
    /** Whether a list here says a backup's source, not installed, is NSFW: by its very name, or its site. */
    private fun nsfwByList(key: String, name: String?, site: String?) = importedExtension(key, name, true, site, everyList())?.second?.let { p -> p.forAdults && (isNamed(p, key, name) || site != null && p.sites.any { hostNamed(it) == site }) } == true
    /** Whether [s] is what a backup calls [key] ([cameFrom]), named [name] there. */
    private fun isImported(s: Source, key: String, name: String?): Boolean = when (cameFrom(key)) {
        CameFrom.Mihon, CameFrom.Tsundoku, CameFrom.IReader -> s.manga == importedId(key) && !s.anime
        CameFrom.Aniyomi -> s.manga == importedId(key) && s.anime
        CameFrom.LNReader -> s.novel && saved.installed.any { it.key == s.plugin && lnreaderKey(it.info) == key }
        // "CLOUDSTREAM_<its package>_<its name>": an extension has several, told apart by name.
        CameFrom.CloudStream -> s.addon == null && s.manga == null && s.server == null && !s.novel && !s.sky && !s.myo && !s.vega && (s.name == name || key.endsWith("_" + s.name.replace('/', '_')))
        CameFrom.QuickNovel -> s.novel && (saved.installed + space?.outsideKit?.installed.orEmpty()).any { it.key == s.plugin && importedId(key) in quickSites(it.info) }
        CameFrom.Other -> false
    }
    /** The source here that a backup calls [key]. */
    private fun importedSource(key: String, name: String?) = sources.filter { isImported(it, key, name) }.let { l -> l.firstOrNull { it.name == name } ?: l.maxByOrNull { it.name.length } }
    /** An NSFW extension installed here (out of sight outside a space) has it. */
    private fun hiddenImported(key: String, name: String?) = (saved.installed + space?.outsideKit?.installed.orEmpty()).any { i -> i.info.forAdults && i.sources.any { isImported(it, key, name) } }
    /** The extension, in a list added here, that gives it. */
    private fun importedExtension(key: String, name: String?, adults: Boolean = adult, /** Its site, where the backup says it ([MihonBackup.sites]). */ site: String? = null, repos: List<Repo> = saved.repos): Pair<Repo, PluginInfo>? = when (cameFrom(key)) {
        CameFrom.LNReader -> saved.repos.filter { it.novel }.firstNotNullOfOrNull { r -> r.plugins.firstOrNull { lnreaderKey(it) == key }?.let { r to it } }
        CameFrom.CloudStream -> {
            fun of(r: Repo, p: PluginInfo) = !r.manga && !r.novel && !r.sky && !r.myo && !r.vega && !r.sora && !r.yorin && !r.aidoku && (adults || !p.forAdults)
            // The key says which extension it is ("KisskhProvider"); its name alone ("Kisskh") may not find it.
            saved.repos.firstNotNullOfOrNull { r -> r.plugins.firstOrNull { p -> of(r, p) && ofCloudStream(key, p.internalName) }?.let { r to it } } ?: name?.let { n -> extensionFor(n, ::of) }
        }
        // The plugin of its site; of two, the one named alike.
        CameFrom.QuickNovel -> repos.filter { it.novel }.flatMap { r -> r.plugins.filter { p -> importedId(key) in quickSites(p) }.map { r to it } }.let { l -> l.firstOrNull { it.second.name == name } ?: l.firstOrNull() }
        CameFrom.Other -> null
        else -> name?.let { mangaExtensionFor(it, adults, cameFrom(key), site, repos) }
    }

    /** Null when [bytes] aren't a backup of Mihon's, Aniyomi's, Kototoro's or QuickNovel's; an [EngineError] where one is too large to be read. */
    suspend fun planMihon(bytes: ByteArray): MihonPlan? = withContext(Dispatchers.Default) {
        // Its sums too, before its page draws them.
        if (!isZip(bytes)) return@withContext if (isJson(bytes)) parseQuickNovelBackup(bytes.decodeToString()) else parseMihonBackup(bytes)
        val files = platform.unzip(bytes, KOTOTORO_MOST) { it in KOTOTORO_PARTS }.toMap()
        // Cut short, or (on an iPhone) left out: said, not taken for another kind of file or an empty library.
        if (files.values.any { it.size >= KOTOTORO_MOST } || "index" in files && "categories" in files && "favourites" !in files) throw EngineError(tr("That backup is too large to be read here"))
        parseKototoroBackup(files)
    }?.let { planOf(it) }
    /** A title of [b] whose source is NSFW: installed so (and so out of sight outside a space), or given so by a list here. */
    private fun nsfwManga(b: MihonBackup, m: MihonBackup.Manga): Boolean {
        if (m.nsfw) return true
        val name = b.sources[m.source]?.ifBlank { null } ?: m.source
        val src = importedSource(m.source, name) ?: return hiddenImported(m.source, name) || nsfwByList(m.source, name, b.sites[m.source])
        return saved.installed.firstOrNull { i -> i.sources.any { it.id == src.id } }?.let { listed(it, everyList()) ?: it.info }?.forAdults == true
    }
    private suspend fun planOf(whole: MihonBackup): MihonPlan {
        val b = whole
        var lists = 0
        // Newer backups say the list's own address (…/index.pb), older ones the folder it is in.
        // One here already, at another of its addresses, isn't added again (Discord: Keiyoushi's twice, Komikku's and Discover's):
        // by its address, else, read, by its name and extensions.
        if (platform.reads) for ((r, anime) in b.repos.map { it to false } + b.animeRepos.map { it to true }) {
            // Or, now, its index.json, Mihon's list in JSON.
            val at = if (isMangaList(r) || r.substringBefore('?').endsWith(".json")) r else "$r/index.min.json"
            if (saved.repos.any { it.manga && it.anime == anime && sameMangaList(it.url, at) }) continue
            val read = listAddresses(at).firstNotNullOfOrNull { a -> try { fetchRepo(a) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } ?: continue
            if (saved.repos.any { it.url == read.url || sameList(it, read) }) continue
            change { s -> s.copy(repos = s.repos + read) }
            lists++
        }
        for (r in b.cloudRepos) if (saved.repos.none { it.url.trimEnd('/') == r }) {
            if (try { repoAt(r) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } != null) lists++
        }
        // Off the screen's thread: a hundred sources each looked for among the thousands of extensions of its lists held it for a
        // minute after "One moment", and Android said Streamlah isn't responding (Shadow Monarch).
        return withContext(Dispatchers.Default) { planWith(whole, lists) }
    }
    /** What [whole] comes to, its lists of extensions here by now: which are NSFW is theirs to say, so none was known by them on a new device when it was worked out before. */
    private fun planWith(whole: MihonBackup, lists: Int): MihonPlan {
        // Worked out once a source, not once a title.
        val forAdults = HashMap<String, Boolean>()
        val (marked, plain) = whole.manga.partition { m -> m.nsfw || forAdults.getOrPut(m.source) { nsfwManga(whole, m) } }
        val (nsfw, rest) = if (adult) emptyList<MihonBackup.Manga>() to whole.manga else marked to plain
        val b = if (nsfw.isEmpty()) whole else whole.copy(manga = rest)
        // What can't be given here at all is said apart ([MihonPlan.closed]).
        val needed = b.library.map { it.source }.distinct().filter { cameFrom(it) != CameFrom.Other }.associateWith { b.sources[it]?.ifBlank { null } }.filter { (id, name) -> importedSource(id, name) == null }
        // Where manga can't be read, only what plays without that host, and LNReader's novels.
        fun runs(id: String) = platform.reads || cameFrom(id).let { it == CameFrom.CloudStream || it == CameFrom.LNReader || it == CameFrom.QuickNovel }
        val given = needed.filterKeys(::runs).mapValues { (id, name) -> importedExtension(id, name, site = b.sites[id]) }
        val install = given.values.filterNotNull().filter { (r, p) -> installed(r, p) == null }.distinctBy { (_, p) -> if (p.kotatsu) p.internalName else p.url }
        val missing = given.filterValues { it == null }.keys.map { needed[it] ?: it }
        for (x in listOf(whole, b)) { x.library; x.usedCategories; x.chaptersRead; x.episodesSeen }
        return MihonPlan(b, install, lists, if (nsfw.isEmpty()) null else whole.copy(manga = nsfw), missing, if (adult) whole.copy(manga = plain).takeIf { it.library.isNotEmpty() } else null)
    }

    /** [a] and [b] are one list put up at two addresses: of one kind, named alike, nearly all the same extensions. */
    private fun sameList(a: Repo, b: Repo): Boolean {
        if (a.manga != b.manga || a.anime != b.anime || a.aidoku != b.aidoku || !a.name.trim().equals(b.name.trim(), true)) return false
        val x = a.plugins.mapTo(HashSet()) { it.internalName }; val y = b.plugins.mapTo(HashSet()) { it.internalName }
        return x.isNotEmpty() && (x intersect y).size * 10 >= maxOf(x.size, y.size) * 9
    }

    /** The Mihon import on its page ([MihonImportPage]): what it holds, how far it is, what it did. */
    var mihon by mutableStateOf<MihonImport?>(null)
    /** A backup's NSFW titles to put in the private space being opened for them now ("Put them in now"). */
    private var mihonForSpace: MihonBackup? = null
    /** Whether the profile has a private space that can be left things outside it (one opened since drop boxes came). Not while one is open. */
    suspend fun canDropForSpace() = space == null && spacesOf(saved.profile).any { it.box != null }
    /**
     * [b] kept for the profile's private space, sealed so only it can open it (Space.kt's drop box): the one opened last that has
     * a box. Synced and backed up with it. False where there is none.
     */
    suspend fun dropForSpace(b: MihonBackup): Boolean {
        if (space != null) return false
        val f = spacesOf(saved.profile).filter { it.box != null }.maxByOrNull { it.at } ?: return false
        val sealed = withContext(Dispatchers.Default) { dropFor(f.box!!, SpaceDrop(b.copy(manga = b.manga.map { it.slim() }), platform.now())) } ?: return false
        writeSpace(f.copy(drops = f.drops + sealed))
        return true
    }
    /** [dropForSpace], and those of [b] an import before this had put in the profile's own library go out of it: the space has them. */
    private suspend fun keepForSpace(b: MihonBackup): Boolean {
        if (!dropForSpace(b)) return false
        val these = withContext(Dispatchers.Default) { importedOf(b, allSaved(), saved.installed) }
        if (these.isNotEmpty()) { removeEverywhere(these); leaveWatching(these) }
        return true
    }
    /** Of [titles], those that are [b]'s: of the same source ([installed]'s, or one not here: [goneMihonId]) at the same address. */
    private fun importedOf(b: MihonBackup, titles: List<Title>, installed: List<Installed>, /** Those only read there too, not kept in its library. */ all: Boolean = false): List<Title> {
        fun name(key: String) = key.replace('/', '_')
        val ids = HashMap<String, String?>()
        for (i in installed) for (s in i.sources) (s.manga?.let { (if (s.anime) "ANIYOMI_" else "") + it }
            ?: if (s.novel && b.app == QUICKNOVEL) quickSites(i.info).firstOrNull()?.let { QUICK + it } else null)?.let { ids[s.id] = it }
        val theirs = (if (all) b.manga else b.library).mapTo(HashSet()) { name(it.source) + "|" + it.url }
        return titles.filter { t -> (goneMihonId(t.source) ?: ids[t.source])?.let { name(it) + "|" + t.url in theirs } == true }
    }
    /**
     * The import from its page: the sources it needs where asked, what was kept for the private space dropped there, then the
     * rest. "Put them in now" waits at the end for the space's password ([MihonPhase.Asking]); [forSpaceNow] follows it.
     */
    suspend fun runMihon(m: MihonImport, install: Boolean) {
        m.phase = MihonPhase.Working
        val nsfw = m.nsfw
        if (install && m.plan.install.isNotEmpty()) { m.installing = true; try { installAll(m.plan.install) } finally { m.installing = false }; m.installed = m.plan.install.map { it.second.name.removePrefix("Tachiyomi: ") } }
        if (nsfw != null && m.way == NsfwWay.Keep) m.kept = if (keepForSpace(nsfw)) nsfw.titles else 0
        // Inside a private space, those that aren't NSFW go on to the profile's library: a whole library chosen there was all in the
        // space, tagged or not (a user, with the backup). What the space had before stays, though the backup has it too.
        val others = m.plan.others?.takeIf { m.othersOut }; val where = space?.file?.id
        fun here() = (titlesOf(saved.shelf()) + saved.history.map { it.title } + spaceBooks.values.map { it.title }).distinctBy { it.key }
        val books = saved.bookmarks.size + spaceBooks.size
        val had = if (others == null) emptySet() else here().mapTo(HashSet()) { it.key }
        m.said = importMihon((if (m.keepClosed) m.plan else m.plan.withoutClosed()).withUnsaved(m.keepUnsaved), m.counts, say = false)
        if (others != null && where != null && space?.file?.id == where) {
            val these = withContext(Dispatchers.Default) { importedOf(others, here().filter { it.key !in had }, saved.installed, all = true) }
            // The sources installed for them just now go with them, where nothing left in the space is of theirs.
            bringOut(these, say = false, with = m.plan.install.mapTo(HashSet()) { it.second.internalName }).join()
            // Their bookmarks went with them: those new, here and there, are told of.
            m.counts.bookmarks = (saved.bookmarks.size + spaceBooks.size - books).coerceAtLeast(0)
            m.movedOut = if (m.keepUnsaved) others.titles else others.library.size
        }
        m.phase = if (nsfw != null && m.way == NsfwWay.Now) MihonPhase.Asking else MihonPhase.Done
    }
    /** "Put them in now": the space's box was shown. Opened, they go in as it opens ([takeDrops]); not, they are kept for it, or left out where nothing can keep them. */
    suspend fun forSpaceNow(m: MihonImport, opened: Boolean) {
        val nsfw = m.nsfw ?: run { m.phase = MihonPhase.Done; return }
        if (!opened) { mihonForSpace = null; m.way = NsfwWay.Keep; m.kept = if (keepForSpace(nsfw)) nsfw.titles else 0; m.phase = MihonPhase.Done }
    }
    /** For the box about to be shown: what goes into the space it opens. */
    fun waitForSpace(b: MihonBackup?) { mihonForSpace = b }
    /**
     * What opens [b]'s titles, from the profile into its open space, which may have been made just now with nothing in it: an NSFW
     * extension installed outside moves in; for the rest, the list outside that has theirs is added, and they are installed from it.
     */
    private suspend fun bringSourcesOf(b: MihonBackup) {
        val kit = space?.outsideKit ?: return; val id = space?.file?.id
        val (move, lists) = withContext(Dispatchers.Default) {
            val need = b.library.mapTo(LinkedHashSet()) { it.source }.filter { cameFrom(it) != CameFrom.Other && importedSource(it, b.sources[it]) == null }
            val move = kit.installed.filter { i -> i.info.forAdults && need.any { k -> i.sources.any { isImported(it, k, b.sources[k]) } } }
            move to need.filter { k -> move.none { i -> i.sources.any { isImported(it, k, b.sources[k]) } } }
                .mapNotNull { k -> importedExtension(k, b.sources[k]?.ifBlank { null }, true, b.sites[k], kit.repos)?.first }.distinctBy { it.url }
        }
        if (space?.file?.id != id) return
        moveIn(move)
        if (lists.any { r -> saved.repos.none { it.url == r.url } }) change { s -> s.copy(repos = s.repos + lists.filter { r -> s.repos.none { it.url == r.url } }) }
    }
    /**
     * As a space opens: what was dropped for it outside, and what an import waits to put in it now, imported into it (their NSFW
     * sources installed here), then out of its drop box. Stopped where it is locked meanwhile, and done again the next time.
     */
    private suspend fun takeDrops() {
        val sp = space ?: return
        val seed = sp.boxSeed ?: return
        val waiting = mihonForSpace.also { mihonForSpace = null }
        val drops = sp.file.drops
        if (drops.isEmpty() && waiting == null) return
        var n = 0
        for (b in drops.mapNotNull { openDrop(seed, it)?.mihon } + listOfNotNull(waiting)) {
            bringSourcesOf(b)
            if (space?.file?.id != sp.file.id) return
            val plan = planOf(b)
            if (plan.install.isNotEmpty()) installAll(plan.install)
            if (space?.file?.id != sp.file.id) return
            // Those only read were asked about as it was left here ([MihonImport.nsfw]).
            importMihon(plan.withUnsaved(true), say = false)
            val now = space ?: return
            if (now.file.id != sp.file.id) return
            // Those an import before this had put in the profile's own library: here now, not there too.
            val twice = withContext(Dispatchers.Default) { importedOf(b, titlesOf(now.outside), now.outsideKit.installed) }
            takeOut(twice); bringBooksIn(twice.mapTo(HashSet()) { it.key })
            n += b.titles
        }
        space?.let { now -> if (now.file.id == sp.file.id) { space = now.with(now.file.copy(drops = now.file.drops - drops.toSet())); keepSpace() } }
        val m = mihon
        if (waiting != null && m != null && m.plan.nsfw != null) { m.putIn = waiting.titles; m.phase = MihonPhase.Done }
        if (n > 0) notice = tr("{1} titles from your backup added", n)
    }

    /** A manga source's or extension's name to be told by: "Tachiyomi: Asura Scans (EN)" as "asurascans". */
    private val nameEnd = Regex("""\s*\([A-Za-z-]{2,6}\)$""")
    private fun plainName(x: String) = x.removePrefix("Tachiyomi: ").removePrefix("Aniyomi: ").removePrefix("Tsundoku: ").replace(nameEnd, "").lowercase().filter { it.isLetterOrDigit() }
    /** The names of the extensions of the lists asked last, by the list: worked out once, not for each source looked for. */
    @kotlin.concurrent.Volatile private var namesKept: Map<Repo, List<Pair<PluginInfo, String>>> = emptyMap()
    private fun namesOf(r: Repo): List<Pair<PluginInfo, String>> {
        namesKept.entries.firstOrNull { it.key === r }?.let { return it.value }
        val names = r.plugins.map { it to plainName(it.name) }
        // Those of lists that are here no more (each refresh makes new ones) go.
        namesKept = namesKept.entries.filter { (k, _) -> k.url != r.url }.takeLast(15).associate { it.key to it.value } + (r to names)
        return names
    }
    /** The manga extension, in a list added here, that gives Mihon's source [name] ("MangaDex" in "Tachiyomi: MangaDex"; "Asura Scans" also as "AsuraScans"). */
    private fun mangaExtensionFor(name: String, adults: Boolean = adult, from: CameFrom = CameFrom.Mihon, site: String? = null, repos: List<Repo> = saved.repos): Pair<Repo, PluginInfo>? {
        val want = plainName(name).ifEmpty { return null }
        // NSFW ones only inside a private space, where they are kept apart.
        val all = repos.filter { it.manga && it.anime == (from == CameFrom.Aniyomi) }.flatMap { r -> namesOf(r).filter { (p, _) -> (adults || !p.forAdults) && when (from) {
            CameFrom.Tsundoku -> p.hostNovel && !p.ireader; CameFrom.IReader -> p.ireader; CameFrom.Aniyomi -> true; else -> !p.anime && !p.kotatsu } }.map { (p, n) -> Triple(r, p, n) } }
        return (all.firstOrNull { it.third == want } ?: site?.let { at -> all.firstOrNull { (_, p) -> p.sites.any { hostNamed(it) == at } } } ?: all.firstOrNull { (_, _, n) -> n.length >= 4 && (want.startsWith(n) || n.startsWith(want)) })
            ?.let { (r, p) -> r to p }
    }

    suspend fun importMihon(plan: MihonPlan, counts: MihonCounts = MihonCounts(), /** How far, said in the notice; not where its page says it. */ say: Boolean = true): String {
        val b = plan.backup
        // Where it was begun: a private space opened or locked meanwhile, it stops rather than put its titles in the other.
        val where = space?.file?.id
        fun moved() = space?.file?.id != where
        val missing = LinkedHashSet<String>()
        // Outside a private space, a source's for adults are left out (as its extensions are offered only inside one): they go into a space imported there.
        var kept = 0
        // What each source comes to, worked out once a source, not once a title: a library of 1,600 went through every extension
        // of every list for each title of a source not here, seconds on end before the screen was drawn again, and Android said
        // Streamlah isn't responding (Discord: Du5ht).
        class Of(val src: Source?, val name: String, val forSpace: Boolean)
        fun made(id: String): Of {
            val src = importedSource(id, b.sources[id])
            return if (src != null) Of(src, "", !adult && saved.installed.firstOrNull { i -> i.sources.any { it.id == src.id } }?.info?.forAdults == true)
            else {
                val name = b.sources[id]?.ifBlank { null } ?: id
                // One installed but marked NSFW isn't among the sources outside a space: kept for the space, not missing.
                Of(null, name, !adult && (hiddenImported(id, name) || nsfwByList(id, name, b.sites[id])))
            }
        }
        val ofSource = withContext(Dispatchers.Default) { b.manga.mapTo(LinkedHashSet()) { it.source }.associateWith(::made) }
        if (moved()) return ""
        fun of(id: String) = ofSource.getValue(id)
        // One kept before its source was here (from another backup) stays that one: not added a second time beside it.
        val keptGone = HashMap<String, Title>()
        for (t in saved.library + saved.collections.flatMap { it.items } + saved.history.map { it.title }) goneMihonId(t.source)?.let { keptGone["$it|${t.url}"] = t }
        fun titleOf(m: MihonBackup.Manga): Title? {
            keptGone["${m.source.replace('/', '_')}|${m.url}"]?.let { t -> if (m.favorite && of(m.source).let { it.src == null && !it.forSpace } && cameFrom(m.source) != CameFrom.Other) missing += of(m.source).name; return t }
            val o = of(m.source); val from = cameFrom(m.source)
            if (o.forSpace) { if (m.favorite) kept++; return null }
            val src = o.src ?: run {
                // Kept for its history alone, of a source not here (one migrated from, in Mihon): its source isn't asked for (Discord), and it
                // comes only where the person said so ([MihonPlan.unsaved]).
                if (!m.favorite && (!plan.unsaved || from == CameFrom.Other)) return null
                // One whose source is gone (its extension long ended) is kept all the same, as Mihon keeps it: it opens once one is installed (Discord).
                if (m.favorite && from != CameFrom.Other) missing += o.name
                return Title(m.title, m.url, goneMihonSource(m.source, o.name), m.cover, null, when (from) {
                    CameFrom.Mihon -> MangaParts.KIND; CameFrom.Aniyomi -> MangaParts.ANIME; CameFrom.CloudStream -> null
                    CameFrom.Other -> m.type?.takeIf { it != "Video" }; else -> NovelParts.KIND })
            }
            return Title(m.title, m.url, src.id, m.cover, src.headers, when (from) {
                CameFrom.Aniyomi -> MangaParts.ANIME; CameFrom.CloudStream -> src.types.singleOrNull()
                else -> if (src.novel || src.hostNovel) NovelParts.KIND else MangaParts.KIND })
        }
        val titled = ArrayList<Pair<MihonBackup.Manga, Title>>()
        for ((i, m) in b.manga.withIndex()) { titleOf(m)?.let { titled += m to it }; if (i % 150 == 149) yield() }
        // The library is My list, the newest added first; each of its categories a list of its own too.
        val mine = titled.filter { it.first.favorite }.sortedByDescending { it.first.added }
        // One's mark before its source is asked. One without a whole number (44.5) by its address, which it is known by here as there ([chapterAddress]).
        fun markOf(c: MihonBackup.Chapter) = c.number.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.let { Episode(c.name, null, it.toInt(), "", null, null, null) }
            ?: Episode(c.name, null, null, buildJsonObject { put("url", c.url); put("name", c.name); put("scanlator", JsonNull) }.toString(), null, null, null)
        // Chapters read: by their number or their address, which need nothing from the source; then by the pages opened too.
        fun readMarks(m: MihonBackup.Manga, episodes: List<Episode>?): List<Episode> {
            val read = m.chapters.filter { it.read }
            if (episodes == null) return read.map(::markOf)
            val byUrl = episodes.associateBy { chapterUrl(it) }
            return read.mapNotNull { byUrl[it.url] }
        }
        fun Saved.markRead(of: List<Pair<MihonBackup.Manga, Title>> = titled, /** Where each was left too: at first, not again once its page settled it. */ places: Boolean = false, read: (MihonBackup.Manga, Title) -> List<Episode>): Pair<Map<String, Map<String, Float>>, Int> {
            // Into one map, not a new copy of every title's marks for each title (a library of 1,600 copied them all 1,600 times).
            val marks = LinkedHashMap(this.marks); var n = 0; var n0 = 0
            for ((m, t) in of) {
                // An import before this took every chapter without a number for chapter 0 (Kototoro's export): that mark goes, and chapter 0
                // is marked again by its address where it was read.
                if (m.chapters.count { it.number < 0 } > 1 && m.chapters.none { it.number == 0f } && marks[t.key]?.get("1:0") == 1f) (marks[t.key]!! - "1:0").let { if (it.isEmpty()) marks.remove(t.key) else marks[t.key] = it; n0++ }
                val own = marks[t.key].orEmpty()
                val add = read(m, t).distinctBy { it.id }.filter { own[it.id] != 1f }
                n += add.size
                // How far into an episode not seen to its end, and Kototoro's place, worked out once its chapters are known ([settleImported]).
                val part = m.chapters.filter { !it.read && it.at > 0 && it.of > 0 }.associate { markOf(it).id to (it.at.toFloat() / it.of).coerceIn(.01f, .99f) }.filterKeys { it !in own }
                val place = m.place?.takeIf { places && (it.percent > 0 || it.chapter != 0L) }?.asMark(m.source)?.takeIf { own[it.first] == null }
                if (add.isNotEmpty() || part.isNotEmpty() || place != null) { n0++; marks[t.key] = own + part + add.associate { it.id to 1f } + listOfNotNull(place) }
            }
            return (if (n0 == 0) this.marks else marks) to n
        }
        // First what needs nothing from the sources, kept at once: My list, its categories, chapters read by their number.
        // It waited for the pages below, which took minutes where sources were slow, and was lost when the app was left or ended meanwhile.
        val categories = LinkedHashMap<String, MutableList<Title>>()
        for ((m, t) in mine) for (c in m.categories) categories.getOrPut(c) { mutableListOf() } += t
        var newMine = 0; var newReading = 0; var intoLists = 0; var chapters = 0
        val keys = titled.mapTo(HashSet()) { it.second.key }
        fun marked() = keys.sumOf { k -> saved.marks[k].orEmpty().values.count { it == 1f } }
        val before = marked()
        if (moved()) return ""
        // A part at a time, the screen drawn between: a library of 1,600 in one go (each title and its chapters read sealed for
        // sync) held the screen past what Android waits, and it said StreamLah isn't responding (Discord: Dusht).
        val part = 150
        // The newest added first: the oldest part goes in first, each after it before it.
        for (some in mine.chunked(part).asReversed()) {
            if (moved()) return ""
            change { s ->
                val here = s.library.mapTo(HashSet()) { it.key }
                val addMine = some.map { it.second }.filter { it.key !in here }
                newMine += addMine.size
                s.copy(library = addMine + s.library)
            }
            yield()
        }
        for (name in b.categories) {
            for (some in categories[name].orEmpty().chunked(part)) {
                if (moved()) return ""
                change { s ->
                    val had = s.collections.firstOrNull { it.name == name.take(40) }
                    val there = had?.items.orEmpty().mapTo(HashSet()) { it.key }
                    val add = some.filter { it.key !in there }
                    intoLists += add.size
                    s.copy(collections = if (had != null) s.collections.map { if (it === had) it.copy(items = it.items + add) else it }
                        // Opened as its covers, as Mihon shows a category (Planner is one choice away).
                        else s.collections + OwnList("c" + platform.now().toString(36) + s.collections.size, name.take(40), add, grid = true))
                }
                yield()
            }
        }
        for (some in titled.chunked(part)) {
            if (moved()) return ""
            change { s -> val (marks, n) = s.markRead(some, places = true) { m, _ -> readMarks(m, null) }; chapters += n; s.copy(marks = marks) }
            yield()
        }
        // What Mihon already had of each: its next update finds only what came after (Discord: none shown, where Mihon found some).
        shelveFromMihon(mine)
        // Keep reading: all of its history, at once, by what the backup says (the chapter last read and its page). What opens each is found
        // on its title's page: the most recent's below, the others' as they are opened ([placeFrom]). It was the 20 most recent alone, and of
        // those only the ones whose page came and still had the chapter at the same address (Discord: 17 of a history of 1,300).
        val history = titled.mapNotNull { (m, t) -> m.history.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let { (url, at) ->
            val c = m.chapters.firstOrNull { it.url == url } ?: return@let null
            val number = c.number.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.toInt()
            val plays = !t.read
            Progress(t, "", c.name.ifBlank { null }, if (c.read) 1 else if (plays) c.at.coerceAtLeast(1) else c.lastPage + 1L, if (c.read) 1 else if (plays) c.of else 0, at, null, number, t.poster, address = url)
        } ?: m.place?.takeIf { it.at > 0 && cameFrom(m.source) != CameFrom.Other }?.let { unplacedKoto(t, m.source, it) } }.sortedByDescending { it.at }.distinctBy { it.title.key }
        for (some in history.chunked(part)) {
            if (moved()) return ""
            change { s ->
                val here = s.history.associateBy { it.title.key }
                // Not one gone on with here since, nor one read to its end here since.
                val fresh = some.filter { p -> (here[p.title.key]?.at ?: 0) < p.at && (s.done[s.profile + "|" + p.title.key]?.at ?: 0) < p.at }
                if (fresh.isEmpty()) return@change s
                newReading += fresh.size
                val keys = fresh.mapTo(HashSet()) { it.title.key }
                s.copy(history = kept((fresh + s.history.filter { it.title.key !in keys }).sortedByDescending { it.at }))
            }
            yield()
        }
        // Its bookmarks: they were left behind (Discord). Into a private space, sealed with it.
        counts.bookmarks = bringBookmarks(titled)
        counts.mine = newMine; counts.lists = intoLists; counts.chapters = chapters; counts.reading = newReading; counts.library = true
        // Then the pages of the most recent, which give what opens each;
        // a few pages at a time, none waited for longer than half a minute, how far it is said meanwhile.
        val recent = history.asSequence().filter { source(it.title.source) != null }.take(20).map { it.title }.toList()
        counts.opening = 0 to recent.size
        var done = 0
        val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
        val pages = coroutineScope {
            recent.map { t -> async {
                gate.withPermit {
                    val d = try { withTimeoutOrNull(30_000) { details(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                    done++; counts.opening = done to recent.size; if (say) notice = tr("Opening your titles at their sources, {1} of {2}", done, recent.size)
                    d
                }
            } }.awaitAll()
        }
        val opened = HashMap<String, List<Episode>>()
        // One whose page didn't come is in Keep reading all the same, and placed as it is opened.
        for ((i, t) in recent.withIndex()) { val d = pages[i] ?: continue; opened[t.key] = d.episodes; settleImported(t, d) }
        if (moved()) return ""
        change { s ->
            // Chapters whose number didn't say which they are, by their address on the pages opened.
            val (marks, _) = s.markRead { m, t -> opened[t.key]?.let { readMarks(m, it) }.orEmpty() }
            s.copy(marks = marks)
        }
        // What is marked now and wasn't: those a place stood for too (Kototoro's), and none twice that were known by their address only.
        chapters = (marked() - before).coerceAtLeast(0)
        counts.reading = newReading; counts.chapters = chapters; counts.missing = missing.toList(); counts.done = true
        val said = mutableListOf<String>()
        when {
            newMine > 0 || newReading > 0 || intoLists > 0 || chapters > 0 || counts.bookmarks > 0 -> said += tr("Added from your backup: {1} to My list, {2} to Keep reading or Keep watching.", newMine, newReading)
            titled.isNotEmpty() -> said += tr("Everything in that backup is here already.")
            else -> said += tr("Nothing could be added from that backup.")
        }
        if (intoLists > 0) said += tr("{1} to lists named as its categories.", intoLists)
        if (chapters > 0) said += tr("Chapters marked read: {1}.", chapters)
        if (plan.listsAdded > 0) said += tr("Lists of extensions added: {1}.", plan.listsAdded)
        if (!platform.reads) said += tr("Manga can't be read on this device. Import it on another, and sync brings it here.")
        else if (missing.isNotEmpty()) said += tr("Kept, though these sources aren't installed here: {1}. Their titles open once one is.", missing.joinToString(", "))
        if (kept > 0) said += tr("{1} NSFW titles weren't added here. Open your private space and import the backup again there.", kept)
        return said.joinToString("\n\n")
    }
    /** The chapters bookmarked in a backup, in the bookmarks in use (the profile's, or its open space's), each at its chapter's start; how many are new. One here already isn't put in twice. */
    private suspend fun bringBookmarks(titled: List<Pair<MihonBackup.Manga, Title>>): Int {
        val these = titled.filter { (m, _) -> m.chapters.any { it.bookmarked } }
        if (these.isEmpty()) return 0
        val now = platform.now(); val who = saved.profile; val at = space?.file?.id; val here = bookmarked
        val add = withContext(Dispatchers.Default) {
            these.flatMap { (m, t) ->
                val pre = "$who|${t.key}|"
                val had = here.entries.filter { (k, b) -> k.startsWith(pre) && b.page == 0 && b.ms < 1000 && b.mark == null }.mapNotNullTo(HashSet()) { chapterAddress(it.value.data) }
                // Mihon doesn't say when: when it was read, else when its title was saved.
                m.chapters.filter { it.bookmarked }.map { c -> broughtBookmark(t, c, m.history[c.url]?.takeIf { it > 0 } ?: m.added.takeIf { it > 0 } ?: now, now) }
                    .filter { had.add(chapterAddress(it.data) ?: it.data) }.map { pre + bookmarkPlace(it) to it }
            }.sortedByDescending { it.second.at }.take(((if (at != null) SPACE_BOOKS_MOST else BOOKMARKS_MOST) - here.size).coerceAtLeast(0))
        }
        if (add.isEmpty() || saved.profile != who || space?.file?.id != at) return 0
        putBookmarks { add.toMap() + it }
        // One whose page was open before is asked for no more: settled by that.
        for ((_, t) in these) known(t)?.let { settleImported(t, it) }
        return add.size
    }
    /** A manga chapter's address at its source, as the manga host gave it. */
    private fun chapterUrl(e: Episode) = addressIn(e.data)

    // Backup and restore
    /** Back up and Restore open in the same folder, the last one either used (Du5ht: it was Downloads every time); the first time, where downloads are kept, if other apps see that folder.
     *  The device's own: not synced, as folders differ. */
    fun backupPlace() = FilePlace("backup", prefs.downloadPlace?.let { d -> platform.places().firstOrNull { it.path == d && it.shared } }?.path)
    /** Asks for a text file, a backup or a list, and says so where none can be chosen or the one chosen can't be read: never nothing. */
    fun pickText(place: FilePlace? = null, onPicked: (String) -> Unit) {
        if (!platform.pickText({ notice = tr("That file couldn't be read, or it is too large") }, place, onPicked)) notice = tr("This device has nothing to choose a file with")
    }
    /** Signed in to a tracker or a media server in any profile, or a subtitle site's or debrid service's key set: what only a backup with a password keeps. */
    suspend fun signedIn() = saved.keys != saved.keys.unlocked() ||
        withContext(Dispatchers.Default) { secretNames(profiles, saved.servers).any { platform.secret(it) != null } }
    /** Everything kept here, every profile's, as a backup's text (see Backup.kt): private spaces too, sealed with their own passwords as they are kept. With a [password] it is locked, and holds the sign-ins and the subtitle sites' and debrid services' keys too. */
    /** Whether a backup carries the files of the person's own books, as chosen beside its button. */
    var booksInBackup by mutableStateOf(true)
    suspend fun backup(password: String? = null): String {
        lockSpace()
        val locked = !password.isNullOrEmpty()
        val s = saved.let { if (locked) it else it.copy(keys = it.keys.unlocked(), /* Their keys let anyone in who has them. */ remotes = emptyMap()) }
        val shelves = profiles.filter { it.id != s.profile }.associate { it.id to shelfOf(it.id) }
        val kits = withContext(Dispatchers.Default) { (profiles.map { kitFile(it) }.toSet() - kitFile(profile)).associateWith { readKit(it) }.filterValues { it != Kit() } }
        val files = withContext(Dispatchers.Default) { (s.playlists.filter { it.kept }.map { it.url.removePrefix(KEPT) } + profiles.mapNotNull { it.photo?.let(::photoFile) }).mapNotNull { f -> platform.read(f)?.takeIf { it.isNotEmpty() }?.let { f to it } }.toMap() } +
            BookmarkPictures.forBackup(platform, s.bookmarks.keys) +
            spaceBackup() + nuvioTexts().mapKeys { nuvioFile(it.key) } +
            ownBooks.backup(booksInBackup) +
            subtitleFont.backup() + bookFont.backup() + ownMpv.backup() + plays.backup()
        val secrets = if (!locked) emptyMap() else withContext(Dispatchers.Default) {
            secretNames(profiles, s.servers).mapNotNull { n -> platform.secret(n)?.let { n to it } }.toMap() }
        val friendBooks = profiles.associate { it.id to friends.book(it.id) }.filterValues { it != FriendBook() }
        return withContext(Dispatchers.Default) { writeBackup(Backup(version = platform.version, made = platform.now(), saved = s, shelves = shelves, kits = kits, files = files, secrets = secrets, friends = friendBooks, tv = platform.isTv), password) }
    }

    /** A backup read; the extensions of the profile in use there (by the same profile, else the one in use then), and those of them not installed here. */
    class RestorePlan(val backup: Backup, val kit: Kit, val install: List<Pair<Repo, PluginInfo>>, /** Other profiles' own extensions the backup has, not here. */ val elsewhere: List<String> = emptyList())

    /** Null when [text] isn't a backup of this app's. */
    fun planRestore(text: String): RestorePlan? = parseBackup(text)?.let { planRestore(it) }
    fun planRestore(b: Backup): RestorePlan {
        val same = ordered(b.saved.profiles).firstOrNull { it.id == profile.id }
        val kit = same?.let { b.kitOf(it) } ?: b.saved.kit()
        val repos = kit.repos + saved.repos
        val install = kit.installed.filter { i -> saved.installed.none { it.info.internalName == i.info.internalName } }.mapNotNull { i ->
            val r = repos.firstOrNull { it.url == i.repo } ?: repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } } ?: return@mapNotNull null
            if (r.manga && !platform.reads || r.aidoku && !platform.runsAidoku) return@mapNotNull null
            r to (r.plugins.firstOrNull { it.internalName == i.info.internalName } ?: i.info)
        }.distinctBy { (_, p) -> if (p.kotatsu) p.internalName else p.url }  // A Kotatsu plugin's sources share its address.
        return RestorePlan(b, kit, install, otherKits(b).flatMap { (_, theirs) -> installable(theirs).filter { i -> saved.installed.none { it.info.internalName == i.info.internalName } }.map { it.info.name } }.distinct())
    }
    /** Other profiles with extensions of their own, here or coming from the backup: their file here, and their extensions in the backup. */
    private fun otherKits(b: Backup) = (profiles + b.saved.profiles.filter { p -> profiles.none { it.id == p.id } }).filter { it.ownExtensions && kitFile(it) != kitFile(profile) }.distinctBy { kitFile(it) }
        .mapNotNull { p -> val there = ordered(b.saved.profiles).firstOrNull { it.id == p.id } ?: return@mapNotNull null; b.kitOf(there)?.let { kitFile(p) to it } }
    /** What of [k] this device can install. */
    private fun installable(k: Kit) = k.installed.filter { i -> val r = k.repos.firstOrNull { it.url == k.repoOf(i) }; !(r?.manga == true && !platform.reads) && !(r?.aidoku == true && !platform.runsAidoku) }
    /** Another profile's own extensions, installed into its file: each from its list as the backup has it, with what it kept of its own. */
    private suspend fun installInto(file: String, theirs: Kit): Int {
        val here = withContext(Dispatchers.Default) { readKit(file) }
        val todo = installable(theirs).filter { i -> here.installed.none { it.info.internalName == i.info.internalName } }
        val made = ArrayList<Installed>()
        for ((n, i) in todo.withIndex()) {
            val r = (here.repos + theirs.repos).firstOrNull { it.url == theirs.repoOf(i) } ?: continue
            val info = r.plugins.firstOrNull { it.internalName == i.info.internalName } ?: i.info
            notice = tr("Installing {1}, {2} of {3}", info.name, n + 1, todo.size).also { doing = it }
            // Its sources as the backup has them, where it is the same version: only fetched, loaded when first used.
            val known = i.sources.takeIf { info.version == i.info.version && sourcesSent(i) != null }
            try { made += fetchPlugin(info, r, i.key, known, i.hasSettings).copy(prefs = i.prefs) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        }
        if (made.isNotEmpty()) withContext(Dispatchers.Default) { platform.write(file, json.encodeToString(readKit(file).let { k -> k.copy(installed = k.installed + made) })) }
        notice = null
        return made.size
    }

    /** What the backup has that isn't here is added: profiles, their lists and history, extensions' lists, media servers and keys. Its settings are taken. */
    suspend fun restore(plan: RestorePlan, install: Boolean): String {
        lockSpace()
        val b = plan.backup
        val before = saved.shelf(); val repos = saved.repos.size; val servers = saved.servers.size
        // The first one is always here: the backup's name and picture for it, where none was given here. Others as there is room.
        val missing = b.saved.profiles.filter { p -> saved.profiles.none { it.id == p.id } }
        val newProfiles = missing.filter { it.id == MAIN } + missing.filter { it.id != MAIN }.take(maxOf(0, MOST_PROFILES - profiles.size))
        val added = newProfiles.count { it.id != MAIN }
        // Playlists kept from a file come with their text; one the backup lacks the text of stays out. So do profiles' own pictures.
        withContext(Dispatchers.Default) { for ((f, text) in b.files) if ((f.startsWith("playlist-") || f.startsWith("photo-")) && '/' !in f && platform.read(f).isNullOrEmpty()) platform.write(f, text) }
        // Bookmarks' pictures, those not here.
        runCatching { BookmarkPictures.restore(platform, b.files) }
        // Private spaces: sealed as they were, each where it isn't here; their extensions are fetched again as each opens.
        for ((f, text) in b.files) { val sp = spaceOf(text) ?: continue; if (f != spaceFileName(sp.id) || readSpace(sp.id) != null) continue; writeSpace(sp) }
        knowSpaceWay()
        // Nuvio collections, for profiles that have none here.
        for ((f, text) in b.files) { if (!f.startsWith("nuvio-")) continue
            val id = (ordered(b.saved.profiles) + profiles).firstOrNull { nuvioFile(it.id) == f }?.id ?: continue
            if (!withContext(Dispatchers.Default) { platform.read(f) }.isNullOrBlank()) continue
            unpackNuvio(text)?.let { keepNuvio(id, it) } }
        // The own fonts of subtitles and novels: the backup's, as its settings are taken.
        ownBooks.restore(b.files, (ordered(b.saved.profiles) + profiles).mapTo(HashSet()) { it.id })
        subtitleFont.restore(b.files); bookFont.restore(b.files); ownMpv.restore(b.files)
        plays.restore(b.files, (ordered(b.saved.profiles) + profiles).mapTo(HashSet()) { it.id })
        // Each profile's own part of Live TV; in a backup from before that, what all of them had.
        val theirLive = liveApart(b.saved).let { x -> liveOwnEntries(x).mapKeys { it.key.removePrefix(liveKey("")) } }
        val whole = b.saved.playlists.filter { !it.kept || it.url.removePrefix(KEPT) in b.files || saved.playlists.any { h -> h.url == it.url } }
        change { s ->
            s.with(s.kit().merged(plan.kit)).with(s.shelf().merged(b.shelfOf(s.profile) ?: Shelf(), ::kept)).copy(
                profiles = s.profiles + newProfiles,
                // Each profile's own settings as the backup has them: the one in use here takes its own, where the backup has them.
                // In a backup from before it said what made it, only a TV's has had its look asked.
                prefs = b.saved.prefs.takenOn(s.prefs, same = (b.tv ?: b.saved.prefs.lookAsked) == platform.isTv).let { q -> b.saved.ownAll()[s.profile]?.let { withOwn(q, it) } ?: withOwn(q, own(s.prefs)) }
                    .let { q -> theirLive[s.profile]?.let { withLive(q, it) } ?: withLive(q, liveOwn(s.prefs)) },
                ownLive = s.ownLive + theirLive.filterKeys { k -> k != s.profile && ordered(s.profiles + newProfiles).any { it.id == k } },
                ownPrefs = s.ownPrefs + barsApart(b.saved).ownAll().filterKeys { k -> k != s.profile && ordered(s.profiles + newProfiles).any { it.id == k } },
                keys = s.keys.filled(b.saved.keys),
                // What went with the extensions of the backup's profile in use goes with those of the one in use here, as those do.
                servers = b.saved.kitId().let { theirs -> val mine = s.kitId(); val came = b.saved.servers.associateBy { it.id }
                    s.servers.map { x -> if (came[x.id]?.goesWith(theirs) == true) x.alsoFor(mine) else x } + b.saved.servers.filter { x -> s.servers.none { it.id == x.id } }.map { if (it.goesWith(theirs)) it.alsoFor(mine) else it } },
                playlists = s.playlists + whole.filter { x -> s.playlists.none { it.url == x.url } },
                liveKept = s.liveKept + b.saved.liveKept,
                remotes = b.saved.remotes + s.remotes,
                // The parts of the app that are off: a TV's backup's on a TV, another's on another.
                featuresOff = if ((b.tv ?: platform.isTv) == platform.isTv) b.saved.featuresOff else s.featuresOff,
                matches = b.saved.matches + s.matches,
                ownCovers = s.ownCovers + b.saved.ownCovers,
                // The Browser's tabs, where a profile has none open here.
                tabs = b.saved.tabs.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k } } + s.tabs.filterValues { it.tabs.isNotEmpty() },
                // The counts of time watched: the larger of each. The backup's device name isn't this one's.
                watched = watchedWith(s.watched, watchEntries(b.saved.watched.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                listened = listenedWith(s.listened, listenEntries(b.saved.listened.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                picks = picksWith(s.picks, pickEntries(b.saved.picks.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                done = doneWith(s.done, doneEntries(b.saved.done.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                glossary = termsWith(s.glossary, termEntries(b.saved.glossary.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                bookmarks = bookmarksWith(s.bookmarks, bookmarkEntries(b.saved.bookmarks.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                taste = tasteWith(s.taste, tasteEntries(b.saved.taste.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                placeMarks = placeMarksWith(s.placeMarks, placeMarkEntries(b.saved.placeMarks.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                forYouOff = forYouWith(s.forYouOff, ordered(s.profiles + newProfiles), forYouEntries(b.saved.profiles, b.saved.forYouOff)),
                rateAway = rateWith(s.rateAway, ordered(s.profiles + newProfiles), rateEntries(b.saved.rateAway)),
                // What frames count, and what each profile wears and has got: put together with what is here.
                tallies = talliesWith(s.tallies, tallyEntries(b.saved.tallies.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
                looks = looksWith(s.looks, lookEntries(b.saved.looks.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k } })),
            )
        }
        // The channels of the groups there are now, any profile's.
        change { s -> val keys = (s.prefs.livePinned + s.prefs.liveGroups.flatMap { it.keys }).toHashSet() + liveKeysElsewhere(s); s.copy(liveKept = s.liveKept.filterKeys { it in keys }) }
        platform.network(netPrefs); platform.letInspect(prefs.browser.inspect); limitVideo()
        // The other profiles: into their own files, beside what they have here.
        for (p in profiles) if (p.id != saved.profile) {
            val theirs = b.shelfOf(p.id) ?: continue
            val merged = shelfOf(p.id).merged(theirs, ::kept)
            withContext(Dispatchers.Default) { platform.write(shelfFile(p.id), json.encodeToString(merged)) }
        }
        for (f in profiles.filter { kitFile(it) != kitFile(profile) }.groupBy { kitFile(it) }) {
            val theirs = b.kitOf(ordered(b.saved.profiles).firstOrNull { it.id == f.value[0].id } ?: f.value[0]) ?: continue
            withContext(Dispatchers.Default) { platform.write(f.key, json.encodeToString(readKit(f.key).merged(theirs))) }
        }
        // Those that couldn't be installed, by name: said at the end, never left out in silence.
        val failed = LinkedHashSet<String>()
        if (install) for ((file, theirs) in otherKits(b)) { installInto(file, theirs); val got = withContext(Dispatchers.Default) { readKit(file) }.installed.mapTo(HashSet()) { it.info.internalName }; installable(theirs).filter { it.info.internalName !in got }.mapTo(failed) { it.info.name } }
        // Sign-ins, from a locked backup: where there is none here, for profiles and servers that are here.
        var signedIn = 0
        for ((name, v) in b.secrets) {
            val ok = (name.startsWith("trackers-") && profiles.any { name in trackerSecrets(it.id) }) || (name.startsWith("server-") && saved.servers.any { "server-${it.id}" == name })
            if (ok && platform.secret(name) == null) { platform.keepSecret(name, v); sync.secretChanged(name); signedIn++ }
            // A profile's key for friends: where it has none here yet (one made here since stays: friends have that one now).
            if (profiles.any { friendSecret(it.id) == name } && Identity.of(v) != null && platform.secret(name) == null) { platform.keepSecret(name, v); sync.secretChanged(name) }
        }
        // Websites' sign-ins among them: taken up.
        if (signedIn > 0) websites.loadSignIns()
        // Friends, requests and blocks the backup has that aren't here.
        friends.restoring(b.friends)
        if (install && plan.install.isNotEmpty()) {
            installAll(plan.install, plan.kit)
            plan.install.filter { (r, i) -> installed(r, i) == null }.mapTo(failed) { it.second.name }
            // What SkyStream's plugins kept of their own.
            val kept = plan.kit.installed.filter { it.prefs.isNotEmpty() }.associate { it.info.internalName to it.prefs }
            if (kept.isNotEmpty()) change { s -> s.copy(installed = s.installed.map { i -> kept[i.info.internalName]?.takeIf { i.prefs.isEmpty() }?.let { i.copy(prefs = it) } ?: i }) }
            // Those turned off in the backup, off again ([Installed.off]).
            val off = plan.kit.installed.filter { it.off }.mapTo(HashSet()) { it.info.internalName }
            if (off.isNotEmpty()) change { s -> s.copy(installed = s.installed.map { i -> if (i.info.internalName in off && plan.install.any { it.second.internalName == i.info.internalName }) i.copy(off = true) else i }) }
            notice = null
        }
        trackers.load(); showHome(); if (saved.playlists.isNotEmpty() && Feature.Live.on) live.reload()
        val (mine, watching, lists) = gained(before, saved.shelf())
        val said = mutableListOf<String>()
        said += if (mine > 0 || watching > 0 || lists > 0) tr("Restored: {1} to My list, {2} to Keep watching, {3} to your other lists.", mine, watching, lists) else tr("Your lists here already had everything in the backup.")
        if (added > 0) said += tr("Profiles added: {1}.", added)
        if (saved.repos.size > repos) said += tr("Lists of extensions added: {1}.", saved.repos.size - repos)
        if (!install && (plan.install.isNotEmpty() || plan.elsewhere.isNotEmpty())) said += tr("Its extensions aren't installed: add them in Extensions.")
        if (failed.isNotEmpty()) said += tr("These couldn't be installed: {1}. Restore the backup again to try them once more.", failed.joinToString(", "))
        val came = saved.servers.drop(servers)
        val unsigned = came.count { !it.kind.web && b.secrets["server-${it.id}"] == null }
        if (unsigned > 0) said += tr("Media servers added: {1}. Sign in to them again in Media servers.", unsigned)
        else if (came.any { !it.kind.web }) said += tr("Media servers added: {1}.", came.count { !it.kind.web })
        if (came.any { it.kind.web }) said += tr("Websites added: {1}.", came.count { it.kind.web })
        if (signedIn > 0) said += tr("Sign-ins restored: {1}.", signedIn)
        said += tr("Settings are as they were in the backup.")
        return said.joinToString("\n\n")
    }

    /**
     * Collections of manga and novels alone, made before a reader's planner (b945df68) and never planned (no order, sort, goal or fill),
     * open as their covers: Mihon's categories had come in as planners (Discord #general). Once for each profile on a device ([COVERS_ONCE]).
     */
    private suspend fun coversOnce() {
        val done = runCatching { platform.read(COVERS_ONCE) }.getOrNull().orEmpty().lines().toSet()
        val who = saved.profile; if (who in done) return
        fun made(c: OwnList) = c.id.drop(1).take(8).toLongOrNull(36) ?: Long.MAX_VALUE
        fun planned(c: OwnList) = c.order.isNotEmpty() || c.sort != null || c.goal != null || c.fill != null
        if (saved.collections.any { !it.grid && it.items.isNotEmpty() && it.items.all { t -> t.read } && !planned(it) && made(it) < READER_PLANNER })
            change { s -> s.copy(collections = s.collections.map { if (!it.grid && it.items.isNotEmpty() && it.items.all { t -> t.read } && !planned(it) && made(it) < READER_PLANNER) it.copy(grid = true) else it }) }
        runCatching { platform.write(COVERS_ONCE, (done + who).filter { it.isNotEmpty() }.joinToString("\n")) }
    }

    fun newCollection(name: String, t: Title? = null, more: List<Title> = emptyList()): String {
        // Never one that is there already: two made in the same millisecond could be given the same.
        val id = generateSequence { "c" + platform.now().toString(36) + (0..999).random() }.first { x -> saved.collections.none { it.id == x } }
        // The kind it belongs to: the first title's, else the Home's it was made in (GitHub issue 43: a new one showed in every kind's Library).
        val kind = if (!prefs.categories) null else (t ?: more.firstOrNull())?.let { prefs.mediaOfTitleAlways(it, source(it.source)) } ?: prefs.mediaNow
        change { s -> s.copy(collections = s.collections + OwnList(id, name.take(40), (listOfNotNull(t) + more).distinctBy { it.key }, media = kind?.name)) }
        return id
    }
    /** [t] a place earlier (-1) or later (1) in the collection's Up next. */
    /** Collection [id]'s Next to watch as arranged ([keys], the titles' keys as its planner shows them): those it holds that weren't shown keep their places after them. */
    fun arrangeIn(id: String, keys: List<String>) = change { s -> s.copy(collections = s.collections.map { c ->
        if (c.id != id) c else { val put = keys.toHashSet(); c.copy(order = (keys + c.planned.map { it.key }.filter { it !in put }).map(::md5)) }
    }) }
    /** My list's planner [id] in the order arranged ([keys], its titles' keys as Next to watch shows them). */
    fun arrangeMine(id: String, keys: List<String>) = change { s -> s.copy(plans = s.plans.filter { it.id != id } + myPlan(id).copy(order = keys.map(::md5))) }
    /** Next to watch of planner [id] (a collection's, or My list's) kept in [sort]'s order from now, or the person's own (null: as it shows now, [shown]). Chosen again, it starts over. */
    fun sortPlan(id: String, sort: PlanSort?, shown: List<Title>) {
        val kept = when (sort) { null -> null; PlanSort.Shuffle -> "shuffle:" + platform.now().toString(36); else -> sort.id }
        val order = if (sort == null) shown.map { md5(it.key) } else emptyList()
        change { s -> if (s.collections.any { it.id == id }) s.copy(collections = s.collections.map { if (it.id == id) it.copy(sort = kept, order = order) else it })
            else s.copy(plans = s.plans.filter { it.id != id } + myPlan(id).copy(sort = kept, order = order, grid = false)) }
    }
    /** What a planner's titles are sorted by ([PlanFacts]), as they stand now. */
    fun planFacts(): PlanFacts {
        val now = platform.now(); val air = airing; val totals = episodeTotals
        return PlanFacts(::progress, { t -> air[t.key]?.eps?.filter { it.at <= now && now - it.at < 8 * DAY_MS }?.maxOfOrNull { it.at } ?: progress(t)?.takeIf { it.newEpisode }?.checkedAt },
            { t -> if (t.type == "Movie") 1 else totals[t.key]?.let { n -> (n - marks(t).values.count { it >= 1f }).coerceAtLeast(0) } })
    }
    /** How many episodes each show has, as its page last said (for Closest to done): this device's, kept among what may be thrown away ([CACHE]). */
    var episodeTotals by mutableStateOf<Map<String, Int>>(emptyMap()); private set
    private var totalsRead = false
    suspend fun readEpisodeTotals() { if (totalsRead) return; totalsRead = true
        withContext(Dispatchers.Default) { platform.read("$CACHE/episodes.json")?.let { runCatching { json.decodeFromString<Map<String, Int>>(it) }.getOrNull() } }?.let { episodeTotals = it + episodeTotals } }
    private fun noteEpisodes(t: Title, d: Details) {
        val n = d.episodes.size; if (n < 2 || episodeTotals[t.key] == n) return
        scope.launch { readEpisodeTotals(); episodeTotals = episodeTotals + (t.key to n); val text = json.encodeToString(episodeTotals); withContext(Dispatchers.Default) { platform.write("$CACHE/episodes.json", text) } }
    }
    fun moveIn(id: String, t: Title, by: Int) = change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.moved(t, by) else it }) }
    /** The collection opened as its posters ([grid]) or as a planner: as it was last chosen, on every device. */
    /** My list's planner [id] ([MY_PLAN], or of a category): as chosen, else opening on its posters in the order saved. */
    fun myPlan(id: String) = saved.plans.firstOrNull { it.id == id } ?: OwnList(id, "", grid = true)
    fun showMyGrid(id: String, grid: Boolean) = change { s -> s.copy(plans = s.plans.filter { it.id != id } + myPlan(id).copy(grid = grid)) }
    /** [t] a place along [shown], My list's planner [id] as it is now, kept as its order. */
    fun moveInMine(id: String, shown: List<Title>, t: Title, by: Int) {
        val l = shown.toMutableList(); val i = l.indexOfFirst { it.key == t.key }; if (i < 0) return
        val j = (i + by).coerceIn(0, l.lastIndex); if (i == j) return
        l.add(j, l.removeAt(i))
        change { s -> s.copy(plans = s.plans.filter { it.id != id } + myPlan(id).copy(order = l.map { md5(it.key) })) }
    }
    fun showGrid(id: String, grid: Boolean) = change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(grid = grid) else it }) }
    fun renameCollection(id: String, name: String) = change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(name = name.take(40)) else it }) }
    /** What was only in it stays saved: in My list, under its kind. With [titles], they go from My list too; those in another collection stay there. */
    fun deleteCollection(id: String, titles: Boolean = false) {
        val c = saved.collections.firstOrNull { it.id == id } ?: return
        if (titles) { unsave(c.items); change { s -> s.copy(collections = s.collections.filter { it.id != id }) }; leaveWatching(c.items); return }
        change { s ->
            val rest = s.collections.filter { it.id != id }
            val elsewhere = (s.library + rest.flatMap { it.items }).map { it.key }.toHashSet()
            val alone = c.items.filter { it.key !in elsewhere }
            s.copy(collections = rest, library = alone + s.library)
        }
    }
    /** [these] out of My list at once (a category of it, or a collection's), each gone on the others too; a collection keeps its own. */
    fun unsave(these: List<Title>) {
        val keys = these.map { it.key }.toHashSet()
        val out = saved.library.filter { it.key in keys }; if (out.isEmpty()) return
        out.forEach { sync.gone("b", it) }
        change { s -> s.copy(library = s.library.filter { it.key !in keys }) }
    }
    /**
     * Of [these], those saved nowhere now out of Keep watching too: a list deleted with its titles, or a category of My list emptied,
     * isn't followed any more (Discord: Silent Monarch deleted the list a Mihon import made and still had notifications of what it
     * had put in Keep reading). One still in a collection stays.
     */
    fun leaveWatching(these: List<Title>) {
        val kept = allSaved().mapTo(HashSet()) { it.key }
        val gone = these.map { it.key }.filterTo(HashSet()) { it !in kept }
        val out = saved.history.filter { it.title.key in gone }; if (out.isEmpty()) return
        for (p in out) sync.gone("h", p.title)
        change { s -> s.copy(history = s.history.filter { it.title.key !in gone }) }
    }
    /** [these] out of collection [id] at once; one that fills itself doesn't put them back ([OwnList.left]). Null: out of My list ([unsave]). */
    fun removeFrom(id: String?, these: List<Title>) {
        if (id == null) return unsave(these)
        val keys = these.map { it.key }.toHashSet()
        change { s -> s.copy(collections = s.collections.map { c -> if (c.id == id) c.without(keys) else c }) }
    }
    /** [these] out of the Library: My list and every collection. */
    fun removeEverywhere(these: List<Title>) {
        val keys = these.map { it.key }.toHashSet()
        unsave(these)
        change { s -> s.copy(collections = s.collections.map { c -> c.without(keys) }) }
    }
    /** [these] only in collection [id] (null: My list): out of everywhere else in the Library, then put at its top. */
    fun moveTo(id: String?, these: List<Title>) {
        val keys = these.map { it.key }.toHashSet()
        if (id != null) unsave(these)
        change { s -> s.copy(collections = s.collections.map { c -> if (c.id == id) c else c.without(keys) }) }
        addTitles(id, these)
    }
    private fun OwnList.without(keys: Set<String>): OwnList {
        val out = items.filter { it.key in keys }; if (out.isEmpty()) return this
        return copy(items = items.filter { it.key !in keys }, left = if (fill == null) left else (left + out.map { md5(it.key) }).distinct())
    }
    /** Many marked from the Library at once ([markDone]), one after another, as each may ask its source. */
    fun markAllDone(these: List<Title>) = scope.launch { for (t in these) markDone(t, true).join() }
    fun progress(t: Title): Progress? {
        // Asked for each of hundreds of titles on every planner drawn: found by key, the index made again only when the history changes.
        val h = saved.history; val i = historyIndex
        val at = if (i != null && i.first === h) i.second else HashMap<String, Progress>(h.size * 2).apply { for (p in h) if (p.title.key !in this) put(p.title.key, p) }.also { historyIndex = h to it }
        return at[t.key]
    }
    @kotlin.concurrent.Volatile private var historyIndex: Pair<List<Progress>, Map<String, Progress>>? = null
    /** A live channel has no place to come back to: it is never in Keep watching. Nor is a trailer. */
    private fun live(t: Title) = t.type == "Live" || t.source == LIVE || t.trailer || t.onDevice
    /** Keep watching with at most [WATCHING_KEPT] of each category. By what a title is, with categories or without: turned off and on again, none is lost. */
    private fun kept(newestFirst: List<Progress>): List<Progress> {
        val by = HashMap<String, Source?>()
        return newestOfEach(newestFirst) { p -> p.media?.let(Media::of) ?: prefs.mediaOfTitleAlways(p.title, by.getOrPut(p.title.source) { source(p.title.source) }) }
    }
    /** [had] with [p] first, in place of what stood for [t] (gone where [p] is null). Looked through for too many only as it grows, not at each place kept while one plays. */
    private fun first(p: Progress?, t: Title, had: List<Progress>): List<Progress> = (listOfNotNull(p) + had.filter { it.title.key != t.key }).let { if (it.size > had.size) kept(it) else it }
    /** A look is enough to find it again: first in Keep watching, at the place already reached if it is the same episode. */
    fun opened(t: Title, e: Episode) {
        if (!live(t)) videoShown(t, e.data)
        if (!prefs.history || live(t)) return
        val p = progress(t)
        val wide = lent[t.key]?.second
        val q = if (p != null && (p.data == e.data || p.number != null && p.number == e.number && (p.season ?: 1) == (e.season ?: 1))) p.copy(title = lentTo(p.title), at = platform.now(), newEpisode = false, art = e.poster ?: looks[t.key]?.of(e)?.picture ?: wide ?: p.art, backdrop = wide ?: p.backdrop, media = startedIn(t, p))
            else Progress(lentTo(t), e.data, e.name, 0, 0, platform.now(), e.season, e.number, e.poster ?: looks[t.key]?.of(e)?.picture ?: wide ?: p?.backdrop ?: known[t.key]?.background ?: p?.artFor(e), backdrop = wide ?: p?.backdrop ?: known[t.key]?.background, media = startedIn(t, p), subtitle = p?.subtitle)
        change { s -> s.copy(history = first(q, t, s.history)) }
    }
    /** The subtitle picked for [t] ([Progress.subtitle]), kept with its place in Keep watching. */
    fun keepSubtitle(t: Title, name: String) { if (progress(t).let { it != null && it.subtitle != name }) change { s -> s.copy(history = s.history.map { if (it.title.key == t.key) it.copy(subtitle = name, at = platform.now()) else it }) } }
    /** Time spent watching in the profile in use, counted here under this device's own name; not while history is off. Frames count the day, a late night, and [t]'s source. */
    fun addWatched(ms: Long, t: Title? = null) {
        // Not in a private space: the profile's time and frames go to its other devices, and friends may see them.
        if (ms <= 0 || !prefs.history || space != null) return
        val now = platform.now(); val day = localDay(now); val night = localHour(now) in 2..4
        change { s -> val here = s.here.ifEmpty { newCode().take(12) }; val k = "${s.profile}|$here"; val was = s.tallies[k] ?: FrameTally()
            val t2 = was.copy(days = was.days + day, nights = if (night) was.nights + day else was.nights, sources = if (t != null && t.type != "Live") was.sources + t.source else was.sources)
            s.copy(here = here, watched = s.watched + (k to (s.watched[k] ?: 0) + ms), tallies = if (t2 == was) s.tallies else s.tallies + (k to t2.trimmed())) }
    }
    /** Time spent listening (music, radio, audiobooks) in the profile in use, counted as [addWatched]'s and by the same rules; apart from it, so music left on isn't time watched. */
    fun addListened(ms: Long) {
        if (ms <= 0 || !prefs.history || space != null) return
        change { s -> val here = s.here.ifEmpty { newCode().take(12) }; val k = "${s.profile}|$here"; s.copy(here = here, listened = s.listened + (k to (s.listened[k] ?: 0) + ms)) }
    }
    /** What this device calls itself where each counts for itself ([Saved.here]). */
    fun ownHere(): String { if (saved.here.isEmpty()) change(quiet = true) { s -> if (s.here.isEmpty()) s.copy(here = newCode().take(12)) else s }; return saved.here }
    /** How long [profile] has listened, on every device. */
    fun listenedMs(profile: String) = saved.listened.filterKeys { it.substringBefore('|') == profile }.values.sum()
    /** What frames count, for the profile in use on this device. */
    fun tally(f: (FrameTally) -> FrameTally) = if (space != null) Unit else change { s -> val here = s.here.ifEmpty { newCode().take(12) }; val k = "${s.profile}|$here"; val was = s.tallies[k] ?: FrameTally(); val now = f(was).trimmed()
        if (now == was && here == s.here) s else s.copy(here = here, tallies = s.tallies + (k to now)) }
    /** The profile in use's [FrameLook], changed. */
    /** The StreamLah team as the server said, and [profile]'s own friend key (FrameKeeper): this device's, not synced. */
    fun keepTeam(team: Map<String, String>, profile: String, key: String, given: Map<String, List<String>> = emptyMap()) = change(quiet = true) { s ->
        if (s.team == team && s.ownKeys[profile] == key && s.given == given) s else s.copy(team = team, ownKeys = s.ownKeys + (profile to key), given = given) }
    fun look(f: (FrameLook) -> FrameLook) = change { s -> val was = s.looks[s.profile] ?: FrameLook(); val now = f(was); if (now == was) s else s.copy(looks = s.looks + (s.profile to now)) }
    /** How long [profile] has watched, on every device. */
    fun watchedMs(profile: String) = saved.watched.filterKeys { it.substringBefore('|') == profile }.values.sum()
    fun watched(t: Title, e: Episode, positionMs: Long, durationMs: Long, within: Float = 0f) {
        if (finished(positionMs, durationMs)) videoDone(t, listOf(e.data))
        if (positionMs <= 0 || durationMs <= 0 || !prefs.history || live(t)) return
        val d = known[t.key]
        // The title's wide picture stays the one it was kept with (Explore's, where it came from there).
        val was = progress(t); val wide = lent[t.key]?.second ?: was?.backdrop
        val p = Progress(lentTo(t), e.data, e.name, positionMs, durationMs, platform.now(), e.season, e.number, e.poster ?: wide ?: d?.background ?: was?.artFor(e), within = within, backdrop = wide ?: d?.background, media = startedIn(t, was), subtitle = was?.subtitle)
        // The episode's picture found for its page goes with it where its source gives none, to the person's other devices too.
        fun pictured(x: Progress) = if (x.ownStill != null && x.art != d?.background) x else looks[t.key]?.of(x)?.picture?.let { x.copy(art = it) } ?: x
        val settled = settle(p, d)?.let(::pictured)
        sync.episode(p); if (settled == null) sync.ended(p)
        // Seen to the end just now (not again as the credits roll): a film, or a show's last episode, goes into Completed; Up to date where it still airs.
        val film = d?.episodes?.isEmpty() ?: t.isFilm
        val ending = !t.read && finished(positionMs, durationMs) && was != null && was.data == e.data && !finished(was.positionMs, was.durationMs) && space == null &&
            (film || d != null && (settled == null || settled.caughtUp))
        val key = saved.profile + "|" + t.key
        if (ending) justDone = Finish(t, was, saved.marks[t.key], saved.done[key])
        // A series watched to its last episode, or as far as it has come: frames count it.
        if (d != null && d.episodes.size > 1 && (settled == null || settled.caughtUp)) tally { it.copy(finished = it.finished + md5(t.key).take(10)) }
        // The person's own server keeps how far, for its other apps and devices.
        source(t.source)?.takeIf { it.server != null }?.let { s -> scope.launch { runCatching { library.shelf(s).played(e.data, positionMs, durationMs) } } }
        change { s ->
            s.copy(
                history = first(settled, t, s.history),
                marks = s.marks.mark(t, listOf(e), if (finished(positionMs, durationMs)) 1f else maxOf(positionMs.toFloat() / durationMs, .01f)),
                done = if (!ending) s.done else s.done + (key to Done(t, platform.now(), (s.done[key]?.times ?: 0) + 1, d?.episodes?.size ?: 0, settled?.caughtUp == true)),
                // Watched to the end: each collection with a goal that holds it counts it, once this week.
                collections = if (!finished(positionMs, durationMs) || s.collections.none { c -> c.goal?.perWeek?.let { it > 0 } == true && c.items.any { it.key == t.key } }) s.collections else {
                    val monday = mondayOf(thisDay()); val ep = md5(t.key + "|" + e.id)
                    s.collections.map { c -> if (c.goal?.perWeek?.let { it > 0 } == true && c.items.any { it.key == t.key }) c.copy(goal = c.goal.counted(ep, monday)) else c }
                },
            )
        }
    }
    private fun Map<String, Map<String, Float>>.mark(t: Title, episodes: List<Episode>, to: Float?): Map<String, Map<String, Float>> {
        val own = this[t.key].orEmpty()
        // Watched stays watched when a person looks in again.
        val next = if (to == null) own - episodes.map { it.id }.toSet() else own + episodes.associate { it.id to if (to < 1f && own[it.id] == 1f) 1f else to }
        return if (next.isEmpty()) this - t.key else this + (t.key to next)
    }
    fun marks(t: Title) = if (t.onDevice) deviceVideos.marks(t) else saved.marks[t.key].orEmpty()
    fun setWatched(t: Title, episodes: List<Episode>, on: Boolean, d: Details? = null, /** Not where a tracker itself said so. */ tell: Boolean = true) {
        // Chapters marked by hand: MangaBaka hears of the last of them. One unmarked takes nothing back there.
        if (on && tell && t.toldRead) lastChapter(episodes)?.let { n -> trackers.owe("m|" + t.key + "|by hand $n", readAs(t, n), true, 1f, Tracker.MangaBaka) }
        if (on && !t.read) videoDone(t, episodes.map { it.data })
        change { s -> doneAfterMarks(markedIn(s, t, episodes, on), t, on, d ?: known[t.key]) }
    }
    private fun markedIn(s: Saved, t: Title, episodes: List<Episode>, on: Boolean): Saved {
        val marked = s.copy(marks = s.marks.mark(t, episodes, if (on) 1f else null))
        // Keep watching follows when the episode it stands on is marked.
        val p = s.history.firstOrNull { it.title.key == t.key }
        val d = known[t.key]
        return if (!on || p == null || d == null || episodes.none { it.data == p.data }) marked
        else { val last = queue(d.episodes, episodes[0]).last { it in episodes }; val q = settle(p.copy(data = last.data, season = last.season, number = last.number, positionMs = 1, durationMs = 1), d)
            marked.copy(history = if (q == null) s.history - p else s.history.map { if (it === p) q else it }) }
    }
    /** Completed follows a show's marks: every episode marked puts it there (Up to date while it airs), one taken away takes it out. Not in a private space. */
    private fun doneAfterMarks(s: Saved, t: Title, on: Boolean, d: Details?): Saved {
        if (space != null || t.read) return s
        val key = s.profile + "|" + t.key
        if (!on) return if (key in s.done) s.copy(done = unfinished(s.done, key)) else s
        if (d == null) return s
        val own = s.marks[t.key].orEmpty()
        if (key in s.done || d.episodes.isEmpty() || d.episodes.any { own[it.id] != 1f }) return s
        return s.copy(done = s.done + (key to Done(t, platform.now(), 1, d.episodes.size, !d.ended)))
    }
    /** What the profile in use finished (Completed), newest first: those that open here, a title once whichever sources
     *  it was finished on ([oncePerFinish]). None in a private space: the profile's are kept
     *  beside its shelf, not on it, and showed there (Discord: Cruezxsp). */
    fun completed(/** Only these: a category's own. */ of: (Title) -> Boolean = { true }): List<Done> {
        if (space != null) return emptyList()
        val pre = saved.profile + "|"
        return oncePerFinish(saved.done.filterKeys { it.startsWith(pre) }.values.filter { opensHere(it.title) && of(it.title) }.sortedByDescending { it.at })
    }
    fun done(t: Title): Done? = if (space != null) null else saved.done[saved.profile + "|" + t.key]
    /** The bookmarks in use, by their keys: the profiles', or an open private space's own, sealed with it. */
    val bookmarked: Map<String, Bookmark> get() = if (space != null) spaceBooks else saved.bookmarks
    private fun putBookmarks(f: (Map<String, Bookmark>) -> Map<String, Bookmark>) {
        if (space == null) return change { s -> s.copy(bookmarks = f(s.bookmarks)) }
        val now = f(spaceBooks); if (now != spaceBooks) { spaceBooks = now; keepSpace() }
    }
    /** The profile in use's bookmarks, newest first, by their keys: of [t] only, or of every title that opens here. In a private space, its own alone. */
    fun bookmarks(t: Title? = null): List<Pair<String, Bookmark>> {
        val pre = saved.profile + "|" + (t?.key?.let { "$it|" } ?: "")
        return bookmarked.entries.filter { it.key.startsWith(pre) && (t != null || opensHere(it.value.title)) }.sortedByDescending { it.value.at }.map { it.key to it.value }
    }
    /** Where [t]'s glossary is kept: under the profile in use, or in the space open, by the title alone. */
    private fun termsAt(t: Title) = (if (space != null) "" else saved.profile + "|") + t.key + "|"
    private fun termsOf(t: Title): Map<String, Term> { val pre = termsAt(t); return (if (space != null) spaceTerms else saved.glossary).filter { (k, _) -> k.startsWith(pre) && '|' !in k.substring(pre.length) } }
    /** [t]'s glossary, by their keys, as in a dictionary. */
    fun terms(t: Title): List<Pair<String, Term>> = termsOf(t).filter { it.value.word.isNotEmpty() }.map { it.key to it.value }.sortedBy { it.second.word.lowercase() }
    /** Whether [t]'s words are put on its own pages, untranslated, too. Not at first. */
    fun swapsTerms(t: Title) = termsOf(t)[termsAt(t) + SWAPS]?.swap == true
    private fun putTerms(f: (Map<String, Term>) -> Map<String, Term>) { if (space != null) { spaceTerms = f(spaceTerms); keepSpace() } else change { s -> s.copy(glossary = f(s.glossary)) } }
    /** [term] kept in [t]'s glossary, in the place of the one kept by [was]. */
    fun keepTerm(t: Title, term: Term, was: String? = null) {
        val key = termsAt(t) + termPlace(term.word.trim().take(TERM_MOST)); val now = platform.now()
        putTerms { m -> val old = m[was ?: key]; (if (was != null && was != key) m - was else m) + (key to term.copy(word = term.word.trim().take(TERM_MOST), said = term.said.trim().take(TERM_MOST), note = term.note.trim().take(TERM_NOTE_MOST), at = old?.at ?: now, changed = maxOf(now, (m[key]?.changed ?: 0) + 1))) }
    }
    /** [t]'s glossary to translate with; null where it has none. A title of the profile's, translated while a space is open, has its own. */
    fun glossary(t: Title): Glossary? = terms(t).map { it.second }.ifEmpty { if (space == null) emptyList() else saved.glossary.filterKeys { it.startsWith("${saved.profile}|${t.key}|") }.values.toList() }.let(::Glossary).takeIf { !it.empty }
    fun swapTerms(t: Title, on: Boolean) = keepTerm(t, Term("", swap = on))
    /** A title moved to another source in an open space: its glossary there too ([Saved.moving] has the profile's). */
    internal fun copyTerms(from: Title, to: Title) { if (space != null && from.key != to.key) termsOf(from).takeIf { it.isNotEmpty() }?.let { m -> spaceTerms = m.mapKeys { termsAt(to) + it.key.substringAfterLast('|') } + spaceTerms; keepSpace() } }
    fun removeTerm(key: String) = putTerms { it - key }
    /** The key [b] is kept by, for the profile in use. */
    fun bookmarkKeyOf(b: Bookmark) = saved.profile + "|" + b.title.key + "|" + bookmarkPlace(b)
    /** Kept ([b] made now), or taken away where one is already at its place; true where it is kept. In a private space, in it alone. */
    fun toggleBookmark(b: Bookmark): Boolean {
        val key = bookmarkKeyOf(b)
        if (key in bookmarked) { putBookmarks { it - key }; return false }
        val now = platform.now()
        val kept = numbered(b).copy(at = now, changed = now)
        putBookmarks { it + (key to kept) }
        return true
    }
    /** Highlights already there in another colour, all else of them as it was. */
    fun recolour(keys: List<String>, pen: Pen) = putBookmarks { all -> all + keys.mapNotNull { k -> all[k]?.let { b -> b.mark?.let { m -> k to b.copy(mark = m.copy(ink = pen.key), changed = maxOf(platform.now(), b.changed + 1)) } } } }
    /** Words highlighted ([Bookmark.mark]), in the place of those of [over] (highlights wholly within them), whose notes it takes. Its key. */
    fun highlight(b: Bookmark, over: List<String> = emptyList()): String {
        val key = bookmarkKeyOf(b); val now = platform.now()
        putBookmarks { all ->
            val note = (over + key).distinct().mapNotNull { k -> all[k]?.note?.ifEmpty { null } }.distinct().joinToString("\n").take(BOOKMARK_NOTE_MOST)
            all - over.toSet() + (key to b.copy(note = note, at = now, changed = now))
        }
        return key
    }
    /**
     * A video's episode that its source gave neither a number nor a name: numbered by its place among the title's episodes,
     * where it has more than one, so its bookmark says which (issue 44). A film's, or one not found, as it was.
     */
    private fun numbered(b: Bookmark) = numberedAmong(b, known(b.title)?.episodes.orEmpty())
    fun removeBookmark(key: String) { if (key in bookmarked) putBookmarks { it - key } }
    /** The picture of a bookmark taken away, let go: a space's have none, and the profile may have kept the same place, with its own. */
    fun forgetBookmarkPicture(key: String) { if (space == null) scope.launch { BookmarkPictures.forget(platform, key) } }
    /** A title moved to another source in an open space: its bookmarks go along ([Saved.moving] has the profile's). Those whose chapter isn't there stay with the old one. */
    internal fun moveSpaceBooks(p: MovePlan, keep: Boolean, now: Long) {
        if (space == null || p.bookmarks.isEmpty()) return
        putBookmarks { all -> (if (keep) all else all - p.bookmarks.keys) + p.bookmarks.values.map { it.copy(changed = now) }.associateBy { bookmarkKeyOf(it) } }
    }
    /** That undone: [titles]' bookmarks in the open space as they were in [was]. */
    internal fun putBackSpaceBooks(titles: Set<String>, was: Map<String, Bookmark>) { if (space != null) putBookmarks { all -> all.filterValues { it.title.key !in titles } + was.filterValues { it.title.key in titles } } }
    /** The person's own note on a bookmark: empty for none. */
    fun noteBookmark(key: String, note: String) {
        val b = bookmarked[key] ?: return
        val n = note.trim().take(BOOKMARK_NOTE_MOST)
        if (n != b.note) putBookmarks { all -> all[key]?.let { all + (key to it.copy(note = n, changed = platform.now())) } ?: all }
    }
    /** Others' reports of sources with another film under a title's name, and the person's own where they send them (WrongReports.kt). */
    val reports = WrongReports(this, platform, scope)
    /** Said in a private space: kept there alone, until it locks. */
    private val spacePlaces = androidx.compose.runtime.mutableStateMapOf<String, PlaceMark>()
    /** What the profile in use said of [t], a source's title, for [film], the one looked for; null where it said nothing. */
    fun placeMark(film: Title, t: Title): PlaceMark? = (saved.profile + "|" + filmKey(film) + "|" + t.key).let { k -> if (space != null) spacePlaces[k] else saved.placeMarks[k] }
    /** [say] ([PlaceMark]) of [t] for [film]; null takes back what was said. Told to others where the person chose to. */
    fun setPlaceMark(film: Title, t: Title, say: Int?) {
        val key = saved.profile + "|" + filmKey(film) + "|" + t.key; val was = placeMark(film, t)?.say
        val m = say?.let { PlaceMark(it, platform.now()) }
        if (space != null) { if (m == null) spacePlaces.remove(key) else spacePlaces[key] = m; return }
        change { s -> s.copy(placeMarks = if (m == null) s.placeMarks - key else (s.placeMarks + (key to m)).let { l -> if (l.size <= PLACE_MARKS_MOST) l else l.entries.sortedByDescending { it.value.at }.take(PLACE_MARKS_MOST).associate { it.key to it.value } }) }
        if (say != was && (say ?: 0) != (was ?: 0)) reports.send(film, t, say)
    }
    /** What was last moved to another source, to be undone while the app is open (Moving.kt). */
    var moved by mutableStateOf<Moved?>(null)
    /** A source's titles being moved together: looked for on while the person is elsewhere. */
    var moveMany by mutableStateOf<MoveMany?>(null)
    /** A space locked, or another profile in: what was being moved is none of theirs. */
    private fun forgetMoves() { moveMany?.stop(); moveMany = null; moved = null }
    /** Titles moved to another source, or back: [s] is all as it is now, [gone] those that left, [placed] the places that came. */
    internal fun setMoved(s: Saved, gone: List<Title>, placed: List<Progress>, log: ChapterLog) {
        val had = saved
        // What stays where it is under the same key hasn't gone.
        val lib = s.library.mapTo(HashSet()) { it.key }; val seen = s.history.mapTo(HashSet()) { it.title.key }
        sync.goneAll(gone.filter { t -> t.key !in lib && had.library.any { it.key == t.key } }, gone.filter { t -> t.key !in seen && had.history.any { it.title.key == t.key } })
        change { s }
        sync.placed(placed.filter { p -> s.history.any { it === p } })
        chapterLog = log; keepChapterLog()
    }
    /** Opened by mistake (another film of the name): out of Keep watching, this source's alone. */
    fun neverWatched(t: Title) { if (progress(t) == null) return; sync.gone("h", t); change { s -> s.copy(history = s.history.filter { it.title.key != t.key }) } }
    /** What the profile in use said of [t] for For you: not interested (or didn't like it), or likes it; null where it said nothing. */
    fun taste(t: Title): Taste? = saved.taste[saved.profile + "|" + t.key]
    /** Said of [t]: [like] likes it, false didn't or not interested, null taken back. Not in a private space. */
    fun setTaste(t: Title, like: Boolean?) {
        if (space != null) return
        change { s -> val key = s.profile + "|" + t.key; if (like == null) s.copy(taste = s.taste - key) else s.copy(taste = s.taste + (key to Taste(t, platform.now(), like))) }
    }
    /** What the profile in use said of [t]: true it likes it, false it doesn't; null where it said nothing, or skipped it. */
    fun saidOf(t: Title): Boolean? = taste(t)?.takeIf { !it.skip }?.like
    /** [t] rated in [Screen.Rate]: liked, not, or ([like] null) skipped: not asked about again. */
    fun rate(t: Title, like: Boolean?) {
        if (space != null) return
        change { s -> s.copy(taste = s.taste + (s.profile + "|" + t.key to Taste(t, platform.now(), like ?: true, skip = like == null))) }
    }
    /** Home's card to rate what was watched, closed for good. */
    fun closeRateCard() { change { s -> s.copy(rateAway = s.rateAway + s.profile) }; notice = tr("It stays in Settings, under Home rows") }
    /** Whether For you can be told of [t]: a film or show, with For you on, outside a private space. */
    fun tellsTaste(t: Title) = space == null && forYouOn && forYou.counts(t)
    /** Likes [t], or takes it back; says what comes of it. */
    fun likeIt(t: Title) { val on = saidOf(t) != true; setTaste(t, if (on) true else null); if (on) notice = tr("For you will suggest more like it") }
    /** Didn't like [t] ([seen]) or isn't interested in it, or takes it back; says what comes of it. */
    fun dislikeIt(t: Title, seen: Boolean) { val on = saidOf(t) != false; setTaste(t, if (on) false else null); if (on) notice = if (seen) tr("For you will suggest less like it") else tr("For you won't suggest it again") }
    /** What the profile in use isn't interested in or didn't like, newest first; or [like] what it likes. */
    fun notInterested(like: Boolean = false): List<Title> { val pre = saved.profile + "|"; return saved.taste.filter { (k, v) -> k.startsWith(pre) && !v.skip && v.like == like }.values.sortedByDescending { it.at }.map { it.title } }
    /** For you starts over for the profile in use: what it said of titles goes, here and on its other devices; its watching stays. */
    /** Whether For you suggests to the profile in use (Settings, Home rows). */
    val forYouOn get() = saved.profile !in saved.forYouOff
    fun setForYou(on: Boolean) = change { s -> s.copy(forYouOff = if (on) s.forYouOff - s.profile else s.forYouOff + s.profile) }
    fun forgetTaste() = change { s -> s.copy(taste = s.taste.filterKeys { it.substringBefore('|') != s.profile }) }
    /** A show marked completed: every episode it has now, trackers told of the last; or, [on] false, none of them. */
    fun setCompleted(t: Title, d: Details, on: Boolean) {
        if (d.episodes.isEmpty()) return
        setWatched(t, d.episodes, on, d)
        if (on) tellTrackers(t, d, queue(d.episodes, d.episodes.first()).last(), false, orderOf(t, d).groupBy({ it.first }, { it.second }))
    }
    private fun tellTrackers(t: Title, d: Details?, e: Episode, film: Boolean, all: Map<Int, List<Int>> = emptyMap()) {
        scope.launch { runCatching { watchOf(t, d, e, film) }.getOrNull()?.copy(all = all)?.let { trackers.owe("c|" + t.key + "|" + e.id, it, true, 1f) } }
    }
    /** Marked from a held poster: its episodes looked for first; a film, or a show's every episode. */
    fun markDone(t: Title, on: Boolean) = scope.launch {
        // TMDB's and AniList's have no video or episodes of their own (Discord: anandver, nothing happened from a Home poster):
        // a film is marked by its own address, as a source's is; a show goes into Completed, or out of it, as it is.
        if (t.explored) {
            if (t.isFilm || t.url.startsWith("movie/")) { setFilmWatched(t, t.url, on); return@launch }
            if (space != null) return@launch
            val airing = on && runCatching { details(t) }.getOrNull()?.status.let { it == "Ongoing" || it == "Returning Series" }
            change { s -> val key = s.profile + "|" + t.key
                if (!on) s.copy(done = s.done - key) else if (key in s.done) s else s.copy(done = s.done + (key to Done(t, platform.now(), 1, 1, airing))) }
            return@launch
        }
        val d = runCatching { details(t) }.getOrNull() ?: run { notice = tr("{1} can't be reached", source(t.source)?.name ?: t.source); return@launch }
        if (d.episodes.isEmpty()) d.movieData?.let { setFilmWatched(t, it, on) } else setCompleted(t, d, on)
    }
    /** Just finished in the player, said once it is left ([finishedNote]): what was there before, to be put back. */
    class Finish(val title: Title, val was: Progress?, val marks: Map<String, Float>?, val done: Done?)
    private var justDone: Finish? = null
    /** Said once the player is left: a title gone into Completed, with Undo. */
    var finishedNote by mutableStateOf<Finish?>(null)
    /** Undo: Keep watching, its marks and Completed as they were before it was finished. */
    fun undoFinish(f: Finish) {
        finishedNote = null
        change { s -> val key = s.profile + "|" + f.title.key
            s.copy(history = first(f.was, f.title, s.history),
                marks = if (f.marks == null) s.marks - f.title.key else s.marks + (f.title.key to f.marks),
                done = if (f.done == null) s.done - key else s.done + (key to f.done)) }
    }
    /** A film is watched where it is in Completed, or any of its marks is whole: its link may differ from one look to the next. */
    fun filmWatched(t: Title) = done(t) != null || marks(t).values.any { it >= 1f }
    /** A film marked watched leaves Keep watching as one seen to its end does, goes into Completed and trackers hear of it; unmarked, its marks go and it leaves Completed. */
    fun setFilmWatched(t: Title, data: String, on: Boolean) {
        if (on) videoDone(t, listOf(data))
        val p = progress(t)
        val e = Episode(t.name, null, null, data, null, null, null)
        if (on && p != null) sync.ended(p.copy(positionMs = p.durationMs.coerceAtLeast(1), durationMs = p.durationMs.coerceAtLeast(1)))
        change { s -> val key = s.profile + "|" + t.key
            if (!on) s.copy(marks = s.marks - t.key, done = if (space != null) s.done else unfinished(s.done, key))
            else s.copy(marks = s.marks.mark(t, listOf(e), 1f), history = s.history.filter { it.title.key != t.key },
                done = if (space != null || key in s.done) s.done else s.done + (key to Done(t, platform.now()))) }
        if (on) tellTrackers(t, known[t.key], e, true)
    }
    /** Out of Keep watching: [t], and the same title from other sources in its category ([twins]), or the one shown would bring another up. */
    fun forget(t: Title) { val m = progress(t)?.let { mediaOf(it) }; val gone = saved.history.filter { twins(it.title, t) && (it.title.key == t.key || mediaOf(it) == m) }.map { it.title }; for (x in gone) sync.gone("h", x); val keys = gone.mapTo(HashSet()) { it.key } + t.key; change { s -> s.copy(history = s.history.filter { it.title.key !in keys }) } }
    /** The list of category [media] alone (Keep reading's page clears only what is read): the marks on episodes stay, as when one is removed. */
    fun clearWatching(media: Media) {
        val gone = saved.history.filter { mediaOf(it) == media }.map { it.title.key }.toSet()
        for (p in saved.history) if (p.title.key in gone) sync.gone("h", p.title)
        change { s -> s.copy(history = s.history.filter { it.title.key !in gone }) }
    }
    /** Everything kept goes, but what brings titles where [extensions] are kept. */
    fun reset(extensions: Boolean) = scope.launch {
        // Only here: the other devices keep theirs.
        lockSpace()
        sync.stop()
        for (id in spaceIds()) dropSpace(id, tell = false)
        // Those of the others go with them; their files too, unless everything goes.
        val kits = profiles.map { kitFile(it) }.toSet() + SHARED_KIT - kitFile(profile)
        if (!extensions) { for (f in kits) for (i in withContext(Dispatchers.Default) { readKit(f) }.installed) runCatching { platform.delete(i.path) }; for (i in saved.installed) remove(i) }
        for (f in kits) withContext(Dispatchers.Default) { platform.write(f, "") }
        for (p in profiles) { platform.write(shelfFile(p.id), ""); trackers.forgetProfile(p.id); mangaTrack.forgetProfile(p.id); platform.keepSecret(spacePinSecret(p.id), null); platform.keepBehindBiometric(spaceFaceSecret(p.id), null, "", "") }
        keepBio(BioHere())
        friends.resetHere(profiles.map { it.id }); sync.ownNow()
        change { s -> if (extensions) Saved(addons = s.addons, nuvio = s.nuvio, checkedAt = s.checkedAt, repos = s.repos, installed = s.installed, currentSource = s.currentSource, playlists = s.playlists) else Saved() }
        runCatching { keepLast() }
        platform.network(netPrefs); platform.letInspect(prefs.browser.inspect); limitVideo()
        clearCache(); known.clear(); sure.clear()
        trackers.load()
        showHome()
        notice = if (extensions) tr("Reset. Your extensions are kept") else tr("Everything is as on the first day")
    }
    fun clearHistory() { for (p in saved.history) sync.gone("h", p.title); sync.placesGone(); change(quiet = true) { it.copy(history = emptyList(), marks = emptyMap()) }; change { s -> s.copy(done = s.done.filterKeys { k -> k.substringBefore('|') != s.profile }) } }
    /** Keep watching, newest first; a title played from two sources once ([oncePerTitle]) where [once]. */
    fun keepWatching(once: Boolean = true) = platform.now().let { now -> saved.history.filter { !live(it.title) && shows(it, now) && opensHere(it.title) } }.let { if (once) { val of = medias(); oncePerTitle(it) { p -> of(p) } } else it }
    /** [mediaOf] for a long list: each source looked for once, not once a title (one gone is looked for among all of them by its name). */
    fun medias(): (Progress) -> Media { val by = HashMap<String, Source?>(); return { p -> startedIn(p) ?: prefs.mediaOfTitle(p.title, by.getOrPut(p.title.source) { source(p.title.source) }) } }
    /** The category [t] is in: its Keep watching is that one's. */
    fun mediaOf(t: Title) = progress(t)?.let(::startedIn) ?: prefs.mediaOfTitle(t, source(t.source))
    /**
     * [t] plays as a short drama does, in Swipe's player: one kept as Shorts', or that would be once it plays (chosen in Shorts from a source
     * in Movies too: its first play as its next ones). A Shorts source's always does, wherever it was opened from (the owner: his sister's, opened
     * from Movies, was kept as a film and had the films' player): one of short dramas by its name, or put in Shorts and not in Movies.
     */
    fun playsShort(t: Title): Boolean {
        val p = progress(t)
        if (source(t.source)?.let { s -> prefs.mediaOf(s).let { Media.Shorts in it && (s.shorts || Media.Films !in it) } } == true) return true
        if (!prefs.categories) return p?.media == Media.Shorts.name
        return (p?.let(::startedIn) ?: startedIn(t, null)?.let(Media::of) ?: mediaOf(t)) == Media.Shorts
    }
    /** The category [p] is in: the one it was started in from Explore, where that is kept; else its title's. */
    fun mediaOf(p: Progress) = startedIn(p) ?: prefs.mediaOfTitle(p.title, source(p.title.source))
    private fun startedIn(p: Progress) = if (!prefs.categories) null else p.media?.let(Media::of)?.takeIf { it in prefs.mediaShown() }
    /**
     * What was just watched, where it waits in another category than the one in use (an anime from a source in Movies
     * too): the note says where ([Elsewhere]). Once a title while the app runs; after that Home's card says it.
     */
    var elsewhere by mutableStateOf<Pair<Progress, Media>?>(null)
    private val toldElsewhere = HashSet<String>()
    fun leftPlayer(t: Title) {
        justDone?.takeIf { it.title.key == t.key }?.let { finishedNote = it }; justDone = null
        val p = keepWatching().firstOrNull { it.title.key == t.key } ?: return
        val m = mediaOf(t)
        if (prefs.sayElsewhere && m != prefs.mediaNow && m in prefs.mediaShown() && toldElsewhere.add(t.key)) elsewhere = p to m
    }
    /** Home turns to [m], with [t]'s source where it shows there. */
    fun goTo(m: Media, t: Title?) {
        elsewhere = null
        val s = t?.let { source(it.source) }?.takeIf { m in prefs.mediaOf(it) }
        useMedia(m)
        if (s != null && s.id != current?.id) choose(s)
    }
    private var offKept: Kept<Set<String>>? = null
    /** The sources all of whose categories are off ([Feature]), by id: an audiobooks source's titles say no kind of their own. */
    private val offHere: Set<String> get() = if (Features.off.isEmpty()) emptySet() else kept({ offKept }, { offKept = it }) { sources.filter { !prefs.onHere(it) }.mapTo(HashSet()) { it.id } }
    /**
     * Manga from another device where manga can't be read here (Android 6 and 7): kept, and synced on, but not shown. So
     * too what came of Aniyomi's anime extensions (their packages name their sources), which the same host runs. A website's
     * comics open everywhere: their pages are read without that host. And so what is of a part of the app that is off ([Feature]).
     */
    fun opensHere(t: Title) = t.partOn() && t.source !in offHere && (platform.reads || t.source.startsWith("$SERVER_PLUGIN/") || t.type != MangaParts.KIND && !t.source.startsWith(MangaParts.ANIYOMI) && !t.source.startsWith(MangaParts.TSUNDOKU) && !t.source.startsWith(MangaParts.IREADER))

    // The library's update (LibraryUpdate.kt).
    /** Each saved manga and novel as its source last had it, and the new chapters found: this device's, read from [CHAPTER_LOG]. */
    var chapterLog by mutableStateOf(ChapterLog()); internal set
    /** How far the library's update is (asked of all); null while none goes. */
    var updating by mutableStateOf<Pair<Int, Int>?>(null); private set
    /** The update under way, for [stopUpdate]. */
    private var updateRun: Job? = null
    /** The library's update stopped by the person (Shadow Monarch), one that began by itself too: what it found stays, and it isn't due again until its time comes round. */
    fun stopUpdate() { updateRun?.cancel() }
    /** Collections' titles asked for new chapters when the whole library is, or not. */
    fun setUpdates(ids: Set<String>, on: Boolean) = change { s -> s.copy(collections = s.collections.map { if (it.id in ids) it.copy(updates = on) else it }) }
    private var chapterLogRead = false
    internal suspend fun readChapterLog() {
        if (chapterLogRead) return
        chapterLogRead = true
        withContext(Dispatchers.Default) { platform.read(CHAPTER_LOG)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<ChapterLog>(it) }.getOrNull() } }
            ?.let { kept ->
                // New chapters found under the ids they had before ([Episode.formerId]) take the ones they have now: the same chapter
                // found again and again comes together, and what was read of it shows.
                val news = (chapterLog.news + kept.news).map { n -> if (n.number == null && n.id.startsWith("d")) n.copy(id = n.episode.id) else n }
                chapterLog = ChapterLog(kept.titles + chapterLog.titles, news.distinctBy { it.key + "|" + it.id }, maxOf(kept.at, chapterLog.at), kept.kinds + chapterLog.kinds, kept.asked + chapterLog.asked)
            }
    }
    /**
     * Kept in its file; while a private space is open, whose titles nothing outside it may name, its own titles' part sealed with
     * it on this device ([spaceChaptersFile]), so its next update finds what is new since (forgotten at each lock, none ever was).
     */
    private fun keepChapterLog() {
        val sp = space
        val log = chapterLog.trimmed(platform.now()).also { chapterLog = it }
        if (sp != null) {
            val mine = libraryAll(this).map { it.key }.toHashSet()
            val own = ChapterLog(log.titles.filterKeys { it in mine }, log.news.filter { it.key in mine }, log.at, asked = log.asked.filterKeys { it in mine })
            val text = sealWith(sp.key, json.encodeToString(own))
            scope.launch { locked { if (space?.file?.id == sp.file.id) platform.write(spaceChaptersFile(sp.file.id), text) } }
            return
        }
        scope.launch { val text = json.encodeToString(log); withContext(Dispatchers.Default) { platform.write(CHAPTER_LOG, text) } }
    }
    /** As it was before a private space was opened: what the space's update found goes with it. */
    private suspend fun forgetSpaceChapters() { chapterLog = ChapterLog(); chapterLogRead = false; readChapterLog() }
    /** A space's titles' chapters, as its last update found them ([keepChapterLog]): beside the profile's while it is open. */
    private suspend fun takeSpaceChapters(id: String, key: ByteArray) {
        readChapterLog()
        val own = withContext(Dispatchers.Default) { platform.read(spaceChaptersFile(id)) }?.takeIf { it.isNotBlank() }?.let { unsealWith(key, it) }
            ?.let { runCatching { json.decodeFromString<ChapterLog>(it) }.getOrNull() } ?: return
        chapterLog = ChapterLog(chapterLog.titles + own.titles, (own.news + chapterLog.news).sortedByDescending { it.at }.distinctBy { it.key + "|" + it.id }, chapterLog.at, chapterLog.kinds, chapterLog.asked + own.asked)
    }
    /**
     * Mihon's titles just imported ([titles], with the chapters its backup had), not asked here yet: kept as having had those,
     * so the first update finds those after them new, as Mihon would.
     */
    private suspend fun shelveFromMihon(titles: List<Pair<MihonBackup.Manga, Title>>) {
        readChapterLog()
        val now = platform.now()
        val seeds = titles.mapNotNull { (m, t) ->
            if (chapterLog.titles[t.key] != null) return@mapNotNull null
            m.chapters.map { it.number }.filter { it >= 0 }.maxOrNull()?.let { t.key to Shelved(at = now, upTo = it) }
        }
        if (seeds.isEmpty()) return
        chapterLog = chapterLog.copy(titles = chapterLog.titles + seeds)
        keepChapterLog()
    }
    fun shelved(t: Title) = chapterLog.titles[t.key]
    /** What was read of [t]'s chapters under the ids they had before ([Episode.formerId]), kept under those they have now. */
    private fun carryFormerMarks(t: Title, d: Details) {
        val own = saved.marks[t.key] ?: return
        val moved = d.episodes.mapNotNull { e -> e.formerId?.let { f -> own[f]?.takeIf { own[e.id] == null }?.let { e.id to it } } }.toMap()
        if (moved.isEmpty()) return
        change { s -> s.copy(marks = s.marks + (t.key to (s.marks[t.key].orEmpty() + moved))) }
    }
    /**
     * What an import could only say of [t] by its chapters' addresses, or by how far it was (Kototoro's), under the ids they have
     * here, now that they are known ([d]). Titles are too many to open them all as they are imported.
     */
    private fun settleImported(t: Title, d: Details) {
        placeFrom(mapOf(t.key to d))
        settledBookmarks(bookmarked, saved.profile + "|" + t.key + "|", d.episodes, platform.now())?.let { b -> putBookmarks { b } }
        val own = saved.marks[t.key] ?: return
        val places = own.filterKeys { it.startsWith(PLACE_MARK) }
        if (places.isEmpty() && own.keys.none { it.startsWith("u") }) return
        val add = HashMap<String, Float>(); val gone = HashSet<String>()
        // A page without its chapters (a source that gave none just now) settles nothing: the place waits for the next.
        if (d.episodes.isNotEmpty() || d.movieData != null) gone += places.keys
        for (e in d.episodes) {
            if (e.number == null) continue
            val u = "u" + (chapterAddress(e.data) ?: continue).hashCode()
            val had = own[u] ?: continue
            gone += u; if ((own[e.id] ?: 0f) < had) add[e.id] = had
        }
        for ((k, v) in places) {
            val (key, p) = placeOf(k, v) ?: continue
            if (d.episodes.isNotEmpty()) placeAt(d.episodes, key, t.url, p)?.let { (i, read) ->
                for (e in d.episodes.take(read)) add[e.id] = 1f
                // How far into the one it was left at, as an episode keeps it.
                if (!t.read) d.episodes[i].id.let { id -> if (id !in add && id !in own) p.within(i)?.let { add[id] = it.coerceIn(.01f, .99f) } }
            }
            else if (p.whole) d.movieData?.let { add[Episode(t.name, null, null, it, null, null, null).id] = 1f }
        }
        if (gone.isEmpty()) return
        change { s ->
            val next = s.marks[t.key].orEmpty() - gone + add
            doneAfterMarks(s.copy(marks = if (next.isEmpty()) s.marks - t.key else s.marks + (t.key to next)), t, true, d)
        }
    }
    /** [t]'s chapters not read, as its source last had them. */
    fun unread(t: Title) = unreadOf(shelved(t), marks(t))
    /** [t]'s page just read ([d]): what the library's update knows of it follows, a saved one's new chapters into Updates. */
    private fun shelveSeen(t: Title, d: Details) {
        if (t.forReading) carryFormerMarks(t, d)
        settleImported(t, d)
        if (!t.forReading || !chapterLogRead || allSaved().none { it.key == t.key }) return
        val (s, fresh) = shelvedAfter(chapterLog.titles[t.key], d, platform.now())
        chapterLog = chapterLog.with(t, s, fresh)
        if (updating == null) keepChapterLog()
    }

    /** The library's update when it is due ([Prefs.libraryEvery]), while the app is open. */
    suspend fun libraryDue() {
        readChapterLog()
        val every = prefs.libraryEvery
        if (every > 0 && platform.now() - chapterLog.at >= every * 3_600_000L) updateLibrary(byHand = false)
    }

    /** Whether [t] is one an update asks: a manga or novel whose source is here. */
    private fun updates(t: Title) = t.forReading && !t.ownBook && opensHere(t) && source(t.source) != null
    /** When the library was last updated, or all of one [kind] of it, or the shelf [list] ([ChapterLog.lastOf]). */
    fun updatedAt(list: List<Title>?, kind: Media? = null) = chapterLog.lastOf(kind, list?.filter(::updates)?.map { it.key })

    /**
     * Every manga and novel saved ([only] where it is a shelf pulled down) asked for its chapters: a source's titles one after
     * another, as Mihon does (sources refuse many at once), a few sources at a time. Those the source said are finished are
     * left out where the person said so, unless it was a shelf asked by hand. The new chapters found go to Updates, and
     * download where [Prefs.downloadNew] says; how many is said when it was asked by hand or some were found. The whole library,
     * or all of one [kind] of it, leaves out the collections the person turned off ([updatedOf]).
     */
    suspend fun updateLibrary(byHand: Boolean = true, only: List<Title>? = null, kind: Media? = null) {
        if (updating != null) return
        readChapterLog()
        val titles = (only ?: updatedOf(libraryAll(this).filter { kind == null || prefs.mediaOfTitleAlways(it, source(it.source)) == kind }, saved.collections, prefs.orders.updateLoose)).filter(::updates)
            .filter { only != null && byHand || !prefs.librarySkipEnded || chapterLog.titles[it.key]?.ended != true }.distinctBy { it.key }
        if (titles.isEmpty()) { if (byHand) notice = tr("There is nothing to update"); return }
        val found = ArrayList<Pair<Title, List<Episode>>>()
        var done = 0; var failed = 0
        var stopped = false
        try {
            val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
            coroutineScope { val run = launch(start = CoroutineStart.LAZY) {
                for (same in titles.groupBy { it.source }.values) launch {
                    gate.withPermit {
                        for (t in same) {
                            if (!byHand) untilWatched()
                            val d = try { withTimeoutOrNull(60_000) { shared(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                            if (d == null) failed++ else {
                                carryFormerMarks(t, d)
                                settleImported(t, d)
                                val (s, fresh) = shelvedAfter(chapterLog.titles[t.key], d, platform.now())
                                chapterLog = chapterLog.with(t, s, fresh)
                                if (fresh.isNotEmpty()) found += t to fresh
                            }
                            updating = ++done to titles.size
                        }
                    }
                }
            }
            // Said to be going only once it can be stopped.
            updateRun = run; updating = 0 to titles.size; run.join(); stopped = run.isCancelled }
        } finally {
            updateRun = null
            // Manga's Library updates manga alone: its time is kept too, or its page went on saying when the whole library was.
            chapterLog = chapterLog.updated(titles.map { it.key }, kind, only != null, platform.now())
            updating = null
            keepChapterLog()
            // Said as notifications, also of an update cut short (an iPhone's background refresh): what it found is known now.
            if (found.isNotEmpty()) withContext(NonCancellable) { notifier.tell(chapterNotes(found)) }
        }
        val n = found.sumOf { it.second.size }
        val fetch = when (prefs.downloadNew) {
            NewDownloads.Off -> emptyList()
            NewDownloads.Reading -> found.filter { (t, _) -> marks(t).values.any { it == 1f } || saved.history.any { it.title.key == t.key } }
            NewDownloads.All -> found
        }
        for ((t, eps) in fetch) downloads.add(t, eps, false, t.poster, prefs.downloadSize)
        if (byHand || stopped || n > 0) notice = listOfNotNull(
            if (stopped) tr("Update stopped") else null,
            if (n > 0) tr("New chapters: {1}", n) else if (stopped) null else tr("No new chapters"),
            if (fetch.isNotEmpty()) tr("Downloading {1} chapters", fetch.sumOf { it.second.size }) else null,
            if (byHand && failed > 0) tr("Couldn't be reached: {1}", failed) else null,
        ).joinToString("  ·  ")
    }

    /** Asks the sources of caught-up shows for new episodes: one at a time, each at most every six hours. */
    suspend fun checkNew() {
        if (!prefs.checkNew) return
        val due = saved.history.filter { !it.title.ownBook && !it.unplaced && due(it, platform.now()) }
            // The longest ago first: the same dozen was asked each time the app was closed for six hours, and the rest never.
            .sortedBy { it.checkedAt }.take(if (platform.lowMemory) 4 else 12)
        val notes = ArrayList<NewNote>()
        try { for (p in due) {
            // Begun before the video was: it goes on after it.
            untilWatched()
            // A source's own time running out is a cancellation too, and no reason to leave the rest.
            val d = try { shared(p.title) } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null } catch (_: Throwable) { null }
            val seen = marks(p.title).filterValues { it == 1f }.keys
            val q = if (d == null) p.copy(checkedAt = platform.now()) else recheck(p, d, seen, platform.now())
            // Watched or removed meanwhile: leave it.
            if (saved.history.none { it === p }) continue
            change { s -> s.copy(history = if (q == null) s.history - p else s.history.map { if (it === p) q else it }.sortedByDescending { it.at }) }
            episodeNoteOf(p, q)?.let { notes += it }
        } } finally { if (notes.isNotEmpty()) withContext(NonCancellable) { notifier.tell(notes) } }
    }

    /** What is new, said as notifications ([NewNotices.kt]). */
    val notifier = Notifier(this)
    /** A notification tapped: the key of the title whose page opens (App.kt), once a profile is entered. */
    var openKey by mutableStateOf<String?>(null)
    /** A title on the home screen's Continue widget, tapped: it goes on where it was left (else its page). */
    var resumeKey by mutableStateOf<String?>(null)
    /** The home screen's Music widget, tapped with nothing playing: the app opens on Music. */
    var openMusic by mutableStateOf(false)
    /** The title of [key] among what is saved, being watched, or on a tracker's list: what a notification is of. */
    fun followed(key: String): Title? = allSaved().firstOrNull { it.key == key } ?: saved.history.firstOrNull { it.title.key == key }?.title
        ?: theirs(hidden = true).firstOrNull { it.title.key == key }?.title
    /**
     * Notifications as the person has them: looked for while the app is closed as long as they are on, and the system asked once
     * on this device to let them show, once there is something to follow (Android 13 and on, an iPhone).
     */
    suspend fun notifySetUp() {
        if (!platform.hasNotifications) return
        val on = prefs.notifyNew
        val turnedOn = notifyWas == false && on
        notifyWas = on
        platform.checkClosed(if (on) CLOSED_EVERY_HOURS else 0)
        if (!on || platform.notifies && !turnedOn) return
        if (!turnedOn) {
            if (saved.library.isEmpty() && saved.collections.all { it.items.isEmpty() } && saved.history.isEmpty()) return
            if (withContext(Dispatchers.Default) { platform.read(ASKED_NOTIFY) } != null) return
            delay(8_000)
        }
        withContext(Dispatchers.Default) { platform.write(ASKED_NOTIFY, "1") }
        if (!platform.allowNotifications() && turnedOn) notice = tr("Notifications are off for Streamlah in this device's settings")
    }
    private var notifyWas: Boolean? = null
    /**
     * On a television, and any device with little memory: waits while a video is open. Looking for what is new opens a dozen sources with
     * their extensions, every half hour, and took the processor and the connection from the film each time.
     */
    private suspend fun untilWatched() { if (platform.isTv || platform.lowMemory) while (sync.playing > 0) delay(5_000) }
    /**
     * What is new looked for: the library's update where it is due, caught-up shows, and the dates of the person's shows (a show
     * saved and not started has none other). Every half hour while the app is open, and where the device lets it, while it is closed.
     * [hurried]: there is half a minute for all of it (an iPhone's background refresh), and the dates leave some for the rest.
     */
    suspend fun lookForNew(hurried: Boolean = false) = lookingForNew.withLock {
        suspend fun quietly(f: suspend () -> Unit) = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        // The quickest first: an iPhone gives its background refresh half a minute.
        var more = false
        if (prefs.notifyNew) quietly { if (hurried) withTimeoutOrNull(12_000) { airedNow() } else more = airedNow() }
        quietly { checkNew() }
        quietly { libraryDue() }
        quietly { placeAll() }
        // A big library's other dates, a few more rounds: closed, the next look is hours away. AniList answers 30 questions a minute.
        if (!platform.lowMemory) for (i in 0 until 3) { if (!more) break; more = false; delay(65_000); quietly { more = airedNow() } }
    }
    private val lookingForNew = Mutex()
    /** The person's shows' dates asked (those not asked today), and what came out since said; true while more are to be asked. */
    private suspend fun airedNow(): Boolean {
        // Those hidden from the calendar too: hidden there, what is saved is still told of.
        val all = theirs(hidden = true)
        if (all.isEmpty()) return false
        try { return refreshAiring(all.map { it.title }) }
        // Also where the asking was cut short: what is known already has dates weeks ahead.
        finally { withContext(NonCancellable) { notifier.tell(airedNotes(all, airing, platform.now(), notifier.began())) } }
    }

    /** Home's new episodes, said once as the app opens (NewEpisodes.kt). */
    val arrivals = Arrivals(this)
    /** When the planner's shows have episodes out and coming, by title ([Airing.kt]): read from [AIRING_FILE], asked again each day. */
    var airing by mutableStateOf<Map<String, AiringOf>>(emptyMap()); internal set
    /** Asking for [airing] now. */
    var airingBusy by mutableStateOf(false); private set
    private var airingRead = false
    private val airingLock = kotlinx.coroutines.sync.Mutex()
    /** [titles]' episodes out and coming, those not asked today asked now (a few at a time; a low-memory device fewer). */
    fun airingSoon(titles: List<Title>) { scope.launch { try { refreshAiring(titles) } catch (e: CancellationException) { throw e } catch (_: Throwable) {} } }
    /** AniList asked to wait until then: nothing is asked before. */
    private var airingWaits = 0L
    /** True while there are more of [titles] to ask today than were asked now. [ask]: what is known of one, for the tests. */
    suspend fun refreshAiring(titles: List<Title>, ask: suspend (Title, Long) -> AiringOf = ::airingOf): Boolean = airingLock.withLock {
        if (!airingRead) {
            airingRead = true
            withContext(Dispatchers.Default) { platform.read(AIRING_FILE)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Map<String, AiringOf>>(it) }.getOrNull() } }?.let { airing = it + airing }
        }
        val now = platform.now()
        val today = dayNow(now)
        val waiting = airingDue(titles.filter { airs(it) || filmNear(it, today) }, airing, now)
        val due = waiting.take(if (platform.lowMemory) 8 else 24)
        if (due.isEmpty()) return@withLock false
        if (now < airingWaits) return@withLock true
        airingBusy = true
        var more = waiting.size > due.size
        try {
            for (t in due) {
                // One that can't be asked now keeps what it had, and is asked again in an hour rather than a day. Noted before it is
                // asked: one the app is ended at (an iPhone's half minute) isn't the first again next time, holding up the rest.
                val was = airing[t.key]
                airing = airing + (t.key to (was ?: AiringOf(0)).copy(checked = now - 19 * 3_600_000L))
                val got = try { withTimeoutOrNull(60_000) { ask(t, now) } }
                    catch (e: Explore.AskedToWait) {
                        // The rest would be refused too: they wait for the next time, still unasked.
                        airing = if (was != null) airing + (t.key to was) else airing - t.key
                        airingWaits = now + e.seconds * 1000; more = true
                        break
                    }
                    // A source's own time running out is a cancellation too, and no reason to leave the rest.
                    catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null }
                    catch (_: Throwable) { null }
                if (got != null) airing = airing + (t.key to got)
            }
        } finally {
            airingBusy = false
            // What hasn't been asked for in a month (a title gone from every list) goes. Kept though it was cut short, or the same ones are asked each time.
            airing = airing.filterValues { now - it.checked < 30 * DAY_MS }
            val text = json.encodeToString(airing)
            withContext(NonCancellable + Dispatchers.Default) { platform.write(AIRING_FILE, text) }
        }
        more
    }
    /**
     * [t]'s episodes from [AIR_BACK] days ago to [AIR_AHEAD] ahead: AniList's for an anime, TMDB's for the rest; where neither knows
     * any, those its source has added since it was last asked ([listedAiring]). A film's one day.
     */
    private suspend fun airingOf(t: Title, now: Long): AiringOf {
        val held = known(t)
        if (t.isFilm) return AiringOf(now, filmAiring(t, held ?: shared(t)))
        val was = airing[t.key]
        var failed: Throwable? = null
        val d = held ?: try { shared(t) } catch (e: Explore.AskedToWait) { throw e } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); failed = e; null } catch (e: Throwable) { failed = e; null }
        if (d != null && d.episodes.isEmpty()) return listedAiring(was, emptyList(), now)
        if (d?.ended != true) {
            val dated = datesOf(t, d, now)
            if (dated.isNotEmpty()) { val last = d?.let { lastListed(it.episodes) }; return AiringOf(now, dated, last?.first ?: was?.season, last?.second ?: was?.number) }
        }
        // Its source didn't answer, and its name alone found nothing: asked again in an hour.
        if (d == null) throw failed ?: IllegalStateException()
        // The page kept from before may be days old: the source is asked what it has now.
        val fresh = if (held == null) d else try { shared(t) } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); d } catch (_: Throwable) { d }
        return listedAiring(was, fresh.episodes, now)
    }
    /** When [t]'s episodes come out, by AniList or TMDB; none where neither knows. [d] is null where its source didn't answer: an anime is still known by its name. */
    private suspend fun datesOf(t: Title, d: Details?, now: Long): List<Aired> {
        val ids = d?.ids.orEmpty(); val year = t.year ?: d?.title?.year
        val anime = ids["anilist"] != null || ids["mal"] != null || t.type == "Anime" || t.type == "OVA"
        if (anime) {
            val ani = ids["anilist"]?.toIntOrNull() ?: if (ids["mal"] == null && prefs.matchNames) explore.animeNamed(untagged(t.name), year) else null
            val got = explore.animeAiring(ani, ids["mal"]?.toIntOrNull(), (now - AIR_BACK * DAY_MS) / 1000, (now + AIR_AHEAD * DAY_MS) / 1000)
            // AniList has each season as a title of its own: a page with several is known there by its first, over long ago. TMDB has them all.
            if (got != null && (got.isNotEmpty() || d?.episodes?.any { (it.season ?: 1) > 1 } != true)) return got
        }
        if (!explore.hasKey || d == null) return emptyList()
        val today = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
        val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") } ?: idsOf(t, d, false)["imdb"]?.takeIf { it.startsWith("tt") }
        val show = ids["tmdb"] ?: imdb?.let { explore.showOfImdb(it) } ?: if (prefs.matchNames) explore.lookUp(lookupName(untagged(t.name)), year, true, explore.countryIn(d.tags))?.tmdb else null
        return if (show == null) emptyList() else explore.showAiring(show, today - AIR_BACK, today + AIR_AHEAD)
    }
    private suspend fun filmAiring(t: Title, d: Details): List<Aired> {
        if (!explore.hasKey) return emptyList()
        val imdb = d.ids["imdb"]?.takeIf { it.startsWith("tt") }
        val film = d.ids["tmdb"] ?: imdb?.let { explore.tmdbOfImdb(it) }?.takeIf { it.startsWith("movie/") }?.removePrefix("movie/") ?: if (prefs.matchNames) explore.lookUp(lookupName(untagged(t.name)), t.year ?: d.title.year, false, null)?.tmdb else null
        return film?.let { explore.filmDay(it) }?.let { listOf(Aired(FILM_DAY, null, it * DAY_MS)) }.orEmpty()
    }

    // Sources
    /** A signed download that works for a short while only (GitHub release files, signed storage links). */
    private fun temporary(url: String) = url.contains("release-assets.githubusercontent.com") || url.contains("objects.githubusercontent.com") ||
        Regex("""[?&](X-Amz-Signature|X-Amz-Expires|se|sig|Expires)=""").containsMatchIn(url)

    private suspend fun fetchRepo(address: String): Repo = withContext(Dispatchers.Default) {
        // A Kotatsu plugin (a .jar): its sources, each an extension of the list, as the manga host reads them.
        if (KotatsuParts.isPlugin(address)) {
            val got = runCatching { MangaParts.repo(address, mangaCall("index") { put("url", address); put("kotatsu", true) }.jsonObject, exact = true) }
            (got.exceptionOrNull() as? CancellationException)?.let { throw it }
            return@withContext got.getOrThrow()
        }
        if (isMangaList(address)) {
            // Aidoku's have the same name as Mihon's (index.min.json): read as Aidoku's.
            aidokuList(address)?.let { return@withContext it }
            // An index.min.json is left behind as lists move to the index.pb beside it: gone (Keiyoushi's) or "Outdated App" in its
            // place (NovelSourcery's). The newer one is read where there is one, the list staying at the address it is known by.
            val newer = address.takeIf { it.endsWith("/index.min.json") }?.let { it.removeSuffix("index.min.json") + "index.pb" }
            if (newer != null) try { return@withContext hostList(address, newer) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            return@withContext hostList(address, address)
        }
        val (followed, text) = platform.follow(address)
        // A short link is kept as where it leads (quicker, and short links get slow), but not a download that
        // GitHub signs for minutes only (a release's files): that one stops working, so the address given stays.
        val url = if (temporary(followed) && address.startsWith("http")) address else followed
        val whole = json.parseToJsonElement(text)
        // Mihon's lists as Mihon reads them, by what they are and not their names (Keiyoushi's index.json, its index.min.json gone):
        // its JSON form, the extensions in it or at its extensionListUrl (else the index.pb beside it, the engine's to read).
        if (whole is JsonObject && MangaParts.isStore(whole)) {
            (whole["extensionList"] as? JsonObject)?.let { return@withContext MangaParts.store(url, whole, it) }
            whole.str("extensionListUrl")?.let { at -> runCatching { json.parseToJsonElement(platform.fetch(at)) as? JsonObject }.getOrNull()?.let { return@withContext MangaParts.store(url, whole, it) } }
            val pb = url.substringBefore('?').substringBeforeLast('/') + "/index.pb"
            if (pb != address) return@withContext fetchRepo(pb)
        }
        // Its older repo.json: the newer list it names (index_v2), else the index.min.json beside it.
        if (whole is JsonObject && (whole["meta"] as? JsonObject)?.get("signingKeyFingerprint") != null) {
            val beside = url.substringBefore('?').substringBeforeLast('/') + "/index.min.json"
            // Some name one that isn't there (Komikku's): then the one beside it.
            whole.str("index_v2")?.takeIf { it != address }?.let { v2 -> try { return@withContext fetchRepo(v2) } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
            return@withContext fetchRepo(beside)
        }
        // The older list under the newer one's name (the official Aniyomi's index.json): read as the index.min.json it is.
        if (whole is JsonArray && whole.isNotEmpty() && whole.all { (it as? JsonObject)?.let { x -> x["pkg"] is JsonPrimitive && x["apk"] is JsonPrimitive } == true } && url.substringBefore('?').endsWith(".json"))
            return@withContext hostList(url, url)
        if (whole is JsonObject && AidokuParts.isList(whole)) return@withContext AidokuParts.repo(url, whole)
        // Sora's: a registry of modules (each from its own manifest), one module's manifest, or manifests side by side.
        if (whole is JsonObject && SoraParts.isRegistry(whole)) return@withContext SoraParts.registry(url, whole) { platform.fetch(it) }
        if (whole is JsonObject && SoraParts.isModule(whole)) return@withContext SoraParts.repo(url, listOf(whole))
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(SoraParts::isList)?.let { return@withContext SoraParts.repo(url, it) }
        // Yorin's: its manga and its anime beside each other, as one list.
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(YorinParts::isList)?.let { first ->
            val others = YorinParts.siblings(url).drop(1).map { u -> async { runCatching { (json.parseToJsonElement(platform.fetch(u)) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.takeIf(YorinParts::isList) }.getOrNull().orEmpty() } }
            return@withContext YorinParts.repo(url, first + others.awaitAll().flatten())
        }
        // Mangayomi's, one kind each, the others beside it: all three as one list.
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(MangayomiParts::isList)?.let { first ->
            val others = MangayomiParts.siblings(url).drop(1).map { u -> async { runCatching { (json.parseToJsonElement(platform.fetch(u)) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.takeIf(MangayomiParts::isList) }.getOrNull().orEmpty() } }
            val named = async { runCatching { json.parseToJsonElement(platform.fetch(url.substringBefore('?').substringBeforeLast('/') + "/repo.json")).jsonObject.str("name") }.getOrNull() }
            return@withContext MangayomiParts.repo(url, first + others.awaitAll().flatten(), named.await())
        }
        // Vega's: its providers alone, their folders beside it.
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(VegaParts::isList)?.let { return@withContext VegaParts.repo(url, it) }
        // LNReader's lists are their plugins alone, with no name around them.
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(NovelParts::isList)?.let { return@withContext NovelParts.repo(url, it) }
        val o = whole.jsonObject
        // A Stremio add-on or a Nuvio list given here is one of those, not an empty list of extensions.
        // SkyStream's may name other lists of its own instead ("repos"): theirs are read, one step down.
        val inner = if (o["pluginLists"] !is JsonArray && o["repos"] is JsonArray && (o["packageName"] != null || o["id"] != null))
            o.strings("repos").map { r -> async { runCatching { json.parseToJsonElement(platform.fetch(r)).jsonObject.strings("pluginLists") }.getOrDefault(emptyList()) } }.awaitAll().flatten() else null
        if (o["pluginLists"] !is JsonArray && inner == null) throw when {
            o["resources"] is JsonArray && o["id"] != null -> Elsewhere(url, nuvio = false)
            o["scrapers"] is JsonArray -> Elsewhere(url, nuvio = true)
            else -> IllegalArgumentException("not a list")
        }
        val entries = (inner ?: o.strings("pluginLists")).map { list -> async { (json.parseToJsonElement(platform.fetch(list)) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } } }.awaitAll().flatten()
        // SkyStream's plugins (by packageName), or CloudStream's extensions (by internalName).
        val sky = SkyParts.isList(entries)
        val plugins = if (sky) entries.mapNotNull(SkyParts::plugin) else json.decodeFromJsonElement<List<PluginInfo>>(JsonArray(entries))
        Repo(url, o.str("name") ?: url, o.str("iconUrl"), plugins.distinctBy { it.internalName }, o.str("description")?.trim()?.takeIf { it.isNotEmpty() }, sky = sky)
    }
    /**
     * Whether a list named as Mihon's is Aidoku's (its sources, Rust made WebAssembly, aren't run here): by its address alone
     * where [quick], else by what it holds.
     */
    /** Aidoku's list at [address], where it is one. */
    private suspend fun aidokuList(address: String): Repo? {
        val (followed, text) = runCatching { platform.follow(address) }.getOrNull() ?: return null
        val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        return if (AidokuParts.isList(o)) AidokuParts.repo(if (temporary(followed) && address.startsWith("http")) address else followed, o!!) else null
    }
    /** The list at [from] as the manga host reads it, known here by [address]. */
    private suspend fun hostList(address: String, from: String): Repo = MangaParts.repo(address, mangaCall("index") { put("url", from) }.jsonObject, exact = from.substringBefore('?').endsWith(".pb"))
    /** A list of a kind StreamLah can't run, [message] saying which. */
    internal class Unrun(override val message: String) : Exception(message)
    /** A list as it is now, for Discover: read as adding it would, but not added. */
    internal suspend fun readList(address: String): Repo = fetchRepo(address)
    /** A list Discover read, added quietly where it isn't here yet: an extension of it is being installed. */
    internal fun keepRepo(r: Repo): Repo = saved.repos.firstOrNull { it.url.trimEnd('/') == r.url.trimEnd('/') || it.manga && r.manga && sameMangaList(it.url, r.url) } ?: r.also { change { s -> s.copy(repos = s.repos + r) } }
    /** What was given as a list of extensions is a Stremio add-on or a Nuvio list. */
    internal class Elsewhere(val url: String, val nuvio: Boolean) : Exception()
    /** Added where it belongs, and said so. */
    private suspend fun rehome(e: Elsewhere): Boolean {
        val took = if (e.nuvio) addNuvio(e.url).await() else addAddon(e.url).await()
        if (took) notice = if (e.nuvio) tr("That is a Nuvio list. It was added under Nuvio") else tr("That is a Stremio add-on. It was added under Stremio")
        return took
    }

    /** Whether it was taken. */
    fun addRepo(input: String, sky: Boolean = false) = scope.async { if (input.trim().startsWith("streamlah://", true) || parseLink(input)?.gives == Gives.Pack) { offer(input); true } else repoAt(input, sky) != null }

    /** Whether this device runs a list's extensions: manga (and Aniyomi's) only where it [Platform.reads], Aidoku's where it runs them too. */
    fun opensHere(kind: Kind) = when (kind) { Kind.Manga, Kind.Aniyomi, Kind.Kotatsu -> platform.reads; Kind.Aidoku -> platform.reads && platform.runsAidoku; else -> true }
    /** What of a shared set is here already, by its key ([Pack.keys]): lists and playlists added, extensions and sources installed, add-ons and Nuvio lists added. */
    fun packHas(p: Pack): Set<String> = buildSet {
        for (l in p.lists) { val r = saved.repos.firstOrNull { it.url == l.url } ?: continue; add(packListKey(l.url)); val mine = installedOf(r).map { it.info.internalName }; l.plugins.filter { it.id in mine }.forEach { add(packExtensionKey(l.url, it.id)) } }
        for (l in p.music) { if (saved.musicLists.none { it.url == l.url }) continue; add(packMusicKey(l.url)); l.plugins.filter { x -> saved.musicPlugins.any { it.list == l.url && it.info.id == x.id } }.forEach { add(packMusicSourceKey(l.url, it.id)) } }
        p.addons.filter { a -> saved.addons.any { it.base == addonBase(a.url) } }.forEach { add(packAddonKey(it.url)) }
        p.nuvio.filter { n -> saved.nuvio.any { it.url == n.url } }.forEach { add(packNuvioKey(it.url)) }
        p.live.filter { t -> saved.playlists.any { it.url == t.url } }.forEach { add(packLiveKey(it.url)) }
        p.websites.filter { websites.has(it.url, it.site?.tvBox ?: false) }.forEach { add(packSiteKey(it.url)) }
    }
    /** The categories each thing of the set [p], this person's own, shows in ([Prefs.mediaOf]), by its key: to share only Shorts, or only Audiobooks. */
    fun packMedia(p: Pack): Map<String, Set<Media>> = buildMap {
        for (r in saved.repos) for (i in installedOf(r)) put(packExtensionKey(r.url, i.info.internalName), i.sources.flatMapTo(LinkedHashSet()) { prefs.mediaOf(it) }.ifEmpty { listed(i, kindOfList(r)) })
        for (l in p.music) for (x in l.plugins) put(packMusicSourceKey(l.url, x.id), setOf(Media.Music))
        for (a in saved.addons) if (rowsOf(a).isNotEmpty()) put(packAddonKey(a.base + "/manifest.json"), prefs.mediaOf(addonSource(a)))
        val sites = library.sources() + library.offSources()
        for (s in saved.servers) if (s.kind == ServerKind.Website) sites.firstOrNull { it.server == s.id }?.let { put(packSiteKey(s.address), prefs.mediaOf(it)) }
    }
    /** Where an extension whose sources aren't known here (turned off before it ever ran) goes by what its list says; none where it doesn't say. */
    private fun listed(i: Installed, kind: Kind): Set<Media> = when (kind) {
        Kind.Manga, Kind.Kotatsu, Kind.Aidoku -> setOf(Media.Manga); Kind.Novels -> setOf(Media.Novels); Kind.Aniyomi -> setOf(Media.Anime)
        Kind.CloudStream, Kind.SkyStream -> if (i.info.tvTypes.isNullOrEmpty()) emptySet() else Source(i.info.name, i.key, types = i.info.tvTypes).mediaDefault()
        else -> emptySet()
    }
    /** Where the person put the sources of [p] themselves, to go with it ([Pack.placed]). */
    fun packPlaced(p: Pack): Map<String, List<String>> {
        val its = saved.repos.flatMap { r -> val l = p.lists.firstOrNull { it.url == r.url }; installedOf(r).filter { i -> l?.plugins?.any { it.id == i.info.internalName } == true }.flatMap { it.sources } } +
            saved.addons.filter { a -> p.addons.any { it.url == a.base + "/manifest.json" } && rowsOf(a).isNotEmpty() }.map(::addonSource) +
            (library.sources() + library.offSources()).filter { s -> saved.servers.any { it.id == s.server && it.kind == ServerKind.Website && p.websites.any { w -> w.url == it.address } } }
        return its.mapNotNull { s -> prefs.placed[s.id]?.let { s.id to it } }.toMap()
    }
    /** The settings as they were before a shared set's were taken ([takePack]), to have them back ([putSetupBack]): the profile they are of, and the lines taken. */
    class SetupBack(val profile: String, val code: String?, val was: Prefs, val lines: List<SetupLine>)
    var setupBack by mutableStateOf<SetupBack?>(null); private set
    fun putSetupBack() {
        val b = setupBack ?: return; setupBack = null
        if (b.profile == saved.profile) setPrefs { withoutSetup(it, b.was, b.lines) }
    }
    /**
     * Adds what was chosen of a shared set ([Pack.chosen]): its lists, then their extensions several at once, its add-ons, Nuvio
     * lists, music sources, playlists and websites; what is here already is left as it is. Its settings are the profile in use's
     * from then on ([withSetup]), and its sources are where the other had put them. Says what came of it.
     */
    suspend fun takePack(p: Pack): String {
        var lists = 0; var things = 0; var sites = 0; var failed = 0
        val todo = ArrayList<Pair<Repo, PluginInfo>>()
        for (l in p.lists) {
            val kind = Kind.entries.firstOrNull { it.name == l.kind } ?: Kind.CloudStream
            if (!opensHere(kind)) continue
            notice = tr("Adding {1}", l.name.ifBlank { l.url }).also { doing = it }
            val had = saved.repos.firstOrNull { it.url == l.url }
            val repo = had ?: runCatching { repoAt(l.url) }.getOrNull()
            if (repo == null) { failed++; continue }
            if (had == null) lists++
            val want = named(repo.plugins, Link(Gives.List, "", l.plugins.map { it.id })) + named(repo.plugins, Link(Gives.List, "", l.plugins.map { it.name }))
            failed += l.plugins.count { x -> want.none { it.internalName == x.id || it.name == x.name } }
            todo += want.distinctBy { it.internalName }.filter { it.status != 0 && installed(repo, it) == null }.map { repo to it }
        }
        if (todo.isNotEmpty()) installAll(todo)
        val got = todo.count { (r, i) -> installed(r, i) != null }; things += got; failed += todo.size - got
        for (a in p.addons) if (saved.addons.none { it.base == addonBase(a.url) }) { notice = tr("Adding {1}", a.name.ifBlank { a.url }).also { doing = it }; if (addAddon(a.url).await()) things++ else failed++ }
        for (n in p.nuvio) if (saved.nuvio.none { it.url == n.url }) { notice = tr("Adding {1}", n.name.ifBlank { n.url }).also { doing = it }; if (addNuvio(n.url).await()) lists++ else failed++ }
        for (m in p.music) {
            notice = tr("Adding {1}", m.name.ifBlank { m.url }).also { doing = it }
            if (saved.musicLists.none { it.url == m.url }) { if (music.addList(m.url) != null) { failed++; continue }; lists++ }
            val list = saved.musicLists.lastOrNull { it.url == m.url } ?: saved.musicLists.lastOrNull { it.url in listAddresses(m.url) } ?: continue
            for (x in m.plugins) { val info = list.sources.firstOrNull { it.id == x.id } ?: run { failed++; null } ?: continue
                if (music.pluginOf(list, info) == null) { if (runCatching { music.install(info, list, quiet = true) }.isSuccess) things++ else failed++ } }
        }
        for (t in p.live) if (saved.playlists.none { it.url == t.url }) { notice = tr("Adding {1}", t.name.ifBlank { t.url }).also { doing = it }; val before = saved.playlists.size; live.add(t.url, t.name.ifBlank { null }); if (saved.playlists.size > before) lists++ else failed++ }
        // Websites only where pages can be read; left as they are elsewhere, as lists this device can't run are.
        if (websites.can) for (w in p.websites) if (!websites.has(w.url, w.site?.tvBox ?: false)) { notice = tr("Adding {1}", w.name.ifBlank { w.url }).also { doing = it }; if (websites.take(w)) sites++ else failed++ }
        doing = null; notice = null
        // Where the other put them; one put somewhere here already stays there.
        val placed = p.placed.filterKeys { it !in prefs.placed }.mapValues { (_, m) -> m.filter { Media.of(it) != null } }
        if (placed.isNotEmpty()) setPrefs { it.copy(placed = it.placed + placed) }
        if (p.setup.isNotEmpty()) { setupBack = SetupBack(saved.profile, p.code, prefs, p.setup); setPrefs { withSetup(it, p.settings) } }
        if (lists + things + sites > 0) { takeStanding(); showHome() }
        val parts = listOfNotNull(lists.takeIf { it > 0 }?.let { counted(it, "list") }, things.takeIf { it > 0 }?.let { counted(it, "extension") }, sites.takeIf { it > 0 }?.let { counted(it, "website") }, p.setupSays)
        val said = when (parts.size) { 0 -> null; 1 -> tr("Added {1}", parts[0]); else -> tr("Added {1} and {2}", parts.dropLast(1).joinToString(listComma()), parts.last()) }
        return listOfNotNull(said ?: if (failed == 0) tr("They are already here") else null, if (failed > 0) tr("{1} of them couldn't be added", failed) else null).joinToString(". ")
    }
    /** Takes a link up: it is asked about first, as what it brings is code. */
    fun offer(link: String, name: String? = null) {
        val l = parseLink(link)
        if (l != null) offered = l
        else if (isPlayable(link)) opening = playDirect(this, link.trim(), name)
        else notice = tr("That link isn't one Streamlah knows")
    }
    /** A link tapped in another app, Streamlah being the device's browser: what it brings or plays, else its page in the Browser. */
    fun visit(link: String) {
        val l = parseLink(link); val path = link.substringBefore('?').substringBefore('#').lowercase()
        if (l != null) offered = l
        // ".ts" is a page of code as often as a video, and ".iso" a download.
        else if (isPlayable(link) && listOf(".ts", ".iso", ".vob").none { path.endsWith(it) }) opening = playDirect(this, link.trim(), null)
        else openingPage = link.trim()
    }
    /** A page to be shown in the Browser, and a song to be played in Music, handed over by another app ([OpenedHere]). */
    var openingPage by mutableStateOf<String?>(null)
    var openingSong by mutableStateOf<Song?>(null)
    /** To be played at once, handed over by another app. */
    var opening by mutableStateOf<Screen?>(null)
    fun accept(l: Link) = scope.launch {
        offered = null
        when (l.gives) { Gives.Pack, Gives.Title, Gives.Playlist, Gives.Fill -> {}
            // Settings alone: kept, and used at once.
            Gives.Sound -> ToneCode.sound(l.address)?.let { s -> music.tones.run { use(sounds.firstOrNull { it.sameAs(s) && it.name == s.name } ?: save(s.name, s)) }; notice = tr("Songs play with it now. It is in Sound, under Mine") }
            Gives.Look -> ToneCode.look(l.address)?.let { s -> music.tones.run { looks.firstOrNull { it.sameAs(s) && it.name == s.name }?.let { look(it.id) } ?: save(s) }; notice = tr("The player looks like this now") }
            Gives.Party -> party.join(l.address, profile.name, profile.avatar)?.let { notice = it }
            Gives.Sync -> notice = if (sync.on) tr("This device syncs already") else sync.join(l.address)
            Gives.Remote -> notice = if (!platform.mobile) tr("Open this link on a phone") else remote.add(l.address, l.plugins.firstOrNull()) ?: tr("Added. Play on is beside Play on a title's page")
            Gives.Friend -> notice = friends.byCode(l.address).let { (f, e) -> e ?: friends.request(f!!) ?: tr("Friend request sent") }
            Gives.Pair -> notice = if (!sync.on) tr("Start syncing here first") else if (sync.approve(l.address)) tr("Added. It syncs in a moment") else tr("That PIN wasn't found, or is over"); Gives.Addon -> addAddon(l.address); Gives.Nuvio -> addNuvio(l.address); Gives.Music -> music.accept(l); Gives.List -> {
            val repo = repoAt(l.address) ?: return@launch
            if (l.plugins.isEmpty()) return@launch
            val asked = named(repo.plugins, l)
            val missing = if (l.all) emptyList() else l.plugins.filter { n -> asked.none { named(listOf(it), Link(Gives.List, "", listOf(n))).isNotEmpty() } }
            // One marked NSFW only inside a private space, as Discover offers it: a link followed outside one doesn't put it in the profile.
            val held = if (adult) emptyList() else asked.filter { it.forAdults }
            val want = asked - held.toSet()
            val todo = want.filter { installed(repo, it) == null }
            for ((i, p) in todo.withIndex()) { if (todo.size > 1) notice = tr("Installing {1}, {2} of {3}", p.name, i + 1, todo.size).also { doing = it }; toggleInstall(p, repo).join() }
            val got = todo.count { installed(repo, it) != null }
            notice = when {
                missing.isNotEmpty() -> tr("{1} has no extension called {2}", repo.name, missing.joinToString(", "))
                held.isNotEmpty() && todo.isEmpty() -> tr("{1} is NSFW, so it isn't installed here", held.joinToString(", ") { it.name })
                got < todo.size -> if (todo.size == 1) tr("{1} could not be installed", todo[0].name) else tr("{1} of {2} installed", got, todo.size)
                todo.isEmpty() -> if (want.size == 1) tr("{1} is already installed", want[0].name) else tr("They are already installed")
                else -> if (got == 1) tr("{1} is installed", todo[0].name) else tr("{1} extensions installed", got)
            }
        } }
    }
    internal val ownCodes = mapOf(
        "csasian" to "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json",
        "aiolist" to "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/directory.json",
    )
    /**
     * Where [address], the short link of one of [ownCodes], leads without asking the short link's server: a network or Private DNS
     * may block cutt.ly by name (ControlD's free filter answers 0.0.0.0), and then AIOlist's Discover found nothing (Discord, 2026-12-21).
     */
    internal fun ownCodeAddress(address: String): String? =
        address.takeIf { it.startsWith("https://cutt.ly/") }?.let { ownCodes[it.removePrefix("https://cutt.ly/").lowercase()] }
    /** What [address] gives; where it is the short link of one of [ownCodes] and it can't be had, what its own address gives. */
    internal suspend fun fetchOrOwn(address: String): String = try { platform.fetch(address) } catch (e: CancellationException) { throw e } catch (t: Throwable) {
        val own = ownCodeAddress(address) ?: throw t
        try { platform.fetch(own) } catch (again: Exception) { if (again is CancellationException) throw again; throw t }
    }
    /** Where short codes can't be looked up here, as this network's DNS blocks their server ([places]' first) by name: what to do. */
    internal suspend fun shortsBlocked(places: List<String>): String? {
        val host = places.firstOrNull { it.startsWith("https://cutt.ly/") || it.startsWith("https://py.md/") }?.substringAfter("://")?.substringBefore('/') ?: return null
        if (netPrefs.dns != Resolver.Off || platform.knownHere(host) != false) return null
        return tr("This network or its Private DNS blocks {1}, where codes are looked up. Turn on Secure DNS in Settings, or paste the address instead", host)
    }
    private fun host(u: String) = u.substringAfter("://").substringBefore('/')
    // Lists an extension adds (a "mega repository" adds tens at once): one after another, those already here left out.
    private val handed = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val taking = scope.launch {
        var added = 0
        for (u in handed) {
            if (saved.repos.none { it.url == u || it.url.trimEnd('/') == u.trimEnd('/') }) {
                while (busy["repo"] == true) delay(300)
                // Counted only when it is new: one here under another address is refreshed, not added twice.
                val before = saved.repos.size; runCatching { repoAt(u) }; if (saved.repos.size > before) added++
            }
            if (handed.isEmpty && added > 0) { notice = tr("{1} added", counted(added, "list")); added = 0 }
        }
    }
    /**
     * Where [input] may be read ([listAddresses]); a list the manga host reads that is here already, at the address it is here
     * by first: many have an index.pb beside their index.min.json now, and would be added a second time.
     */
    internal fun placesOf(input: String, sky: Boolean = false): List<String> {
        val all = listAddresses(input, sky)
        val here = saved.repos.firstOrNull { r -> r.manga && all.any { isMangaList(it) && sameMangaList(it, r.url) } }?.url ?: return all
        return (listOf(here) + all).distinct()
    }
    private suspend fun repoAt(input: String, sky: Boolean = false): Repo? {
        val places = placesOf(input, sky)
        if (places.isEmpty() || busy["repo"] == true) return null
        KotatsuParts.unopened(input)?.let { notice = KotatsuParts.unopenedWhy(it && opensHere(Kind.Kotatsu)).joinToString(" "); return null }
        busy["repo"] = true
        try {
            // An index.min.json may be Aidoku's (Mihon's has an index.pb beside it, asked first): read as Aidoku's where it is.
            var repo: Repo? = places.firstOrNull { it.endsWith("/index.min.json") }?.let { aidokuList(it) }; var unreached = false; var full = false; var waits = 0; var last: Pair<String, Throwable>? = null
            // The one shown as an example is found without its short link where that can't be asked.
            val sure = ownCodes[input.trim().lowercase()]
            for (p in places) {
                if (repo != null) break
                var go = 0
                // Short links are sometimes slow to answer: once more before giving up.
                while (go++ < 4) {
                    val why = try { repo = fetchRepo(p); null } catch (e: CancellationException) { throw e } catch (t: Throwable) { t }
                    if (why == null) break
                    last = p to why
                    if (why is Elsewhere) { busy.remove("repo"); rehome(why); return null }
                    if (why is Unrun) { busy.remove("repo"); notice = why.message; return null }
                    // Turned away after many lookups from one home, which is not the same as no such code.
                    full = why.message == "HTTP 429"
                    val line = !full && why !is IllegalArgumentException && why.message?.startsWith("HTTP ") != true
                    unreached = line
                    if ((full || line) && sure != null) break
                    if (full && waits < 3) { val s = listOf(8, 15, 25)[waits++]; notice = tr("{1} is busy. Trying again in {2} seconds", host(p), s); delay(s * 1000L); go--; continue }
                    if (!line) break
                }
                if (repo != null || full) break
            }
            if (repo == null && sure != null) repo = try { fetchRepo(sure) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            val r = repo
            if (r == null) notice = if (!full && unreached) shortsBlocked(places) ?: tr("{1} didn't answer. Try again in a moment", host(places[0])) else if (full) tr("{1} is busy. Try again in a minute", host(places[0])) else if (unreached) tr("{1} didn't answer. Try again in a moment", host(places[0])) else if (places[0].startsWith("https://cutt.ly/") || places[0].startsWith("https://py.md/")) tr("No list by the code “{1}”", input.trim()) else last?.let { (p, t) -> goneWhy(p, t) } ?: tr("That link is not a list of extensions")
            else {
                val had = saved.repos.any { it.url == r.url }
                change { s -> s.copy(repos = if (had) s.repos.map { if (it.url == r.url && !leftBehind(it, r)) r else it } else s.repos + r) }
                notice = if (had) tr("{1} is already here. Refreshed", r.name) else tr("{1} added, {2}", r.name, if (r.kotatsu) counted(r.plugins.size, "source") else counted(r.plugins.size, "extension"))
            }
            return r
        } finally { busy.remove("repo") }
    }

    /** Extensions of [repo] that are installed; ones from before lists were kept apart count for the first that has them. */
    fun installedOf(repo: Repo): List<Installed> = extensionIndex().of(repo.url)
    /** Kept while neither what is installed nor the lists change; read through [saved], so what is drawn from it is drawn anew as they do. */
    internal fun extensionIndex(): ExtensionIndex {
        val s = saved
        return indexed?.takeIf { it.installed === s.installed && it.repos === s.repos } ?: ExtensionIndex(s.installed, s.repos).also { indexed = it }
    }
    @kotlin.concurrent.Volatile private var indexed: ExtensionIndex? = null
    fun installed(repo: Repo, info: PluginInfo) = installedOf(repo).firstOrNull { it.info.internalName == info.internalName }
    fun newer(i: Installed, repo: Repo): PluginInfo? = extensionIndex().newer(i, repo)
    val updates get() = extensionIndex().updates

    /**
     * A list saved, before [fetchRepo] kept the address given, at the signed download it led to (a GitHub release's file),
     * beside the same list at its own address, as the owner's "CS Asian (test builds)" was: each extension installed from both
     * said "Added twice", their lists named alike. The signed one stops working within minutes, so it goes: its extensions
     * are the real list's, and one installed from both is kept once, the one My list, what was watched or Home names (the
     * older, from the signed one, where neither or both are). Synced as any removal.
     */
    internal suspend fun mendSignedLists() {
        val pairs = saved.repos.filter { temporary(it.url) }.mapNotNull { old -> saved.repos.firstOrNull { it.name == old.name && !temporary(it.url) }?.let { old to it } }
        for ((old, real) in pairs) {
            for (i in saved.installed.filter { it.repo == old.url }) {
                val twin = saved.installed.firstOrNull { it.repo == real.url && it.info.internalName == i.info.internalName }
                val named = { x: Installed -> x.sources.any { src -> src.id == saved.currentSource || saved.library.any { it.source == src.id } || saved.history.any { it.title.source == src.id } } }
                val drop = if (twin == null) null else if (named(twin) && !named(i)) i else twin
                if (drop != null) remove(drop)
                if (drop != i) change { s -> s.copy(installed = s.installed.map { if (it.key == i.key) it.copy(repo = real.url) else it }) }
            }
            change { s -> s.copy(repos = s.repos.filter { it.url != old.url }) }
        }
    }

    fun removeRepo(repo: Repo, itsExtensions: Boolean) = scope.launch {
        if (itsExtensions) for (i in installedOf(repo)) remove(i)
        change { s -> s.copy(repos = s.repos.filter { it.url != repo.url }) }
        showHome()
    }

    // What extensions show by themselves
    private val wordsOfSupport = Regex("buy ?me ?a ?coffee|ko-?fi|patreon|paypal|donat|sponsor|support (us|me|the|this|my)|赞助|贊助|支持|打赏", RegexOption.IGNORE_CASE)
    /** CS Asian's word about support: when and how often is its extensions' own choice. Every other extension's notes, support or not, wait in its menu (Support) and never pop up. Others' support pop-ups were turned off on 2026-12-11 and may come back: drop `ofCsAsian(words) &&` to bring them back. */
    val noteDue get() = platform.notes.entries.firstOrNull { (path, words) -> ofCsAsian(words) && wordsOfSupport.containsMatchIn(words) && platform.own?.seen?.contains(path) != true }?.key
    /** CS Asian's card, drawn here. */
    var card by mutableStateOf(false)
    fun showNote(path: String) {
        val own = platform.own
        if (own == null) return platform.showNotes(path)
        val words = platform.notes[path].orEmpty(); own.seen += path
        // Every one of its extensions brings the same word.
        if (ofCsAsian(words)) { own.seen += platform.notes.filter { ofCsAsian(it.value) }.keys; card = true } else platform.showNotes(path)
    }
    /** Where the maker of [repo] takes tips, as its extensions say. */
    fun tipOf(repo: Repo) = installedOf(repo).firstNotNullOfOrNull { it.tip?.ifEmpty { null } }
    /** The maker's own card, with whatever it tells; false where there is none to ask for. */
    suspend fun showSupport(repo: Repo): Boolean {
        if (platform.own != null && tipOf(repo)?.let(::ofCsAsian) == true) { card = true; return true }
        val mine = installedOf(repo).filter { !it.tip.isNullOrEmpty() }
        mine.firstOrNull { it.path in platform.notes }?.let { platform.showNotes(it.path); return true }
        val i = mine.firstOrNull { it.path in loaded } ?: mine.firstOrNull() ?: return false
        if (i.path !in loaded) try { call("loadPlugin") { put("path", i.path); put("url", i.info.url) }; loaded.add(i.path) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        return platform.showSupport(i.path)
    }
    /** Extensions from before tips were looked for. */
    suspend fun findTips() {
        // Found all, then kept in one change: one change for each made sync work out every extension's entry again each time
        // (290 of them, 290 times: a Mi Box 4's screen held 2.7 s).
        val found = saved.installed.filter { it.tip == null }.map { (it.key to it.path) to platform.tip(it.path) }.toMap()
        if (found.isNotEmpty()) change { s -> s.copy(installed = s.installed.map { i -> found[i.key to i.path]?.let { t -> if (i.tip == null) i.copy(tip = t) else i } ?: i }) }
    }
    /** An extension's own settings; it starts anew once they close, so that they apply. What the person changed there syncs. */
    fun openSettings(i: Installed) = scope.launch {
        val inSpace = space != null
        val before = if (sync.on || inSpace) platform.extensionPrefs() else null
        try {
            if (i.path !in loaded) { call("loadPlugin") { put("path", i.path); put("url", i.info.url) }; loaded.add(i.path) }
            platform.onSettingsClosed = { path -> if (path == i.path) {
                platform.onSettingsClosed = null
                // In a private space, the stores it changed are kept in it (and out of the engine when it locks), never synced as the profile's.
                if (before != null) scope.launch { platform.extensionPrefs()?.let { after ->
                    if (inSpace) { if (space != null) { for (st in before.keys + after.keys) if (before[st] != after[st]) spaceSettings[st] = after[st].orEmpty(); keepSpace() } }
                    else sync.settings(settingsChanged(i.info.internalName, before, after)) } }
                scope.launch { runCatching { takeSources(i, call("reloadPlugin") { put("path", i.path); put("url", i.info.url) }) }; anew(i); if (i.sources.any { it.id == current?.id }) showHome() }
            } }
            call("openSettings") { put("path", i.path) }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            platform.onSettingsClosed = null
            // Elsewhere only Android's classic screens are drawn: those made with Compose (StreamPlay's) can't open.
            // Android shows them all; a computer those made with Compose too (what fails there shows nothing). Elsewhere, where they do open.
            notice = if (platform.androidHost || platform.hasWindow) tr("{1} showed no settings", i.info.name) else tr("{1}'s settings don't open on this device yet. They open in Streamlah on Android, Mac and Windows.", i.info.name)
        }
    }

    private suspend fun unload(i: Installed) {
        if (loaded.remove(i.path)) runCatching { if (isManga(i)) mangaCall("unload") { put("path", i.path) } else call("unloadPlugin") { put("path", i.path) } }
    }

    /**
     * What was found with [i] as it was is looked for anew: its titles' details and the links its episodes last played with
     * (an updated extension, or one whose settings changed, may find others; an old link could still open but play badly).
     */
    private fun anew(i: Installed, updated: Boolean = false) {
        known.keys.removeAll { k -> i.sources.any { k.startsWith(it.id + "|") } }
        lastLinks.forgetSources(i.sources.map { it.id }, updated)
        atHome.keys.filter { k -> i.sources.any { k.startsWith(it.id + "|") } }.forEach { atHome.remove(it)?.job?.cancel() }
    }

    private suspend fun remove(i: Installed, quiet: Boolean = false) {
        val were = sources.filter { it.plugin == i.key }.map { it.id }
        unload(i)
        anew(i)
        // A Kotatsu plugin's file stays while another of its sources is here.
        if (saved.installed.none { it.path == i.path && it.key != i.key } && !usedElsewhere(i.path)) platform.delete(i.path)
        change(quiet) { s -> s.copy(installed = s.installed.filter { it.key != i.key }) }
        dropHomeRows(were)
    }

    fun forgetExtension(i: Installed) = scope.launch { remove(i); showHome() }
    /**
     * Taken out at once, as asked (not asked about first); the notice it leaves installs it again from its list, its settings
     * as they were (they stay when it goes). One whose list is gone can't come back, so it goes as before.
     */
    fun removeExtension(i: Installed) = scope.launch {
        val from = saved.repos.firstNotNullOfOrNull { r -> r.plugins.firstOrNull { p -> installed(r, p)?.key == i.key }?.let { it to r } }
        if (from == null) { forgetExtension(i).join(); return@launch }
        val (info, repo) = from
        toggleInstall(info, repo).join()
        if (installed(repo, info) == null) tell(tr("{1} removed. Tap to put it back", info.name)) { toggleInstall(info, repo) }
    }

    /**
     * An extension's file made ready, one at a time: those the engine or the manga host loads, and apart from them those run
     * as scripts here, so that one waiting on the engine doesn't hold up a novel's or a Mangayomi source's install.
     */
    private val loading = Mutex()
    private val loadingScripts = Mutex()
    /** A list of CloudStream's extensions (.cs3), loaded by its engine. */
    private fun cloudStream(repo: Repo) = !repo.manga && !repo.sky && !repo.novel && !repo.myo && !repo.vega && !repo.yorin && !repo.aidoku && !repo.sora
    /**
     * [known]: its sources as another device found them (sync), with whether it has settings: the file is only fetched, not loaded,
     * and the engine loads it when a source of its is first used ([load]), naming its sources anew then.
     * [gently]: one of many updates nobody waits for; where its code is converted (computers and iPhone), that is done on a thread
     * that leaves the device to what else it does, others installing meanwhile. [was]: lets go of the one it takes the place of, once this is ready.
     */
    private suspend fun fetchPlugin(info: PluginInfo, repo: Repo, key: String, known: List<Source>? = null, settings: Boolean = false, gently: Boolean = false, was: suspend () -> Unit = {}): Installed {
        // Lists may share names: each list's file is its own.
        // Aniyomi's come only as .apk, which the host makes JVM classes of there.
        val jar = repo.manga && !info.anime && platform.readsJars
        // A Mangayomi extension in Dart can't be run here.
        if (info.dart) throw EngineError(tr("{1} is written in Dart, which Streamlah can't run", info.name))
        val ext = if (repo.aidoku) ".aix" else if (jar || info.kotatsu) ".jar" else if (repo.manga) ".apk" else if (repo.sky) ".sky" else if (repo.novel || repo.myo || repo.yorin || repo.sora) ".js" else if (repo.vega) ".vega" else ".cs3"
        // In a private space, a name that says nothing of what it is (its file is sealed when the space locks).
        // A Kotatsu plugin's sources share its one file, fetched once for each build of it.
        val file = if (space != null) hiddenPluginName(ext) else if (info.kotatsu) KotatsuParts.fileOf(repo.url, info.version) else (info.internalName + "-" + repo.url.hashCode().toUInt().toString(16) + "-" + info.version).filter { it.isLetterOrDigit() || it in "_-" } + ext
        // Fetched while others are (sync installs several at once); made ready one at a time, as the engine and hosts take one.
        noteExtension("Installing ${info.name} ${info.version} (${info.internalName}) from ${repo.url}")
        try {
            // A Vega provider's is a folder: its posts.js first, the rest beside it then ([VegaPlugins.bundle]).
            val path = if (info.kotatsu && space == null) kotatsuFile(file, info.url) else platform.download(if (jar) info.jar ?: throw EngineError(tr("{1} isn't made for this device", info.name)) else if (repo.vega) "${info.url}/posts.js?v=${info.version}" else info.url, file)
            if (known != null && cloudStream(repo)) return Installed(info, path, known, repo.url, key, settings).also { sealNow(path); noteExtension("Installed ${info.name}: ${it.sources.size} sources, as another device found them") }
            // Given a few minutes (an iPhone converts an extension's code first): one that never answered held every install after it until the app started again.
            val inEngine = repo.manga || cloudStream(repo)
            if (gently && platform.converts && cloudStream(repo)) try { withTimeout(GENTLE_MS) { callOnce("convertPlugin") { put("path", path) } } }
                catch (_: TimeoutCancellationException) {} catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            was()
            val made = (if (inEngine) loading else loadingScripts).withLock {
                try { withTimeout(LOAD_MS) { ready(info, repo, key, path) } }
                catch (e: TimeoutCancellationException) { throw EngineError(tr("{1} took too long to install. Try again", info.name)) }
            }
            // Where the engine has little memory (an iPhone's), it is let go once its sources are named, and loaded when first used, as after a restart:
            // every extension installed in a run stayed loaded, and the last ones ran short of memory converting.
            // So too where more are installed than the device holds well ([crowded]): a TV box of 2 GB updating many of its 251
            // at every start filled what Android gives the app on Home and restarted itself. Elsewhere they stay, as before.
            if (inEngine && (!platform.keepsInstalled || crowded)) unload(made)
            sealNow(path)
            return made.also { noteExtension("Installed ${info.name}: ${it.sources.size} sources") }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { noteExtension("${info.name} wasn't installed: ${t.message ?: t::class.simpleName}"); throw t }
    }
    /** A Kotatsu plugin's file, by its name: fetched once, its other sources taking the same (several of them may be installed at once). */
    private val kotatsuFetched = HashMap<String, String>()
    private val kotatsuFetching = Mutex()
    private suspend fun kotatsuFile(file: String, url: String): String = kotatsuFetching.withLock {
        // Not one taken away since (its last source removed).
        kotatsuFetched[file]?.takeIf { platform.fileThere(it) }?.let { return@withLock it }
        val here = saved.installed.firstOrNull { it.info.kotatsu && it.path.substringAfterLast('/').substringAfterLast('\\') == file }?.path?.takeIf { platform.fileThere(it) }
        (here ?: platform.download(url, file)).also { kotatsuFetched[file] = it }
    }
    /** Where a Kotatsu plugin is at [input]: its .jar's address, or its GitHub repository's, whose latest release's .jar is meant. */
    suspend fun kotatsuAddress(input: String): String {
        val gh = KotatsuParts.repository(input) ?: return input
        val asset = runCatching { KotatsuParts.latestJar(json.parseToJsonElement(platform.fetch("https://api.github.com/repos/${gh.first}/${gh.second}/releases/latest"))) }.getOrNull()
        return if (asset != null) "https://github.com/${gh.first}/${gh.second}/releases/latest/download/$asset" else input
    }

    /** Makes ready an extension's file just fetched: run once, or loaded into its engine, and its sources named. */
    private suspend fun ready(info: PluginInfo, repo: Repo, key: String, path: String): Installed {
        if (repo.vega) {
            // Run once before it is kept: a folder that isn't a provider goes now, not at its first page.
            val about = try { vega.bundle(info, path); vega.call(Installed(info, path, emptyList(), repo.url, key), "about", JsonArray(emptyList()), 30_000) as? JsonObject } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (about == null) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, listOf(VegaParts.source(info, key)), repo.url, key, (about["settings"] as? JsonPrimitive)?.booleanOrNull == true, "")
        }
        if (repo.aidoku) {
            myo.forget(path)
            // Run once before it is kept: one that doesn't start here goes now, not at its first page.
            val made = Installed(info, path, listOf(AidokuParts.source(info, key)), repo.url, key)
            val about = try { myo.aidoku.about(made) } catch (e: CancellationException) { throw e } catch (t: Throwable) { noteExtension("${info.name}: ${t.message}"); null }
            if (about == null) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return made.copy(hasSettings = (about["settings"] as? JsonPrimitive)?.booleanOrNull == true, tip = "")
        }
        if (repo.sora) {
            myo.forget(path)
            // Made ready for QuickJS as Vega's are (a regular expression inside a template's ${…}), and without a byte order mark at its start.
            platform.readBytes(path)?.decodeToString()?.let { code ->
                val plain = code.removePrefix("\uFEFF")
                val ready = vega.tidy(JsonObject(mapOf("s" to JsonPrimitive(plain))))?.get("s")?.jsonPrimitive?.contentOrNull ?: plain
                if (ready != code) platform.writeBytes(path, ready.encodeToByteArray())
            }
            // Run once before it is kept: a script that isn't a module (its functions missing) goes now, not at its first search.
            val about = try { myo.about(path, info) } catch (e: CancellationException) { throw e } catch (t: Throwable) { noteExtension("${info.name}: ${t.message}"); null }
            if (about == null) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, listOf(SoraParts.source(info, key)), repo.url, key, false, "")
        }
        if (repo.yorin) {
            myo.forget(path)
            // As Yorin's app does: a file that isn't the one its list names is refused.
            val sha = YorinParts.shaOf(info)
            if (sha != null && platform.readBytes(path)?.let(::sha256Hex) != sha) { platform.delete(path); throw EngineError(tr("{1} isn't what its list says it is", info.name)) }
            val about = try { myo.about(path, info) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            val sources = about?.let { YorinParts.sources(info, key, it, reads) }.orEmpty()
            if (sources.isEmpty()) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, sources, repo.url, key, (about?.get("settings") as? JsonPrimitive)?.booleanOrNull == true, "")
        }
        if (repo.myo) {
            myo.forget(path)
            // Run once before it is kept: a file that isn't an extension goes now, not at its first page.
            val about = try { myo.about(path, info) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (about == null) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, listOf(MangayomiParts.source(info, key, about)), repo.url, key, (about["settings"] as? JsonPrimitive)?.booleanOrNull == true, "")
        }
        if (repo.novel) {
            novels.forget(path)
            // Run once before it is kept: a file that isn't a plugin goes now, not at its first page.
            val works = try { novels.about(path, info.internalName)["id"] != null } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            if (!works) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, listOf(NovelParts.source(info, key)), repo.url, key, false, "")
        }
        if (repo.sky) {
            sky.forget(path)
            val manifest = try { sky.manifestOf(path) } catch (e: CancellationException) { throw e } catch (t: Throwable) { platform.delete(path); throw t }
            // The plugin's own say on what it is; the list's where it says nothing.
            val named = manifest["packageName"]?.jsonPrimitive?.contentOrNull
            if (named != null && named != info.internalName) { platform.delete(path); throw EngineError(tr("{1} isn't what its list says it is", info.name)) }
            return Installed(info, path, listOf(SkyParts.source(info, key, manifest)), repo.url, key, false, "")
        }
        if (repo.manga) {
            // Of a Kotatsu plugin, only this one of its sources is named.
            val o = mangaCall("load") { put("path", path); if (info.kotatsu) putJsonArray("only") { add(info.internalName) } }.jsonObject.also { loaded.add(path) }
            val configurable = (o["sources"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("settings") as? JsonPrimitive)?.booleanOrNull == true }
            return Installed(info, path, MangaParts.sources(o, key, info.iconUrl, reads), repo.url, key, configurable, "")
        }
        val o = call("loadPlugin") { put("path", path); put("url", info.url) }.also { loaded.add(path) }
        return Installed(info, path, sourcesOf(o, info, key), repo.url, key, o.flag("hasSettings"), platform.tip(path), network = o.flag("network"))
    }

    /** The sources a CloudStream extension's loadPlugin or reloadPlugin answer names. */
    private fun sourcesOf(o: JsonObject, info: PluginInfo, key: String) = o.arr("providers").map { it.jsonObject }.mapNotNull { p ->
        Source(p.str("name") ?: return@mapNotNull null, key, p.str("lang"), (p["hasMainPage"] as? JsonPrimitive)?.booleanOrNull == true, p.strings("sections"), info.iconUrl?.replace("%size%", "128"), p.strings("types"),
            site = p.str("mainUrl")?.takeIf { it.startsWith("https://") || it.startsWith("http://") })
    }.distinctBy { it.id }
    /**
     * An extension's sources as it names them each time it starts, not only as it did when installed: one whose settings
     * add a source for each part turned on (PlayFy: "📺 News", "📺 Bangla") or change a source's sections has them once
     * it starts anew after its settings close, and at every start after.
     */
    private fun takeSources(i: Installed, o: JsonObject) {
        val had = saved.installed.firstOrNull { it.key == i.key && it.path == i.path } ?: return
        // What it says of itself each time: a settings screen, and whether it is the way out of every request (loaded as the app starts).
        val now = sourcesOf(o, i.info, i.key).ifEmpty { had.sources }
        val hasSettings = o.flag("hasSettings"); val network = o.flag("network")
        if (now != had.sources || hasSettings != had.hasSettings || network != had.network)
            change(quiet = true) { s -> s.copy(installed = s.installed.map { if (it.key == i.key && it.path == i.path) it.copy(sources = now, hasSettings = hasSettings, network = network) else it }) }
    }

    fun toggleInstall(info: PluginInfo, repo: Repo) = scope.launch {
        val id = repo.url + info.internalName
        if (busy[id] == true) return@launch
        busy[id] = true
        try {
            val had = installed(repo, info)
            if (had != null) remove(had)
            else {
                val made = fetchPlugin(info, repo, keyFor(info, repo))
                change { s -> s.copy(installed = s.installed + made) }
                takeStanding()
            }
            if (rows.isEmpty() || current?.id != saved.currentSource) showHome()
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { notice = t.message ?: tr("Could not install {1}", info.name) } finally { busy.remove(id) }
    }

    // Lists may share names: a second one is told apart by its list.
    /** [taken]: the keys given to those being installed beside it, not kept yet: each its own. */
    private fun keyFor(info: PluginInfo, repo: Repo, taken: MutableSet<String>? = null) =
        (if (saved.installed.none { it.key == info.internalName } && taken?.contains(info.internalName) != true) info.internalName else info.internalName + "~" + repo.url.hashCode().toUInt().toString(16)).also { taken?.add(it) }

    /** How far adding several has come: done, of how many; null when nothing is being added. */
    var adding by mutableStateOf<Pair<Int, Int>?>(null); private set
    /** Those of [these] that are not added yet and not marked down: what "Install all" would add. */
    fun toAdd(repo: Repo, these: List<PluginInfo>) = these.filter { it.status != 0 && installed(repo, it) == null }
    /** Adds them several at once, so one slow site doesn't hold up the rest; those that fail are left out and counted. */
    fun installAll(repo: Repo, these: List<PluginInfo>) = scope.launch {
        if (adding != null) return@launch
        val todo = toAdd(repo, these)
        if (todo.isEmpty()) return@launch
        var failed = 0
        adding = 0 to todo.size
        try {
            // Downloaded several at once, as sync does; made ready one at a time (fetchPlugin).
            val gate = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 3 else 6); val tally = Mutex(); var done = 0
            val keys = HashSet<String>()
            coroutineScope { for (info in todo) { val key = keyFor(info, repo, keys); launch {
                val id = repo.url + info.internalName
                if (busy[id] != true && installed(repo, info) == null) {
                    busy[id] = true
                    try { val made = gate.withPermit { fetchPlugin(info, repo, key) }; tally.withLock { change { s -> s.copy(installed = s.installed + made) } } }
                    catch (e: CancellationException) { throw e } catch (_: Throwable) { tally.withLock { failed++ } } finally { busy.remove(id) }
                }
                tally.withLock { done++; adding = done to todo.size }
            } } }
            takeStanding()
            if (rows.isEmpty() || current?.id != saved.currentSource) showHome()
            notice = if (failed == 0) tr("{1} added", counted(todo.size, "extension")) else tr("{1} added, {2} could not be", counted(todo.size - failed, "extension"), failed)
        } finally { adding = null }
    }
    /** Takes out those of [these] that are added. */
    fun removeAll(repo: Repo, these: List<PluginInfo>) = scope.launch {
        val gone = these.mapNotNull { installed(repo, it) }
        for (i in gone) remove(i)
        showHome(); notice = tr("{1} removed", counted(gone.size, "extension"))
    }

    /** [gently]: one of many, or nobody asked for it ([fetchPlugin]). */
    private suspend fun update(i: Installed, repo: Repo, gently: Boolean = false) {
        val info = newer(i, repo) ?: return
        val id = repo.url + info.internalName
        // Being updated already (a check by hand while the one at the start goes on).
        if (busy[id] == true) return
        busy[id] = true
        try {
            val made = fetchPlugin(info, repo, i.key, gently = gently, was = { unload(i) }).copy(prefs = i.prefs)
            change { s -> s.copy(installed = s.installed.map { if (it.key == i.key) made.copy(off = it.off) else it }) }
            sky.forget(i.path); novels.forget(i.path); vega.forget(i.path)
            if (made.path != i.path && saved.installed.none { it.path == i.path } && !usedElsewhere(i.path)) platform.delete(i.path)
            anew(i, updated = true)
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { notice = tr("{1} could not be updated", info.name) } finally { busy.remove(id) }
    }
    fun updateOne(i: Installed, repo: Repo) = scope.launch { update(i, repo) }
    fun updateAll(only: Repo? = null) = scope.launch { for (r in saved.repos.filter { only == null || it.url == only.url }) for (i in installedOf(r)) update(i, r, gently = true) }

    /**
     * Manga and anime extensions marked NSFW, or not, as their lists say now: one installed when its list had only the one mark for
     * both (AnimePahe, KissKH) stayed NSFW, out of sight outside a private space, until its next version.
     */
    private fun Saved.marked(): Saved {
        val now = installed.map { i -> listed(i, repos)?.takeIf { i.info.nsfw != it.nsfw || i.info.adultOnly != it.adultOnly }?.let { p -> i.copy(info = i.info.copy(nsfw = p.nsfw, adultOnly = p.adultOnly)) } ?: i }
        return if (now == installed) this else copy(installed = now)
    }
    /** What its list, of [repos], says of [i] now; null for one whose list isn't of manga or anime, or no longer has it. */
    private fun listed(i: Installed, repos: List<Repo>): PluginInfo? = repos.firstOrNull { it.url == i.repo && it.manga }?.plugins?.firstOrNull { it.internalName == i.info.internalName }

    /** The lists as they are now; a list that can't be reached keeps what it had. */
    fun refreshRepos(quiet: Boolean = false, brings: Boolean = true) = scope.launch {
        val here = space
        if (busy["refresh"] == true) return@launch
        busy["refresh"] = true
        try {
            val got = saved.repos.map { r -> async { r.url to try { fetchRepo(r.url) } catch (e: CancellationException) { throw e } catch (e: Elsewhere) { e } catch (_: Throwable) { null } } }.awaitAll()
            val fresh = got.mapNotNull { it.second as? Repo }.associateBy { it.url }
            // Taken as a list before such were told apart: moved to where it belongs.
            for ((at, e) in got) if (e is Elsewhere && rehome(e)) change { s -> s.copy(repos = s.repos.filter { it.url != at }) }
            change { s -> s.copy(repos = s.repos.map { r -> fresh[r.url]?.takeIf { !leftBehind(r, it) } ?: r }, checkedAt = platform.now()).marked() }
            if (!quiet && got.none { it.second is Elsewhere }) notice = if (updates > 0) tr("{1} to update", updates) else tr("Everything is up to date")
        } finally { busy.remove("refresh") }
        // Whatever asked for them (the start, Check for updates, the extensions' page): what is newer is brought where they update by themselves,
        // not only counted, as it was until the next start (Telegram: told of updates, and each still to be pressed).
        // (Not those of a private space opened or locked meanwhile, which has lists of its own.)
        if (brings && prefs.autoUpdate && space == here) bring(saved.repos)
    }
    private var musicLooked = 0L
    /** Music's lists and sources as their makers have them now: YouTube changes, and a source kept as it was installed stops playing. */
    private suspend fun keepMusicUpdated() {
        if (!prefs.autoUpdate || saved.musicLists.isEmpty() || musicLooked > 0 && platform.now() - musicLooked < 6L * 3_600_000) return
        musicLooked = platform.now()
        music.refreshLists(quiet = true)
    }
    private var looked = false
    /** A little after every start, as sites change under their extensions; an app left running looks again in some hours. */
    suspend fun keepUpdated() {
        keepMusicUpdated()
        if (!prefs.autoUpdate || saved.repos.isEmpty() || looked && platform.now() - saved.checkedAt < 6L * 3_600_000) return
        looked = true
        refreshRepos(quiet = true).join()
    }
    private val lookedIn = HashMap<String, Long>()
    /** A list that is opened is as it is now, and its extensions with it where they update by themselves. */
    suspend fun look(repo: Repo) {
        val now = platform.now()
        if (now - (lookedIn[repo.url] ?: 0) < 60_000) return
        lookedIn[repo.url] = now
        val fresh = try { fetchRepo(repo.url) } catch (e: CancellationException) { throw e } catch (e: Elsewhere) { if (rehome(e)) change { s -> s.copy(repos = s.repos.filter { it.url != repo.url }) }; return } catch (_: Throwable) { lookedIn.remove(repo.url); return }
        if (saved.repos.any { it.url == repo.url && leftBehind(it, fresh) }) return
        change { s -> s.copy(repos = s.repos.map { if (it.url == repo.url) fresh else it }).marked() }
        if (prefs.autoUpdate) bring(listOf(fresh))
    }
    private suspend fun bring(repos: List<Repo>) {
        val got = ArrayList<String>()
        for (r in repos) for (i in installedOf(r)) { val newer = newer(i, r) ?: continue; update(i, r, gently = true); if (saved.installed.any { it.key == i.key && it.info.version == newer.version }) got += newer.name }
        if (got.isNotEmpty()) notice = if (got.size <= 3) tr("Updated {1}", got.joinToString(", ")) else tr("{1} extensions updated", got.size)
    }

    fun addAddon(input: String) = scope.async {
        if (input.isBlank() || busy["addon"] == true) return@async false
        busy["addon"] = true
        var took = false
        try {
            val base = addonBase(input)
            val a = withContext(Dispatchers.Default) { parseAddon(base, platform.fetch("$base/manifest.json")) }
            if (a == null) notice = tr("That address is not a Stremio add-on")
            // Its address before it was set up (AIOStreams', Comet's): it gives nothing, so it is set up on its own page, whose address is the one to add.
            else if (a.setUpFirst) {
                notice = if (platform.openPage("$base/configure")) tr("{1} is set up on its own page. Then add it by the address it gives, under Stremio", a.name)
                    else tr("{1} is set up on its own page first: {2}", a.name, "$base/configure")
            }
            else {
                took = true
                // Set up again on its page ([configureAddon]): the address it gave takes the old one's place, its groups and rows with it.
                val was = reconfiguring?.let { b -> saved.addons.firstOrNull { it.base == b } }?.takeIf { it.base != base && it.id.isNotEmpty() && it.id == a.id && saved.addons.none { o -> o.base == base } }
                reconfiguring = null
                if (was != null) {
                    change { s -> s.copy(addons = s.addons.map { if (it.base == was.base) a.copy(off = it.off) else it }) }
                    setPrefs { p -> p.movedAddon(was.base, base) }
                    notice = tr("{1} added", a.name); showHome()
                } else {
                    // One already here is changed where it is, and stays on or off.
                    change { s -> s.copy(addons = if (s.addons.none { it.base == base }) s.addons + a else s.addons.map { if (it.base == base) a.copy(off = it.off) else it }) }
                    notice = tr("{1} added", a.name); if (rows.isEmpty()) showHome()
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { notice = tr("That add-on didn't answer") } finally { busy.remove("addon") }
        took
    }
    /** Adds a server, or puts one in its place by the same id; its password or key is kept apart. */
    suspend fun keepServer(s: MediaServer, secret: String?) {
        library.keepSecret(s, secret)
        val was = saved.servers
        change { x ->
            // Goes with the extensions of the profile that added it, and with those that had it already; every one's while all share theirs.
            val had = x.servers.firstOrNull { it.id == s.id }; val kit = x.kitId()
            x.copy(servers = x.servers.filter { it.id != s.id } + s.copy(whose = if (had != null) had.whose else if (kitsBut(kit).isEmpty()) null else emptyList()).alsoFor(kit))
        }
        listsAnew(was)
    }
    /** The categories of servers and websites no longer as [was] (looked at again, changed on another device, gone): asked again, not shown as they were. */
    private fun listsAnew(was: List<MediaServer>) {
        // Only its name or its being on: the same lists.
        fun MediaServer.lists() = copy(label = null, off = false, whose = null, site = site?.copy(popups = false))
        val now = saved.servers.associateBy { it.id }
        for (id in was.filter { it.lists() != now[it.id]?.lists() }.map { it.sourceId }) {
            categories.remove(id); silent.remove(id)
            categoryKept.keys.filter { it.startsWith(id + "\u0000") }.forEach { k -> categoryKept.remove(k)?.second?.stop() }
        }
    }
    fun removeServer(s: MediaServer) = scope.launch {
        val was = saved.servers
        // Another profile with extensions of its own that has it keeps it, and its sign-in. A private space's website is the space's alone.
        val kit = saved.kitId(); val others = profiles.map(::kitId).toSet() - kit
        val left = if (space != null && s.kind.web) emptyList() else was.filter { it.id == s.id }.without(kit, others)
        if (left.isEmpty()) library.keepSecret(s, null)
        change { x -> x.copy(servers = x.servers.filter { it.id != s.id } + left, currentSource = x.currentSource.takeIf { it != s.sourceId }) }
        listsAnew(was)
        showHome()
    }
    /** The add-on whose own page was opened to change its settings: the next address of it added takes its place. */
    private var reconfiguring: String? = null
    /** Its settings are on its own page, as in Stremio, which gives a new address with them in it. */
    fun configureAddon(a: Addon) {
        reconfiguring = a.base
        notice = if (platform.openPage("${a.base}/configure")) tr("{1} is set up on its own page. Then add it by the address it gives, under Stremio", a.name)
            else tr("{1} is set up on its own page first: {2}", a.name, "${a.base}/configure")
    }
    /** Add-ons added before their manifest's id and settings were kept: asked again for them, once. */
    fun learnAddons() = scope.launch {
        for (old in saved.addons.filter { it.id.isEmpty() }) {
            val a = try { withContext(Dispatchers.Default) { parseAddon(old.base, platform.fetch("${old.base}/manifest.json")) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: continue
            change { s -> s.copy(addons = s.addons.map { if (it.base == old.base) it.copy(id = a.id, configurable = a.configurable) else it }) }
        }
    }
    /** Extensions (by [Installed.key]) turned off or on again, several at once: kept, synced, only not used while off. */
    fun turnExtensions(keys: Collection<String>, off: Boolean) {
        val k = keys.toHashSet(); if (k.isEmpty()) return
        change { s -> s.copy(installed = s.installed.map { if (it.key in k && it.off != off) it.copy(off = off) else it }) }; showHome()
    }
    /** Websites (by [MediaServer.id]) turned off or on again, several at once. */
    fun turnWebsites(ids: Collection<String>, off: Boolean) {
        val k = ids.toHashSet(); if (k.isEmpty()) return
        change { s -> s.copy(servers = s.servers.map { if (it.id in k && it.off != off) it.copy(off = off) else it }) }; showHome()
    }
    fun turnAddon(a: Addon) { change { s -> s.copy(addons = s.addons.map { if (it.base == a.base) it.copy(off = !it.off) else it }) }; showHome() }
    /** Taken out at once, as asked; the notice it leaves puts it back as it was. */
    fun removeAddon(a: Addon) {
        val were = sources.filter { it.addon == a.base }.map { it.id }
        change { s -> s.copy(addons = s.addons.filter { it.base != a.base }) }; showHome()
        scope.launch { dropHomeRows(were) }
        tell(tr("{1} removed. Tap to put it back", a.name)) { change { s -> if (s.addons.any { it.base == a.base }) s else s.copy(addons = s.addons + a) }; showHome() }
    }

    /** A list someone's link offers: asked about before it is added. */
    var offered by mutableStateOf<Link?>(null)
}

/** How long one source may take to be checked. */
/** The engine's calls on an extension itself, kept in the log with how they went. */
/** How long an extension is given to load: an iPhone converts its code first, the engine allowing itself two minutes for that. */
/** What a Yorin media source's home row is paged by: its own name for it after this. */
private const val YORIN_ROW = "yorin-row:"
/** How long an update is given to be converted beside everything else ([Store.fetchPlugin]); then it is loaded as others are. */
private const val GENTLE_MS = 600_000L
private const val LOAD_MS = 240_000L
/** How long streams found while Home was looked at are good to play from: sites' links often last an hour or more, few less than this. */
private const val HOME_LINKS_MS = 10 * 60_000L
/** How long a link last played with has an iPhone's engine to itself ([Store.streamsBeside]). */
private const val LAST_LINK_ALONE = 15_000L
/** How long after a link was last kept it goes to the person's other devices ([Store.shareLinks]). */
const val SHARE_LINKS_MS = 12_000L
/** The same for one that comes through an extension's own server on the device, anywhere. */
private const val LOCAL_LINK_ALONE = 20_000L
/** How long a category's titles are kept to open again at once ([Store.keptCategoryPages]). */
private const val CATEGORY_KEPT_MS = 15 * 60_000L
/**
 * CloudStream extensions a device short of memory holds well ([Store.crowded]): each is some 0.3 MB of its Java memory once used.
 * A projector of 1.8 GB with 68 is smooth; a Mi Box of 2 GB with 251 restarted itself.
 */
const val CROWDED = 150
/** Not used in this many days ([Store.unusedHere]). */
const val UNUSED_DAYS = 14
private val NOTED = setOf("loadPlugin", "reloadPlugin", "unloadPlugin")
/** The folder among the app's own files of what is only kept to show sooner (Home's rows): all of it may be deleted. */
const val CACHE = "cache"
/** A Home rows' file as they were kept before [CACHE]: home-<n>.json, or a private space's space-<id>-home-<hash>.txt. */
private val OLD_HOME = Regex("""home--?\d+\.json|space-[a-z0-9]+-home-[0-9a-f]{16}\.txt""")
private const val CHECK_MS = 90_000L
/** How long one stream of a source being checked is given to be measured. */
private const val PACE_LIMIT_MS = 30_000L
/** Sharper posters kept ([Saved.covers]): the oldest go beyond these. */
private const val COVERS_MOST = 3000
/** How they are looked for now ([Saved.coversAsked]): one more where a change may find what wasn't found. 1: what is only called anime is looked for at TMDB too. 2: AniList's by a Japanese name however it is spelled. */
private const val COVERS_ASKED = 2
/** How long a source marked not working is left out of the search of other sources. */
private const val RESTS = 86_400_000L

/** A title's episode pictures as kept between runs: the season unnumbered ones are, whether seasons count, when found, its Kitsu anime. */
@Serializable class KeptLooks(val unnumbered: Int, val seasons: Boolean, val at: Long, val kitsu: String? = null, val eps: List<KeptLook>, val posters: Map<Int, String>? = null,
    /** 1: found with the country looked at too; before, a namesake's could be kept, so it is found anew once. 2: AniList asked for the seasons' posters TMDB hasn't. 3: with what each episode is about. */ val v: Int = 0,
    /** With the day each came out; before, they are asked for once more, for that. */ val dated: Boolean = false)
@Serializable class KeptLook(val s: Int, val n: Int, val name: String? = null, val pic: String? = null, val about: String? = null, /** The day it came out, since 1970. */ val out: Long? = null)
/** The library's update's file ([ChapterLog]): this device's. */
private const val CHAPTER_LOG = "library-chapters.json"

/** The profiles whose collections of manga and novels were opened as their covers once ([Store.coversOnce]). */
const val COVERS_ONCE = "covers-once.txt"
/** When collections of manga and novels got a reader's planner (2026-12-23): those made before it, never planned, open as their covers. */
const val READER_PLANNER = 1797984000000L

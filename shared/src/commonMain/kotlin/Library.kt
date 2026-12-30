package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** What a person's own server is: one with a library of its own (Jellyfin, Emby, Plex), or files in folders (WebDAV, SMB) that the app reads itself. */
@Serializable enum class ServerKind(val word: String) {
    Jellyfin("Jellyfin"), Emby("Emby"), Plex("Plex"), WebDav("WebDAV"), Smb("Shared folder (SMB)"),
    /** A music server (Navidrome and the like): a source of Music's, not of films. */
    Subsonic("Subsonic"),
    /** A website, added by its address (Extensions › Websites): its titles read off its pages ([WebsiteShelf]). */
    Website("Website");
    val label get() = if (this == Smb || this == Website) tr(word) else word
    /** Its titles are what the app made of its files. */
    val files get() = this == WebDav || this == Smb
    val music get() = this == Subsonic
    /** A website's, not a server's: under Extensions, not Media servers. */
    val web get() = this == Website
}

/**
 * A server of the person's, on this network or elsewhere. Its password or key is kept apart, as a secret of this device
 * ([MediaLibrary.secretOf]): what syncs and is backed up never carries it.
 */
@Serializable @Immutable
data class MediaServer(
    val id: String, val kind: ServerKind, val name: String, val address: String, val user: String = "",
    /** Jellyfin's and Emby's number for the person; Plex's machine. */ val userId: String? = null,
    /** The folder its videos are in, on a share. */ val path: String = "",
    /** A website's: what was found of it when it was looked at. */ val site: SiteMap? = null,
    /** A website's name as the person renamed it; [name] stays what its titles are kept under. */ val label: String? = null,
    /** A website turned off by the person: kept and synced, but not on Home, in Search or in the Browser's sites; what was saved from it still opens. */ val off: Boolean = false,
    /** Whose it is: the sets of extensions ([kitId]) it goes with, as a profile with its own has its own websites and servers too; null for every one's, as all were before. */
    val whose: List<String>? = null,
) {
    val sourceId get() = "$SERVER_PLUGIN/$name"
    /** The name it shows: the person's, else a website added under its address by the site's own word ("luciferdonghua"). */
    val shown get() = label ?: if (kind == ServerKind.Website && name == hostIn(address)?.removePrefix("www.")) siteName(address) else name
}

const val SERVER_PLUGIN = "server"

/** Goes with the extensions of [kit] ([kitId]). */
fun MediaServer.goesWith(kit: String) = whose?.let { kit in it } ?: true
/** This one for [kit] too. */
fun MediaServer.alsoFor(kit: String) = if (goesWith(kit)) this else copy(whose = (whose.orEmpty() + kit).sorted())
/** These no longer for [kit]; what was every one's stays for [others], and one nobody has any more goes. */
fun List<MediaServer>.without(kit: String, others: Set<String>): List<MediaServer> = mapNotNull { m ->
    if (!m.goesWith(kit)) m else ((m.whose?.toSet() ?: others) - kit).takeIf { it.isNotEmpty() }?.let { m.copy(whose = it.sorted()) }
}

/** What a server gives the app: rows for home, a search, a title's page and its streams. */
interface ServerShelf {
    suspend fun rows(): List<Row>
    /** Its rows, [some] told all so far each time more have come (a website's, each a page read in turn). */
    suspend fun rows(some: (List<Row>) -> Unit): List<Row> = rows().also(some)
    suspend fun page(section: String, page: Int): Page
    suspend fun search(query: String): List<Title>
    /** The [page]th page of [query]'s titles, where it has more than one (a website's search results over pages); else all in the first. */
    suspend fun searchPage(query: String, page: Int): Page = if (page <= 1) search(query).let { Page(it, false) } else Page(emptyList(), false)
    suspend fun details(t: Title): Details
    suspend fun streams(data: String): Streams
    /** A chapter's pages, where it has comics to read (a website's of them: [data], its chapter's page). */
    suspend fun chapterPages(data: String): List<MangaPage> = throw ServerError(tr("Its source is not installed"))
    /** Told how far it was watched (to the end, or where it was left), where the server keeps that for its other apps. */
    suspend fun played(data: String, positionMs: Long, durationMs: Long) {}
    /** Its categories, each with its filters, where it has any (a website's lists, with the site's own filters). */
    suspend fun categories(): List<Category> = emptyList()
    /** A page of [category] as [filters] choose (each filter's key to an option's value), or of [query] where one is typed. */
    suspend fun categoryPage(category: Category, filters: Map<String, String>, query: String, page: Int): Page = Page(emptyList(), false)
}

class ServerError(message: String) : Exception(message)

/** The person's servers, each as a source; and what is asked of them. */
class MediaLibrary(private val platform: Platform, private val lookUp: suspend (String, Int?, Boolean) -> TmdbHit?, private val servers: () -> List<MediaServer>) {
    private val shelves = HashMap<String, Pair<String, ServerShelf>>()

    fun sources(): List<Source> = sourcesOf(servers().filter { !it.off })
    /** Those turned off ([MediaServer.off]): only for what was saved from them to open. */
    fun offSources(): List<Source> = sourcesOf(servers().filter { it.off })
    private fun sourcesOf(all: List<MediaServer>) = all.filter { !it.kind.music && (!it.kind.web || it.site?.works == true) }.map { s ->
        if (s.kind.web) Source(s.shown, SERVER_PLUGIN, null, s.site?.rows.orEmpty().isNotEmpty(), emptyList(), s.site?.icon, (s.site ?: SiteMap()).types, server = s.id, key = s.sourceId)
        else Source(s.name, SERVER_PLUGIN, null, true, emptyList(), null, listOf("Movie", "TvSeries"), server = s.id)
    }
    /** A website's titles, rows and pages ([WebsiteShelf]): the store makes it, as it has what catches a video. */
    var website: ((MediaServer) -> ServerShelf?)? = null
    fun serverOf(source: Source) = servers().firstOrNull { it.id == source.server } ?: throw ServerError(tr("This server was removed"))

    suspend fun secretOf(s: MediaServer): String? = platform.secret("server-${s.id}")
    suspend fun keepSecret(s: MediaServer, secret: String?) { if (platform.secret("server-${s.id}") != secret) { platform.keepSecret("server-${s.id}", secret); onSecret("server-${s.id}"); kept(s) }; shelves.remove(s.id) }
    /** A server's password changed here: told to sync. */
    var onSecret: (String) -> Unit = {}
    /** A server's secret changed (here, or from another device): a website's sign-in is taken up ([WebsiteKeeper]). */
    var kept: (MediaServer) -> Unit = {}

    /** Who this app is to a server: the same for as long as it is installed. */
    suspend fun device(): String = platform.secret("server-device") ?: secureRandom().let { r -> (1..20).map { "abcdefghijklmnopqrstuvwxyz0123456789"[r.nextInt(36)] }.joinToString("") }.also { platform.keepSecret("server-device", it) }

    suspend fun shelf(source: Source): ServerShelf = shelf(serverOf(source))
    suspend fun shelf(s: MediaServer): ServerShelf {
        val secret = secretOf(s).orEmpty()
        shelves[s.id]?.takeIf { it.first == secret + s.hashCode() }?.let { return it.second }
        val made: ServerShelf = when (s.kind) {
            ServerKind.Jellyfin, ServerKind.Emby -> JellyfinShelf(platform, s, secret, device())
            ServerKind.Plex -> PlexShelf(platform, s, secret, device())
            ServerKind.WebDav -> FileShelf(platform, s, WebDavFolders(platform, s.address, s.path, s.user, secret), lookUp)
            ServerKind.Smb -> FileShelf(platform, s, platform.share(s.address, s.path, s.user, secret) ?: throw ServerError(tr("This kind of server can't be read here yet")), lookUp)
            ServerKind.Subsonic -> throw ServerError(tr("This kind of server can't be read here yet"))
            ServerKind.Website -> website?.invoke(s) ?: throw ServerError(tr("This kind of server can't be read here yet"))
            else -> throw ServerError(tr("This kind of server can't be read here yet"))
        }
        shelves[s.id] = (secret + s.hashCode()) to made
        return made
    }
    /** Plex's pictures, ready for the titles kept from before. */
    suspend fun warm() { for (s in servers().filter { it.kind == ServerKind.Plex }) secretOf(s)?.let { PlexPictures.know(s.id, s.address.trimEnd('/'), it) } }
    /** A share's titles, read again from its folders; how many there are. */
    suspend fun scan(s: MediaServer, told: (Int) -> Unit = {}): Int = (shelf(s) as? FileShelf)?.scan(told) ?: 0
    /** All that a server has, for finding a title on it: those of shares at once, the others by a search. */
    suspend fun owned(name: String, year: Int?, ids: Map<String, String>): List<Pair<MediaServer, Title>> {
        val out = ArrayList<Pair<MediaServer, Title>>()
        for (s in servers().filter { !it.kind.web && !it.kind.music }) {
            val shelf = runCatching { shelf(s) }.getOrNull() ?: continue
            val found = runCatching { kotlinx.coroutines.withTimeout(8000) { if (shelf is FileShelf) shelf.find(name, year, ids) else shelf.search(name).filter { sameTitle(it, name, year) } } }.getOrDefault(emptyList())
            found.firstOrNull()?.let { out += s to it }
        }
        return out
    }
}

/** Two names of the same title, as people write them: case, marks and "The" aside. */
fun sameName(a: String, b: String): Boolean = plainTitle(a).let { it.isNotEmpty() && it == plainTitle(b) }
/** A title's name as [sameName] compares it: lower case, "&" as "and", no "The" first, letters and digits only. No patterns: every poster asks it. */
fun plainTitle(x: String): String {
    val l = x.lowercase().trimStart()
    val from = if (l.startsWith("the") && l.length > 3 && l[3].isWhitespace()) 4 else 0
    val b = StringBuilder(l.length)
    for (i in from until l.length) { val c = l[i]; if (c == '&') b.append("and") else if (c.isLetterOrDigit()) b.append(c) }
    return b.toString()
}
fun sameTitle(t: Title, name: String, year: Int?) = sameName(t.name, name) && (year == null || t.year == null || kotlin.math.abs(t.year - year) <= 1)

internal fun JsonObject.jStr(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.jNum(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.jInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: jNum(k)?.toInt()
internal fun JsonObject.jLong(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.jObjs(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.jObj(k: String) = this[k] as? JsonObject

/** Letters as an address carries them. */
fun encodePart(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** An address as people type it: a scheme where there is none, no slash at the end. */
fun serverAddress(input: String, kind: ServerKind): String {
    val t = input.trim().trimEnd('/')
    if (t.isEmpty()) return t
    if (kind == ServerKind.Smb) return "smb://" + t.removePrefix("smb://").removePrefix("\\\\").replace('\\', '/').trimEnd('/')
    if ("://" in t) return t
    // A port of its own says which: Jellyfin's, Emby's and Plex's are plain http on a home network.
    return "http://$t" + when { Regex(":\\d+").containsMatchIn(t) -> ""; kind == ServerKind.Jellyfin || kind == ServerKind.Emby -> ":8096"; kind == ServerKind.Plex -> ":32400"; kind == ServerKind.Subsonic -> ":4533"; else -> "" }
}

/** What is saved, for its marks ([Store.savedMarks]): titles' keys, and their plain names ([plainTitle], [named]) with their years. */
@androidx.compose.runtime.Immutable
class SavedMarks(private val keys: Set<String>, private val names: Map<String, List<SavedMarks.Seen>>) {
    /** Whether [t] is saved, or the same title from another source; [plain] is its [plainTitle], worked out once by the one asking. */
    fun has(t: Title, plain: String = plainTitle(t.name)): Boolean = t.key in keys ||
        plain.isNotEmpty() && kinds(t).any { k -> names[named(plain, k)]?.any { it.same(t.name, t.year) } == true }
    /** A saved title's year, and whether its name starts with "The" ([articled]). */
    data class Seen(val year: Int?, val the: Boolean) {
        constructor(t: Title) : this(t.year, articled(t.name))
        fun same(name: String, year: Int?) = same(name, year, this.year, the)
    }
    // The same as before (anything else in what is kept changed, a place in Keep watching): the posters reading it aren't drawn again.
    override fun equals(other: Any?) = other is SavedMarks && other.keys == keys && other.names == names
    override fun hashCode() = keys.hashCode()
    companion object {
        /** Manga and novels apart from what plays: One Piece the manga isn't One Piece the anime. */
        fun reads(t: Title) = t.type == MangaParts.KIND || t.type == NovelParts.KIND
        /**
         * The kind a name is kept under, so one name worn by different things doesn't mark them all (Primal the film of
         * 2019 isn't Primal the series of 2019): manga "r", novels "n" (Wu Dong Qian Kun the novel isn't its manhua: Discord,
         * Dusht), films "f", music "m", live channels "l", series "t", and "" where the source doesn't say which (null,
         * Documentary, Others, Torrent).
         */
        fun kind(t: Title): String = when {
            t.type == NovelParts.KIND -> "n"
            reads(t) -> "r"
            t.isFilm -> "f"
            t.type == "Music" || t.type == "Audio" || t.type == "AudioBook" || t.type == "Podcast" -> "m"
            t.type == "Live" -> "l"
            t.type == null || t.type == "Documentary" || t.type == "Others" || t.type == "CustomMedia" || t.type == "Torrent" -> ""
            else -> "t"
        }
        /** The kinds [t] counts the same as: its own and the unsaid, every played one where its own isn't said; manga and novels worlds of their own. */
        fun kinds(t: Title): List<String> = when (val k = kind(t)) { "r" -> manga; "n" -> novels; "" -> unsaid; else -> listOf(k, "") }
        /** What a tracker's list has to read: its manga list holds novels too, and doesn't always say which. */
        const val TRACKED_READ = "rt"
        /** A listed title's: MangaBaka tells novels from manga, the comic and the novel of one name being two there. */
        fun kind(x: Listed) = if (x.manga && !x.title.ofBaka) TRACKED_READ else kind(x.title)
        private val manga = listOf("r", TRACKED_READ); private val novels = listOf("n", TRACKED_READ); private val unsaid = listOf("", "f", "t", "m", "l")
        fun named(plain: String, kind: String) = if (kind.isEmpty()) plain else "$kind:$plain"
        /** The same year, near enough (a year apart, where one source counts its release and another its first showing), or one not known. */
        fun years(a: Int?, b: Int?) = a == null || b == null || kotlin.math.abs(a - b) <= 1
        /** Whether [name] begins with "The", as [plainTitle] leaves it out. */
        fun articled(name: String) = name.trimStart().let { it.length > 3 && it.startsWith("the", ignoreCase = true) && it[3].isWhitespace() }
        /**
         * Two titles of one plain name ([plainTitle]) and kind, as the same one: a year on both decides; where one isn't known,
         * the name must have its "The" as the saved one has it (Discord, anandver: The Mentalist saved, and a "Mentalist" of no
         * year from StreamPlay and an Arabic one from NetNaija-box wore its ribbon).
         */
        fun same(name: String, year: Int?, savedYear: Int?, savedThe: Boolean) =
            if (year != null && savedYear != null) kotlin.math.abs(year - savedYear) <= 1 else articled(name) == savedThe
    }
}

/**
 * What is watched, or read to its end, matched as [Store.savedMarks] are: [done] (the profile's Completed) and what the trackers' [lists]
 * have as Completed. Not a show still coming out (caught up isn't finished), nor a show or manga a tracker has as Completed that is
 * [going] on here or on another tracker: AniList and MyAnimeList count each season as a title of its own.
 */
internal fun watchedOf(done: List<Done>, going: List<Title>, lists: Collection<List<Listed>>): SavedMarks {
    class Marks { val keys = HashSet<String>(); val names = HashMap<String, MutableList<SavedMarks.Seen>>()
        fun add(t: Title, kind: String = SavedMarks.kind(t)) { keys += t.key; plainTitle(t.name).takeIf { it.isNotEmpty() }?.let { names.getOrPut(SavedMarks.named(it, kind)) { ArrayList(1) } += SavedMarks.Seen(t) } }
        fun add(x: Listed) = add(x.title, SavedMarks.kind(x))
        fun made() = SavedMarks(keys, names) }
    val seen = Marks(); for (d in done) if (!d.airing) seen.add(d.title)
    if (lists.all { it.isEmpty() }) return seen.made()
    val on = Marks(); for (t in going) { on.add(t); if (SavedMarks.reads(t)) on.add(t, SavedMarks.TRACKED_READ) }
    for (l in lists) for (x in l) if (x.shelf == OnList.Watching || x.shelf == OnList.Paused) on.add(x)
    val now = on.made()
    for (l in lists) for (x in l) if (x.shelf == OnList.Completed && (x.title.isFilm || !now.has(x.title))) seen.add(x)
    return seen.made()
}

/**
 * Where [t], watched, is Completed on the trackers' [lists], to be moved or taken off there from its poster: the same title as [watchedOf]
 * matches, the nearest year where two have its name (a person's own account is changed by it), and only one whose number there is known.
 */
internal fun completedOn(t: Title, lists: Map<Tracker, List<Listed>>): List<Pair<Tracker, Listed>> {
    val plain = plainTitle(t.name); val kinds = SavedMarks.kinds(t)
    fun same(x: Listed) = x.title.key == t.key || plain.isNotEmpty() && SavedMarks.kind(x) in kinds &&
        plainTitle(x.title.name) == plain && SavedMarks.same(t.name, t.year, x.title.year, SavedMarks.articled(x.title.name))
    fun apart(x: Listed) = if (x.title.key == t.key) -1 else if (t.year == null || x.title.year == null) 2 else kotlin.math.abs(t.year - x.title.year)
    return lists.entries.sortedBy { it.key.ordinal }.mapNotNull { (tk, l) -> l.filter { it.shelf == OnList.Completed && it.ref != null && same(it) }.minByOrNull(::apart)?.let { tk to it } }
}

/** Where a title is saved ([Store.savedWhere]): in My list ([mine], this title or the same from elsewhere), in collections, and on trackers' lists. */
class SavedWhere(val of: Title, val mine: Title?, val collections: List<Pair<OwnList, Title>>, val tracked: List<Pair<Tracker, Listed>>) {
    val any get() = mine != null || collections.isNotEmpty() || tracked.isNotEmpty()
    /** Saved here only as the same title from another source (or only on a tracker): this one isn't in any of them. */
    val elsewhere get() = any && mine?.key != of.key && collections.none { it.second.key == of.key }
    /** The source it is saved from, where that isn't this one's. */
    val from: Title? get() = (listOfNotNull(mine) + collections.map { it.second }).firstOrNull { it.key != of.key && it.source != of.source }
}

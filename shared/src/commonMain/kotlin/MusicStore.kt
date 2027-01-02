package com.streamlah

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Music's side of the app: its sources, which one Music shows, the person's music, and the player. */
class MusicStore(private val store: Store) {
    /** Runs the sources of lists added by address. */
    val runner = MusicPlugins(store.platform, { store.servers })
    private val made = HashMap<String, Pair<MusicPlugin, ScriptSource>>()
    private val clouds = HashMap<String, CloudMusic>()
    /** What a catalogue lists (Spotify's, Tidal's…) plays from here: this device's songs, and every source that plays. */
    private val finder: SongFinder = SongFinder({ saved.sources.order }) { listOf<MusicSource>(device) + sources.all() }
    private fun plugins(): List<MusicSource> = store.saved.musicPlugins.map { p -> made[p.id]?.takeIf { it.first == p }?.second ?: ScriptSource(runner, p, finder).also { made[p.id] = p to it } } +
        // Extensions of music (CloudStream's kind Music) where the person keeps them in Music, as they are unless moved.
        store.sources.filter { it.music && Media.Music in store.prefs.mediaOf(it) }.map { s -> clouds[s.id]?.takeIf { it.source == s } ?: CloudMusic(store, s).also { clouds[s.id] = it } }
    private val deezer = DeezerSongs(store.platform, finder); val friends = FriendSongs(finder)
    /** Playlists filled with friends. */
    val shared = SharedLists(store)
    /** Songs like one, after it. */
    private val tube = YouTubeSound(store); private val tubeRadio = YouTubeRadio(store.platform, finder) { tube }
    val radio: MusicRadio = MusicRadio(store, tubeRadio, deezer)
    /** All of an artist's songs, and who their fans also like. */
    internal val artists = ArtistFinder(store, tubeRadio, deezer)
    internal val web = WebSound(store); private val device = DeviceSound(store)
    val sources = MusicSources(store.platform, { store.servers }, { deviceCountry() }, ::plugins, { tones.quality }).also { it.unlisted(tube); it.unlisted(tubeRadio); it.unlisted(web); it.unlisted(device); it.unlisted(deezer); it.unlisted(friends) }
    /** The source Music's home shows, by id; [LIBRARY] for the person's own music. */
    private var at by mutableStateOf<Pair<String, String>?>(null)
    private val whose get() = store.saved.profile + if (store.space != null) "|space" else ""
    /** As it was left, by each profile; the first time the person's own music, where there is any, else Audius. */
    var shown: String
        get() = at?.takeIf { it.first == whose }?.second ?: saved.shown ?: if (saved.recent.isNotEmpty() || saved.liked.isNotEmpty() || saved.lists.isNotEmpty() || saved.kept.isNotEmpty() || saved.following.isNotEmpty() || store.downloads.songsHere.isNotEmpty() || store.ownSongs.songs.isNotEmpty()) LIBRARY else Audius.ID
        set(v) { at = whose to v; if (saved.shown != v) store.changeMusic(quiet = true) { it.copy(shown = v) } }
    /** Music opened: what it shows stays, though the first song is played or liked meanwhile. */
    fun settle() { if (at?.first != whose) at = whose to shown }
    /** Each source's rows, once loaded. */
    val rows = mutableStateMapOf<String, List<MusicShelf>>()
    val errors = mutableStateMapOf<String, String>()
    /** Sources whose rows shown are those of last time, as they couldn't be reached now. */
    val old = mutableStateMapOf<String, Boolean>()
    /** A source's front page being asked for. */
    var asking by mutableStateOf(false); private set
    /** Their pages kept on this device, to show at once. */
    val pages = MusicPages(store.platform, { store.space == null }, also = { lyrics.clear(); under.clear() })
    /** When each source's rows were last had from it. */
    private val had = HashMap<String, Long>()
    /** Sources' names, by id: said by a song of theirs. */
    val names = mutableStateMapOf<String, String>()
    suspend fun listed(): List<MusicSource> = every().filter { it.id !in saved.sources.hidden }
    /** The hidden ones too, in the person's order. */
    suspend fun every(): List<MusicSource> = saved.sources.of(sources.all()).also { l -> for (s in l) if (names[s.id] != s.name) names[s.id] = s.name }
    /** All of the person's music, gathered. */
    val yours = MusicYours(store)
    /** Music's search. */
    val search = MusicSearch(store, joins = true); val query get() = search.query
    val found: MusicFound? get() = search.found
    /** The queue, and what plays. */
    val player: MusicPlayer = MusicPlayer(store.scope, { store.platform.audio() }, { if (it == Books.SOURCE) store.books else sources.of(it) ?: friends.takeIf { _ -> elsewhere(it) } }, { store.downloads.songFile(it) ?: store.ownSongs.fileFor(it) }, ::played, { store.notice = it }, ::toDiscord, store.platform::now, ::heard, { store.platform.audioBeside() }).also { it.hushed = { store.space != null }; it.likes = { s -> if (s.source == Books.SOURCE) null else saved.likes(s) }; it.onLike = ::like; it.onLow = { radio.more() }; it.onLast = { radio.goOn() }; it.looking = { radio.looking } }

    /** Friends who listen together, and this device with them. */
    val together = Together(store, { player })
    /** [f] done, and what went wrong said. */
    internal fun say(f: suspend () -> String?) { store.scope.launch { f()?.let { store.notice = it } } }

    /** Songs' words: their source's, else LRCLIB's. */
    /** How the lines of songs sound and what they mean. */
    val under = LyricsUnder(store.platform) { store.space == null }
    val lyrics = MusicLyrics(store.platform, { store.space == null }, { saved.wordsFor(it) }) { sources.of(it) }
    /** Other words for [s] ([text]; null for those found by themselves), or the same ones [shift] ms later. */
    fun setWords(s: Song, text: String?, from: String?, shift: Long = 0) = store.changeMusic { m ->
        val w = SongWords(s.key, text?.take(SongWords.MOST), from, shift)
        m.copy(words = m.words.filter { it.key != s.key } + listOfNotNull(w.takeIf { it.text != null || it.shift != 0L }))
    }
    /** What each song the person edited is, by its key: told only as those change, not at each song played. */
    private val edits by derivedStateOf { saved.details }
    private val edited by derivedStateOf { MusicSaved(details = edits) }
    /** [l] as the person has them ([SongDetails]). */
    fun asSaid(l: List<Song>): List<Song> = edited.songsOver(l)
    /** A source of everyone's that isn't on this device (a friend's song, an extension taken away): its songs are looked for in those that are. */
    private fun elsewhere(source: String) = source.startsWith(CloudMusic.ID) || source.startsWith("plugin:")
    /** What is found for a song without details. */
    val details = DetailsFinder(store.platform)
    /** [s] is [d] from now on, wherever it is; null: as it was. */
    fun edit(s: Song, d: SongDetails?) {
        val old = saved.detailsFor(s); val now = d?.takeIf { !it.same }
        if (now == old) return
        store.changeMusic { it.saying(s.key, now) }
        val shown = now?.over(s) ?: old?.back(s) ?: s
        player.replace(s, shown); store.downloads.retitled(s.key, shown.title, shown.artist)
        // Its words are looked for by its name.
        lyrics.again(s)
    }
    /** How songs sound, and how the player looks. */
    val tones: MusicTones = MusicTones(store, player).also { t -> player.soundOf = t::soundFor; player.flowOf = t::flowFor }
    /** How loud music is on a computer, kept on it. */
    fun volume(v: Float) { player.volume(v); loud?.cancel(); loud = store.scope.launch { kotlinx.coroutines.delay(600); store.platform.write("music-volume.txt", player.volume.toString()) } }
    private var loud: kotlinx.coroutines.Job? = null
    init { if (store.platform.hasWindow) store.scope.launch { runCatching { store.platform.read("music-volume.txt") }.getOrNull()?.trim()?.toFloatOrNull()?.let { player.volume(it) } } }
    /** What Now Playing opens on, where the button pressed says it; null for what it was left on. */
    var openAt: NowPart? = null
    fun openNow(part: NowPart? = null) { openAt = part; player.open = true }
    /** What a source didn't say of a song (its album, its picture), from MusicBrainz and the Cover Art Archive. */
    val facts = MusicFacts(store.platform)

    companion object { const val LIBRARY = "library"; /** How long a front page had this run is shown again without asking. */ private const val FRESH_MS = 20 * 60_000L }

    /** A computer's Discord, where it is on: Listening to what plays. A video playing has it instead. */
    private var shownToDiscord = false
    private fun toDiscord(n: NowPlaying?) {
        val video = NavHolder.nav?.stack?.lastOrNull() is Screen.Play
        if (n == null || !store.prefs.discord || store.adult) { if (shownToDiscord && !video) store.platform.showing(null); shownToDiscord = false; return }
        if (video && !n.playing) return
        store.platform.showing(listening(n, store.platform.now())); shownToDiscord = true
    }

    val saved get() = store.saved.music

    /** Music opened on one of the person's servers. */
    fun open(s: MediaServer) { shown = Subsonic.idOf(s) }

    suspend fun source(id: String = shown): MusicSource = sources.of(id) ?: sources.audius.also { if (id == shown) at = whose to it.id }

    suspend fun home(again: Boolean = false) {
        val id = shown
        if (id == LIBRARY || !again && rows[id] != null && old[id] != true && store.platform.now() - (had[id] ?: 0) < FRESH_MS) return
        errors.remove(id); asking = true
        try {
            // As it was last time, at once; then as it is now.
            if (rows[id] == null) pages.home(id)?.let { if (rows[id] == null) rows[id] = it }
            val now = source(id).home()
            // The same: left as it is, so nothing on the page is drawn again.
            if (rows[id] != now && (now.isNotEmpty() || rows[id] == null)) rows[id] = now
            had[id] = store.platform.now(); old.remove(id)
            pages.keep(id, now)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { if (rows[id] != null) old[id] = true else errors[id] = e.message ?: tr("The source failed") }
        finally { asking = false }
    }

    /** The page of an album, artist or playlist: as it was last time at once, then as it is now; [Screen.MusicOf.old] where it can't be reached. */
    suspend fun open(screen: Screen.MusicOf) {
        val item = screen.item
        screen.error = null
        if (screen.page == null) pages.page(item)?.let { if (screen.page == null) screen.page = it }
        try {
            val now = source(item.source).page(item)
            if (now != screen.page && (now.tracks.isNotEmpty() || now.albums.isNotEmpty() || screen.page == null)) screen.page = now
            screen.old = false; screen.asked = true
            pages.keep(item, now)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { if (screen.page != null) screen.old = true else screen.error = e.message ?: tr("The source failed") }
    }

    suspend fun search() = search.run()
    fun clearSearch() = search.clear()

    // Lists of sources, by address

    /** Adds the list at [input] (an address); what went wrong in words, or null. */
    suspend fun addList(input: String): String? {
        val addresses = listAddresses(input)
        if (addresses.isEmpty()) return tr("Enter the list's address")
        for (a in addresses) {
            val text = runCatching { store.platform.fetch(a) }.getOrNull() ?: continue
            val l = MusicLists.parse(a, text) ?: return tr("That isn't a list of music sources")
            store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.filter { it.url != l.url } + l) }
            return null
        }
        return tr("The list can't be reached")
    }
    /** A link to a list of music sources: the list added, and the sources it names turned on (by id or name, or all). */
    suspend fun accept(l: Link) {
        addList(l.address)?.let { store.notice = it; return }
        val list = store.saved.musicLists.lastOrNull { it.url in listAddresses(l.address) } ?: store.saved.musicLists.lastOrNull() ?: return
        fun letters(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        val want = if (l.all) list.sources else l.plugins.mapNotNull { n -> list.sources.firstOrNull { it.id.equals(n, true) || letters(it.name) == letters(n) } }
        var got = 0
        for (info in want) if (pluginOf(list, info) == null) runCatching { install(info, list); got++ }
        store.notice = if (want.isEmpty()) tr("{1} is added", list.name) else if (got == 1) tr("{1} is in Music", want.first().name) else tr("{1} added", counted(got, "source"))
    }

    /** Every list read again: sources gone from it stay, newer ones are fetched anew. */
    suspend fun refreshLists(quiet: Boolean = false) {
        for (l in store.saved.musicLists) {
            val fresh = runCatching { MusicLists.parse(l.url, store.platform.fetch(l.url)) }.getOrNull() ?: continue
            if (fresh != l) store.changeMusicSources(quiet) { s -> s.copy(musicLists = s.musicLists.map { if (it.url == l.url) fresh else it }) }
            for (p in store.saved.musicPlugins.filter { it.list == l.url }) fresh.sources.firstOrNull { it.id == p.info.id && it.version > p.info.version }?.let { runCatching { install(it, fresh, quiet, renews = true) } }
        }
    }
    fun removeList(l: MusicList) { for (p in store.saved.musicPlugins.filter { it.list == l.url }) uninstall(p); store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.filter { it.url != l.url }) } }
    fun pluginOf(l: MusicList, info: MusicSourceInfo) = store.saved.musicPlugins.firstOrNull { it.list == l.url && it.info.id == info.id }

    /** Fetches a source and runs it once before it is kept: a file that isn't one goes now, not at its first page. */
    suspend fun install(info: MusicSourceInfo, l: MusicList, quiet: Boolean = false, /** A newer one of what is there: not put back where it was turned off meanwhile. */ renews: Boolean = false) {
        val file = ("music-" + info.id + "-" + l.url.hashCode().toUInt().toString(16) + "-" + info.version).filter { it.isLetterOrDigit() || it in "_-" } + if (Mornye.isFile(info.url)) ".sflx" else ".js"
        val path = store.platform.download(info.url, file)
        runner.forget(path)
        val about = try { runner.call(path, info.id, "about", kotlinx.serialization.json.JsonArray(emptyList()), 30_000) ?: kotlinx.serialization.json.JsonNull } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
        if (about == null) { store.platform.delete(path); throw MusicError(tr("{1} could not be installed", info.name)) }
        // The file itself says whether it plays, whatever its list does.
        val p = MusicPlugin(info.copy(catalogue = info.catalogue || about.musicObj()?.musicText("catalogue") == "true"), l.url, path)
        val old = pluginOf(l, info)
        if (renews && old == null) { if (store.saved.musicPlugins.none { it.path == path }) store.platform.delete(path); return }
        store.changeMusicSources(quiet) { s -> s.copy(musicPlugins = s.musicPlugins.filter { !(it.list == l.url && it.info.id == info.id) } + p) }
        old?.takeIf { it.path != path }?.let { store.scope.launch { store.platform.delete(it.path) } }
        rows.remove(p.id)
    }
    fun uninstall(p: MusicPlugin, quiet: Boolean = false) {
        store.changeMusicSources(quiet) { s -> s.copy(musicPlugins = s.musicPlugins.filter { it.id != p.id }) }
        if (shown == p.id) shown = Audius.ID
        store.scope.launch { store.platform.delete(p.path) }
    }

    /**
     * Music's lists and sources as the other devices have them ([want]: entries by key, "" for gone): what went there goes
     * here, what came there is fetched and turned on here. Quiet, as it came from them. [due]: not tried lately; [failed]: try later.
     */
    internal suspend fun takeLists(want: Map<String, String>, due: (String) -> Boolean, failed: (String) -> Unit) {
        fun o(v: String) = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(v) as kotlinx.serialization.json.JsonObject }.getOrNull()
        val s0 = store.saved
        for (p in s0.musicPlugins) if (want[musicSourceKey(p.list, p.info.id)] == "" || want[musicListKey(p.list)] == "") uninstall(p, quiet = true)
        if (s0.musicLists.any { want[musicListKey(it.url)] == "" }) store.changeMusicSources(quiet = true) { s -> s.copy(musicLists = s.musicLists.filter { want[musicListKey(it.url)] != "" }) }
        for ((id, v) in want) {
            if (!id.startsWith("SLu|") || v.isEmpty() || !due(id)) continue
            val url = o(v)?.musicText("url") ?: continue
            if (store.saved.musicLists.any { musicListKey(it.url) == id }) continue
            val l = runCatching { MusicLists.parse(url, store.platform.fetch(url)) }.getOrNull()
            if (l == null) { failed(id); continue }
            store.changeMusicSources(quiet = true) { s -> if (s.musicLists.any { it.url == l.url }) s else s.copy(musicLists = s.musicLists + l) }
        }
        val anew = HashSet<String>()
        for ((id, v) in want) {
            if (!id.startsWith("SLy|") || v.isEmpty() || !due(id)) continue
            val x = o(v) ?: continue; val list = x.musicText("list") ?: continue; val sid = x.musicText("id") ?: continue
            if (store.saved.musicPlugins.any { musicSourceKey(it.list, it.info.id) == id }) continue
            val kept = store.saved.musicLists.firstOrNull { it.url == list }
            // Turned on there from a newer copy of the list than the one kept here: the list is read again, once a round.
            val fresh = if (kept != null && kept.sources.none { it.id == sid } && anew.add(list)) runCatching { MusicLists.parse(list, store.platform.fetch(list)) }.getOrNull() else null
            if (fresh != null) store.changeMusicSources(quiet = true) { s -> s.copy(musicLists = s.musicLists.map { if (it.url == list) fresh else it }) }
            val l = fresh ?: kept; val info = l?.sources?.firstOrNull { it.id == sid }
            if (l == null || info == null) { failed(id); continue }
            try { install(info, l, quiet = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { failed(id) }
        }
    }

    // The person's own music

    /** Heard and not counted yet, and whose it is: a private space's is never the profile's. */
    private var heardMs = 0L; private var heardBy: Whose? = null
    /** [ms] more heard: added to the profile's time listened a minute at a time, and what is left of one as it pauses or stops (0). */
    internal fun heard(ms: Long) {
        store.plays.heard(ms, player.now, player.durationMs, player.now?.let(player.rateOf) ?: 1f)
        if (store.whose != heardBy) { heardMs = 0; heardBy = store.whose }
        heardMs += ms
        if (heardMs >= 60_000 || ms == 0L && heardMs > 0) { val all = heardMs; heardMs = 0; store.addListened(all) }
    }
    private fun played(s: Song) {
        // An audiobook's part: kept where films are, not among songs.
        if (s.source == Books.SOURCE) { store.plays.other(); store.books.started(s); return }
        // Opened from another app (a voice message as soon as a song): not kept, nor asked about anywhere.
        if (store.ownSongs.passing(s)) { store.plays.other(); return }
        store.plays.started(s)
        addRecent(s)
        store.scope.launch {
            // A file on this device may say it has a picture and have none (Android doesn't know): its album's then, where that is known.
            val own = s.art?.takeIf { it.startsWith(SONG_ART) }?.removePrefix(SONG_ART)
            val bare = if (own != null && store.ownSongs.pathOf(own) != null && store.ownSongs.artHere(own) == null) s.copy(art = null) else s
            if (bare.art == null || bare.album == null) facts.fill(bare, own?.let { store.ownSongs.ofFile(s)?.folder?.substringAfterLast('/') })?.let { better -> player.replace(s, better); store.changeMusic(quiet = true) { m -> m.copy(recent = m.recent.map { if (it.key == s.key) better else it }) } }
        }
        // Its words asked for ahead, so they are there when looked for.
        store.scope.launch { lyrics.of(s) }
    }
    private fun addRecent(s: Song) = store.changeMusic { m -> m.copy(recent = (listOf(s) + m.recent.filter { it.key != s.key }).take(MusicSaved.RECENT)) }
    fun like(s: Song) = like(s, !saved.likes(s))
    fun like(s: Song, on: Boolean) { store.changeMusic { m -> m.copy(liked = if (on) listOf(s) + m.liked.filter { it.key != s.key } else m.liked.filter { it.key != s.key }) }; if (player.now?.key == s.key) player.tell() }

    /** One of a search's songs: others like it follow, not the other results (often the same song again), which come where there are none, and as the person has it so. */
    fun playFound(s: Song, all: List<Song>) {
        val i = all.indexOf(s).coerceAtLeast(0)
        if (s.live) player.play(listOf(s)) else if (tones.flow.similar && player.queue.repeat == Repeat.Off) player.play(listOf(s), orElse = all.drop(i + 1)) else player.play(all, i)
    }

    /** Who [s] is by: the first of them, not who else sings on it; null where that isn't known. */
    fun artistOf(s: Song): String? = s.artist?.takeIf { !s.live && it.isNotBlank() && !Regex("(?i)<?unknown( artist)?>?").matches(it.trim()) }?.let { a -> SongMatch.artists(YourSongs.lead(a)).firstOrNull() ?: a.trim() }
    /** Their page at [s]'s own source: as the song says it, else the one there so named. */
    suspend fun artistAt(s: Song): MusicItem? {
        s.artistId?.let { return MusicItem(MusicKind.Artist, it, s.artist ?: s.title, s.source) }
        val n = SongSort.plain(artistOf(s) ?: return null).ifEmpty { return null }
        return kotlinx.coroutines.withTimeoutOrNull(8_000) { try { sources.of(s.source)?.search(artistOf(s)!!)?.artists?.firstOrNull { SongSort.plain(it.name) == n } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null } }
    }
    /**
     * The artist of [s] opened, wherever their page is: at its source, else the person's own songs by them, else a search for them.
     */
    fun openArtist(nav: Nav, s: Song) {
        val name = artistOf(s) ?: return
        if (s.artistId != null) { player.open = false; nav.push(Screen.MusicOf(MusicItem(MusicKind.Artist, s.artistId, s.artist ?: s.title, s.source))); return }
        finding?.cancel()
        finding = store.scope.launch {
            val was = nav.stack.lastOrNull(); val page = artistAt(s)?.let { Screen.MusicOf(it) }
                ?: yours.ready().group(OF_ARTIST + SongSort.plain(YourSongs.lead(s.artist!!)))?.takeIf { it.songs.size > 1 || it.item != null }?.let { Screen.OwnMusic(it.id) }
            // Gone elsewhere while it was looked for.
            if (nav.stack.lastOrNull() !== was) return@launch
            player.open = false
            if (page != null) { nav.push(page); return@launch }
            nav.stack.clear(); store.openMusic = true
            query.edit { replace(0, length, name) }; search()
        }
    }
    private var finding: kotlinx.coroutines.Job? = null
    /** Music's search, shown with what it finds for [words]. */
    fun lookFor(nav: Nav, words: String) { finding?.cancel(); finding = store.scope.launch { player.open = false; nav.stack.clear(); store.openMusic = true; query.edit { replace(0, length, words) }; search() } }
    /** An album known by its name alone: the person's own, at the source of a [song] on it, else searched for. */
    fun openAlbumNamed(nav: Nav, name: String, by: String?, song: Song?) {
        val n = SongSort.plain(name)
        if (song?.albumId != null && song.album?.let(SongSort::plain) == n) { nav.push(Screen.MusicOf(MusicItem(MusicKind.Album, song.albumId, name, song.source, by, song.art))); return }
        finding?.cancel()
        finding = store.scope.launch {
            val was = nav.stack.lastOrNull(); val who = by?.let(SongSort::plain)
            val own = yours.ready().albums.firstOrNull { SongSort.plain(it.name) == n && (who == null || it.by == null || SongSort.plain(YourSongs.lead(it.by)).let { b -> b.startsWith(who) || who.startsWith(b) }) }
            if (nav.stack.lastOrNull() !== was) return@launch
            if (own != null) nav.push(Screen.OwnMusic(own.id)) else { nav.stack.clear(); store.openMusic = true; query.edit { replace(0, length, listOfNotNull(name, by).joinToString(" ")) }; search() }
        }
    }
    /** What Statistics shows. */
    val stats = StatsView()
    /** An artist followed, or an album or playlist saved. */
    fun follow(i: MusicItem, on: Boolean = !saved.follows(i)) = store.changeMusic { m ->
        val artist = i.kind == MusicKind.Artist
        val has = (if (artist) m.following else m.kept).filter { it.key != i.key }
        val now = if (on) listOf(i) + has else has
        if (artist) m.copy(following = now) else m.copy(kept = now)
    }
    fun newList(name: String, songs: List<Song> = emptyList()): String {
        val id = "pl" + store.platform.now().toString(36) + secureRandom().nextInt(1296).toString(36)
        store.changeMusic { m -> m.copy(lists = listOf(OwnPlaylist(id, name.trim().ifEmpty { tr("My playlist") }, songs, store.platform.now())) + m.lists) }
        return id
    }
    /** A YouTube video's sound kept from the Browser: in a playlist of its own, YouTube (made the first time, again if it was deleted), as other playlists synced. */
    fun keptFromYouTube(s: Song) {
        if (saved.lists.none { it.id == YOUTUBE_LIST }) store.changeMusic { m -> m.copy(lists = listOf(OwnPlaylist(YOUTUBE_LIST, "YouTube", emptyList(), store.platform.now())) + m.lists) }
        addTo(YOUTUBE_LIST, listOf(s))
    }
    /** A website's audio file kept from the Browser: in a playlist of its own, Browser (made the first time, again if it was deleted), as YouTube's are. */
    fun keptFromBrowser(s: Song) {
        if (saved.lists.none { it.id == BROWSER_LIST }) store.changeMusic { m -> m.copy(lists = listOf(OwnPlaylist(BROWSER_LIST, tr("Browser"), emptyList(), store.platform.now())) + m.lists) }
        addTo(BROWSER_LIST, listOf(s))
    }
    /** A song kept from a website named as its file's tags name it, now that it is here: in every list it is in, so the other devices have the name too. */
    fun named(was: Song, now: Song) {
        if (was == now) return
        fun of(l: List<Song>) = l.map { if (it.key == was.key) now else it }
        store.changeMusic { m -> m.copy(liked = of(m.liked), recent = of(m.recent), lists = m.lists.map { it.copy(songs = of(it.songs)) }) }
    }

    // Downloaded on every device

    /** A list ([LIKED], or a playlist's id) kept downloaded on each of the person's devices: what is put in it later downloads too. */
    fun keepDownloaded(id: String, on: Boolean) = store.changeMusic { m -> m.copy(keptDown = if (on) (m.keptDown - id) + id else m.keptDown - id) }
    fun keptDownloaded(id: String) = id in saved.keptDown
    fun choose(f: (MusicChoices) -> MusicChoices) = store.changeMusic { m -> m.copy(choices = f(m.choices)) }

    /** Songs this device doesn't fetch by itself any more, by key: their download was deleted here. Its own, never synced. */
    private var declined: Set<String>? = null
    private suspend fun declined(): MutableSet<String> = (declined ?: runCatching { store.platform.read(DECLINED)?.lines()?.filter { it.isNotBlank() }?.toSet() }.getOrNull().orEmpty().also { declined = it }).toMutableSet()
    private suspend fun keepDeclined(all: Set<String>) { declined = all; runCatching { store.platform.write(DECLINED, all.joinToString("\n")) } }
    /** Downloads of songs deleted here: those that came by themselves aren't fetched again on this device. */
    fun deletedHere(songs: List<Song>) { if (songs.isNotEmpty()) store.scope.launch { keepDeclined(declined() + songs.map { it.key }) } }
    /** Asked for again here (Download all, Get the rest): fetched by themselves from now on as well. */
    private fun wantedHere(songs: List<Song>) { if (songs.isNotEmpty()) store.scope.launch { val d = declined(); if (songs.any { it.key in d }) keepDeclined(d - songs.map { it.key }.toSet()) } }

    /** What is to be here by itself, as the person's lists say: a song kept from the Browser on another device, and what is in a list kept downloaded. */
    fun wanted(m: MusicSaved = saved): List<Song> {
        val browser = if (!m.choices.fromOthers) emptyList() else (m.liked + m.lists.flatMap { it.songs }).filter(::fromBrowser)
        val kept = m.keptDown.flatMap { id -> if (id == LIKED) m.liked else m.lists.firstOrNull { it.id == id }?.songs.orEmpty() }
        return (browser + kept).filter { it.keepable && !it.live }.distinctBy { it.key }
    }
    /** Of those, the ones not here yet (nor downloading): what Downloaded's Get the rest fetches. */
    fun missing(): List<Song> = wanted().filter { store.downloads.song(it) == null && store.ownSongs.fileFor(it) == null }

    /** [songs] downloaded here at the person's asking (Download all): the ones deleted here before too. */
    fun downloadAll(songs: List<Song>) { wantedHere(songs); store.downloads.addSongs(songs) }

    private var fetching: kotlinx.coroutines.Job? = null
    /**
     * What is wanted here and isn't, downloaded quietly a moment after the person's music changed or came from another device
     * (not in a private space, where downloads are the space's own): never one deleted here.
     */
    fun fetchWanted() {
        fetching?.cancel()
        fetching = store.scope.launch {
            kotlinx.coroutines.delay(4000)
            while (!store.downloads.ready) kotlinx.coroutines.delay(1000)
            if (store.space != null) return@launch
            nameFromYouTube()
            tidy()
            val no = declined()
            val fetch = missing().filter { it.key !in no }
            if (fetch.isNotEmpty()) store.downloads.addSongs(fetch, quiet = true)
        }
    }
    private val askedNames = HashSet<String>()
    /**
     * Songs kept from YouTube under its page's bare title ("YouTube", read before the video's name was in it): named as YouTube names the video,
     * in this profile's lists and in Downloads, once a run; the name goes to the other devices with the lists.
     */
    internal suspend fun nameFromYouTube() {
        val bare = (saved.liked + saved.recent + saved.lists.flatMap { it.songs } + store.downloads.all.mapNotNull { it.song })
            .filter { it.source == YouTubeSound.SOURCE && YouTubeSound.generic(it.title) }.distinctBy { it.key }.filter { it.key !in askedNames }
        // All named first, then the lists changed once (a change of the person's music starts this over).
        val names = HashMap<String, Pair<String, String?>>()
        for (s in bare.take(40)) {
            val own = YouTubeSound.ownName(store.platform, s.id); askedNames += s.key
            val (t, a) = own ?: continue
            names[s.key] = YouTubeSound.named(t, s.artist ?: a).also { (called, by) -> store.downloads.retitled(s.key, called, by) }
        }
        if (names.isEmpty()) return
        fun of(l: List<Song>) = l.map { s -> names[s.key]?.let { (t, a) -> s.copy(title = t, artist = a) } ?: s }
        if ((saved.liked + saved.recent + saved.lists.flatMap { it.songs }).any { it.key in names })
            store.changeMusic { m -> m.copy(liked = of(m.liked), recent = of(m.recent), lists = m.lists.map { it.copy(songs = of(it.songs)) }) }
    }

    /** The songs in a list of any profile here (Liked songs, a playlist): what Downloaded holds for them. */
    private suspend fun inLists(): Set<String> = store.profiles.flatMap { p -> store.shelfOf(p.id).music.let { m -> (m.liked + m.lists.flatMap { it.songs }).map { it.key } } }.toSet()
    /** Songs gone from every list, by key, and when that was first seen: their downloads go a while later ([GRACE]), not as a song moves between playlists. */
    private val leaving = HashMap<String, Long>()
    private var tidyAgain: kotlinx.coroutines.Job? = null
    /**
     * A song gone from every list here (taken out, its playlist deleted, here or on another device) takes its download with it, so none is
     * left behind with nothing to show it; once it has been out of them all a minute, so one moved from a playlist to another keeps its file.
     * Told by what was in them when last looked ([SEEN], this device's own, those still leaving with them): the first time, nothing goes.
     */
    internal suspend fun tidy() {
        val now = inLists(); val at = store.platform.now()
        val seen = runCatching { store.platform.read(SEEN) }.getOrNull()?.lines()?.filter { it.isNotBlank() }?.toSet()
        if (seen != null) for (k in seen - now) leaving.getOrPut(k) { at }
        leaving.keys.retainAll { it !in now }
        val due = leaving.filterValues { at - it >= GRACE }.keys
        leaving.keys.removeAll(due)
        runCatching { store.platform.write(SEEN, (now + leaving.keys).joinToString("\n")) }
        if (leaving.isNotEmpty()) { tidyAgain?.cancel(); tidyAgain = store.scope.launch { kotlinx.coroutines.delay(GRACE + 1000); fetchWanted() } }
        if (due.isEmpty()) return
        val ids = store.downloads.all.filter { d -> d.space == null && d.song?.key in due }.map { it.id }
        if (ids.isNotEmpty()) store.downloads.remove(ids, decline = false)
        // No longer wanted at all: nothing to keep from fetching.
        val d = declined(); if (d.any { it in due }) keepDeclined(d - due)
    }

    /** The YouTube playlist's songs named as their videos' names say them, song and artist (kept before they were). */
    fun nameYouTube() {
        val l = saved.lists.firstOrNull { it.id == YOUTUBE_LIST } ?: return
        val named = l.songs.map { s -> YouTubeSound.named(s.title, s.artist).let { (t, a) -> if (t == s.title && a == s.artist) s else s.copy(title = t, artist = a) } }
        if (named != l.songs) store.changeMusic { m -> m.copy(lists = m.lists.map { if (it.id == YOUTUBE_LIST) it.copy(songs = named) else it }) }
    }
    fun addTo(id: String, songs: List<Song>) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id) l.copy(songs = l.songs + songs.filter { s -> l.songs.none { it.key == s.key } }, at = store.platform.now()) else l }) }
    fun removeFrom(id: String, at: Int) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id) l.copy(songs = l.songs.filterIndexed { i, _ -> i != at }, at = store.platform.now()) else l }) }
    fun moveIn(id: String, from: Int, to: Int) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id && from in l.songs.indices && to in l.songs.indices) l.copy(songs = l.songs.toMutableList().apply { add(to, removeAt(from)) }, at = store.platform.now()) else l }) }
    /** A playlist in the order arranged: what came into it meanwhile stays, after. */
    fun arrange(id: String, order: List<Song>) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id != id) l else {
        val left = l.songs.toMutableList(); val now = order.filter { left.remove(it) } + left
        if (now == l.songs) l else l.copy(songs = now, at = store.platform.now())
    } }) }
    /** The playlist being arranged, and the song it began with (its place), if one. */
    var arranging by mutableStateOf<Pair<String, Int?>?>(null)
    fun rename(id: String, name: String) = store.changeMusic { m -> m.copy(lists = m.lists.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, at = store.platform.now()) else it }) }
    fun deleteList(id: String) = store.changeMusic { m -> m.copy(lists = m.lists.filter { it.id != id }, keptDown = m.keptDown - id, pinned = m.pinned - id) }
    /** A playlist first among them, on every device, or not any more. */
    fun pin(id: String) = store.changeMusic { m -> m.copy(pinned = if (id in m.pinned) m.pinned - id else m.pinned + id) }
    /** The sources in [order], and [hidden] of them left out of the list and of the search. */
    fun arrangeSources(order: List<String> = saved.sources.order, hidden: List<String> = saved.sources.hidden) { store.changeMusic { it.copy(sources = SourceOrder(order, hidden)) }; if (shown in hidden) shown = LIBRARY }
    fun clearRecent() = store.changeMusic { it.copy(recent = emptyList()) }
    /** Songs taken out of Played lately: one the person chose, or sounds whose only copy (a download) was deleted. */
    fun forgetRecent(keys: Set<String>) { if (saved.recent.any { it.key in keys }) store.changeMusic { m -> m.copy(recent = m.recent.filter { it.key !in keys }) } }
    /** On the wide screen, what the side bar opened beside it: one of the person's lists (a playlist's id, [LIKED], [RECENT], [DOWNLOADED]), a page of Your music ([TAB_PANE]), or null for [shown]. */
    var pane by mutableStateOf<String?>(null)
}

/** The playlist of the sounds kept from YouTube in the Browser ([MusicStore.keptFromYouTube]). */
const val YOUTUBE_LIST = "plyoutube"
/** The playlist of websites' audio files kept from the Browser ([MusicStore.keptFromBrowser]). */
const val BROWSER_LIST = "plbrowser"
/** This device's file of the songs it doesn't fetch by itself ([MusicStore.deletedHere]). */
private const val DECLINED = "music-declined.txt"
/** This device's file of the songs that were in the person's lists when last looked ([MusicStore.tidy]). */
private const val SEEN = "music-in-lists.txt"
/** How long a song is out of every list before its download goes ([MusicStore.tidy]). */
internal var GRACE = 60_000L

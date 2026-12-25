package com.streamlah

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
    val runner = MusicPlugins(store.platform)
    private val made = HashMap<String, Pair<MusicPlugin, ScriptSource>>()
    private val clouds = HashMap<String, CloudMusic>()
    private fun plugins(): List<MusicSource> = store.saved.musicPlugins.map { p -> made[p.id]?.takeIf { it.first == p }?.second ?: ScriptSource(runner, p).also { made[p.id] = p to it } } +
        // Extensions of music (CloudStream's kind Music) where the person keeps them in Music, as they are unless moved.
        store.sources.filter { it.music && Media.Music in store.prefs.mediaOf(it) }.map { s -> clouds[s.id]?.takeIf { it.source == s } ?: CloudMusic(store, s).also { clouds[s.id] = it } }
    val sources = MusicSources(store.platform, { store.saved.servers }, { deviceCountry() }, ::plugins).also { it.unlisted(YouTubeSound(store)); it.unlisted(WebSound(store)) }
    /** The source Music's home shows, by id; [LIBRARY] for the person's own music. */
    var shown by mutableStateOf(Audius.ID)
    /** Each source's rows, once loaded. */
    val rows = mutableStateMapOf<String, List<MusicShelf>>()
    val errors = mutableStateMapOf<String, String>()
    /** Music's search: what was asked, and what came, by kind. */
    val query = androidx.compose.foundation.text.input.TextFieldState()
    var found by mutableStateOf<MusicFound?>(null); private set
    var searching by mutableStateOf(false); private set
    /** The queue, and what plays. */
    val player = MusicPlayer(store.scope, { store.platform.audio() }, { if (it == Books.SOURCE) store.books else sources.of(it) }, { store.downloads.songFile(it) }, ::played, { store.notice = it }, ::toDiscord).also { it.hushed = { store.space != null } }

    /** Songs' words: their source's, else LRCLIB's. */
    val lyrics = MusicLyrics(store.platform) { sources.of(it) }
    fun lyricsFrom(s: Song) = lyrics.from[s.key]
    /** What a source didn't say of a song (its album, its picture), from MusicBrainz and the Cover Art Archive. */
    val facts = MusicFacts(store.platform)

    companion object { const val LIBRARY = "library" }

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

    suspend fun source(id: String = shown): MusicSource = sources.of(id) ?: sources.audius.also { shown = it.id }

    suspend fun home(again: Boolean = false) {
        val id = shown
        if (id == LIBRARY || !again && rows[id] != null) return
        errors.remove(id)
        try { rows[id] = source(id).home() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { errors[id] = e.message ?: tr("The source failed") }
    }

    /** Every source asked at once; what each found, kind by kind, the person's own server first. */
    suspend fun search() {
        val q = query.text.toString().trim()
        if (q.isEmpty()) { found = null; return }
        searching = true
        try {
            val all = sources.all().sortedBy { if (it.id.startsWith("subsonic:")) 0 else if (it.id == RadioBrowser.ID) 2 else 1 }
            val got = coroutineScope { all.map { s -> async { runCatching { s.search(q) }.getOrNull() ?: MusicFound() } }.awaitAll() }
            if (query.text.toString().trim() == q) found = got.fold(MusicFound()) { a, b -> a + b }
        } finally { searching = false }
    }
    fun clearSearch() { found = null }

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
    suspend fun refreshLists() {
        for (l in store.saved.musicLists) {
            val fresh = runCatching { MusicLists.parse(l.url, store.platform.fetch(l.url)) }.getOrNull() ?: continue
            store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.map { if (it.url == l.url) fresh else it }) }
            for (p in store.saved.musicPlugins.filter { it.list == l.url }) fresh.sources.firstOrNull { it.id == p.info.id && it.version > p.info.version }?.let { runCatching { install(it, fresh) } }
        }
    }
    fun removeList(l: MusicList) { for (p in store.saved.musicPlugins.filter { it.list == l.url }) uninstall(p); store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.filter { it.url != l.url }) } }
    fun pluginOf(l: MusicList, info: MusicSourceInfo) = store.saved.musicPlugins.firstOrNull { it.list == l.url && it.info.id == info.id }

    /** Fetches a source and runs it once before it is kept: a file that isn't one goes now, not at its first page. */
    suspend fun install(info: MusicSourceInfo, l: MusicList, quiet: Boolean = false) {
        val file = ("music-" + info.id + "-" + l.url.hashCode().toUInt().toString(16) + "-" + info.version).filter { it.isLetterOrDigit() || it in "_-" } + ".js"
        val path = store.platform.download(info.url, file)
        runner.forget(path)
        val works = try { runner.call(path, info.id, "about", kotlinx.serialization.json.JsonArray(emptyList()), 30_000); true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { false }
        if (!works) { store.platform.delete(path); throw MusicError(tr("{1} could not be installed", info.name)) }
        val p = MusicPlugin(info, l.url, path)
        val old = pluginOf(l, info)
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
        for ((id, v) in want) {
            if (!id.startsWith("SLy|") || v.isEmpty() || !due(id)) continue
            val x = o(v) ?: continue; val list = x.musicText("list") ?: continue; val sid = x.musicText("id") ?: continue
            if (store.saved.musicPlugins.any { musicSourceKey(it.list, it.info.id) == id }) continue
            val l = store.saved.musicLists.firstOrNull { it.url == list }; val info = l?.sources?.firstOrNull { it.id == sid }
            if (l == null || info == null) { failed(id); continue }
            try { install(info, l, quiet = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { failed(id) }
        }
    }

    // The person's own music

    private fun played(s: Song) {
        // An audiobook's part: kept where films are, not among songs.
        if (s.source == Books.SOURCE) { store.books.started(s); return }
        addRecent(s)
        if (s.art == null || s.album == null) store.scope.launch { facts.fill(s)?.let { better -> player.replace(s, better); store.changeMusic(quiet = true) { m -> m.copy(recent = m.recent.map { if (it.key == s.key) better else it }) } } }
        // Its words asked for ahead, so they are there when looked for.
        store.scope.launch { lyrics.of(s) }
    }
    private fun addRecent(s: Song) = store.changeMusic { m -> m.copy(recent = (listOf(s) + m.recent.filter { it.key != s.key }).take(MusicSaved.RECENT)) }
    fun like(s: Song, on: Boolean = !saved.likes(s)) = store.changeMusic { m -> m.copy(liked = if (on) listOf(s) + m.liked.filter { it.key != s.key } else m.liked.filter { it.key != s.key }) }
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
    fun missing(): List<Song> = wanted().filter { store.downloads.song(it) == null }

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
    fun rename(id: String, name: String) = store.changeMusic { m -> m.copy(lists = m.lists.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, at = store.platform.now()) else it }) }
    fun deleteList(id: String) = store.changeMusic { m -> m.copy(lists = m.lists.filter { it.id != id }, keptDown = m.keptDown - id) }
    fun clearRecent() = store.changeMusic { it.copy(recent = emptyList()) }
    /** Songs taken out of Played lately: one the person chose, or sounds whose only copy (a download) was deleted. */
    fun forgetRecent(keys: Set<String>) { if (saved.recent.any { it.key in keys }) store.changeMusic { m -> m.copy(recent = m.recent.filter { it.key !in keys }) } }
    /** On the wide screen, what the side bar opened beside it: one of the person's lists (a playlist's id, [LIKED], [RECENT], [DOWNLOADED]), or null for [shown]. */
    var pane by mutableStateOf<String?>(null)
    /** On a phone, which of the person's shelves Your music shows: 0 playlists, 1 downloaded, 2 artists, 3 albums and playlists saved. */
    var shelf by mutableStateOf(0)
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

package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/**
 * Deezer's open catalogue: songs like an artist's, their most played, and the albums they are on. It gives no sound here: its songs play
 * from the sources that have them ([SongFinder]), as every catalogue's. Asked only for a radio ([MusicRadio]) where YouTube Music says nothing, and what is opened from one;
 * not among Music's sources.
 */
class DeezerSongs(private val platform: Platform, private val finder: SongFinder) : MusicSource {
    override val id = ID; override val name = "Deezer"; override val catalogue get() = true
    private val agent = mapOf("User-Agent" to "Streamlah v$APP_VERSION (https://github.com/Latrixz/streamlah)", "Accept" to "application/json")

    private suspend fun ask(path: String): JsonObject {
        val a = platform.send("https://api.deezer.com/$path", agent, null, "GET")
        return (if (a.ok) Json.parseToJsonElement(a.text) as? JsonObject else null)?.takeIf { it["error"] == null } ?: throw MusicError(tr("It didn't answer"))
    }
    private suspend fun list(path: String) = ask(path).musicList("data")
    private fun song(o: JsonObject, on: JsonObject? = o["album"] as? JsonObject): Song? {
        val by = o["artist"] as? JsonObject
        return Song(o.musicText("id") ?: return null, o.musicText("title") ?: return null, ID, by?.musicText("name"), by?.musicText("id"), on?.musicText("title"), on?.musicText("id"),
            on?.musicText("cover_xl") ?: on?.musicText("cover_big"), (o.musicText("duration")?.toLongOrNull() ?: 0) * 1000, keepable = true)
    }

    /** The artist of [s], by the song itself: several go by one name (五月天 is Mayday, and so are others). Where it isn't known, the one so named, if only one is. */
    suspend fun artist(s: Song, name: String): String? {
        SongMatch.best(s, list("search?limit=15&q=" + encodePart(name + " " + SongMatch.sought(s.title))).mapNotNull { song(it) }).firstOrNull()?.artistId?.let { return it }
        val n = SongSort.plain(name).ifEmpty { return null }
        return list("search/artist?limit=10&q=" + encodePart(name)).filter { SongSort.plain(it.musicText("name").orEmpty()) == n }.singleOrNull()?.musicText("id")
    }
    /** The artist of [s] called [name], by the song alone: null where it isn't there, or is another's. */
    suspend fun artistOf(s: Song, name: String): String? {
        val n = SongSort.plain(name)
        return SongMatch.best(s, list("search?limit=15&q=" + encodePart(name + " " + SongMatch.sought(s.title))).mapNotNull { song(it) }).firstOrNull { SongSort.plain(it.artist.orEmpty()) == n }?.artistId
    }
    /** Who else is listened to by those who listen to them. */
    suspend fun alike(artist: String): List<MusicItem> = list("artist/${encodePart(artist)}/related?limit=20").mapNotNull { o -> MusicItem(MusicKind.Artist, o.musicText("id") ?: return@mapNotNull null, o.musicText("name") ?: return@mapNotNull null, ID, art = o.musicText("picture_big")) }
    /** Songs by them and by others like them, mixed: other ones at each asking. */
    suspend fun like(artist: String): List<Song> = list("artist/${encodePart(artist)}/radio?limit=40").mapNotNull { song(it) }
    suspend fun top(artist: String): List<Song> = list("artist/${encodePart(artist)}/top?limit=100").mapNotNull { song(it) }

    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    override suspend fun page(item: MusicItem): MusicPage {
        val at = encodePart(item.id)
        if (item.kind == MusicKind.Artist) {
            val o = ask("artist/$at"); val name = o.musicText("name") ?: item.name
            return MusicPage(item.copy(name = name, art = o.musicText("picture_big")), top(item.id), albums = list("artist/$at/albums?limit=50").mapNotNull { a ->
                MusicItem(MusicKind.Album, a.musicText("id") ?: return@mapNotNull null, a.musicText("title") ?: return@mapNotNull null, ID, a.musicText("release_date")?.take(4), a.musicText("cover_big")) }, banner = o.musicText("picture_xl"))
        }
        val o = ask("album/$at"); val by = (o["artist"] as? JsonObject)?.musicText("name")
        return MusicPage(item.copy(name = o.musicText("title") ?: item.name, sub = by ?: item.sub, art = o.musicText("cover_big") ?: item.art), (o["tracks"] as? JsonObject)?.musicList("data").orEmpty().mapNotNull { song(it, o) }, year = o.musicText("release_date")?.take(4)?.toIntOrNull(), banner = o.musicText("cover_xl"))
    }
    override suspend fun stream(t: Song) = finder.stream(t)
    override suspend fun keep(t: Song) = if (t.keepable) finder.keep(t) else null

    companion object { const val ID = "deezer-songs" }
}

/**
 * A radio from a song: it goes on, and songs like it follow, those by the same artist first, more of them put after as they run low. Which
 * they are, YouTube Music says, by the song ([YouTubeRadio]); where it knows none, Deezer, by its artist; else the same artist's, then the person's own of the same genre. One that no source here has is
 * passed over as its turn comes near ([MusicPlayer]): looking for all of them at once would be many searches for nothing.
 * One begins by itself where what was chosen ends ([goOn]), unless the person doesn't want it ([MusicFlow.similar]).
 */
class MusicRadio(private val store: Store, private val tube: YouTubeRadio, private val deezer: DeezerSongs) {
    private var job: Job? = null
    /** The song [job] looks for others like. */
    private var of: String? = null
    private val player get() = store.music.player
    private val wanted get() = store.music.tones.flow.similar
    /** Songs to follow the one playing are being looked for. */
    val looking get() = job?.isActive == true && (player.queue.radio != null || of == player.now?.key)

    fun start(s: Song) {
        // Looked for from before it plays: as its last song it would look for them itself ([goOn]).
        val play = player.now?.key != s.key
        job?.cancel(); of = s.key
        job = store.scope.launch(start = CoroutineStart.LAZY) {
            val got = like(s).filter(unlike(listOf(s)))
            // Gone on to something else meanwhile: that is left alone.
            if (player.now?.key != s.key) return@launch
            if (got.isEmpty()) { store.notice = tr("No songs like this one were found"); player.goesOn(s, got); return@launch }
            player.radio(s, got); store.notice = tr("Radio from {1}", s.title)
        }.also { it.start() }
        if (play) player.play(listOf(s))
    }

    /** The last song plays: those like it follow, unsaid. Not a station, a book, or a sound another app gave to play. */
    fun goOn() {
        val s = player.now ?: return
        if (!wanted || s.live || s.source == Books.SOURCE || store.ownSongs.passing(s) || job?.isActive == true && of == s.key) return
        job?.cancel(); of = s.key
        job = store.scope.launch {
            val all = player.queue.songs.toList(); val got = like(s)
            val new = withContext(Dispatchers.Default) { got.filter(unlike(all)) }
            player.goesOn(s, if (wanted) new else emptyList())
        }
    }

    /** More after those left, by the artists of those played last. */
    fun more() {
        if (job?.isActive == true) return
        val seed = player.queue.radio ?: return
        if (player.queue.likes.isNotEmpty() && !wanted) return
        job = store.scope.launch {
            val all = player.queue.songs.toList(); val new = unlike(all)
            val near = all.takeLast(12).filter { it.artist != null }.distinctBy { SongSort.plain(it.artist!!) }.shuffled().take(3)
            for (from in near + seed) {
                val got = like(from, own = false).filter(new); if (got.size < 3) continue
                if (player.queue.radio == seed) player.more(got)
                return@launch
            }
            player.more(emptyList())
        }
    }

    /** One that isn't any of [all], whichever source each is from. */
    private fun unlike(all: List<Song>): (Song) -> Boolean {
        fun of(s: Song) = SongSort.plain(SongMatch.title(s.title)) + "|" + SongSort.plain(YourSongs.lead(s.artist.orEmpty()))
        val seen = all.mapTo(HashSet(), ::of)
        return { !it.live && seen.add(of(it)) }
    }

    private suspend fun <T> tried(f: suspend () -> List<T>): List<T> = withTimeoutOrNull(10_000) { try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }.orEmpty()

    /** With [own], its artist's come first: a radio begins with them, and doesn't go back to one artist after another as it goes on. */
    internal suspend fun like(s: Song, own: Boolean = true): List<Song> {
        val by = store.music.artistOf(s)
        tried { tube.like(s, by, own) }.takeIf { it.isNotEmpty() }?.let { return it }
        val at = if (s.source == DeezerSongs.ID) s.artistId else by?.let { n -> tried { listOfNotNull(deezer.artist(s, n)) }.firstOrNull() }
        if (at != null) tried { deezer.like(at) }.takeIf { it.isNotEmpty() }?.let { l -> return if (own) l.sortedBy { it.artistId != at } else l }
        if (by != null) {
            if (at != null) tried { deezer.top(at) }.takeIf { it.size > 1 }?.let { return it.shuffled() }
            store.music.artistAt(s)?.let { i -> tried { store.music.sources.of(i.source)?.page(i)?.tracks.orEmpty() } }?.takeIf { it.size > 1 }?.let { return it.shuffled() }
        }
        val kept = store.music.yours.ready().songs
        return withContext(Dispatchers.Default) {
            val n = by?.let(SongSort::plain)
            kept.filter { x -> x.key != s.key && n != null && x.artist?.let { SongSort.plain(YourSongs.lead(it)) } == n }.shuffled() +
                kept.filter { x -> x.key != s.key && s.genre != null && x.genre.equals(s.genre, true) && (n == null || x.artist?.let { SongSort.plain(YourSongs.lead(it)) } != n) }.shuffled()
        }.take(40)
    }
}

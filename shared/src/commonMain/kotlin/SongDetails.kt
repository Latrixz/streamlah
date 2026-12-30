package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

/*
 * What the person says a song of theirs is (Edit details): its name, artist, album and cover, where its file says nothing or something
 * wrong. Kept here and synced, never written into the file. The song is shown so wherever it is; what it was before is kept, to go back to.
 */

/** A song as the person has it. [was]: as it was before. [picture]: one of their own, small, which [art] names ([OWN_PICK]). */
@Serializable @Immutable
data class SongDetails(
    val title: String, val artist: String? = null, val album: String? = null, val year: Int? = null, val track: Int? = null,
    val art: String? = null, val picture: String? = null, val was: Song,
) {
    val key get() = was.key
    /** [s] as the person has it. Its artist's and album's pages are the source's: gone where it is now another's. */
    fun over(s: Song): Song = s.copy(title = title, artist = artist, album = album, art = art, artistId = was.artistId.takeIf { artist == was.artist }, albumId = was.albumId.takeIf { album == was.album }).let { if (it == s) s else it }
    /** [s] as it was. */
    fun back(s: Song): Song = s.copy(title = was.title, artist = was.artist, album = was.album, art = was.art, artistId = was.artistId, albumId = was.albumId)
    /** Nothing in it is another than it was. */
    val same get() = year == null && track == null && over(was) == was
}

/** The address of a cover the person chose, by what is in it: the same on each of their devices ([OwnPictures] reads it from [SongDetails.picture]). */
const val OWN_PICK = "own:pick:"
private const val PICK_PX = 480
/** Letters of a chosen cover at most: sealed, it is well under the server's most for one entry. */
private const val PICK_MOST = 60_000

/** A picture chosen for a song: a square small enough to sync, as its text; null where it can't be read. */
fun chooseCover(bytes: ByteArray): String? {
    for (px in listOf(PICK_PX, 360, 256)) for (q in listOf(85, 75, 60)) {
        val text = Base64.encode(squarePhoto(bytes, px, q) ?: return null)
        if (text.length <= PICK_MOST) return text
    }
    return null
}
fun pickAddress(picture: String) = OWN_PICK + md5(picture)

/** Every song held here as the person has it. */
fun MusicSaved.detailed(): MusicSaved {
    if (details.isEmpty()) return this
    fun of(l: List<Song>) = songsOver(l)
    val l = of(liked); val r = of(recent); val p = lists.map { x -> of(x.songs).let { if (it === x.songs) x else x.copy(songs = it) } }
    return if (l === liked && r === recent && p.indices.all { p[it] === lists[it] }) this else copy(liked = l, recent = r, lists = p)
}
/** [l] with the songs the person said something of as they have them: [l] itself where there are none. */
fun MusicSaved.songsOver(l: List<Song>): List<Song> = if (details.isEmpty() || l.none { detailsFor(it)?.let { d -> d.over(it) !== it } == true }) l else l.map { detailsFor(it)?.over(it) ?: it }
/** These with [d] (or nothing said, null) of the song of [key]; what was said of it before is taken back. */
fun MusicSaved.saying(key: String, d: SongDetails?): MusicSaved {
    val old = details.firstOrNull { it.key == key }
    val left = copy(details = details.filter { it.key != key } + listOfNotNull(d))
    if (d != null || old == null) return left.detailed()
    fun of(l: List<Song>) = if (l.none { it.key == key }) l else l.map { if (it.key == key) old.back(it) else it }
    return left.copy(liked = of(liked), recent = of(recent), lists = lists.map { x -> of(x.songs).let { if (it === x.songs) x else x.copy(songs = it) } })
}

/** A song found for [DetailsFinder]. [from]: Apple's or Deezer's, by its [id] there. */
@Immutable data class DetailsFound(val title: String, val artist: String?, val album: String?, val year: Int?, val track: Int?, val art: String?, val ms: Long, val from: String, val id: String, /** Its cover, small: for the list. */ val small: String? = art) {
    /** As long as [s], within what two makers of one file differ by. */
    fun lasts(s: Song) = s.ms > 0 && ms > 0 && kotlin.math.abs(ms - s.ms) <= 2500
}

/** What a song may be, by its name: asked of Apple's store and Deezer, both open to anyone. Only the words searched for are sent. */
class DetailsFinder(private val platform: Platform) {
    private val agent = mapOf("User-Agent" to "Streamlah v$APP_VERSION (https://github.com/Latrixz/streamlah)", "Accept" to "application/json")

    /** Songs for [words], those as long as [s] first. Says it where neither answered. */
    suspend fun find(words: String, s: Song): List<DetailsFound> = coroutineScope {
        val asked = (stores(words).map { c -> async { answer { apple(words, c) } } } + async { answer { deezer(words) } }).awaitAll()
        if (asked.all { it == null }) throw MusicError(tr("It didn't answer"))
        val lists = asked.map { it.orEmpty() }
        // One of each in turn, the best of each first; of one that several have, the one that says most of it.
        val all = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .groupBy { listOf(it.title, it.artist.orEmpty(), it.album.orEmpty()).joinToString("|") { x -> SongSort.plain(x) + if ("live" in x.lowercase()) "~" else "" } }
            .values.map { l -> l.maxBy { (if (it.year != null) 1 else 0) + (if (it.art != null) 1 else 0) } }
        // Those as long as it is, so named, before the rest.
        val said = SongSort.plain(words)
        all.sortedBy { (if (it.lasts(s)) 0 else 2) + (if (SongSort.plain(it.title).let { t -> t.isNotEmpty() && t in said }) 0 else 1) }.take(20)
    }
    private suspend fun answer(f: suspend () -> List<DetailsFound>): List<DetailsFound>? = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** [f] with what its list didn't say: Deezer says a song's year and its place on the album on its own page alone. */
    suspend fun whole(f: DetailsFound): DetailsFound {
        if (f.from != DEEZER || f.year != null) return f
        val o = try { platform.send("https://api.deezer.com/track/${encodePart(f.id)}", agent, null, "GET").takeIf { it.ok }?.let { Json.parseToJsonElement(it.text) as? JsonObject } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return f
        return f.copy(year = year(o.musicText("release_date")), track = o.number("track_position"))
    }

    private suspend fun apple(words: String, country: String): List<DetailsFound> {
        val a = platform.send("https://itunes.apple.com/search?term=${encodePart(words)}&entity=song&limit=12&country=$country", agent, null, "GET")
        if (!a.ok) throw MusicError(tr("It didn't answer"))
        return (((Json.parseToJsonElement(a.text) as? JsonObject)?.get("results")) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val art = o.musicText("artworkUrl100")
            DetailsFound(o.musicText("trackName") ?: return@mapNotNull null, o.musicText("artistName"), o.musicText("collectionName")?.removeSuffix(" - Single")?.removeSuffix(" - EP"), year(o.musicText("releaseDate")), o.number("trackNumber"),
                art?.replace("100x100bb", "600x600bb"), (o.number("trackTimeMillis") ?: 0).toLong(), APPLE, o.musicText("trackId").orEmpty(), art)
        }
    }
    private suspend fun deezer(words: String): List<DetailsFound> {
        val a = platform.send("https://api.deezer.com/search?q=${encodePart(words)}&limit=12", agent, null, "GET")
        if (!a.ok) throw MusicError(tr("It didn't answer"))
        return ((Json.parseToJsonElement(a.text) as? JsonObject)?.get("data") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val album = o["album"] as? JsonObject
            DetailsFound(o.musicText("title") ?: return@mapNotNull null, (o["artist"] as? JsonObject)?.musicText("name"), album?.musicText("title"), null, null,
                album?.musicText("cover_xl") ?: album?.musicText("cover_big"), (o.number("duration") ?: 0) * 1000L, DEEZER, o.musicText("id") ?: return@mapNotNull null, album?.musicText("cover_medium"))
        }
    }
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
    private fun year(date: String?) = date?.take(4)?.toIntOrNull()?.takeIf { it > 1000 }

    companion object {
        const val APPLE = "apple"; const val DEEZER = "deezer"
        /** Apple's stores to ask: each knows the songs of its own languages by their own names, the American one hardly. */
        fun stores(words: String): List<String> = when {
            words.any { it in '\u3040'..'\u30ff' } -> listOf("JP")
            words.any { it in '\uac00'..'\ud7af' } -> listOf("KR")
            words.any { it in '\u4e00'..'\u9fff' } -> listOf("TW", "HK")
            words.any { it in '\u0e00'..'\u0e7f' } -> listOf("TH")
            words.any { it in '\u0900'..'\u0dff' } -> listOf("IN")
            words.any { it in '\u0400'..'\u04ff' } -> listOf("US", "KZ")
            words.any { it in '\u0600'..'\u06ff' } -> listOf("AE")
            else -> listOf("US")
        }
        /** What to search for: a song's name as its file has it, without what isn't its name ("after_the_rain_FINAL (1)"), and who by. */
        fun words(s: Song): String {
            val name = s.title.replace('_', ' ').replace(Regex("\\((\\d+|[^)]*(official|lyric|audio|video|kbps)[^)]*)\\)|\\[[^\\]]*]", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("^\\d{1,3}\\s*[.\\-)]\\s*"), "").replace(Regex("\\b(final|master|\\d{2,3} ?kbps|mp3)\\s*$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim().ifEmpty { s.title }
            return listOfNotNull(name, s.artist?.takeIf { a -> a.isNotBlank() && !Regex("(?i)<?unknown( artist)?>?").matches(a.trim()) }?.let(YourSongs::lead)).joinToString(" ")
        }
    }
}

/** Songs whose details can be edited: the person's own files and what they downloaded; not stations or books. */
fun Store.detailsOf(s: Song) = !s.live && s.source != Books.SOURCE && (s.source == OWN_SONGS || downloads.song(s)?.state == Saved2.Done)

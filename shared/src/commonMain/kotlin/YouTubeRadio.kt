package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/**
 * YouTube Music's own radio of a song: what those who play it play too, so a song in Chinese is followed by songs in Chinese. Asked as its
 * web page asks, without an account, for [MusicRadio] and for an artist's songs and who is like them ([ArtistFinder]). Its songs play from the sources that have them ([SongFinder]), as every
 * catalogue's, else from their own video ([YouTubeSound]); not among Music's sources.
 */
class YouTubeRadio(private val platform: Platform, private val finder: SongFinder, private val video: () -> MusicSource) : MusicSource {
    override val id = ID; override val name = "YouTube Music"; override val catalogue get() = true

    private suspend fun ask(what: String, more: JsonObjectBuilder.() -> Unit): JsonObject {
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB_REMIX"); put("clientVersion", VERSION); put("hl", "en") } }
            more()
        }
        val a = platform.send("https://music.youtube.com/youtubei/v1/$what?prettyPrint=false", heads, body.toString(), "POST")
        return (if (a.ok) Json.parseToJsonElement(a.text) as? JsonObject else null) ?: throw MusicError(tr("It didn't answer"))
    }

    /** [s] there; where it isn't, a song by the same artist. Null where neither is: a radio from another's song would be of other music. */
    internal suspend fun find(s: Song, by: String?): Song? {
        if (s.source == ID || s.source == YouTubeSound.SOURCE) return s
        val found = ask("search") { put("query", listOfNotNull(by, SongMatch.sought(s.title)).joinToString(" ")); put("params", SONGS) }.every("musicResponsiveListItemRenderer").mapNotNull(::listed)
        SongMatch.best(s, found).firstOrNull()?.let { return it }
        // Written another way there (simplified for traditional, an artist's other name): among the first, and as long.
        found.take(3).firstOrNull { s.ms > 0 && it.ms > 0 && kotlin.math.abs(it.ms - s.ms) <= 2_000 }?.let { return it }
        val n = by?.let(SongSort::plain)?.ifEmpty { null } ?: return null
        return found.firstOrNull { x -> x.artist?.let { a -> (SongMatch.artists(a) + a).any { SongSort.plain(it) == n } } == true }
    }

    /** Songs like [s]; with [own], those by its own artist come first, then the others, each as YouTube Music orders them. */
    suspend fun like(s: Song, by: String?, own: Boolean): List<Song> {
        val at = find(s, by) ?: return emptyList()
        val all = ask("next") { put("videoId", at.id); put("playlistId", "RDAMVM" + at.id); put("isAudioOnly", true) }.every("playlistPanelVideoRenderer").mapNotNull(::queued)
        val whose = all.firstOrNull { it.first.id == at.id }?.second
        return (if (own && whose != null) all.sortedBy { it.second != whose } else all).map { it.first }.filter { it.id != at.id }.distinctBy { it.id }
    }

    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    private suspend fun browse(id: String) = ask("browse") { put("browseId", id) }
    /**
     * Who sings [songs] there: the one called [name] on a song that is the same one. Written another way there (Jay Chou for 周杰倫), the one whom
     * two of the songs are by. Null where it isn't sure: several go by one name.
     */
    internal suspend fun artist(songs: List<Song>, name: String): String? {
        val n = SongSort.plain(name); val near = HashSet<String>()
        for (s in songs.take(3)) {
            val found = ask("search") { put("query", name + " " + SongMatch.sought(s.title)); put("params", SONGS) }.every("musicResponsiveListItemRenderer").mapNotNull { o -> listed(o)?.let { it to by(o) } }
            val best = SongMatch.best(s, found.map { it.first }).map { b -> found.first { it.first === b } }
            best.firstNotNullOfOrNull { b -> b.second.firstOrNull { SongSort.plain(it.first) == n } }?.let { return it.second }
            val other = best.firstOrNull() ?: found.take(3).firstOrNull { s.ms > 0 && it.first.ms > 0 && kotlin.math.abs(it.first.ms - s.ms) <= 2_000 }
            other?.second?.singleOrNull()?.let { if (!near.add(it.second)) return it.second }
        }
        return null
    }
    /** All the songs listed of the artist [id], with how often each was played, and who their fans also like. */
    suspend fun whole(id: String): Pair<List<Pair<Song, Long?>>, List<MusicItem>> {
        val p = browse(id); val top = p.every("musicShelfRenderer").firstOrNull { it.every("musicResponsiveListItemRenderer").isNotEmpty() }
        val all = top?.runs("title")?.firstNotNullOfOrNull { it.leads() }?.let { l -> try { rows(l) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }?.takeIf { it.isNotEmpty() }
        return (all ?: top?.every("musicResponsiveListItemRenderer").orEmpty().mapNotNull(::row)).distinctBy { it.first.id } to
            p.cards("Fans might also like").mapNotNull { card(it, MusicKind.Artist, "UC") }.filter { it.id != id }.distinctBy { it.id }
    }
    /** Every song of a list, page after page of it. */
    private suspend fun rows(id: String): List<Pair<Song, Long?>> = buildList {
        val p = browse(id); var at: JsonObject = p.every("musicPlaylistShelfRenderer").firstOrNull() ?: p
        for (i in 0 until PAGES) {
            val here = at.every("musicResponsiveListItemRenderer").mapNotNull(::row); addAll(here)
            val next = at.every("continuationCommand").firstNotNullOfOrNull { it.musicText("token") }; if (here.isEmpty() || next == null) break
            // What came is shown, though the rest doesn't.
            at = try { ask("browse") { put("continuation", next) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { break }
        }
    }

    override suspend fun page(item: MusicItem): MusicPage {
        if (item.kind == MusicKind.Artist) {
            val p = browse(item.id); val head = p["header"]
            val top = p.every("musicShelfRenderer").firstOrNull().let { it?.every("musicResponsiveListItemRenderer").orEmpty().mapNotNull(::row) }.map { it.first }
            val albums = (p.cards("Albums") + p.cards("Singles & EPs")).mapNotNull { card(it, MusicKind.Album, "MPRE") }.distinctBy { it.id }
            if (top.isEmpty() && albums.isEmpty()) throw MusicError(tr("Nothing found"))
            val said = (head as? JsonObject)?.values?.firstNotNullOfOrNull { it as? JsonObject }; val art = said?.let(::art)
            return MusicPage(item.copy(name = said?.runs("title")?.firstOrNull()?.musicText("text") ?: item.name, art = item.art ?: art), top,
                said?.runs("description")?.joinToString("") { it.musicText("text").orEmpty() }?.ifBlank { null }, albums = albums, banner = art)
        }
        val p = browse(item.id); val head = p.every("musicResponsiveHeaderRenderer").firstOrNull(); val art = head?.let(::art) ?: item.art
        val name = head?.runs("title")?.firstOrNull()?.musicText("text") ?: item.name; val whose = head?.runs("straplineTextOne").orEmpty().filter { it.leads() != null }; val by = whose.mapNotNull { it.musicText("text") }.joinToString(", ").ifEmpty { null }
        // An album's lines say who sings only where it is another than the album's own, and have no picture.
        val songs = (p.every("musicShelfRenderer").firstOrNull() ?: p).every("musicResponsiveListItemRenderer").mapNotNull(::row).map { (s, _) ->
            s.copy(artist = s.artist ?: by, artistId = s.artistId ?: whose.firstOrNull()?.leads().takeIf { s.artist == null }, album = s.album ?: name, albumId = s.albumId ?: item.id, art = s.art ?: art) }
        if (songs.isEmpty()) throw MusicError(tr("Nothing found"))
        return MusicPage(item.copy(name = name, sub = by ?: item.sub, art = art), songs, year = head?.runs("subtitle")?.firstNotNullOfOrNull { it.musicText("text")?.takeIf { y -> Regex("\\d{4}").matches(y) }?.toInt() }, banner = art)
    }
    override suspend fun stream(t: Song) = orVideo({ finder.stream(t) }) { it.stream(t) }!!
    override suspend fun keep(t: Song) = orVideo({ finder.keep(t) }) { it.keep(t) }
    /** From a source that has it, else its video's sound; where that fails too, it is none's ([SongNotFound]), and is passed over. */
    private suspend fun orVideo(first: suspend () -> MusicStream, then: suspend (MusicSource) -> MusicStream?): MusicStream? = try { first() } catch (e: SongNotFound) {
        try { then(video()) } catch (c: CancellationException) { throw c } catch (_: Throwable) { null } ?: throw e
    }

    companion object {
        const val ID = "youtube-radio"
        /** Of a list, a hundred songs each. */
        private const val PAGES = 10
        private const val VERSION = "1.20261201.01.00"
        /** Songs alone, not videos, albums or lists. */
        private const val SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="
        private val heads = mapOf("Content-Type" to "application/json", "User-Agent" to "Mozilla/5.0", "Origin" to "https://music.youtube.com")

        /** Every [k] in it, however deep, in its order. */
        private fun JsonElement.every(k: String): List<JsonObject> = buildList {
            fun go(e: JsonElement) { when (e) {
                is JsonObject -> e.forEach { (n, v) -> if (n == k && v is JsonObject) add(v) else go(v) }
                is JsonArray -> e.forEach(::go)
                else -> {}
            } }
            go(this@every)
        }
        private fun JsonObject.runs(k: String) = (this[k] as? JsonObject)?.musicList("runs").orEmpty()
        private fun JsonObject.leads() = ((this["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject)?.musicText("browseId")
        private fun ms(x: String?) = x?.trim()?.takeIf { Regex("\\d+(:\\d\\d)+").matches(it) }?.split(":")?.fold(0L) { a, n -> a * 60 + n.toLong() }?.times(1000) ?: 0
        private fun art(o: JsonObject) = o.every("thumbnail").firstNotNullOfOrNull { t -> (listOf(t) + t.every("thumbnail")).firstNotNullOfOrNull { it.musicList("thumbnails").lastOrNull()?.musicText("url") } }?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")

        /** A song of its [id], [title] and what is said under it: its artists, its album, its length. And whose it is there, one id however they are written. */
        private fun song(o: JsonObject, id: String?, title: String?, under: List<JsonObject>, long: String?): Pair<Song, String?>? {
            val by = under.filter { it.leads()?.startsWith("UC") == true }
            val on = under.firstOrNull { it.leads()?.startsWith("MPRE") == true }
            val names = by.mapNotNull { it.musicText("text") }.ifEmpty { listOfNotNull(under.firstOrNull { it !== on }?.musicText("text")) }
            return Song(id ?: return null, title ?: return null, ID, names.joinToString(", ").ifEmpty { null }, by.firstOrNull()?.leads(), on?.musicText("text"), on?.leads(),
                art = art(o), ms = ms(long), keepable = true) to by.firstOrNull()?.leads()
        }
        private fun lines(o: JsonObject) = o.musicList("flexColumns").map { (it["musicResponsiveListItemFlexColumnRenderer"] as? JsonObject)?.runs("text").orEmpty() }
        /** Who [o] is by there, and their pages. */
        private fun by(o: JsonObject) = lines(o).getOrNull(1).orEmpty().mapNotNull { r -> r.leads()?.takeIf { it.startsWith("UC") }?.let { (r.musicText("text") ?: return@mapNotNull null) to it } }
        /** A song in a list: its name, its artists, how often it was played, its album; and its length at the end. */
        private fun row(o: JsonObject): Pair<Song, Long?>? {
            val l = lines(o); val long = o.musicList("fixedColumns").firstNotNullOfOrNull { (it["musicResponsiveListItemFixedColumnRenderer"] as? JsonObject)?.runs("text")?.firstOrNull()?.musicText("text") }
            val s = song(o, o.every("watchEndpoint").firstNotNullOfOrNull { it.musicText("videoId") }, l.firstOrNull()?.firstOrNull()?.musicText("text"), l.drop(1).flatten().filter { it.leads() != null }.ifEmpty { l.getOrNull(1).orEmpty() }, long)?.first ?: return null
            return s to l.drop(2).firstNotNullOfOrNull { c -> c.firstOrNull()?.musicText("text")?.let(::plays) }
        }
        /** "5.9B plays" as 5,900,000,000. */
        internal fun plays(x: String): Long? = Regex("([\\d.,]+)\\s*([KMB]?) (?:plays?|views?)").matchEntire(x.trim())?.let { m ->
            val unit = when (m.groupValues[2]) { "K" -> 1_000L; "M" -> 1_000_000L; "B" -> 1_000_000_000L; else -> 1L }
            if (unit == 1L) m.groupValues[1].replace(",", "").toLongOrNull() else m.groupValues[1].replace(",", "").toDoubleOrNull()?.let { (it * unit).toLong() }
        }
        /** The cards of the row called [name]. */
        private fun JsonObject.cards(name: String) = every("musicCarouselShelfRenderer").filter { c -> c.every("musicCarouselShelfBasicHeaderRenderer").firstOrNull()?.runs("title")?.firstOrNull()?.musicText("text") == name }.flatMap { it.every("musicTwoRowItemRenderer") }
        private fun card(o: JsonObject, kind: MusicKind, begins: String): MusicItem? = MusicItem(kind, o.leads()?.takeIf { it.startsWith(begins) } ?: return null, o.runs("title").firstOrNull()?.musicText("text") ?: return null, ID,
            if (kind == MusicKind.Album) o.runs("subtitle").firstNotNullOfOrNull { it.musicText("text")?.takeIf { y -> Regex("\\d{4}").matches(y) } } else null, art(o))
        private fun listed(o: JsonObject): Song? {
            val lines = lines(o)
            val under = lines.getOrNull(1).orEmpty()
            return song(o, o.every("watchEndpoint").firstNotNullOfOrNull { it.musicText("videoId") }, lines.firstOrNull()?.firstOrNull()?.musicText("text"), under, under.lastOrNull()?.musicText("text"))?.first
        }
        /** One of a radio; not what anyone put up of another's song (UGC). */
        private fun queued(o: JsonObject): Pair<Song, String?>? {
            if (o.every("watchEndpointMusicConfig").firstOrNull()?.musicText("musicVideoType")?.endsWith("_UGC") == true) return null
            return song(o, o.musicText("videoId"), o.runs("title").firstOrNull()?.musicText("text"), o.runs("longBylineText"), o.runs("lengthText").firstOrNull()?.musicText("text"))
        }
    }
}

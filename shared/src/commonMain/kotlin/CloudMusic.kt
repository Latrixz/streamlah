package com.streamlah

/*
 * An extension of music (CloudStream's kind Music: SimpMusic's YouTube Music) as one of Music's sources, beside Audius and radio:
 * its Home's rows, its search, a card's songs as tracks, a song played in Music's player from the link it gives.
 * What it gives is a film's (titles, a page with episodes, links), read as music is: its cards' addresses and tags say album,
 * artist, playlist or song; an episode is a song, its plot its length and artist ("4 minutes, 30 seconds • 周杰倫 • 210M plays").
 */

/** What a CloudStream or SkyStream source is: one of Music's where it says it has music. */
val Source.music get() = manga == null && !novel && !anime && !myo && addon == null && server == null && types.any { it == "Music" }

class CloudMusic(private val store: Store, val source: Source) : MusicSource {
    override val id = ID + source.id
    override val name get() = source.name
    override val playsFirst get() = 2

    companion object {
        const val ID = "cloud:"

        /** What a card is, by its address (YouTube Music's /album/, /channel/, /playlist, watch?v=) or its page's tags; null for a song. */
        fun kindOf(url: String, tags: List<String> = emptyList()): MusicKind? {
            val u = url.lowercase()
            val said = tags.map { it.lowercase() }
            return when {
                "song" in said || "track" in said || Regex("watch\\?v=|/watch/|/track/|/song/|youtu\\.be/").containsMatchIn(u) -> null
                "album" in said || "single" in said || "ep" in said || Regex("/album|/browse/mpre|/release/").containsMatchIn(u) -> MusicKind.Album
                "artist" in said || Regex("/channel/|/artist|/user/|/@").containsMatchIn(u) -> MusicKind.Artist
                else -> MusicKind.Playlist
            }
        }

        private val time = Regex("^(?:(\\d+) hours?,? ?)?(?:(\\d+) minutes?,? ?)?(?:(\\d+) seconds?)?$", RegexOption.IGNORE_CASE)
        private val clock = Regex("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})$")
        /** A length as a plot says it: "4 minutes, 30 seconds", "1 hour, 3 minutes", "3:45". */
        fun msOf(part: String): Long? {
            val p = part.trim()
            clock.matchEntire(p)?.let { m -> return ((m.groupValues[1].toLongOrNull() ?: 0) * 3600 + m.groupValues[2].toLong() * 60 + m.groupValues[3].toLong()) * 1000 }
            val m = time.matchEntire(p)?.takeIf { p.isNotEmpty() && it.groupValues.drop(1).any(String::isNotEmpty) } ?: return null
            return ((m.groupValues[1].toLongOrNull() ?: 0) * 3600 + (m.groupValues[2].toLongOrNull() ?: 0) * 60 + (m.groupValues[3].toLongOrNull() ?: 0)) * 1000
        }
        /** What a part of a plot is that isn't who sings: plays, views, a count of songs, a year, the card's kind. */
        private val notWho = Regex("^(\\d[\\d.,]*[KMB]? (plays|views|songs|tracks|subscribers|monthly audience|likes)|\\d{4}|album|single|ep|playlist|chart|song|video)$", RegexOption.IGNORE_CASE)
        /** A song's length and who sings it, from its plot: its parts between "•". */
        fun facts(plot: String?): Pair<Long, String?> {
            val parts = plot?.split('•', '·')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val ms = parts.firstNotNullOfOrNull { msOf(it) } ?: 0
            val who = parts.firstOrNull { msOf(it) == null && !notWho.matches(it) && it.length <= 80 }
            return ms to who
        }
        /** What a page says of itself, without its counts and kind ("Playlist • 2026 • 49 songs • 3 hours • Slow-burning pop": "Slow-burning pop"). */
        fun aboutOf(plot: String?): String? = plot?.split('•')?.map { it.trim() }
            ?.filter { it.isNotEmpty() && msOf(it) == null && !notWho.matches(it) }?.joinToString(" • ")?.ifEmpty { null }
    }

    private fun title(url: String, name: String, art: String? = null) = Title(name, url, source.id, art, source.headers, "Music")

    private fun song(t: Title) = Song(t.url, t.name, id, art = t.poster, keepable = true)
    private fun item(t: Title, kind: MusicKind) = MusicItem(kind, t.url, t.name, id, art = t.poster)

    private fun song(e: Episode, page: Details, kind: MusicKind?): Song {
        val (ms, who) = facts(e.plot)
        val by = facts(page.plot).second
        val album = page.title.name.takeIf { kind == MusicKind.Album }
        val artist = who ?: if (kind == MusicKind.Artist) page.title.name else if (kind == MusicKind.Album) by else null
        return Song(e.data, e.name?.trim()?.ifEmpty { null } ?: page.title.name, id, artist = artist, album = album,
            albumId = page.title.url.takeIf { kind == MusicKind.Album }, art = e.poster ?: page.title.poster, ms = ms, keepable = true)
    }

    override suspend fun home(): List<MusicShelf> = store.rowsFor(source).mapNotNull { r ->
        val songs = r.items.filter { kindOf(it.url) == null }
        val cards = r.items.mapNotNull { t -> kindOf(t.url)?.let { item(t, it) } }
        if (songs.isEmpty() && cards.isEmpty()) null else MusicShelf(r.name, songs.map(::song), cards)
    }

    override suspend fun search(query: String): MusicFound {
        val got = store.search(source, query)?.items.orEmpty()
        val cards = got.mapNotNull { t -> kindOf(t.url)?.let { item(t, it) } }
        return MusicFound(
            tracks = got.filter { kindOf(it.url) == null }.map(::song),
            albums = cards.filter { it.kind == MusicKind.Album }, artists = cards.filter { it.kind == MusicKind.Artist },
            playlists = cards.filter { it.kind == MusicKind.Playlist },
        )
    }

    override suspend fun page(item: MusicItem): MusicPage {
        val d = store.details(title(item.id, item.name, item.art))
        val kind = kindOf(item.id, d.tags) ?: item.kind
        val tracks = d.episodes.ifEmpty { listOfNotNull(d.movieData?.let { Episode(item.name, null, null, it, item.art, d.plot, null) }) }
            .map { e -> song(e, d, kind) }.distinctBy { it.id }
        val related = d.related.mapNotNull { t -> kindOf(t.url)?.let { item(t, it) } }
        return MusicPage(item.copy(art = item.art ?: d.title.poster), tracks, about = aboutOf(d.plot)?.takeIf { kind == MusicKind.Artist || it.length > 40 }, year = d.title.year,
            albums = related.filter { it.kind == MusicKind.Album }, playlists = related.filter { it.kind != MusicKind.Album }, banner = d.background)
    }

    override suspend fun stream(t: Song) = at(t, store.music.tones.quality)
    private suspend fun at(t: Song, good: SoundQuality): MusicStream {
        val links = store.links(title(t.id, t.title, t.art), t.id).links
        val l = good.of(links.filter { !it.drm && !it.torrent }.sortedByDescending { it.quality }.distinctBy { it.quality }) ?: throw MusicError(tr("No streams found"))
        return MusicStream(l.url, l.headers)
    }

    override suspend fun keep(t: Song) = at(t, SoundQuality.Best)
}

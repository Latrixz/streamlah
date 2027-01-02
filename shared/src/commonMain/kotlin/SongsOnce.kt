package com.streamlah

import androidx.compose.runtime.Immutable

/*
 * Music's search with each song once, however many sources have it ([SongMatch.same]), the best of what was typed first. What a source
 * answers joins the lines there are; the lines shown stay where they are, and what is new goes under them.
 */

/** A song at one source: [turn], where that source comes among the person's; [rank], where the song came in its answer. [lists]: the source has no sound of its own. */
@Immutable data class SongAt(val song: Song, val name: String, val turn: Int, val rank: Int, val lists: Boolean)
/** A song found, once. [face] is how it is shown, the same as long as it is; [at] is everywhere it is, where it plays from first. */
@Immutable data class OneSong(val key: String, val face: Song, val at: List<SongAt>) {
    val plays get() = at.first().song
}
@Immutable data class ThingAt(val item: MusicItem, val name: String, val turn: Int, val rank: Int)
/** An album, artist or playlist found, once. */
@Immutable data class OneThing(val key: String, val face: MusicItem, val at: List<ThingAt>)
/** All a search found. [best]: the one most like what was typed, a song or an artist, and not among the others. */
@Immutable data class FoundOnce(val songs: List<OneSong> = emptyList(), val artists: List<OneThing> = emptyList(), val albums: List<OneThing> = emptyList(), val playlists: List<OneThing> = emptyList(), val stations: List<Song> = emptyList(), val best: OneSong? = null, val star: OneThing? = null) {
    val empty get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && stations.isEmpty() && best == null && star == null
}

/** Joins the answers of one search for [typed], as they come. [chosen]: the person put their sources in an order, which settles what fits equally well; else what more sources have, and have higher up, is first. */
class SongJoiner(private val typed: String, private val chosen: Boolean, /** The person's own that were found: shown above, so not again. */ private val mine: List<Song> = emptyList()) {
    private class One(val key: String, val face: Song, val fit: Int, var hers: Boolean) { val at = ArrayList<SongAt>() }
    private class Thing(val key: String, val face: MusicItem, val fit: Int) { val at = ArrayList<ThingAt>() }
    private val songs = ArrayList<One>(); private val filed = HashMap<String, ArrayList<One>>()
    private val things = ArrayList<Thing>(); private val stations = LinkedHashMap<String, Pair<Int, Song>>()
    private val own = HashMap<String, ArrayList<Song>>().also { m -> for (s in mine) for (f in SongMatch.files(s)) m.getOrPut(f) { ArrayList() } += s }
    private val ownKeys = mine.mapTo(HashSet()) { it.key }

    fun add(id: String, name: String, turn: Int, lists: Boolean, found: MusicFound) {
        found.tracks.forEachIndexed { i, s ->
            if (s.live) { stations.getOrPut(s.key) { turn to s }; return@forEachIndexed }
            val files = SongMatch.files(s); val there = files.flatMap { filed[it].orEmpty() }.distinct()
            val one = there.firstOrNull { o -> o.at.all { it.song.key == s.key || SongMatch.same(it.song, s) } }
                ?: One(s.key, s, SongMatch.fit(typed, s), s.key in ownKeys || files.any { f -> own[f].orEmpty().any { SongMatch.same(it, s) } }).also { o -> if (songs.any { it.key == o.key }) return@forEachIndexed; songs += o }
            for (f in files) filed.getOrPut(f) { ArrayList() }.let { if (one !in it) it += one }
            // A source that has it twice (the single, and on its album): its first.
            if (one.at.none { it.song.source == id }) one.at += SongAt(s, name, turn, i, lists)
        }
        for (s in found.stations) stations.getOrPut(s.key) { turn to s }
        for (l in listOf(found.artists, found.albums, found.playlists)) l.forEachIndexed { i, x ->
            val one = things.firstOrNull { t -> t.key == x.key || t.at.none { it.item.source == id } && same(t, x) } ?: Thing(x.key, x, SongMatch.fit(typed, x.name)).also { things += it }
            if (one.at.none { it.item.source == id }) one.at += ThingAt(x, name, turn, i)
        }
    }
    /**
     * An album is another's where its whole name ("Deluxe" and all) and its maker are; an artist, where a song of theirs is at both sources, as
     * two can share a name. Playlists are their makers' own: never.
     */
    private fun same(t: Thing, x: MusicItem): Boolean = t.face.kind == x.kind && SongMatch.sameName(t.face.name, x.name) && when (x.kind) {
        MusicKind.Album -> t.at.all { SongMatch.sameMaker(it.item.sub, x.sub) }
        MusicKind.Artist -> t.at.any { a -> songs.any { o -> o.at.any { by(it.song, a.item) } && o.at.any { by(it.song, x) } } }
        else -> false
    }
    private fun by(s: Song, a: MusicItem) = s.source == a.source && if (s.artistId != null) s.artistId == a.id else SongMatch.artists(s.artist).any { SongMatch.sameName(it, a.name) }

    /** As it is now. What [was] shown stays as it was, the first [sight] songs of it. */
    fun now(was: FoundOnce? = null, sight: Int = Int.MAX_VALUE): FoundOnce {
        val order = if (chosen) compareByDescending<One> { it.fit }.thenBy { o -> o.at.minOf { it.turn } }.thenBy { o -> o.at.minBy { it.turn }.rank }
            else compareByDescending<One> { it.fit }.thenByDescending { it.at.size }.thenBy { o -> o.at.minOf { it.rank } }.thenBy { o -> o.at.minOf { it.turn } }
        val others = compareByDescending<Thing> { it.fit }.thenByDescending { if (chosen) 0 else it.at.size }.thenBy { t -> if (chosen) t.at.minOf { it.turn } else 0 }.thenBy { t -> t.at.minOf { it.rank } }.thenBy { t -> t.at.minOf { it.turn } }
        fun of(o: One) = OneSong(o.key, if (o.face.ms > 0) o.face else o.face.copy(ms = o.at.firstOrNull { it.song.ms > 0 }?.song?.ms ?: 0), o.at.sortedWith(compareBy({ it.lists }, { it.turn })))
        fun of(t: Thing) = OneThing(t.key, t.face, t.at.sortedBy { it.turn })
        fun <T> kept(all: List<T>, before: List<String>, key: (T) -> String): List<T> { if (before.isEmpty()) return all; val by = all.associateBy(key); val top = before.mapNotNull { by[it] }; val there = before.toSet(); return top + all.filter { key(it) !in there } }
        val ranked = kept(songs.filter { !it.hers }.sortedWith(order), listOfNotNull(was?.best?.key) + was?.songs.orEmpty().take(sight).map { it.key }) { it.key }
        val named = things.filter { it.face.kind == MusicKind.Artist }.sortedWith(others)
        // Who was typed, rather than a song: theirs are more than the songs so called.
        val star = if (was != null && !was.empty) was.star?.let { w -> named.firstOrNull { it.key == w.key } } else named.firstOrNull()?.takeIf { a -> a.fit == 10 && songs.count { o -> o.at.any { by(it.song, a.face) } || SongMatch.artists(o.face.artist).any { SongMatch.sameName(it, a.face.name) } } > songs.count { SongMatch.sameName(SongMatch.title(it.face.title), typed) } }
        val best = if (was != null && !was.empty) was.best?.let { w -> ranked.firstOrNull { it.key == w.key } } else ranked.firstOrNull()?.takeIf { star == null && it.fit >= 5 && songs.none { o -> o.hers && o.fit >= it.fit } }
        fun list(k: MusicKind, before: List<OneThing>?) = kept(things.filter { it.face.kind == k && it !== star }.sortedWith(others), before.orEmpty().map { it.key }) { it.key }.map(::of)
        return FoundOnce(ranked.filter { it !== best }.map(::of), list(MusicKind.Artist, was?.artists), list(MusicKind.Album, was?.albums), list(MusicKind.Playlist, was?.playlists),
            stations.values.sortedBy { it.first }.map { it.second }.let { all -> kept(all, was?.stations.orEmpty().map { it.key }) { it.key } }, best?.let(::of), star?.let(::of))
    }
}

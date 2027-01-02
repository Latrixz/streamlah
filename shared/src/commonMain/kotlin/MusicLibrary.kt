package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** One of the person's own playlists. */
@Serializable @Immutable
data class OwnPlaylist(val id: String, val name: String, val songs: List<Song> = emptyList(), val at: Long = 0, /** Filled with friends ([SharedLists]): its songs come from its own server, not from the person's sync. */ val shared: Boolean = false)

/** A profile's music: liked songs, its own playlists, artists followed, albums and playlists saved, and what was played lately. */
@Serializable @Immutable
data class MusicSaved(
    val liked: List<Song> = emptyList(), val lists: List<OwnPlaylist> = emptyList(),
    val following: List<MusicItem> = emptyList(), val kept: List<MusicItem> = emptyList(),
    val recent: List<Song> = emptyList(),
    /** Lists kept downloaded on every device: a playlist's id, or [LIKED]. A song put in one later downloads too. */
    val keptDown: List<String> = emptyList(),
    /** How songs downloaded elsewhere come here ([MusicChoices]). */
    val choices: MusicChoices = MusicChoices(),
    /** Songs' words the person chose, pasted or moved in time ([SongWords]). */
    val words: List<SongWords> = emptyList(),
    /** What the person says songs of theirs are ([SongDetails]). */
    val details: List<SongDetails> = emptyList(),
    /** Playlists kept first, by their ids. */
    val pinned: List<String> = emptyList(),
    /** The sources in the person's order, and those hidden. */
    val sources: SourceOrder = SourceOrder(),
    /** What Music showed last ([MusicStore.shown]): this device's own, never synced. */
    val shown: String? = null,
    /** Sounds the person saved ([SongSound]): which is on is each device's own. */
    val sounds: List<SongSound> = emptyList(),
    /** Looks of the player they made, and the one chosen: one of these by its id, or a [PlayerLook]'s name; empty for the first. */
    val looks: List<OwnLook> = emptyList(), val look: String = "",
    /** How songs follow each other, and whether they are as loud as each other. */
    val flow: MusicFlow = MusicFlow(),
    /** What is shown under the lines of songs. */
    val under: LyricsShown = LyricsShown(),
    /** Of playlists shared with friends ([SharedLists]), by id: when they were last looked at, and those left for good. */
    val sharedSeen: Map<String, Long> = emptyMap(), val sharedLeft: List<String> = emptyList(),
) {
    /** The playlists as they are shown: the pinned first. */
    val listsShown by lazy(LazyThreadSafetyMode.PUBLICATION) { if (pinned.isEmpty()) lists else lists.sortedBy { it.id !in pinned } }
    private val detailsBy by lazy(LazyThreadSafetyMode.PUBLICATION) { details.associateBy { it.key } }
    fun detailsFor(s: Song) = if (details.isEmpty()) null else detailsBy[s.key]
    private val wordsOf by lazy(LazyThreadSafetyMode.PUBLICATION) { words.associateBy { it.key } }
    fun wordsFor(s: Song) = wordsOf[s.key]
    /** Asked for each line of a list: looked up, never searched for. */
    private val likedKeys by lazy(LazyThreadSafetyMode.PUBLICATION) { liked.mapTo(HashSet(liked.size * 2)) { it.key } }
    fun likes(s: Song) = s.key in likedKeys
    fun follows(i: MusicItem) = following.any { it.key == i.key } || kept.any { it.key == i.key }
    /** What is here, with what [b] has that isn't (restoring a backup): nothing here is lost. */
    fun merged(b: MusicSaved) = MusicSaved(
        liked + b.liked.filter { x -> liked.none { it.key == x.key } },
        // One shared now is as its people have it; one that was, when the backup was made, is the person's own (until the server says they are in it).
        lists.map { l -> if (l.shared) l else b.lists.firstOrNull { it.id == l.id }?.let { o -> l.copy(songs = l.songs + o.songs.filter { x -> l.songs.none { it.key == x.key } }) } ?: l } + b.lists.filter { o -> lists.none { it.id == o.id } }.map { it.copy(shared = false) },
        following + b.following.filter { x -> following.none { it.key == x.key } },
        kept + b.kept.filter { x -> kept.none { it.key == x.key } },
        (recent + b.recent.filter { x -> recent.none { it.key == x.key } }).take(RECENT),
        (keptDown + b.keptDown).distinct(), choices,
        words + b.words.filter { x -> words.none { it.key == x.key } },
        details + b.details.filter { x -> details.none { it.key == x.key } },
        (pinned + b.pinned).distinct(), sources.takeIf { it != SourceOrder() } ?: b.sources, shown ?: b.shown,
        sounds + b.sounds.filter { x -> sounds.none { it.id == x.id } }, looks + b.looks.filter { x -> looks.none { it.id == x.id } }, look.ifEmpty { b.look }, flow.takeIf { it != MusicFlow() } ?: b.flow, under.takeIf { it != LyricsShown() } ?: b.under,
        b.sharedSeen + sharedSeen, sharedLeft,
    ).detailed()
    companion object { const val RECENT = 50 }
}

/** What the person set of a song's words ([key]: the song's): other ones than those found by themselves ([text], from [from]; their own where that is null), and how much later they come ([shift], ms). */
@Serializable @Immutable
data class SongWords(val key: String, val text: String? = null, val from: String? = null, val shift: Long = 0) {
    companion object { /** Longer than any song's. */ const val MOST = 20_000 }
}

/** Music's sources as the person put them ([order], by id; ones added since come after), and those they hid: left out of the list and of the search. */
@Serializable @Immutable
data class SourceOrder(val order: List<String> = emptyList(), val hidden: List<String> = emptyList()) {
    /** [all] in this order; until it is chosen, those the person added first, then Audius and radio. */
    fun of(all: List<MusicSource>) = if (order.isEmpty()) all.sortedBy { if (it.id == Audius.ID) 1 else if (it.id == RadioBrowser.ID) 2 else 0 }
        else all.sortedBy { s -> order.indexOf(s.id).let { if (it < 0) order.size else it } }
}

/** The person's choices of their music's downloads: the same on each of their devices. */
@Serializable @Immutable
data class MusicChoices(
    /** A song kept from the Browser on another device (a website's file, a YouTube video's sound) is downloaded here too, from where it came. */
    val fromOthers: Boolean = true,
    /** An audio file downloaded in the Browser is a song in Music (in its Browser playlist), not a file alone. */
    val fromBrowser: Boolean = true,
    /** How each page of Your music is looked at ([YoursView]), by its name. */
    val views: Map<String, String> = emptyMap(),
)

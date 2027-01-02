package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

/**
 * What the app is about at the moment: Home, its sources and Keep watching, Explore and Search are each one's own.
 * [word] is its name, [short] what the navigation's button says; [tint] its colour, in the switcher and the room's light.
 */
@Serializable
enum class Media(val word: String, val short: String, val tint: Long) {
    Films("Movies & Dramas", "Movies", 0xFFFF6A4D), Shorts("Shorts", "Shorts", 0xFF2FCFC0), Anime("Anime", "Anime", 0xFFB25CFF), Manga("Manga", "Manga", 0xFFFF5D8F),
    Novels("Novels", "Novels", 0xFFFFB84D), Audiobooks("Audiobooks", "Audiobooks", 0xFF5AA9FF), Music("Music", "Music", 0xFFC7F24A);
    val label get() = tr(word)
    val shortLabel get() = tr(short)
    /** Its colour: the person's own for it ([Prefs.mediaTints]) where they chose one. */
    val color get() = Color(MediaTints.own[name] ?: tint)
    val icon: ImageVector get() = when (this) { Films -> Icons.film; Shorts -> Icons.phone; Anime -> Icons.sparkle; Manga -> Icons.book; Novels -> Icons.paper; Audiobooks -> BookIcons.headphones; Music -> MusicIcons.note }
    /** What Explore shows for it; null where Explore has nothing of its own yet. */
    val exploring get() = when (this) { Films -> Exploring.Films; Shorts -> Exploring.Shorts; Anime -> Exploring.Anime; Manga -> Exploring.Manga; Novels -> Exploring.Novels; Audiobooks, Music -> null }
    companion object { fun of(name: String) = entries.firstOrNull { it.name == name } }
}

/**
 * Streamlah TV ([Platform.lite]): only [media] are shown, the rest kept as they are (in [Prefs.hiddenMedia] nothing changes, what
 * syncs is the same), so a phone beside it still has its manga and novels. Music is one of them since a tester missed web radio there (Deco).
 */
object Lite { var on = false; val media = setOf(Media.Films, Media.Anime, Media.Shorts, Media.Music) }

/** The colours a person chose for the categories ([Prefs.mediaTints]), as [Ink.use] last read them: every [Media.color] reads them. */
object MediaTints { var own by androidx.compose.runtime.mutableStateOf<Map<String, Long>>(emptyMap()) }

/**
 * What a category's colour can be: each category's own and green, indigo and ivory, in the rainbow's order, each clearly unlike the rest
 * (a light blue, salmon, mint and gold were too near Audiobooks', Movies', Shorts' and Novels'; one chosen before stays, [MediaColours]).
 */
val mediaHues: List<Long> = listOf(Media.Films.tint, Media.Novels.tint, Media.Music.tint, 0xFF3DDC84, Media.Shorts.tint, Media.Audiobooks.tint, 0xFF7B7CFF, Media.Anime.tint, Media.Manga.tint, 0xFFF5F1E8)

/** CloudStream's kinds that are anime. */
private val animeTypes = setOf("Anime", "AnimeMovie", "OVA")

/** Where a source can go at all: a video's source among the videos, a manga's or a novel's where it is read. */
fun Source.mediaCan(): Set<Media> = when {
    hostNovel -> setOf(Media.Novels)
    manga != null && !anime -> setOf(Media.Manga)
    myo && MangaParts.KIND in types -> setOf(Media.Manga)
    // A website of comics ([SiteMap.kind] Manga): read, in Manga.
    server != null && MangaParts.KIND in types -> setOf(Media.Manga)
    myo && NovelParts.KIND in types -> setOf(Media.Novels)
    novel -> setOf(Media.Novels)
    // An extension of music (SimpMusic) is Music's, played in its player, or among the videos where the person puts it.
    music -> setOf(Media.Films, Media.Shorts, Media.Anime, Media.Audiobooks, Media.Music)
    else -> setOf(Media.Films, Media.Shorts, Media.Anime, Media.Audiobooks)
}

/** A source of short dramas, the vertical ones for phones, by its name: ReelShort, DramaBox, ShortMax, NetShort, FlickReels, DramaWave, Melolo, 短剧… */
internal val shortsNamed = Regex("short|reel|dramabox|drama ?box|dramawave|melolo|micro ?drama|mini ?drama|duanju|短剧|短劇|숏드라마|ショートドラマ", RegexOption.IGNORE_CASE)
/** What a website's source says it is when it is a site of short dramas (its kind, as it said or the person chose). */
const val SHORTS_KIND = "Shorts"
val Source.shorts get() = manga == null && !novel && !anime && !(myo && MangaParts.ANIME !in types) && (namedShorts || server != null && SHORTS_KIND in types)

/** A source of audiobooks, by its name (GoldenAudiobooks, LibriVox, AudioBookBay, Hörbuch…) or by CloudStream's kinds for sound. */
internal val booksNamed = Regex("audio ?books?|librivox|audible|h[öo]rb[üu]ch|livres? audio|audiolibr|audiolivro|audioboek|有声|有聲|오디오북|オーディオブック", RegexOption.IGNORE_CASE)
private val soundTypes = setOf("AudioBook", "Audio", "Podcast")
val Source.audiobooks get() = manga == null && !novel && !anime && !myo && (namedBooks || types.isNotEmpty() && types.all { it in soundTypes })


/** Where it goes unless the person says otherwise: by the kinds it says it has; one that says none is a film's. */
fun Source.mediaDefault(): Set<Media> {
    val can = mediaCan()
    if (can.size == 1) return can
    if (music) return setOf(Media.Music)
    if (audiobooks) return setOf(Media.Audiobooks)
    if (shorts) return setOf(Media.Shorts)
    if (anime) return setOf(Media.Anime)
    val a = types.any { it in animeTypes }; val f = types.isEmpty() || types.any { it !in animeTypes }
    return buildSet { if (f) add(Media.Films); if (a) add(Media.Anime) }
}

/**
 * [s]'s titles are heard in Music's player as books: it is in Audiobooks, and not among the videos too, or Audiobooks is the
 * category in use. A source of videos also put in Audiobooks (added from Audiobooks' Add box: a Telegram report, Demon Slayer
 * from CNCVerse Bridge opened in Movies came as a book, its sound alone) plays its titles as videos from Movies, Anime or Shorts.
 */
fun Prefs.heardAsBook(s: Source): Boolean {
    val m = mediaOf(s)
    return Media.Audiobooks in m && (m.none { it == Media.Films || it == Media.Shorts || it == Media.Anime } || mediaNow == Media.Audiobooks)
}

/** [s] is Music's alone: none of its titles are among the videos. */
fun Prefs.musicOnly(s: Source) = mediaOf(s) == setOf(Media.Music)

/** Where [s] shows: the person's choice ([Prefs.placed]) where they made one, else its own. */
fun Prefs.mediaOf(s: Source): Set<Media> = placed[s.id]?.mapNotNull(Media::of)?.toSet()?.intersect(s.mediaCan()) ?: s.mediaDefault()

/** [all]'s sources that show in [m]: the person's order first ([Prefs.mediaOrder]), then as they were. */
fun Prefs.sourcesIn(all: List<Source>, m: Media): List<Source> {
    val here = all.filter { m in mediaOf(it) }
    val order = mediaOrder[m.name].orEmpty().withIndex().associate { it.value to it.index }
    return here.sortedBy { order[it.id] ?: Int.MAX_VALUE }
}

/** Those that would show in [m] by what they say, and were taken out of it. */
fun Prefs.hiddenIn(all: List<Source>, m: Media) = all.filter { m in it.mediaDefault() && m !in mediaOf(it) }

/** [s] shown in [m], or not; what is as its own is forgotten, so a source that changes its kinds follows them. */
fun Prefs.showIn(s: Source, m: Media, on: Boolean): Prefs {
    val now = mediaOf(s).let { if (on) it + m else it - m }
    return copy(placed = if (now == s.mediaDefault()) placed - s.id else placed + (s.id to now.map { it.name }.sorted()))
}

/** The category Home turns to for [s] chosen: the one in use where [s] is in it (or there are no categories), else the first
 *  shown it is in; the one in use where it is in none shown. */
fun Prefs.mediaFor(s: Source): Media = if (!categories || mediaNow in mediaOf(s)) mediaNow else mediaShown().firstOrNull { it in mediaOf(s) } ?: mediaNow

/** [s] pinned first among [m]'s sources. */
fun Prefs.toTop(s: Source, m: Media) = copy(mediaOrder = mediaOrder + (m.name to (listOf(s.id) + mediaOrder[m.name].orEmpty().filter { it != s.id })))
/** [s] no longer pinned in [m]: back among the others, as they come. */
fun Prefs.offTop(s: Source, m: Media): Prefs {
    val left = mediaOrder[m.name].orEmpty().filter { it != s.id }
    return copy(mediaOrder = if (left.isEmpty()) mediaOrder - m.name else mediaOrder + (m.name to left))
}

/** The categories the person keeps; Music too where its tab was left out before there were categories. */
fun Prefs.mediaShown() = Media.entries.filter { (!Lite.on || it in Lite.media) && it.on && it !in hiddenMedia && !(it == Media.Music && Tab.Music in hiddenTabs) && (it != Media.Audiobooks || Books.here()) }.ifEmpty { listOf(Media.Films) }
/** Those of Streamlah TV's pill (Home, Library, Search): none with one Home for everything ([Prefs.categories]), where there is nothing to choose. */
fun Prefs.mediaPill() = if (categories) mediaShown() else emptyList()
/** The categories to choose among (Settings, editing the switcher): Audiobooks only once a source is in it. */
fun mediaChoices() = Media.entries.filter { it.on && (!Lite.on || it in Lite.media) && (it != Media.Audiobooks || Books.here()) }
/** The one in use, never one put away; with no categories ([Prefs.categories]) Home is of everything, and the rest goes as for films. */
val Prefs.mediaNow get() = if (!categories) Media.Films else media.takeIf { it in mediaShown() } ?: mediaShown().first()

/**
 * Which category a title belongs to: a manga or a novel by its kind; else by its source where that is in only one;
 * else by what the title says it is, a film's where it says nothing that is anime.
 */
fun Prefs.mediaOfTitle(t: Title, source: Source?): Media = if (categories) mediaOfTitleAlways(t, source) else Media.Films
/** As [mediaOfTitle], with categories or without: where a title goes by its kind (Library's chips). */
fun Prefs.mediaOfTitleAlways(t: Title, source: Source?): Media = when {
    t.type == MangaParts.KIND -> Media.Manga
    t.type == NovelParts.KIND -> Media.Novels
    // A novel's chapters kept as sound have no source to say so: they were among the films (Great_love_immortal, Discord). Beside their novel where Audiobooks isn't shown.
    t.spoken -> if (Media.Audiobooks in mediaShown()) Media.Audiobooks else Media.Novels
    t.source.startsWith(MangaParts.ANIYOMI) -> Media.Anime
    else -> source?.let { mediaOf(it) }?.takeIf { it.size == 1 }?.first()
        ?: if (t.type in animeTypes || t.source == ANILIST) Media.Anime else Media.Films
}

/** The words a source's tags give for anime, and for animation (as many sites tag anime: IDLIX's "Animation"). */
private val animeTags = setOf("anime", "animes")
private val animationTags = setOf("animation", "animasi", "animación", "animação", "animated", "animé")

/**
 * [t] as it is kept when saved from its page ([d]): from a source in both Movies and Anime, saying nothing of anime of itself
 * (IDLIX's shows are TvSeries), it is an anime where its tags say anime, or animation while the person is in Anime;
 * so My list puts it with Anime, not Movies & Dramas. Toy Story saved from Movies stays a film's.
 */
fun Prefs.keptAs(t: Title, d: Details?, s: Source?): Title {
    if (d == null || s == null || t.type in animeTypes) return t
    val kinds = mediaOf(s)
    if (Media.Films !in kinds || Media.Anime !in kinds) return t
    val tags = d.tags.map { it.trim().lowercase() }
    val anime = tags.any { it in animeTags } || mediaNow == Media.Anime && tags.any { it in animationTags }
    return if (!anime) t else t.copy(type = if (t.isFilm) "AnimeMovie" else "Anime")
}

/** A title found in [s] that belongs elsewhere: anime from a source that also has films, searched for films, and the other way. */
fun Prefs.aside(t: Title, s: Source, m: Media): Boolean {
    if (!categories) return false
    if (m != Media.Films && m != Media.Anime) return false
    val kinds = mediaOf(s)
    if (Media.Films !in kinds || Media.Anime !in kinds) return false
    val a = t.type in animeTypes
    return if (m == Media.Films) a else t.type != null && !a
}

/**
 * The APK an Android update takes from a release's [names]: its chip family's ([wide] 64-bit), Streamlah TV's ("-tv-" in its name)
 * where [tv], else the phones' app. A release without Streamlah TV's gives a TV the phones' app, as before.
 * Streamlah TV's say 64bit and 32bit, never the chip's own word: apps up to 1.4.1 take the first APK with that word in it.
 */
fun updateApk(names: List<String>, wide: Boolean, tv: Boolean): String? {
    val apks = names.filter { it.endsWith(".apk") }
    val mine = apks.filter { ("-tv-" in it) == tv }.ifEmpty { apks.filter { "-tv-" !in it } }
    fun narrow(n: String) = "armeabi-v7a" in n || "-32bit-" in n
    return mine.firstOrNull { if (wide) "arm64-v8a" in it || "-64bit-" in it else narrow(it) } ?: mine.firstOrNull(::narrow)
}

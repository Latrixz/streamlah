package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A subtitle's line: shown from [fromMs] to [toMs] into the video. */
data class Cue(val fromMs: Long, val toMs: Long, val text: String)

@Immutable data class Track(val id: String, val label: String, val lang: String?, val on: Boolean, /** Announced inside the picture, often with nothing in it: never chosen for a person. */ val maybe: Boolean = false, /** Marked in the video as only signs and lines in another language. */ val forced: Boolean = false) {
    /** The source doesn't say its language ([named]). */
    val unnamed get() = Regex("Other(?: \\d+)?").matches(label)
}

/** How the picture lies on the screen: as it is, filling it, stretched to it, or in a shape of its own ([shape], wide over high), whatever the video's. */
enum class Fit(val word: String, val shape: Float? = null) {
    Fit("Fit"), Zoom("Fill the screen"), Stretch("Stretch"), Wide("16:9", 16f / 9), Classic("4:3", 4f / 3), Cinema("21:9", 21f / 9);
    val label get() = tr(word)
    /** The picture is made to fill what it is given, whatever its own shape: Stretch, or a box of [shape]. */
    val stretches get() = this == Stretch || shape != null
}

/**
 * How a video of [video]'s shape lies on a screen of [screen]'s (both wide over high): a tall video on a wide screen, or a wide one
 * on a tall screen, fits whole, as Fill the screen would cut most of it away and a shape (16:9, 4:3, 21:9) would stretch it (issue 31:
 * a short drama's subtitles were cut off on a computer). Stretch, chosen, still stretches.
 */
fun fitHere(fit: Fit, video: Float, screen: Float): Fit =
    if ((fit == Fit.Zoom || fit.shape != null) && video > 0f && screen > 0f && (video < 1f) != (screen < 1f)) Fit.Fit else fit

/**
 * The picture made larger by hand (two fingers, the wheel with Ctrl, or the player's Zoom): [scale] times, about the screen's middle,
 * then moved by [x] of the screen's width and [y] of its height. Never so far that an edge of the screen shows past the picture's.
 */
@Immutable data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    val on get() = scale > 1f
    /**
     * Larger by [k] about the point [cx],[cy] (from the middle, in the screen's widths and heights), which stays where it is under the fingers,
     * and moved by [dx],[dy]. Nearly as it was is as it was.
     */
    fun by(k: Float, cx: Float = 0f, cy: Float = 0f, dx: Float = 0f, dy: Float = 0f): Zoom {
        val s = (scale * k).coerceIn(1f, MOST)
        if (s < 1.04f) return Zoom()
        val r = s / scale
        return Zoom(s, cx - r * (cx - x) + dx, cy - r * (cy - y) + dy).held()
    }
    /** Moved by [dx],[dy], as far as its edges let it. */
    fun moved(dx: Float, dy: Float) = copy(x = x + dx, y = y + dy).held()
    private fun held(): Zoom { val most = (scale - 1) / 2; return copy(x = x.coerceIn(-most, most), y = y.coerceIn(-most, most)) }
    val percent get() = kotlin.math.round(scale * 100).toInt()
    companion object {
        const val MOST = 4f
        /** The steps offered to choose, and taken by a key. */
        val steps = listOf(1f, 1.25f, 1.5f, 2f, 3f)
    }
}

/**
 * Two fingers that pinch, a picture's or a page's: both moved (from [a0] to [a], from [b0] to [b]), apart or together, by more than [slop].
 * Not a thumb resting at the edge while the other finger swipes, which changes how far apart they are too.
 */
fun pinches(a0: androidx.compose.ui.geometry.Offset, a: androidx.compose.ui.geometry.Offset, b0: androidx.compose.ui.geometry.Offset, b: androidx.compose.ui.geometry.Offset, slop: Float): Boolean {
    val ma = a - a0; val mb = b - b0
    val spread = kotlin.math.abs((a - b).getDistance() - (a0 - b0).getDistance())
    return spread > slop * 2 && ma.getDistance() > slop / 2 && mb.getDistance() > slop / 2 && ma.x * mb.x + ma.y * mb.y < 0f
}

/** [Prefs.livePlayer]: Live TV plays here, whatever other videos do. */
const val LIVE_HERE = "here"

/** What posters wear; more of it goes here, as [Prefs] has as many fields as a JVM method takes. */
@Serializable @Immutable data class PosterLook(
    /** HD, 4K, DUB and the like on posters (Prefs' own "tags" until there was no room: [PrefsSerializer] brings it here). */
    val tags: Boolean = true,
    /** The source's score (★ 8.0) at a poster's top right, where it tells one. */
    val scores: Boolean = true,
    /** How big posters are on each kind of device ([screenKind]: "tv", "computer", "phone"), in hundredths, the person's on every device of that kind:
     *  a small TV's 200% is too big on a phone. A kind not set yet has [Prefs.posterSize] ([posterSizeOn]). */
    val sizes: Map<String, Int> = emptyMap(),
    /** On a TV, how big Keep watching's cards are, in hundredths; 0, as [sizes] says up to [WATCH_MOST] ([watchSizeOn]). The person's: synced with the rest of "posters". */
    val watchSize: Int = 0,
    /** On a TV, how big the posters of Search, Library and other pages are, in hundredths; 0, as [sizes] says up to [GRID_MOST] ([gridCard]). Synced with the rest of "posters". */
    val gridSize: Int = 0,
    /** Whether titles are laid out for landscape pictures, where that was chosen above what Search found: by the source's id, or a category's [everywhereIn]. The rest go by their pictures ([Shapes]).
     *  A private space's are never here ([Store.choseAcross]). Synced with the rest of "posters". */
    val across: Map<String, Boolean> = emptyMap(),
    /** A source's title keeps its own name on its page, in the player and in Keep watching, in words (issue 45: "Tantara Season 1 (P.1 & P.2) NetFlix : Dual-Audio…"),
     *  not the name its details give nor TMDB's logo. Off at first. The person's: synced with the profile's own ("posters"). */
    val siteNames: Boolean = false,
    /** What a title's name says of it on its poster ([NameFacts]): the languages it is heard in, the parts or episodes out, its quality. Off at first. Synced with the rest of "posters". */
    val nameTags: Boolean = false,
    /** How a title's page shows its episodes ([EpisodeLayout]), whatever its source (Discord, jeckson). Synced with the rest of "posters". */
    val episodes: EpisodeLayout = EpisodeLayout.Automatic,
    /** A show's seasons as their posters, where it has them; off, in words (Discord, genome). Synced with the rest of "posters". */
    val seasons: Boolean = true,
    /** With [Prefs.hideSidePoster], a title's page never has its poster beside its head, whether it has a logo and a wide picture or not. Synced with the rest of "posters". */
    val noPoster: Boolean = false,
    /** How a title already watched looks among others ([SeenLook]; Discord, Zaidu Baidu). Synced with the rest of "posters". */
    val seen: SeenLook = SeenLook.Grey,
    /** Ambient light on pages and in a video's black bars, and what liquid glass is made of ([Lights]; Discord, KnightX). Synced with the rest of "posters"; the pages' and the glass also in the look's code. */
    val lights: Lights = Lights(),
)

/** A watched title's poster: without its colour and with a tick, with the tick only, or as any other (its ribbon, where it is on a list). */
enum class SeenLook(val word: String) { Grey("Grey, with a tick"), Tick("Tick only"), Plain("No mark"); val label get() = tr(word) }

/**
 * A title page's episodes: [List] a line each (its picture, name and what it is about), [Cards] big pictures in a row along, [Numbers]
 * small numbered buttons; [Automatic] a list, or numbers where episodes have no pictures nor names. Chapters are always as Automatic has them.
 */
enum class EpisodeLayout(val word: String) {
    Automatic("Automatic"), List("List"), Cards("Cards"), Numbers("Numbers");
    val label get() = tr(word)
    val icon get() = when (this) { Automatic -> Icons.sparkle; List -> Icons.lines; Cards -> Icons.along; Numbers -> Icons.grid }
}

/** Orders the person chose: Completed's, and a title's episodes and chapters by category. Prefs has no room for more fields of its own. */
@Serializable @Immutable data class Orders(
    /** How Completed is in order: newest finished first, oldest, by name, by score ([DoneSort]); Prefs' own "doneSort" until there was no room. */
    val done: DoneSort = DoneSort.Newest,
    /** Categories whose titles list their episodes or chapters newest first; the others, oldest first. */
    val newestFirst: Set<Media> = emptySet(),
    /** Keep watching and Keep reading show what the trackers (AniList, Trakt…) say is partway through, beside this app's own (here as Prefs has no room). */
    val trackers: Boolean = true,
    /** A search button at the top of Home, which searches the source in use ([Nav.searchSource]). Off at first: Search, among the tabs, looks everywhere.
     *  Each profile's own, as the rest of its Home (here as Prefs has no room). */
    val homeSearch: Boolean = false,
    /** Search as it was before: every source asked, a row for each. Off: each title once, the best sources asked first (TitleSearch.kt). Each profile's own. */
    val rowsSearch: Boolean = false,
    /** Streamlah TV's Home has the categories (Movies & Dramas, Shorts, Anime) in its top line; off, as at first, only Home's button does. Each profile's own. */
    val homeKinds: Boolean = false,
    /** Streamlah TV's Search has a remote's keys on the page ([TvSearchKeys]); off, as at first, only its box, for a remote app's or the system's keyboard. Each profile's own.
     *  Kept as "searchKeys": "tvKeys" was on at first (1.5.2), and sync wrote that on for everyone, chosen or not. */
    @kotlinx.serialization.SerialName("searchKeys") val tvKeys: Boolean = false,
    /** How many seconds a video is paused before its details come over it ([Prefs.pauseDetails], [PAUSE_WAITS]). Here as Prefs has no room for a field of its own. */
    val pauseAfter: Int = 5,
    /** How the age rating and what is in a title look as it starts ([Prefs.startRating]). Each profile's own (here as Prefs has no room). */
    val adviceLook: AdviceLook = AdviceLook.List,
    /** The player says when what plays will be over, above the end of its line of time and on the pause's details ([endsAt]). Here as Prefs has no room for a field of its own. */
    val endsAt: Boolean = true,
    /** The sources whose streams play first, in the person's order (Player → Streams, FirstSources.kt): add-ons, scrapers, extensions, servers. Each profile's own. */
    val first: List<FirstSource> = emptyList(),
    /** Of streams within the quality set, which file is first: as it suits (as before), the largest or the smallest. Each profile's own. */
    val fileSize: FileSize = FileSize.Auto,
    /** While a video opens, the title's picture and logo ([OpeningCard]); off, straight into the player, its bars there before the picture ([Early]). Here as Prefs has no room. */
    val openingArt: Boolean = true,
    /** The library's update asks the saved titles that are in no collection too ([updatedOf]). Here as Prefs has no room. */
    val updateLoose: Boolean = true,
    /** Saved manga on none of the person's AniList lists are put on one by themselves ([MangaTrack]). Each profile's own (here as Prefs has no room). */
    val trackManga: Boolean = false,
    /** Over Shorts on a phone or tablet everything goes by itself after a moment, and a tap pauses and brings it back (issue 56). Off, as at first, the title's bar and
     *  the line of time stay and Hide takes its side buttons alone. Each profile's own (here as Prefs has no room). */
    val cleanShorts: Boolean = false,
    /** A video opened waits, paused on its first picture, until the person plays it ([PlayerVars.waits]). Each profile's own (here as Prefs has no room). */
    val startPaused: Boolean = false,
    /** The phone's remote of a TV or computer: how its keys feel and what it opens with. Each profile's own (here as Prefs has no room). */
    val remote: RemoteFeel = RemoteFeel(),
    /** A TV's remote goes through Live TV's channels as a television's does ([Surf]); off, its keys are the player's. Each profile's own. Kept as "surfTv":
     *  "surf" was off at first (1.5.2), and sync wrote that off for everyone, chosen or not, which would have held them all there. */
    @kotlinx.serialization.SerialName("surfTv") val surf: Boolean = true,
    /** The same of a computer's keyboard: a choice of its own, as Up and Down are the sound there until it is made. Off at first. */
    val surfDesk: Boolean = false,
    /** The channels' numbers there are those their list or server gives; off, Favourites are 1, 2, 3… in their order ([numbered]). */
    val listNumbers: Boolean = false,
    /** Home has the row of what is saved and not watched yet ([HomeLine.Mine]), and the collection it shows ("": All). Each profile's own. Here, not among
     *  [HomePart]: an app from before it can't read a part it doesn't know, and would leave all the settings synced to it. */
    val homeMine: Boolean = true, val homeShelf: String = "",
    /** Reports of sources with the wrong film: others' used, the person's own sent ([WrongReports]). */
    val reports: ReportChoice = ReportChoice(),
    /** An episode or chapter pressed out of order asks first: only looked at, or the place moved there ([wayTo]). Off, as at first. Each profile's own. */
    val askPlace: Boolean = false,
    /** With a Home for each kind, the Library holds them all together still, as with One Home for everything ([libraryOwn]). Each profile's own. */
    val oneLibrary: Boolean = false,
    /** The Library's shelves that don't show ("media:Manga", Completed, "tracker:anilist"; All, "own:Manga" for a kind's tab in its own Library: [mainOff]); a collection's is its own ([OwnList.away]). Each profile's own. */
    val shelvesOff: Set<String> = emptySet(),
    /** Where those shelves are among the Library's, from 1; a collection's is its own ([OwnList.place]). Each profile's own. */
    val shelfPlaces: Map<String, Int> = emptyMap(),
    /** The Library's filters ([LibraryOnly], by name) that leave titles out, and those newer than [Prefs.libraryOnly] that show only theirs: words, here, as an
     *  app from before them can't read a filter it doesn't know there, and would leave all the settings synced to it. Each profile's own. */
    val leftOut: Set<String> = emptySet(), val onlyToo: Set<String> = emptySet(),
    /** Shows hidden from This week, the calendar and Home's new episodes, by [calendarMark]: a mark of the name, not the name. Each profile's own. */
    val offCalendar: Set<String> = emptySet(),
    /** How many new chapters aren't read, on the Library's bell ([UpdatesAndBookmarks]); off, the bell alone (mckXsun, Discord). Each profile's own. */
    val updatesCount: Boolean = true,
    /** A video is among Android's media controls, with its name and picture; off, only music and audiobooks are, and earbuds' buttons still reach the video
     *  ([Watching.shown]; Turan Parsha, Discord: a scrobbler took films for songs). Each profile's own (here as Prefs has no room). */
    val videoCard: Boolean = true,
)

/** How strongly a key of the phone's remote is felt. */
enum class Buzz(val word: String) { Off("Off"), Gentle("Gentle"), Firm("Firm"); val label get() = tr(word) }
/** The phone's remote (RemoteUi.kt): the person's, synced. */
@Serializable @Immutable data class RemoteFeel(
    /** Swiped on rather than pressed: what was used last is what it opens with. */
    val pad: Boolean = false,
    val buzz: Buzz = Buzz.Gentle,
    /** Each key clicks as it is pressed. */
    val click: Boolean = false,
    /** Android: the phone's volume keys set the screen's volume while the remote is open. */
    val volumeKeys: Boolean = true,
)

/** The age rating and what is in it as a video starts ([Orders.adviceLook]): a line for each in words, or all on one pill with dots for how much. */
@Serializable enum class AdviceLook(val word: String) { List("List"), Pill("Dots"); val label get() = tr(word) }

/** The choices of [Orders.pauseAfter], in seconds. */
val PAUSE_WAITS = listOf(5, 10, 30, 60, 120, 300)
/** The choices of [TrailerLook.wait], in seconds. */
val TRAILER_WAITS = listOf(0, 1, 2, 3, 5, 10, 15, 20)

/**
 * [o] with an older app's "doneSort" (from a version before [Orders]: its settings, a profile's own kept here, sync's entries) put into "orders",
 * over [mine]'s orders where [o] brings none of its own.
 */
fun doneSortMoved(o: JsonObject, mine: JsonObject): JsonObject {
    val d = o["doneSort"] ?: return o
    val rest = JsonObject(o - "doneSort")
    if (d is kotlinx.serialization.json.JsonNull || "orders" in o) return rest
    val orders = (mine["orders"] as? JsonObject).orEmpty()
    return JsonObject(rest + ("orders" to JsonObject(orders + ("done" to d))))
}

/** A title page's trailer: more of it goes here, as [Prefs] has as many fields as a JVM method takes. */
@Serializable @Immutable data class TrailerLook(
    /** It begins with its sound on; and how many seconds after the page opens (Prefs' own "trailerSound" and "trailerWait" until there was no room: [trailersMoved]). */
    val sound: Boolean = false, val wait: Int = 1,
    /** In the person's sound language ([soundLanguages]' first) where a trailer in it is found, not the title's own (issue 37); else the original. */
    val dubbed: Boolean = true,
    /** Where there is no trailer in that language, a scene of it dubbed (YouTube's), to hear the dubbing. */
    val clips: Boolean = true,
)

/** [o] with an older app's "trailerSound" and "trailerWait" (a version before [TrailerLook]) put into "trailer", over [mine]'s where [o] brings none. */
fun trailersMoved(o: JsonObject, mine: JsonObject): JsonObject {
    if ("trailerSound" !in o && "trailerWait" !in o) return o
    val rest = JsonObject(o - "trailerSound" - "trailerWait")
    if ("trailer" in o) return rest
    val was = listOf("trailerSound" to "sound", "trailerWait" to "wait").mapNotNull { (k, to) -> o[k]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.let { to to it } }.toMap()
    if (was.isEmpty()) return rest
    return JsonObject(rest + ("trailer" to JsonObject((mine["trailer"] as? JsonObject).orEmpty() + was)))
}

/** The app itself: its icon, and the animation as it opens. More of it goes here, as [Prefs] has as many fields as a JVM method takes. The person's, synced. */
@Serializable @Immutable data class AppLook(
    /** The icon on the home screen, the Dock or the taskbar ([AppIcon]); Classic's turns Reindeer at Christmas where it can ([shownIcon]). Prefs' own "appIcon" until there was no room. */
    val icon: AppIcon = AppIcon.Classic,
    /** The opening animation as Streamlah starts (issue 41, [Opening]): the icon in glass, then a glint that sweeps into the app. */
    val opening: Boolean = true,
    /** Extensions, Installed says which sources were added from more than one list, and compares them ([SameSourcesScreen]). Off at first; nothing is removed by itself. */
    val twins: Boolean = false,
    /** How many there were as the notice of them was closed (or the switch turned off): said again only once there are more ([twiceNews]). */
    val twinsSeen: Int = 0,
    /** Times of day with AM and PM, or to 24 hours ([ClockWay]). */
    val clock: ClockWay = ClockWay.Device,
)

/** How times of day are written, everywhere in the app ([clockText]). */
enum class ClockWay { Device, Twelve, Day; val label get() = when (this) { Device -> tr("As this device"); Twelve -> tr("12-hour"); Day -> tr("24-hour") }
    fun twelve(device: Boolean) = when (this) { Device -> device; Twelve -> true; Day -> false } }

/** [o] with an older app's "appIcon" (a version before [AppLook]) put into "app", over [mine]'s where [o] brings none. */
fun appIconMoved(o: JsonObject, mine: JsonObject): JsonObject {
    val icon = o["appIcon"] ?: return o
    val rest = JsonObject(o - "appIcon")
    if (icon is kotlinx.serialization.json.JsonNull || "app" in o) return rest
    return JsonObject(rest + ("app" to JsonObject((mine["app"] as? JsonObject).orEmpty() + ("icon" to icon))))
}

/** [o] with an older app's "outline" (a version before [SubtitleLook]) put into "subtitles", over [mine]'s where [o] brings none. */
fun outlineMoved(o: JsonObject, mine: JsonObject): JsonObject {
    val outline = o["outline"] ?: return o
    val rest = JsonObject(o - "outline")
    if (outline is kotlinx.serialization.json.JsonNull || "subtitles" in o) return rest
    return JsonObject(rest + ("subtitles" to JsonObject((mine["subtitles"] as? JsonObject).orEmpty() + ("outline" to outline))))
}

/** What moved into a nested part of [Prefs] since an older app wrote [o] ([doneSortMoved], [trailersMoved], [appIconMoved], [outlineMoved], [exploreSwitchMoved], [speedMoved]). */
fun prefsMoved(o: JsonObject, mine: JsonObject): JsonObject = speedMoved(exploreSwitchMoved(outlineMoved(appIconMoved(trailersMoved(doneSortMoved(o, mine), mine), mine), mine), mine))

/** More of how subtitles look, as [Prefs] has as many fields as a JVM method takes: the person's, synced, each profile's own. */
@Serializable @Immutable data class SubtitleLook(
    /** How thick the outline is, in hundredths of the usual. Prefs' own "outline" until there was no room ([outlineMoved]). */
    val outline: Int = 100,
    /** How much of the screen's width a line may take, in hundredths, kept to the middle: a longer one goes on to the next line (Fallingsky, Discord). 100: the whole width, as before. */
    val width: Int = 100,
    /** With the sound in the person's own language only signs and foreign lines, else whole subtitles ([ForcedSubtitles.kt]; Sandeep, Discord). Not a look: kept by [Prefs.plainText]. */
    val forced: Boolean = false,
    /** What is heard ("[door slams]") and who speaks ("JOHN:") left out of the lines ([withoutSounds]). Kept by [Prefs.plainText] too. */
    val noSounds: Boolean = false,
    /** The sound's languages as set in Settings, before one was picked in the player ([soundPicked]): that one is listened to, not therefore understood. Null: none picked since. */
    val knows: List<String>? = null,
)

/** The speed videos start at, for each type apart (Du5ht, Discord: films at 1.5x, the rest as they are): 1 until one is chosen, in Settings or in the player. Audiobooks' is [Prefs.listenSpeed]. */
@Serializable @Immutable data class Speeds(val films: Float = 1f, val anime: Float = 1f, val shorts: Float = 1f)

/** [o] with an older app's "speed", one for every video, put into "speeds" as each type's: whoever had chosen one keeps it. */
fun speedMoved(o: JsonObject): JsonObject {
    val v = o["speed"] ?: return o
    val rest = JsonObject(o - "speed")
    if (v is kotlinx.serialization.json.JsonNull || "speeds" in o) return rest
    return JsonObject(rest + ("speeds" to JsonObject(listOf("films", "anime", "shorts").associateWith { v })))
}

/** How a phone is held for the player; Prefs' own "turn" until there was no room ([PrefsSerializer] brings it here). This device's. */
@Serializable @Immutable data class Turning(
    /** The phone lies down for a wide video and stands for a tall one. */
    val withVideo: Boolean = true,
    /** The way the player always opens, whatever the video (issue 32: one who watches standing); null: as the video is. */
    val opens: Way? = null,
    /** How big the player's controls are drawn, in hundredths (100, 115, 130): bigger on a tablet (issue 36). In here as Prefs has no room for a field of its own. */
    val controlSize: Int = 100,
    /** The player's time says how much is left in place of how long it all is ([playTime]): pressed, it changes to the other. This device's, as its controls' size is. */
    val timeLeft: Boolean = false,
    /** How many Nuvio scrapers are asked at once ([SCRAPERS_AT_ONCE]); 0 is what suits the device ([Platform.scriptsAtOnce]): more finds streams sooner, but a TV's memory
     *  bears fewer (Raven, Discord). Here as Prefs has no room for a field of its own. This device's. */
    val scrapers: Int = 0,
    /** How many of the person's other sources Look in other sources asks at once ([SOURCES_AT_ONCE]); 0 is the device's ([Platform.sourcesAtOnce]). This device's. */
    val sources: Int = 0,
    /** A manga's or a novel's chapters downloaded are translated too, as their reader translates them ([Downloads.readInFor]): read so with no connection.
     *  Here as Prefs has no room for a field of its own. This device's, as its other downloads' settings are. */
    val readDownloads: Boolean = false,
    /** A manga's chapters downloaded stay folders of pictures, and a novel's web pages, as before they were made CBZ and EPUB files ([Downloads.pack]).
     *  Here as Prefs has no room for fields of its own. This device's, as its other downloads' settings are. */
    val mangaFolders: Boolean = false, val novelPages: Boolean = false,
    /** Where the person put the torrent's card over the video ([StatsPlace]); null: where the app has it. Here as Prefs has no room for a field of its own. This device's. */
    val stats: CardSpot? = null,
    /** The torrent's card opens and closes when it is pressed, not with the controls ([StatsPlace.whole]; anandver, Discord). Here as Prefs has no room for a field of its own. This device's. */
    val statsByHand: Boolean = false,
    /** The languages have been asked for here, before Home ([Store.asksLanguages]). Here as Prefs has no room for a field of its own. This device's. */
    val langAsked: Boolean = false,
    /** Megabytes of streamed video kept on the disk ([VideoCache]); 0 none, -1 not chosen ([VIDEO_CACHE_USUAL]). Here as Prefs has no room for a field of its own. This device's. */
    val videoCache: Int = -1,
    /** The languages of the sound a download keeps ([languagesOf]'s names; [ALL_SOUNDS] alone: every one; empty: the video's main one), as last chosen; null: those the
     *  person listens in ([downloadSounds]). Here as Prefs has no room for a field of its own. This device's, as its other downloads' settings are. */
    val downloadSounds: List<String>? = null,
    /** What is on the TV's own home screen ([TvRow]). Here as Prefs has no room for a field of its own. This device's: each TV has its own room and people in it. */
    val tvRows: Set<TvRow> = setOf(TvRow.Watching),
)

/** The choices of [Turning.scrapers]: 0 is the device's own. */
val SCRAPERS_AT_ONCE = listOf(0, 2, 4, 6, 8, 10, 12, 16, 20, 24, 32)
/** The choices of [Turning.sources]: 0 is the device's own. */
val SOURCES_AT_ONCE = listOf(0, 1, 2, 3, 4, 6, 8, 10, 12, 16)

/**
 * Prefs as written, with what was once a field of its own read into where it is now: "tags" into [PosterLook.tags], "turn" into [Turning.withVideo],
 * "doneSort" into [Orders.done], "trailerSound" and "trailerWait" into [TrailerLook], "appIcon" into [AppLook.icon].
 * An older app reading a newer one's takes its default for what moved.
 */
object PrefsSerializer : JsonTransformingSerializer<Prefs>(Prefs.generatedSerializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        var o = element as? JsonObject ?: return element
        o["tags"]?.let { tags -> val posters = o["posters"] as? JsonObject ?: JsonObject(emptyMap()); o = JsonObject(o - "tags" + ("posters" to JsonObject(mapOf("tags" to tags) + posters))) }
        o["turn"]?.let { turn -> val turning = o["turning"] as? JsonObject ?: JsonObject(emptyMap()); o = JsonObject(o - "turn" + ("turning" to JsonObject(mapOf("withVideo" to turn) + turning))) }
        o = prefsMoved(o, o)
        return o
    }
}

/** What a person chose in the player, kept for every video. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class) @kotlinx.serialization.KeepGeneratedSerializer
@Serializable(with = PrefsSerializer::class) @Immutable
data class Prefs(
    val showSubtitles: Boolean = true, val subtitleLang: String = "English",
    /** Second subtitles in this language ([languagesOf]'s name), drawn under the first: two people reading each their own. Null for none. */
    val subtitleToo: String? = null,
    /** A subtitle file is moved by itself to where people speak, as the video plays ([SpeechTiming]). Off at first: a wrong match moved subtitles that were right (Neko Daioh, Discord). */
    val timeBySpeech: Boolean = false,
    val audio: String? = null,
    /** A second language for the sound, when [audio]'s isn't there (Settings → Player → Sound). */
    val audioToo: String? = null,
    val size: Int = 100, val ground: Boolean = false, val raise: Int = 8,
    val boost: Boolean = false, val fit: Fit = Fit.Fit,
    /** A look over the picture and its dials (brightness, contrast, saturation, gamma, depth): the player's Video effects. */
    @Serializable(with = EffectsWritten::class) val effects: VideoEffects = VideoEffects(),
    /**
     * Anime4K over anime and cartoons ([Upscale]), and over every video with [upscaleAll]. This device's alone, not synced: what one
     * device's graphics chip draws in time, another's may not.
     */
    val upscale: Upscaling = Upscaling(), val upscaleAll: Boolean = false,
    /** [UpscaleHint] has been shown on this device: never again. */
    val upscaleHinted: Boolean = false,
    /** 0: what suits the device. */
    val quality: Int = 0,
    val autoNext: Boolean = true,
    /** Next and Autoplay go past an anime's filler and recap episodes ([EpisodeKind]); one chosen is played all the same. */
    val skipFiller: Boolean = false,
    /** After this many episodes in a row that played by themselves with nothing pressed, Still watching? is asked, and the video paused if nobody answers; 0: never. */
    val stillAsk: Int = 3,
    /** Each profile has its own settings of how it watches and reads, its Home and language ([own]); off, one set for every profile, as before (Settings › Watching and history). */
    val profileSettings: Boolean = true,
    /** Intro, recap and credits are looked up and offered. */
    val skips: Boolean = true,
    val aniSkip: Boolean = true, val introDb: Boolean = true, val matchNames: Boolean = true,
    /** Titles of My list show TMDB's or AniList's poster, where one is surely the same title, rather than their source's ([Store.findCovers]). */
    val hdCovers: Boolean = true,
    /** The player offers to mark an intro, recap or credits and send them to AniSkip or IntroDB, for everyone. */
    val sendSkips: Boolean = false,
    /** Kinds skipped as soon as they start, with no button pressed: none unless chosen. */
    val autoSkip: Set<SkipKind> = emptySet(),
    /** 100 is as the video is; more is louder than it. */
    val volume: Int = 100,
    /** A computer's: 5.1 and 7.1 sent as they are, to speakers that are really there; else two channels, the rest mixed into them (a laptop that says it has 5.1, and earbuds on it, heard no voices). This device's. */
    val surround: Boolean = false,
    /** What plays, or is read, shows on Discord where it runs on the computer. */
    val discord: Boolean = true,
    /** A torrent's speed, peers and how much is in, over the video while it plays. */
    val torrentStats: Boolean = false,
    val history: Boolean = true, val checkNew: Boolean = true, val banner: Boolean = true,
    /** A notification when what is saved or being watched has a new episode or chapter ([Notifier]): while the app is closed too, where the device lets it. */
    val notifyNew: Boolean = true,
    /** A title's trailer plays without sound in the picture at the top of its page, once found (not on mobile data). */
    val heroTrailers: Boolean = true,
    /** A wide title page leaves out the poster beside its head where it has a wide picture and its logo: they show the same. */
    val hideSidePoster: Boolean = true,
    /** How it begins, and in which language ([TrailerLook]). */
    val trailer: TrailerLook = TrailerLook(),
    val autoUpdate: Boolean = true,
    /** Where Discover finds extensions: a directory's address (where its code led); empty for none, the person's own lists alone. */
    val directory: String = "",
    /** Discover's Start here, closed for these picks ([Discovery.picksMark]); new picks show it again. */
    val picksClosed: String = "",
    /** Seconds that left and right move by. */
    val step: Int = 10,
    /** Megabytes read ahead; 0 is what suits the device. */
    val buffer: Int = 0,
    /** Seconds of what was just played kept, so going back plays at once; 0 is what suits the device, -1 none. This device's. */
    val keepBehind: Int = 0,
    val software: Boolean = false,
    /** Videos play in the second built-in player ([Platform.secondPlayer]: mpv on Android), once it is downloaded; else the first (ExoPlayer). This device's. */
    val secondPlayer: Boolean = false,
    /** Streams are asked for before Play is pressed. */
    val early: Boolean = true,
    /** Titles are suggested as a search is typed. */
    val hints: Boolean = true,
    /** Where none of a source's own plays, the other sources are searched for the title. */
    val elsewhere: Boolean = true,
    /** Where a source finds no streams, the title's own page on its site is opened out of sight and its video caught ([catchVideos]). */
    val lookOnPage: Boolean = true,
    /** Seconds a stream that has sent nothing is given before the next is tried; 0 is as it needs ([giveUp]). */
    val streamWait: Int = 0,
    /** An episode plays again with the link it last played with, while it is younger than [reuseHours]; new ones are found where it no longer plays. */
    val reuseLinks: Boolean = true, val reuseHours: Int = 24,
    /** Over mobile data; -1 is as elsewhere. */
    val mobileQuality: Int = -1,
    val hide: Hide = Hide.None,
    /** Play lists the streams as they are found and waits for one to be picked; one that fails brings the list back. */
    val chooseStream: Boolean = false,
    /** Streams whose names say these are played first, and last: words separated by commas, or /patterns/ ([Wanted]). */
    val playFirst: String = "", val playLast: String = "",
    /** The languages streams are wanted in (Player → Streams): [languagesOf]'s names and [MULTI]; with [streamLikeSound], the sound's ([soundLanguages]) too. None: any. */
    val streamLangs: List<String> = emptyList(), val streamLikeSound: Boolean = false,
    /** The qualities wanted ([QUALITY_STEPS]); none: any. */
    val streamQualities: List<Int> = emptyList(),
    /** Streams in other languages or qualities: kept out of Which stream? (a tag above it brings them back), else only put last. Played all the same where nothing else is. */
    val streamHideOthers: Boolean = true,
    /** Torrents are played with peers, through this device's own server. */
    val torrents: Boolean = false,
    /** Another app to play in: null is here, "ask" asks each time. */
    val player: String? = null,
    /** Another app to play Live TV's channels in (issue 21): "" goes as [player] does, [LIVE_HERE] is here, "ask" asks each time. This device's, as [player] is. */
    val livePlayer: String = "",
    val turnButtons: Boolean = true, val sizeMark: Boolean = true,
    /** The player's choices (Subtitles, Sound, Streams…) with their names beside their pictures; off, the pictures alone, each named under the mouse. */
    val buttonNames: Boolean = false,
    /** On a TV, a round button's name while the remote is on it (a title's page, the player's bar); off (as it starts), the pictures alone. This screen's, not synced. */
    val focusNames: Boolean = false,
    /** Pictures of other moments over the timeline, as the mouse or a finger goes along it. */
    val previews: Boolean = true,
    /** After a while paused, the title, the episode and its story over the picture. */
    val pauseDetails: Boolean = true,
    /** While a video opens, the streams being tried and what is being done; off, only the title's picture. */
    val openingStreams: Boolean = true,
    /** Which stream? shows each stream's name whole, as its source writes it (its emojis, every tag and number), rather than tidied into lines and tags. */
    val wholeStreamNames: Boolean = false,
    /** Its age rating a moment as a video starts, where it has one. */
    val startRating: Boolean = true,
    /** As it starts, what IMDb's parents guide says is in it (violence, nudity and the like, and how much) in place of the age rating alone. */
    val startAdvice: Boolean = true,
    /** The speed a video starts at, each type's own; a watch party, Live TV and music play at 1, and a private space has one of its own ([SpaceData.speed]). */
    val speeds: Speeds = Speeds(),
    /** How fast audiobooks are heard (their player's Speed), the voice's pitch kept. */
    val listenSpeed: Float = 1f,
    val leftSwipe: Swipe = Swipe.Brightness, val rightSwipe: Swipe = Swipe.Volume, val doubleTap: Boolean = true,
    /** A double tap in the middle third plays and pauses (issue 18); the left and right thirds still move back and ahead. */
    val tapMiddle: Boolean = true, val swipeSeek: Boolean = true, val turning: Turning = Turning(), val holdFast: Boolean = true,
    /** On a computer, a click shows and hides the controls, as a tap does on a phone; off, moving the mouse brings them up. */
    val clickControls: Boolean = false,
    /** Leaving the app in the middle of a video leaves it in a small window. */
    val floatAway: Boolean = true,
    val text: Tint = Tint.White, val textSolid: Int = 100, val edge: Edge = Edge.Outline, /** Its outline's thickness and how wide its lines go ([SubtitleLook]). */ val subtitles: SubtitleLook = SubtitleLook(), val bold: Boolean = true, val font: Letters = Letters.Plain,
    /** How dark the box behind is; -1 is from before it could be set. */
    val box: Int = -1, val boxTint: Tint = Tint.Black,
    /** The letters', the edge's and the box's colours as picked from a hue and its shade ([SubHue]), 0xRRGGBB; -1: [text]'s, the edge black (white on dark letters), [boxTint]'s.
     *  [text] and [boxTint] still say the nearest of the old few, for a version before; one changed there (no longer the nearest) stands over these. */
    val textRgb: Int = -1, val edgeRgb: Int = -1, val edgeSolid: Int = 100, val boxRgb: Int = -1,
    /** A TV asked once, as it starts, which look it is to have: Smooth or the full one (LookChoice.kt). This device's. */
    val lookAsked: Boolean = false,
    val graphics: Graphics = Graphics.Auto, val room: Room = Room.Ink, val accent: Accent = Accent.Lime, val start: Tab = Tab.Home, val names: Names = Names.Below,
    /** A phone's tabs at the bottom. */
    val dock: Dock = Dock.Classic,
    /** The tabs slide away while the page scrolls, either way, and back once it stops (not [Dock.Adaptive], which grows small instead). */
    val dockHides: Boolean = true,
    /** Tabs left out of the navigation bar: only those [Tab.optional] where it is. */
    val hiddenTabs: Set<Tab> = emptySet(),
    /** The Browser's: its tab, search engine, suggestions, pins and pages opened lately (one field: Prefs has as many as a JVM method takes). */
    val browser: BrowserPrefs = BrowserPrefs(),
    /** The category Home, Explore and Search are about ([Media]), and those put away. */
    val media: Media = Media.Films, val hiddenMedia: Set<Media> = emptySet(),
    /** Home split into categories; off, one Home of every source, Music a tab of its own and Explore's kinds its own tabs, as before there were categories. */
    val categories: Boolean = true,
    /** The app's colour is the category's in use ([Media.color]), and changes as another is chosen (Discord: Roni). */
    val mediaColours: Boolean = false,
    /** A category's colour where the person chose another than its own: by the category's name, as 0xAARRGGBB. */
    val mediaTints: Map<String, Long> = emptyMap(),
    /** Each category's source on Home, by the category's name. */
    val mediaSource: Map<String, String> = emptyMap(),
    /** Where a source shows, where the person chose otherwise than it says ([mediaOf]): by source id, the categories' names. */
    val placed: Map<String, List<String>> = emptyMap(),
    /** Sources a person put first in a category, in their order: by the category's name. */
    val mediaOrder: Map<String, List<String>> = emptyMap(),
    /** Watch on's sources as the person arranged them (by source id): its first plays at Watch, and other sources are looked in in this order. */
    val watchOrder: List<String> = emptyList(),
    /** Live TV's row on Home, and the playlists and sources left out of it (by address or source id). These, down to [liveRowFrom], are each profile's own ([liveOwn]). */
    val liveHome: Boolean = true, val liveOff: Set<String> = emptySet(),
    /** Favourites (channels kept on Home before there were groups), in their order, and those taken out of the row: by title key. */
    val livePinned: List<String> = emptyList(), val liveHidden: Set<String> = emptySet(),
    /** The person's own groups of channels, and the one Live TV's row on Home shows (its id; "" is Favourites). */
    val liveGroups: List<LiveGroup> = emptyList(), val liveRowFrom: String = "",
    /** Channels drawn in circles rather than rounded squares, on Home and on Live TV's page. */
    val liveRound: Boolean = false,
    /** The programme guide: what is on under channels and in the player, and Live TV's Guide. */
    val liveGuide: Boolean = true,
    /** Guides' addresses (XMLTV) the person added, besides those the playlists name. */
    val liveGuides: List<String> = emptyList(),
    /** A channel's guide chosen by hand: by its title key, the guide's channel id ("" for none). */
    val liveGuideOf: Map<String, String> = emptyMap(),
    /** What posters wear ([PosterLook]): HD, 4K, DUB and the like, their scores. */
    val posters: PosterLook = PosterLook(),
    /** Completed's order, and episodes' and chapters' on a title's page by category ([Orders]). */
    val orders: Orders = Orders(),
    /** Leaving the player, a note when what was watched waits in another category's Keep watching ([Store.elsewhere]). */
    val sayElsewhere: Boolean = true,
    /** How big posters are, in hundredths of what suits the device, where its kind has none of its own ([PosterLook.sizes], [posterSizeOn]). */
    val posterSize: Int = 100,
    /** A source's posters beside the others' (a manga's smaller than a film's), in hundredths: by source id. */
    val posterSizes: Map<String, Int> = emptyMap(),
    /** Keep watching's cards: the episode's own wide picture, the title's (its page's background), or its poster; null is what suits the device ([cards]).
     *  This device's, as its screen is: not synced (wide on a television, posters on a phone). */
    val watchCards: WatchCards? = null,
    /** Easier to see: quiet words and lines brighter; the focus ring twice as thick; nothing see-through (no glass). */
    val contrast: Boolean = false, val thickRing: Boolean = false, val solid: Boolean = false,
    /** Any theme as frosted glass over soft lights of colour, as [Room.Glass] is (which always is). */
    val glassy: Boolean = false,
    /** The person's own theme in use, where [room] is [Room.Custom]: part of the look (its code), so it goes with the profile. */
    val theme: OwnTheme? = null,
    /** The person's own themes, made or kept from a friend: Appearance's Your themes. */
    val themes: List<OwnTheme> = emptyList(),
    /** Light by day (7 in the morning to 7 at night), and the theme chosen, or Dark, at night. */
    val timed: Boolean = false,
    /** A few faint snowflakes drifting down over the pages from 1 to 25 December ([Snow]): never over a video or a reader, nor with light graphics, nor on a TV. */
    val snow: Boolean = true,
    /** The other Christmas touches, 1 to 25 December ([christmasNow]): the hat, holly, fairy lights and snow on the tabs (never on a TV), the Christmas films and the days to the 25th. */
    val christmas: Boolean = true,
    /** The app's icon and how it opens ([AppLook]): Prefs' own "appIcon" until there was no room ([appIconMoved]). */
    val app: AppLook = AppLook(),
    /** The theme and colour to go back to on the 26th, where a look of the season was taken ([christmasLooks]). */
    val roomBack: Room? = null, val accentBack: Accent? = null,
    /** The looks of the season have been offered on Home, once ([ChristmasCards]); they stay in Appearance. */
    val christmasOffered: Boolean = false,
    /** The year whose Merry Christmas was said on the 25th, so it is said once. */
    val greetedYear: Int = 0,
    /** A press clicks on a television and buzzes lightly on a phone. */
    val feel: Boolean = false,
    /** Home: the banner big or low; rows and cards closer together; an episode's picture and name hidden until it is watched. */
    val bannerSize: BannerSize = BannerSize.Big, val compact: Boolean = false, val spoilers: Boolean = false,
    /** Home on a wide screen: as it is, or Spotlight (the title in focus fills the top, the rows stepping up under it one at a time). */
    val homeStyle: HomeStyle = HomeStyle.Standard,
    /** The player's controls: everything, or only the timeline and play. Phones: the time and battery at its top. */
    val minimal: Boolean = false, val playerClock: Boolean = false,
    /** Behind the player's controls: how dark the picture goes ([shadeLevel] for [Shade.Own], in hundredths), and the glass behind the buttons (PlayerLook.kt). */
    val controlShade: Shade = Shade.Strong, val shadeLevel: Int = 50, val buttonGround: ButtonGround = ButtonGround.Picture,
    /** The player's buttons where the person put them, the same on every device (each shows those it has); none: as the app has them ([standardBars]).
     *  Not "controlBars", which held each kind of device's own: read as these, those would be empty bars. */
    val playerBars: ButtonBars? = null,
    /** Televisions: the app drawn this many hundredths in from each edge, for those that cut them off; a clock on Home; posters drift by after so many minutes untouched (0: never). */
    val edges: Int = 0, val tvClock: Boolean = false, val screensaver: Int = 0,
    /** Home's parts in the person's order (those not in it after, as they come), and those hidden ([homeOrder]). */
    val homeRows: List<HomePart> = emptyList(), val homeOff: Set<HomePart> = emptySet(),
    /** Each source's Home as the person dragged it ([homeLines]): its rows by name and Home's parts among them; and its rows hidden. By source id. */
    val homeMix: Map<String, List<String>> = emptyMap(), val rowsOff: Map<String, Set<String>> = emptyMap(),
    /** The ready-made collections that fill themselves were offered (made, or put away): not again. */
    val fillOffered: Boolean = false,
    /** The library's order, and what it shows only (unread, downloaded, started) where a shelf holds what is read: the person's. */
    val librarySort: LibrarySort = LibrarySort.Saved, val libraryOnly: Set<LibraryOnly> = emptySet(),
    /** The library's manga and novels asked for new chapters every so many hours while the app is open (0: only by hand), those their source says are finished left out ([Store.updateLibrary]). This device's. */
    val libraryEvery: Int = 24, val librarySkipEnded: Boolean = true,
    /** New chapters found by the library's update download by themselves: of titles being read, of all, or none. This device's, as its downloads are. */
    val downloadNew: NewDownloads = NewDownloads.Off,
    /** The app's letters (its own, the device's, or serif), and how big all its words are, in hundredths. */
    val letters: AppLetters = AppLetters.Own, val textSize: Int = 100,
    /** Phones: Home's and Explore's bar at the top as the page scrolls. This phone's, not synced. */
    val topBar: TopBar = TopBar.Fades,
    /** How round a poster's corners are. */
    val corners: Corners = Corners.Soft,
    /** How much moves; null: what suits the device (see Store.motion). */
    val moves: Motion? = null,
    val dns: Resolver = Resolver.Off, val dnsUrl: String = "", val mirror: Boolean = false,
    /** An http proxy for everything but this device and its own network ([proxyAt]): "" for none. This device's, as its network is: not synced. */
    val proxy: String = "",
    /** Null: the first there is. [downloadSize] 0: the best. */
    val downloadPlace: String? = null, val downloadWifi: Boolean = true, val downloadsAtOnce: Int = 2, /** How many pieces of one download are asked for at once; 0: as this device does ([downloadParts]). */ val downloadParts: Int = 0, val downloadSize: Int = 0, val downloadsGo: Boolean = false, /** The subtitles' languages a download keeps ([languagesOf]'s names; empty: none), as last chosen; null: the person's own and English ([downloadLangs]). */ val downloadSubs: List<String>? = null, /** One of them found nowhere is translated from another. */ val downloadTranslate: Boolean = false, /** Of a source's files of one quality, a download takes the largest rather than the smallest. */ val downloadLarger: Boolean = false, /** The language a download's subtitles are translated from where its source has it ([languagesOf]'s name); null: English, else the first it has ([translateBase]). */ val downloadTranslateFrom: String? = null, /** As an episode that is downloaded is watched, this many after it download too; 0 for none. */ val downloadsAhead: Int = 0, /** What is downloading shows as a bar over the tabs' pages. */ val downloadsBar: Boolean = true, /** A download done says so a moment at the foot of the screen. */ val downloadsSay: Boolean = true,
    /** Null: the device's. */
    val language: String? = null,
    /** Sources' categories and rows in the app's language. */
    val sayLabels: Boolean = true,
    /** Explore's tab ([exploring]): anime, manga where [exploreManga], light novels where [exploreNovels], short dramas where [exploreShorts], else films and shows. */
    val exploreAnime: Boolean = false, val exploreManga: Boolean = false, val exploreNovels: Boolean = false, val exploreShorts: Boolean = false, val exploreLanguage: String? = null, val exploreCountry: String? = null,
    /** Which catalog Explore shows for films and shows, as last looked at ([Catalog.id]): "explore" TMDB's, "addons" the Stremio add-ons'; "" the Nuvio collection where there is one (one comes built in), TMDB's where not ([catalogShown]). */ val exploreFrom: String = "",
    /** The catalogs Explore has turned on (with two or more, a switch between them at its top), and the person's own lists in them; Prefs' own "exploreSwitch" until there were several ([exploreSwitchMoved]). */ val explorer: ExploreLook = ExploreLook(),
    /** Swipe (Shorts): titles from the one source Home shows only, not every Shorts source mixed together (as it is unless chosen). Was swipeAll, off then: renamed so every Shorts source became what it does at first. */ val swipeOne: Boolean = false,
    /** A party's messages cross the video: 0, 1, 2 for small to large, and slow to fast. */
    val bullets: Boolean = true, val bulletSize: Int = 1, val bulletSpeed: Int = 1,
    /** Phones: the system's line of time and battery is out of the way. Off to begin with; once "noBar", on for everyone, left behind so every phone had its bar back. */
    val hideBar: Boolean = false,
    /** Computers: the window fills the screen. */
    val fullScreen: Boolean = false,
    /** For files that aren't in UTF-8; null is found out. */
    val encoding: String? = null,
    /** Computers: lists' scroll bars stay in sight, faint, rather than only while they move or the mouse is near. */
    val scrollBars: Boolean = false,
    /** Manga: how each title's pages are laid out where the person chose (else [readingFor] guesses), and whether extensions for adults are shown. */
    val readingOf: Map<String, Reading> = emptyMap(), val adult: Boolean = false,
    /** Private space's line in Settings, outside it too: turned on and off by tapping the logo at the foot of Settings 7 times. */ val spaceLine: Boolean = false,
    /** Manga read page by page, in a window wider than high: two pages side by side, as an open book. This screen's, not synced. */
    val twoPages: Boolean = true,
    /** Manga: how every title's pages look and are read ([ReaderLook]). */
    val reader: ReaderLook = ReaderLook(),
    /** Novels: the size of their words (sp), the room between lines, the page they are on, and their letters. */
    val bookSize: Int = 19, val bookLines: Float = 1.7f, val paper: Paper = Paper.Night, val bookSerif: Boolean = true, val bookWide: Int = 680,
    /** Novels: how fast they scroll by themselves (1 to 10), the screen kept on, the volume keys scrolling them (down goes on, or the other way round), and a colour over the page. */
    val bookSpeed: Int = 4, val bookAwake: Boolean = true, val bookVolumeKeys: Boolean = false, val bookVolumeInverted: Boolean = false,
    val bookTint: PageTint = PageTint.None, val bookTintStrength: Int = 30,
    /** Novels: where a tap goes back or on ([TapZones]), page by page or scrolling. */
    val bookTapZones: TapZones = TapZones.Sides,
    /** Novels: read page by page, each turned as a book's (else scrolled down). */
    val bookPages: Boolean = false,
    /** Novels: the room left and right of the words (dp; -1 the screen's own, [bookSidesOf]) and above and below them (dp, added to what the reader keeps), as the person sets them. */
    val bookSides: Int = -1, val bookEnds: Int = 0,
    /** Novels: sounds behind them ([Ambience]). */
    val ambience: Ambience = Ambience(),
    /** Translation: manga pages and novels' chapters translated as they are read (with Google's free translator), and into which language (an app language's code; "" the app's own). */
    val mangaTranslate: Boolean = false, val novelTranslate: Boolean = false, val translateTo: String = "",
    /** What translates: "" Google (free), "ai" the person's own AI ([Keys.aiAddress]). */ val translator: String = "",
    /** A manga's pages read online by Google Lens ([lensWords]), their pictures sent to Google, rather than on this device: for languages it can't read (Arabic on Android). */ val pagesOnline: Boolean = false,
    /** How the person's own AI translates: "" natural, "literal", "literary" ([AiStyle]). */ val aiStyle: String = "",
    /** What the person tells their own AI besides, in their words ("Keep honorifics"): added to the style's instruction. */ val aiPrompt: String = "",
    /** How fast a novel is read aloud: 1 is the voice's own pace. */
    val bookRate: Float = 1f,
    /** The voice chosen for each language a novel is in ("en" → its id); none is the best there is. */
    val bookVoices: Map<String, String> = emptyMap(),
    /** Names the person gave their devices that sync, by each one's sync id: shown in Sync's list on all of them, and sent by that device as its own. */
    val deviceNames: Map<String, String> = emptyMap(),
    /** Microsoft's online voices for reading aloud: off until the person turns them on, as what is read is sent there. */
    val onlineVoices: Boolean = false,
    /** The person's own groups of Stremio add-ons, each one source on Home. */
    val addonGroups: List<AddonGroup> = emptyList(),
    /** Add-ons' and groups' rows on Home as the person arranged them: by the add-on's address, or [ADDON_GROUP] and the group's id. */
    val catalogs: Map<String, RowsLayout> = emptyMap(),
) {
    val outline get() = subtitles.outline
    val boxSolid get() = if (box >= 0) box else if (ground) 70 else 0
    /** Novels: the room after each paragraph, in tenths of the words' size ([BOOK_GAPS]; [Ambience.gap]), and that room in dp. */
    val bookGap get() = ambience.gap.coerceIn(BOOK_GAPS)
    val bookGapDp get() = bookSize * bookGap / 10f
    /** The phone turned with the video ([Turning.withVideo]). */
    val turn: Boolean get() = turning.withVideo
    /** HD, 4K, DUB and the like on posters ([PosterLook.tags]). */
    val tags get() = posters.tags
    /** The icon on the home screen, the Dock or the taskbar ([AppLook.icon]). */
    val appIcon get() = app.icon
    /** The trailer begins with its sound ([TrailerLook.sound]), this many seconds after its page opens ([TrailerLook.wait]). */
    val trailerSound get() = trailer.sound
    val trailerWait get() = trailer.wait
    /** The app a title plays in: null here, "ask", or another's package. Live TV's own choice where there is one. */
    fun playerFor(live: Boolean): String? = if (!live || livePlayer.isEmpty()) player else livePlayer.takeIf { it != LIVE_HERE }
    /** Subtitles as they first look. */
    fun plainText() = Prefs().let { d -> copy(size = d.size, raise = d.raise, ground = d.ground, text = d.text, textSolid = d.textSolid, edge = d.edge, bold = d.bold, font = d.font, box = d.box, boxTint = d.boxTint, textRgb = d.textRgb, edgeRgb = d.edgeRgb, edgeSolid = d.edgeSolid, boxRgb = d.boxRgb, encoding = d.encoding, subtitles = d.subtitles.copy(forced = subtitles.forced, noSounds = subtitles.noSounds, knows = subtitles.knows)) }
}

/** What a novel's page looks like: its ground and its ink. */
enum class Paper(val word: String, val ground: Long, val ink: Long) {
    Night("Night", 0xFF0E0F11, 0xFFD9D6CF), Black("Black", 0xFF000000, 0xFFB8B8B8), Sepia("Sepia", 0xFFF3E9D2, 0xFF4A3B28), Day("Day", 0xFFFAFAF7, 0xFF1D1D1F);
    val label get() = tr(word)
}

enum class Reading(val word: String) { Strip("Long strip"), Pages("Page by page"), Right("Right to left"); val label get() = tr(word) }

/** The manga reader's settings, for every title: the person's, synced. */
@Serializable @Immutable
data class ReaderLook(
    /** A page at a time: how it fits the screen. */
    val fit: PageFit = PageFit.Auto,
    /** What is around the pages. */
    val ground: PageGround = PageGround.Black,
    val filter: PageFilter = PageFilter.None,
    /** A colour over the pages, and how strong it is (percent). */
    val tint: PageTint = PageTint.None, val tintStrength: Int = 30,
    /** The plain margins a scan has around its drawing (white or black) are cut away. */
    val crop: Boolean = false,
    /** Pages that are a webtoon's tall slices are read as a long strip, however the title is read otherwise. */
    val stripWhenLong: Boolean = false,
    /** The page's number at the bottom, while the bars are hidden. */
    val pageNumber: Boolean = true,
    /** Pulled on past the last page (or the first), the next chapter (or the one before) opens. */
    val pull: Boolean = true,
    /** How fast it scrolls by itself, 1 to 10. */
    val speed: Int = 4,
    /** Android: the volume keys turn pages (down is the next), or the other way round. */
    val volumeKeys: Boolean = false, val volumeInverted: Boolean = false,
    /** The screen doesn't go dark while reading. */
    val awake: Boolean = true,
    /** Phones: the system's bars are hidden while reading. */
    val fullScreen: Boolean = true,
    /** The screen's brightness while reading, 5 to 100; -1 is the system's. */
    val light: Int = -1,
    /** Every page of a chapter is fetched as it opens, not only those near. */
    val loadAll: Boolean = false,
    /** How wide a long strip's pages are, in points: 0 as suits the window ([readingColumn]), -1 the window's whole width. */
    val width: Int = 0,
    /** Where a tap goes back or on, page by page or in a long strip ([TapZones]). */
    val tapZones: TapZones = TapZones.Sides,
    /** The time and the battery at the bottom, while the bars are hidden. */
    val clock: ReadClock = ReadClock(),
    /** Page by page: how one page goes over to the next. */
    val turn: PageTurn = PageTurn.Curl,
    /** A long strip goes straight on into the next chapter, its pages after the last one's (Silent Monarch, Discord), and back into the one before, above its first (Lims); off, as at first, it is pulled or pressed for. */
    val flow: Boolean = false,
    /** Page by page: read panel by panel ([PanelView]), a tap going on to the next, close up. */
    val panels: Boolean = false,
    /** What the panels not read look like meanwhile. */
    val otherPanels: OtherPanels = OtherPanels.Dimmed,
)

/** Read panel by panel, the others: [Dimmed], or those to come [Hidden] until they are come to. */
enum class OtherPanels(val word: String) { Dimmed("Dimmed"), Hidden("Hidden until you get to them"); val label get() = tr(word) }

/**
 * How a manga's or a novel's page goes over to the next, page by page (genome, Discord): [Curl] as paper does ([paperTurn]),
 * [Slide] flat, or [None], there at once. A finger's drag moves the pages with it whichever it is.
 */
enum class PageTurn(val word: String) {
    Curl("Curl"), Slide("Slide"), None("None");
    val label get() = tr(word)
    /** As it is done here: where graphics are [light] nothing curls, and it is [instead]. */
    fun here(light: Boolean, instead: PageTurn) = if (this == Curl && light) instead else this
}

/**
 * Where a tap on a manga's or a novel's page goes back (a page, or a screen up a long strip or a scrolled novel) or on,
 * as Lims asked on Discord: the left and right thirds, the top and bottom thirds, or nowhere. The middle shows the bars.
 */
enum class TapZones(val word: String) {
    Sides("Left and right"), Ends("Top and bottom"), Off("Off");
    val label get() = tr(word)
    /** A tap at [x] across and [y] down (0 to 1): -1 back, 1 on, 0 the bars. [backwards]: read from the right, its sides swapped. */
    fun at(x: Float, y: Float, backwards: Boolean = false): Int = when (this) {
        Sides -> (if (x < 1 / 3f) -1 else if (x > 2 / 3f) 1 else 0) * (if (backwards) -1 else 1)
        Ends -> if (y < 1 / 3f) -1 else if (y > 2 / 3f) 1 else 0
        Off -> 0
    }
}

/** Page by page: [Auto] shows a book's page whole in a wide window and as wide as the screen on a phone, scrolling down. */
enum class PageFit(val word: String) { Auto("Automatic"), Whole("Whole page"), Width("Fit width"), Height("Fit height"); val label get() = tr(word) }
/** [Theme]: the app's own ground, as chosen in Appearance. */
enum class PageGround(val word: String, val colour: Long) { Black("Black", 0xFF000000), Gray("Grey", 0xFF3A3B3E), White("White", 0xFFFFFFFF), Theme("As the app", 0); val label get() = tr(word) }
enum class PageFilter(val word: String) { None("None"), Gray("Black and white"), Sepia("Sepia"), Invert("Inverted"); val label get() = tr(word) }
enum class PageTint(val word: String, val colour: Long) { None("None", 0), Warm("Warm", 0xFFFF9A3C), Red("Red", 0xFFE0342B), Green("Green", 0xFF3FAE5A), Blue("Blue", 0xFF3A7BE0); val label get() = tr(word) }

/**
 * How a title is read where the person hasn't said: Korean and Chinese webtoons as a long strip, Japanese manga page by
 * page from the right, other comics page by page; most sites that say nothing carry webtoons.
 */
fun readingFor(tags: List<String>, lang: String?): Reading {
    val t = tags.map { it.lowercase() }
    fun any(vararg w: String) = t.any { tag -> w.any { it in tag } }
    return when {
        any("manhwa", "manhua", "webtoon", "long strip", "full color", "full colour") -> Reading.Strip
        any("manga") || lang?.startsWith("ja") == true -> Reading.Right
        any("comic", "western") -> Reading.Pages
        else -> Reading.Strip
    }
}
enum class Graphics(val word: String) { Auto("What suits this device"), Light("Lighter"), Full("Full"); val label get() = tr(word) }
/** Classic: solid, or glass where glass is on ([Ink.glass]), its open tab on the accent. The others are frosted glass: icons only; icons only and small while scrolling down; icons with their names. */
/** A phone's tabs ([Prefs.dock]). [Islands]: on Home, the source, the tabs folded into one button and the profile, side by side at the bottom (Islands.kt); elsewhere as [Compact]. [Wheel]: the tabs on a wheel between two buttons of the tab's own, on every tab (Wheel.kt). */
enum class Dock(val word: String) { Classic("Classic"), Compact("Compact"), Adaptive("Adaptive"), Expanded("Always expanded"), Islands("Islands"), Wheel("Wheel"); val label get() = tr(word) }
/** Keep watching's cards as chosen, else posters on a phone or tablet and the episode's picture on a television or computer. */
fun Prefs.cards(platform: Platform) = watchCards ?: if (platform.mobile) WatchCards.Posters else WatchCards.Wide
enum class WatchCards(val word: String) { Wide("Episode pictures"), Backdrops("Title pictures"), Posters("Posters"); val label get() = tr(word) }
/** The parts of Home below the banner that can be moved and hidden: friends here now, Live TV, Keep watching, the source's categories, and its rows. */
/** [Banner]: the banner's first slides are what of the person's is out today; where it is in the order doesn't matter. */
enum class HomePart(val word: String) { Banner("Out today in the banner"), Friends("Friends here now"), Live("Live TV"), Watching("Keep watching"), JustOut("Just out for you"), Coming("Coming this week"), ForYou("For you"), Because("Because you watched"), Categories("Categories"), Rows("The source's rows"); val label get() = tr(word) }
/** The parts in the person's order; one new since it was put in order goes after the part it follows here (Just out for you after Keep watching), not at the end. */
fun Prefs.homeOrder(): List<HomePart> {
    val out = homeRows.distinct().toMutableList()
    for ((i, p) in HomePart.entries.withIndex()) if (p !in out) {
        val before = (i - 1 downTo 0).map { HomePart.entries[it] }.firstOrNull { it in out }
        out.add(if (before == null) 0 else out.indexOf(before) + 1, p)
    }
    return out
}

/** A line of Home below the banner: one of its parts, or one of the source's own rows by its name. */
sealed interface HomeLine {
    data class Part(val part: HomePart) : HomeLine
    data class Of(val name: String) : HomeLine
    /** One of friends' rows (plans, watched lately, what they like). */
    data class Friend(val row: FriendRow) : HomeLine
    /** My list and the collections, one row ([HomeShelf]). */
    data object Mine : HomeLine
    /** As kept in [Prefs.homeMix]: a part or a friends' row marked apart from a row of the same name. */
    val key get() = when (this) { is Part -> "\u0001" + part.name; is Friend -> "\u0002" + row.name; is Mine -> "\u0003Mine"; is Of -> name }
}

/** What Home's lines need of friends: their rows in order, which are on, and where they went before they could be dragged. */
class FriendLines(val order: List<FriendRow>, val on: Set<FriendRow>, val at: RowsAt) {
    companion object { val None = FriendLines(emptyList(), emptySet(), RowsAt.AfterWatching) }
}

/**
 * [source]'s Home, line by line: as the person dragged it, where they did, with what is new put after what came before it as
 * it would be without; else the parts in their order, the source's rows where "its rows" is.
 */
fun Prefs.homeLines(source: String?, rowNames: List<String>, friends: FriendLines = FriendLines.None): List<HomeLine> {
    // Friends' rows where they were put before (after Keep watching, after the categories, or at the end).
    val theirs = friends.order.map { HomeLine.Friend(it) }
    // The banner's slides are switched on and off on their own: where they are in the order says nothing.
    val plain = homeOrder().filter { it != HomePart.Banner }.flatMap { when (it) {
        HomePart.Rows -> rowNames.map { n -> HomeLine.Of(n) } + (if (friends.at == RowsAt.End) theirs else emptyList())
        HomePart.Watching -> listOf(HomeLine.Part(it), HomeLine.Mine) + (if (friends.at == RowsAt.AfterWatching) theirs else emptyList())
        HomePart.Categories -> listOf(HomeLine.Part(it)) + (if (friends.at == RowsAt.AfterCategories) theirs else emptyList())
        else -> listOf(HomeLine.Part(it))
    } }
    val saved = source?.let { homeMix[it] } ?: return plain
    val known = plain.associateBy { it.key }
    val out = saved.mapNotNull { known[it] }.distinct().toMutableList()
    for ((i, l) in plain.withIndex()) if (l !in out) {
        val before = (i - 1 downTo 0).map { plain[it] }.firstOrNull { it in out }
        out.add(if (before == null) 0 else out.indexOf(before) + 1, l)
    }
    return out
}

fun Prefs.hidden(source: String?, l: HomeLine, friends: FriendLines = FriendLines.None) = when (l) {
    is HomeLine.Part -> l.part in homeOff
    is HomeLine.Friend -> l.row !in friends.on
    is HomeLine.Mine -> !orders.homeMine
    is HomeLine.Of -> HomePart.Rows in homeOff || source != null && l.name in rowsOff[source].orEmpty()
}

/** [source]'s Home put as [lines]; rows it has had that aren't loaded now keep their place at the end. */
fun Prefs.withLines(source: String, lines: List<HomeLine>): Prefs {
    val keys = lines.map { it.key }
    val kept = homeMix[source].orEmpty().filter { it !in keys }
    return copy(homeMix = homeMix + (source to keys + kept), homeRows = (lines.mapNotNull { (it as? HomeLine.Part)?.part } + HomePart.entries).distinct())
}
/** Whether Streamlah TV's Home has [l]: the source's rows, Keep watching, My list and Live TV. The rest is only on the other app's. */
fun onLiteHome(l: HomeLine) = l is HomeLine.Of || l is HomeLine.Mine || l is HomeLine.Part && (l.part == HomePart.Live || l.part == HomePart.Watching)
/** [some] of these lines as they were put in order, in the places those same ones had: the ones not among them stay where they are. */
fun List<HomeLine>.withOrder(some: List<HomeLine>): List<HomeLine> { val next = some.iterator(); val keys = some.map { it.key }.toSet(); return map { if (it.key in keys && next.hasNext()) next.next() else it } }
enum class Corners(val word: String, val dp: Int) { Square("Square", 3), Soft("Soft", 10), Round("Round", 20); val label get() = tr(word) }
enum class TopBar(val word: String) { Fades("Fades in"), Fixed("Always solid"), Hides("Hides, then back"), Scrolls("With the page"); val label get() = tr(word) }
/** New ones go at the end: a look's code holds the place. The fancy ones are Latin, Cyrillic or Vietnamese letters; others are the device's. */
enum class AppLetters(val word: String) { Own("Streamlah's"), Device("This device's"), Serif("Serif"), Rounded("Rounded"), Condensed("Bold display"), Hand("Handwritten"), Pixel("Retro"); val label get() = tr(word) }
enum class HomeStyle(val word: String) { Standard("Standard"), Spotlight("Spotlight"); val label get() = tr(word) }
enum class BannerSize(val word: String) { Big("Big"), Low("Compact"); val label get() = tr(word) }
enum class Names(val word: String) { Below("Below the picture"), On("On the picture"), Hidden("Hidden"); val label get() = tr(word) }
/** [panel]: what lies over a page (sheets, menus), where [raised] would let the page show through. [glass]: see [Modifier.ground]. */
enum class Room(val word: String, val base: Long, val raised: Long, val line: Long, val text: Long = 0xFFF5F1E8, val mute: Long = 0xFFA4A59F, val light: Boolean = false, val panel: Long = raised, val glass: Boolean = false) {
    /** Light or dark, as the device is. */
    System("As this device", 0, 0, 0),
    Light("Light", 0xFFF5F4F0, 0xFFFFFFFF, 0xFFE3E1DA, 0xFF17181C, 0xFF66676C, true), Pink("Pink", 0xFFFDECF3, 0xFFFFFAFC, 0xFFF4CFDF, 0xFF2B1621, 0xFF86606F, true),
    Ink("Dark", 0xFF0B0C0F, 0xFF17191E, 0xFF2A2D34), Black("Pure black", 0xFF000000, 0xFF101113, 0xFF232528), Navy("Navy", 0xFF090E1A, 0xFF141B2C, 0xFF263149),
    Plum("Plum", 0xFF140A14, 0xFF231523, 0xFF3A273A), Forest("Forest", 0xFF08110D, 0xFF131F19, 0xFF25352C), Coffee("Coffee", 0xFF120D0A, 0xFF201813, 0xFF362A22),
    /** Frosted: cards and rows let the colours of the ground through. */
    Glass("Glass", 0xFF0B0D1A, 0x1CFFFFFF, 0x38FFFFFF, 0xFFF5F6FA, 0xFFB3B6C6, panel = 0xFF1A1D30, glass = true),
    /** The person's own ([Prefs.theme]); these colours only where it has none. Not among the tiles. */
    Custom("Your own", 0xFF0B0C0F, 0xFF17191E, 0xFF2A2D34),
    /** Christmas's own ([christmasLooks]), after Custom so look codes keep their places: among the tiles only in the season, and left on the 26th ([endChristmasLook]). */
    Pine("Pine", 0xFF071410, 0xFF102219, 0xFF22382D), Cranberry("Cranberry", 0xFF160A0D, 0xFF261318, 0xFF3F2229);
    fun resolved(dark: Boolean) = if (this == System) (if (dark) Ink else Light) else this
    /** Christmas's own: shown and kept only in the season. */
    val seasonal get() = this == Pine || this == Cranberry
    val label get() = tr(word)
}
/** The themes shown as tiles: all but the person's own. */
val readyRooms = Room.entries - Room.Custom
/** [deep] on light backgrounds, where the bright one couldn't be read. */
enum class Accent(val word: String, val argb: Long, val deep: Long) {
    Lime("Lime", 0xFFC7F24A, 0xFF4E7A00), Pink("Pink", 0xFFFF7EB6, 0xFFC2337A), Blue("Blue", 0xFF6CB8FF, 0xFF1B67B8), Orange("Orange", 0xFFFFB14A, 0xFFA85F00), Violet("Violet", 0xFFB79CFF, 0xFF6846C4), Red("Red", 0xFFFF7A70, 0xFFC0352A), Mint("Mint", 0xFF5FE3B5, 0xFF0B7A57), White("Black or white", 0xFFF5F1E8, 0xFF1B1C20);
    val label get() = tr(word)
}

enum class Hide(val word: String, val more: String) { None("None", "The nearest to your quality is tried first"), Below("Lower than my quality", "Unless nothing else is left"), Above("Higher than my quality", "Saves data. Unless nothing else is left"); val label get() = tr(word); val note get() = tr(more) }
enum class Swipe(val word: String) { Brightness("Brightness"), Volume("Volume"), None("Nothing"); val label get() = tr(word) }
enum class Tint(val word: String, val argb: Long) {
    White("White", 0xFFFFFFFF), Yellow("Yellow", 0xFFFFEB3B), Cyan("Cyan", 0xFF4DD0E1), Green("Green", 0xFF81C784), Pink("Pink", 0xFFE040FB), Red("Red", 0xFFEF5350), Grey("Dark grey", 0xFF303030), Black("Black", 0xFF000000);
    fun at(percent: Int): Int = ((argb and 0xFFFFFF) or ((percent.coerceIn(0, 100) * 255L / 100) shl 24)).toInt()
    val label get() = tr(word)
}
/** A colour as 0xAARRGGBB, [percent] seen. */
fun solidOf(rgb: Int, percent: Int): Int = (rgb and 0xFFFFFF) or ((percent.coerceIn(0, 100) * 255 / 100) shl 24)
private fun Tint.rgb() = (argb and 0xFFFFFF).toInt()
private fun nearest(rgb: Int, all: List<Tint>) = all.minBy { t -> t.rgb().let { o -> (0..2).sumOf { i -> ((rgb shr i * 8 and 255) - (o shr i * 8 and 255)).let { it * it } } } }
/** The box's colours before any could be picked. */
val BOX_TINTS = listOf(Tint.Black, Tint.Grey, Tint.White)
/** The subtitle letters' colour, 0xRRGGBB: the one picked, unless a version before has changed [Prefs.text] since. */
val Prefs.textColour: Int get() = if (textRgb >= 0 && nearest(textRgb, Tint.entries) == text) textRgb else text.rgb()
val Prefs.boxColour: Int get() = if (boxRgb >= 0 && nearest(boxRgb, BOX_TINTS) == boxTint) boxRgb else boxTint.rgb()
/** The outline's or shadow's: the one picked, else black, or white on letters nearly black. */
val Prefs.edgeColour: Int get() = if (edgeRgb >= 0) edgeRgb else if (lightness(textColour) < .2f) 0xFFFFFF else 0
val Prefs.textArgb get() = solidOf(textColour, textSolid)
val Prefs.edgeArgb get() = solidOf(edgeColour, edgeSolid)
val Prefs.boxArgb get() = solidOf(boxColour, boxSolid)
fun Prefs.withText(rgb: Int) = copy(textRgb = rgb, text = nearest(rgb, Tint.entries))
fun Prefs.withBox(rgb: Int) = copy(boxRgb = rgb, boxTint = nearest(rgb, BOX_TINTS))
/** How light a colour is, 0 to 1 (HSL's lightness). */
fun lightness(rgb: Int): Float { val c = listOf(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255); return (c.max() + c.min()) / 510f }
/** A colour of [deg] degrees round the wheel, wholly saturated, [light] light (HSL). */
fun hslRgb(deg: Float, light: Float): Int {
    val c = (1 - kotlin.math.abs(2 * light - 1)); val h = (deg % 360) / 60f; val x = c * (1 - kotlin.math.abs(h % 2 - 1)); val m = light - c / 2
    val (r, g, b) = when (h.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
    fun v(f: Float) = ((f + m) * 255 + .5f).toInt().coerceIn(0, 255)
    return (v(r) shl 16) or (v(g) shl 8) or v(b)
}
/** A subtitle colour's hue, and its eleven shades from black to white, 0% to 100% light in tens (as CloudStream's picker has a luminance row: Fallingsky, Discord, who asked for all eleven); grey's too. */
enum class SubHue(val word: String, val deg: Float) {
    Grey("Grey", -1f), Red("Red", 0f), Orange("Orange", 28f), Yellow("Yellow", 52f), Lime("Lime", 85f), Green("Green", 125f), Teal("Teal", 165f),
    Cyan("Cyan", 188f), Sky("Sky blue", 205f), Blue("Blue", 230f), Purple("Purple", 272f), Pink("Pink", 318f);
    val shades: List<Int> by lazy { if (deg < 0) GREYS else LIGHTS.map { hslRgb(deg, it) } }
    /** Its name; black or white at either end of its shades, whichever hue. */
    fun label(rgb: Int) = when (rgb) { 0 -> tr("Black"); 0xFFFFFF -> tr("White"); else -> tr(word) }
    companion object {
        private val LIGHTS = (0..10).map { it / 10f }
        private val GREYS = LIGHTS.map { l -> (l * 255 + .5f).toInt().let { (it shl 16) or (it shl 8) or it } }
        /** The hue and shade nearest [rgb]: itself where it is one of them. Black and white are every hue's: [was]'s where given, else grey's. */
        fun of(rgb: Int, was: SubHue? = null): Pair<SubHue, Int> = entries.flatMap { h -> h.shades.mapIndexed { i, c -> Triple(h, i, c) } }
            .minBy { (_, _, c) -> (0..2).sumOf { i -> ((rgb shr i * 8 and 255) - (c shr i * 8 and 255)).let { it * it } } }
            .let { (h, i, c) -> if (was != null && (i == 0 || i == LIGHTS.lastIndex) && was.shades[i] == c) was to i else h to i }
    }
}
enum class Edge(val word: String) { None("None"), Outline("Outline"), Shadow("Shadow"); val label get() = tr(word) }
/** A subtitle's letters: the three every device has, StreamLah's own fonts ([bundledSubFont]), and the person's own font file ([SUB_FONT_FILE]). */
enum class Letters(val word: String) { Plain("Plain"), Serif("Serif"), Mono("Typewriter"), Rounded("Rounded"), Condensed("Bold display"), Hand("Handwritten"), Pixel("Retro"), Own("Your own font"); val label get() = tr(word) }
val encodings: Map<String, String> = linkedMapOf(
    "Chinese, simplified" to "GB18030", "Chinese, traditional" to "Big5", "Japanese" to "Shift_JIS", "Korean" to "EUC-KR", "Thai" to "windows-874", "Vietnamese" to "windows-1258", "Western European" to "windows-1252",
    "Central European" to "windows-1250", "Cyrillic" to "windows-1251", "Greek" to "windows-1253", "Turkish" to "windows-1254", "Hebrew" to "windows-1255", "Arabic" to "windows-1256", "Baltic" to "windows-1257",
)

/**
 * A site's own clip in place of the video ("bumper.m3u8": FrameX's fifteen seconds, given for any title it hasn't, under a server's usual
 * name). It plays, so it was taken for the episode: its place and its end were kept as the episode's (the owner's sister, with a short).
 */
fun standsIn(url: String): Boolean = url.startsWith("http", true) && url.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase().let { it.substringBeforeLast('.') == "bumper" && it.substringAfterLast('.') in setOf("m3u8", "ts", "mp4") }

/** Streams of a size the person asked to see; all of them when none is left. One that doesn't say its size stays; a site's own clip never does ([standsIn]). */
fun kept(streams: List<Stream>, most: Int, hide: Hide): List<Stream> = streams.filterNot { standsIn(it.url) }.let { all -> if (most <= 0) all else when (hide) {
    Hide.None -> all
    Hide.Below -> all.filter { it.quality <= 0 || it.quality >= most }
    Hide.Above -> all.filter { it.quality <= most }
}.ifEmpty { all } }

/** Names a person can tell apart: "unknown (und)" says nothing, and two of the same are numbered. */
fun named(labels: List<String?>, what: String): List<String> {
    val vague = Regex("unknown|undetermined|^undefined(?:\\s*\\d+)?$|\\(und\\)|^und$", RegexOption.IGNORE_CASE)
    // A source's own count ("English 2") says nothing once there is one English.
    val clean = labels.map { l -> l?.trim()?.takeIf { it.isNotEmpty() && !vague.containsMatchIn(it) }?.let { Regex("^(\\p{L}[\\p{L} ]*?)\\s+\\d{1,2}$").find(it)?.groupValues?.get(1) ?: it } ?: what }
    return clean.mapIndexed { i, l -> if (clean.count { it == l } > 1) "$l ${clean.take(i + 1).count { it == l }}" else l }
}

/**
 * A sound track's name: its title, and its language before it where the title names none (issue 31: a film's tracks on MoviesMod
 * were all called by the site, Hindi and English alike). A title that is only a website's address gives way to the language.
 */
fun soundName(title: String?, language: String?): String? {
    val t = title?.trim()?.takeIf { it.isNotEmpty() }; val l = language?.trim()?.takeIf { it.isNotEmpty() }
    if (t == null || l == null) return t ?: l
    val words = t.lowercase()
    if (l.lowercase() in words || languagesOf.any { (name, alias) -> name.lowercase() in words || alias.any { it.length > 3 && it in words } }) return t
    return if (Regex("(?i)https?://|www\\.|[a-z0-9-]{2,}\\.[a-z]{2,}(?![a-z])").containsMatchIn(t)) l else "$l · $t"
}

private fun same(a: String?, b: String?) = a != null && b != null && a.trim().equals(b.trim(), true)

/** Languages a person can set, with the codes and names tracks go by. */
val languagesOf: Map<String, List<String>> = linkedMapOf(
    "English" to listOf("en", "eng", "english"), "Chinese" to listOf("zh", "zho", "chi", "cmn", "yue", "zht", "zhs", "cht", "chs", "chinese", "mandarin", "cantonese", "中文", "简体", "繁体", "繁體", "國語", "国语", "粤语", "繁中", "简中", "汉语", "漢語", "粵語", "廣東話", "广东话", "普通话", "普通話"),
    "Malay" to listOf("ms", "may", "msa", "malay", "melayu"), "Tamil" to listOf("ta", "tam", "tamil", "தமிழ்"), "Indonesian" to listOf("id", "ind", "indonesian", "indonesia"), "Japanese" to listOf("ja", "jpn", "japanese", "日本語"),
    "Korean" to listOf("ko", "kor", "korean", "한국어"), "Thai" to listOf("th", "tha", "thai"), "Burmese" to listOf("my", "bur", "mya", "burmese", "myanmar", "မြန်မာ", "ဗမာ"), "Vietnamese" to listOf("vi", "vie", "vietnamese"), "Hindi" to listOf("hi", "hin", "hindi", "हिन्दी", "हिंदी"),
    "Spanish" to listOf("es", "spa", "spanish", "español"), "French" to listOf("fr", "fre", "fra", "french", "français"), "Arabic" to listOf("ar", "ara", "arabic", "العربية"),
    "Filipino" to listOf("tl", "fil", "tgl", "filipino", "tagalog"), "Portuguese" to listOf("pt", "por", "pob", "pb", "portuguese", "português"), "German" to listOf("de", "ger", "deu", "german", "deutsch"),
    "Italian" to listOf("it", "ita", "italian", "italiano"), "Dutch" to listOf("nl", "dut", "nld", "dutch", "nederlands"), "Russian" to listOf("ru", "rus", "russian", "русский"),
    "Ukrainian" to listOf("uk", "ukr", "ukrainian", "українська"), "Polish" to listOf("pl", "pol", "polish", "polski"), "Czech" to listOf("cs", "cze", "ces", "czech", "čeština"),
    "Slovak" to listOf("sk", "slo", "slk", "slovak", "slovenčina", "slovenský"), "Hungarian" to listOf("hu", "hun", "hungarian", "magyar"), "Romanian" to listOf("ro", "rum", "ron", "romanian", "română"),
    "Croatian" to listOf("hr", "hrv", "scr", "croatian", "hrvatski"), "Serbian" to listOf("sr", "srp", "scc", "serbian", "srpski", "српски"), "Bosnian" to listOf("bs", "bos", "bosnian", "bosanski"),
    "Macedonian" to listOf("mk", "mac", "mkd", "macedonian", "македонски"), "Slovenian" to listOf("sl", "slv", "slovenian", "slovene", "slovenščina", "slovenski"),
    "Bulgarian" to listOf("bg", "bul", "bulgarian", "български"), "Albanian" to listOf("sq", "alb", "sqi", "albanian", "shqip"), "Greek" to listOf("el", "gre", "ell", "greek", "ελληνικά"),
    "Turkish" to listOf("tr", "tur", "turkish", "türkçe"), "Hebrew" to listOf("he", "heb", "iw", "hebrew", "עברית"), "Persian" to listOf("fa", "per", "fas", "persian", "farsi", "فارسی"),
    "Swedish" to listOf("sv", "swe", "swedish", "svenska"), "Norwegian" to listOf("no", "nor", "nob", "nb", "nno", "nn", "norwegian", "norsk"), "Danish" to listOf("da", "dan", "danish", "dansk"),
    "Finnish" to listOf("fi", "fin", "finnish", "suomi"), "Bengali" to listOf("bn", "ben", "bengali", "bangla", "বাংলা"), "Urdu" to listOf("ur", "urd", "urdu", "اردو"),
    "Telugu" to listOf("te", "tel", "telugu", "తెలుగు"), "Malayalam" to listOf("ml", "mal", "malayalam", "മലയാളം"),
    "Kannada" to listOf("kn", "kan", "kannada", "ಕನ್ನಡ"), "Marathi" to listOf("mr", "mar", "marathi", "मराठी"), "Punjabi" to listOf("pa", "pan", "punjabi", "panjabi", "ਪੰਜਾਬੀ"),
    "Gujarati" to listOf("gu", "guj", "gujarati", "ગુજરાતી"), "Odia" to listOf("or", "ori", "ory", "odia", "oriya", "ଓଡ଼ିଆ"), "Assamese" to listOf("as", "asm", "assamese", "অসমীয়া"),
    "Bhojpuri" to listOf("bho", "bhojpuri", "भोजपुरी"),
)

/**
 * [said] as names of languages are compared: small letters, and Arabic and Hebrew without the vowel marks some sources write
 * ("اَلْعَرَبِيَّةُ" is "العربية", "اُردُو" is "اردو"), one form for letters written in two (ي and ی, ك and ک), and no marks of direction.
 */
internal fun plainTongue(said: String): String = buildString(said.length) {
    for (c in said.lowercase()) when (c) {
        in '\u0591'..'\u05BD', '\u05BF', '\u05C1', '\u05C2', '\u05C4', '\u05C5', '\u05C7' -> {}
        in '\u0610'..'\u061A', '\u0640', in '\u064B'..'\u065F', '\u0670', in '\u06D6'..'\u06DC' -> {}
        in '\u200B'..'\u200F', in '\u202A'..'\u202E', in '\u2066'..'\u2069', '\uFEFF' -> {}
        '\u064A', '\u0649' -> append('\u06CC')
        '\u0643' -> append('\u06A9')
        '\u0622', '\u0623', '\u0625', '\u0671' -> append('\u0627')
        else -> append(c)
    }
}

/** [languagesOf], its words as [plainTongue] has them. */
internal val tongueWords: Map<String, List<String>> = languagesOf.mapValues { (_, words) -> words.map(::plainTongue) }

/** Names of languages neither [languagesOf] nor the translator has, or that are written another way there: enough to know a subtitle says one. */
private val otherLanguages: Set<String> = listOf(
    "Afar", "عربي شامي", "Aragonese", "Aragonés", "Avaric", "Aymar aru", "Bamanankan", "Breton", "Brezhoneg", "Chichewa", "Dari", "دری", "Dzongkha", "རྫོང་ཁ", "Extremaduran", "Estremeñu",
    "Faroese", "Føroyskt", "Fijian", "Fula", "Fulfulde", "Pulaar", "Ganda", "Guarani", "Avañe'ẽ", "Haitian", "Kreyòl ayisyen", "هوسا", "Interlingua", "Interlingue", "ꦧꦱꦗꦮ", "Kalaallisut", "Greenlandic", "Kanuri",
    "Kashmiri", "कश्मीरी", "كشميري", "Kikuyu", "Kirundi", "Kongo", "Kikongo", "ພາສາລາວ", "Manx", "Gaelg", "Marshallese", "Meitei", "Manipuri", "মণিপুরী", "Montenegrin", "Crnogorski", "Црногорски", "Navajo", "Ndebele", "isiNdebele",
    "Northern Sami", "Davvisámegiella", "Nuosu", "Occitan", "Oromo", "Afaan Oromoo", "Runa Simi", "Kichwa", "Romansh", "Rumantsch", "Sango", "संस्कृतम्", "Santali", "ᱥᱟᱱᱛᱟᱲᱤ", "सिन्धी", "سنڌي", "سندھی",
    "Tetum", "Tetun", "Tibetan", "བོད་ཡིག", "Toki Pona", "Tonga", "Tongan", "Tsonga", "Xitsonga", "Tswana", "Setswana", "Türkmen", "Түркмен", "Oʻzbek", "O'zbek", "Ўзбек", "Wolof", "Yorùbá", "Zhuang",
).map(::plainTongue).toSet()

/** Codes that are also words in a track's name ("Español de España", "English UK", "No subtitles"): taken only as its language's code. */
private val wordsToo = setOf("de", "it", "no", "nb", "nn", "he", "uk", "da", "el", "pb", "sl", "fi", "per", "mac", "tel", "mal", "ben", "fin", "dan", "pol", "hun", "bos", "scc", "scr", "slo", "rum", "iw", "por", "or", "as", "mar", "pan", "kan", "ori", "my", "bur")

internal fun speaks(t: Track, language: String): Boolean {
    val words = tongueWords[language] ?: return same(t.label, language) || same(t.lang, language)
    val code = t.lang?.lowercase()?.substringBefore('-')?.substringBefore('_')
    if (code != null && code in words) return true
    val said = plainTongue(t.label)
    val parts = said.split(Regex("[^\\p{L}]+"))
    // "Malay" inside "Malayalam" is the other.
    val longer = tongueWords.filterKeys { it != language }.values.flatten().filter { it in said }
    return words.any { w -> if (w.length <= 3 && w.all { it in 'a'..'z' }) w !in wordsToo && w in parts else w in said && longer.none { o -> o.length > w.length && w in o } }
}

/** Only signs, songs or foreign lines: not what a person who wants subtitles means. */
internal fun partly(t: Track) = t.forced || Regex("forced|signs|songs|commentary", RegexOption.IGNORE_CASE).containsMatchIn(t.label)

/**
 * The track to begin with, or null for none. [wanted] is a track's name as it was picked, or a language; empty is none.
 * Where the language isn't there, the first is better than nothing.
 */
fun choose(tracks: List<Track>, wanted: String?, or: Boolean = true): Track? {
    if (wanted == "") return null
    val real = tracks.filter { !it.maybe }
    if (wanted != null) {
        tracks.firstOrNull { it.maybe && same(it.label, wanted) }?.let { if (real.isEmpty()) return it }
        // A language ("English") is any track in it, the first first, as the nearest to the video come first; a name picked is that one.
        if (languagesOf.keys.none { it.equals(wanted, true) }) real.firstOrNull { same(it.label, wanted) }?.let { return it }
        val own = real.filter { speaks(it, wanted) }
        (own.firstOrNull { !partly(it) } ?: own.firstOrNull())?.let { return it }
        // Picked as "English (online)": the language is enough in the next video.
        languagesOf.keys.firstOrNull { wanted.startsWith(it, true) }?.let { l -> if (l != wanted) real.firstOrNull { speaks(it, l) && !partly(it) }?.let { return it } }
    }
    return if (or || wanted == null) real.firstOrNull { !partly(it) && !it.unnamed } ?: real.firstOrNull { !partly(it) } ?: real.firstOrNull() else null
}

/**
 * The subtitle to put on by itself, and whether it is the one wanted ([wanted], as [choose] has it): where it isn't, one in [language]
 * (the person's own, where [wanted] is a name picked in another video), else the first that doesn't say its language, until the wanted
 * one comes. One said to be in another language is never put on by itself (jeckson, Discord): none is, and the panel has them.
 */
fun chooseSubtitle(tracks: List<Track>, wanted: String, language: String): Pair<Track?, Boolean> {
    if (wanted.isEmpty()) return null to true
    choose(tracks, wanted, or = false)?.let { return it to true }
    return (choose(tracks, language, or = false) ?: choose(tracks.filter { !it.saysLanguage() }, null)) to false
}

/** Whether it says a language, by its code or its name, one of [languagesOf] or not ("Cebuano"). */
internal fun Track.saysLanguage(): Boolean {
    val code = lang?.lowercase()?.substringBefore('-')?.substringBefore('_')
    if (code != null && code.length in 2..3 && code.all { it in 'a'..'z' } && code !in setOf("und", "mis", "mul", "zxx")) return true
    if (languagesOf.keys.any { speaks(this, it) }) return true
    val said = plainTongue(label).trim()
    // A whole word of the others: "Dari" isn't "Darius".
    return googleLanguages.any { l -> said.startsWith(plainTongue(l.english)) || said.startsWith(plainTongue(l.own)) } ||
        otherLanguages.any { said.startsWith(it) && said.getOrNull(it.length)?.isLetter() != true }
}

/** Whether a subtitle called [name] says one of the two languages this person reads. */
fun reads(p: Prefs, name: String): Boolean = Track(name, name, null, false).let { t -> listOfNotNull(p.subtitleLang, p.subtitleToo).any { speaks(t, it) } }

/** A subtitle called [name] that says a language, neither of the two this person reads (Subtitle 1's and Subtitle 2's): among Other languages in a list ([folding]). */
fun foreign(p: Prefs, name: String, lang: String? = null): Boolean {
    val t = Track(name, name, lang, false)
    return listOfNotNull(p.subtitleLang, p.subtitleToo).none { speaks(t, it) } && t.saysLanguage()
}

/** What to go on to when [failed] isn't there: another of its language, or null. */
/** The sound a source names as its own ("Hindi (Original)", "Tamil [Default]"), for those who chose none: else null, as the video has it. */
fun original(tracks: List<Track>): Track? = tracks.filter { !it.maybe && !Regex("commentary", RegexOption.IGNORE_CASE).containsMatchIn(it.label) }
    .let { real -> real.firstOrNull { Regex("\\b(original|orig|default)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.label) }?.takeIf { real.size > 1 } }

/** The languages chosen for the sound, the first first; none when it is as the video has it. */
fun soundsOf(p: Prefs): List<String> = listOfNotNull(p.audio, p.audioToo?.takeIf { p.audio != null && !it.equals(p.audio, true) })

/** Of [soundsOf], the languages: a track's own name, picked in the player ("Vega movies 5.1"), is chosen where it is, but says nothing of another video's sound. */
fun soundLanguages(p: Prefs): List<String> = soundsOf(p).filter { languageOf(it) != null }

/** [wanted] as [languagesOf] names it ("English 2", picked in the player, is English); null for one it doesn't know. */
fun languageOf(wanted: String): String? = languagesOf.keys.firstOrNull { it.equals(wanted, true) } ?: languagesOf.keys.firstOrNull { wanted.startsWith(it, true) }

/**
 * Whether [tracks] have the sound in one of [wanted]: true when one has, false when every track says another language,
 * null when nothing is known yet or a track doesn't say what it speaks ("Track 2" may be the one).
 */
fun soundFits(tracks: List<Track>, wanted: List<String>): Boolean? {
    val real = tracks.filter { !it.maybe && !partly(it) }
    if (wanted.isEmpty() || real.isEmpty()) return null
    if (wanted.any { w -> choose(real, w, or = false) != null }) return true
    return if (real.all { t -> languagesOf.keys.any { speaks(t, it) } }) false else null
}

/**
 * [soundFits], and where the tracks don't say what they speak (one unnamed track, as most lists have), what the stream's [name] says:
 * false where it names only other languages ("Castle 480P · Bhojpuri" for one who chose English and Hindi: Du5ht, Discord).
 */
fun soundFits(tracks: List<Track>, name: String, wanted: List<String>): Boolean? =
    soundFits(tracks, wanted) ?: if (tracks.isNotEmpty() && wanted.isNotEmpty() && soundRank(name, wanted) > wanted.size) false else null

/**
 * Whether none of [tracks] speaks a language the person chose: neither for the sound nor for streams (Settings, Player, Streams).
 * One who has English sound but takes streams in Hindi too isn't told a Hindi one is in no language of theirs (Neko Daioh, Discord).
 */
fun soundMissing(tracks: List<Track>, p: Prefs): Boolean = soundFits(tracks, soundLanguages(p) + p.streamLangs.filter { it in languagesOf }) == false

/** The first of [wanted] that [tracks] have, as [choose] finds it; null when none. */
fun chooseSound(tracks: List<Track>, wanted: List<String>): Track? = wanted.firstNotNullOfOrNull { choose(tracks, it, or = false) }

fun another(tracks: List<Track>, failed: Set<String>, wanted: String): Track? = choose(tracks.filter { it.id !in failed }, wanted, or = false)

/** Whether [next] has less than [than], which it stands in for: only signs, songs or a commentary, for a whole subtitle. */
fun lesser(next: Track, than: Track): Boolean = partly(next) && !partly(than)

enum class SkipKind(val word: String) { Intro("Skip intro"), Recap("Skip recap"), Credits("Skip credits"); val label get() = tr(word) }
@Immutable data class Skip(val kind: SkipKind, val fromMs: Long, val toMs: Long)
/**
 * Whether [x], playing at [atMs] of [durationMs], is skipped by itself: chosen in [auto], not already skipped, and more than 3 s of it left
 * (one about to end is left to end). Credits only in the last 40% of a video of known length: times people sent for another cut or
 * episode can put them in the middle, and skipping them goes on to the next episode, past the rest of this one.
 */
fun skipsItself(x: Skip, atMs: Long, durationMs: Long, auto: Set<SkipKind>, skipped: Skip?) = x.kind in auto && x != skipped && x.toMs - atMs > 3000 &&
    (x.kind != SkipKind.Credits || durationMs > 0 && x.fromMs >= durationMs * 6 / 10)

/** Whether a video of [durationMs] is as good as over where [x], its credits, ends; else something comes after them, a last scene or what is next, to be seen. */
fun endsWith(x: Skip, durationMs: Long) = durationMs - x.toMs <= 5_000

private val lenient = Json { ignoreUnknownKeys = true }
private fun JsonElement?.seconds() = (this as? JsonPrimitive)?.doubleOrNull

/** Submitted by people: some run backwards, past the end, or last no time at all. */
fun tidy(raw: List<Skip>, durationMs: Long): List<Skip> = raw.map { Skip(it.kind, minOf(it.fromMs, it.toMs).coerceAtLeast(0), maxOf(it.fromMs, it.toMs)) }
    .map { if (durationMs > 0) it.copy(toMs = minOf(it.toMs, durationMs)) else it }
    .filter { it.toMs - it.fromMs >= 3000 && (durationMs <= 0 || it.fromMs < durationMs) }
    .sortedBy { it.fromMs }
    .fold(emptyList()) { kept, s -> if (kept.isNotEmpty() && s.fromMs < kept.last().toMs) kept else kept + s }

fun parseAniSkip(text: String): List<Skip> = runCatching {
    lenient.parseToJsonElement(text).jsonObject["results"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject; val i = o["interval"]!!.jsonObject
        val kind = when ((o["skipType"] as? JsonPrimitive)?.content) { "op", "mixed-op" -> SkipKind.Intro; "ed", "mixed-ed" -> SkipKind.Credits; "recap" -> SkipKind.Recap; else -> return@mapNotNull null }
        Skip(kind, (i["startTime"].seconds()!! * 1000).toLong(), (i["endTime"].seconds()!! * 1000).toLong())
    }
}.getOrDefault(emptyList())

fun parseIntroDb(text: String): List<Skip> = runCatching {
    val o = lenient.parseToJsonElement(text).jsonObject
    listOf("intro" to SkipKind.Intro, "recap" to SkipKind.Recap, "outro" to SkipKind.Credits).mapNotNull { (key, kind) ->
        val s = o[key] as? JsonObject ?: return@mapNotNull null
        Skip(kind, ((s["start_sec"].seconds() ?: return@mapNotNull null) * 1000).toLong(), ((s["end_sec"].seconds() ?: return@mapNotNull null) * 1000).toLong())
    }
}.getOrDefault(emptyList())

/** Where marked times go: AniSkip for anime (by MyAnimeList id), IntroDB for the rest (by IMDb id); null with neither id. */
enum class SkipPlace(val label: String) { AniSkip("AniSkip"), IntroDb("IntroDB") }
fun skipPlace(ids: Map<String, String>): SkipPlace? =
    if (ids["mal"]?.toIntOrNull() != null) SkipPlace.AniSkip else if (ids["imdb"]?.let { Regex("tt\\d{7,9}").matches(it) } == true) SkipPlace.IntroDb else null

/** What the places take (https://api.introdb.app/submitting/): an intro up to 5 minutes (Arabic ones run long), a recap 8, credits 15. */
fun skipLongest(kind: SkipKind) = when (kind) { SkipKind.Intro -> 300_000L; SkipKind.Recap -> 480_000L; SkipKind.Credits -> 900_000L }
/** Null where [fromMs] to [toMs] can be sent as [kind]; else what is wrong with it. -1 is not marked. */
fun skipProblem(kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long): String? = when {
    fromMs < 0 || toMs < 0 -> tr("Mark where it starts and where it ends")
    toMs <= fromMs -> tr("It ends before it starts")
    toMs - fromMs < 5000 -> tr("It must last at least 5 seconds")
    toMs - fromMs > skipLongest(kind) -> when (kind) { SkipKind.Intro -> tr("An intro can be up to 5 minutes"); SkipKind.Recap -> tr("A recap can be up to 8 minutes"); SkipKind.Credits -> tr("Credits can be up to 15 minutes") }
    durationMs > 0 && fromMs >= durationMs -> tr("It starts after the video ends")
    else -> null
}

private fun sec(ms: Long) = JsonPrimitive((ms / 100) / 10.0)
/** As IntroDB takes it: a film by itself, an episode by its season (1 where the source gives none) and number. */
fun introDbBody(imdb: String, film: Boolean, season: Int?, episode: Int?, kind: SkipKind, fromMs: Long, toMs: Long): String = JsonObject(buildMap {
    put("segment_type", JsonPrimitive(when (kind) { SkipKind.Intro -> "intro"; SkipKind.Recap -> "recap"; SkipKind.Credits -> "outro" }))
    put("imdb_id", JsonPrimitive(imdb))
    if (film) put("is_movie", JsonPrimitive(true)) else { put("season", JsonPrimitive(season?.takeIf { it > 0 } ?: 1)); put("episode", JsonPrimitive(episode ?: 1)) }
    put("start_sec", sec(fromMs)); put("end_sec", sec(toMs))
}).toString()
/** As AniSkip takes it: [sender] is this device's own random id, which it asks for; [provider] the source it played from. */
fun aniSkipBody(kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long, provider: String, sender: String): String = JsonObject(mapOf(
    "skipType" to JsonPrimitive(when (kind) { SkipKind.Intro -> "op"; SkipKind.Recap -> "recap"; SkipKind.Credits -> "ed" }),
    "providerName" to JsonPrimitive(provider.ifBlank { "Streamlah" }.take(60)),
    "startTime" to sec(fromMs), "endTime" to sec(toMs), "episodeLength" to sec(durationMs),
    "submitterId" to JsonPrimitive(sender),
)).toString()
/** What sending was answered: null where it was taken, else what to tell the person; the place's own words where it gave some. */
fun skipAnswer(place: SkipPlace, code: Int, text: String): String? {
    if (code in 200..299) return null
    val said = runCatching { lenient.parseToJsonElement(text).jsonObject }.getOrNull()
    fun words(k: String) = (said?.get(k) as? JsonPrimitive)?.contentOrNull?.takeIf { it.length in 8..200 && ' ' in it }
    val why = words("error") ?: words("message")?.takeIf { it != "Validation failed" }
    return when {
        code == 429 -> tr("Too many sent for now. Try again in an hour")
        code == 401 || code == 403 -> if (place == SkipPlace.IntroDb) tr("IntroDB didn't take the key") else tr("{1} didn't take it ({2})", place.label, code)
        code == 503 -> tr("{1} can't take times just now", place.label)
        why != null -> tr("{1} didn't take it: {2}", place.label, why)
        else -> tr("{1} didn't take it ({2})", place.label, code)
    }
}

private val names = mapOf(
    "eng" to "English", "chi" to "Chinese", "zho" to "Chinese", "zht" to "Chinese (Traditional)", "ze" to "Chinese bilingual", "may" to "Malay", "msa" to "Malay", "ind" to "Indonesian", "tha" to "Thai", "bur" to "Burmese", "mya" to "Burmese",
    "vie" to "Vietnamese", "kor" to "Korean", "jpn" to "Japanese", "tam" to "Tamil", "hin" to "Hindi", "spa" to "Spanish", "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German",
    "por" to "Portuguese", "pob" to "Portuguese (Brazil)", "ita" to "Italian", "rus" to "Russian", "ara" to "Arabic", "tur" to "Turkish", "fil" to "Filipino", "dut" to "Dutch", "pol" to "Polish",
)

/** A language's short code to show, as "ID" for Indonesian. */
fun languageCode(name: String): String = (languagesOf[name]?.first() ?: names.entries.firstOrNull { it.value == name }?.key?.take(2) ?: name.take(2)).uppercase()

fun languageNamed(code: String): String = names[code.lowercase()] ?: tongueWords.entries.firstOrNull { plainTongue(code) in it.value }?.key ?: code

fun parseOnlineSubtitles(text: String, mine: String = "English"): List<Subtitle> = runCatching {
    val all = lenient.parseToJsonElement(text).jsonObject["subtitles"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject
        val lang = (o["lang"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        val file = (o["subtitleFileName"] as? JsonPrimitive)?.content ?: (o["movieReleaseName"] as? JsonPrimitive)?.content
        Subtitle((names[lang] ?: lang), (o["url"] as? JsonPrimitive)?.content ?: return@mapNotNull null, kind = "srt", note = listOfNotNull("OpenSubtitles", file).joinToString("  ·  "))
    }
    // A few of each, as the rest are the same lines timed anew.
    inLanguageOrder(all.groupBy { it.lang }.flatMap { it.value.take(5) }, mine)
}.getOrDefault(emptyList())

/** A person's own language first, then English and Chinese, then the others by name; within one, as they came. */
fun inLanguageOrder(subs: List<Subtitle>, mine: String): List<Subtitle> {
    val first = listOf(mine) + (if (mine == "Chinese") listOf("Chinese (Traditional)", "Chinese bilingual", "English") else listOf("English", "Chinese", "Chinese (Traditional)", "Chinese bilingual"))
    return subs.groupBy { it.lang }.entries.sortedWith(compareBy({ first.indexOf(it.key).let { i -> if (i < 0) 99 else i } }, { it.key })).flatMap { it.value }
}

/** Addresses many sites share, where the site is the name before them ("x.workers.dev"). */
private val sharedHosts = setOf("workers.dev", "pages.dev", "github.io", "netlify.app", "vercel.app", "herokuapp.com", "r2.dev", "appspot.com", "cloudfront.net",
    "b-cdn.net", "googleusercontent.com", "googleapis.com", "akamaized.net", "web.app", "firebaseapp.com", "onrender.com", "fly.dev", "glitch.me", "blogspot.com")

/** The site a server belongs to, as [siteOf] says; on a host many share, the name before it. */
fun siteOfHost(host: String): String {
    val h = host.lowercase().trim('.')
    val site = siteOf("https://$h") ?: h
    return if (site in sharedHosts) h.split('.').takeLast(3).joinToString(".") else site
}

/** The sites an address is of: its own, and those of addresses inside it, as a proxy carries the one it fetches ("…/proxy?url=https%3A%2F%2F…"). */
fun sitesIn(url: String): Set<String> = SITES.findAll(url).map { siteOfHost(it.groupValues[1]) }.toSet()
/** Made once: compiled again at each call, it was much of a TV's time as the player was composed (one call a subtitle). */
private val SITES = Regex("https?(?::|%3A)(?://|%2F%2F)([a-z0-9.-]+)", RegexOption.IGNORE_CASE)

/**
 * [subs] in the order to try them with [stream]: those given with it first, then those from its own site (the same server
 * gave both); then the title's at large, as a source gathers every server's together and a subtitle add-on knows only the title;
 * those given with another stream last. Another server's are timed for its own copy, which may be cut otherwise.
 * The first two are [Subtitle.near]: the player puts the video's own tracks after them and before the rest.
 */
fun forStream(subs: List<Subtitle>, stream: Stream): List<Subtitle> {
    val sites = sitesIn(stream.url)
    fun rank(s: Subtitle) = when {
        s.of == stream.url -> 0
        s.of == null && sitesIn(s.url).any { it in sites } -> 1
        s.of == null -> 2
        else -> 3
    }
    return subs.map { it to rank(it) }.sortedBy { it.second }.map { (s, r) -> if ((r <= 1) != s.near) s.copy(near = r <= 1) else s }
}

/** A title as the film and series list knows it, to look its subtitles up by. */
@Serializable @Immutable data class Match(val imdb: String, val name: String, val year: String? = null, val film: Boolean = false)

fun parseMatches(text: String, film: Boolean): List<Match> = runCatching {
    lenient.parseToJsonElement(text).jsonObject["metas"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject; fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val id = (str("imdb_id") ?: str("id"))?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
        Match(id, str("name") ?: return@mapNotNull null, str("releaseInfo"), film)
    }
}.getOrDefault(emptyList())

/** What to look a title up by: without the season, the dub and the quality sources add. */
fun lookupName(name: String): String = releaseless(name)
    .replace(Regex("[\\[(【（].*?[\\])】）]"), " ")
    .replace(Regex("(?i)\\b(?:season\\s*\\d+|s\\d{1,2}|part\\s*\\d+|\\d+(?:st|nd|rd|th)\\s+season|dub(?:bed)?|sub(?:bed)?|uncensored|specials?)\\b.*$"), " ")
    .replace(Regex("第[一二三四五六七八九十\\d]+[季部].*$"), " ")
    .replace(Regex("\\s+"), " ").trim().ifEmpty { name.trim() }

/**
 * The headers to ask for a subtitle with, in turn. Its own if it has any; otherwise its server may want the site of the video
 * that plays, of another of the streams, or none at all.
 */
/** What the player says it is where a browser is turned away (403, 428): some servers let players in, as Nuvio's player finds. */
const val PLAYER_AGENT = "StreamLahPlayer/1.0"
/** Where that was so, this time the app is open. */
val playerHosts: MutableSet<String> = HashSet()
/** Those that turned mpv away and gave their files to the app's own client (MpvVideo): asked through it at once from then on. */
@kotlin.concurrent.Volatile var relayHosts: Set<String> = emptySet()
fun hostOf(url: String) = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').lowercase()

/** One of each, whatever its capitals: servers refuse two browsers' names. The source's own comes before ours. */
fun requestHeaders(own: Map<String, String>, asked: Map<String, String>, agent: String): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    fun put(k: String, v: String) { out.keys.firstOrNull { it.equals(k, true) }?.let(out::remove); out[k] = v }
    own.forEach { (k, v) -> put(k, v) }; asked.forEach { (k, v) -> put(k, v) }
    if (out.keys.none { it.equals("User-Agent", true) }) put("User-Agent", agent)
    return out
}

fun subtitleHeaders(own: Map<String, String>, playing: Map<String, String>, others: List<Map<String, String>>): List<Map<String, String>> {
    fun site(h: Map<String, String>) = h.filterKeys { it.equals("referer", true) || it.equals("origin", true) || it.equals("user-agent", true) }
    return (listOf(own).filter { it.isNotEmpty() } + (listOf(playing) + others).map(::site) + listOf(emptyMap())).distinct().take(6)
}

@Immutable data class Piece(val fromMs: Long, val toMs: Long, val skip: Boolean)

/** The timeline in pieces: what can be skipped stands apart from what is between. [skips] are in order and apart ([tidy]). */
fun pieces(durationMs: Long, skips: List<Skip>): List<Piece> {
    if (durationMs <= 0) return listOf(Piece(0, 1, false))
    // Too short to see as a piece of its own.
    val least = maxOf(1000, durationMs / 100)
    val out = mutableListOf<Piece>(); var at = 0L
    for (x in skips) {
        val from = x.fromMs.coerceIn(at, durationMs); val to = x.toMs.coerceIn(from, durationMs)
        if (to <= from) continue
        // A sliver between two would only be a speck.
        if (from - at >= least) out += Piece(at, from, false)
        out += Piece(if (from - at < least) at else from, to, true); at = to
    }
    if (durationMs - at >= least || out.isEmpty()) out += Piece(at, durationMs, false)
    else out[out.lastIndex] = out.last().copy(toMs = durationMs)
    return out
}

private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

/**
 * The title [said] surely is, or null. Only an exact name and year of a single title count: a wrong show's times would skip
 * the story. A later season is left alone, as its episodes are counted differently there.
 */
fun surely(said: String, given: Int?, film: Boolean, found: List<Match>): Match? {
    val named = releaseless(said)
    // Sources write the year into the name, too: "The Remarried Empress (2026)".
    // Written loosely, too ("Ghosts (2021 )", "(2021–)", m4uhdfree's); where it and the given year differ (a site's own year is
    // often another title's on its page, or when it listed it), the name's first.
    val inName = Regex("\\s*[(\\[（]\\s*((?:19|20)\\d\\d)\\s*[–-]?\\s*[)\\]）]\\s*$").find(named)
    val name = (if (inName != null) named.removeRange(inName.range) else named).trim()
    val years = listOfNotNull(inName?.groupValues?.get(1)?.toInt(), given).distinct()
    if (years.isEmpty() || plain(name).isEmpty() || lookupName(name) != name.trim()) return null
    return years.firstNotNullOfOrNull { year -> found.filter { it.film == film && plain(it.name) == plain(name) && it.year?.take(4)?.toIntOrNull() == year }.distinctBy { it.imdb }.singleOrNull() }
}

/** A version or a country a site writes after a name in brackets ("(Uncut Ver.)", "(Uncut Version)", "(PH)" for a remake): not the show's name. */
private val versionTag = Regex("\\s*[(\\[]\\s*(?:uncut|uncensored|director'?s cut|extended|special|ver\\.?|version|thai|korean|chinese|japanese|taiwanese|filipino|[a-z]{2})(?:\\s+(?:ver\\.?|version|cut|edition))?\\s*[)\\]]", RegexOption.IGNORE_CASE)
/** "Uncut" written out after a name, as Kisskh writes it ("My Stubborn: Uncut", "Mr. Fanboy Uncut Version", "Season 1: Uncut"). */
private val uncutAfter = Regex("(?i)[\\s:\\-–]*\\buncut(?:\\s+(?:ver\\.?|version|edition))?\\s*$")
fun untagged(name: String): String = name.replace(versionTag, "").replace(uncutAfter, "").replace(Regex("\\s+"), " ").trim().ifEmpty { name.trim() }

/** A name that says it is the first season ("All of Us Are Dead Season 1", "Only Friends S1"): the show's name, its episodes counted as the show's. */
fun firstSeasonless(name: String): String = if (seasonInName(name) != 1) name else
    name.replace(Regex("(?i)[\\s:\\-–]*(?:\\bseason\\s*0?1|\\bs0?1|\\b1st\\s+season)\\b"), "").replace(Regex("\\s+"), " ").trim().trimEnd(':', '-', '–', ' ').ifEmpty { name }

/** The names a source's title may be the show under on TMDB: without its season and what the site adds, each of two names. */
fun showNames(name: String): List<String> {
    val bare = untagged(name)
    fun clean(n: String) = lookupName(n).trim().trimEnd(':', '-', '–', ' ').trim()
    return (listOf(clean(bare)) + otherNames(bare).map(::clean)).filter { it.count(Char::isLetterOrDigit) >= 2 && seasonInName(it) == null }.distinct()
}

/** A name that is two ("Pursuit of Jade - Chasing Jade", as Kisskh writes a show's other name): each; none where it is one. */
fun otherNames(name: String): List<String> =
    name.split(Regex("\\s+[-–—|/]\\s+")).map { it.trim() }.filter { plain(it).length >= 3 }.takeIf { it.size >= 2 }.orEmpty()

/**
 * The title a name that is two ([otherNames]) surely is, by what each was found as ([found], by name): one of them exactly, as
 * [surely]; else, as a site's year is often the one it listed the show (a year before it came out), a year off is allowed only
 * where there is a single title of the first name then and the other name's first answer is that same title.
 */
fun byOtherNames(names: List<String>, year: Int?, film: Boolean, found: Map<String, List<Match>>): Match? {
    if (names.size < 2 || year == null) return null
    // By one of its names alone, not where another's first answer is a different title of that very year: "Shixiong A Shixiong - Big
    // Brother" is no Big Brother, though one of 2023 is the only one of that name then.
    fun other(n: String, m: Match) = names.any { x -> x != n && found[x].orEmpty().firstOrNull()?.let { it.film == film && it.imdb != m.imdb && it.year?.take(4)?.toIntOrNull() == year && plain(it.name) != plain(x) } == true }
    for (n in names) surely(n, year, film, found[n].orEmpty())?.takeIf { !other(n, it) }?.let { return it }
    val first = names[0]
    val near = found[first].orEmpty().filter { m -> m.film == film && plain(m.name) == plain(first) && m.year?.take(4)?.toIntOrNull()?.let { kotlin.math.abs(it - year) <= 1 } == true }.distinctBy { it.imdb }.singleOrNull() ?: return null
    return near.takeIf { names.drop(1).any { n -> found[n].orEmpty().firstOrNull { it.film == film }?.imdb == near.imdb } }
}

private fun bare(name: String) = plain(name.replace(Regex("\\s*[(\\[（](?:19|20)\\d\\d[)\\]）]\\s*$"), "").replace(Regex("(?i)[\\s(\\[]*(?:sub(?:bed)?|dub(?:bed)?)[)\\]]*$"), ""))
/** Whether what another source lists is the same: one of its [names], the year where both tell it, and a film for a film. */
fun same(names: List<String>, year: Int?, film: Boolean, other: Title): Boolean {
    val n = bare(other.name)
    if (n.isEmpty() || names.none { bare(it) == n }) return false
    if (year != null && other.year != null && kotlin.math.abs(year - other.year) > 1) return false
    // "Anime" doesn't tell: CloudStream's newAnimeSearchResponse says it of everything an extension finds unless told otherwise
    // (Hotstar's, Netflix's and Prime Video's mirrors: their films are all "Anime").
    val isFilm = when (other.type) { "Movie", "AnimeMovie" -> true; "TvSeries", "OVA", "AsianDrama", "Cartoon" -> false; else -> null }
    return isFilm == null || isFilm == film
}
/** The same episode among another source's: by its season and number, dubbed as this one where that is told. */
fun sameEpisode(e: Episode, others: List<Episode>): Episode? {
    val fit = others.filter { e.number != null && it.number == e.number && (it.season ?: 1) == (e.season ?: 1) }
    return fit.firstOrNull { it.dub == e.dub } ?: fit.firstOrNull()
}

/** Written in other letters than ours: its English name is another, so only whether services agree can tell. */
fun foreign(name: String): Boolean = name.filter { it.isLetter() }.let { l -> l.isNotEmpty() && l.count { it.code > 0x24F } * 2 > l.length }

/** The title a name in other letters surely is: both services' first answer, of the right year and kind. */
fun agreed(named: String, year: Int?, film: Boolean, found: List<Match>, other: String?): Match? {
    if (year == null || other == null || !foreign(named) || lookupName(named) != named.trim()) return null
    return found.firstOrNull { it.film == film }?.takeIf { it.imdb == other && it.year?.take(4)?.toIntOrNull() == year }
}
/** IMDb's suggestions: the first that is a title. */
fun firstSuggestion(text: String): String? = runCatching {
    lenient.parseToJsonElement(text).jsonObject["d"]!!.jsonArray.firstNotNullOfOrNull { e -> (e.jsonObject["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("tt") } }
}.getOrNull()

/** How much louder, in hundredths of a decibel, for a volume in percent. */
fun gainOf(percent: Int): Int = if (percent <= 100) 0 else (2000 * kotlin.math.log10(percent.coerceAtMost(200) / 100.0)).toInt()

/**
 * SSA/ASS lines without their drawings: what follows {\p1} (up to {\p0}) is a shape's outline, "m 0 0 l 268 0 268 68 0 68",
 * drawn by libass behind a sign. A player that reads only text (Media3) would show those numbers as words.
 */
fun withoutDrawings(ssa: String): String {
    if (!ssa.contains("\\p")) return ssa
    val block = Regex("\\{[^}]*\\}")
    val pen = Regex("\\\\p(\\d+)")
    return ssa.lines().joinToString("\n") { line ->
        if (!line.startsWith("Dialogue:")) return@joinToString line
        val out = StringBuilder(); var drawing = false; var at = 0
        block.findAll(line).forEach { b ->
            if (!drawing) out.append(line, at, b.range.first)
            out.append(b.value)
            pen.findAll(b.value).lastOrNull()?.let { drawing = it.groupValues[1].toInt() > 0 }
            at = b.range.last + 1
        }
        if (!drawing) out.append(line, at, line.length)
        out.toString()
    }
}

/** What a subtitle file is, by what is in it. */
fun subtitleKind(text: String): String? {
    val start = text.trimStart().take(4000)
    return when {
        start.startsWith("WEBVTT") -> "vtt"
        start.contains("[Script Info]", true) || Regex("(?m)^Dialogue:").containsMatchIn(start) -> "ssa"
        Regex("<tt[\\s>:]").containsMatchIn(start) -> "ttml"
        Regex("\\d\\d:\\d\\d:\\d\\d,\\d{1,3}\\s*-->").containsMatchIn(start) -> "srt"
        // WebVTT that lost its first line.
        Regex("\\d\\d:\\d\\d\\.\\d{3}\\s*-->").containsMatchIn(start) -> null
        else -> null
    }
}

/**
 * [fresh], a source's links asked for again, with the one [played] before first: by its address, else its name (a source's address
 * for the same file changes each time, its name doesn't). Continue watching goes on with what was watched, not the source's first.
 */
fun playedFirst(fresh: List<Stream>, played: Stream): List<Stream> {
    val same = fresh.firstOrNull { it.url == played.url } ?: fresh.firstOrNull { it.name.isNotBlank() && it.name == played.name } ?: return fresh
    return listOf(same) + fresh.filter { it != same }
}

/** What [Prefs.bookGap] may be: none, to three times the words' size. */
val BOOK_GAPS = 0..30
/** Novels: the room left and right of the words, as set, else the screen's own (more in a wide window). */
fun Prefs.bookSidesOf(wide: Boolean) = if (bookSides >= 0) bookSides else if (wide) 40 else 22

/** How many episodes may play on by themselves before Still watching? is asked ([Prefs.stillAsk]); 0 never. */
val stillAskChoices = listOf(2, 3, 5, 0)

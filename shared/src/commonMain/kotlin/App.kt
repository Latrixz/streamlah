package com.streamlah

import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.text.input.clearText

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.foundation.border
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.togetherWith
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Velocity

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Where a person stopped, to play at once; one whose episode isn't known yet ([unplaced]) opens its title's page, which finds it. */
fun resume(p: Progress): Screen = if (p.unplaced) Screen.DetailsOf(p.title) else if (p.title.type == NovelParts.KIND) Screen.Novel(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, p.within, partial = true) else if (p.title.type == MangaParts.KIND) Screen.Read(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, p.positionMs.toInt(), partial = true, startWithin = p.within) else Screen.Play(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, if (p.title.type == "Live") 0 else p.positionMs, p.art, partial = true)

/** Home looked at ([on]) and still a moment, or come back to: what Keep watching goes on with is found meanwhile ([Store.readyNext]). */
@Composable private fun ReadyNext(store: Store, on: Boolean) {
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(on, life, store.prefs.mediaNow, store.prefs.early) {
        if (on) life.currentStateFlow.map { it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { if (it) { delay(store.earlyAfterMs + 600); store.readyNext(); store.findStills() } }
    }
}

/** A few things to do with what was long pressed. */
@Immutable data class Sheet(val title: String, val note: String?, val actions: List<Pair<String, () -> Unit>>, /** One of several, and this is the one that is set. */ val chosen: Int = -1, /** Its [actions] still come (a list in state, added to): [note] shows while this says so. */ val coming: (() -> Boolean)? = null, /** Its [actions] are streams: grouped by their height, each name whole, sizes side by side. */ val streams: Boolean = false,
    /** What else the stream of each of [actions] can do, held or from its dots: shown in its place, the list kept beneath. */ val held: ((Int) -> Held?)? = null,
    /** A new version's notes: shown above [actions], which stay in sight beneath them. */ val notes: ReleaseNotes? = null,
    /** A field above [actions] that narrows them to those whose names have what is typed: its hint. */ val find: String? = null,
    /** The stream each of [actions] is, where they are streams: a long list of them is narrowed by what they are (see [StreamBar]). Null for a row that isn't one. */ val stream: ((Int) -> Stream?)? = null,
    /** What shows at the end of each of [actions], read as it comes (from state): how large it is to download. A stream's is its size where its name doesn't say one, as [sizeText] writes it. */ val aside: ((Int) -> String?)? = null,
    /** The colour of each of [actions]' [aside], where it has one of its own (a season's score). */ val asideHue: ((Int) -> Color?)? = null,
    /** What streams are chosen for: its picture and name above them, and [aboutNote] (its year, the episode) beneath. */ val about: Title? = null, val aboutNote: String? = null,
    /** Each of [actions]' picture in its colour, and the group it is in (a gap between groups): a source's choices, held. Null: plain rows. */ val marks: ((Int) -> SheetMark?)? = null,
    /** Where one stopped in it: its wide picture with how far, the title and [note] under it, in the title's place (Keep watching, held). */ val watched: Progress? = null,
    /** Each of [actions] a button of its own, as this says (the main one, a plain one, one that takes something away), where they are rows. */ val looks: ((Int) -> Look)? = null,
    /** What each of [actions] begins with: a source's logo, or an icon for what isn't one. Null: nothing. */ val leads: ((Int) -> SheetLead?)? = null,
    /** The first of [actions] are these friends: their faces side by side, the others rows beneath. */ val faces: List<Contact>? = null,
    /** What it is of, drawn as a held episode's menu is (TidyMenu.kt): picture and name on top, one big button, lines in cards. */ val head: SheetHead? = null,
    /** Another list beside [actions], a switch over them going from one to the other (a novel's chapters and its highlights). */ val beside: SheetBeside? = null,
    /** What a remote's Back does while it is asked, where that isn't only to put it away (Leave Streamlah?: Back again leaves). Not in the first moment ([BACK_AGAIN_MS]). */ val back: (() -> Unit)? = null)
/** The names of a sheet's own list and of the one beside it, and what that one draws: its first line takes [FocusRequester], and what is pressed there closes the sheet first. */
@Immutable class SheetBeside(val own: String, val name: String, /** One more list, after this one. */ val then: SheetBeside? = null, val content: androidx.compose.foundation.lazy.LazyListScope.(FocusRequester, () -> Unit) -> Unit) {
    /** This one, and [o] after it. */
    fun with(o: SheetBeside?) = SheetBeside(own, name, o, content)
}
/** One stream's own actions: copied, played or downloaded in another app; its [stream] is shown whole in its details. */
@Immutable class Held(val stream: Stream, val actions: List<Pair<String, () -> Unit>>, /** Those shown as buttons at its row's end, no need to hold it: a computer's (issue 31); a phone's and a television's, another app's alone. */ val row: List<RowAction> = emptyList(),
    /** Each of [actions]' sign; what gave it put first or last ([whose]) comes last, on a card of its own. */ val signs: List<androidx.compose.ui.graphics.vector.ImageVector> = emptyList(), val own: Int = actions.size) {
    fun whose(i: Int) = i >= own
    /** These as a menu of their own: a stream held in the player's list. */
    fun menu() = menuOf(stream.name, null, actions.mapIndexed { i, (label, run) -> Doing(label, signs.getOrNull(i) ?: Icons.info, if (whose(i)) 2 else 1, run = run) }, art = null)
}
/** One of a stream's actions as a button: its picture, and what it does (said under the mouse, and to a screen reader). */
@Immutable class RowAction(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val run: () -> Unit)

sealed interface Screen {
    /** One row in full. */
    class Listing(val name: String, val from: String, val pager: Pager, /** A person's name, as it is written. */ val named: Boolean = false, /** Under each poster (For you's Like Arrival). */ val note: ((Title) -> String?)? = null) : Screen { var opened by mutableStateOf<String?>(null) }
    /** A folder of a Nuvio collection, a row for each of its searches ([Nav.openFolder]). */
    class Folder(val folder: NuvioFolder, val rows: List<FolderRow>) : Screen { var opened by mutableStateOf<String?>(null) }
    /** All of Keep watching in category [media]. */
    class Watching(val media: Media) : Screen { var opened by mutableStateOf<String?>(null) }
    /** One of a title's cast: who they are, and what else they were in. */
    class PersonOf(val person: Person, val works: Pager, val about: suspend () -> About?) : Screen { var opened by mutableStateOf<String?>(null); var open by mutableStateOf(false) }
    /** Without a kind, Discover; with one, what is installed of that kind. */
    /** A website, opened in StreamLah's own browser ([SiteBrowser]); its page is kept while what it plays is over it. */
    /** A website: alone (opened from elsewhere, or a television's Browser), or one of the Browser's tabs ([tab], its id). */
    class Site(val url: String, val tab: Long? = null, /** Opened for a source (its site behind a check, a chapter's page): what it left goes to the source when it closes. */ val visit: SiteVisit? = null) : Screen { var view: SiteView? = null; /** How large its page is drawn (⌘+ ⌘−). */ var zoom by mutableStateOf(1f); /** The pages before it, as its tab kept them: Back goes to them once the page's own are gone back through. */ var earlier: List<String> = emptyList(); /** What its offered video is called and its picture, kept so the offer comes back as it was (not looked for again, its card changing). */ var aboutOf: Pair<String, Pair<String, String?>>? = null; /** Its pages translated (⋮ › Translate this page): each it goes to is, until it is shown as it was. */ var translated by mutableStateOf(false) }
    /** The Browser's tabs (BrowserWindow.kt): on computers and phones. */
    data object Browse : Screen
    class Extensions(kind: Kind? = null) : Screen { var kind by mutableStateOf(kind ?: Kind.CloudStream); var tab by mutableStateOf(if (kind == null) Pane.Discover else Pane.Installed); var opened by mutableStateOf<String?>(null); val find = Finding()
        /** The tab a button on another took the person from (Add by address): Back goes there, not out of the page. */
        var came by mutableStateOf<Pane?>(null) }
    /** A film series in full: a collection's or a universe's films, in the order they came out (SeriesScreen.kt). */
    /** A source's titles, or those chosen, moved to other sources together ([Store.moveMany], MovingUi.kt). */
    data object Moving : Screen
    /** What was finished and never rated, a title at a time (Rate.kt). */
    class Rate : Screen {
        /** What is asked of now, and how far along it is. */
        var titles by mutableStateOf<List<ToRate>?>(null); var at by mutableIntStateOf(0); var ended by mutableStateOf(false)
        /** What was answered, in turn: liked, not, or skipped (null). */
        var said by mutableStateOf<List<Pair<Title, Boolean?>>>(emptyList())
        /** For you's suggestions before the first answer, to say what changed. */
        var before: List<Suggestion> = emptyList()
    }
    class SeriesOf(val series: FilmSeries) : Screen { var films by mutableStateOf<SeriesFilms?>(null); var failed by mutableStateOf<String?>(null); var opened by mutableStateOf<String?>(null) }
    /** One extension Discover offers, in full. */
    class Offered(val key: String) : Screen
    /** A shared set of extensions, by its code ([TakePackPage]): what of it is chosen, and how its install went. */
    /** The import's page: Mihon's, Aniyomi's or Kototoro's backup ([Store.mihon]). */
    data object FromMihon : Screen
    class TakePack(val code: String) : Screen { var pack by mutableStateOf<Pack?>(null); var chosen by mutableStateOf<Set<String>?>(null); var failed by mutableStateOf<String?>(null); var done by mutableStateOf<String?>(null) }
    /** What was chosen and searched on it, and where it was, kept while an extension's settings are over it. */
    class InList(val url: String) : Screen {
        val typed = androidx.compose.foundation.text.input.TextFieldState(); val scrolled = androidx.compose.foundation.lazy.LazyListState()
        var language by mutableStateOf<String?>(null); var mine by mutableStateOf(false); var nsfwOnly by mutableStateOf(false); var pressed by mutableStateOf<String?>(null)
    }
    class InNuvio(val url: String) : Screen
    class InScraper(val url: String, val id: String) : Screen
    /** The sources that play first, all of them, to put in order (FirstSources.kt). */
    data object FirstSources : Screen
    /** Every source there is, to tick those that play first. */
    class AddSources : Screen { val typed = androidx.compose.foundation.text.input.TextFieldState(); var kind by mutableStateOf<FirstKind?>(null) }
    /** The rows of a Stremio add-on, or of a group of them ([ADDON_GROUP]), by [Source.addon]: their order, and which show. */
    class Shelves(val key: String) : Screen
    /** A planner's Next to watch in full, to arrange anywhere in it ([PlanAllScreen]): the planner's id. */
    class PlanAll(val id: String) : Screen
    /** Trailers to swipe through ([TrailersScreen]), where they are kept while a page is over them. */
    class Trailers(val feed: TrailerFeed) : Screen
    /** The month of the person's shows ([CalendarScreen]), those of [media] or all: the month shown, counted from this one, and the day chosen. */
    class Calendar(val media: Media? = null, day: Long? = null) : Screen { var month by mutableIntStateOf(0); var day by mutableStateOf(day); var placed by mutableStateOf(day == null) }
    class Setting(val page: Part) : Screen
    class InCategory(val source: Source, val category: Category) : Screen {
        var filters by mutableStateOf(mapOf<String, String>())
        val query = androidx.compose.foundation.text.input.TextFieldState()
        var pager by mutableStateOf<Pager?>(null)
        var opened by mutableStateOf<String?>(null)
    }
    /** One title's downloads. */
    class Downloaded(val title: Title) : Screen { var opened by mutableStateOf<String?>(null) }
    /** A downloaded episode's subtitles, by its download's id. */
    class DownloadSubtitles(val id: String) : Screen
    data object PickSource : Screen
    /** Each source tried: home page, a title, its links; CloudStream's, or Vega's providers ([vega]). */
    data class CheckSources(val vega: Boolean = false) : Screen
    /** The same source from more than one list, to compare and remove ([SameSourcesScreen]). */
    data class SameSources(val vega: Boolean = false) : Screen
    data object Profiles : Screen
    /** The profile in use, its own page. */
    data object Me : Screen
    /** The profile's friends: its handle, adding, requests, the list (ProfileFriends.kt). */
    data object Friends : Screen
    /** Every frame and moving picture, the profile's and the rest (FramesUi.kt). */
    data object Frames : Screen
    data object FriendsMe : Screen
    /** A friend's own page, by their key (FriendPage.kt). */
    data class Friend(val key: String) : Screen
    /** A chat with a friend, by their key. */
    data class Chat(val key: String) : Screen
    /** Planning a watch party for later: of [title] (else chosen there), with [with] asked (a friend's key). */
    data class PlanParty(val title: SentTitle?, val with: String?) : Screen
    /** Settings opened from a page (the profile's), over it, rather than as its tab: back goes to the page. */
    data object AllSettings : Screen
    /** An address to play, typed in. */
    data object PlayLink : Screen
    /** Which title downloads found in the folder ([title], as they are named now) are. */
    class WhichTitle(val title: Title, /** Told the one chosen, where it isn't a download's. */ val onPick: ((Title) -> Unit)? = null) : Screen
    /** A folder of videos on this device ([DeviceVideos]). */
    class DeviceFolder(val dir: String, val name: String) : Screen
    /** The search through them. */
    data object DeviceFind : Screen
    /** Every live channel. */
    /** iptv-org's free channels, by country. */
    /** Explore's own search: TMDB's titles, or AniList's for [anime]. */
    class ExploreFind(val what: Exploring, seek: Seek = Seek()) : Screen {
        val query = androidx.compose.foundation.text.input.TextFieldState()
        /** Its own filters, none to start with; [kind] "movie" or "tv", or both. */
        var seek by mutableStateOf(seek); var kind by mutableStateOf<String?>(null)
        /** What [pager] was asked with: the words and the filters. */
        var askedFor: Any? = null
        var pager by mutableStateOf<Pager?>(null); var asked by mutableStateOf(""); var failed by mutableStateOf<String?>(null); var busy by mutableStateOf(false); var opened by mutableStateOf<String?>(null)
        /** What filters alone find comes in this order. */ var order by mutableStateOf(FindOrder.Popular); private var askedOrder = FindOrder.Popular
        /** [q] asked of TMDB or AniList with the filters, unless that was asked last; nothing typed, all that the filters fit. */
        suspend fun ask(store: Store, q: String) {
            val key = Triple(q, seek, kind)
            val bare = q.isEmpty() && !seek.any
            if (key == askedFor && (q.isNotEmpty() || order == askedOrder) && (pager != null || bare)) return
            asked = q; askedFor = key; askedOrder = order; failed = null; pager = null
            if (bare) return
            busy = true
            try { pager = if (q.isEmpty()) store.explore.browse(what, seek, kind, order) else store.explore.find(what, q, seek, kind) } catch (e: kotlinx.coroutines.TimeoutCancellationException) { failed = tr("It took too long to answer") } catch (e: kotlinx.coroutines.CancellationException) { if (askedFor == key) askedFor = null; throw e } catch (t: Throwable) { failed = t.message ?: tr("Couldn't be reached") } finally { busy = false }
        }
    }
    class LiveCountries : Screen { val query = androidx.compose.foundation.text.input.TextFieldState() }
    /** A channel's guide chosen by hand, among the guides' channels. */
    class LiveGuidePick(val channel: Channel) : Screen { val query = androidx.compose.foundation.text.input.TextFieldState() }
    class LiveChannels : Screen { /** The programme guide shown rather than the tiles. */ var guide by mutableStateOf(false); var feed by mutableStateOf<String?>(null); var group by mutableStateOf<String?>(null); /** One of the person's own groups, by id. */ var own by mutableStateOf<String?>(null); val query = androidx.compose.foundation.text.input.TextFieldState() }
    class EditProfile(val id: String?) : Screen
    /** One of the person's own themes, made or changed; a new one where [id] is none of theirs (OwnThemes.kt). */
    class MakeTheme(val id: String?) : Screen
    /** Keeps what it loaded and where the person was, for coming back from the player. */
    class DetailsOf(val title: Title) : Screen {
        var details by mutableStateOf<Details?>(null)
        var group by mutableStateOf<Pair<Int?, String?>?>(null)
        var page by mutableIntStateOf(-1)
        /** What its chapters or episodes are narrowed to: a number or a word in their names. */
        val find = androidx.compose.foundation.text.input.TextFieldState()
        var seeker: Seeker? = null
        var opened by mutableStateOf<String?>(null)
        /** Where else it is, opened from the new Search: its page has the choice. */
        var places: TitlePlaces? = null
        /** What went wrong where it was asked for before this page opened ([Opening]): said, not asked again until the person does. */
        var failed: String? = null
    }
    /**
     * A live channel of a source, or a [film] of Explore's in one, asked for: the player takes its place, or its page where there is more
     * to choose ([channelPlay], [filmPlay]).
     */
    class Opening(val title: Title, val film: Boolean = false, /** The channel it is: asked for again where its address has run out ([LiveTv.fresh]). */ val channel: Channel? = null) : Screen
    /** A manga extension's own settings, by its key; [source] is which of its sources. */
    class SourceSettings(val key: String) : Screen { var source by mutableStateOf<String?>(null) }
    /** A manga's chapter, read from [startPage] (where it was left: pages read, so one before it), [startWithin] down it. */
    class Read(val title: Title, chapters: List<Episode>, index: Int, val startPage: Int, /** The other chapters are still to be asked for. */ val partial: Boolean = false, val startWithin: Float = 0f) : Screen {
        var chapters by mutableStateOf(chapters)
        var index by mutableIntStateOf(index)
        /** Whose it is: the profile, or its private space, it was opened in ([Store.keepsFor]). Null until it is up. */
        var whose: Whose? = null
        /** Only looked at: nothing of it is kept (PreviewPlace.kt), its next ones neither, until the person says so. */
        var preview by mutableStateOf(false)
    }
    /** A novel's chapter, read from [startWithin] (0 to 1) down it. */
    class Novel(val title: Title, chapters: List<Episode>, index: Int, val startWithin: Float = 0f, /** The other chapters are still to be asked for. */ val partial: Boolean = false,
        /** Opened at a highlight: how many characters into the paragraph [startWithin] is in. */ val startChar: Int = 0) : Screen {
        var chapters by mutableStateOf(chapters)
        var index by mutableIntStateOf(index)
        /** Whose it is: the profile, or its private space, it was opened in ([Store.keepsFor]). Null until it is up. */
        var whose: Whose? = null
        /** Only looked at: nothing of it is kept (PreviewPlace.kt), its next ones neither, until the person says so. */
        var preview by mutableStateOf(false)
    }
    /** An album, artist, playlist, genre or list of stations of Music's; what it loaded is kept for coming back. */
    class MusicOf(val item: MusicItem) : Screen { var page by mutableStateOf<MusicPage?>(null); var error by mutableStateOf<String?>(null)
        /** What is shown is from last time: its source can't be reached. */ var old by mutableStateOf(false); /** The focus was put on Play when it opened. */ var begun = false; /** Had from its source since it was opened. */ var asked = false
        /** An artist's: all their songs and who their fans also like ([ArtistFinder]), being looked for, and looked for since it was opened. */ var more by mutableStateOf<ArtistMore?>(null); var looking by mutableStateOf(false); var looked = false }
    /** All the songs of the artist whose page [of] is. */
    class ArtistSongs(val of: MusicOf) : Screen { var begun = false }
    /** One of the person's own playlists, or Liked songs ([LIKED]). */
    /** Your music's Songs, Albums, Artists and Playlists, where there is no side bar. */
    class YourMusic(tab: YoursTab) : Screen { var tab by mutableStateOf(tab); var begun = false }
    /** Songs to put in a playlist. */
    class AddSongs(val id: String) : Screen
    class OwnMusic(val id: String) : Screen { /** The focus was put on Play when it opened: not again on the way back to it. */ var begun = false }
    /** The music on this device looked for, and what came of it; [show]: only what wasn't added for a reason ([SongSkip]), or what the person removed ([REMOVED_SONGS]). */
    class FoundMusic(val show: String = "") : Screen
    /** Music's Statistics; the whole of its lists; every play; and what was listened to elsewhere, brought in. */
    class Stats : Screen
    class StatsTop : Screen
    class StatsPlays : Screen
    class StatsImport : Screen
    /** What a song is, as the person says it: Edit details. */
    class EditSong(val song: Song) : Screen
    class Play(title: Title, episodes: List<Episode>, index: Int, val startMs: Long, val art: String? = null, /** The other episodes are still to be asked for. */ val partial: Boolean = false, /** Picked from its streams before it opened: they, and the one that plays first. */ val chosen: Pair<Streams, Stream>? = null,
        /** Swipe's feed (Shorts): its [episodes] are other titles' first episodes, until one is gone into ([Feed.inside]). */ val feed: Feed? = null) : Screen {
        /** What plays: in Swipe's feed, the title of the episode it is on. */
        var title by mutableStateOf(title)
        var episodes by mutableStateOf(episodes)
        private var at by mutableIntStateOf(index)
        /** In Swipe's feed, moving along it is moving to another title. */
        var index: Int get() = at
            set(v) { at = v; feed?.takeIf { !it.inside }?.titleAt(v)?.let { title = it } }
        /** What it opened on, which starts at [startMs]. */
        val opening = episodes[index].data
        /** Whose it is: the profile, or its private space, it was opened in ([Store.keepsFor]). Null until its player is up. */
        var whose: Whose? = null
        /** Only looked at: nothing of it is kept (PreviewPlace.kt), its next ones neither, until the person says so. */
        var preview by mutableStateOf(false)
        /** Put on by a phone from its private space ([RemoteHost.hushed]): nothing of it is kept here. */
        val unkept get() = whose?.space == REMOTE_SPACE
        /** Where else its title is, opened from Search: Next source goes through them ([nextSource]). */
        var places: TitlePlaces? = null
        /** Not watched before from this source; come to by Next source; left as another film: nothing of it is kept. */
        var fresh = false; var turnedTo = false; var unwanted = false
        /** Next source over the video ([NextSourcePill]): there now, for a remote's Up to come to. */
        val pill = androidx.compose.ui.focus.FocusRequester(); var pillUp = false; var pillOn = false
        fun toPill(): Boolean = pillUp && runCatching { pill.requestFocus() }.getOrDefault(false)
        /** Skip times being marked to send: kept while the panel is closed to play on to where it ends. */
        var marked by mutableStateOf<Marked?>(null)
    }
}

/** Titles for the banner: what a source calls trending, or its first row. */
fun featured(rows: List<Row>): List<Title> {
    val words = listOf("trending", "hot", "popular", "recommend", "热", "熱", "推荐", "推薦")
    val row = rows.firstOrNull { r -> words.any { r.name.contains(it, true) } && r.items.count { it.poster != null } >= 3 } ?: rows.firstOrNull()
    return row?.items.orEmpty().filter { it.poster != null }.take(7)
}

enum class Tab(val word: String) { Home("Home"), Explore("Explore"), Music("Music"), Search("Search"), Browser("Browser"), Library("Library"), Downloads("Downloads"), Settings("Settings"); val label get() = tr(word)
    /** Those a person may leave out of the navigation bar; Home and Settings stay, and on a phone or tablet Search and Library too. Elsewhere Search is still on Home's button,
     *  and the Library opens from Home's My list row, the profile and the downloads ([Nav.toLibrary]).
     *  Music is a category ([Media]), on Home's button; without categories ([Prefs.categories]) a tab again. */
    fun optional(mobile: Boolean) = this == Explore || (this == Search || this == Library) && !mobile }
/** Music's tab where there are no categories: shown unless put away (as its category, or its tab from before). */
val Prefs.musicTab get() = !categories && Feature.Music.on && Media.Music !in hiddenMedia && Tab.Music !in hiddenTabs
/** A phone or tablet: not a television, not a computer. */
val Platform.mobile get() = !isTv && !hasWindow
/** The tabs the navigation bar shows. */
fun Prefs.tabs(mobile: Boolean) = Tab.entries.filter { it != Tab.Downloads && (it != Tab.Music || musicTab) && (it != Tab.Browser || browser.tab && !Lite.on && Feature.Browser.on) && !(it.optional(mobile) && it in hiddenTabs) }
/** Those it shows now: in Music none of Explore, Search and the Library, which hold nothing of it. Its own page searches every source of its and has Your music. Music as a tab
 *  ([musicTab]) is beside the others, and takes none away. */
fun Prefs.barTabs(mobile: Boolean) = tabs(mobile).filter { mediaNow != Media.Music || it != Tab.Explore && it != Tab.Search && it != Tab.Library }

class Nav {
    var tab by mutableStateOf(Tab.Home)
    /** Its start (the tab the profile starts on) given: not again when the window is made again. */
    var started = false
    /** Swipe's first title being found ([startSwipe]): its button waits. */
    var swipeStarting by mutableStateOf(false)
    /** The categories, open over the page to choose from ([MediaSwitcher]). */
    var mediaOpen by mutableStateOf(false)
    /** Counted up by Settings' "Show how Islands works": [Dock.Islands]' tour, once more (Islands.kt). */
    var islandsTour by mutableIntStateOf(0)
    /** Where Home's button lies in the rail (its top, in the window), for the categories to open beside it. */
    var mediaAt by mutableStateOf<Float?>(null)
    /** Home split into categories ([Prefs.categories]), as the navigation bar last saw. */
    var split = true
    /** Home's button: Home, or where it is already, the categories; held, the categories from anywhere. Without categories, only Home. */
    fun homeButton(held: Boolean = false) { when {
        split && (held || tab == Tab.Home && stack.isEmpty()) -> mediaOpen = !mediaOpen
        !held -> { mediaOpen = false; tab = Tab.Home }
    } }
    /** Home in category [m], from its top, with [t]'s source picked where it shows there: what waits elsewhere, gone to. */
    fun goTo(store: Store, m: Media, t: Title?) {
        mediaOpen = false; stack.clear(); tab = Tab.Home
        if (m != store.prefs.mediaNow) { banner = 0; lead = null; stage = true; homeTop++ }
        opened = null; store.goTo(m, t)
    }
    /** A poster held, lifted over the page. */
    val lifter = Lifter()
    /** What the person is on at home: lights the room. */
    var lead by mutableStateOf<Title?>(null)
    /** The banner's art shows, rather than only the light of the card in focus. */
    var stage by mutableStateOf(true)
    var art by mutableStateOf<String?>(null)
    /** [art] only lights the room by its colours: the banner's own picture is still looked for ([BannerLooks]). */
    var artGlows by mutableStateOf(false)
    /** Home is Spotlight ([SpotlightHome]); [art] is a wide picture there, else a poster lighting the room only by its colours. */
    var spot by mutableStateOf(false)
    var spotWide by mutableStateOf(false)
    var banner by mutableIntStateOf(0)
    /** What Home was on, and the card last opened, forgotten: a private space shut leaves none of its own in sight. */
    fun forgetPlace() { lead = null; art = null; spotWide = false; banner = 0; opened = null; foundOpened = null }
    /** Counts the times Home should start from its top again. */
    var homeTop by mutableIntStateOf(0)
    /** A subtitle picked while watching, for the other titles too, until the app closes: empty is off, null is as set. Never one in a language the person doesn't read ([pickedSubtitle]). */
    var subtitle by mutableStateOf<String?>(null)
    /** The title (its key) a subtitle was last picked in, and which: for its next episodes, where its place isn't kept. */
    var subtitleHere by mutableStateOf<Pair<String, String>?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    /** The last place touched or clicked: a menu of glass grows out of it. */
    var asked: AskedAt? = null
    /** A trailer YouTube's own player shows over the page ([TubePanel]). */
    var tube by mutableStateOf<Tube?>(null)
    /**
     * A source's site in the Browser's own page ([Store.visitPage]), over everything (the reader, the player, Home), not one of [stack]:
     * what it lies over stays as it was, at its page, beneath it. Null once it is closed.
     */
    var visiting by mutableStateOf<Screen.Site?>(null)
    /** What the picture at the top offers: the profile's page, or another profile. */
    var profileMenu by mutableStateOf<Unit?>(null)
    /** A page to open elsewhere: its name and address. */
    var link by mutableStateOf<Pair<String, String>?>(null)
    /** The same, where it can also be opened here. */
    var tip by mutableStateOf<Pair<String, String>?>(null)
    /** The developer and where they are found. */
    var developer by mutableStateOf(false)
    /** The private space's password box: false to open one, true for a new password for the one open. */
    var spaceAsk by mutableStateOf<Boolean?>(null)
    /** The phone as a TV's remote (RemoteUi.kt): where to play, or the remote itself. */
    var remote by mutableStateOf<RemoteView?>(null)
    /** A drawer over the player that has its own keys: the watch party's, or the remote's. */
    val beside: Any? get() = party ?: remote
    /** The watch party's panel, and what it would start. */
    var party by mutableStateOf<PartyView?>(null)
    var partyPlay by mutableStateOf<(() -> Unit)?>(null)
    /** The add-on Explore's Add-ons show (its base), null for all; with their rows' pages as loaded: kept while a title opened from them is shown, so back is where it was. */
    var addonPicked by mutableStateOf<String?>(null)
    /** The genre or year the add-ons' catalogs are narrowed to ([askedAs]): one of the two, as a catalog answers only one. */
    var addonAsk by mutableStateOf<String?>(null)
    var addonPagers: Pair<List<AddonRow>, Map<String, Pager>>? = null
    /** The collection Library shows; null is My list. Its Updates and Bookmarks are pages over it ([shelfOver]): opened by the same name, the shelf under them stays as it was ([shelfUnder]). */
    var shelf: String?
        get() = shelfOver ?: shelfUnder
        set(v) { if (v == UPDATES_SHELF || v == BOOKMARKS_SHELF) shelfOver = v else { shelfUnder = v; shelfOver = null } }
    var shelfUnder by mutableStateOf<String?>(null); private set
    var shelfOver by mutableStateOf<String?>(null)
    /** The Library's keys that open them, for the focus to come back to; and whether Bookmarks' has no room beside the name (its line is under ··· then). */
    val bellAt = FocusRequester(); val marksAt = FocusRequester(); var marksTucked by mutableStateOf(false)
    /** The category the Library last opened on: another one, and it opens on that one's titles. */
    var libraryFor: Media? = null
    /** Whether Music was the category when the tabs were last drawn: turned to from Search or the Library, its own page opens. */
    var inMusic = false
    /** The collection Home's My list row shows in a private space ([rememberHomeShelf]). */
    var spaceShelf by mutableStateOf("")
    /** The Library's downloads rather than My list: kept while a video plays, so back is where it was. */
    var downloadsPart by mutableStateOf(false)
    /** My list's ···, beside the Library's name (its order and Export or import): set by the page while it shows one. */
    /** The Library's icon that opens Downloads, for the focus to come back to from them; and the planner open in it (its sort, for the page's ···). */
    val downloadsAt = FocusRequester(); /** The Library's shelves on a wide screen, gone up to from what they show. */ val shelvesAt = FocusRequester(); /** What a page was opened from in the Library (a poster, a line of its queue, a day's card), for a remote to be back on it: null, the page's first. */ var leftFrom by mutableStateOf<String?>(null); val leftAt = FocusRequester(); var libraryLeft = false; var planning: NextOf? = null
    var libraryMenu by mutableStateOf<(() -> Unit)?>(null)
    /** Each tab's two buttons beside [Dock.Wheel]'s wheel, given by its page ([WheelSides]). */
    val sides = androidx.compose.runtime.mutableStateMapOf<Tab, Sides>()
    /** Downloads, in the Library. */
    fun showDownloads() { tab = Tab.Library; downloadsPart = true }
    /** Downloads, from a page or from over one. */
    fun toDownloads() { toLibrary(); downloadsPart = true }
    /** The Library, from a page: what it was come to from is kept, for Back where it has no tab of its own ([leaveLibrary]). Not a video: Back would play it again. */
    fun toLibrary() { if (tab != Tab.Library) libraryFrom = tab to stack.filter { it !is Screen.Play }; stack.clear(); tab = Tab.Library }
    /** Where the Library was come to from ([toLibrary]): forgotten once it is left. */
    var libraryFrom: Pair<Tab, List<Screen>>? = null
    fun leaveLibrary(): Boolean { val (t, pages) = libraryFrom ?: return false; libraryFrom = null; stack.clear(); stack.addAll(pages); tab = t; return true }
    /** A title being saved somewhere, and a collection being named. */
    var saveTo by mutableStateOf<Title?>(null)
    /** Where a title stands on the person's trackers, being changed by hand ([TrackingPanel]). */
    var tracking by mutableStateOf<TrackingOf?>(null)
    /** The sources a title is at, with what tells each from another of its name ([PlacesPanel]). */
    var placesFor by mutableStateOf<PlacesView?>(null)
    /** A title being moved to another source ([MovePanel]). */
    var moveFor by mutableStateOf<MoveView?>(null)
    /** A download being asked for: which, how large, whether it fits. */
    var downloadAsk by mutableStateOf<DownloadAsk?>(null)
    /** A channel being put in the person's groups, or taken out. */
    var groupFor by mutableStateOf<Channel?>(null)
    var naming by mutableStateOf<Naming?>(null)
    /** Listening together: the room, or the way into one ([TogetherPanel]). */
    var together by mutableStateOf(false)
    /** A playlist whose people are shown ([PeoplePanel]), by its id. */
    var peopleOf by mutableStateOf<String?>(null)
    /** What Share setup opens with ticked, for the page that opened it ([ShareFrom]); it takes it as it opens. */
    var sharing: ShareFrom? = null
    /** The one Add box, open ([AddPanel]). */
    var adding by mutableStateOf<Adding?>(null)
    /** Discover's Install all, asked first ([InstallPanel]). */
    var installAsk by mutableStateOf<InstallAsk?>(null)
    /** Discover's lists being chosen ([ListsPanel]). */
    var listsFor by mutableStateOf<Finding?>(null)
    /** A bookmark whose note is being written ([NotePanel]): its key. */
    var noting by mutableStateOf<String?>(null)
    /** A novel's glossary, open from its page ([GlossaryPanel]), and a word of one being written ([TermPanel]). */
    var glossaryOf by mutableStateOf<Title?>(null)
    var term by mutableStateOf<TermAsk?>(null)
    /** A collection being added to from the Library's planner ([AddToPanel]): its id. */
    var addingTo by mutableStateOf<String?>(null)
    /** A collection whose goal is being set ([GoalPanel]): its id. */
    var goalFor by mutableStateOf<String?>(null)
    /** Which collections update ([WhichUpdatePanel]) is open; null where not. */
    var whichUpdate by mutableStateOf<Boolean?>(null)
    /** Which shelves the Library shows ([LibraryShelvesPanel]) is open; null where not. */
    var libraryShelves by mutableStateOf<Boolean?>(null)
    /** The Library's filters ([LibraryFilterPanel]) are open; null where not. And how many of the shelf's titles show, of how many. */
    var libraryFilter by mutableStateOf<Boolean?>(null)
    var libraryShows by mutableStateOf<Pair<Int, Int>?>(null)
    /** Titles being chosen to go into the open private space ([BringInPanel]); null where not. */
    var bringingIn by mutableStateOf<Boolean?>(null)
    /** Downloads being chosen to be done with at once (Select), by id; null when not choosing. */
    var downloadsPicked by mutableStateOf<Set<String>?>(null)
    /** A phone's Automatic downloads, from its Downloads' ··· ([AutoPanel]). */
    var autoDownloads by mutableStateOf<Unit?>(null)
    /** A novel's chapters to keep as sound ([SaveAudioPanel]). */
    var saveAudio by mutableStateOf<SaveAudio?>(null)
    val flight = Flight()
    /** What Explore is narrowed to. */
    var seek by mutableStateOf(Seek())
    /** Titles whose picture is taller than wide (known once one of theirs has shown). */
    val tall = androidx.compose.runtime.mutableStateSetOf<String>()
    /** Counts closed sheets: the card it was opened from takes the focus back. */
    var closedSheet by mutableIntStateOf(0)
    /** Explore's filters, all in one panel ([FiltersPanel]). */
    var filters by mutableStateOf<FilterPanel?>(null)
    /** The colours of a profile that is looked at, before it is chosen. */
    var peek by mutableStateOf<Pair<Room, Accent>?>(null)
    /** A theme being made: the whole app in it as it changes, until it is saved or left. */
    var draft by mutableStateOf<Prefs?>(null)
    /** When OK was last seen going down or held; null once it is let go. */
    var okAt: kotlin.time.TimeMark? = null
    /** Where a remote lands when it comes into the page from the rail. */
    /** The settings line last opened. */
    var setting by mutableStateOf<String?>(null)
    val settings = androidx.compose.foundation.lazy.LazyListState()
    /** What is typed in Settings' search, kept while a page found is open. */
    val settingsFind = androidx.compose.foundation.text.input.TextFieldState()
    /** A setting found there, by its name as shown, for its page to be brought down to (see SeeksFound). */
    var found by mutableStateOf<String?>(null)
    /** The line by that name, once its page has drawn it ([foundHere]). */
    var reached: FoundLine? = null
    /** The line found, lit a moment once brought into sight. */
    var lit by mutableStateOf<String?>(null)
    /** Settings in two panes (a wide screen): the page beside the list, and the pages opened from it, over it ([openSetting]). */
    var pane by mutableStateOf<Part?>(null)
    /** Beside the list of Settings, in place of a page of its own: the extensions (Discover, Installed), by the name of the line that shows them. */
    var paneScreen by mutableStateOf<Pair<String, Screen.Extensions>?>(null)
    val inner = mutableStateListOf<Part>()
    var paned = false
    /** Where each line of Settings' list lies in it, by its name. */
    val rowAt = HashMap<String, Int>()
    /** Counts the times the page beside the list was gone into: its first line takes the focus then, not as it shows. */
    val paneGo = mutableIntStateOf(0)
    /** A page of Settings opened from another: beside the list where there is one, else over the screen. */
    /** Ambient light's page opened at the player's part of it. */
    var barLight = false
    fun openSetting(p: Part) { if (paned && stack.isEmpty()) { inner.add(p); paneGo.intValue++ } else push(Screen.Setting(p)) }
    /** How far the profile's page is scrolled: where it was, back from a page opened from it; from the top, opened again. */
    var me by mutableStateOf(androidx.compose.foundation.ScrollState(0))
    val entry = FocusRequester()
    val query = androidx.compose.foundation.text.input.TextFieldState()
    /** Search in the source in use, rather than in all of them. */
    var searchHere by mutableStateOf(false)
    /** Search in every source, rather than the category's. */
    var searchAll by mutableStateOf(false)
    /** The source [searchHere] searches, chosen on Search: its id; none, the one in use. */
    var searchOne by mutableStateOf<String?>(null)
    /** Search Explore alone (TMDB, AniList), not the sources. */
    var searchExplore by mutableStateOf(false)
    /** Where Search was come to from (a title page's Search every source): Back goes there again while Search is shown ([comeBack]). */
    var backTo by mutableStateOf<Pair<Tab, List<Screen>>?>(null)
    fun comeBack(): Boolean { val (t, pages) = backTo ?: return false; backTo = null; stack.clear(); stack.addAll(pages); tab = t; return true }
    /** Search's Explore, one for each kind explored: its filters, and what it found. Shown whole, as Explore's search page, by its See all. */
    private val searchFinds = HashMap<Exploring, Screen.ExploreFind>()
    /** The rows of the person's sources that say what Search is filtered by, with nothing typed. */
    var sourceRows: SourceRows? = null
    fun searchFind(w: Exploring) = searchFinds.getOrPut(w) { Screen.ExploreFind(w) }
    /** What was typed into Search (and Explore's own search) and what it found, forgotten: a private space opened or locked, or another profile, doesn't see it. */
    fun forgetSearch() {
        query.clearText(); foundOpened = null
        for (f in searchFinds.values + stack.filterIsInstance<Screen.ExploreFind>()) { f.query.clearText(); f.pager = null; f.asked = ""; f.askedFor = null; f.failed = null; f.opened = null; f.seek = Seek(); f.kind = null }; sourceRows = null
    }
    /** Search, opened from the bar or the rail: from Explore it searches Explore only, with Explore's filters; from elsewhere, everywhere. */
    fun openSearch(store: Store) {
        if (tab == Tab.Search) return
        val from = tab == Tab.Explore; searchHere = false; searchExplore = from
        if (from) (if (store.prefs.categories) store.prefs.mediaNow.exploring else store.prefs.exploringNow)?.let { w -> searchFind(w).seek = if (w.filtered(store.adult)) seek.of(w, store.prefs, store.adult).on(Catalog.own(w), w) else Seek() }
    }
    /** Search in the source in use alone: the button at the top of Home ([Orders.homeSearch]). */
    fun searchSource() { searchHere = true; searchOne = null; searchExplore = false; tab = Tab.Search }
    /** Search opened with its words already there (a title page's Search every source): it searches at once, and what it finds shows, not a phone's keyboard and what is suggested over it. */
    var sent by mutableStateOf(false)
    fun searchFor(q: String, everywhere: Boolean = searchAll) {
        stack.clear(); query.edit { replace(0, length, q) }; foundOpened = null; searchHere = false; searchExplore = false; searchAll = everywhere; sent = true; tab = Tab.Search
    }
    /** The result last opened (source and title). */
    var foundOpened by mutableStateOf<String?>(null)
    /** The card last opened (row and title), which takes the focus on coming back. */
    var opened by mutableStateOf<String?>(null)
    val stack = mutableStateListOf<Screen>()
    fun push(s: Screen) { if (s is Screen.DetailsOf && s.title.spoken) return push(Screen.DetailsOf(novelOf(s.title))); if (s is Screen.Play && listen?.invoke(s) == true) return; if (s === Screen.Me && Screen.Me !in stack) me = androidx.compose.foundation.ScrollState(0); if (s is Screen.Play) mini = null; stack.add(s) }
    /** An audiobook's part to play, heard in Music's player instead ([BookPlayer.listen]): true where it took it. */
    var listen: ((Screen.Play) -> Boolean)? = null
    /** The video made small inside the app (Lims, Discord): it plays on in a corner over the pages, out of [stack] ([PlayerLayer]). */
    var mini by mutableStateOf<Screen.Play?>(null)
    /** The corner it lies in: 0 top left, 1 top right, 2 bottom left, 3 bottom right (as the screen is, whichever way words go). */
    var miniCorner by mutableIntStateOf(3)
    /** What the player on top lets a remote do, for changing channels over it ([Surf]). */
    internal var gate: SurfGate? = null
    /** [Surf] has something of its own over the picture: the controls don't come up behind it as a channel begins (they flashed there, on the projector). */
    internal var surfOver: () -> Boolean = { false }
    /** [Surf]'s keys, for those a computer's window hands on because nothing had the focus ([Platform.loose]). */
    internal var surfKeys: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null
    /** [s], the video on top, made small; the page under it shows. */
    fun shrink(s: Screen.Play) { if (stack.lastOrNull() === s) { stack.removeAt(stack.lastIndex); mini = s } }
    /** The small video whole again, over the page it was made small on or any since. */
    fun grow() { val m = mini ?: return; mini = null; stack.add(m) }
    /** A private space's video is open, whole or small. */
    val spaceVideo get() = mini?.whose?.space != null || stack.any { it is Screen.Play && it.whose?.space != null }
    /** A video of a private space, whole or small, closed as the space locks; true where there was one. */
    fun closeSpaceVideo(): Boolean {
        val small = mini?.whose?.space != null; if (small) mini = null
        return stack.removeAll { it is Screen.Play && it.whose?.space != null } || small
    }
    /**
     * A private space about to lock: its pages closed, whichever way it locks. Left open as the app was put away, a title's page, a
     * chapter or a menu of the space was still there once it had locked, and what was watched or read on from it was the
     * profile's, in its Keep watching (Neko Daioh, Discord, 2026-12-28).
     */
    fun spaceShut() { sheet = null; spaceAsk = null; moveFor?.finder?.stop(); moveFor = null; stack.clear() }
    /** The player [s] closed, whole or small. */
    fun closePlayer(s: Screen.Play) { if (mini === s) mini = null else leave(s) }
    fun pop() { stack.removeLastOrNull() }
    /** [old] where it is, [new] in its place (a title's page found to be a list of them): Back goes where it would have. */
    /** [s] is the page on top: not left, nor made small. */
    fun shows(s: Screen) = stack.lastOrNull() === s
    /** The player goes from [old] to [new], the same title at another source ([at]); its page beneath goes with it. */
    fun turnTo(old: Screen.Play, new: Screen.Play, p: TitlePlaces, at: TitleAt, d: Details?) {
        new.preview = old.preview
        val i = stack.indexOfLast { it === old }; if (i < 0) return
        val j = (i - 1 downTo 0).firstOrNull { (stack[it] as? Screen.DetailsOf)?.places === p }
        if (j != null) stack[j] = Screen.DetailsOf(at.title).also { it.places = p; it.details = d; p.holder = it }
        stack[i] = new
    }
    fun replace(old: Screen, new: Screen) { val i = stack.indexOfLast { it === old }; if (i >= 0) stack[i] = new }
    /**
     * [s] goes, where it is the top: a page whose list or extension is gone leaves, once. One still drawn as it fades out
     * (popped already by what removed it) takes nothing else with it.
     */
    fun leave(s: Screen) { if (stack.lastOrNull() === s) stack.removeAt(stack.lastIndex) }
}

/** The app's Nav, for tests and pictures of it. */
internal var shownNav: Nav? = null

@Composable
fun App(store: Store) {
    // Another profile starts afresh; a window made again (Android, while the app was put away) comes back where it was.
    val nav = remember(store.saved.profile) { store.keptNav?.takeIf { it.first == store.saved.profile }?.second ?: Nav().also { it.listen = { s -> store.books.readInstead(s)?.let { n -> it.push(n); true } ?: store.books.listen(s) }; store.keptNav = store.saved.profile to it } }
    SideEffect { shownNav = nav; NavHolder.nav = nav }
    if (store.ready) remember(nav) { if (nav.started) return@remember; nav.started = true; nav.tab = store.prefs.start.takeIf { it in store.prefs.barTabs(store.platform.mobile) } ?: Tab.Home; if (store.prefs.start == Tab.Music) { if (store.prefs.musicTab) nav.tab = Tab.Music else store.useMedia(Media.Music) }
        // Switched to from a page that is the profile's own (its page): the new one's page, not the start.
        store.afterTurn?.let { nav.push(it); store.afterTurn = null } }
    if (store.ready) LaunchedEffect(store.language) { Lang.use(store.language) }
    Labels.on = store.prefs.sayLabels
    // While it is on the screen; once more as it leaves, where the player is kept first (Store.leaving).
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(store.ready, life) {
        if (store.ready) life.currentStateFlow.collectLatest { st -> if (st.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) while (true) { store.sync.turn(); store.friends.turn(); store.trackers.send(); store.trackers.lists.pull(); store.trackManga(); delay(10_000) } else { store.scope.launch { store.friends.away() }; store.scope.launch { store.leaving() } } }
    }
    // From the 26th the look from before comes back ([endChristmasLook]); the date looked at now and then, so it happens by itself.
    LaunchedEffect(store.ready) { if (store.ready) while (true) { if (!snowSeason(store.platform.today())) store.endChristmasLook(); delay(600_000) } }
    // The icon chosen (from this device or another, by sync), or at Christmas the Reindeer; looked at again now and then for the 26th.
    val icon = store.prefs.appIcon
    LaunchedEffect(store.ready, icon) { if (store.ready) while (true) { store.platform.showIcon(store.shownIcon()); delay(600_000) } }
    // A private space shut, however it was (the lock, its keys, the app left, a profile changed): Home forgets the titles of it it
    // was on (Spotlight's top and the banner kept the one last opened or watched, as the owner found after a video in it).
    val spaceOpen = store.space != null
    LaunchedEffect(spaceOpen) { if (!spaceOpen) nav.forgetPlace() }
    // Its video closed first, small in a corner too, however it is locked: it played on outside, and was in the profile's Keep watching (Du5ht).
    DisposableEffect(nav) { val close = nav::closeSpaceVideo; store.closeSpaceVideo = close; onDispose { if (store.closeSpaceVideo === close) store.closeSpaceVideo = null } }
    // Its search forgotten (a space opened or locked, another profile), what was typed in the box goes too, as a user found.
    val searchCleared = store.finder.cleared
    LaunchedEffect(searchCleared) { if (searchCleared > 0) nav.forgetSearch() }
    LocksSpaceAway(store, nav, life)
    // Put away and come back to (a phone or a television keeps the app, so it doesn't start again): the PIN of the locked profile
    // in use asked again once it was away as long as it says (Store.cameBack). Not while away: a video may play on.
    LaunchedEffect(store.ready, life) {
        if (!store.ready) return@LaunchedEffect
        var awayAt = 0L
        life.currentStateFlow.collectLatest { st ->
            if (!st.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { if (awayAt == 0L) awayAt = store.platform.now(); return@collectLatest }
            if (awayAt == 0L) return@collectLatest
            val away = store.platform.now() - awayAt; awayAt = 0L
            if (!store.locksBack(away)) return@collectLatest
            nav.mini = null
            if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(600) }
            if (store.space != null) nav.spaceShut()
            store.cameBack(away)
        }
    }
    // Inside a private space that says so, music pauses once the app is left: another window chosen, or the app put away.
    // (A video pauses itself: PlayerScreen.)
    OnLeft(store) { if (store.pausesAway && store.music.player.playing) store.music.player.pause() }
    // The player is dark: its words lie on the video.
    val dark = androidx.compose.foundation.isSystemInDarkTheme(); val night = nav.stack.lastOrNull().let { it is Screen.Play || it is Screen.Trailers }
    val look = nav.draft ?: nav.peek?.let { (r, a) -> store.prefs.copy(room = r, accent = a, timed = store.prefs.timed && r == store.prefs.room) } ?: store.prefs
    // Light by day, dark at night: the hour looked at each minute while that is chosen.
    val day by produceState(store.platform.hour in 7..18, store.prefs.timed) { while (store.prefs.timed) { value = store.platform.hour in 7..18; delay(60_000) } }
    remember(look.room, look.accent, look.timed, look.contrast, look.solid, look.glassy, look.posters.lights, look.theme, look.mediaColours, look.mediaTints, look.mediaNow, day, dark, night, store.prefs.hideBar) { Ink.use(look, dark, night, if (look.timed) day else !dark); store.platform.bars(Ink.light, store.prefs.hideBar) }
    val flows = store.prefs.lights.glass.moves && store.drifts; val springs = store.drifts; SideEffect { Ink.flows = flows; Ink.springs = springs }
    // The player gone, whole or small: the bars' look given again once it has let go of the window (on Android its leaving made their icons dark).
    val playerOn = night || nav.mini != null
    LaunchedEffect(playerOn) { if (!playerOn) store.platform.bars(Ink.light, store.prefs.hideBar) }
    // Words bigger or smaller everywhere (Settings → Appearance → Text size), as the system's own text size makes them.
    val near = androidx.compose.ui.platform.LocalDensity.current
    val focuses = androidx.compose.ui.platform.LocalFocusManager.current
    val sized = remember(near, store.prefs.textSize) { if (store.prefs.textSize == 100) near else androidx.compose.ui.unit.Density(near.density, near.fontScale * store.prefs.textSize / 100f) }
    val menuHeld = remember { booleanArrayOf(false) }
    // Times of day as the person has them, before anything says one.
    val twelve = store.prefs.app.clock.twelve(store.platform.hour12)
    remember(twelve) { ClockHours.twelve = twelve }
    // The extensions kept up to date: a little after the start and again in some hours ([Store.keepUpdated]), from any of the app's pages (it was Home's, and
    // Streamlah TV has a Home of its own: there none was ever updated). Not over a video or a book, whose extension it may be.
    LaunchedEffect(store.ready) {
        if (!store.ready) return@LaunchedEffect
        delay(12_000)
        while (true) { while (nav.stack.isNotEmpty() || nav.mini != null) delay(5_000); store.keepUpdated(); delay(600_000) }
    }
    // What the cards read of the settings, worked out here once: a change to the rest composes none of them (CardLook).
    val cards by remember(store) { derivedStateOf { store.cardLook() } }
    CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(store.platform.hasWindow, store.prefs.letters), LocalLifter provides nav.lifter, LocalCardLook provides cards, clearOfMusic(store.platform.isTv), androidx.compose.ui.platform.LocalDensity provides sized) {
        // One opaque layer per screen: each paints its own ground, and nothing is painted beneath it.
        BoxWithConstraints((if (store.ready) Modifier.fillMaxSize() else Modifier.fillMaxSize().ground()).inset(if (store.platform.isTv) store.prefs.edges else 0).keyboardAway().then(store.platform.takesFiles { paths -> if (store.entered) store.scope.launch { takeDropped(store, nav, paths) } }).pointerInput(Unit) {
            // Anything touched or clicked: not idle; the screensaver put away, and the touch goes no further (nor just after a face opened something: Idle.deafUntil).
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); Idle.at = store.platform.now(); if (e.changes.any { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) store.platform.mouseSeen(); e.changes.firstOrNull { it.pressed && !it.previousPressed }?.let { nav.asked = AskedAt(it.position) }; if (Idle.saver || Idle.at < Idle.deafUntil) { Idle.saver = false; e.changes.forEach { it.consume() } } } }
        }.onPreviewKeyEvent { k ->
            // Any key ends the opening animation, and does nothing else.
            if (Opening.due && store.ready) { if (k.type == KeyEventType.KeyDown) Opening.skip(); return@onPreviewKeyEvent true }
            Idle.at = store.platform.now()
            if (Idle.saver) { Idle.saver = false; return@onPreviewKeyEvent true }
            if (k.isOk) nav.okAt = if (k.type == KeyEventType.KeyDown) kotlin.time.TimeSource.Monotonic.markNow() else null
            // The player's panel open and the focus not in it: an arrow takes the focus there (see PanelArrows), not to what is behind it.
            if (k.type == KeyEventType.KeyDown && nav.sheet == null && nav.filters == null && k.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight) && PanelArrows.take?.invoke() == true) return@onPreviewKeyEvent true
            appShortcut(store, nav, k)
        }.onKeyEvent { k ->
            // A remote's Menu key, where nothing else took it: what holding OK does on the one in focus, for remotes and remote apps that can't hold it.
            // Once a press: let go over the menu it opened, too.
            // Down from the last thing on a page: to the music at its foot (a computer's arrows come by onArrow).
            if ((k.key == Key.DirectionDown || k.key == Key.DirectionUp && MusicFocus.inside) && k.type == KeyEventType.KeyDown && MusicFocus.there && !store.platform.hasWindow && nav.sheet == null && nav.filters == null) MusicFocus.arrow(focuses, if (k.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down, nav)
            else if (k.key != Key.Menu) false else if (k.type == KeyEventType.KeyUp) { menuHeld[0] = false; false }
            else { val hold = Pointed.hold; if (hold != null && !menuHeld[0]) { menuHeld[0] = true; hold() }; hold != null || menuHeld[0] }
        }) {
            // Nothing focused (a Mac's mouse on Spotlight Home leaves none): the window hands its keys here, so these still work.
            DisposableEffect(Unit) { AppKeys.take = { appShortcut(store, nav, it) }; onDispose { AppKeys.take = null } }
            // The Browser's ⌘L, from its window or its page: a private space locked first, as from anywhere.
            DisposableEffect(Unit) { BrowserKeys.space = { store.space != null && run { leaveSpace(store, nav); true } }; onDispose { BrowserKeys.space = null } }
            val moves = androidx.compose.ui.platform.LocalFocusManager.current
            DisposableEffect(moves) { store.platform.onArrow = { d -> if (nav.sheet != null || nav.filters != null || PanelArrows.take?.invoke() != true) MusicFocus.arrow(moves, d, nav) }; onDispose { store.platform.onArrow = null } }
            val wide = store.platform.isTv || maxWidth >= 720.dp
            val below = wide && store.platform.hasTouch && !store.platform.isTv && !store.platform.hasWindow
            val across = if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
            // The pages kept for the glass of what lies over them (the small player, menus, sheets). A video, a site and Now Playing lie over the pages themselves, and aren't kept: over those, solid.
            val over = rememberBehind()
            val covered = nav.stack.lastOrNull() is Screen.Play || nav.visiting != null || store.music.player.open
            CompositionLocalProvider(LocalWide provides wide, LocalTabsBelow provides below, androidx.compose.ui.platform.LocalLayoutDirection provides across) {
                val top = nav.stack.lastOrNull()
                // Home on Shorts, nothing over it: Swipe's first titles found ahead, so its button plays at once.
                val swipeHere = top == null && nav.tab == Tab.Home && store.entered && swipeShown(store, nav)
                LaunchedEffect(swipeHere) { if (swipeHere) keepSwipeReady(store) }
                if (swipeHere && nav.mini == null) WarmSwipe(store)
                // A remote's Back is pressed often, and once too many: not out of the app by accident. Pressed again, it was meant (GitHub issue 70:
                // it put the question away and the next one asked anew, round and round). A private space open: locked or left by choosing.
                store.platform.BackHandler(store.platform.isTv && store.entered && top == null && nav.tab == Tab.Home) {
                    val leave = { store.platform.leave() }
                    nav.sheet = if (store.space != null) Sheet(tr("Leave Streamlah?"), null, listOf(tr("Stay") to {}, tr("Lock the private space") to { leaveSpace(store, nav) }, tr("Leave") to leave))
                    else Sheet(tr("Leave Streamlah?"), tr("Press Back again to leave"), listOf(tr("Stay") to {}, tr("Leave") to leave), back = leave)
                }
                store.platform.BackHandler(store.entered && nav.mediaOpen) { nav.mediaOpen = false }
                store.platform.BackHandler(Opening.due && store.ready) { Opening.skip() }
                store.platform.BackHandler(store.entered && (top != null || nav.tab != Tab.Home)) { if (nav.stack.isNotEmpty()) nav.pop() else if (!(nav.tab == Tab.Search && nav.comeBack()) && !(nav.tab == Tab.Library && Tab.Library !in store.prefs.barTabs(store.platform.mobile) && nav.leaveLibrary())) nav.tab = Tab.Home }
                // Gone to another tab, Search's way back is forgotten.
                LaunchedEffect(nav.tab) { if (nav.tab != Tab.Library) nav.libraryFrom = null; if (nav.tab != Tab.Search) nav.backTo = null }
                val kept = key(nav) { rememberSaveableStateHolder() }
                // Soft behind a poster that is held.
                Box(Modifier.fillMaxSize().keptBehind(over).underLift(nav.lifter, store.motion == Motion.Full)) {
                // Who's watching, then the app: one fades into the other, the app growing in a little, with the ground beneath both.
                if (store.ready && store.sync.state.removed) RemovedScreen(nav) else if (store.ready && store.joining) JoiningScreen(nav) else if (store.ready && store.asksLanguages) LanguageChoice(nav) else if (store.ready && store.prefs.turning.langAsked && store.asksLook) LookChoice() else if (store.ready) Entering(store.entered, store.motion == Motion.Full) { entered -> if (!entered) ProfilesScreen(nav, gate = true) else key(nav) {
                // A page opened fades in growing a little, and one left fades back to what was under it; not on a television, with light graphics, or to or from a video.
                val deep = nav.stack.size
                val swap = store.motion == Motion.Full
                // What a page keeps goes by how deep it is too: one opened over another of its kind is drawn with it while they fade, and one name for both closes the app.
                val drawn = @Composable { top: Screen?, d: Int -> when (top) {
                    // Time goes to the right, whatever is read.
                    // The player itself is drawn over the pages ([PlayerLayer]), so it plays on when made small: here, only its black.
                    is Screen.Play -> Box(Modifier.fillMaxSize().background(Color.Black))
                    is Screen.Opening -> OpeningScreen(top, nav)
                    is Screen.Read -> ReaderScreen(top, nav)
                    is Screen.Novel -> NovelReaderScreen(top, nav)
                    is Screen.MusicOf -> kept.SaveableStateProvider("music:$d:${top.item.key}") { MusicPageScreen(top, nav) }
                    is Screen.YourMusic -> kept.SaveableStateProvider("$d:your music") { YourMusicScreen(top, nav) }
                    is Screen.AddSongs -> kept.SaveableStateProvider("$d:add songs:${top.id}") { AddSongsScreen(top, nav) }
                    is Screen.ArtistSongs -> kept.SaveableStateProvider("artist songs:$d:${top.of.item.key}") { ArtistSongsScreen(top, nav) }
                    is Screen.OwnMusic -> kept.SaveableStateProvider("own music:$d:${top.id}") { OwnMusicScreen(top, nav) }
                    is Screen.FoundMusic -> kept.SaveableStateProvider("$d:found music:" + top.show) { FoundMusicScreen(top, nav) }
                    is Screen.Stats -> kept.SaveableStateProvider("$d:stats") { StatsScreen(nav) }
                    is Screen.StatsTop -> kept.SaveableStateProvider("$d:stats top") { StatsTopScreen(nav) }
                    is Screen.StatsPlays -> kept.SaveableStateProvider("$d:stats plays") { StatsPlaysScreen(nav) }
                    is Screen.StatsImport -> kept.SaveableStateProvider("$d:stats import") { StatsImportScreen(nav) }
                    is Screen.EditSong -> kept.SaveableStateProvider("$d:edit song:" + top.song.key) { EditSongScreen(top, nav) }
                    is Screen.SourceSettings -> kept.SaveableStateProvider("$d:source settings:" + top.key) { SourceSettingsScreen(top, nav) }
                    is Screen.DetailsOf -> kept.SaveableStateProvider("title:$d:${top.title.key}") { if (top.title.explored) ExploredScreen(top, nav) else DetailsScreen(top, nav) }
                    is Screen.Extensions -> kept.SaveableStateProvider("$d:extensions") { ExtensionsScreen(top, nav) }
                    is Screen.Site -> SiteBrowser(top, nav)
                    Screen.Browse -> BrowserWindow(nav)
                    is Screen.InList -> kept.SaveableStateProvider("$d:list:" + top.url) { ListScreen(top, nav) }
                    is Screen.Offered -> kept.SaveableStateProvider("$d:offered:" + top.key) { OfferScreen(top, nav) }
                    is Screen.TakePack -> kept.SaveableStateProvider("$d:pack:" + top.code) { TakePackPage(top, nav) }
                    Screen.FromMihon -> kept.SaveableStateProvider("$d:mihon") { MihonImportPage(nav) }
                    is Screen.InNuvio -> kept.SaveableStateProvider("$d:nuvio:" + top.url) { NuvioScreen(top, nav) }
                    is Screen.FirstSources -> kept.SaveableStateProvider("$d:first sources") { FirstSourcesScreen(nav) }
                    is Screen.AddSources -> kept.SaveableStateProvider("$d:add sources") { AddSourcesScreen(top, nav) }
                    is Screen.InScraper -> kept.SaveableStateProvider("$d:scraper:" + top.url + "|" + top.id) { ScraperScreen(top, nav) }
                    is Screen.Shelves -> kept.SaveableStateProvider("$d:shelves:" + top.key) { ShelvesScreen(top, nav) }
                    is Screen.PlanAll -> kept.SaveableStateProvider("$d:planall:" + top.id) { PlanAllScreen(top, nav) }
                    is Screen.Trailers -> TrailersScreen(top, nav)
                    is Screen.Calendar -> kept.SaveableStateProvider("$d:calendar") { CalendarScreen(top, nav) }
                    is Screen.Setting -> kept.SaveableStateProvider("$d:setting:" + top.page) { SettingPage(top.page, nav) }
                    is Screen.MakeTheme -> ThemeMaker(top, nav)
                    is Screen.Downloaded -> kept.SaveableStateProvider("$d:downloaded:" + top.title.key) { DownloadedScreen(top, nav) }
                    is Screen.DownloadSubtitles -> DownloadSubtitlesScreen(top, nav)
                    Screen.PickSource -> SourcePicker(nav)
                    is Screen.CheckSources -> SourceCheckScreen(nav, top.vega)
                    is Screen.SameSources -> SameSourcesScreen(nav, top.vega)
                    is Screen.Listing -> kept.SaveableStateProvider("list:$d:${top.name}") { ListingScreen(top, nav) }
                    is Screen.Rate -> RateScreen(top, nav)
                    Screen.Moving -> MovingScreen(nav)
                    is Screen.SeriesOf -> kept.SaveableStateProvider("series:$d:${top.series.id}") { SeriesScreen(top, nav) }
                    is Screen.Folder -> kept.SaveableStateProvider("folder:$d:${top.folder.id}") { NuvioFolderScreen(top, nav) }
                    is Screen.Watching -> kept.SaveableStateProvider("watching:$d:${top.media}") { WatchingScreen(top, nav) }
                    is Screen.PersonOf -> kept.SaveableStateProvider("person:$d:${top.person.actor}") { PersonScreen(top, nav) }
                    is Screen.InCategory -> kept.SaveableStateProvider("category:$d:${top.category.id}") { CategoryScreen(top, nav) }
                    Screen.Profiles -> ProfilesScreen(nav)
                    // Where it was scrolled to is kept while a page is open over it (a tracker's, a setting's).
                    Screen.Me -> ProfilePage(nav)
                    Screen.Frames -> FramesPage(nav)
                    Screen.Friends -> kept.SaveableStateProvider("friends:$d") { FriendsPage(nav) }
                    Screen.FriendsMe -> kept.SaveableStateProvider("friends me:$d") { FriendsMePage(nav) }
                    is Screen.Friend -> kept.SaveableStateProvider("friend:$d:${top.key}") { FriendPage(nav, top.key) }
                    is Screen.Chat -> kept.SaveableStateProvider("chat:$d:${top.key}") { ChatPage(nav, top.key) }
                    is Screen.PlanParty -> kept.SaveableStateProvider("plan:$d") { PlanPartyPage(nav, top.title, top.with) }
                    Screen.AllSettings -> SettingsScreen(nav, back = true)
                    Screen.PlayLink -> PlayLinkPage(nav)
                    is Screen.DeviceFolder -> kept.SaveableStateProvider("$d:device:" + top.dir) { DeviceFolderPage(top, nav) }
                    Screen.DeviceFind -> kept.SaveableStateProvider("$d:device-find") { DeviceFindPage(nav) }
                    is Screen.WhichTitle -> kept.SaveableStateProvider("$d:which:" + top.title.key) { WhichTitlePage(top, nav) }
                    is Screen.LiveChannels -> kept.SaveableStateProvider("$d:live") { LiveScreen(top, nav) }
                    is Screen.ExploreFind -> kept.SaveableStateProvider("$d:explore find:${top.what}") { ExploreFindScreen(top, nav) }
                    is Screen.LiveCountries -> kept.SaveableStateProvider("$d:live countries") { LiveCountriesScreen(top, nav) }
                    is Screen.LiveGuidePick -> kept.SaveableStateProvider("$d:live guide pick") { LiveGuidePickScreen(top, nav) }
                    is Screen.EditProfile -> EditProfile(top.id, nav)
                    // A TV's update card is a bar of its own above the page, the page moved down under it: a remote comes up to it from the
                    // page's top as to any line. Lying over the page, as elsewhere, it hid the top and Up never came to it.
                    null -> if (store.platform.isTv) Column(Modifier.fillMaxSize()) {
                        if (store.entered) UpdateBanner(store, nav, Modifier.align(Alignment.CenterHorizontally).padding(start = 24.dp, end = 24.dp, top = 14.dp))
                        if (store.entered) FasterBanner(store, nav, Modifier.align(Alignment.CenterHorizontally).padding(start = 24.dp, end = 24.dp, top = 14.dp))
                        Box(Modifier.weight(1f)) { Tabs(nav, wide, kept) }
                    } else Tabs(nav, wide, kept)
                } }
                // A page ends above the keyboard while one is open, so what is typed into and what answers it are scrolled to, not under the keys.
                // Not a video or a reader (they stay whole under it), nor the tabs, whose own pages do it under a dock that stays where it is.
                val page = @Composable { top: Screen?, d: Int -> if (top == null || top is Screen.Play || top is Screen.Read || top is Screen.Novel) drawn(top, d) else Box(Modifier.fillMaxSize().imePadding()) { drawn(top, d) } }
                if (!swap) page(top, deep)
                else {
                    var was by remember { mutableIntStateOf(deep) }
                    val deeper = deep >= was
                    SideEffect { was = deep }
                    // Known by how deep it is and what it is, so a page that changes in itself isn't taken for another.
                    // The ground beneath both while one fades into the other: nothing of the window's own shows through (a white flash on a Mac).
                    androidx.compose.animation.AnimatedContent(top to deep, Modifier.fillMaxSize().ground(), transitionSpec = {
                        if (initialState.first is Screen.Play || targetState.first is Screen.Play) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        // A website comes up from the foot as a sheet does, and goes back down when it is closed, over what stays still.
                        else if (deeper && (targetState.first is Screen.Site || targetState.first == Screen.Browse) || !deeper && (initialState.first is Screen.Site || initialState.first == Screen.Browse)) {
                            val ease = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(if (store.light) 0 else 340, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                            if (deeper) (androidx.compose.animation.slideInVertically(ease) { it } togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(340, 120), .6f)).apply { targetContentZIndex = 1f }
                            else (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200), .6f) togetherWith androidx.compose.animation.slideOutVertically(ease) { it })
                                .apply { targetContentZIndex = -1f }
                        }
                        else {
                            val grow = androidx.compose.animation.core.tween<Float>(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, 40)) + androidx.compose.animation.scaleIn(grow, if (deeper) .94f else 1.04f)) togetherWith
                                (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.scaleOut(grow, if (deeper) 1.03f else .96f))
                        }.apply { targetContentZIndex = if (deeper) 1f else 0f }
                    }, contentKey = { (t, d) -> "$d:" + (t?.let { it::class.simpleName } ?: "tabs") }) { Arrives(on = { deeper }) { page(it.first, it.second) } }
                }
                } }
                }
                // Christmas: a few faint snowflakes over the pages, under the video, the sheets and anything touched (Snow.kt).
                if (store.ready && store.entered && !store.joining && top !is Screen.Play && top !is Screen.Read && top !is Screen.Novel) Snow(store)
                // The video, whole over the pages or small in a corner of them: one and the same player, which goes on playing as it changes.
                if (store.ready && store.entered && !store.joining) PlayerLayer(nav, wide)
                // A source's site, over all of it, under the sheets (its own ⋮ asks in one).
                nav.visiting?.let { v -> androidx.compose.runtime.key(v) { Box(Modifier.fillMaxSize().ground()) { SiteBrowser(v, nav) } } }
                // Black over all while the phone turns into the player or out of it (TurnCover.kt).
                TurnCover(store, top is Screen.Play)
            }
            CompositionLocalProvider(LocalWide provides wide, LocalTabsBelow provides below, androidx.compose.ui.platform.LocalLayoutDirection provides across, LocalBehind provides if (covered) null else over) {
            // A link to a list, from a page or a message: asked about first, as a list is code.
            store.offered?.takeIf { store.entered }?.let { link -> LaunchedEffect(link) {
                // A shared set of extensions: its own page is where what to take is chosen.
                if (link.gives == Gives.Pack) { store.offered = null; if ((nav.stack.lastOrNull() as? Screen.TakePack)?.code != link.address) nav.push(Screen.TakePack(link.address)); return@LaunchedEffect }
                // A title someone sent: its page, or what it takes to have it.
                if (link.gives == Gives.Title) { store.offered = null; openTitleLink(store, nav, link.address); return@LaunchedEffect }
                // A playlist someone sent, or one to fill with them: what it is first.
                if (link.gives == Gives.Playlist) { store.offered = null; openCopy(store, nav, link.address); return@LaunchedEffect }
                if (link.gives == Gives.Fill) { store.offered = null; openFill(store, nav, link.address); return@LaunchedEffect }
                // A list, an add-on or a Nuvio list: the Add box's card says what it is, those it names ticked.
                if (link.gives == Gives.List || link.gives == Gives.Addon || link.gives == Gives.Nuvio) { store.offered = null; nav.adding = Adding(given = link); return@LaunchedEffect }
                nav.sheet = Sheet(link.question, link.under, listOf(tr("Not now") to { store.offered = null }, link.yes to {
                    store.accept(link)
                    if (link.gives == Gives.Party) { nav.partyPlay = null; nav.party = PartyView.Room }
                    else if (link.gives == Gives.Remote) {}
                    // The song's page, where the sound is heard and the look seen; nothing playing, it is there when something does.
                    else if (link.gives == Gives.Sound || link.gives == Gives.Look) { if (store.music.player.now != null) store.music.openNow() }
                    else if (link.gives == Gives.Friend) { if (nav.stack.lastOrNull() != Screen.Friends) nav.push(Screen.Friends) }
                    else if (link.gives == Gives.Sync || link.gives == Gives.Pair) { if ((nav.stack.lastOrNull() as? Screen.Setting)?.page != Part.Sync) nav.push(Screen.Setting(Part.Sync)) } else {
                    val kind = when (link.gives) { Gives.List, Gives.Party, Gives.Sync, Gives.Pair, Gives.Friend, Gives.Pack, Gives.Remote, Gives.Title, Gives.Playlist, Gives.Fill, Gives.Sound, Gives.Look -> Kind.CloudStream; Gives.Addon -> Kind.Stremio; Gives.Nuvio -> Kind.Nuvio; Gives.Music -> Kind.Music }
                    if (nav.stack.lastOrNull() !is Screen.Extensions) nav.push(Screen.Extensions(kind)) else (nav.stack.last() as Screen.Extensions).let { it.kind = kind; it.tab = Pane.Installed }
                    }
                }))
            } }
            // A PIN opened a profile or a space on a phone with a finger or face set up: offered once, to open it so next time.
            // A profile's, once it is the one in use: a switch begins its pages afresh, and would take away a sheet shown before. After a new frame's card, not under it.
            store.bioOffer?.takeIf { store.entered && nav.sheet == null && store.frames.untold.isEmpty() && (it.profile == null || it.profile == store.saved.profile) }?.let { o -> LaunchedEffect(o, nav) {
                store.offerShown(o)
                val kind = (if (o.space != null) store.biometric?.strong else store.biometric?.any) ?: return@LaunchedEffect
                nav.sheet = Sheet(tr("Skip the PIN next time?"), tr("On this phone only. The PIN still works."), listOf(tr("Not now") to {}, kind.use to {
                    store.scope.launch { if (o.space != null) { if (store.space?.file?.id == o.space) store.setSpaceBiometric(true) } else o.profile?.let { store.bioProfile(it, true) } }; Unit
                }))
            } }
            // A video another app handed over: played at once, over whatever was playing.
            store.opening?.takeIf { store.entered }?.let { play -> LaunchedEffect(play) {
                store.opening = null
                if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(300) }
                if (nav.mini != null) { nav.mini = null; delay(300) }
                nav.push(play)
            } }
            OpenedHere(store, nav)
            // A notification of something new, tapped: its title's page. Notifications set up as the person has them.
            // A book just imported, by hand or opened with the app: its page; several, Your books.
            store.ownBooks.toOpen?.takeIf { store.entered }?.let { b -> LaunchedEffect(b) { store.ownBooks.toOpen = null; nav.adding = null; nav.push(Screen.DetailsOf(store.ownBooks.title(b))) } }
            if (store.ownBooks.toShelf && store.entered) LaunchedEffect(Unit) { store.ownBooks.toShelf = false; nav.adding = null; nav.stack.clear(); nav.downloadsPart = false; nav.shelf = BOOKS_SHELF; nav.tab = Tab.Library }
            store.openKey?.takeIf { store.entered }?.let { key -> LaunchedEffect(key) {
                store.openKey = null
                val t = store.followed(key) ?: store.onTvHome(key) ?: return@LaunchedEffect
                if ((nav.stack.lastOrNull() as? Screen.DetailsOf)?.title?.key != key) nav.push(Screen.DetailsOf(t))
            } }
            LaunchedEffect(store.entered, store.prefs.notifyNew) { if (store.entered) store.notifySetUp() }
            // A title on the home screen's Continue widget, tapped: on where it was left, over whatever was playing.
            store.resumeKey?.takeIf { store.entered }?.let { key -> LaunchedEffect(key) {
                store.resumeKey = null
                val p = store.keepWatching().firstOrNull { it.title.key == key } ?: run { store.openKey = key; return@LaunchedEffect }
                if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(300) }
                if (nav.mini != null) { nav.mini = null; delay(300) }
                nav.playWatched(store, p, null)
            } }
            if (store.openMusic && store.entered) LaunchedEffect(Unit) {
                store.openMusic = false
                if (nav.stack.lastOrNull() is Screen.Play) return@LaunchedEffect
                if (store.prefs.musicTab) nav.tab = Tab.Music else store.useMedia(Media.Music)
            }
            // The home screen's widgets told what Continue shows, a while after it changed (a video's place is kept as it plays).
            LaunchedEffect(store.ready, store.saved.history, store.space == null, Lang.code, store.prefs.accent, store.saved.installed.size) {
                if (store.ready) { delay(2_000); store.widgetShelf()?.let { store.platform.showWidgets(it) } }
            }
            FollowTvHome(store)
            // Collections that fill themselves take in what is saved of theirs: as the app opens, and as titles are saved.
            LaunchedEffect(store.entered, store.saved.library.size, store.saved.collections.count { it.fill != null }, store.trackers.lists.all) { if (store.entered) { delay(3000); store.fillSoon() } }
            ReadyNext(store, store.entered && nav.tab == Tab.Home && nav.stack.isEmpty() && nav.mini == null && store.space == null)
            // A newer StreamLah: offered once, a while after it opens.
            LaunchedEffect(store.entered) { if (store.entered) store.selfUpdate.quietly { r -> store.selfUpdate.offered = r } }
            // An extension's word about support, as it draws it: not over a video, nor over a question.
            val quiet = store.entered && !store.card && store.platform.own?.shown == null && nav.stack.lastOrNull() !is Screen.Play && nav.sheet == null && nav.tube == null && nav.filters == null && nav.party == null && nav.link == null && nav.tip == null && !nav.developer
            val due = if (quiet) store.noteDue else null
            LaunchedEffect(due) { if (due != null) { delay(1200); store.showNote(due) } }
            store.platform.own?.let { own -> Slides(own.shown) { sh, slide -> OwnScreen(own, sh, slide) } }
            // A site's check that wants a person, drawn here.
            store.platform.inside?.let { InsidePanel(it) }
            // A game's page, in the window.
            store.platform.docked?.let { DockedPanel(it) }
            // CS Asian's card waits while a video plays: it shows when the player is left.
            if (store.card && nav.stack.lastOrNull() !is Screen.Play) SupportCard { store.card = false; nav.closedSheet++ }
            // Music: the small player while it plays, over every page but a video or a reader; paused, on Music's own pages
            // only, so it doesn't lie over the rest; Now Playing over all.
            val top = nav.stack.lastOrNull()
            // Not under a small video either: it lies where they would (Nav.mini).
            val quietPage = nav.mini != null || top is Screen.Play || top is Screen.Trailers || top is Screen.Read || top is Screen.Novel || top is Screen.PickSource || top is Screen.Profiles || top is Screen.EditProfile
            // A book paused shows on Audiobooks' Home, as music paused does on Music's.
            val musicPage = top == null && (nav.tab == Tab.Music || nav.tab == Tab.Home && (store.prefs.mediaNow == Media.Music || store.prefs.mediaNow == Media.Audiobooks && store.music.player.now?.source == Books.SOURCE)) || top is Screen.MusicOf || top is Screen.ArtistSongs || top is Screen.OwnMusic || top is Screen.YourMusic || top is Screen.AddSongs || top is Screen.Stats || top is Screen.StatsTop || top is Screen.StatsPlays
            // A computer's window has one bar for music, the same on every page; a book has its own small one.
            val musicBar = wide && !below && store.platform.hasWindow && !store.platform.isTv && store.music.player.now?.source != Books.SOURCE
            if (store.entered && store.music.player.now != null && !quietPage && !store.music.player.open && (store.music.player.playing || musicPage)) {
                val tabs = top == null
                val wideTabs = tabs && wide && !below
                // A computer's slim bar under the page: in Music beside its side list (over that where the window is narrow); on phones, tablets and televisions the small one.
                if (musicBar) MusicBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).padding(start = if (!wideTabs) 12.dp else if (musicPage && maxWidth >= 950.dp) 88.dp + MUSIC_SIDE else 88.dp, end = 12.dp))
                else MiniPlayer(Modifier.align(Alignment.BottomCenter).then(if (tabs && !wideTabs) Modifier.navigationBarsPadding().padding(bottom = 84.dp) else Modifier.navigationBarsPadding().padding(bottom = 12.dp))
                    .padding(start = if (wideTabs) 88.dp else 10.dp, end = 10.dp))
            }
            if (store.entered && store.music.player.open && top !is Screen.Play) NowPlayingScreen()
            // What is downloading, over the tabs' pages but Downloads' own: on a phone over the tabs, where the small player isn't; elsewhere at the foot, beside the rail.
            val miniMusic = store.entered && store.music.player.now != null && !quietPage && !store.music.player.open && (store.music.player.playing || musicPage)
            if (store.entered && store.prefs.downloadsBar && top == null && nav.mini == null && !(nav.tab == Tab.Library && (wide || nav.downloadsPart)) && !(miniMusic && (!wide || below)) && lobby(store.party) == null && store.remote.on == null)
                DownloadsPill(nav, Modifier.align(if (wide && !below) Alignment.BottomEnd else Alignment.BottomCenter).navigationBarsPadding()
                    .padding(start = if (wide && !below) 88.dp else 10.dp, end = if (wide && !below) 24.dp else 10.dp, bottom = (if (miniMusic && musicBar) MUSIC_BAR + 24.dp else if (wide && !below) 24.dp else 84.dp) + (if (store.notice != null) 60.dp else 0.dp)).then(if (wide && !below) Modifier.widthIn(max = 380.dp) else Modifier))
            // A film or episode starting pauses the music, until it is played again; a manga or a novel being read doesn't.
            val video = top is Screen.Play
            LaunchedEffect(video) { if (video && store.music.player.playing) { store.music.player.pause(); store.music.player.open = false } }
            WatchingTold(store)
            LiftLayer(nav.lifter, nav)
            Slides(nav.saveTo) { t, slide -> key(t) { SaveToPanel(t, nav, slide) } }
            Slides(nav.tracking) { v, slide -> key(v) { TrackingPanel(v, nav, slide) } }
            Slides(nav.placesFor) { v, slide -> key(v) { PlacesPanel(v, nav, slide) } }
            Slides(nav.moveFor) { v, slide -> key(v) { MovePanel(v, nav, slide) } }
            Slides(nav.downloadAsk) { a, slide -> key(a) { DownloadPanel(a, nav, slide) } }
            Slides(nav.groupFor) { c, slide -> key(c) { GroupPanel(c, nav, slide) } }
            Slides(nav.naming) { n, slide -> key(n) { NamePanel(n, nav, slide) } }
            Slides(nav.peopleOf) { id, slide -> PeoplePanel(id, nav, slide) }
            Slides(nav.noting) { k, slide -> key(k) { NotePanel(k, nav, slide) } }
            Slides(nav.glossaryOf) { t, slide -> key(t) { GlossaryPanel(t, nav, slide) } }
            Slides(nav.term) { a, slide -> key(a) { TermPanel(a, nav, slide) } }
            Slides(nav.addingTo) { id, slide -> key(id) { AddToPanel(id, nav, slide) } }
            Slides(nav.saveAudio) { a, slide -> key(a) { SaveAudioPanel(a, nav, slide) } }
            Slides(nav.autoDownloads) { _, slide -> AutoPanel(nav, slide) }
            Slides(nav.goalFor) { id, slide -> key(id) { GoalPanel(id, nav, slide) } }
            Slides(nav.whichUpdate) { _, slide -> WhichUpdatePanel(nav, slide) }
            Slides(nav.libraryShelves) { _, slide -> LibraryShelvesPanel(nav, slide) }
            Slides(nav.libraryFilter) { _, slide -> LibraryFilterPanel(nav, slide) }
            Slides(nav.bringingIn) { _, slide -> BringInPanel(nav, slide) }
            Slides(nav.installAsk) { a, slide -> key(a) { InstallPanel(a, nav, slide) } }
            Slides(nav.listsFor) { f, slide -> key(f) { ListsPanel(f, nav, slide) } }
            Slides(nav.adding) { a, slide -> key(a) { AddPanel(a, nav, slide) } }
            Slides(nav.profileMenu) { _, slide -> ProfileMenu(nav, slide) }
            if (nav.developer) DeveloperPanel(nav)
            // A party plays here what the room does.
            val scope = rememberCoroutineScope()
            DisposableEffect(nav) {
                store.party.opener = { m -> scope.launch {
                    store.party.looking(m)
                    val found = try { store.findForParty(m) } finally { if (store.party.finding == m.key) store.party.looking(null) }
                    // Moved on, or left, meanwhile.
                    if (store.party.room?.media?.key != m.key) return@launch
                    if (found == null) { store.party.notFound(m); store.notice = tr("{1} isn't on your sources. Add {2} to watch along", m.label, m.source); return@launch }
                    if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(500) }
                    if (nav.mini != null) { nav.mini = null; delay(500) }
                    store.party.openedFor(m, token(found.episodes[found.index].data))
                    nav.party = null; nav.sheet = null; nav.push(found)
                } }
                onDispose { store.party.opener = null }
            }
            RemoteLayer(nav, wide && !below)
            LaunchedEffect(store.entered) { store.tellHeld() }
            LaunchedEffect(store.entered) {
                if (!store.entered || store.party.active) return@LaunchedEffect
                val m = store.party.recall() ?: return@LaunchedEffect
                if (PartyClient.exists(store.platform, m.code) == false) { store.party.forget(); return@LaunchedEffect }
                if (!store.party.active) nav.sheet = Sheet(tr("Back to the watch party?"), tr("You were in {1}.", prettyParty(m.code)), listOf(tr("Rejoin") to { store.party.enter(m.code, store.profile.name, store.profile.avatar, m.hostKey, m.secret) }, tr("Leave it") to { store.party.forget() }))
            }
            // Swiped away, it stays away for this party: the rail and Friends still go to it.
            var lobbyAway by remember { mutableStateOf<String?>(null) }
            if (store.entered && nav.stack.lastOrNull() !is Screen.Play && nav.party == null && lobbyAway != store.party.code) lobby(store.party)?.let { words -> // Not a place for a remote to go: the rail has the way in.
                Row((if (wide && !below) Modifier.align(Alignment.TopEnd).clearOfTop().padding(top = 20.dp, start = 20.dp, end = 24.dp) else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 84.dp)).widthIn(max = 420.dp).swipeAway(store.party.code, up = wide && !below) { lobbyAway = store.party.code }.pointerInput(Unit) { detectTapGestures { nav.partyPlay = null; nav.party = PartyView.Room } }.smokeGlass(RoundedCornerShape(24.dp), Color(0xF2101319), CARD_VEIL).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Icon(Icons.people, 18.dp, Color(0xFFC7F24A)); Txt(words, LocalType.current.label.copy(color = Color(0xFFF5F1E8)), maxLines = 2) } }
            // A friend's ask into their watch party: over the tabs on a phone, top right elsewhere; not over a video or the party's panel.
            // Friends asking to be let into the party: over a video too. Above the party's own bar where it shows.
            if (store.entered && nav.party == null) { val playing = nav.stack.lastOrNull() is Screen.Play; val bar = !playing && lobby(store.party) != null && lobbyAway != store.party.code
                InviteCards(if (wide && !below) Modifier.align(Alignment.TopEnd).clearOfTop().padding(top = if (bar) 84.dp else 20.dp, start = 20.dp, end = 24.dp) else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 84.dp + (if (store.notice != null) 60.dp else 0.dp) + (if (bar) 64.dp else 0.dp)), playing) }
            Slides(nav.tube) { v, slide -> key(v) { TubePanel(v, nav, slide) } }
            Slides(nav.party) { v, slide -> PartyDrawer(nav, v, slide) }
            Slides(nav.together.takeIf { it }) { _, slide -> TogetherPanel(nav, slide) }
            Slides(nav.remote) { v, slide -> RemoteDrawer(nav, v, slide) }
            // Over the party's panel too: a question asked from it (Kick …?) is answered there, not hidden under it.
            Slides(nav.sheet, from = nav.asked?.takeIf { Ink.springs && it.fresh }?.at, pops = nav.sheet?.short == true) { s, slide -> key(s) { SheetPanel(s, nav, slide) } }
            Slides(nav.filters) { f, slide -> key(f) { FiltersPanel(f, nav, slide) } }
            // The app's own update as it comes down: its panel, or put away, the pill (not over a video).
            Slides(store.selfUpdate.takeIf { it.open && it.coming != null }) { _, slide -> UpdatePanel(store, slide) }
            // An iPhone's: how to put it in place with the app StreamLah was installed with.
            Slides(store.selfUpdate.sideloading) { r, slide -> SideloadPanel(store, r, slide) }
            // On the tabs' pages, a card at the top offers it and says how far it is; on any other page (not a video), the pill.
            if (store.entered && nav.stack.isEmpty()) { if (!store.platform.isTv) UpdateBanner(store, nav, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = if (wide) 16.dp else 8.dp)) }
            else if (store.entered && nav.stack.lastOrNull() !is Screen.Play) UpdatePill(store, if (wide) Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 24.dp, bottom = if (miniMusic && musicBar) MUSIC_BAR + 24.dp else 24.dp)
                else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 84.dp + (if (store.notice != null) 60.dp else 0.dp)))
            nav.tip?.let { (name, url) -> LinkPanel(name, url, { store.platform.openPage(url) }) { nav.tip = null; nav.closedSheet++ } }
            nav.link?.let { (name, url) -> LinkPanel(name, url) { nav.link = null; nav.closedSheet++ } }
            nav.spaceAsk?.let { changing -> SpaceBox(changing) { nav.spaceAsk = null; nav.closedSheet++ } }
            if (nav.stack.lastOrNull() !is Screen.Play) Elsewhere(store, nav, Modifier.align(Alignment.BottomCenter))
            if (nav.stack.lastOrNull() !is Screen.Play) Finished(store, Modifier.align(Alignment.BottomCenter))
            // New episodes since last time, once, on Home: after the update's notice, a support note and a sheet, and not over another card.
            val calm = store.entered && nav.stack.isEmpty() && nav.tab == Tab.Home && store.selfUpdate.offered == null && !store.card && store.noteDue == null && store.platform.own?.shown == null &&
                nav.sheet == null && nav.party == null && store.elsewhere == null && nav.saveTo == null && nav.tracking == null && nav.placesFor == null && nav.moveFor == null
            NewSince(store, nav, calm, Modifier.align(Alignment.BottomCenter))
            // Christmas: the looks of the season offered once, and the greeting on the 25th. Never on a TV.
            ChristmasCards(nav, calm, Modifier.align(Alignment.BottomCenter))
            // A television's clock on Home (Streamlah TV's is in its Home's own top line, TvHome), and its screensaver (not over a video, or music that plays).
            if (store.platform.isTv && !Lite.on && store.entered && store.prefs.tvClock && nav.stack.isEmpty() && nav.tab == Tab.Home && nav.sheet == null) TvClock(Modifier.align(Alignment.TopEnd).padding(top = 22.dp, end = 30.dp))
            if (store.platform.isTv && store.entered) Screensaver(nav.stack.lastOrNull() !is Screen.Play && nav.stack.lastOrNull() !is Screen.Trailers && !store.music.player.playing)
            Notice(store, Modifier.align(Alignment.BottomCenter))
            if (store.party.active) PartyToasts()
            // A frame just got: never over a video, nor while a profile is being chosen. Never on a TV, where it stood in the way of
            // what one came to watch: there it is on the profile's Frames, and a phone or computer tells of it.
            if (!store.platform.isTv && nav.stack.lastOrNull() !is Screen.Play && nav.stack.lastOrNull() !is Screen.Profiles && store.entered) NewFrameCard(nav)
            // The field typed in, along the top, where the keyboard leaves too little room to see it (a phone held sideways).
            if (!store.platform.isTv) TypingAboveBar()
            }
            // Issue 41: the opening animation, once as the app starts, over all of it while the app is made beneath (Opening.kt).
            if (Opening.due) OpeningScreen(store, nav)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Tabs(nav: Nav, wide: Boolean, kept: SaveableStateHolder) {
    val store = LocalStore.current
    val light = rememberAmbient {
        val t = if (nav.tab == Tab.Home || nav.tab == Tab.Explore) nav.lead else null
        val art = if (nav.stage) nav.art else t?.poster
        val spot = nav.spot && nav.tab == Tab.Home
        if (t != null && art != null) { val whole = wide && nav.stage && (if (spot) nav.spotWide else !nav.artGlows); Light(t, art, whole, centre = whole && !spot, start = whole && !spot && !store.platform.hasWindow && !store.platform.isTv) } else null
    }
    val rail = remember { Tab.entries.associateWith { FocusRequester() } }
    // The picture lies over the same column, so the way between them is spelled out.
    val me = remember { FocusRequester() }
    // Downloads live in the Library: a tab of their own no more.
    LaunchedEffect(nav.tab) { if (nav.tab == Tab.Downloads) nav.showDownloads() }
    // Music has nothing in Explore, Search and the Library (its own page has all three): none of them there, and none left open.
    nav.split = store.prefs.categories
    // Categories turned on or off: the categories closed, and Music's page from its tab now in its category (or Home, Music put away).
    val musicTab = store.prefs.musicTab
    LaunchedEffect(nav.split, musicTab) { if (!nav.split) nav.mediaOpen = false; if (nav.tab == Tab.Music && !musicTab) { nav.tab = Tab.Home; if (nav.split && Media.Music in store.prefs.mediaShown()) store.useMedia(Media.Music) } }
    val music = store.prefs.mediaNow == Media.Music
    val shownTabs = store.prefs.barTabs(store.platform.mobile)
    // Search and the Library only as Music is turned to: opened from it later (the downloads' bar, the profile), they stay, and Back leaves them.
    LaunchedEffect(music, nav.tab) {
        if (music && (nav.tab == Tab.Explore || !nav.inMusic && (nav.tab == Tab.Search || nav.tab == Tab.Library))) nav.tab = Tab.Home
        nav.inMusic = music
    }
    // A tab opened comes in as a wave; not the one there was, come back to from a page.
    val page = @Composable { tab: Tab -> Arrives(tab, { p -> p == null || p.on || !p.fresh }) { kept.SaveableStateProvider(tab.name) {
        when (tab) {
            Tab.Home -> if (store.prefs.mediaNow == Media.Music) MusicScreen(nav) else if (Lite.on) TvHome(nav) else CompositionLocalProvider(LocalStanding provides (store.prefs.mediaNow == Media.Audiobooks)) { HomeScreen(nav) }
            Tab.Explore -> ExploreScreen(nav)
            Tab.Music -> MusicScreen(nav)
            Tab.Search -> SearchScreen(nav)
            Tab.Browser -> BrowserScreen(nav)
            Tab.Library, Tab.Downloads -> LibraryAndDownloads(nav, kept)
            Tab.Settings -> SettingsScreen(nav)
        }
    } } }
    val content = @Composable { page(nav.tab) }
    // Streamlah TV draws its pages on a plain ground, never the glass's three glows or the ambient picture: on the projector every
    // frame drawn the whole window over again (Home 65 ms a frame with them, 38 without; the collections page 71 ms, 61 of it the TV's graphics).
    val lit = if (!Lite.on && (nav.tab == Tab.Home && store.prefs.mediaNow != Media.Music || nav.tab == Tab.Explore)) ambientLight(light) else null
    val root = if (Lite.on) Modifier.fillMaxSize().background(Ink.base) else if (lit != null) Modifier.fillMaxSize().drawBehind(lit) else Modifier.fillMaxSize().ground()
    // A phone on its side and a tablet: the phone's own bar, over a wide page.
    val below = LocalTabsBelow.current
    CompositionLocalProvider(LocalPageGround provides lit) { Box {
    // The page kept for what lies over it here: a glass dock, and the categories.
    val pages = rememberBehind()
    // The rail has the page beside it, and is drawn after it: part of the page, its glass was a flat tint that Blur and Bending did nothing to.
    val beside = if (wide && !below) rememberBehind(pages) else null
    if (wide && !below) Row(root.keptBehind(pages)) {
        // Clear of the side a phone on its side has its camera and rounded corner on: there, the dock was half under them, and hard to press.
        BoxWithConstraints(Modifier.then(if (beside != null) Modifier.zIndex(1f) else Modifier).fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))) {
        val low = maxHeight < 460.dp
        // Coming back to the rail lands on the tab that is open.
        // Below the profile's picture, however low the window: a phone on its side has room for little else.
        Column(Modifier.fillMaxHeight().width(76.dp).clearOfTop().padding(top = if (low) 54.dp else 76.dp, bottom = if (low) 4.dp else 0.dp).focusProperties { onEnter = { rail.getValue(nav.tab.takeIf { it in shownTabs } ?: Tab.Home).requestFocus() } }.focusGroup(), Arrangement.spacedBy(if (low) 2.dp else 12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            CompositionLocalProvider(LocalBehind provides beside) { RailDock(shownTabs, nav, low, { t -> Modifier.then(if (t == Tab.Home) Modifier.onGloballyPositioned { nav.mediaAt = it.positionInRoot().y } else Modifier).focusRequester(rail.getValue(t)).focusProperties { if (t == Tab.entries[0]) up = me; if (t == shownTabs.last() && MusicFocus.there) down = MusicFocus.play } }) { t -> if (t == Tab.Home) nav.homeButton() else { if (t == Tab.Search) nav.openSearch(store); nav.mediaOpen = false; if (t == Tab.Library && nav.tab == t) { nav.downloadsPart = false; nav.shelfOver = null }; nav.tab = t } } }
        }
        Box(Modifier.align(Alignment.TopCenter).clearOfTop().padding(top = if (low) 8.dp else 20.dp).focusProperties { canFocus = nav.tab != Tab.Settings }.focusRequester(me).focusProperties { down = rail.getValue(Tab.entries[0]) }.avatarSpot(nav.flight, false).pressable(8.dp) { if (nav.tab != Tab.Settings) nav.openProfile(store) }) { Avatar(store.profile, 40.dp, moving = store.cornerMoves, plain = store.plainCorner)
            if (store.christmasDressed) SantaHat(40.dp, Modifier.align(Alignment.TopStart).offset((-7).dp, (-8).dp))
            RequestDot(Modifier.align(Alignment.TopEnd)) }
        }
        Box(Modifier.weight(1f).fillMaxHeight().keptBehind(beside).focusRequester(MusicFocus.page).focusRestorer(nav.entry).focusGroup()) { content() }
    } else {
        // Over a wide page there is one bar, in the look of the one chosen: Classic or glass. It gets small as the page goes down, whichever it is.
        val dock = store.prefs.dock.let { if (!below) it else if (it == Dock.Classic) it else Dock.Adaptive }
        val folds = below || dock == Dock.Adaptive
        // Adaptive: small while the page goes down, whole again as it comes back or another tab opens.
        var small by remember { mutableStateOf(false) }
        LaunchedEffect(nav.tab, dock) { small = false }
        // Islands (a phone's Home): the source, the tabs folded and the profile; the page scrolled folds the tabs again.
        val islands = remember { Islands() }
        val islanding = islandsHere(store, nav, wide)
        // Coming back to Home: there with the tabs open, as the other tabs had them (nothing jumps), and folding from there.
        val lastTab = remember { arrayOf(nav.tab) }
        if (nav.tab != lastTab[0]) { lastTab[0] = nav.tab; islands.open = nav.tab == Tab.Home && dock == Dock.Islands }
        LaunchedEffect(nav.tab) { delay(220); islands.open = false }
        // Wheel: its tabs opened all at once fold again on another tab, the page scrolled, Back or a touch outside.
        val wheelBar = remember { Wheel() }
        val wheeling = wheelHere(store, wide)
        LaunchedEffect(nav.tab) { wheelBar.open = false }
        val follows = remember(dock) { object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (folds && kotlin.math.abs(consumed.y) > 1f) small = consumed.y < 0
                if (dock == Dock.Islands && kotlin.math.abs(consumed.y) > 1f && islands.open && !islands.tourOpened) islands.open = false
                if (dock == Dock.Wheel && kotlin.math.abs(consumed.y) > 1f && wheelBar.open) wheelBar.open = false
                return Offset.Zero
            }
        } }
        // Hiding: the tabs slide down out of the way as the page moves, either way, and rise again once it has stopped.
        val hides = !folds && store.prefs.dockHides
        val density = androidx.compose.ui.platform.LocalDensity.current
        val away = with(density) { 130.dp.toPx() } + androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density)
        var off by remember { mutableFloatStateOf(0f) }
        val settle = rememberCoroutineScope(); var going by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        var bound by remember { mutableFloatStateOf(0f) }
        var back by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        fun to(target: Float) {
            if (going?.isActive == true && bound == target) return
            bound = target; going?.cancel(); going = settle.launch { androidx.compose.animation.core.animate(off, target, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 500f)) { v, _ -> off = v } }
        }
        // Each move of the page keeps them away; a moment without one, a finger resting or a fling run out, brings them back.
        // A fling keeps them away until it ends, however slow or uneven its steps: a fast one, timed by its steps alone, let them up and down again on the way.
        var flinging by remember { mutableStateOf(false) }
        // An iPhone's fling slows for seconds, a pixel at a time, at the end: once it is slower than a slow drag it counts as stopped,
        // and what is left of it moves the page without keeping the tabs away (each step timed, so that uneven steps of a fast one don't).
        var tail by remember { mutableStateOf(false) }
        var stepAt by remember { mutableStateOf<kotlin.time.TimeSource.Monotonic.ValueTimeMark?>(null) }
        fun later(wait: Long) { back?.cancel(); back = settle.launch { kotlinx.coroutines.delay(wait); flinging = false; to(0f) } }
        fun moved() { to(away); later(if (flinging) 1500 else 450) }
        LaunchedEffect(nav.tab, dock, hides) { going?.cancel(); back?.cancel(); flinging = false; tail = false; off = 0f }
        val hiding = remember(hides, away) { object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // A finger on the page again: what it does counts, not the fling it stopped.
                if (source == NestedScrollSource.UserInput) { flinging = false; tail = false }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!hides || tail) return Offset.Zero
                val step = kotlin.math.abs(consumed.y)
                val now = kotlin.time.TimeSource.Monotonic.markNow()
                val ms = stepAt?.let { (now - it).inWholeMicroseconds / 1000f } ?: 0f
                stepAt = now
                if (flinging && ms in 4f..100f && step / ms / density.density < .25f) { flinging = false; tail = true; later(350); return Offset.Zero }
                if (step > (if (flinging) 0f else .5f)) moved()
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                tail = false; stepAt = null
                if (hides && available.y != 0f && bound == away) { flinging = true; later(1500) }
                return Velocity.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (flinging) { flinging = false; later(450) }
                tail = false
                return Velocity.Zero
            }
        } }
        // A mouse's wheel, or two fingers on a trackpad, read as they come: not every list passes those on as a finger's drag.
        val wheel = if (!folds && !hides) Modifier else Modifier.pointerInput(hides) { awaitPointerEventScope { while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) e.changes.firstOrNull()?.scrollDelta?.y?.takeIf { it != 0f }?.let { if (hides) moved() else small = it > 0f }
        } } }
        val still = store.light
        val sunk = Modifier.graphicsLayer { translationY = off }
        Box(root.nestedScroll(follows).nestedScroll(hiding).then(wheel).islandsWatch(islands, islanding).wheelWatch(wheelBar, wheeling)) {
            // What a glass dock is laid over.
            val behind = if (dock == Dock.Classic && !Ink.glass) null else pages
            // Another tab comes in from the side it lies on in the dock, the one left going the other way.
            androidx.compose.animation.AnimatedContent(nav.tab, Modifier.fillMaxSize().keptBehind(pages), contentKey = { if (it == Tab.Downloads) Tab.Library else it }, transitionSpec = {
                if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else {
                    val way = if (shownTabs.indexOf(if (targetState == Tab.Downloads) Tab.Library else targetState) >= shownTabs.indexOf(if (initialState == Tab.Downloads) Tab.Library else initialState)) 1 else -1
                    val move = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    val fade = androidx.compose.animation.core.tween<Float>(220)
                    (androidx.compose.animation.slideInHorizontally(move) { way * it / 5 } + androidx.compose.animation.fadeIn(fade)) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(move) { -way * it / 5 } + androidx.compose.animation.fadeOut(fade))
                }
            // Only the tab come to makes room for a keyboard: the one leaving isn't laid out again at each step of it rising.
            }) { t -> Box(Modifier.fillMaxSize().then(if (below) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)) else Modifier).then(if (t == nav.tab) Modifier.imePadding() else Modifier)) { page(t) } }
            // What scrolls under the tabs goes dark there; under glass, less, so the page shows through it. Not under liquid glass, which would have only the dark to show.
            if (behind == null) Box(Modifier.align(Alignment.BottomCenter).then(sunk).fillMaxWidth().height(if (below) 76.dp else 130.dp).background(Brush.verticalGradient(listOf(Ink.base.copy(alpha = 0f), Ink.base.copy(alpha = if (below) .6f else if (dock == Dock.Classic && !Ink.glass) .92f else .75f)))))
            // The first time with Islands: Home dimmed and the tips, under the bar.
            if (islanding) IslandsTourOver(islands)
            // A dock chosen in Settings rises in as the one before sinks away.
            CompositionLocalProvider(LocalBehind provides behind) { androidx.compose.animation.AnimatedContent(dock, Modifier.align(Alignment.BottomCenter).then(sunk).fillMaxWidth(), transitionSpec = {
                if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else (androidx.compose.animation.slideInVertically(spring(dampingRatio = .8f, stiffness = 400f)) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200, 80))) togetherWith
                    (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
            }) { d -> Box(Modifier.fillMaxWidth()) { if (d == Dock.Islands && islanding) IslandsBar(islands, shownTabs, nav) else if (d == Dock.Wheel) WheelBar(wheelBar, shownTabs, nav) else TabDock(d, small, shownTabs, nav) { small = false } } } }
        }
    }
    if (store.prefs.categories) CompositionLocalProvider(LocalBehind provides pages) { MediaSwitcher(nav, wide && !below) }
    FlyingAvatar(nav) }
    }
}

/** A phone's tabs: [Dock.Classic] solid until glass is on, the others frosted glass. */
@Composable
private fun BoxScope.TabDock(dock: Dock, small: Boolean, tabs: List<Tab>, nav: Nav, grow: () -> Unit) =
    TabsRow(dock, small, tabs, nav, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp), grow = grow)

/** The tabs in a row, the open one's light sliding to it: [TabDock]'s, and [Dock.Islands]' middle opened ([bare]: on the glass it lies in). */
@Composable
internal fun TabsRow(dock: Dock, small: Boolean, tabs: List<Tab>, nav: Nav, place: Modifier, bare: Boolean = false, grow: () -> Unit) {
    fun on(t: Tab) = nav.tab == t || t == Tab.Library && nav.tab == Tab.Downloads
    val store = LocalStore.current
    // The Library's tab pressed on a phone's Downloads, a page over its list: back to the list.
    fun go(t: Tab) { if (t == Tab.Home) nav.homeButton() else { if (t == Tab.Search) nav.openSearch(store); nav.mediaOpen = false; if (t == Tab.Library && nav.tab == t) { nav.downloadsPart = false; nav.shelfOver = null }; nav.tab = t } }
    val classic = dock == Dock.Classic
    val shape = RoundedCornerShape(30.dp)
    val named = dock == Dock.Expanded
    val open = tabs.firstOrNull { on(it) } ?: tabs[0]
    // Where each tab lies in the dock, for the glass under the open one to slide to.
    val spots = remember { mutableStateMapOf<Tab, Pair<Float, Float>>() }
    val x = remember { Animatable(0f) }; val w = remember { Animatable(0f) }; var placed by remember { mutableStateOf(false) }
    val still = LocalStore.current.light
    val spot = spots[open]
    // Liquid glass: a finger along the tabs takes the drop with it, and the tab it is let go on opens.
    val flows = liquidMoves() && !bare && !small && tabs.size > 1; val moves = rememberCoroutineScope()
    var finger by remember { mutableStateOf<Float?>(null) }; val near = finger?.let { tabNear(spots, it) }
    fun aim(at: Float): Pair<Float, Float>? { val s = spots[tabNear(spots, at) ?: return null] ?: return null; val first = spots.values.minOf { it.first }; val end = spots.values.maxOf { it.first + it.second }; return (at - s.second / 2).coerceIn(first, (end - s.second).coerceAtLeast(first)) to s.second }
    val goNow by rememberUpdatedState { t: Tab -> go(t) }; val openNow by rememberUpdatedState(open)
    val follow = if (!flows) Modifier else Modifier.pointerInput(store.prefs.categories) {
        val soft = spring<Float>(dampingRatio = .8f, stiffness = 900f)
        fun to(p: Pair<Float, Float>) { moves.launch { x.animateTo(p.first, soft) }; moves.launch { w.animateTo(p.second, soft) } }
        slidesAlong({ at -> store.prefs.categories && tabNear(spots, at) == Tab.Home }, { at -> finger = at; aim(at)?.let(::to) }) { done ->
            val t = finger?.let { tabNear(spots, it) }; finger = null
            if (done && t != null && t != openNow) goNow(t) else spots[openNow]?.let(::to)
        }
    }
    LaunchedEffect(spot) {
        val (to, width) = spot ?: return@LaunchedEffect
        if (!placed || still) { x.snapTo(to); w.snapTo(width); placed = true }
        else { val go = spring<Float>(dampingRatio = .72f, stiffness = 380f); launch { x.animateTo(to, go) }; w.animateTo(width, go) }
    }
    val l = Ink.light
    // Home on Shorts: Swipe after Home, a tab like the others; beside the open tab where they are small.
    val swiping = swipeShown(store, nav)
    Row(
        place.then(if (bare) Modifier else Modifier.padding(horizontal = 16.dp)).testTag("tabs").then(if (named) Modifier.widthIn(max = 520.dp).fillMaxWidth() else Modifier).animateContentSize().then(if (bare) Modifier else if (classic && !Ink.glass) Modifier.background(Ink.panel, shape).snowCap(store.christmasDressed) else Modifier.glassy(shape).snowCap(store.christmasDressed).then(if (flows) Modifier.fingerLit(shape) else Modifier)).padding(6.dp).then(follow)
            .drawBehind {
            // Flowing: drawn out towards where it goes.
            val d = if (flows) dropOf(x.value, w.value, finger?.let { aim(it)?.first } ?: spot?.first ?: x.value, size.height) else androidx.compose.ui.geometry.Rect(x.value, 0f, x.value + w.value, size.height); val r = CornerRadius(minOf(d.width, d.height) / 2)
            if (placed && classic) drawRoundRect(Ink.pandan, d.topLeft, d.size, r)
            else if (placed) {
                drawRoundRect(Color.White.copy(alpha = if (l) .6f else .15f), d.topLeft, d.size, r)
                drawRoundRect(Color.White.copy(alpha = if (l) .9f else .22f), d.topLeft, d.size, r, Stroke(1.dp.toPx()))
            } },
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        val swipe = Modifier.mediaSwipe()
        val at = { t: Tab -> Modifier.onPlaced { c -> spots[t] = c.positionInParent().x to c.size.width.toFloat() }.then(if (t == Tab.Home) swipe else Modifier) }
        val held = { t: Tab -> if (t == Tab.Home) ({ nav.homeButton(held = true) }) else null }
        // 48 dp each where they fit; on a narrow phone with every tab and Swipe, all a little narrower alike, not the last one alone (issue 58).
        val fit = Modifier.weight(1f, fill = named)
        // Small: the tab that is open, and a touch brings the rest back.
        if (classic && small) RailItem(open, true, at(open), pill = !placed, onLong = held(open)) { grow() }
        else if (classic) for (t in tabs) { RailItem(t, near?.let { it == t } ?: on(t), at(t).then(fit), pill = !placed, onLong = held(t)) { go(t) }; if (swiping && t == Tab.Home) SwipeKey(nav, false, fit) }
        // Small, one button only (the owner): Swipe is back with the rest once it grows.
        else if (dock == Dock.Adaptive && small) GlassTab(open, true, false, at(open), held(open)) { grow() }
        else for (t in tabs) { GlassTab(t, near?.let { it == t } ?: on(t), named, at(t).then(fit), held(t)) { go(t) }; if (swiping && t == Tab.Home) SwipeKey(nav, named, fit) }
    }
}

/** A tab on glass: the open one in the colour, and one under a finger gives a little, lit. */
@Composable
private fun GlassTab(t: Tab, on: Boolean, named: Boolean, modifier: Modifier, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val k by animateFloatAsState(if (pressed) .88f else 1f, spring(dampingRatio = .55f, stiffness = 700f))
    val ink = if (on) Ink.pandan else Ink.ivory
    val round = RoundedCornerShape(if (named) 22.dp else 24.dp)
    Box(
        modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); pressed = true; waitForUpOrCancellation(PointerEventPass.Initial); pressed = false } }
            .pressable(if (named) 22.dp else 24.dp, onLong = onLong, onClick = onClick).then(if (named) Modifier.height(54.dp) else Modifier.size(48.dp))
            .background(if (pressed && !on) Color.White.copy(alpha = if (Ink.light) .35f else .1f) else Color.Transparent, round)
            .graphicsLayer { scaleX = k; scaleY = k },
        Alignment.Center,
    ) {
        if (named) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TabIcon(t, 20.dp, ink)
            Txt(tabLabel(t), LocalType.current.small.copy(color = ink, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
        } else TabIcon(t, 22.dp, ink)
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp).size(7.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape))
    }
}

/** A wide window's tabs, in a frosted column of their own: the open one's light slides to it, and one under the mouse lights a little and lifts. */
@Composable
private fun RailDock(tabs: List<Tab>, nav: Nav, low: Boolean, at: (Tab) -> Modifier, go: (Tab) -> Unit) {
    fun on(t: Tab) = nav.tab == t || t == Tab.Library && nav.tab == Tab.Downloads
    val open = tabs.firstOrNull { on(it) }
    val still = LocalStore.current.light
    val spots = remember { mutableStateMapOf<Tab, Pair<Float, Float>>() }
    val y = remember { Animatable(0f) }; val h = remember { Animatable(0f) }; var placed by remember { mutableStateOf(false) }
    val spot = open?.let { spots[it] }
    LaunchedEffect(spot) {
        val (to, tall) = spot ?: return@LaunchedEffect
        if (!placed || still) { y.snapTo(to); h.snapTo(tall); placed = true }
        else { val move = spring<Float>(dampingRatio = .72f, stiffness = 380f); launch { y.animateTo(to, move) }; h.animateTo(tall, move) }
    }
    val shape = RoundedCornerShape(30.dp)
    val l = Ink.light
    Column(
        (if (Ink.glass) Modifier.glassy(shape) else Modifier.background(Ink.panel, shape).border(1.dp, Color.White.copy(alpha = if (l) .7f else .07f), shape))
            .snowCap(LocalStore.current.christmasDressed)
            .padding(if (low) 4.dp else 6.dp)
            .drawBehind { if (placed && open != null) drawRoundRect(Ink.pandan, Offset(0f, y.value), Size(size.width, h.value), CornerRadius(minOf(size.width, h.value) / 2)) },
        Arrangement.spacedBy(if (low) 2.dp else 6.dp), Alignment.CenterHorizontally,
    ) {
        val swiping = swipeShown(LocalStore.current, nav)
        for (t in tabs) {
            RailTab(t, on(t), at(t).onPlaced { c -> spots[t] = c.positionInParent().y to c.size.height.toFloat() }, lit = placed, onLong = if (t == Tab.Home) ({ nav.homeButton(held = true) }) else null) { go(t) }
            // Home on Shorts: Swipe after it, in the accent (a rail has no middle to rise from).
            if (swiping && t == Tab.Home) SwipeRailKey(nav)
        }
    }
}

/** Swipe's button in a phone's tabs ([TabDock]): a tab like the others, after Home, never lit (it opens the feed rather than being a place). */
@Composable
private fun SwipeKey(nav: Nav, named: Boolean, modifier: Modifier) {
    val store = LocalStore.current
    Box(modifier.pressable(if (named) 22.dp else 24.dp) { startSwipe(store, nav) }.then(if (named) Modifier.height(54.dp) else Modifier.size(48.dp))
        .semantics { contentDescription = tr("Swipe") }, Alignment.Center) {
        if (nav.swipeStarting) Busy(width = 22.dp, blob = 10.dp)
        else if (named) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(swipeIcon, 20.dp, Ink.ivory)
            Txt(tr("Swipe"), LocalType.current.small.copy(color = Ink.ivory, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
        } else Icon(swipeIcon, 22.dp, Ink.ivory)
    }
}

/** Swipe's button in a wide window's rail ([RailDock]): ringed in the accent (the open tab is filled with it), its name beside it under the mouse. */
@Composable
private fun SwipeRailKey(nav: Nav) {
    val store = LocalStore.current
    var over by remember { mutableStateOf(false) }
    Box(
        Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) {
            androidx.compose.ui.input.pointer.PointerEventType.Enter -> if (e.changes.any { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) over = true
            androidx.compose.ui.input.pointer.PointerEventType.Exit -> over = false
        } } } }.pressable(24.dp, ring = Ink.ivory, inside = RoundedCornerShape(24.dp), hoverRing = false) { startSwipe(store, nav) }.size(48.dp).border(2.dp, Ink.pandan, androidx.compose.foundation.shape.CircleShape).semantics { contentDescription = tr("Swipe") },
        Alignment.Center,
    ) {
        if (nav.swipeStarting) Busy(width = 26.dp, blob = 12.dp) else Icon(swipeIcon, 22.dp, Ink.pandan)
        RailName(tr("Swipe"), over, store.light)
    }
}

/** A tab of [RailDock]: under the mouse a soft light comes up behind it and the icon lifts; the open one's light is the dock's. */
@Composable
private fun RailTab(t: Tab, on: Boolean, modifier: Modifier, lit: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val still = LocalStore.current.light
    val ease = androidx.compose.animation.core.tween<Float>(if (still) 0 else 160)
    val glow by animateFloatAsState(if (over && !on) 1f else 0f, ease)
    val lift by animateFloatAsState(if (over && !still) 1f else 0f, spring(dampingRatio = .55f, stiffness = 600f))
    val ink by androidx.compose.animation.animateColorAsState(if (on) Ink.on else if (over) Ink.ivory else Ink.ivory.copy(alpha = .72f), androidx.compose.animation.core.tween(if (still) 0 else 200))
    val round = RoundedCornerShape(24.dp)
    Box(
        modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) {
            androidx.compose.ui.input.pointer.PointerEventType.Enter -> if (e.changes.any { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) over = true
            androidx.compose.ui.input.pointer.PointerEventType.Exit -> over = false
        } } } }
            // The ring a key or remote puts on it lies inside, clear of the dock's edge; on the open one, in the colour of its icon. The mouse has the light instead.
            .pressable(24.dp, ring = if (on) Ink.on else Ink.pandan, inside = round, hoverRing = false, onLong = onLong, onClick = onClick).size(48.dp)
            .drawBehind {
                if (on && !lit) drawRoundRect(Ink.pandan, cornerRadius = CornerRadius(size.minDimension / 2))
                if (glow > 0f) drawRoundRect((if (Ink.light) Ink.ivory.copy(alpha = glow * .07f) else Color.White.copy(alpha = glow * .1f)), cornerRadius = CornerRadius(size.minDimension / 2))
            },
        Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { val s = 1f + lift * .1f; scaleX = s; scaleY = s; translationY = -lift * 1.5f.dp.toPx() }) { TabIcon(t, 22.dp, ink) }
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp).background(if (on) Ink.on else Ink.pandan, androidx.compose.foundation.shape.CircleShape))
        RailName(tabLabel(t), over, still)
    }
}

/** The name of a tab of [RailDock] under the mouse, beside the dock on the page's side: it comes in from the dock and fades away. */
@Composable
private fun RailName(name: String, shown: Boolean, still: Boolean) {
    val seen = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    seen.targetState = shown
    if (!seen.currentState && !seen.targetState) return
    // Clear of the dock's edge, level with the tab; on the other side where words go from the right.
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }; val slide = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.roundToPx() }
    val place = remember(gap) { object : androidx.compose.ui.window.PopupPositionProvider {
        override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) anchorBounds.left - gap - popupContentSize.width else anchorBounds.right + gap
            return androidx.compose.ui.unit.IntOffset(x, anchorBounds.center.y - popupContentSize.height / 2)
        }
    } }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    androidx.compose.ui.window.Popup(popupPositionProvider = place, properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
        val time = if (still) 0 else 140
        androidx.compose.animation.AnimatedVisibility(seen,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(time)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(if (still) 0 else 180, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { (if (rtl) 1 else -1) * slide },
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (still) 0 else 100))) {
            Txt(name, LocalType.current.label.copy(color = Ink.base), Modifier.background(Ink.ivory, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp), maxLines = 1)
        }
    }
}

internal fun tabIcon(t: Tab) = when (t) { Tab.Home -> Icons.home; Tab.Explore -> Icons.compass; Tab.Music -> MusicIcons.note; Tab.Search -> Icons.search; Tab.Browser -> Icons.globe; Tab.Library -> Icons.library; Tab.Downloads -> Icons.download; Tab.Settings -> Icons.settings }

@Composable
private fun RailItem(t: Tab, on: Boolean, modifier: Modifier = Modifier, pill: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    // Without its own light (the Classic dock slides one under it), the icon's colour turns as that light arrives.
    val ink by androidx.compose.animation.animateColorAsState(if (on) Ink.on else Ink.ivory, androidx.compose.animation.core.tween(if (pill) 0 else 220))
    Box(
        modifier.pressable(24.dp, onLong = onLong, onClick = onClick).size(48.dp).background(if (on && pill) Ink.pandan else Color.Transparent, RoundedCornerShape(24.dp)),
        Alignment.Center,
    ) {
        TabIcon(t, 22.dp, ink)
        // Downloads are in the Library: one going is shown on it.
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp).background(if (on) Ink.on else Ink.pandan, androidx.compose.foundation.shape.CircleShape))
    }
}

/** The Library: My list, or the downloads, the one open kept in [nav] so a video played from it comes back to it. */
@Composable
internal fun LibraryAndDownloads(nav: Nav, kept: androidx.compose.runtime.saveable.SaveableStateHolder) {
    if (LocalWide.current) LibraryWide(nav, kept) else LibraryPhone(nav, kept)
}

@Composable
private fun Notice(store: Store, modifier: Modifier) {
    val text = store.notice ?: return
    LaunchedEffect(text) { delay(if (text.length > 60) 8000 else 3500); store.notice = null }
    // Swiped sideways or down, it goes at once.
    val tap = store.noticeTap?.takeIf { it.first == text }?.second
    if (tap != null && !store.entered) return // A friend's, not at Who's watching: the next profile may not be theirs.
    // Over the tabs on a phone, wherever its own bar at the bottom puts them; just above the keyboard while one is open, as what was typed is answered.
    val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    Row((if (typing) modifier.imePadding().padding(bottom = 12.dp) else modifier.navigationBarsPadding().padding(bottom = 84.dp)).padding(horizontal = 16.dp).widthIn(max = 520.dp).swipeAway(text) { if (store.notice == text) store.notice = null }.then(if (tap != null) Modifier.pressable(22.dp) { store.notice = null; tap() } else Modifier).background(Ink.ivory, RoundedCornerShape(22.dp)).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        // Something still being done (an install) waits with the blob, as everywhere.
        if (text == store.doing) Busy(on = Ink.base, width = 20.dp, blob = 20.dp)
        // A friend's: who, and the way to them.
        if (tap != null) Icon(store.noticeIcon ?: Icons.people, 18.dp, Ink.base)
        Txt(text, LocalType.current.label.copy(color = Ink.base), maxLines = 2)
        if (tap != null) Icon(Icons.forward, 14.dp, Ink.base.copy(alpha = .6f))
    }
}

/**
 * What was just watched waits in another category: a slim pill over the bar says which (its icon, "Continues in Anime"), and a tap
 * goes there. It slides up from below, and after a while slides back down; swiped down or sideways, it goes at once. It takes no
 * focus. Nothing of a poster, a big button or a close: the card those made looked like an ad (a tester), its words cut off by a long name.
 */
@Composable
internal fun Elsewhere(store: Store, nav: Nav, modifier: Modifier) {
    val now = store.elsewhere
    // What it said is kept as it slides away.
    var shown by remember { mutableStateOf(now) }
    if (now != null) shown = now
    LaunchedEffect(now?.first?.title?.key) { if (now != null) { delay(7000); if (store.elsewhere === now) store.elsewhere = null } }
    val moves = !store.light; val ease = androidx.compose.animation.core.FastOutSlowInEasing
    androidx.compose.animation.AnimatedVisibility(now != null, modifier,
        enter = if (moves) androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(320, easing = ease)) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) else androidx.compose.animation.EnterTransition.None,
        exit = if (moves) androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(300, easing = ease)) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260)) else androidx.compose.animation.ExitTransition.None) {
        val (p, m) = shown ?: return@AnimatedVisibility
        // Its room below is part of it, so sliding down takes it out of sight.
        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
            Row(Modifier.widthIn(max = 420.dp).swipeAway(p.title.key) { if (store.elsewhere?.first?.title?.key == p.title.key) store.elsewhere = null }
                .pressable(22.dp) { nav.goTo(store, m, p.title) }.background(Ink.ivory, RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(m.icon, 18.dp, Ink.base)
                Txt(tr("Continues in {1}", m.label), LocalType.current.label.copy(color = Ink.base), Modifier.weight(1f, fill = false), maxLines = 2)
                Icon(Icons.forward, 14.dp, Ink.base.copy(alpha = .6f))
            }
        }
    }
}

/** A title just finished in the player gone into Completed, and out of Keep watching: Undo puts it back. Over the bar, a while. */
@Composable
internal fun Finished(store: Store, modifier: Modifier) {
    val f = store.finishedNote ?: return
    val type = LocalType.current
    LaunchedEffect(f) { delay(9000); if (store.finishedNote === f) store.finishedNote = null }
    Row(modifier.padding(start = 16.dp, end = 16.dp, bottom = 96.dp).widthIn(max = 460.dp).fillMaxWidth().swipeAway(f) { if (store.finishedNote === f) store.finishedNote = null }.smokeGlass(RoundedCornerShape(20.dp), Color(0xF71E2027), CARD_VEIL, Color.White.copy(alpha = .16f)).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.check, 17.dp, Ink.on) }
        Column(Modifier.weight(1f)) {
            Txt(tr("{1} is in Completed", f.title.name), type.label.copy(color = Color(0xFFF5F1E8)), maxLines = 3)
            if (store.progress(f.title) == null) Txt(tr("It left Keep watching"), type.small.copy(color = Color(0xFFA4A59F)), maxLines = 1)
        }
        Box(Modifier.pressable(18.dp) { store.undoFinish(f) }.background(Ink.raised, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Txt(tr("Undo"), type.label.copy(color = Ink.pandan), maxLines = 1)
        }
        Box(Modifier.pressable(16.dp) { store.finishedNote = null }.size(32.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Color(0xFFA4A59F)) }
    }
}

/** Who's watching, then the app, as [content] draws each: faded one into the other where things move, at once where they don't. */
@Composable
private fun Entering(entered: Boolean, moves: Boolean, content: @Composable (Boolean) -> Unit) {
    if (!moves) return content(entered)
    androidx.compose.animation.AnimatedContent(entered, Modifier.fillMaxSize().ground(), transitionSpec = {
        val ease = androidx.compose.animation.core.FastOutSlowInEasing
        (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(320, 80, ease)) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(420, 80, ease), .96f)) togetherWith
            (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(260), 1.02f))
    }, label = "entering") { content(it) }
}

/** The app's own keys, from anywhere: the window's way to them where nothing has the focus (Main.kt). */
object AppKeys { var take: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null }

/** Cmd or Ctrl with L: a private space locked at once; with R: Home or Explore asked for again. */
private fun appShortcut(store: Store, nav: Nav, k: androidx.compose.ui.input.key.KeyEvent): Boolean {
    // The Browser in front: its keys first, as Chrome's (⌘T, ⌘W, ⌘L…), wherever the app's keyboard is (nothing focused too, or the
    // address being typed in); in a private space ⌘L locks it here too ([BrowserKeys.space]), F6 being the address then.
    if (k.type == KeyEventType.KeyDown && nav.sheet == null && (nav.visiting != null || nav.stack.lastOrNull().let { it == Screen.Browse || it is Screen.Site }))
        pressOf(k, store.platform)?.let { if (BrowserKeys.press(it)) return true }
    if (k.type != KeyEventType.KeyDown || !(k.isMetaPressed || k.isCtrlPressed)) return false
    if (k.key == Key.L && store.space != null) { leaveSpace(store, nav); return true }
    if (k.key == Key.R && nav.stack.isEmpty() && store.entered) return when (nav.tab) {
        Tab.Home -> { store.showHome(); true }
        Tab.Explore -> { store.explore.again(); true }
        else -> false
    }
    return false
}

package com.streamlah

import androidx.compose.animation.core.*
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600
    fun two(v: Long) = v.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(s / 60 % 60)}:${two(s % 60)}" else "${s / 60}:${two(s % 60)}"
}

/** Where a video is and how long it is, "0:11  /  2:00:58", or how much is [left], "0:11  /  −2:00:47": whole seconds of each, so that the two always make the length. */
fun playTime(at: Long, all: Long, left: Boolean): String =
    clock(at) + "  /  " + if (left && all > 0) "−" + clock((all / 1000 - at.coerceAtLeast(0) / 1000) * 1000) else clock(all)

/** The controls' time, a button: pressed, the length becomes the time left, and back again, kept for the next video. As high as the buttons beside it, so a finger finds it; [within] is what is drawn round its words. */
@Composable
private fun PlayTime(p: Player, at: () -> Long, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, within: Modifier = Modifier) {
    val store = LocalStore.current
    if (LocalChoosing.current.early != null) return Box(modifier.faint(null).heightIn(min = 40.dp), Alignment.Center) { Txt("–:––  /  –:––", style, within, maxLines = 1) }
    Box(modifier.pressable(14.dp) { store.setPrefs { it.copy(turning = it.turning.copy(timeLeft = !it.turning.timeLeft)) } }.heightIn(min = 40.dp), Alignment.Center) {
        Txt(playTime(at(), p.durationMs, store.prefs.turning.timeLeft), style, within, maxLines = 1)
    }
}

/** When it will be over ([endsAt]), at the end of the line of time: words alone, nothing for a remote to stop at. */
@Composable
private fun EndsAt(p: Player, at: () -> Long, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, within: Modifier = Modifier) {
    endsAt(p.durationMs, p.speed, at)?.let { Txt(it, style, modifier.then(within), maxLines = 1) }
}

/** An episode waiting in [player], one not playing: its streams, best first, and the one it has open. */
internal class Readied(val data: String, val player: Player, val streams: Streams, val at: Int = 0)

/** The page's player: Swipe's first title readied on Home ([WarmSwipe]), already on its first picture, where it opens on it; else its own. */
@Composable
private fun rememberFirstPlayer(store: Store, s: Screen.Play): Player {
    val warm = remember { takeSwipeWarm(store, s) }
    return if (warm != null) store.platform.rememberGiven(warm.player) else store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software)
}

/** The episode the player readied on Home holds, taken up as one readied aside is ([takeSwipeWarm]). */
private fun readiedOnHome(store: Store, first: Player): Readied? = store.swipeTaken?.takeIf { it.player === first }?.let { w -> store.swipeTaken = null; Readied(w.data, w.player, w.streams!!, w.at) }

/** On a remote: left and right seek, OK pauses (or takes the skip that is offered), down goes to the buttons. */
/**
 * At the person's speed from the start, and on to the next episodes; a watch party plays at 1. Live TV, and a stream that turns out to be
 * live (a match as it is played, from a source of sports), at 1x: faster, it ran into the live edge and waited there, over and over
 * (Discord, "Make Live TV/sources play automatically at 1x"). Made faster by hand after, it stays so
 * until it has caught up with what is being sent ([atLiveEdge]) and then goes on at 1x, as YouTube does (Discord, Neko: it stalled every few seconds).
 */
@Composable
internal fun StartSpeed(store: Store, player: Player, title: Title) {
    LaunchedEffect(player) { val v = store.startSpeed(title); if (v != 1f && !store.party.active) player.changeSpeed(v) }
    LaunchedEffect(player) { snapshotFlow { player.live }.collect { if (it && player.speed != 1f) player.changeSpeed(1f) } }
    LaunchedEffect(player) { snapshotFlow { player.speed > 1f && player.atLiveEdge(title) }.collect { if (it) player.changeSpeed(1f) } }
}

@Composable
fun PlayerScreen(s: Screen.Play, nav: Nav, /** Made small inside the app ([PlayerLayer]): how it is moved about there. */ moves: MiniMoves? = null) {
    val store = LocalStore.current; val type = LocalType.current
    // Small in a corner while the pages are browsed: the video alone, its own few keys over it (MiniKeys), the screen and the keys the pages'.
    val mini = moves != null
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current // A hold felt, as a held poster is (combinedClickable buzzes its own).
    val first = rememberFirstPlayer(store, s)
    // This device's player, or a TV's while the video is cast there.
    val player = remember(first) { CastAware(first) }
    // A short drama told in tall episodes has two more players, made once they are needed: the next episode waits in one, paused on its
    // first picture and loading on, and the one just left in another, so a swipe either way draws the very video in and it plays at once,
    // as such apps do. They change places as it goes.
    var morePlayers by remember { mutableStateOf(false) }
    val second = if (morePlayers) store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software) else null
    val third = if (morePlayers) store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software) else null
    val pool = listOfNotNull(first, second, third)
    // Read when a finger lets go or an episode ends, by what was set up when the page opened: as it is now.
    val poolNow by rememberUpdatedState(pool)
    // Gone to by a swipe or by itself in a tall short drama: it opens on black with the dots alone, as such videos do, not on the cover and the streams being tried.
    var flipped by remember { mutableStateOf(s.feed != null) }
    SideEffect { store.platform.lead(player.local) }
    /** The next episode and the one before, each in a player of its own. */
    var waiting by remember { mutableStateOf<List<Readied>>(emptyList()) }
    /** Ended in a tall short drama: the next is drawn up as a swipe would, each time this goes up. */
    var slideOn by remember { mutableIntStateOf(0) }
    /** The episode taken over from the player aside, for its streams not to be asked for again. */
    var adopted by remember { mutableStateOf(readiedOnHome(store, first)) }
    val caster = store.platform.caster
    StartSpeed(store, player, s.title)
    val index = s.index
    val episode = s.episodes[index]
    // Swipe's feed (Shorts): the title of each of its episodes is another; its streams found already. A short drama opened as any
    // title is (Keep watching, a row on Home) has Swipe's player too, as if gone into from the feed ([Feed.solo]).
    val feed = s.feed ?: remember(s) { if (store.playsShort(s.title)) Feed(store, false, solo = true) else null }
    val v = remember { PlayerVars(s, store, feed, nav, player) }
    fun titleOf(i: Int) = feed?.takeIf { !it.inside }?.titleAt(i) ?: s.title
    suspend fun streamsOf(t: Title, data: String) = feed?.streamsFor(t, data) ?: store.streams(t, data)
    /** In Keep watching, and told to the trackers: not a title of the feed only swiped past ([Feed.keeps]). */
    fun keeps() = !s.preview && (feed?.keeps(s.title) ?: true)
    /** Swipe's controls hidden, it stays so from title to title. On a phone or tablet only its buttons are (Back, the line of time and the bar stay, a tap pauses): its Hide beside the bar brings them back. Else the video alone, until a tap (or a key) brings them back; so there too where the person has everything hidden, and that tap pauses as well ([PlayerVars.alone]). */
    var bare by v::bare
    /** A remote's focus in Swipe's buttons (Left from the video takes it there): its arrows move it among them, Back gives it back to the video. */
    var feedFocus by v::feedFocus
    val feedFirst = remember { FocusRequester() }
    var toFeedKeys by v::toFeedKeys
    /** In the feed, the title playing's next episode (its 2): left to play on, it is gone into, and plays from a player of its own. */
    fun feedTwo(): Episode? = feed?.takeIf { !it.inside }?.lineOf(s.title)?.let { l -> l.getOrNull(l.indexOfFirst { it.data == s.episodes[s.index].data } + 1) }
    if (feed != null) {
        // What it finds joins the feed while it is gone through; ready a few ahead of where it is.
        LaunchedEffect(feed) { snapshotFlow { feed.items.size }.collect { if (!feed.inside && it > s.episodes.size) s.episodes = feed.episodes() } }
        LaunchedEffect(feed, s.index, feed.inside) { feed.fill(if (feed.inside) feed.from else s.index) }
        DisposableEffect(feed) { onDispose { feed.stop() } }
    }
    // Its subtitles translated before, kept on this device: among its own as it opens (and chosen as any other is).
    var keptHere by v::keptHere
    LaunchedEffect(episode.data) {
        keptHere = emptyList()
        keptHere = try { keptFor(store.platform, episode.data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
            .map { (k, text) -> Subtitle("${k.lang} (${tr("Translated")})", store.platform.keep("translated-${k.to}.${k.form}", text.encodeToByteArray()), emptyMap(), k.form) }
        // Opened before it was read (Continue watching can be that quick): it joins what plays as any that comes late does ([LateSubtitles]).
    }
    var streams by v::streams
    /** What each stream's server said when asked for its first bytes, by its place in [streams] (asked as they come, below). */
    val reach = remember(streams) { mutableStateMapOf<Int, Reach>() }
    /** [reach] as it is now, for what was started before the streams came (a failure, heard all along). */
    val reachNow by rememberUpdatedState(reach)
    var pick by v::pick
    var error by v::error
    /** A server the streams that failed need, which this network blocks by name ([blockedByName]): said under [error]. */
    var blocked by v::blocked
    /** What a server sent in place of a failed stream's playlist ([refusedBy]): said under [error], where no server is [blocked]. */
    var refused by v::refused
    var controls by v::controls
    var touched by v::touched
    var panel by v::panel
    var quick by v::quick
    val menu = panel != null || quick != null
    // Swipe: a title gone into has its episodes in a sheet from below (a panel at the right on a wide screen), the video playing on beside it.
    val epSheet = remember { EpisodeSheet() }
    // Opens where it was left.
    var lastPanel by v::lastPanel
    val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    var inBar by v::inBar
    val bar = remember { FocusRequester() }
    // The bar's button that opened the panel (Subtitles, Audio…), for a remote to be on it again as the panel closes.
    val openers = remember { Openers() }
    var openedFrom by v::openedFrom
    val prefs = store.prefs
    // Another app to play in: Live TV's own choice for a channel (issue 21).
    val liveChannel = s.title.source == LIVE || s.title.type == "Live"
    val otherApp = prefs.playerFor(liveChannel)
    var delayMs by v::delayMs
    var details by v::details
    // Another title of the feed: its own details (found already, as it was readied).
    Own {
    if (feed != null) LaunchedEffect(s.title.key) {
        details = store.known(s.title)
        if (details == null) details = try { store.details(s.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
    // Its episodes' scores and what each is about (IMDb's), for the pause and the Episodes panel.
    LaunchedEffect(s.title.key, details) { store.findEpisodeScores(s.title, details, details?.episodes?.takeIf { it.isNotEmpty() } ?: s.episodes) }
    LaunchedEffect(s.title.key, details) { store.findFiller(s.title, details, details?.episodes?.takeIf { it.isNotEmpty() } ?: s.episodes) }
    }
    var found by v::found
    var skipped by v::skipped
    var noNext by v::noNext
    var hint by v::hint
    // The light or the sound as it changes: a bar at the top (LevelBar), not words.
    val level = remember { LevelShown() }
    // The picture made larger by hand, for as long as the player is open; another Picture chosen puts it back.
    var zoom by v::zoom
    var zoomedFit by v::zoomedFit
    if (zoomedFit != store.prefs.fit) { zoomedFit = store.prefs.fit; zoom = Zoom() }
    fun zoomTo(z: Zoom) { zoom = z; hint = tr("Zoom {1}%", z.percent) }
    // A choice made here stands until the next episode; what is kept speaks for the others.
    var chosenSubtitle by v::chosenSubtitle
    var chosenAudio by v::chosenAudio
    val root = remember { FocusRequester() }

    // Not opened from its page (a download, a link): its details are asked for quietly, for the pause's story, rating and logo.
    Own {
    if (!s.partial && details == null) LaunchedEffect(Unit) {
        details = try { store.details(s.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return@LaunchedEffect }
    }
    // From Keep watching: it plays first, and finds its place among the episodes meanwhile.
    // A source that fails once (a timeout, its check) is asked again a few times: without its episodes there is no next one to go on to.
    if (s.partial) LaunchedEffect(Unit) {
        v.findPlace(s)
    }
    // Its episodes' pictures, for the list of them, where TMDB has them.
    LaunchedEffect(s.episodes, details, s.index) { if (s.episodes.size > 1) store.findLooks(s.title, details, s.episodes, s.episodes.subList((s.index - 10).coerceAtLeast(0), (s.index + 30).coerceAtMost(s.episodes.size))) }
    }
    val weak = store.platform.lowMemory
    // Asked once: a connection that changes mid-film doesn't change the film.
    val set = remember(prefs.quality, prefs.mobileQuality) { if (prefs.mobileQuality >= 0 && store.platform.metered) prefs.mobileQuality else prefs.quality }
    /** The quality chosen in the player (Quality → 1080p): it stands for the next episodes, until Auto. */
    var want by v::want
    val asked = want ?: set
    /** A quality being tried (Quality → 4K): its streams in turn, each given a short while; none playing, back to what played before. */
    var trying by v::trying
    /** That quality's stream, shown, until its own sizes are known: one smaller than it said gives way to the next that says it, else is said not to be had. */
    var proving by v::proving
    /**
     * What each stream really is, by its address, once it has shown: the best of its own sizes. A server's name may say more than
     * its stream has (MultiStream's "Movy - Boise (Multi/4K)", a playlist of 1080p at most): the list and its qualities go by what it is.
     */
    val sized = remember { mutableStateMapOf<String, Int>() }
    fun seen(l: Streams): Streams = if (sized.isEmpty()) l else l.copy(links = l.links.map { s -> sized[s.url]?.takeIf { it != s.quality }?.let { s.copy(quality = it) } ?: s })
    /** What is said over the picture while a quality is switched to, or what played before comes back: in place of the page a video opens with. */
    var quietly by v::quietly
    /** A stream picked while another played, until it shows: what to go back to should it not. */
    var switched by v::switched
    /** The watch party host's link, played here in place of this device's own: never kept as this device's pick, nor judged. */
    var lent by v::lent
    /** Streams given up on for their slowness, not their failure (a slow server that plays after half a minute); those tried again with all the time they need. */
    val slow = remember { mutableStateSetOf<Int>() }
    val patient = remember { mutableStateSetOf<Int>() }
    /** Of [patient], one come back to after a failure because its server answered after all ([comeBack]): [COMEBACK_MS], not 90 s; once an episode. */
    val early = remember { mutableStateSetOf<Int>() }
    /** The streams of a quality chosen being asked, while what plays goes on. */
    var getting by v::getting
    /** Where the next episode to open starts, when it is this one in another dub (Sub, Dub): where this one was. */
    var carry by v::carry
    val most = mostFor(asked, weak)
    // Best first: what starts at once, the size set, then what has played from that host here (see Ranking.kt).
    val wanted = remember(prefs.playFirst, prefs.playLast, prefs.orders) { wantedOf(prefs, store.platform) }
    val sound = remember(prefs.audio, prefs.audioToo) { soundsOf(prefs) }
    val mine = remember(prefs.streamLangs, prefs.streamLikeSound, prefs.streamQualities, prefs.streamHideOthers, prefs.audio, prefs.audioToo) { mineOf(prefs) }
    fun rank(l: List<Stream>, most: Int) = ranked(l, most, weak, store.worked::hostRecord, wanted, sound, mine)
    /** The addresses whose host has been noted as playing or failing, once each. */
    val judged = remember { HashSet<String>() }
    fun judge(st: Stream?, played: Boolean) { val h = st?.let(::serverOf) ?: return; if (judged.add(st.url)) store.worked.tried(h, played) }
    var away by v::away
    /** The episode whose picture has shown. */
    var loaded by v::loaded
    var looking by v::looking
    /** The other sources, still being asked while it plays: what each finds joins the end of the list as it answers. */
    var gathering by v::gathering
    /** Which source each stream found that way came from, by its address: one that plays is noted ([Store.worked]). */
    val origin = remember { HashMap<String, String>() }
    /** The source a stream came from, by its name: where it was found, else the title's own. */
    fun sourceOf(st: Stream) = (origin[st.url] ?: s.title.source).let { store.source(it)?.name ?: it }
    /** A stream a quality may be tried with while another plays: not a torrent through this device's server (a debrid service's is a link like any). */
    fun canTry(st: Stream) = !st.torrent || store.torrents.debrid != null
    /** Every stream so far failed, this way, while scrapers were still answering: theirs are waited for. */
    var waitingLate by v::waitingLate
    val scope = rememberCoroutineScope()
    LaunchedEffect(prefs.font, store.ownFont) { store.readySubFont(prefs.font) }
    // Second subtitles (SecondSubtitles.kt): the one shown under the first, picked here or by its language; its lines; its own timing beside the first's.
    var secondSub by remember(episode.data) { mutableStateOf<Subtitle?>(null) }
    var secondPicked by remember(episode.data) { mutableStateOf(false) }
    var secondCues by v::secondCues
    var secondDelayMs by remember(episode.data) { mutableLongStateOf(0L) }
    // Or a track inside the stream, kept on by the player unshown ([Player.selectSecond]), its line read as it plays.
    var secondTrack by remember(episode.data) { mutableStateOf<String?>(null) }
    var secondLine by v::secondLine
    // Subtitle 1 being translated for it: how far (0 to 1), null while it isn't.
    var secondProgress by v::secondProgress
    // The lines kept for it under the first, which are raised by as much.
    val underRows = if (secondTrack != null) 2 else if (secondCues.isEmpty()) 0 else remember(secondCues) { secondRows(secondCues) }
    // Swipe's videos are shown as the source gives them, with the person's Fit: filling the screen cut too much of some (Discord: Cruezxsp).
    LaunchedEffect(prefs, player, store.subFont, underRows) { player.subFont(store.subFont?.takeIf { prefs.font != Letters.Plain && prefs.font != Letters.Serif && prefs.font != Letters.Mono }); player.look(prefs.raisedFor(underRows)) }
    // Anime upscaling: over anime and cartoons, or every video where the person asked so; read off the main thread once.
    UpscaleDrawn(player, s.title.type); KeptSmooth(player, s.title.type, episode.data)
    // Once on a device, a small anime playing a while: a word that upscaling is there ([UpscaleHint]).
    val upscaleHint = rememberUpscaleHint(s.title.type, player.local.height, player.playing && player.showing, episode.data, player.canUpscale)
    // Still watching? (StillWatching.kt): episodes that began by themselves, counted until anything is pressed.
    // Not over Shorts (Swipe's feed, or a title in Shorts played alone) nor a tall short drama elsewhere: three of their minute-long episodes go by at once.
    val still = rememberStillWatching(store.prefs.stillAsk, player.showing && player.playing && feed == null && player.shape != Way.Tall && !store.party.active) { player.pause() }
    var attempt by v::attempt
    /** The first stream of this episode that played in another language than those chosen for the sound, and where; how many were passed over so. */
    var spare by v::spare
    var spareAt by v::spareAt
    var moved by v::moved
    // Turned to the processor by itself (the chip couldn't play it): said once, as it uses more battery and warms the device.
    var toldSoftware by v::toldSoftware
    val tried = remember { mutableStateSetOf<Attempt>() }
    var refresh by v::refresh
    /** It began with the link it last played with ([Store.lastLink]); that one failed before the source's own came. */
    var fromLast by v::fromLast
    var lastFailed by v::lastFailed
    // Opening the link last played with (first), or the source's fresh one for the same stream after it: what was watched.
    var resuming by v::resuming
    /** The torrent made playable last and its files: a pack's other episodes go on in it ([samePack]). */
    var pack by v::pack
    var lastAt by v::lastAt
    // What the person picked plays at its own size; left to itself, a stream that offers several is held to the size set.
    // A torrent is made playable first (a debrid service's link, or this device's server); one that can't be counts as failed.
    var unopened by v::unopened
    /** Each start of a stream, and whether the person picked it. */
    var opens by v::opens
    val handed = remember { Handed() }
    var picked by v::picked
    /** Choose the stream myself (Settings → Player → Streams): nothing plays until one is picked, and one that fails brings the list back. Not into another app; a download plays at once. */
    val chooseHere = prefs.chooseStream && otherApp == null
    /** The streams are listed, waiting for the person to pick one. */
    var choosing by v::choosing
    /** The stream that last showed a picture here, for the next episode to go for ([sameAs]). */
    var playedLast by v::playedLast
    /** While the person chooses: the stream the episode before played with, not found yet; it plays should it come late. */
    var awaited by v::awaited
    var making by v::making
    DisposableEffect(Unit) { onDispose { making?.cancel(); store.scope.launch { store.torrents.letGo() } } }
    // A torrent through this device's own server: how it is doing, asked each second while the card is up.
    val torrentLive = store.torrents.live
    val showStats = prefs.torrentStats && torrentLive
    val torrentStats by produceState<TorrentStats?>(null, showStats) { value = null; while (showStats) { value = store.torrents.stats(); delay(1000) } }
    // Made small 5 s after the controls go while all is well; whole again with the controls, or at once when there is trouble.
    val statsTrouble = torrentStats.trouble(player.buffering)
    var statsSmall by v::statsSmall
    LaunchedEffect(controls, statsTrouble, showStats) { statsSmall = false; if (showStats && !controls && !statsTrouble) { delay(5000); statsSmall = true } }
    val toggleStats = if (torrentLive) v.stats else null
    // Subtitles timed by speech: Time by speech in Subtitles, and by itself where that is set.
    val timing = remember(player) { SpeechTiming(player, scope, { delayMs }) { delayMs = it.coerceIn(-60_000, 60_000); player.delaySubtitles(delayMs) } }
    LaunchedEffect(timing) { timing.follow { store.prefs.timeBySpeech } }
    val subtitleOn = player.subtitleTracks.firstOrNull { it.on && it.id !in player.deadSubtitles }
    Own {
    LaunchedEffect(timing, subtitleOn?.id, opens, episode.data) { timing.shown(subtitleOn?.id, subtitleOn?.label, episode.data) }
    // What it did, said over the video; in Subtitles it says so there.
    LaunchedEffect(timing.state) {
        val t = timing.state
        if (t is TimingState.Moved && t.byItself) store.notice = movedNotice(t)
        else if (panel != Panel.Subtitles) when (t) {
            TimingState.Working -> store.notice = tr("Listening…")
            is TimingState.Moved -> store.notice = movedNotice(t)
            TimingState.Right -> store.notice = tr("Already matches the speech")
            is TimingState.Failed -> store.notice = t.why
            TimingState.Idle -> {}
        }
    }
    }
    fun start(got: Streams, a: Attempt, at: Long, chosen: Boolean = false, cap: Int? = null) {
        attempt = a; pick = a.stream; lastAt = at; opens++; picked = chosen; choosing = false; awaited = null
        timing.opened()
        chosenSubtitle = false; chosenAudio = false
        making?.cancel(); making = null
        val s0 = got.links[a.stream]
        // Those made for this stream first: the first of the language is put on.
        val subs = forStream(keptHere.filter { k -> got.subtitles.none { it.lang == k.lang } } + got.subtitles, s0)
        val held = cap ?: if (!chosen) most else 0
        handed.opened(subs)
        if (!s0.torrent) { player.open(store.cached(s.title, s.episodes[s.index].data, s0), subs, at, a.software, held, got.links); v.given(s, player); return }
        player.pause()
        // The episode as it is now: a stream that fails is followed from where the player opened, on the first one's.
        val e = s.episodes[s.index]
        making = scope.launch {
            val ready = try { store.torrents.playable(s0, e.season, e.number) } catch (e: CancellationException) { throw e } catch (t: Throwable) { store.notice = t.message ?: tr("That one didn't play. Trying the next"); unopened++; return@launch }
            // A pack opened as a magnet: its episodes are known now, and listed.
            store.torrents.listed?.let { unpack(s, s0.url, it) }
            pack = store.torrents.listed?.let { s0 to it }
            player.open(ready, subs, at, a.software, held, got.links); v.given(s, player)
        }
    }
    /** The list, to pick from, where it would otherwise play by itself: from [at]. */
    fun hold(at: Long) { choosing = true; lastAt = at; player.pause(); panel = Panel.Sources }
    /** Plays the [i]th of [l] from [at], or, where the person chooses for themselves, waits for their pick. */
    fun playOrHold(l: Streams, i: Int, at: Long) { if (chooseHere) hold(at) else start(l, Attempt(i, prefs.software), at) }
    WhileItOpens(v, player)
    // Each episode where it was left, by its mark, where nothing else says where it starts (issue 42).
    MarkedPlace(player, s.title, episode, opens, lastAt, feed == null) { v.givenOpen == opens }
    // 0: the source's own. 1: what it knows elsewhere. 2: the other sources installed.
    var stage by v::stage
    val film = s.episodes.size == 1 && episode.number == null
    /**
     * The other sources installed, asked in the background: true as soon as one has something new, false when none had. The rest
     * go on answering, into the end of the list, until all have, the person picks a stream, or it moves on.
     */
    /** The other sources are looked in, as the person chose: not for a live channel, which is its own ([Store.elsewhere]). */
    val lookAround = store.prefs.elsewhere && s.title.source != LIVE && s.title.source != LIVE && s.title.type != "Live"
    suspend fun gather(e: Episode): Boolean {
        val first = CompletableDeferred<Boolean>()
        gathering?.cancel()
        val job = scope.launch {
            try {
                store.elsewhere(s.title, details, e, film) { from, got ->
                    if (s.episodes[s.index].data != e.data) return@elsewhere
                    val had = streams ?: Streams(emptyList(), emptyList())
                    val known = had.links.map { it.url }.toSet()
                    val new = rank(kept(got.links.filter { it.url !in known }, asked, prefs.hide), most)
                    new.forEach { origin[it.url] = from.id }
                    streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = false)
                    if (new.isEmpty()) return@elsewhere
                    if (!first.isCompleted) first.complete(true)
                    // All before them failed while these were still being asked: the first of them plays.
                    else if (waitingLate != null) { waitingLate = null; start(streams!!, Attempt(had.links.size, prefs.software), lastAt) }
                }
            } catch (x: CancellationException) { throw x } catch (_: Throwable) {
            } finally { first.complete(false) }
        }
        gathering = job
        job.invokeOnCompletion { if (gathering === job) gathering = null }
        return first.await()
    }
    /** Its own didn't do, or the person asks: what others have joins the list. True when there was something new. */
    suspend fun lookElsewhere(): Boolean {
        if (looking) return false
        looking = true
        try {
            val e = s.episodes[s.index]
            while (stage < 2) {
                val had = streams ?: Streams(emptyList(), emptyList())
                stage++
                if (if (stage == 1) !had.more else !lookAround) continue
                if (stage == 2) return gather(e)
                val got = try { store.others(s.title, e.data) } catch (x: CancellationException) { throw x } catch (_: Throwable) { Streams(emptyList(), emptyList()) }
                if (s.episodes[s.index].data != e.data) return false
                val known = had.links.map { it.url }.toSet()
                // Its own come along again, by the names they had.
                val named = had.links.map { it.name }.toSet()
                val new = rank(kept(got.links.filter { it.url !in known && it.name !in named }, asked, prefs.hide), most)
                streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = false)
                if (new.isNotEmpty()) return true
            }
            return false
        } finally { looking = false }
    }
    // Scrapers that answer once it has started join the end of the list, where nothing already in it moves.
    LaunchedEffect(store.lateScrapers, streams != null) {
        val (where, late) = store.lateScrapers ?: return@LaunchedEffect
        val had = streams ?: return@LaunchedEffect
        if (where != episode.data) return@LaunchedEffect
        val known = had.links.map { it.url }.toSet()
        // Asked again for a fresh link: those listed get theirs, rather than each being listed once more.
        val (links, more) = if (v.renewals.any) renewed(had.links, late.links, keep = pick) else had.links to late.links.filter { it.url !in known }
        val new = rank(kept(more, asked, prefs.hide), most)
        val subs = (had.subtitles + late.subtitles).distinctBy { it.url }
        // Whether it has others to look in is known once it has finished.
        if (new.isNotEmpty() || links != had.links || subs.size != had.subtitles.size || (had.more && !late.more)) streams = had.copy(links = links + new, subtitles = subs, more = had.more && late.more)
        // The one the episode before played with, come now while the person chooses: it plays.
        awaited?.takeIf { choosing }?.let { b -> val i = sameAs(new, b); if (i >= 0) { streams?.let { start(it, Attempt(had.links.size + i, prefs.software), lastAt, chosen = true) }; return@LaunchedEffect } }
        // All before them failed while they were still asking: the first of them plays.
        if (waitingLate != null && new.isNotEmpty()) { waitingLate = null; streams?.let { start(it, Attempt(had.links.size, prefs.software), lastAt) } }
    }
    // None would play: said only while no picture shows. One given up on for its slowness may still be loading, and plays after all.
    fun noneWorked(why: String) {
        if (player.showing) return
        error = why; blocked = null; refused = null
        // Where the network blocks a server they need by its name, Secure DNS is offered.
        val failed = streams?.links.orEmpty()
        scope.launch { val b = store.platform.blockedByName(failed, store.netPrefs.dns); if (error == why) blocked = b }
        // Else what a server sent instead of the playlist is said: a phone's player tells only that it was malformed.
        scope.launch { val r = store.platform.refusedBy(failed); if (error == why) refused = r }
    }
    // They have all answered with nothing that plays: as when there were none to wait for.
    Own {
    LaunchedEffect(waitingLate) {
        val why = waitingLate ?: return@LaunchedEffect
        snapshotFlow { store.lateAsking == null && gathering == null }.first { it }
        if (waitingLate == null) return@LaunchedEffect
        waitingLate = null
        val list = streams ?: return@LaunchedEffect
        if (stage < 2 && (list.more || lookAround)) { if (lookElsewhere()) streams?.let { start(it, Attempt(list.links.size, prefs.software), lastAt) } else noneWorked(tr("None of the streams would play, here or in your other sources.")) }
        else noneWorked(if (why == Failure.Decode) tr("This device can't decode this video. Another source may work.") else if (stage == 2 && lookAround) tr("None of the streams would play, here or in your other sources.") else tr("None of the streams would play."))
    }
    DisposableEffect(episode.data) { onDispose { store.stopScrapers(); gathering?.cancel() } }
    // Low on memory, the other sources stop being asked once a picture shows, and so does this source's own search for
    // more (store.scraping, up to two minutes since MovieFox's): on a 1 GB television it ran on beside the video and made it stutter.
    LaunchedEffect(loaded) { if (weak && loaded != null) { gathering?.cancel(); store.stopScrapers() } }
    LaunchedEffect(episode.data, refresh) {
        // The torrent the episode before played in, while it is still what plays.
        val held = pack?.takeIf { p -> streams?.links?.getOrNull(pick)?.url == p.first.url }
        val took = adopted?.takeIf { it.data == episode.data && refresh == 0 }; adopted = null
        // What the episode before played with: here, else the stream this title last played with on any of the person's devices (from Keep watching, a day later, on the television).
        val playedBefore = if (refresh == 0) playedLast.also { playedLast = null } else null; awaited = null
        gathering?.cancel(); origin.clear(); judged.clear(); getting?.cancel(); getting = null; trying = null; quietly = null; switched = null; slow.clear(); patient.clear(); early.clear(); v.turns = 0; v.keptOne = false
        lastFailed = false; resuming = false
        error = null; streams = null; stage = 0; waitingLate = null; pick = 0; choosing = false; tried.clear(); spare = null; moved = 0; if (took == null) player.pause(); skipped = null; noNext = false
        if (took != null) { streams = took.streams; attempt = Attempt(took.at, prefs.software); pick = took.at; lastAt = 0; opens++; v.given(s); picked = false; store.used(s.title.source, null); return@LaunchedEffect }
        // Swiped to in the feed and not readied: a moment first, for one only flown past not to be opened (the next swipe ends this).
        if (feed?.inside == false && s.index > 0 && refresh == 0) delay(FEED_SETTLE_MS)
        val carried = carry; carry = -1L
        // In the feed, a title watched a while (or gone into) and swiped back to: where it was left.
        val left = feed?.takeIf { !it.inside }?.let { store.progress(s.title)?.takeIf { p -> p.data == episode.data && !finished(p.positionMs, p.durationMs) }?.positionMs }
        val begin = if (carried >= 0) carried else if (episode.data == s.opening) s.startMs else left ?: 0
        try {
            // Picked before it opened: what was listed then, and that one first.
            val given = s.chosen?.takeIf { episode.data == s.opening && refresh == 0 }
            // The link it last played with plays at once; the source's own are asked for meanwhile, to choose from and to go on to.
            val last = if (given == null && refresh == 0 && otherApp == null) store.lastLinkToPlay(s.title, episode.data) else null
            // A pack that holds this episode played the one before: the same torrent goes on with it. The source's own are asked
            // for meanwhile, to go on to if it doesn't play; one the person picked, the link this episode last played with, or a download of it wins.
            val packed = if (given == null && last == null && refresh == 0 && otherApp == null && store.downloads.local(s.title, episode.data) == null) held?.let { (st, l) -> samePack(st, l, episode.season, episode.number) } else null
            if (packed != null) {
                fromLast = true; streams = Streams(listOf(packed), emptyList())
                start(streams!!, Attempt(0, prefs.software), begin)
                val got = try { store.streams(s.title, episode.data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                fromLast = false
                val had = streams ?: return@LaunchedEffect
                val new = rank(kept(got?.links.orEmpty().filter { it.url != packed.url }, asked, prefs.hide), most)
                if (got != null) streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = got.more)
                // It failed while they were asked for: the first of them, else as though there had been no pack.
                if (lastFailed) { lastFailed = false; if (new.isNotEmpty()) playOrHold(streams!!, had.links.size, lastAt) else refresh++ }
                return@LaunchedEffect
            }
            if (last != null) {
                fromLast = true; streams = last; resuming = true
                start(last, Attempt(0, prefs.software), begin)
                val got = try { store.streamsBeside(s.title, episode.data, last.links[0]) { snapshotFlow { player.showing || lastFailed }.first { it } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                fromLast = false
                val had = streams ?: return@LaunchedEffect
                // Nothing shown yet: the kept link goes on opening, the source's own, fresh, after it; where it failed meanwhile,
                // the one it played with first among them (a source's address for it changes each time, its name doesn't): the
                // person goes on with what they watched, not the source's first.
                val fresh = playedFirst(got?.let { rank(kept(it.links, asked, prefs.hide), most) }.orEmpty(), had.links[0])
                if (fresh.isNotEmpty() && loaded != s.episodes[s.index].id) {
                    val was = had.links[0]
                    // The same stream, still opening: left to go on (opened again it starts over, a large file a minute or more),
                    // the source's fresh link for it next, should the kept one have aged.
                    // Not among the source's own by its name (one found in another source, a scraper's, a name that changes): it
                    // goes on all the same, as Jeckson found it never did, the source's after it should it fail or stall ([giveUp]).
                    if (!lastFailed) {
                        streams = got!!.copy(links = listOf(was) + fresh.filter { it.url != was.url && (it.name.isBlank() || it.name != was.name) }, subtitles = (got.subtitles + had.subtitles).distinctBy { it.url })
                        attempt = Attempt(0, attempt.software); pick = 0
                        return@LaunchedEffect
                    }
                    lastFailed = false; tried.clear()
                    streams = got!!.copy(links = fresh, subtitles = (got.subtitles + had.subtitles).distinctBy { it.url })
                    playOrHold(streams!!, 0, lastAt)
                    return@LaunchedEffect
                }
                val known = had.links.map { it.url }.toSet()
                val new = rank(kept(got?.links.orEmpty().filter { it.url !in known }, asked, prefs.hide), most)
                if (got != null) streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = got.more)
                // It failed while they were asked for: the first of them, else as though it had never been kept.
                if (lastFailed) { lastFailed = false; if (new.isNotEmpty()) playOrHold(streams!!, had.links.size, lastAt) else refresh++ }
                return@LaunchedEffect
            }
            fromLast = false
            val before = if (given != null || refresh > 0) null else playedBefore ?: store.keptPick(s.title)?.stream()
            // It played from another of the person's sources: that one is asked for this episode too, beside its own, and goes first.
            // Not where it is downloaded: the file was kept waiting for that source, 22 s at most, and its stream then played before it (YUMENOVA, Discord).
            val from = if (before == null || store.downloads.local(s.title, episode.data) != null) null else store.pickedFrom(s.title)?.takeIf { lookAround }
            val there = from?.let { f -> val e = episode; scope.async { try { store.stillFrom(s.title, details, e, film, f) } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } } }
            val own = given?.first ?: if (there == null) streamsOf(s.title, episode.data)
                else try { streamsOf(s.title, episode.data) } catch (x: CancellationException) { there.cancel(); throw x } catch (_: Throwable) { Streams(emptyList(), emptyList()) }
            if (given == null && own.links.isNotEmpty()) store.used(s.title.source, null)
            val afar = there?.await()?.takeIf { s.episodes[s.index].data == episode.data }
            val theirs = afar?.let { a -> rank(kept(a.links, asked, prefs.hide), most).also { l -> from?.let { f -> l.forEach { origin[it.url] = f } } } }.orEmpty()
            val ownList = rank(kept(own.links, asked, prefs.hide), most).filter { o -> theirs.none { it.url == o.url } }
            // The stream the episode before played with goes first where it is here (the same server, as its name says).
            val list = (theirs + ownList).let { l -> if (given == null) l else listOf(given.second) + l.filter { it.url != given.second.url } }
                .let { l -> val i = if (before != null) sameAs(l, before) else if (given != null || refresh > 0 || theirs.isNotEmpty()) -1 else store.usualFor(s.title, l, RaceFor(most, weak, wanted, sound, mine, store.worked::hostRecord)); if (i > 0) listOf(l[i]) + l.filterIndexed { j, _ -> j != i } else l }
            val got = if (afar == null) own else own.copy(subtitles = (afar.subtitles + own.subtitles).distinctBy { it.url })
            val sameFirst = before != null && list.isNotEmpty() && sameAs(list.take(1), before) == 0; v.keptOne = sameFirst
            if (list.isEmpty()) { streams = got; if (lookElsewhere()) streams?.let { playOrHold(it, 0, begin) } else error = store.onlyTorrents(episode.data) ?: store.onlyTubes(episode.data) ?: store.scrapersWhy(episode.data) ?: tr("No streams found, here or in your other sources.") }
            else {
                // Where its own server says it was left, in another of its apps, unless it was watched here.
                val at = if (carried >= 0) carried else if (refresh > 0) lastAt else if (episode.data == s.opening && s.startMs > 0) s.startMs else if (got.resumeMs > 0 && store.progress(s.title)?.data != episode.data) got.resumeMs else if (episode.data == s.opening) s.startMs else 0
                streams = got.copy(links = list)
                val other = otherApp
                // Another app is handed a link it can open: a torrent's, once made.
                val first = if (other != null && list[0].torrent) try { store.torrents.playable(list[0], episode.season, episode.number) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else list[0]
                away = other != null && first != null && store.platform.playElsewhere(first, got.subtitles, s.title.name, at, other) { stopped, of -> if (stopped > 0 && of > 0) store.watchedIn(s, episode, stopped, of); nav.pop() }
                if (other != null && first != null && !away) store.notice = tr("Your player isn't here any more, so it plays here")
                // It plays as though picked where the person chooses: should it fail, the list comes back.
                if (!away) { if (sameFirst) start(got.copy(links = list), Attempt(0, prefs.software), at, chosen = chooseHere)
                else if (chooseHere && given == null && !(list.size == 1 && list[0].url.startsWith("file:"))) { streams = got.copy(links = list); hold(at); awaited = before } else start(got.copy(links = list), Attempt(0, prefs.software), at, chosen = given != null) }
            }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            store.checkClock(); store.used(s.title.source, t)
            // It can't be reached, or gave up: another source may have it.
            if (streams == null && lookElsewhere()) streams?.let { playOrHold(it, 0, begin) }
            // Ours are said in every language; a source's own failure (an empty address, a page it no longer reads) isn't shown as it is.
            else error = if (t.message?.contains("resolve host") == true) tr("There is no connection, or the source's site can't be found.") else (t as? EngineError)?.message ?: tr("Could not find streams")
        }
    }
    // Each stream's server is asked for its first bytes before it is played ([reach]): the one opening first, as it tells by itself too,
    // and the others meanwhile, three at a time. One with nothing by REACH_SLOW_MS is Slow (the one opening gives way then, as when
    // the check gave up there), and the next is asked meanwhile; it is still asked until REACH_MS, so a resolver's (6 to 14 s) shows
    // Reachable, and is come back to should the next fail ([comeBack]). Asked here, not on the page a video opens with: that page
    // comes and goes as it opens, which cut the asking short and left the one opening Checking for good.
    LaunchedEffect(episode.data, refresh) { store.tellStart(s.title, { streams?.links }, { attempt.stream }, player) }
    LaunchedEffect(streams) {
        val links = streams?.links.orEmpty()
        if (links.size < 2 || away || player.showing) return@LaunchedEffect
        delay(150)
        val turn = kotlinx.coroutines.sync.Semaphore(3)
        val first = if (choosing) -1 else attempt.stream
        for (i in links.indices.filter { !links[it].torrent }.sortedBy { if (it == first) 0 else 1 }.take(9)) launch {
            turn.acquire(); var held = true
            fun free() { if (held) { held = false; turn.release() } }
            reach[i] = Reach.Asking
            val late = launch { delay(REACH_SLOW_MS); if (reach[i] == Reach.Asking) reach[i] = Reach.Slow; free() }
            try { reach[i] = kotlinx.coroutines.withTimeoutOrNull(REACH_MS) { store.platform.reach(links[i]) } ?: Reach.Slow } finally { late.cancel(); free() }
        }
    }
    // One that never shows (a server that stalls, which the player asks again and again) gives way to the next, as a failure does
    // ([giveUp]): soon where its own server doesn't answer, or nothing has come while another's does (10 s); else after 90 s, for slow
    // proxies; or as the person set ([Prefs.streamWait]). Not one the person picked, a torrent, or the only one.
    LaunchedEffect(opens) {
        if (opens == 0) return@LaunchedEffect
        // A quality being tried: a short while for all its streams, torrent or not, as what played before waits to come back.
        trying?.takeIf { attempt != it.back }?.let { t ->
            while (!player.showing) { delay(500); if (player.failure != null) return@LaunchedEffect; if (tryOver(store.platform.now() - t.began, player.coming)) { unopened++; return@LaunchedEffect } }
            return@LaunchedEffect
        }
        // A stream picked while another played: a short while, as for a quality, then what played comes back.
        switched?.takeIf { attempt != it.back }?.let { t ->
            while (!player.showing) { delay(500); if (player.failure != null) return@LaunchedEffect; if (tryOver(store.platform.now() - t.began, player.coming)) { unopened++; return@LaunchedEffect } }
            return@LaunchedEffect
        }
        if (picked) return@LaunchedEffect
        // One that starts sooner takes over, while the app chooses ([race]).
        if (v.turns < RACE_TURNS && !liveChannel && !store.party.followsOnly && lent == null && loaded != episode.id && attempt.stream !in patient && streams?.links?.getOrNull(attempt.stream)?.torrent == false) launch {
            val slowOne = attempt; val e = episode.data
            val to = race(store.platform, slowOne.stream, tried.map { it.stream }.toSet() + slow, RaceFor(most, weak, wanted, sound, mine, store.worked::hostRecord, asked > 0),
                maxOf(raceFrom(streams?.links?.getOrNull(slowOne.stream), v.keptOne, (fromLast || resuming) && slowOne.stream == 0, store.platform.engineAtOnce != Int.MAX_VALUE), store.prefs.streamWait * 1000L), { streams?.links.orEmpty() }, player) ?: return@launch
            if (opens == 0 || episode.data != e || attempt != slowOne || player.showing) return@launch
            v.turns++; slow += slowOne.stream; tried += slowOne
            if (resuming && slowOne.stream == 0) store.lastLinkPassed(s.title)
            val l = streams ?: return@launch
            judge(l.links.getOrNull(slowOne.stream), false)
            fromLast = false; resuming = false
            start(l, Attempt(to, slowOne.software), lastAt)
        }
        val list = streams ?: return@LaunchedEffect
        if (list.links.size < 2 || list.links.getOrNull(attempt.stream)?.torrent != false) return@LaunchedEffect
        val began = store.platform.now(); val on = attempt.stream
        val limit = store.prefs.streamWait * 1000L
        while (!player.showing) {
            delay(if (limit in 1..4000) 250 else 1000)
            if (player.failure != null) return@LaunchedEffect
            val others = reach.any { (i, r) -> i != on && r == Reach.Yes && tried.none { it.stream == i } }
            // One tried again after the rest: as long as a slow proxy takes.
            val waited = store.platform.now() - began
            if (if (on in early) giveUpAgain(waited, player.durationMs > 0 || player.bufferedMs > 0) else if (on in patient) giveUp(waited, true, null, false) else giveUp(waited, player.durationMs > 0 || player.bufferedMs > 0, reach[on], others, limit, isLocal(list.links[on].url))) { slow += on; unopened++; return@LaunchedEffect }
        }
    }
    // Its sound in neither language the person chose (Settings → Player → Sound), all its tracks saying another: the next stream
    // whose name says one of them ([soundNext]) is tried, as when one fails, up to five times an episode; this one is kept to come
    // back to ([spare]) should none of them play. Not one the person picked, the one that played last time, nor in a watch party; nor
    // Shorts (Swipe's feed, a short drama alone), told in their own language with subtitles: changed, the first came slowly or not at all (the owner).
    // Nor a live channel, chosen for what it is: its language was said to be missing, and another channel's stream tried (the owner).
    LaunchedEffect(opens) {
        if (opens == 0 || picked || fromLast || feed != null || s.title.source == LIVE || s.title.type == "Live" || store.party.followsOnly) return@LaunchedEffect
        val want = soundLanguages(store.prefs).ifEmpty { return@LaunchedEffect }
        val fits = snapshotFlow { if (player.showing && v.givenOpen == opens) soundFits(player.audioTracks, streams?.links?.getOrNull(attempt.stream)?.name.orEmpty(), want.mapNotNull(::languageOf)) else null }.filterNotNull().first()
        val list = streams ?: return@LaunchedEffect
        if (fits || moved >= 5) return@LaunchedEffect
        val tongues = want.mapNotNull(::languageOf)
        val on = attempt.stream
        // None yet, with others still answering: theirs waited for a little, as it plays.
        val next = kotlinx.coroutines.withTimeoutOrNull(20_000) { snapshotFlow { soundNext(streams?.links.orEmpty().map { it.name }, on, tried.map { it.stream }.toSet(), tongues) to (store.lateAsking != null || gathering != null) }.first { (n, asking) -> n != null || !asking }.first }
        if (next == null) { if (moved == 0 && soundMissing(player.audioTracks, store.prefs)) store.notice = tr("None of the streams had the sound in a language you chose"); return@LaunchedEffect }
        if (spare == null) { spare = attempt; spareAt = v.place(player, s) }
        moved++; tried += attempt
        store.notice = tr("Not in a language you chose for the sound. Trying the next stream")
        start(streams ?: list, Attempt(next, attempt.software), maxOf(lastAt, v.place(player, s)))
    }
    // A stream that fails gives way to the next way of playing, where it stopped; links may also have gone stale once.
    LaunchedEffect(player) {
        var heard = unopened
        snapshotFlow { player.failure to unopened }.collect { (failed, u) ->
            val why = failed ?: if (u != heard) Failure.Other else null
            heard = u
            val list = streams ?: return@collect
            if (why == null) return@collect
            // Stopped in its last seconds: as good as its end, so on to the next episode, not this one's other streams.
            if (failed != null && v.brokeOff != opens && brokeAtEnd(player, v.givenOpen == opens && loaded == s.episodes[s.index].id) && !store.party.followsOnly) { v.brokeOff = opens; return@collect }
            // Near its end, stopped again about where a fresh link was had for it: its end too, not a third link.
            if (failed == Failure.Other && v.brokeOff != opens && !liveChannel && !player.live && !player.ended && player.showing && v.givenOpen == opens && loaded == s.episodes[s.index].id && !store.party.followsOnly &&
                brokeAgainNearEnd(player.positionMs, player.durationMs, v.renewedAt?.takeIf { it.first == s.episodes[s.index].data }?.second)) { v.brokeOff = opens; return@collect }
            // One that ended far too short starts the next where it began, not at its end.
            val at = if (player.ended) lastAt else maxOf(v.place(player, s), lastAt)
            // It had played a while, then its server turned it away: links stop working after a time (some after five minutes). The same
            // stream goes on by a fresh link, where it was, rather than the next one, of another quality, each as short, one after another
            // (someone on Telegram). Where its source no longer gives it, its own link is opened once more; not playing, the next as ever.
            val aged = list.links.getOrNull(attempt.stream)
            if (failed == Failure.Other && aged != null && !fromLast && !liveChannel && !player.live && !player.ended && player.showing && loaded == s.episodes[s.index].id &&
                !aged.torrent && aged.url.startsWith("http") && aged.url != lent && v.renewals.may(store.platform.now(), v.showingAt)) {
                val e = s.episodes[s.index]; val mine = opens; val going = player.going
                v.renewing = true; quietly = tr("Getting a fresh link for the one you watched")
                making?.cancel()
                making = scope.launch {
                    try {
                        val from = v.cameFrom?.takeIf { it.first == aged.url }?.second
                        val got = store.freshLinks(s.title, details, e, film, from, aged, list.links.map { it.url }.toSet())
                        val had = streams
                        if (had == null || opens != mine || s.episodes[s.index].data != e.data) return@launch
                        // Only where its source answered: with no connection, a stop says nothing of where the video ends.
                        if (got.links.isNotEmpty()) v.renewedAt = e.data to at
                        val (links, more) = renewed(had.links, got.links)
                        // What another source gave is still from it.
                        had.links.forEachIndexed { i, old -> (origin[old.url] ?: from?.takeIf { old.url == aged.url })?.let { origin[links[i].url] = it } }
                        val new = rank(kept(more, asked, prefs.hide), most)
                        if (from != null) new.forEach { origin[it.url] = from }
                        val l = had.copy(links = links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url })
                        streams = l; tried.clear(); making = null
                        start(l, attempt, at, chosen = picked, cap = want)
                        if (!going) player.pause()
                    } finally { v.renewing = false }
                }
                return@collect
            }
            // The host didn't play it; one this device can't decode, or a kept link that has aged, says nothing of the host.
            // Nor does one only given up on for its slowness: it may well play, given the time.
            val tooSlow = failed == null && attempt.stream in slow && attempt.stream !in patient
            if (!tooSlow) slow -= attempt.stream
            if (why != Failure.Decode && !fromLast && !tooSlow && list.links.getOrNull(attempt.stream)?.url != lent) judge(list.links.getOrNull(attempt.stream), false)
            tried += attempt
            // A stream picked while another played: that one again, where it was, rather than every other stream in turn.
            switched?.takeIf { attempt != it.back }?.let { t ->
                switched = null; quietly = null
                store.notice = tr("{1} didn't play. Back to {2}", list.links.getOrNull(attempt.stream)?.name?.let(::brief) ?: "", t.shown)
                start(list, t.back, t.backAt, chosen = true); return@collect
            }
            // A quality being tried: its next stream, else back to what played before, where it was.
            trying?.takeIf { attempt != it.back }?.let { t ->
                val q = qualities(seen(list).links, emptyList()).firstOrNull { it.step == t.step }
                val i = q?.let { qualityOrder(list.links, it, tried.map { a -> a.stream }.toSet(), t.back.stream, list.links.getOrNull(attempt.stream)?.let(::sourceOf), ::sourceOf).firstOrNull { n -> canTry(list.links[n]) } }
                if (i != null && store.platform.now() - t.began < QUALITY_TRY_MS) { start(list, Attempt(i, false), t.backAt, cap = t.step); return@collect }
                trying = null; want = t.was
                quietly = tr("{1} didn't play. Back to {2}", heightName(t.step) ?: "", t.shown ?: list.links.getOrNull(t.back.stream)?.let(::sourceOf) ?: "")
                start(list, t.back, t.backAt); return@collect
            }
            // What played before didn't come back either: the page a video opens with, as it looks further.
            quietly = null
            // A download whose file won't play: said, and its own source asked, before any other.
            if (refresh == 0 && nextAttempt(list.links, attempt, why, tried, weak) == null && store.downloads.passOver(s.title, s.episodes[s.index].data, list.links.getOrNull(attempt.stream)?.url)) { lastAt = at; refresh++; return@collect }
            // The person chooses (always, or this once: held Play, or picked from the list as it opened): the list again, not the next
            // stream nor other sources. A link that played and has only aged is asked for afresh first.
            if ((chooseHere || picked) && !fromLast && !(why == Failure.Other && refresh == 0 && loaded != null && loaded == s.episodes[s.index].id)) {
                store.notice = tr("{1} didn't play. Choose another", list.links.getOrNull(attempt.stream)?.name?.let(::brief) ?: "")
                hold(at); return@collect
            }
            val next = nextAttempt(list.links, attempt, why, tried, weak)
            // One passed over as slow whose server has answered since (a resolver's, 8 to 12 s): before the rest, once an episode.
            val back = if (why == Failure.Decode || early.isNotEmpty()) null else comeBack(slow, patient, reachNow, attempt.stream)
            // The link it last played with no longer plays: forgotten, and the source's own are waited for.
            if (fromLast && attempt.stream == 0 && why != Failure.Decode) store.lastLinkFailed(s.title, s.episodes[s.index].data)
            when {
                back != null -> { patient += back; early += back; tried.removeAll { it.stream == back }; start(list, Attempt(back, attempt.software), at) }
                next != null -> {
                    // On to another source: said, as the source button changes.
                    val was = list.links.getOrNull(attempt.stream)?.let(::sourceOf); val now = list.links.getOrNull(next.stream)?.let(::sourceOf)
                    if (was != null && now != null && was != now && loaded == s.episodes[s.index].id) store.notice = tr("{1} didn't play. On with {2}", was, now)
                    start(list, next, at)
                }
                // All the others tried: one given up on for its slowness again, with the time it needs.
                slow.any { it !in patient } -> { val i = slow.first { it !in patient }; patient += i; tried.removeAll { it.stream == i }; start(list, Attempt(i, attempt.software), at) }
                // One played, but in another language: better than none.
                spare != null -> { val back = spare!!; spare = null; store.notice = tr("None of the others played. Back to the one in another language"); start(list, back, maxOf(lastAt, spareAt)) }
                fromLast && refresh == 0 && list.links.size == 1 -> { lastAt = at; lastFailed = true }
                // It played before: its links may only have aged.
                why == Failure.Other && refresh == 0 && loaded != null && loaded == s.episodes[s.index].id -> { lastAt = at; refresh++ }
                // Scrapers or other sources still answering: theirs are waited for before anything else.
                store.lateAsking != null || gathering != null -> { lastAt = at; waitingLate = why }
                stage < 2 && (list.more || lookAround) -> {
                    lastAt = at
                    if (lookElsewhere()) streams?.let { start(it, Attempt(list.links.size, prefs.software), at) }
                    else noneWorked(tr("None of the streams would play, here or in your other sources."))
                }
                // Not a playlist's channel: its address is what it is, so the same streams, just failed, were all opened once more (the owner).
                why == Failure.Other && refresh == 0 && s.title.source != LIVE -> { lastAt = at; store.asGiven += episode.data; refresh++ }
                else -> noneWorked(if (why == Failure.Decode) tr("This device can't decode this video. Another source may work.") else tr("None of the streams would play."))
            }
        }
    }
    }
    // Translated for this episode before: that again, as it was translated to be watched with (until another is picked).
    fun wantedSubtitle() = wantedSubtitle(store, nav, s.title, keptHere)
    LateSubtitles(player, handed, keptHere + streams?.subtitles.orEmpty(), streams?.links?.getOrNull(pick), { chosenSubtitle }, wantedSubtitle(), s.title, episode.data) { streams?.let { start(it, attempt, player.positionMs) } }
    // One whose file isn't there gives way to another of its language.
    Own {
    LaunchedEffect(player) {
        snapshotFlow { player.deadSubtitles }.collect { dead ->
            val on = player.subtitleTracks.firstOrNull { it.on || it.id in dead } ?: return@collect
            if (on.id !in dead) return@collect
            val next = another(player.subtitleTracks, dead, languagesOf.keys.firstOrNull { l -> choose(listOf(on), l, or = false) != null } ?: on.label)
            if (next != null) player.selectSubtitle(next.id)
            // Not over Shorts (their words are mostly in the picture): there it gives way quietly, as the short-video apps never say it.
            // Nor where another of its language took its place, whatever it is called ("English [CC]"): the person reads on as before.
            if (feed == null && (next == null || lesser(next, on))) store.notice = if (next != null) tr("That subtitle wasn't there. Showing {1}", next.label) else tr("That subtitle isn't there any more. Try Find online")
        }
    }
    // Tracks as this person likes them.
    PicksSubtitle(player, { chosenSubtitle }, { chosenSubtitle = true }, { streams?.links?.getOrNull(pick)?.name.orEmpty() }) { wantedSubtitle() }
    LaunchedEffect(player) {
        snapshotFlow { player.audioTracks.map { it.id to it.label } }.collect {
            val want = soundsOf(store.prefs)
            if (it.size > 1 && !chosenAudio) { chosenAudio = true; (if (want.isNotEmpty()) chooseSound(player.audioTracks, want) else original(player.audioTracks))?.let { t -> if (!t.on) player.selectAudio(t.id) } }
        }
    }
    // Asked for while the stream is still being found: an intro often starts with the first second.
    LaunchedEffect(episode.data, details, store.match(s.title), prefs.skips) {
        found = emptyList()
        if (!prefs.skips || episode.number == null || (details == null && s.partial)) return@LaunchedEffect
        val ids = store.idsOf(s.title, details, false)
        if (ids.isNotEmpty()) found = store.skips(ids, episode, 0)
    }
    }
    val length = player.durationMs
    val skips = remember(found, length) { tidy(found, length) }
    // Only once this episode shows: until then the position is still the last one's, which in its credits would skip this one's too.
    // Not the credits' Next once Up next was hidden: OK, pressed to pause, would go on to it all the same.
    val skip by remember(skips) { derivedStateOf { if (!player.showing || loaded != s.episodes[s.index].id) null else skips.firstOrNull { player.positionMs in it.fromMs until it.toMs - 1000 && it != skipped && !(noNext && it.kind == SkipKind.Credits && s.index + 1 < s.episodes.size) } } }
    val hasNext = s.index + 1 < s.episodes.size
    // The one Next, Autoplay and Up next go to: past an anime's filler and recaps with Skip filler on ([nextPastFiller]).
    fun nextAt() = store.nextPastFiller(s.title, s.episodes, s.index)
    fun go(i: Int) {
        panel = null; refresh = 0; lastAt = 0
        if (store.platform.hasTouch && s.episodes.size > 1 && player.shape == Way.Tall || feed != null) flipped = true
        // Waiting in another player (the next, paused on its first picture and loading on; the one before, where it was left): that one plays it.
        // The one left waits in turn, unless it had ended.
        val want = s.episodes.getOrNull(i)?.data
        val r = waiting.firstOrNull { r -> r.data == want && r.player !== player.local && r.player in poolNow && r.player.failure == null && r.streams.links.getOrNull(r.at) != null }?.takeIf { !player.casting }
        if (r != null) {
            adopted = r; chosenSubtitle = false; chosenAudio = false
            val l = r.streams.links[r.at]
            // The next from its start; the one before goes on where it was left.
            if (i > s.index && r.player.positionMs > 0) r.player.seekTo(0)
            val leftData = s.episodes[s.index].data; val leftStreams = streams; val leftAt = attempt.stream
            val was = player.takeOver(r.player, l, forStream(r.streams.subtitles, l), prefs.software, most, r.streams.links)
            waiting = waiting.filter { it !== r && it.player !== was } + listOfNotNull(leftStreams?.takeIf { !was.ended && was.failure == null && was.showing && loaded == s.episodes[s.index].id }?.let { Readied(leftData, was, it, leftAt) })
        }
        s.index = i
    }
    /**
     * The next episode, while the player floats out of sight (an iPhone's floating window: the app is away and draws nothing, so
     * nothing waiting on the screen would start it, and the window shows this player's picture alone): in this same player, from
     * the links readied for it, else asked for now. The page takes it up as it is once the app is back ([adopted]).
     */
    fun playOnUnseen(i: Int) {
        val e = s.episodes.getOrNull(i) ?: return
        panel = null; refresh = 0; lastAt = 0
        scope.launch {
            val r = waiting.firstOrNull { it.data == e.data && it.player !== player.local && it.player.failure == null && it.streams.links.getOrNull(it.at) != null }
            val got = r?.streams ?: try { streamsOf(titleOf(i), e.data).let { g -> g.copy(links = rank(kept(g.links, asked, prefs.hide), most)) } } catch (x: CancellationException) { throw x } catch (_: Throwable) { null }
            val at = r?.at ?: 0
            val l = got?.links?.getOrNull(at)?.takeIf { !it.torrent }
            if (got == null || l == null) { s.index = i; return@launch }
            r?.player?.pause(); waiting = waiting.filter { it !== r }
            adopted = Readied(e.data, player.local, got, at); chosenSubtitle = false; chosenAudio = false
            player.open(store.cached(s.title, e.data, l), forStream(got.subtitles, l), 0, prefs.software, most, got.links)
            s.index = i
        }
    }
    /** In the feed: into this title, through its episodes from the one playing, which goes on as it is. It is in Keep watching from now. */
    fun goInside(): Boolean {
        val f = feed ?: return false; if (f.inside) return false
        val e = s.episodes[s.index]
        val line = f.lineOf(s.title) ?: (store.known(s.title) ?: details)?.let { d -> if (d.episodes.isEmpty()) listOf(e) else placeOf(d.episodes, e)?.let { queue(d.episodes, it) } } ?: listOf(e)
        val at = line.indexOfFirst { it.data == e.data }.takeIf { it >= 0 } ?: return false
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { f.from = s.index; f.inside = true; s.episodes = line; s.index = at }
        f.kept += s.title.key
        if (loaded == e.id) store.openedIn(s, e)
        return true
    }
    /**
     * Out of the title gone into, back to the feed: on that title, its episode playing on as it is (the feed keeps it there, swiped away
     * from and back to); [onward] (its last episode played to its end) on to the feed's next title, one still being found waited for.
     */
    fun leaveInside(onward: Boolean = false) {
        val f = feed ?: return; if (!f.inside) return
        epSheet.paused = false; epSheet.shut()
        // Not from Swipe: out is out of the player.
        if (f.solo) { nav.pop(); return }
        val e = s.episodes[s.index]
        if (loaded == e.id && player.showing) store.watchedIn(s, e, player.positionMs, player.durationMs)
        f.place(s.title, e)
        if (!onward) { panel = null; androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { f.inside = false; s.episodes = f.episodes(); s.index = f.from }; return }
        val to = f.from + 1
        fun out() { panel = null; refresh = 0; lastAt = 0; flipped = true
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { f.inside = false; s.episodes = f.episodes(); s.index = to.coerceAtMost(f.items.size - 1) } }
        if (to < f.items.size) { out(); return }
        if (f.done) { f.inside = false; nav.pop(); return }
        store.notice = tr("Finding the next one…"); f.fill(to)
        scope.launch { snapshotFlow { f.items.size > to || f.done }.first { it }; if (f.inside) { if (f.items.size > to) out() else { f.inside = false; nav.pop() } } }
    }
    /** This episode in each of its dubs, where the title has more than one. */
    val dubs = remember(episode, details) { dubsOf(episode, details?.episodes.orEmpty()) }
    /**
     * A quality chosen (null: Auto): one of the sizes of the stream playing where it has it, else the best stream that has it,
     * from this source where it has one; said when that is another source. It stands for the next episodes.
     */
    fun chooseQuality(q: QualityChoice?) {
        panel = null
        val was = want
        want = q?.step
        if (q == null) { trying = null; getting?.cancel(); getting = null; if (player.chosenHeight != 0) player.selectHeight(0); return }
        heightAt(player.heights, q.step, player.ratio)?.takeIf { q.own }?.let { player.selectHeight(it); return }
        val list = streams ?: return
        val now = list.links.getOrNull(pick)?.let(::sourceOf)
        val all = qualityOrder(list.links, q, tried.map { it.stream }.toSet() - pick, pick, now, ::sourceOf)
        val order = all.filter { canTry(list.links[it]) }
        val name = heightName(q.step) ?: ""
        getting?.cancel()
        // Only torrents through this device's server, which has one at a time: what plays would stop for one that may never come.
        if (order.isEmpty() && all.isNotEmpty()) { want = was; store.notice = tr("{1} is only a torrent here. Choose it in Sources", name); return }
        if (order.isEmpty()) { if (list.links.getOrNull(pick)?.let { qualityStep(it.quality) } != q.step) { want = was; store.notice = tr("{1} isn't available right now", name) }; return }
        // What plays goes on while the streams that have it are asked: it changes only to one that answers, else stays.
        store.notice = tr("Getting {1}…", name)
        val here = s.episodes[s.index].data
        getting = scope.launch {
            val i = firstAnswering(order) { i -> val st = list.links[i]; answerOf(store.platform.reach(if (st.torrent) store.torrents.playable(st, episode.season, episode.number) else st)) }
            getting = null
            if (s.episodes[s.index].data != here || streams?.links?.getOrNull(i ?: -1)?.url != list.links.getOrNull(i ?: -1)?.url) return@launch
            if (i == null) { want = was; store.notice = tr("{1} isn't available right now", name); return@launch }
            val from = sourceOf(list.links[i])
            if (from != now) store.notice = tr("{1} from {2}", name, from)
            val at = player.positionMs; error = null; tried.clear(); gathering?.cancel(); switched = null
            // Should it fail all the same, the next that has it is tried for a short while, else this one comes back.
            val t0 = trying
            trying = if (t0 != null) QualityTry(q.step, t0.back, t0.backAt, t0.was, t0.shown, store.platform.now()) else QualityTry(q.step, attempt, at, was, shownQuality(player.height, player.ratio), store.platform.now())
            quietly = tr("Switching to {1}…", name)
            start(list, Attempt(i, false), at, cap = q.step)
        }
    }
    // The last seconds count down to its end, where the next opens by itself (below, as it ends): never sooner, or the end goes unseen
    // (Discord, and the owner: it went on after 10 s, up to 10 s early). Before them, the credits offer Next for those who want it sooner.
    val upNext by remember { derivedStateOf {
        // Not over a tall short drama on a phone: its end draws the next up, as a swipe does.
        feed?.inside != false && s.index + 1 < s.episodes.size && !noNext && store.remoteHost.next == null && !store.party.followsOnly && v.goesOn && player.showing && !player.live && player.durationMs > 120_000 && player.durationMs - player.positionMs in 1..20_000 &&
            !(store.platform.hasTouch && player.shape == Way.Tall)
    } }
    fun finish() { store.watchedIn(s, s.episodes[s.index], player.durationMs, player.durationMs); val gone = s.episodes[s.index].data; val after = s.episodes.drop(s.index + 1); go(nextAt()); if (!s.preview) store.downloads.watched(s.title, gone, after) }
    // The next episode's links found ahead, Autoplay on or off (issue 31: Next pressed in the credits waited for them): from its last tenth,
    // its last minute to its last two and a half (links are kept 3 minutes, Store.streams), and played with the same stream (Store.picked).
    val nearEnd by remember { derivedStateOf { player.showing && player.durationMs > 120_000 && player.durationMs - player.positionMs < (player.durationMs / 10).coerceIn(60_000, 150_000) } }
    LaunchedEffect(nearEnd, s.index) { if (nearEnd && !noNext && !store.party.followsOnly) nextAt().let { n -> s.episodes.getOrNull(n)?.let { store.prepare(titleOf(n), it.data) } } }
    LaunchedEffect(upNext) { if (upNext) v.nearing = opens }
    EndsWhenStuck(player, feed != null, hasNext && !noNext && v.goesOn && !store.party.followsOnly && !liveChannel)
    Own {
    LaunchedEffect(player) { var liveEnds = emptyList<Long>(); snapshotFlow { player.ended || v.brokeOff == opens }.collect {
        // A live channel has no end: one that says it ended (a .ts stream whose connection closed, a playlist that said it was over, a
        // phone holding back a floating window's network) opens again at its edge, as a TV carries on, rather than the player closing
        // (someone on Discord: the floating window went back to Live TV within seconds). Five times within a minute: one that doesn't play.
        if (it && liveChannel) {
            val now = store.platform.now(); liveEnds = liveEnds.filter { t -> now - t < 60_000 } + now
            val list = streams
            if (list != null && liveEnds.size <= 5) start(list, attempt, 0) else unopened++
            return@collect
        }
        // Far shorter than it should be (a server's placeholder): a stream that didn't play, so the next is tried, rather than
        // this episode counted as seen and the next one opened, each as short, one after another. Not where Up next was counting down to this end.
        if (it && v.nearing != opens && !store.party.followsOnly && cutShort(player.durationMs, details?.minutes, s.episodes[s.index].number != null, player.shape == Way.Tall || store.playsShort(s.title) || feed != null)) { unopened++; return@collect }
        // From Keep watching, over before its other episodes were found (a short's minute or two, the last of one): they are waited for.
        if (it && !v.placedAtEnd(player)) return@collect
        // What a phone asked for next (Remote.kt) takes its place, rather than the next episode.
        if (it && store.remoteHost.next != null) { store.watchedIn(s, s.episodes[s.index], player.durationMs, player.durationMs); if (store.remoteHost.ended()) return@collect }
        // The feed's episode 1 played to its end: its title is gone into and goes on to episode 2; one of a single episode, on to the next title.
        val f = feed
        if (it && f != null && !f.inside && !store.party.followsOnly) {
            val more = f.lineOf(s.title)?.let { l -> l.indexOfFirst { e -> e.data == s.episodes[s.index].data } + 1 in 1 until l.size } == true
            if (!more || !goInside()) { if (s.index + 1 < s.episodes.size && v.goesOn) { if (store.platform.playsUnseen) playOnUnseen(s.index + 1) else if (store.platform.hasTouch) slideOn++ else go(nextAt()) }; return@collect }
        }
        // The last of a title gone into: back to the feed, on to its next title. One not from Swipe closes the player, as any title does, below.
        if (it && f != null && f.inside && !f.solo && s.index + 1 >= s.episodes.size && !store.party.followsOnly) { store.watchedIn(s, s.episodes[s.index], player.durationMs, player.durationMs); if (v.goesOn) leaveInside(onward = true); return@collect }
        if (it && store.party.followsOnly) store.watchedIn(s, s.episodes[s.index], player.durationMs, player.durationMs) else if (it) { store.watchedIn(s, s.episodes[s.index], player.durationMs, player.durationMs); if (!s.preview) store.downloads.watched(s.title, s.episodes[s.index].data, s.episodes.drop(s.index + 1)); if (s.index + 1 < s.episodes.size && v.goesOn && !noNext) { if (store.platform.playsUnseen) { if (player.shape != Way.Tall && feed == null) still.playedOn(); playOnUnseen(nextAt()) } else if (store.platform.hasTouch && (player.shape == Way.Tall || feed != null)) slideOn++ else { still.playedOn(); go(nextAt()) } } else if (v.staysAtEnd()) v.stopped = opens else nav.pop() } } }
    // In Keep watching once it has loaded: one that won't play never is. Until then the time is the last video's.
    LaunchedEffect(player) { snapshotFlow { player.showing to player.local }.collect { (on, _) -> if (on) { if (trying?.back != attempt) { proving = trying; trying = null }; if (switched?.back != attempt) switched = null; quietly = null; error = null; waitingLate = null; val e = s.episodes[s.index]; loaded = e.id; if (keeps()) store.openedIn(s, e); streams?.let { l -> (player.castStream ?: l.links.getOrNull(attempt.stream))?.takeIf { it.url != lent }?.let { playedLast = it; if (!s.unkept) { store.pickedFor(s.title, it, origin[it.url], picked); store.playedWith(s.title, e.data, it, l.subtitles) }; judge(it, true); store.streamPlayed(it, s.title.type ?: details?.title?.type); origin.remove(it.url)?.let { from -> v.cameFrom = it.url to from; store.worked.played(from, kindOf(s.title.type ?: details?.title?.type)) } } } } } }
    }
    KeepsPlace(player, s) { s.episodes[s.index].takeIf { loaded == it.id && keeps() } }
    // Time spent watching, for the profile's page: added a minute at a time, and what is left of it on leaving.
    val seen = remember { longArrayOf(0) }
    Own {
    LaunchedEffect(Unit) { while (true) { delay(10_000); if (player.playing && !s.preview) { seen[0] += 10_000; if (seen[0] >= 60_000 && store.isHere(s.whose)) { store.addWatched(seen[0], s.title); seen[0] = 0 } } } }
    DisposableEffect(Unit) { onDispose { if (store.isHere(s.whose)) store.addWatched(seen[0], s.title); seen[0] = 0 } }
    // While it is open, places go up every quarter of an hour, and at once on leaving (Sync.PLAYING_EVERY).
    DisposableEffect(Unit) { store.sync.playing++; onDispose { store.sync.playing-- } }
    // Told to the trackers of this profile, a sitting at a time.
    DisposableEffect(episode.data) {
        val e = s.episodes[s.index]
        val sitting = Viewing(store.trackers, store.scope, "${store.platform.now()}-${e.id}") { store.watchOf(s.title, details ?: store.known(s.title), s.episodes[s.index].takeIf { it.data == e.data } ?: e, s.episodes.size == 1 && s.episodes.firstOrNull()?.number == null && e.number == null) }
        val job = scope.launch { while (true) { delay(1000); if (loaded == e.id && player.showing && keeps() && store.isHere(s.whose)) { if (player.playing) sitting.playing(player.positionMs, player.durationMs) else if (!player.buffering && !player.ended) sitting.paused() } } }
        onDispose { job.cancel(); sitting.finish() }
    }
    // Shown on Discord, where it runs beside the app.
    if (store.platform.tellsDiscord) DisposableEffect(episode.data, prefs.discord) {
        val e = s.episodes[s.index]; val one = s.episodes.size == 1 && e.number == null
        val job = scope.launch { while (true) {
            store.platform.showing(if (prefs.discord && !store.adult && !s.unkept && !s.title.trailer && !s.title.onDevice && loaded == e.id && player.showing && !player.ended) showing(s.title, e.takeUnless { one }, player.playing || player.buffering, player.positionMs, player.durationMs, store.platform.now()) else null)
            delay(1000)
        } }
        onDispose { job.cancel(); store.platform.showing(null) }
    }
    DisposableEffect(mini) { store.platform.fullScreen(!mini); onDispose { store.platform.fullScreen(false) } }
    // A swipe's brightness is the player's alone: the system's comes back as it closes, for the rest of the app.
    DisposableEffect(Unit) { onDispose { store.platform.brightness(null) } }
    LaunchedEffect(mini) { if (mini) { store.platform.brightness(null); level.lit() } }
    DisposableEffect(Unit) { onDispose {
        if (!away && player.showing && loaded == s.episodes[s.index].id && keeps()) store.watchedIn(s, s.episodes[s.index], player.positionMs, player.durationMs); player.release(); poolNow.filter { it !== player.local }.forEach { it.release() }
        // Where it was left goes up now, not with places' slower turn (Sync.turn): another device may go on from there.
        if (store.sync.on) store.scope.launch { store.sync.run() }
        // Played and kept: where it waits, if that is another category.
        if (loaded != null) store.scope.launch { delay(400); if (store.isHere(s.whose)) store.leftPlayer(s.title) }
    } }
    }
    // Keyed on going, not playing: a seek's loading (playing a moment false) mustn't bring the controls up.
    // A stream starting to play (after the streams were asked for, or the next one tried) does so without the controls coming up, as a person asked:
    // until anything is touched, the first going of what is shown keeps them away. Paused or stopped, they come up as before.
    var fresh by v::fresh
    Own {
    LaunchedEffect(player.showing) { if (!player.showing) fresh = true }
    // A stream shown: what it really is, by its own sizes, rather than what its name said. A quality chosen that it doesn't have
    // (4K asked, its "4K" a playlist of 1080p at most): the next stream that says it, still in the short while, else it plays on as it is, said.
    LaunchedEffect(player) { snapshotFlow { Triple(player.showing, player.height, player.heights) }.collect { (on, h, hs) ->
        if (!on || h <= 0) return@collect
        val list = streams ?: return@collect
        val l = list.links.getOrNull(attempt.stream) ?: return@collect
        val top = named((hs + h).max(), player.ratio).takeIf { it > 0 } ?: return@collect
        sized[l.url] = top
        val t = proving ?: return@collect
        proving = null
        if (attempt == t.back || qualityStep(top) >= t.step) return@collect
        val name = heightName(t.step) ?: ""
        val q = qualities(seen(list).links, emptyList()).firstOrNull { it.step == t.step }
        val next = q?.let { qualityOrder(list.links, it, tried.map { a -> a.stream }.toSet() + attempt.stream, t.back.stream, sourceOf(l), ::sourceOf).firstOrNull { n -> canTry(list.links[n]) } }
        if (next != null && store.platform.now() - t.began < QUALITY_TRY_MS) { trying = t; quietly = tr("Switching to {1}…", name); start(list, Attempt(next, false), player.positionMs, cap = t.step); return@collect }
        want = t.was; store.notice = tr("{1} isn't available right now", name)
    } }
    // Another player taking over (the next short drama's episode, swiped to or played on) starts as one opened does: without the controls.
    LaunchedEffect(player.local) { fresh = true }
    LaunchedEffect(Unit) { snapshotFlow { touched to menu }.drop(1).collect { fresh = false } }
    // Paused for nobody answering, then played by the player's own Play: gone on.
    LaunchedEffect(player.playing) { if (player.playing && still.paused) still.goneOn() }
    // Each press changes [touched], [glance] and [aim]: read in effects of their own ([Own]), so that a press runs them again, not the
    // whole player (on the projector, a press of the remote's seek drew 15 frames, 84 of 252 late on the app's own thread).
    Own { LaunchedEffect(touched, player.going, player.ended, player.showing, menu, store.platform.floating, v.isEarly(player)) {
        val back = v.floated && !store.platform.floating; v.floated = store.platform.floating
        // Up from the first moment, before the picture (While a video opens: Player); then on for as long as after a touch, not gone as it comes.
        if (v.barsEarly(v.isEarly(player))) { controls = v.mayRise; return@LaunchedEffect }
        // Swipe's feed: never the player's controls, not even for the moment a mouse moving brought them (they flickered over it).
        // Paused by something other than a tap (a headset, a call) with everything hidden by itself: shown again; not for the moment between two titles.
        if (feed != null) { controls = false; if (v.clean && player.showing && !player.going && !player.ended) { delay(400); bare = false }; return@LaunchedEffect }
        if (fresh && v.barsUp < 0 && player.showing && player.going && !player.ended && !menu) { fresh = false; controls = false; return@LaunchedEffect }
        // Ended where the next opens at once: not for the moment between.
        if (player.ended && !menu && s.index + 1 < s.episodes.size && v.goesOn && !noNext && !store.party.followsOnly) return@LaunchedEffect
        // Whole again from the floating window, playing: the picture alone, as nothing was touched (the owner, on an iPhone). Paused, its controls.
        if (back && player.showing && player.going && !player.ended && !menu) { controls = false; return@LaunchedEffect }
        controls = v.mayRise; if (player.going && !player.ended && !menu) { delay(if (inBar) 6000 else 3200); controls = false; v.barsUp = -1 }
    } }
    // On a computer a click gives its button the focus, which goes with the controls as they hide: the keys back to the player.
    // Swipe's feed has its own few keys, always there ([FeedControls]): never the player's.
    if (feed != null) LaunchedEffect(controls) { if (controls) controls = false }
    LaunchedEffect(controls) { if (!controls && !menu && (inBar || store.platform.hasWindow && error == null && nav.beside == null)) { inBar = false; root.take() } }
    // Up next gone from a television's screen: the keys back to the player.
    LaunchedEffect(v.unheld, nav.closedSheet) { if (v.unheld + nav.closedSheet > 0 && nav.sheet == null && nav.placesFor == null && !store.platform.hasTouch && !store.platform.hasWindow && !menu && !inBar && !epSheet.open && error == null) root.take() }
    LaunchedEffect(hint) { if (hint != null) { delay(if (hint == tr("The host controls playback")) 2200 else 900); hint = null } }
    // A television's bars before the picture: a remote is on the streams' button. As the picture comes the keys are the player's again, where the bar wasn't used.
    val remoteEarly = v.isEarly(player) && !store.platform.hasTouch && !store.platform.hasWindow && !mini
    LaunchedEffect(menu, error, nav.beside, remoteEarly) {
        if (menu || error != null || nav.beside != null) return@LaunchedEffect
        val from = openedFrom; openedFrom = null
        // Closed with a remote or keys: back on the button that opened it; else the keys are the player's, out of the bar.
        if (from != null && modes.inputMode == androidx.compose.ui.input.InputMode.Keyboard && (player.showing || v.isEarly(player)) && openers.at(from).take()) return@LaunchedEffect
        if (remoteEarly) { if (openers.toSources() || bar.take()) { inBar = true; return@LaunchedEffect } }
        else if (v.barsUp in 0 until touched && inBar && from == null) return@LaunchedEffect
        inBar = false; root.take()
    }
    }
    // A phone lies down for a wide video, and stands for a tall one or where it is told to.
    // Shorts stand from the start, while it opens, as their videos are tall; a wide one among them lies down as it shows.
    var way by v::way
    // Opened the way chosen in Settings (issue 32), it stays so, as one turned by hand does.
    var held by v::held
    // Short ones (a drama told a minute or two at a time): the next one's streams are asked for well before its end, from the start of
    // one of under 2.5 minutes, so it opens at once when swiped to or played on. Kept for 3 minutes ([Store.streams]).
    val shortNext by remember { derivedStateOf { player.showing && player.durationMs in 1..300_000 && player.durationMs - player.positionMs < 150_000 } }
    Own {
    LaunchedEffect(shortNext, s.index, way) { if (shortNext && (way == Way.Tall || v.goesOn) && !store.party.followsOnly) s.episodes.getOrNull(s.index + 1)?.let { store.prepare(titleOf(s.index + 1), it.data) } }
    // In the feed, this title's episode 2 too: played on into, it is gone into ([goInside]).
    LaunchedEffect(shortNext, s.index, feed?.inside) { if (shortNext && feed?.inside == false && v.goesOn) feed.lineOf(s.title)?.let { l -> l.getOrNull(l.indexOfFirst { it.data == episode.data } + 1) }?.let { store.prepare(s.title, it.data) } }
    }
    if (store.platform.hasTouch) {
        LaunchedEffect(way, prefs.turn, held, mini) { store.askTurn(if (!mini && (prefs.turn || held)) way else null) }
        LaunchedEffect(player) { snapshotFlow { if (player.showing) player.shape else null }.collect { x -> if (x != null) { if (x == Way.Tall) nav.tall += s.title.key else nav.tall -= s.title.key; if (!held && (feed == null || feed.solo)) way = x } } }
        DisposableEffect(Unit) { onDispose { store.askTurn(null) } }
    }
    // A mouse and keys rather than fingers or a remote.
    val desk = store.platform.hasWindow
    val loudness = rememberPlayerSound(store, player, level)
    fun louder(by: Float) = loudness.louder(by)
    // The phone's own buttons, where the player says the volume itself (an iPhone keeps its box away while the player is open).
    LaunchedEffect(Unit) { snapshotFlow { store.platform.keyedVolume }.drop(1).collect { v -> if (v != null) level.show(Swipe.Volume, v) } }
    if (desk) DisposableEffect(Unit) { onDispose { store.platform.unfloat(); if (store.platform.full && !store.prefs.fullScreen) store.platform.toggleFull() } }
    var locked by v::locked
    // A click brings the controls (Prefs.clickControls): the mouse moving shows the pointer for a while, not them.
    var stirred by v::stirred
    var stirring by v::stirring
    LaunchedEffect(stirred) { if (stirred > 0) { stirring = true; delay(2500); stirring = false } }
    // Casting: the TVs on this Wi-Fi are looked for while the page is open; the list of them, where the person chooses one.
    var castList by v::castList
    fun castAbout() = s.episodes[s.index].let { e -> CastAbout(s.title.name, if (e.number != null) e.full() else null, s.art ?: details?.background ?: s.title.poster, player.subtitleTracks.firstOrNull { it.on }?.lang, others = streams?.links.orEmpty()) }
    Own {
    DisposableEffect(caster) { caster?.look(true); onDispose { caster?.look(false) } }
    LaunchedEffect(player) { player.about = { castAbout() } }
    }
    CastOutcomes(player)
    // Back from a title gone into in the feed: the feed again, on its next title.
    Own {
    store.platform.BackHandler(!mini && feed?.inside == true) { leaveInside() }
    // A remote in Swipe's buttons: Back gives the keys to the video again (up and down along the feed), before it leaves anything.
    store.platform.BackHandler(!mini && feed != null && feedFocus) { feedFocus = false; root.requestFocus() }
    store.platform.BackHandler(castList && !mini) { castList = false }
    }
    var fast by v::fast
    Own {
    store.platform.BackHandler(!mini && (menu || upNext || upscaleHint.shown || (controls && (player.playing || inBar) && player.showing))) { if (quick != null) { quick = null; touched++ } else if (menu) panel = null else if (upNext) noNext = true else if (upscaleHint.shown) upscaleHint.close() else controls = false }

    // Locked, only its own button opens it.
    store.platform.BackHandler(locked && !mini) { touched++ }
    // Swipe's episodes open: Back closes them first.
    store.platform.BackHandler(!mini && epSheet.open) { epSheet.close() }
    // Closed with a remote or keys: the player has them again.
    LaunchedEffect(epSheet.open) { if (!epSheet.open && !store.platform.hasTouch) { delay(30); runCatching { root.requestFocus() } } }
    }

    // Presses add up, and the video moves once they stop: a jump for each would drop one download after another.
    var aim by v::aim
    val party = store.party
    // A guest who only follows is told so.
    fun mine(): Boolean { if (party.followsOnly) hint = tr("The host controls playback"); return !party.followsOnly }
    fun toggle() { if (mine()) { if (v.isEarly(player)) v.holdOrGo(player) else player.toggle() } }
    // To the very place let go at: whole pictures can be many seconds apart, and the nearest one before is a good part of a short's
    // minute or two back (the owner: dragged on, it went backwards). A film on a TV goes to the nearest, which shows sooner there.
    fun seek(ms: Long) { if (mine()) { if (feed != null || !store.platform.isTv) player.seekExactly(ms) else player.seekTo(ms); party.seekBegan(ms / 1000.0) } }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val inParty = remember { object : PartyPlayer {
        val went = LinkedHashMap<Int, Double>(); var wanted: Pair<PartyCut, Streams?>? = null
        fun film() = s.episodes.size == 1 && s.episodes[s.index].number == null
        override val media get() = store.partyMedia(s.title, s.episodes[s.index], film())
        override val local get() = PartyLocal((if (aim >= 0) aim else player.liveMs) / 1000.0, player.going && !player.ended, streams == null || !player.showing || error != null || player.buffering && player.going, aim >= 0 && player.going, player.ended, player.speed)
        override val foreground get() = life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) || store.platform.playsUnseen
        override val cut get() = streams?.links?.getOrNull(attempt.stream)?.takeIf { player.showing && player.durationMs > 0 }?.let { PartyCut(it.name.take(80).trim(), kotlin.math.round(player.durationMs / 1000.0)) }
        override fun attempt(wanted: PartyCut): Boolean {
            val list = streams ?: return false; val now = cut ?: return false
            if (this.wanted != wanted to list) { this.wanted = wanted to list; went.clear() }
            went[attempt.stream] = now.length
            val left = list.links.indices.filter { it !in went }; val names = went.keys.map { list.links[it].name }.toSet()
            val next = left.firstOrNull { list.links[it].name.take(80).trim() == wanted.stream } ?: left.firstOrNull { list.links[it].name !in names } ?: left.firstOrNull()
            if (next != null && went.size <= 5) { start(list, Attempt(next, store.prefs.software), player.liveMs, true); return true }
            // None has it: the nearest of what there is.
            val best = went.minBy { kotlin.math.abs(it.value - wanted.length) }
            if (best.key != attempt.stream && kotlin.math.abs(now.length - wanted.length) - kotlin.math.abs(best.value - wanted.length) > 1) start(list, Attempt(best.key, store.prefs.software), player.liveMs, true)
            return false
        }
        override fun play(on: Boolean) { if (player.going != on) player.toggle() }
        override fun seek(seconds: Double) { aim = -1; val to = (seconds * 1000).toLong().let { if (player.durationMs > 0) it.coerceAtMost(player.durationMs) else it }; player.seekExactly(to); party.seekBegan(to / 1000.0) }
        override fun speed(to: Float) = player.changeSpeed(to)
        override fun open(m: PartyMedia): Boolean {
            if (m.movie || s.partial && s.episodes.size == 1 || normalTitle(s.title.name) != normalTitle(m.title)) return false
            val e = s.episodes.firstOrNull { token(it.data) == m.videoUrl } ?: partyEpisode(s.episodes, m) ?: return false
            party.openedFor(m, token(e.data)); go(s.episodes.indexOf(e)); return true
        }
        override val link get() = streams?.let { l -> l.links.getOrNull(attempt.stream)?.takeIf { !choosing && it.url != lent && store.lendable(it) }?.let { st ->
            PartyLink(0, st.name.take(80).trim(), st.url, st.type, st.quality, st.headers, l.subtitles.filter { (it.of == null || it.of == st.url) && it.url.startsWith("http") && !nearbyUrl(it.url) }.take(12)) } }
        override val playingUrl get() = streams?.takeIf { !choosing }?.links?.getOrNull(attempt.stream)?.url
        override fun useLink(l: PartyLink?) {
            val got = streams ?: return
            val at = player.positionMs; val now = got.links.getOrNull(attempt.stream)
            if (l == null) {
                // Back to this device's own: the first of them, where the host's plays.
                val host = lent; lent = null
                if (host == null || now?.url != host) return
                val i = got.links.indexOfFirst { it.url != host }; if (i >= 0) start(got, Attempt(i, store.prefs.software), at, true)
                return
            }
            // Put after this device's own, so where it doesn't play, the one that played comes back where it was.
            val st = l.stream()
            val with = if (got.links.any { it.url == st.url }) got else got.copy(links = got.links + st, subtitles = (got.subtitles + l.subtitles).distinctBy { it.url })
            val i = with.links.indexOfFirst { it.url == st.url }
            streams = with; lent = st.url
            switched = if (player.showing && now != null) StreamTry(attempt, at, now.name, store.platform.now()) else null
            if (switched != null) quietly = tr("Switching to the host's link…")
            start(with, Attempt(i, store.prefs.software), at, true)
        }
    } }
    Own {
    DisposableEffect(inParty) { party.attach(inParty); onDispose { party.detach(inParty) } }
    LaunchedEffect(player) { snapshotFlow { player.going to player.showing }.collect { (g, shown) -> if (shown) party.playingChanged(g) } }
    }
    var partyOn by v::partyOn
    LaunchedEffect(episode.data) { if (partyOn != null && partyOn != episode.data) party.mediaChanged(); partyOn = episode.data }
    // A seek with the controls away: the line of time alone, a moment, on no shade; where they are up, they stay.
    var glance by v::glance
    // Anything pressed, tapped or clicked (a menu opened too): Still watching? is answered, and its count starts again.
    LaunchedEffect(Unit) { snapshotFlow { Triple(touched, glance, menu) }.drop(1).collect { still.answered() } }
    var glancing by v::glancing
    val slide = remember { SeekSlide() }
    Own { LaunchedEffect(glance) { if (glance > 0) { glancing = true; delay(1100); glancing = false } } }
    // How far this run of double taps has moved, in seconds: on the glance's knob (0: a seek of another kind, its time said instead).
    var leapt by v::leapt
    fun seen(by: Int = 0) { leapt = by; if (controls) touched++ else glance++ }
    // Out of sight (an iPhone's floating window, its skip buttons) the app draws nothing, so nothing would take up the aim: sought at once.
    fun step(ms: Long, by: Int = 0) { if (player.seeks && mine()) { val to = ((if (aim >= 0) aim else player.positionMs) + ms).coerceIn(0, player.durationMs); if (store.platform.playsUnseen) seek(to) else { aim = to; seen(by) } } }
    // The small window over other apps: the video alone, with the system's own buttons.
    val floating = store.platform.floating
    val small = floating || mini
    Own {
    LaunchedEffect(attempt.software, player.showing) {
        if (attempt.software && !store.prefs.software && player.showing && !toldSoftware) { toldSoftware = true; store.notice = tr("Playing with software decoding: it uses more battery and can warm the device") }
    }
    LaunchedEffect(small) { if (small) { panel = null; quick = null; nav.party = null; controls = false; hint = null } }
    }
    // Whole again from small: its controls a moment, and the keys the player's once more.
    var wasMini by v::wasMini
    LaunchedEffect(mini) { if (mini) wasMini = true else if (wasMini) { wasMini = false; touched++; root.take() } }
    if (store.platform.canFloat) {
        LaunchedEffect(player, mini) {
            // While it plays on a TV, the picture here is still: told as paused, iOS starts no PiP of it on its own.
            snapshotFlow { val up = player.showing && error == null && !away && !mini && !player.casting; Floats(up && player.going && store.prefs.floatAway, player.going && !player.casting, player.ratio, !store.party.followsOnly, { toggle(); touched++ }, { step(it * prefs.step * 1000L) }) }
                .distinctUntilChanged { a, b -> a.auto == b.auto && a.going == b.going && a.ratio == b.ratio && a.mine == b.mine }.collect { store.platform.floats(it) }
        }
        DisposableEffect(Unit) { onDispose { store.platform.floats(null) } }
    }
    // Out of sight, window and all: nothing goes on unseen, but a video on a TV (the phone locked, another app). The party goes on without this one until it is back.
    if (!desk) DisposableEffect(life) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && !away && !store.platform.playsUnseen && !player.casting) player.pause() }
        life.addObserver(o); onDispose { life.removeObserver(o) }
    }

    // In a private space that says so: paused once another window is chosen (Alt+Tab, ⌘Tab) or the app is put away; not when it floats.
    Own {
    OnLeft(store) { if (!away && !store.platform.floating && store.pausesAway && player.going) player.pause() }

    // A step goes exactly that far: to the nearest picture that shows at once, where those are far apart, +10 s came back to where it was.
    Own { LaunchedEffect(aim) { if (aim >= 0) { delay(350); player.seekExactly(aim); party.seekBegan(aim / 1000.0); aim = -1 } } }
    LaunchedEffect(episode.data, attempt) { aim = -1 }
    }
    val isFilm = s.episodes.size == 1 && episode.number == null
    // A television's remote has no bar to go to first: its pictures are made ready as the video plays, the controls up or not.
    val remote = !store.platform.hasTouch && !desk
    if (remote && feed == null) previewsOf(player)?.let { v -> LaunchedEffect(v, player.durationMs) { while (!v.ready()) delay(500) } }
    // Joins the others, and the video goes on where it was with it chosen.
    fun add(o: Subtitle, how: String) {
        val got = streams ?: return
        val label = "${o.lang} ($how)"
        val with = got.copy(subtitles = listOf(o.copy(lang = label)) + got.subtitles.filter { it.url != o.url })
        streams = with; panel = null
        pickedSubtitle(store, nav, s, label)
        // Kept beside the link too, or it wouldn't be there when this is gone on with.
        got.links.getOrNull(pick)?.let { store.moreSubtitles(s.title, episode.data, it, with.subtitles) }
        // Put on as it plays where the player can; else opened again where it was, with it.
        chosenSubtitle = true
        handed.urls += o.url
        if (!player.addSubtitle(o.copy(lang = label))) start(with, attempt, player.positionMs, true)
    }
    // The subtitle shown, its words translated into the language chosen (asked first: they go to Google), then shown in its place as one of those added.
    var translating by v::translating
    // One inside the video translated as it plays, into this language: until another subtitle is picked or the episode changes.
    var inside by remember(episode.data) { mutableStateOf<String?>(null) }
    var insideLines by v::insideLines
    // On when the episode was last left: on again once it shows, from the same subtitle, what was translated before at once.
    Own {
    LaunchedEffect(episode.data) {
        val k = insideOn(store.platform, episode.data) ?: return@LaunchedEffect
        snapshotFlow { player.showing && player.subtitleTracks.isNotEmpty() }.first { it }
        if (inside != null) return@LaunchedEffect
        val t = kotlinx.coroutines.withTimeoutOrNull(15_000) { snapshotFlow { player.subtitleTracks.firstOrNull { it.label == k.track } }.first { it != null } } ?: return@LaunchedEffect
        chosenSubtitle = true
        if (!t.on) player.selectSubtitle(t.id)
        kotlinx.coroutines.withTimeoutOrNull(5000) { snapshotFlow { player.subtitleTracks.any { it.id == t.id && it.on } }.first { it } } ?: return@LaunchedEffect
        if (inside == null) inside = k.to
    }
    LaunchedEffect(inside, episode.data) {
        val to = inside ?: return@LaunchedEffect
        val lang = translateLanguages[to] ?: to
        store.notice = tr("Translating ahead as it plays…")
        // The player's own kept on, hidden, for its lines; the translation drawn over the video in its place.
        val ok = try {
            translateInside(store.platform, player, episode.data, to, lang) { c ->
                if (insideLines.isEmpty()) { store.notice = null; player.hideSubtitles(true) }
                insideLines = c
            }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { store.platform.note("translate: $e"); false }
        finally { player.hideSubtitles(false); insideLines = emptyList() }
        if (!ok) store.notice = tr("The subtitles couldn't be translated")
        inside = null
    }
    }
    fun pickSubtitle(t: Track?) {
        chosenSubtitle = true
        if (inside != null) { inside = null; scope.launch { insideOff(store.platform, episode.data) } }
        player.selectSubtitle(t?.id); pickedSubtitle(store, nav, s, t?.label ?: "")
    }
    fun translateShown() {
        if (translating) return
        scope.launch {
            val text = player.subtitleFile()
            if (text == null) {
                // Inside the video: read ahead as it plays, where this player can (words, not pictures).
                if (!player.readsInside()) { store.notice = tr("These subtitles can't be translated here. Find some online first"); return@launch }
                nav.sheet = Sheet(tr("Translate these subtitles?"), tr("Their words are sent to Google Translate, free and without an account; it takes a few seconds."),
                    listOf(tr("Translate into {1}", targetName(store.prefs)) to { panel = null; inside = translateTarget(store.prefs); Unit },
                        tr("Another language") to { chooseTarget(store, nav) { panel = null; inside = translateTarget(store.prefs) } }))
                return@launch
            }
            val form = subtitleForm(text)
            if (form == null) { store.notice = tr("Subtitles of this kind can't be translated"); return@launch }
            fun put(to: String, out: String) = scope.launch {
                val url = store.platform.keep("translated-$to.$form", out.encodeToByteArray())
                store.notice = null
                add(Subtitle(translateLanguages[to] ?: to, url, emptyMap(), form), tr("Translated"))
            }
            val first = translateTarget(store.prefs)
            // Translated before into this language: put on at once, nothing sent.
            keptTranslation(store.platform, text, first)?.let { put(first, it); return@launch }
            fun go(to: String = translateTarget(store.prefs)) = scope.launch {
                keptTranslation(store.platform, text, to)?.let { put(to, it); return@launch }
                translating = true; panel = null; store.notice = tr("Translating subtitles…")
                // How far it is, kept up (a notice goes in a few seconds; a film's can take some).
                var shown = 0
                val out = try { translateSubtitles(store.platform, text, to) { f -> val n = (f * 100).toInt() / 5 * 5; if (n > shown && n < 100) { shown = n; store.notice = tr("Translating subtitles… {1}%", n) } } } catch (e: CancellationException) { throw e } catch (e: Throwable) { store.platform.note("translate: $e"); null } finally { translating = false }
                if (out == null) { store.notice = tr("The subtitles couldn't be translated"); return@launch }
                // Kept for next time: the same subtitles aren't sent again, and the episode played again has it.
                try { keepTranslation(store.platform, episode.data, text, to, translateLanguages[to] ?: to, form, out) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                put(to, out)
            }
            nav.sheet = Sheet(tr("Translate these subtitles?"), tr("Their words are sent to Google Translate, free and without an account; it takes a few seconds."),
                listOf(tr("Translate into {1}", targetName(store.prefs)) to { go(first); Unit }, tr("Another language") to { chooseTarget(store, nav) { go() } }))
        }
    }
    /** A file as Subtitle 2, or none; picked by the person, it stays for this episode. */
    fun putSecond(x: Subtitle?, picked: Boolean = true) { secondSub = x; secondTrack = null; if (picked) secondPicked = true }
    /**
     * Subtitle 1, a file, translated into [to] (a [googleLanguages] code) as Subtitle 2, which shows under it: told how far it is,
     * kept for next time (asked once), and its language kept as Subtitle 2's for the next videos.
     */
    fun translateSecond(to: String) {
        if (secondProgress != null) return
        scope.launch {
            val text = player.subtitleFile()
            if (text == null) { store.notice = if (player.subtitleTracks.none { it.on }) tr("Turn on Subtitle 1 first: it is what is translated.") else tr("Subtitle 1 is part of the video here and can't be translated for Subtitle 2. Find Subtitle 1 online first"); return@launch }
            val form = subtitleForm(text) ?: run { store.notice = tr("Subtitles of this kind can't be translated"); return@launch }
            val name = tongueName(to)
            fun put(out: String) = scope.launch {
                val url = store.platform.keep("translated-$to.$form", out.encodeToByteArray())
                putSecond(Subtitle("$name (${tr("Translated")})", url, emptyMap(), form)); panel = null
                val lang = languagesOf.keys.firstOrNull { tongueFor(it) == to } ?: tongueOf(to)?.english
                store.setPrefs { it.copy(translateTo = to, subtitleToo = lang ?: it.subtitleToo) }
            }
            keptTranslation(store.platform, text, to)?.let { put(it); return@launch }
            secondProgress = 0f
            val out = try { translateSubtitles(store.platform, text, to) { f -> secondProgress = f } } catch (e: CancellationException) { throw e } catch (e: Throwable) { store.platform.note("translate: $e"); null } finally { secondProgress = null }
            if (out == null) { store.notice = tr("The subtitles couldn't be translated"); return@launch }
            try { keepTranslation(store.platform, episode.data, text, to, name, form, out) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            put(out)
        }
    }
    // A phone that controls this TV or computer (Remote.kt); on a phone, how what a screen gave it goes.
    RemoteHook(store, remember(episode.data) { object : RemotePlayer {
        override val shown get() = s
        override val its get() = player
        override val offered get() = streams
        override val chosen get() = if (choosing) -1 else attempt.stream
        override val failed get() = error
        override val loading get() = streams == null || !player.showing || player.buffering && player.going
        override fun turn() { touched++; toggle() }
        override fun moveTo(ms: Long) { aim = -1; seek(if (player.durationMs > 0) ms.coerceAtMost(player.durationMs) else ms) }
        override fun episode(i: Int) { if (mine()) go(i) }
        override fun chooseStream(i: Int) { streams?.let { start(it, Attempt(i, store.prefs.software), player.liveMs, true) } }
        override fun subtitle(id: String?) { pickSubtitle(player.subtitleTracks.firstOrNull { it.id == id }) }
        override fun audio(id: String) { chosenAudio = true; player.selectAudio(id) }
        override val seconds get() = remoteSeconds(player, keptHere, streams, pick, secondSub, secondTrack)
        override val second: String? get() = secondSub?.lang ?: secondTrack?.let { id -> player.subtitleTracks.firstOrNull { it.id == id }?.label }
        override fun subtitleTwo(id: String?) { val track = id?.takeIf { it.startsWith("t") }?.drop(1); val sub = secondNamed(keptHere, streams, pick, secondSub, id); if (id != null && track == null && sub == null) return
            val name: String? = sub?.lang ?: player.subtitleTracks.firstOrNull { it.id == track }?.label
            secondSub = sub; secondTrack = track; secondPicked = true; if (!s.unkept) keepSecond(store, id != null, name) }
        override val translates get() = !s.unkept
        override val translating get() = secondProgress
        override fun translateTwo(to: String) = translateSecond(to)
    } })
    // The second, of its language where none was picked: once what this stream brings is known, and as more come.
    // Worked out again only as these change: each of them is a look at every subtitle's address, and the player is composed again often.
    val secondFrom = remember(keptHere, streams, pick) { secondChoices(keptHere, streams?.subtitles.orEmpty(), streams?.links?.getOrNull(pick)) }
    // Those inside the stream this player can keep on as Subtitle 2.
    val secondTracks = player.subtitleTracks.filter { player.canBeSecond(it) }
    Own {
    LaunchedEffect(secondFrom, secondTracks, prefs.subtitleToo, secondPicked) {
        if (secondPicked) return@LaunchedEffect
        val lang = prefs.subtitleToo
        if (lang == null) { secondSub = null; secondTrack = null; return@LaunchedEffect }
        // A file in its language, else a track inside in it (not the one Subtitle 1 shows).
        secondIn(secondFrom, lang)?.let { if (it.url != secondSub?.url) putSecond(it, false); return@LaunchedEffect }
        choose(secondTracks.filter { !it.on }, lang, or = false)?.let { if (it.id != secondTrack) { secondSub = null; secondTrack = it.id } }
    }
    // A track inside: kept on by the player, again as the stream opens again; its line read as it plays.
    LaunchedEffect(secondTrack, player, opens) {
        secondLine = null
        val id = secondTrack ?: run { player.selectSecond(null); return@LaunchedEffect }
        snapshotFlow { player.subtitleTracks.any { it.id == id } }.first { it }
        player.selectSecond(id)
        while (true) { secondLine = player.secondLine(); delay(120) }
    }
    LaunchedEffect(secondSub) {
        secondCues = emptyList()
        val x = secondSub ?: return@LaunchedEffect
        val cues = subtitleText(store.platform, x, streams?.links?.getOrNull(pick))?.let(::cuesIn).orEmpty()
        if (cues.isEmpty()) { store.notice = tr("Subtitle 2 couldn't be read"); if (secondPicked) secondSub = null; return@LaunchedEffect }
        secondCues = cues
    }
    }
    fun take(x: Skip) { if (x.kind == SkipKind.Credits && s.index + 1 < s.episodes.size) finish() else if (mine()) { skipped = x; aim = -1; seek(x.toMs) } }
    // Kinds chosen to skip without asking: once each, as playing reaches it; one gone back into stays. Credits go on to the next episode only where it plays by itself and nothing comes after them: a scene there is gone to. Not for those following a party's host.
    LaunchedEffect(skip, player.playing) {
        val x = skip ?: return@LaunchedEffect
        if (!player.playing || party.followsOnly || !skipsItself(x, player.positionMs, player.durationMs, store.prefs.autoSkip, skipped)) return@LaunchedEffect
        skipped = x
        if (x.kind == SkipKind.Credits && endsWith(x, player.durationMs) && hasNext && v.goesOn && !noNext) { still.playedOn(); finish() }
        else { aim = -1; seek(x.toMs); hint = when (x.kind) { SkipKind.Intro -> tr("Intro skipped"); SkipKind.Recap -> tr("Recap skipped"); SkipKind.Credits -> tr("Credits skipped") } }
    }
    // Its age rating and logo, for its start and a pause: the source's, else TMDB's by the ids it goes by.
    // Its logo found before on this device ([TitleLogos]) at once, for the bar's title too.
    val rated by produceState<Pair<String?, String?>>(null to store.explore.logos.of(s.title.key)?.ifEmpty { null }, details) {
        val d = details ?: return@produceState
        value = d.rating to (d.logo ?: value.second)
        if (d.rating == null || d.logo == null) {
            val got = store.ratingOf(s.title, d, try { store.idsOf(s.title, d, isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.ids })
            value = got.first to (got.second ?: value.second)
            if (got.second != null) store.explore.logos.keep(s.title.key, got.second)
        }
    }
    // What is in it, by IMDb's parents guide, where it is to be shown in place of the age rating alone (Settings → Player): null until it answers.
    val advice by produceState<List<Pair<String, Int>>?>(null, details, prefs.startRating, prefs.startAdvice) {
        val d = details ?: return@produceState
        if (!prefs.startRating || !prefs.startAdvice || s.title.explored || s.title.read || s.title.type == "Live") { value = emptyList(); return@produceState }
        val ids = try { store.idsOf(s.title, d, isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.ids }
        // A source that names it by TMDB's id alone: IMDb's, from TMDB.
        val imdb = store.found(s.title)?.imdb ?: ids["imdb"]?.takeIf { it.startsWith("tt") }
            ?: ids["tmdb"]?.let { try { store.explore.imdbOf(it, isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
        value = imdb?.let { try { kotlinx.coroutines.withTimeoutOrNull(8000) { store.trailers.advice(it) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }.orEmpty()
    }
    // The rating a moment as each episode starts; not where it came too late for its start.
    var ratedFor by v::ratedFor
    var ratingUp by v::ratingUp
    // Where the controls' title at the top ends (its logo, its facts, a phone's keys under it), in the window: the rating as it starts goes below it while they show. 0 with none.
    var barFoot by v::barFoot
    // Where the controls' title starts across, while they show at the top: the rating alone goes below it, in line with it.
    var titleAt by v::titleAt
    var showingAt by v::showingAt
    Own {
    LaunchedEffect(episode.data, player.showing) { if (player.showing) showingAt = store.platform.now() }
    LaunchedEffect(episode.data, player.showing, prefs.startRating, prefs.startAdvice) {
        // Not over Shorts, swiped through a minute at a time.
        if (!prefs.startRating || feed != null || !player.showing || ratedFor == episode.data) return@LaunchedEffect
        // Its rating or what is in it, within 20 seconds of the picture; IMDb waited for 6 seconds more than the rating, then the rating alone.
        kotlinx.coroutines.withTimeoutOrNull(showingAt + 20_000 - store.platform.now()) { snapshotFlow { rated.first != null || !advice.isNullOrEmpty() }.first { it } } ?: return@LaunchedEffect
        if (prefs.startAdvice && advice == null) kotlinx.coroutines.withTimeoutOrNull(6000) { snapshotFlow { advice }.first { it != null } }
        ratedFor = episode.data
        try { delay(800); ratingUp = true; delay(5500) } finally { ratingUp = false }
    }
    }
    // Paused a while, untouched: what it is, over the picture, in place of the controls. A touch, the mouse or a key brings them back.
    var resting by v::resting
    Own { LaunchedEffect(player.playing, player.buffering, player.showing, player.ended, touched, glance, menu, error, locked, small, upNext, prefs.pauseDetails) {
        resting = false
        // Not over Shorts: a pause there (the episodes' sheet, the page that waits for the next) is no time for its details.
        if (!prefs.pauseDetails || feed != null || player.playing || player.buffering || !player.showing || player.ended || menu || error != null || locked || small || upNext) return@LaunchedEffect
        delay(prefs.orders.pauseAfter * 1000L); resting = true; controls = false; inBar = false
    } }
    // A bookmark at this moment (a couple of seconds back: what was pressed for was already on screen), or the one near it taken away.
    // Not of Live TV.
    val kept = store.bookmarks(s.title).filter { it.second.data == episode.data }
    val keptNear = kept.firstOrNull { kotlin.math.abs(it.second.ms - player.positionMs) <= BOOKMARK_NEAR_MS }
    val canMark = player.showing && s.title.canBeMarked
    fun mark() {
        if (!canMark) return
        val near = kept.firstOrNull { kotlin.math.abs(it.second.ms - player.positionMs) <= BOOKMARK_NEAR_MS }
        if (near != null) { store.removeBookmark(near.first); store.notice = tr("Bookmark removed"); return }
        markHere(store, nav, Bookmark(s.title, episode.data, episode.name, episode.season, episode.number, ms = (player.positionMs - 2000).coerceAtLeast(0)), player = player)
        touched++
    }
    // The player's keys: from its focus, or from the window where a key found nothing focused (desktop, platform.loose).
    fun keys(e: KeyEvent): Boolean =
        // The panel or the watch party open, an arrow is never a seek or the sound: from the bar behind it or from nowhere (a computer's window) it
        // goes into it; from within it (one at its end the window hands back) it is the window's to move the focus with.
        if ((panel != null || nav.beside != null) && e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) e.type == KeyEventType.KeyDown && PanelArrows.take?.invoke() == true
        // Swipe's episodes open: the keys are theirs, to move through them (Back closes them).
        else if (epSheet.open) false
        else if (menu || error != null || e.type != KeyEventType.KeyDown) false
        // Locked on a computer: L opens it, other keys only show its button (the system's own, with a modifier, still go through).
        else if (desk && e.key == Key.L && !e.isMetaPressed && !e.isCtrlPressed && !e.isAltPressed) { locked = !locked; touched++; true }
        else if (locked && desk) { if (e.isMetaPressed || e.isCtrlPressed || e.isAltPressed) false else { touched++; true } }
        // The person's own, from their input.conf or a script of theirs, before the player's.
        else if (OwnMpvNow.key(e, desk)) true
        // A remote going along the bar's buttons is using the player: the bar stays, and no "You're watching" comes over it meanwhile.
        // Not Back: it puts the bar away, and counted as a use of it brought it straight back, press after press (Telegram 2364).
        else if (inBar) { if (e.key != Key.Back) touched++; if (e.key == Key.DirectionUp) { inBar = false; if (!s.toPill()) root.requestFocus(); true } else false }
        // A remote in Swipe's buttons: its arrows and OK are theirs (Back gives it back to the video).
        else if (s.pillOn || feed != null && feedFocus) false
        // Swipe's feed with a remote: left takes it into its buttons (Back, the source, My list, More…; the title's bar below them), showing them if hidden.
        else if (feed != null && !desk && !small && e.key == Key.DirectionLeft && player.showing) { bare = false; toFeedKeys = true; true }
        // Swipe's feed with its controls hidden: a key other than up and down (which go along it) and the sound's brings them back. Not on a phone
        // or tablet: there only the eye beside the bar does, and a key is what it is with them shown (Du5ht: the volume's first press only showed them).
        else if (feed != null && bare && (desk || !store.platform.hasTouch) && !e.key.ofSound && e.key !in setOf(Key.DirectionUp, Key.DirectionDown, Key.PageUp, Key.PageDown)) { bare = false; true }
        // Swipe's feed: down and up go along it (or a title gone into's episodes); right goes into the title.
        else if (feed != null && (e.key == Key.DirectionDown || e.key == Key.PageDown)) { if (hasNext && mine()) go(s.index + 1) else if (!feed.inside && !feed.done) hint = tr("Finding the next one…"); true }
        else if (feed != null && (e.key == Key.DirectionUp || e.key == Key.PageUp)) { if (s.index > 0 && mine()) go(s.index - 1); true }
        else if (feed != null && !feed.inside && e.key == Key.DirectionRight && player.showing) { goInside(); true }
        // Gone into, right again opens its episodes.
        else if (feed != null && feed.inside && e.key == Key.DirectionRight && player.showing && !small) { epSheet.open = true; true }
        else if (desk && (e.key == Key.F || e.key == Key.F11)) { store.platform.toggleFull(); true }
        else if (desk && e.key == Key.M) { loudness.mute(); true }
        else if (desk && e.key == Key.B && canMark) { mark(); true }
        else if (desk && (e.key == Key.DirectionUp || e.key == Key.DirectionDown)) { louder(if (e.key == Key.DirectionUp) .05f else -.05f); true }
        else if (desk && e.key == Key.N) { if (hasNext && mine()) go(nextAt()); true }
        // Larger and smaller by the steps of Zoom, 0 as it was.
        else if (desk && !small && player.showing && (e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd)) { zoomTo(Zoom(Zoom.steps.firstOrNull { it > zoom.scale + .01f } ?: Zoom.MOST)); true }
        else if (desk && !small && player.showing && (e.key == Key.Minus || e.key == Key.NumPadSubtract)) { zoomTo(Zoom(Zoom.steps.lastOrNull { it < zoom.scale - .01f } ?: 1f)); true }
        else if (desk && !small && e.key == Key.Zero && zoom.on) { zoomTo(Zoom()); true }
        // The bars are there before the picture: nowhere to seek to yet, the rest as ever.
        else if (v.isEarly(player) && e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.MediaRewind, Key.MediaFastForward)) true
        else if (!player.showing && !v.isEarly(player) && e.key != Key.DirectionDown && e.key != Key.Menu) false else when (e.key) {
            Key.DirectionLeft, Key.MediaRewind -> { step(-prefs.step * 1000L); true }
            Key.DirectionRight, Key.MediaFastForward -> { step(prefs.step * 1000L); true }
            Key.DirectionCenter, Key.Enter -> {
                val x = skip
                if (upNext) finish() else if (upscaleHint.shown) upscaleHint.turnOn(store) else if (x != null && !controls) take(x) else { toggle(); touched++ }
                true
            }
            Key.Spacebar, Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { toggle(); touched++; true }
            Key.MediaNext -> { if (hasNext && mine()) go(nextAt()); true }
            Key.DirectionDown -> { if (!player.showing && !v.isEarly(player)) panel = Panel.Sources else { touched++; controls = true; inBar = true }; true }
            Key.Menu -> { panel = if (v.isEarly(player)) Panel.Sources else lastPanel; true }
            Key.DirectionUp -> { if (!s.toPill()) touched++; true }
            else -> false
        }
    if (desk && !mini) {
        val now by rememberUpdatedState<(KeyEvent) -> Boolean>(::keys)
        DisposableEffect(Unit) {
            val fallback: (KeyEvent) -> Boolean = { e -> (nav.surfKeys?.invoke(e) == true || now(e)).also { if (it) runCatching { root.requestFocus() } } }
            store.platform.loose = fallback; onDispose { if (store.platform.loose === fallback) store.platform.loose = null }
        }
    }
    // While it opens, the wheel and a finger go through the streams being tried, not the sound or the light (as two people asked).
    val openingNow by rememberUpdatedState(error == null && (streams == null || !player.showing))
    // How far a finger has drawn the next episode (up, below zero) or the one before (down) over this one; let go past a fifth, or flicked, it goes there.
    var flip by v::flip
    // The slide settling a swipe (caught by the next finger), and the page that waits past the last title found ([FeedFlip]).
    val swipe = remember { FeedFlip() }
    LaunchedEffect(player) { snapshotFlow { player.showing to player.local }.collect { (on, _) -> if (on) flipped = false } }
    // Swipe's feed goes through as such videos are, wherever it plays (a remote's or a keyboard's up and down there).
    // Else only a tall video does: an ordinary episode watched on a phone held upright keeps the light and the sound across its halves (issue 47).
    val flips by rememberUpdatedState((store.platform.hasTouch && way == Way.Tall && s.title.key in nav.tall || feed != null) && s.episodes.size > 1)
    Own {
    LaunchedEffect(flips) { if (flips && !weak) morePlayers = true }
    // Once this one plays, the next is readied in a player not in use (else in the one that held the episode before); where there is none
    // (low on memory, cast, in a watch party, another app playing), only its streams are asked for, so a swipe finds them waiting.
    // Swipe's feed readies the one after the next too, in the player the one before held (on Wi-Fi, with memory to spare): swiped fast,
    // the next is still waiting. Only once this one shows: begun beside it, Swipe's first video came slowly, and was given up (the owner).
    LaunchedEffect(s.index, flips, player.showing, pool.size, player.local, player.casting) {
        if (!flips || !player.showing) return@LaunchedEffect
        val next = s.episodes.getOrNull(s.index + 1)
        val before = s.episodes.getOrNull(s.index - 1)?.data
        val two = feedTwo()?.data
        val after = s.episodes.getOrNull(s.index + 2)?.takeIf { feed != null && !feed.inside && !weak && !store.platform.metered }
        waiting = waiting.filter { (it.data == next?.data || it.data == before || it.data == two || it.data == after?.data) && it.player !== player.local && it.player.failure == null }
        next ?: return@LaunchedEffect
        for ((k, e) in listOfNotNull(next, after).withIndex()) {
            val t = titleOf(s.index + 1 + k)
            if (pool.size < 2 || player.casting || store.party.active || otherApp != null) { if (feed?.streamsFor(t, e.data) == null) store.prepare(t, e.data); continue }
            if (waiting.any { it.data == e.data }) continue
            // The torrent that plays holds the next: it goes on there, not in another player.
            if (k == 0 && pack?.takeIf { p -> streams?.links?.getOrNull(pick)?.url == p.first.url }?.let { (st, l) -> samePack(st, l, e.season, e.number) } != null) continue
            if (k == 1) {
                // The next's picture first; never over this title's episode 2, readied near its end.
                if (pool.size < 3 || waiting.any { it.data == two }) break
                kotlinx.coroutines.withTimeoutOrNull(10_000) { snapshotFlow { waiting.any { it.data == next.data && it.player.showing } }.first { it } } ?: break
                // This one's start and the next's before a third.
                delay(3_000)
            }
            val others = pool.filter { it !== player.local }
            // A free one, else the one before's: never the next's, nor episode 2's. None but this one (the pool not yet grown, or let go): nothing to ready it in.
            val keep = listOf(two, if (k == 0) after?.data else next.data)
            val p = others.firstOrNull { o -> waiting.none { it.player === o } } ?: others.firstOrNull { o -> waiting.none { it.player === o && it.data in keep } } ?: others.firstOrNull()?.takeIf { k == 0 } ?: break
            waiting = waiting.filter { it.player !== p }
            if (k == 0) delay(800)
            val got = try { streamsOf(t, e.data) } catch (x: CancellationException) { throw x } catch (_: Throwable) { break }
            val list = rank(kept(got.links, asked, prefs.hide), most)
            val l = list.firstOrNull()?.takeIf { !it.torrent } ?: break
            p.mute(true)
            p.ready(store.cached(t, e.data, l), forStream(got.subtitles, l), prefs.software, most, list)
            waiting = waiting.filter { it.player !== p } + Readied(e.data, p, got.copy(links = list))
        }
    }
    // In the feed, the title playing's episode 2 too, near episode 1's end, in the player that isn't holding the next title (the one
    // before gives way): left to play on, it is gone into and its episode 2 starts at once, as a swipe's next title does.
    LaunchedEffect(shortNext, s.index, feed?.inside, flips, pool.size, player.local, player.casting) {
        if (feed == null || feed.inside || !shortNext || !flips || !v.goesOn || pool.size < 3 || player.casting || store.party.active || otherApp != null) return@LaunchedEffect
        val two = feedTwo() ?: return@LaunchedEffect
        if (waiting.any { it.data == two.data }) return@LaunchedEffect
        // The next title first, then this.
        delay(1500)
        val nextData = s.episodes.getOrNull(s.index + 1)?.data
        val p = pool.filter { it !== player.local }.let { o -> o.firstOrNull { x -> waiting.none { it.player === x } } ?: o.firstOrNull { x -> waiting.none { it.player === x && it.data == nextData } } } ?: return@LaunchedEffect
        val got = try { streamsOf(s.title, two.data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return@LaunchedEffect }
        val list = rank(kept(got.links, asked, prefs.hide), most)
        val l = list.firstOrNull()?.takeIf { !it.torrent } ?: return@LaunchedEffect
        if (waiting.any { it.player === p && it.data == nextData }) return@LaunchedEffect
        p.mute(true)
        p.ready(store.cached(s.title, two.data, l), forStream(got.subtitles, l), prefs.software, most, list)
        waiting = waiting.filter { it.player !== p } + Readied(two.data, p, got.copy(links = list))
    }
    }
    // Swipe's feed: a title whose stream won't play here is let go of, as one found to have none is. The next, readied aside, is gone before
    // it is reached; the one on screen gives way to the next, rather than its last picture staying still while the rest are tried.
    if (feed != null) {
        LaunchedEffect(feed) {
            snapshotFlow { if (feed.inside) null else s.episodes.getOrNull(s.index + 1)?.data?.let { d -> waiting.firstOrNull { it.data == d && it.player.failure != null } } }
                .collect { r -> if (r != null && !feed.inside) { waiting = waiting - r; feed.drop(s.index + 1); s.episodes = feed.episodes() } }
        }
        LaunchedEffect(episode.data, error, feed.inside, player.showing) {
            if (feed.inside || player.showing && error == null || s.index + 1 >= s.episodes.size) return@LaunchedEffect
            // Not showing a picture after a while (its other streams and sources being tried meanwhile), or none would play.
            delay(if (error != null) 800L else FEED_GIVE_UP_MS)
            if (feed.inside || player.showing && error == null) return@LaunchedEffect
            val at = s.index; feed.drop(at); refresh = 0; lastAt = 0; flipped = true
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { s.episodes = feed.episodes(); s.index = at.coerceAtMost(s.episodes.size - 1) }
        }
    }
    // Where a swipe settles: the next (or, past the last found, the page that waits for it, this one paused), the one before, or back.
    // Caught before it got there ([caught]), it is there at once, the finger going on from where the page was.
    fun landed(by: Int, h: Float, done: Boolean) {
        swipe.settling = null; swipe.settleBy = 0
        if (by == -1 && s.index + 1 >= s.episodes.size) { if (!swipe.awaiting) { swipe.awaiting = true; player.pause() }; return }
        if (swipe.awaiting && by == 0) { swipe.awaiting = false; player.play() }
        else if (by != 0) { flipped = true; go(s.index - by); flip -= by * h }
        if (done) flip = 0f
    }
    fun caught(h: Float): Boolean { val j = swipe.settling?.takeIf { it.isActive } ?: return false; j.cancel(); landed(swipe.settleBy, h, false); return true }
    fun letGo(h: Float, quick: Boolean = false, take: Boolean = true) {
        val by = if (!take) (if (swipe.awaiting) -1 else 0) else flipTo(s, feed, swipe, flip, h, quick)
        val ok = by == 0 || swipe.awaiting || mine()
        val to = if (ok) by else 0
        swipe.settleBy = to
        swipe.settling = scope.launch {
            animate(flip, to * h, animationSpec = tween(if (to != 0) 220 else 180)) { v, _ -> flip = v }
            landed(to, h, true)
        }
    }
    // Waited for past the last found: it plays as it comes; nothing more to be found, back to the one before.
    if (feed != null) LaunchedEffect(swipe.awaiting, s.episodes.size, feed.done) {
        if (!swipe.awaiting || swipe.settling?.isActive == true) return@LaunchedEffect
        if (s.index + 1 < s.episodes.size) { swipe.awaiting = false; flipped = true; go(s.index + 1); flip = 0f }
        else if (feed.done || feed.inside) { swipe.awaiting = false; animate(flip, 0f, animationSpec = tween(220)) { v, _ -> flip = v }; player.play() }
    }
    Box(
        // Black beside a picture that doesn't fill the screen: the window has no ground of its own.
        Modifier.fillMaxSize().background(Color.Black).backAtOnce(!desk && !mini).onPreviewKeyEvent { e ->
            // Swipe's episodes open: Back closes them at once. Left to the system, a remote's first Back only took the focus off the
            // numbers (the list stayed, its first line under the chips) and it took a second to close it.
            if (epSheet.open && !mini && (e.key == Key.Back || e.key == Key.Escape)) { if (e.type == KeyEventType.KeyUp) epSheet.close(); return@onPreviewKeyEvent true }
            // Still watching? asked: any key answers it, and does nothing else (Back still goes back, the volume's still change it).
            if (still.asking && e.key != Key.Back && e.key != Key.Escape) { if (e.type == KeyEventType.KeyDown) still.answered(); return@onPreviewKeyEvent !e.key.ofSound }
            // A remote's arrows and OK leave touch mode (Android can stay in it after a video is opened from elsewhere): there the bar's buttons and the panel couldn't take the focus.
            if (e.type == KeyEventType.KeyDown && e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter) && modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            // Resting: a key only wakes it, but for those that play (and go on as they would), Back, the volume's (the system's), and a seek (it goes on, the line of time alone).
            if (resting && e.type == KeyEventType.KeyDown && e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.MediaRewind, Key.MediaFastForward) && !inBar && !locked) resting = false
            else if (resting && e.type == KeyEventType.KeyDown && !e.key.ofSound && e.key !in setOf(Key.Back, Key.Spacebar, Key.MediaPlayPause, Key.MediaPlay, Key.DirectionCenter, Key.Enter)) { resting = false; touched++; return@onPreviewKeyEvent true }
            if (e.type == KeyEventType.KeyDown) party.touched(); if (inBar && !menu && e.type == KeyEventType.KeyDown && e.key != Key.Back) touched++
            // A computer's space plays and pauses, whatever button a click left the focus on (it would press that one).
            if (desk && e.key == Key.Spacebar && e.type == KeyEventType.KeyDown && !menu && error == null && !locked && (player.showing || v.isEarly(player))) { toggle(); touched++; true } else false }.focusRequester(root).onKeyEvent { keys(it) }
.focusable(!mini).pointerInput(prefs.doubleTap, prefs.tapMiddle, prefs.holdFast, prefs.clickControls, locked, mini) {
            if (mini) return@pointerInput
            kotlinx.coroutines.coroutineScope { val taps = FingerTaps(this, viewConfiguration.doubleTapTimeoutMillis)
            detectTapGestures(
                // A finger's double tap: in the middle third it plays and pauses (where that is on), on the left and right it moves back and ahead (halves where the middle doesn't pause).
                onDoubleTap = if (desk && locked) null else if (desk) { _ -> if (small) store.platform.unfloat() else store.platform.toggleFull() } else if (!(store.prefs.doubleTap || store.prefs.tapMiddle) || locked) null else twice@{ o ->
                    // A finger's taps without a panel or the feed are [FingerTaps]' as they lift: nothing more here.
                    if (panel == null && feed == null) return@twice
                    if (controls) controls = false else touched++ // The first tap's change undone: a double tap leaves the controls as they were.
                    val middle = store.prefs.tapMiddle && o.x > size.width / 3f && o.x < size.width * 2 / 3f
                    if (middle) { if (player.showing) toggle() }
                    else if (store.prefs.doubleTap) { val by = (if (o.x < size.width / 2) -1L else 1L) * store.prefs.step; step(by * 1000); if (player.seeks) hint = if (by < 0) "$by s" else "+$by s" }
                },
                // Held for twice the speed: a finger, or a television's mouse (its only presses here: a remote's are keys).
                onLongPress = if (!store.prefs.holdFast || locked || !(store.platform.hasTouch || store.platform.isTv)) null else { _ -> if (!v.stats.down && player.playing && !store.party.active && player.paces(s.title)) { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); fast = true; player.changeSpeed(2f) } },
                // A finger's tap shows or hides the controls as it lifts, as YouTube's do: not after the wait for a second tap (it felt slow). The second press of a double puts them away: the line of time alone, how far on its knob.
                onPress = { v.stats.held = false; val before = player.speed; if (!desk && panel == null && feed == null && player.seeks && !party.followsOnly && taps.pressed()) controls = false; val up = tryAwaitRelease(); if (fast) { fast = false; player.changeSpeed(before) } else if (up && !v.stats.held && !desk && panel == null && feed == null) {
                    taps.tapped(it.x, size.width, store.prefs.doubleTap, store.prefs.tapMiddle, locked, controls, { if (panel == null) { if (controls) controls = false else touched++ } }) { side, n ->
                        if (side == 0) { if (player.showing) toggle() } else { if (player.seeks && !party.followsOnly) controls = false; step(side * store.prefs.step * 1000L, side * store.prefs.step * n) } } } },
            ) { if (panel != null) panel = null else if (feed != null) { val alone = v.alone; if (alone) bare = false; if (player.showing && (!alone || v.clean)) toggle() } else if (desk && locked) touched++ else if (desk && !prefs.clickControls) { if (player.showing) { toggle(); touched++ } } else if (desk) { if (controls) controls = false else touched++ } } }
        }.then(store.platform.pointer(desk && !small && !controls && !menu && nav.beside == null && player.showing && feed == null && !(prefs.clickControls && stirring))).then(if (mini || !desk && !store.platform.isTv) Modifier else Modifier.pointerInput(Unit) {
            // On a computer a mouse moving keeps the controls up; on a television it lies anywhere (a bed), so only its click shows and hides them. Its wheel is the sound on both, but not while a menu is open (that wheel scrolls it): the panels are read as they are now, as this listens as long as the player is open.
            // A move counts where the mouse did move: the window sends one of its own when what is under a still mouse changes (the line of time of a seek appearing).
            // Where a click brings them (Settings, Player, Mouse and keys), a move only keeps them up while they show (not gone from under the mouse), and shows the pointer.
            var was: Offset? = null
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (!desk && e.changes.none { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) continue; when (e.type) {
                androidx.compose.ui.input.pointer.PointerEventType.Move -> if (desk) { val at = e.changes.firstOrNull()?.position; if (at != was) { was = at; if (!store.prefs.clickControls || controls) touched++ else stirred++ } }
                androidx.compose.ui.input.pointer.PointerEventType.Scroll -> { val y = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f; if (panel == null && quick == null && nav.beside == null && !locked && !openingNow && y != 0f) {
                    // With Ctrl (or ⌘) held, the wheel makes the picture larger or smaller about the mouse.
                    if (desk && !small && player.showing && (e.keyboardModifiers.isCtrlPressed || e.keyboardModifiers.isMetaPressed)) {
                        val at = e.changes.first().position
                        zoomTo(zoom.by(if (y < 0) 1.1f else 1 / 1.1f, at.x / size.width - .5f, at.y / size.height - .5f))
                    } else louder(if (y < 0) .05f else -.05f)
                } }
            } } }
        }).then(if (!desk || !small) Modifier else Modifier.pointerInput(Unit) {
            // The small window over the others is moved by any part of it, as such windows are.
            detectDragGestures(onDragStart = { store.platform.dragWindow(true) }) { c, _ -> c.consume(); store.platform.dragWindow(false) }
        }).then(if (!desk || small || !zoom.on || locked) Modifier else Modifier.pointerInput(Unit) {
            // A picture made larger is moved about with the mouse held.
            detectDragGestures { c, by -> c.consume(); zoom = zoom.moved(by.x / size.width, by.y / size.height); touched++ }
        }).then(if (!store.platform.hasTouch || locked || small) Modifier else Modifier.pointerInput(Unit) {
            // Two fingers make the picture larger or smaller and move it about. Taken before the swipes and taps see them (which then let go),
            // and the finger left once the other is lifted does nothing until both are.
            // Only a pinch ([pinches]): a thumb resting at the edge while Shorts were swiped up and down zoomed them (the owner).
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                var pinching = false
                var starts = mapOf<androidx.compose.ui.input.pointer.PointerId, Offset>()
                do {
                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val down = e.changes.filter { it.pressed }
                    // Where each finger was when the last one came or went.
                    if (down.size != starts.size || down.any { it.id !in starts }) starts = down.associate { it.id to it.position }
                    if (!pinching && down.size >= 2 && player.showing && !openingNow) {
                        val a = down[0]; val b = down[1]
                        pinching = pinches(starts.getValue(a.id), a.position, starts.getValue(b.id), b.position, slop)
                    }
                    if (pinching && down.size >= 2 && player.showing && !openingNow) {
                        val c = e.calculateCentroid(useCurrent = false); val pan = e.calculatePan()
                        if (c.isSpecified) zoomTo(zoom.by(e.calculateZoom(), c.x / size.width - .5f, c.y / size.height - .5f, pan.x / size.width, pan.y / size.height))
                    }
                    if (pinching) e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
            }
        }).then(if (!store.platform.hasTouch || locked || mini) Modifier else Modifier.pointerInput(menu) {
            // A phone: up and down for light (left) and sound (right), sideways to seek.
            // Which it is waits for the finger to have gone a little way (the first step alone can lean either way, and a swipe for the light then seeked):
            // sideways only when plainly sideways, the steps until then counted in.
            // A tall video of several episodes (a drama told a minute at a time): up and down in its middle go to the next and the one before,
            // as such videos are swiped through; the light and the sound move to its outer quarters. Sideways still seeks, and while it opens the middle still flips.
            slide.on = false
            var mode = 0; var from = 0L; var to = 0L; var left = false; var moved = Offset.Zero; var began = 0L
            // Where the finger first came down ([down]), not where it was once it had gone far enough to be a swipe: a quick swipe home from the
            // phone's edge was past the edge by then, and turned the sound up.
            detectDragGestures(orientationLock = null, onDragStart = { down, _, _ -> val it = down.position
                began = store.platform.now(); level.swipeBegins()
                val middle = flips && (feed != null || it.x > size.width * .25f && it.x < size.width * .75f)
                // With a panel open (More, Sources…: this starts again as one opens or shuts), a swipe beside it changes nothing: it was the light or the sound, unasked (Discord).
                mode = if (menu || it.y < 36.dp.toPx() || it.y > size.height - 36.dp.toPx()) -1 else if (middle) 3 else if (openingNow) -1 else 0
                // A page still sliding from the swipe before: caught where it is, as the short-video apps let a quick finger.
                if (middle && caught(size.height.toFloat())) mode = 4
                left = it.x < size.width / 2; from = player.positionMs; to = from; moved = Offset.Zero
            }, onDragEnd = { _ ->
                if (mode == 4) letGo(size.height.toFloat(), store.platform.now() - began < 300)
                if (slide.on) { seek(to); seen() }; slide.on = false; hint = null
            }, onDragCancel = {
                if (mode == 4) letGo(size.height.toFloat(), take = false); slide.on = false
                level.swipeTaken(store.platform::nudgeVolume, store.platform::nudgeBrightness)
            }) { _, step ->
                var by = step
                if (mode == 0 || mode == 3) { moved += step; if (moved.getDistance() < 16.dp.toPx()) return@detectDragGestures; mode = if (abs(moved.x) > 2 * abs(moved.y)) (if (openingNow) -1 else 2) else if (mode == 3) 4 else 1; by = moved }
                if (mode == 4) { flip = (flip + by.y).coerceIn(flipRoom(s, feed, size.height.toFloat(), swipe)); controls = false; return@detectDragGestures }
                val q = store.prefs
                if (mode == 1) { val k = -by.y / size.height; when (if (left) q.leftSwipe else q.rightSwipe) {
                    Swipe.Brightness -> level.swipeLight(k, store.platform::nudgeBrightness)
                    Swipe.Volume -> level.swipeSound(k, store.platform::nudgeVolume)
                    Swipe.None -> {}
                } }
                else if (mode == 2 && q.swipeSeek && player.seeks && player.showing) { to = (to + (by.x / size.width * 120_000).toLong()).coerceIn(0, player.durationMs); slide.go(from, to); if (feed == null) controls = false; glance++ }
            }
        }),
    ) { OwnIn {
        // Each player keeps its place (and its surface): the one playing moves with a finger, the next one's waiting picture comes up under it.
        var tallPx by remember { mutableIntStateOf(0) }
        var wideTo by remember { mutableIntStateOf(0) }
        // The dots only once it has waited a moment: not for the blink as a readied episode starts, nor a seek that lands at once.
        val buffering = player.buffering
        val waitingAWhile by produceState(false, buffering) { value = false; if (buffering) { delay(450); value = true } }
        LaunchedEffect(slideOn) {
            if (slideOn == 0) return@LaunchedEffect
            val ready = s.episodes.getOrNull(s.index + 1)?.data?.let { d -> waiting.any { it.data == d && it.player !== player.local && it.player.showing } } == true
            if (ready && tallPx > 0) animate(flip, -tallPx.toFloat(), animationSpec = tween(320)) { v, _ -> flip = v }
            go(s.index + 1); flip = 0f
        }
        fun held(i: Int) = s.episodes.getOrNull(i)?.data?.let { d -> waiting.firstOrNull { it.data == d && it.player !== player.local && it.player.showing }?.player }
        val nextIn = if (flip < 0) held(s.index + 1) else null
        val beforeIn = if (flip > 0) held(s.index - 1) else null
        val nextShown = nextIn != null; val beforeShown = beforeIn != null
        // Swipe on a phone: a tall video sits at the screen's top, its spare height below it for the bar, as the short-drama apps have it
        // (where there is room for the bar there); the episodes open, it fits in the room above them, and stays there as they are pulled up over it.
        val shape = store.prefs.fit.shape
        val dens = androidx.compose.ui.platform.LocalDensity.current
        // A TV, a computer or a tablet: the episodes in a panel at the right. A phone: a sheet from below.
        val sheetWide = !store.platform.hasTouch || store.platform.hasWindow || with(dens) { wideTo.toDp() } >= 600.dp
        val room = feedRoom()
        // Not changed by an iPhone's own small window (only the one in the app): its picture made again at another size, the window loaded going and coming back.
        val phoneFeed = feed != null && !mini && !sheetWide && shape == null
        val sheetRoom = if (feed != null && epSheet.open && !mini) { if (sheetWide) -1f else epSheet.top.takeUnless { it.isNaN() }?.let { t -> maxOf(t, epSheet.half.takeUnless { h -> h.isNaN() } ?: t) } } else null
        // Small, only the one playing: the others' pictures would lie outside it.
        for (p in pool) if (!mini || p === player.local) androidx.compose.runtime.key(p) {
            val y = when { p === player.local -> flip; p === nextIn -> tallPx + flip; p === beforeIn -> -tallPx + flip; else -> tallPx.toFloat() }
            val area = when {
                sheetRoom == -1f -> Modifier.fillMaxSize().padding(end = SHEET_WIDE)
                sheetRoom != null -> Modifier.fillMaxWidth().height(with(dens) { sheetRoom.toDp() })
                phoneFeed -> Modifier.feedArea(p.ratio, room, v.clean)
                else -> Modifier.fillMaxSize()
            }
            Box(Modifier.fillMaxSize().onSizeChanged { tallPx = it.height; wideTo = it.width }.offset { IntOffset(0, y.roundToInt()) }, Alignment.TopCenter) {
                // A shape of its own chosen (16:9, 4:3…): the picture fills a box of that shape in the middle of the screen.
                Box(area, Alignment.Center) { LitVideo(p, shape, if (p === player.local && !small) zoom else Zoom(), p === player.local && !small, s.title) }
            }
        }
        // Its bottom corners rounded, as it sits at the top.
        val foot = if (phoneFeed && sheetRoom == null && flip == 0f) flushTop(wideTo.toFloat(), tallPx.toFloat(), player.ratio, room, v.clean)?.let { with(dens) { it.toDp() } } else null
        if (foot != null) RoundedFoot(foot, player.ratio)
        // Until its first line is in (it waits for the next one spoken): that it is at it, where a notice would have gone.
        if (inside != null && insideLines.isEmpty() && flip == 0f) Row(Modifier.align(Alignment.TopCenter).padding(top = store.platform.topBar).safeDrawingPadding().padding(top = 28.dp)
            .smokeGlass(RoundedCornerShape(18.dp), Color(0xCC101216)).padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(PlayerIcons.captions, 16.dp, Color.White)
            Txt(tr("Translating subtitles…"), type.label.copy(color = Color.White))
        }
        if (insideLines.isNotEmpty() && flip == 0f && !slide.on) LinesOver(insideLines, player, 0) { DrawnSubtitle(it, prefs.raisedFor(underRows), Modifier.matchParentSize()) }
        if (flip == 0f && !small && !slide.on) {
            if (secondTrack != null) secondLine?.text?.let { SecondSubtitle(it, prefs, underRows, Modifier.matchParentSize()) }
            else if (secondCues.isNotEmpty()) LinesOver(secondCues, player, delayMs + secondDelayMs) { SecondSubtitle(it, prefs, underRows, Modifier.matchParentSize()) }
        }
        // Sound alone (an audiobook in Movies, a radio): its picture in place of black, once it plays a moment without one.
        val soundAlone by produceState(false, player.local, player.showing) { value = false; if (player.showing) { delay(1_500); value = player.local.height == 0 } }
        if (soundAlone && player.remote == null && flip == 0f) SoundShown(s.title, s.title.poster ?: s.art ?: details?.background, small)
        player.remote?.let { CastShown(it, s.art ?: details?.background) }
        if ((flip > 0f && !beforeShown) || (flip < 0f && !nextShown)) FlipPage(flip, s, feed)
        // On black: what was there before is another stream's, or another episode's.
        if (v.isEarly(player) && !small && player.remote == null) Box(Modifier.matchParentSize().background(Color.Black))
        val castButton: (() -> Unit)? = if (!small && v.isEarly(player)) v.stub(caster != null || store.sendsOn(s)) else if (small || !player.ready) null else playOn(store, nav, s, player, caster?.let { c -> { if (c.picksItself) player.cast(c, Caster.anywhere, castAbout()) else castList = true } }) { touched++ }
        val fitNext: () -> Unit = { val f = Fit.entries[(store.prefs.fit.ordinal + 1) % Fit.entries.size]; store.setPrefs { it.copy(fit = f) }; hint = f.label; touched++ }
        androidx.compose.animation.AnimatedVisibility(resting && !small && !menu, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(tween(700)), exit = androidx.compose.animation.fadeOut(tween(250))) {
            Resting(s.title, episode, details, rated, store.looks(s.title)?.of(episode), isFilm, player.positionMs, player.durationMs,
                if (store.platform.isTv) tr("Press OK to carry on") else if (desk) tr("Press Space to carry on") else null, if (player.live) 0f else player.speed)
        }
        // The same episode in its other dub, from where it is.
        val switchDub: (Episode) -> Unit = { d -> if (mine()) { val all = details?.episodes.orEmpty(); val line = queue(all, d); carry = player.positionMs; lastAt = carry; panel = null
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { s.episodes = line; s.index = line.indexOf(d).coerceAtLeast(0) } } }
        // What the Quality and Sources buttons say: the size playing, and where it is from.
        val playingFrom = remember(streams, pick) { streams?.links?.let { l -> bySource(l, ::sourceOf).firstOrNull { pick in it.rows }?.name } }
        CompositionLocalProvider(LocalOpeners provides openers, LocalChoosing provides Choosing(shownQuality(player.height, player.ratio), playingFrom, player.buffering || !player.showing,
            dubs.map { dubLabel(it.dub) }, dubs.indexOfFirst { it.dub == episode.dub }, { i -> dubs.getOrNull(i)?.takeIf { it.dub != episode.dub }?.let(switchDub) },
            timing.canTime && !player.live, timing::now, v.early(player, looking || waitingLate != null, attempt.software))) {
        // Nothing is composed over the video while it plays, so it can go straight to the screen.
        if (small) { if (moves != null) MiniKeys(player, s.title, prefs.step, desk, moves, onToggle = { toggle() }, onStep = { step(it) }, onGrow = { nav.grow() }, onClose = { nav.closePlayer(s) })
            else if (desk) SmallControls(player, onToggle = { toggle() }, onBack = { store.platform.unfloat() }, onClose = { store.platform.unfloat(); nav.pop() }) } else if (locked) { if (controls) Box(Modifier.align(Alignment.TopCenter).padding(top = store.platform.topBar).safeDrawingPadding().padding(top = 24.dp).pressable(24.dp) { locked = false; touched++ }.smokeGlass(RoundedCornerShape(24.dp), Color(0xE6101216)).height(48.dp).padding(horizontal = 20.dp), Alignment.Center) { Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Icon(PlayerIcons.unlock, 18.dp, Color.White); Txt(tr("Unlock"), type.label.copy(color = Color.White)) } } }
        else if (feed != null && feed.inside && epSheet.open) EpisodeSheetView(epSheet, s.title, details, s.episodes, s.index, sheetWide,
            onPick = { i -> epSheet.paused = false; epSheet.close(); if (i != s.index && mine()) go(i) },
            // Its page: the video made small over it, where it can be (a TV has no small video).
            onTitle = if (store.platform.isTv) null else { { epSheet.shut(); nav.shrink(s); nav.push(Screen.DetailsOf(s.title)) } },
            onFull = { over -> if (over && player.going) { epSheet.paused = true; player.pause() } else if (!over && epSheet.paused) { epSheet.paused = false; player.play() } })
        else if (feed != null && !v.alone && player.showing && !menu && error == null && flip == 0f) FeedControls(
            s.title, episode, s.episodes.size, s.index, feed, player, { if (slide.on) slide.to else if (aim >= 0) aim else player.positionMs }, slide, desk, foot,
            onSeek = { aim = -1; seek(it) }, onToggle = { toggle() },
            onMinimise = if (store.platform.isTv) null else { { if (desk && store.platform.full && !store.prefs.fullScreen) store.platform.toggleFull(); nav.shrink(s) } },
            onBack = { nav.pop() }, bare = bare, onHide = { bare = !bare; if (feedFocus) { feedFocus = false; root.requestFocus() } }, onSource = { swipeSources(store, nav) { switchSwipe(store, nav, s) } },
            onCast = castButton, casting = player.casting, onMore = { panel = lastPanel; lastPanel.let { openedFrom = it } },
            onParty = { nav.partyPlay = null; nav.party = PartyView.Room }, onInside = { goInside() }, onLeave = { leaveInside() }, onEpisodes = { epSheet.open = true },
            onTurn = { if (mine()) { if (s.index + it in s.episodes.indices) go(s.index + it) else if (it > 0 && !feed.inside && !feed.done) hint = tr("Finding the next one…") } },
            first = feedFirst, onFocus = { feedFocus = it }, take = toFeedKeys, taken = { toFeedKeys = false },
            marks = kept.map { it.second.ms }, marked = keptNear != null, onMark = if (canMark) ::mark else null,
        )
        else if (panel != null && (store.platform.hasTouch || desk) && v.isEarly(player)) EarlyBeside(v.early(player, looking, false)!!, { toggle() }) { nav.pop() }
        else if (feed == null && (store.platform.hasTouch || desk) && (player.showing && controls || v.isEarly(player)) && (!menu || (quick != null && panel == null)) && error == null) TouchControls(
            s.title, episode, player, { if (aim >= 0) aim else player.positionMs }, skips, s.index > 0, hasNext, prefs.step,
            onBack = { nav.pop() }, onSeek = { aim = -1; seek(it); touched++ }, onStep = { step(it) }, onToggle = { toggle(); touched++ }, onTurn = { if (mine()) go(if (it == 1) nextAt() else s.index + it) }, onHold = { touched++ },
            onParty = { nav.partyPlay = null; nav.party = it }, onFloat = { controls = false; store.platform.float() },
            onMinimise = if (store.platform.isTv) null else { { if (desk && store.platform.full && !store.prefs.fullScreen) store.platform.toggleFull(); nav.shrink(s) } }, onRotate = { held = true; way = if (way == Way.Wide) Way.Tall else Way.Wide; touched++ }, onLock = { locked = true; touched++ }, desk = desk, statsOn = showStats, onStats = toggleStats, onQuick = { quick = it }, onFit = fitNext, episodes = s.episodes.size > 1, onCast = castButton, casting = player.casting, waiting = waitingAWhile,
            marks = kept.map { it.second.ms }, marked = keptNear != null, onMark = if (canMark) ::mark else v.stub(v.isEarly(player) && s.title.canBeMarked), logo = rated.second, onTop = { barFoot = it }, onTitleAt = { titleAt = it },
            facts = BarFacts(s.title.year ?: details?.title?.year, details?.tags?.firstOrNull()?.let { tr(it) }, rated.first, details?.minutes),
        ) { panel = it; lastPanel = it; openedFrom = it }
        else if (feed == null && !store.platform.hasTouch && !desk && (player.showing && (controls || menu || error != null) || v.isEarly(player)) && panel != Panel.Effects) Controls(
            s.title, episode, player, { if (aim >= 0) aim else player.positionMs }, skips, s.index > 0, hasNext, bar, { if (it) inBar = true }, aim = aim, onSend = castButton, onSeek = { aim = -1; seek(it); touched++ }, onToggle = { toggle(); touched++ }, onTurn = { if (mine()) go(if (it == 1) nextAt() else s.index + it) }, onParty = { nav.partyPlay = null; nav.party = it },
            statsOn = showStats, onStats = toggleStats, episodes = s.episodes.size > 1, onFit = fitNext, waiting = waitingAWhile,
            marks = kept.map { it.second.ms }, marked = keptNear != null, onMark = if (canMark) ::mark else v.stub(v.isEarly(player) && s.title.canBeMarked), logo = rated.second,
            facts = BarFacts(s.title.year ?: details?.title?.year, details?.tags?.firstOrNull()?.let { tr(it) }, rated.first, details?.minutes),
        ) { panel = it; lastPanel = it; openedFrom = it }
        }
        if ((glancing || slide.on) && feed == null && !controls && !menu && !locked && !small && !resting && player.showing && error == null) SeekGlance(player, { if (slide.on) slide.to else if (aim >= 0) aim else player.positionMs }, skips, slide, if (remote) aim else -1, if (slide.on) 0 else leapt) { insideLines.isNotEmpty() }
        LaunchedEffect(inBar, controls) { if (inBar && controls && !(v.isEarly(player) && openers.toSources())) bar.take() }
        val opening = error == null && (streams == null || !player.showing || choosing || v.renewing)
        // The person waits on what the sources find: only now may a site's check that wants a person be shown to them.
        if (opening) DisposableEffect(Unit) { store.platform.personWaits(true); onDispose { store.platform.personWaits(false) } }
        // The small window (the next episode coming, say): the dots alone, not the page made for a whole screen.
        // Changing quality: a word over the picture, not the page a video opens with.
        val switching = quietly
        if (opening && small) Busy(Modifier.align(Alignment.Center))
        // A channel gone through as a television's: black under its banner, not the page a video opens with.
        else if (opening && (flipped || !choosing && surfs(store, s))) Box(Modifier.matchParentSize().background(Color.Black)) { if (feed != null) FlipCover(s.title, Modifier.matchParentSize()); Busy(Modifier.align(Alignment.Center)) }
        else if (opening && switching != null) Column(Modifier.align(Alignment.Center).smokeGlass(RoundedCornerShape(18.dp), Color(0xCC000000)).padding(horizontal = 22.dp, vertical = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            Busy(); Txt(switching, type.label.copy(color = Color.White, textAlign = TextAlign.Center), Modifier.widthIn(max = 420.dp), 3)
        }
        else if (opening && v.isEarly(player)) { if (locked) Busy(Modifier.align(Alignment.Center)) }
        else if (opening) OpeningCard(s, episode, streams, reach, if (choosing) Attempt(-1, false) else attempt, tried, slow - patient, menu, away, looking || waitingLate != null, player, s.art ?: details?.background, store.found(s.title)?.imdb ?: details?.ids?.get("imdb"), rated.second,
            renewing = lastFailed || (resuming && attempt.stream == 1 && streams?.links?.let { it.size > 1 && it[1].name == it[0].name } == true), watched = resuming && attempt.stream == 0,
            // With a mouse or a touch, any of them is played at once; a television chooses in the panel.
            onPick = if (store.platform.hasTouch || desk) { i -> if (i != attempt.stream || choosing) { resuming = false; error = null; tried.clear(); streams?.let { start(it, Attempt(i, false), maxOf(v.place(player, s), lastAt), true) } } } else null)
        else if (error == null && waitingAWhile) Busy(Modifier.align(Alignment.Center))
        if ((store.platform.hasTouch || desk) && (opening || error != null) && !menu && !small && !v.isEarly(player)) Box(Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp).pressable(25.dp) { nav.pop() }.smokeGlass(RoundedCornerShape(25.dp), Color(0x80101216), BUTTON_VEIL).size(50.dp), Alignment.Center) { Icon(PlayerIcons.back, 24.dp, Color.White) }
        if (showStats && !small && !opening && error == null && !menu) StatsCard(v.stats, torrentStats, player.buffering, statsSmall, locked) { if (!desk) controls = false }
        // Its rating as it starts, gliding under the controls' title while they are up ([RatingMark]).
        RatingMark(ratingUp && !small && error == null, ratingUp, rated.first, advice.orEmpty(), prefs.startAdvice, barFoot, titleAt)
        // Held for 2x: a small, see-through pill at the very top, the accent's fast-forward sign beside it, out of the picture's way (Luffy, Discord).
        if (fast) Row(Modifier.align(Alignment.TopCenter).padding(top = store.platform.topBar).safeDrawingPadding().padding(top = 12.dp).smokeGlass(RoundedCornerShape(50), Color(0x99000000)).padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(Icons.ahead, 16.dp, Ink.pandan); Txt("2x", type.label.copy(color = Color.White))
        }
        // Near the top, out of the way of the controls, skips and Next.
        if (!menu && !opening && error == null && !locked && !small) UpscaleHintCard(upscaleHint, Modifier.align(Alignment.TopEnd).padding(top = store.platform.topBar).safeDrawingPadding().padding(end = if (LocalWide.current) 40.dp else 16.dp, top = 16.dp), controls)
        if (!menu && !opening && error == null && !locked && !small && !epSheet.open && !slide.on) {
            // Over a video at the top, just above its foot, clear of the bar beneath it; in Swipe on a phone, beside its rail of buttons.
            val lift = if (foot != null) Modifier.align(Alignment.TopEnd).padding(end = if (phoneFeed) 84.dp else 24.dp, top = (foot - 72.dp).coerceAtLeast(0.dp))
                else Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = if (phoneFeed) 84.dp else 40.dp, bottom = if (store.platform.hasTouch || desk) (if (controls) 122.dp else 40.dp) else if (controls) 190.dp else 56.dp)
            val x = skip
            if (still.asking) StillAskingCard(still, lift)
            else if (upNext) { val n = nextAt()
                UpNext(s.episodes[n], player, !store.platform.hasTouch && !desk && !inBar, { v.unheld++ }, lift, ::finish, n - s.index - 1, shownNumber(s.episodes[s.index + 1]), { go(s.index + 1) }) { noNext = true } }
            else if (v.stopped == opens && v.over(player) && hasNext) StoppedAtEnd(s.episodes[nextAt()], !store.platform.hasTouch && !desk && !inBar, { v.unheld++ }, lift) { always -> if (always) store.setPrefs { it.copy(autoNext = true) }; if (mine()) go(nextAt()) }
            else if (x != null) Row(lift.pressable(24.dp) { take(x) }.background(Ink.ivory, RoundedCornerShape(24.dp)).height(46.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                val on = x.kind == SkipKind.Credits && hasNext
                Icon(if (on) Icons.next else Icons.ahead, 18.dp, Ink.base); Txt(if (on) tr("Next") else x.kind.label, type.label.copy(color = Ink.base))
            } else if (s.places != null && !s.preview) NextSourcePill(s, nav, player, controls, lift, root)
            if (s.preview) PreviewPill(s, nav, player, controls || feed != null, barFoot, root)
            // Marking skip times: its start, then its end, pressed on the video as it plays; then the panel to send it. × stops.
            s.marked?.takeIf { it.episode == episode.data && store.prefs.sendSkips }?.let { m ->
                Row(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 40.dp, bottom = if (store.platform.hasTouch || desk) (if (controls) 104.dp else 40.dp) else if (controls) 190.dp else 56.dp)
                    .smokeGlass(RoundedCornerShape(24.dp), Color(0xCC000000)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(m.kind.part() + "  " + (if (m.from >= 0) clock(m.from) else "…") + " – " + (if (m.to >= 0) clock(m.to) else "…"), type.label.copy(color = Color.White))
                    if (m.from < 0 || m.to < 0) Button(if (m.from < 0) tr("It starts here") else tr("It ends here"), null, Look.Primary) {
                        val at = player.positionMs; s.marked = if (m.from < 0) m.copy(from = at) else m.copy(to = at)
                    } else Button(tr("Send skip times"), Icons.forward, Look.Primary) { panel = Panel.More }
                    Box(Modifier.pressable(18.dp) { s.marked = null }.size(36.dp), Alignment.Center) { Icon(Icons.close, 18.dp, Color.White) }
                }
            }
        }
        if (!small) PartyOverlay(nav.party != null)
        if (!small && !menu) StillPausedCard(still, Modifier.align(Alignment.Center).padding(24.dp), { still.goneOn(); if (!player.playing) toggle() }) { still.goneOn(); nav.pop() }
        LevelBar(level, if (feed == null) player.ratio else 0f, barFoot, fast || inside != null && insideLines.isEmpty(), small, small || hint != null)
        hint?.takeIf { !small }?.let { Txt(it, type.row, Modifier.align(Alignment.TopCenter).padding(top = 60.dp).smokeGlass(RoundedCornerShape(16.dp), Color(0xCC000000)).padding(horizontal = 18.dp, vertical = 10.dp)) }
        error?.takeIf { !small }?.let { why ->
            val again = remember { FocusRequester() }
            if (!menu) LaunchedEffect(Unit) { again.take() }
            // × at its top right puts it away: should it stay up over a picture, the video is watched as it is. With no picture
            // (no streams, or none played) there is nothing behind it but the page a video opens with, which would wait for good
            // (nothing to open): the player is left, as Back does.
            Box(Modifier.align(Alignment.Center).videoPane(RoundedCornerShape(18.dp))) {
                Column(Modifier.padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(why, type.row, Modifier.widthIn(max = 460.dp).padding(end = 22.dp), 3)
                    blocked?.let { Txt(tr("This network blocks {1}, which this stream needs. Secure DNS gets around that.", it), type.body.copy(color = Ink.ivory.copy(alpha = .85f)), Modifier.widthIn(max = 460.dp).padding(top = 10.dp, end = 22.dp), 3) }
                    refused?.takeIf { blocked == null }?.let { r ->
                        val said = if (r.page != null) tr("{1} sent a web page instead of the video: {2}.", r.server, r.page.ifEmpty { "HTTP ${r.status}" })
                            else if (r.said == "") tr("{1} sent nothing in place of the video's playlist (HTTP {2}).", r.server, r.status)
                            else if (r.said != null) tr("{1} didn't send the video's playlist (HTTP {2}). It said: “{3}”", r.server, r.status, r.said)
                            else tr("{1} didn't send the video's playlist (HTTP {2}).", r.server, r.status)
                        Txt(said, type.body.copy(color = Ink.ivory.copy(alpha = .85f)), Modifier.widthIn(max = 460.dp).padding(top = 10.dp, end = 22.dp), 3)
                    }
                    // On a narrow phone, a long language's buttons go on to a second line rather than past its edge.
                    FlowRow(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(10.dp)) {
                        Button(tr("Try again"), null, Look.Primary, Modifier.focusRequester(again)) { lastAt = maxOf(lastAt, v.place(player, s)); refresh++ }
                        if (blocked != null) Button(tr("Secure DNS")) { nav.openSetting(Part.Network) }
                        CheckButton(why) { lastAt = maxOf(lastAt, v.place(player, s)); refresh++ }
                        // Its site in the app's own browser, where a check or lapsed cookies keep the source from its streams.
                        SiteButton(why, s.title.source, s.title) { lastAt = maxOf(lastAt, v.place(player, s)); refresh++ }
                        Button(tr("Streams and episodes")) { panel = Panel.Sources }
                    }
                }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).pressable(18.dp) { if (player.showing) error = null else nav.pop() }.size(36.dp), Alignment.Center) { Icon(Icons.close, 18.dp, Color.White) }
            }
        }
        var lastQuick by remember { mutableStateOf(Quick.Volume) }
        quick?.let { lastQuick = it }
        androidx.compose.animation.AnimatedVisibility(quick != null && !small, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(tween(180)) + androidx.compose.animation.slideInVertically(tween(220)) { it / 8 }, exit = androidx.compose.animation.fadeOut(tween(150)) + androidx.compose.animation.slideOutVertically(tween(150)) { it / 8 }) {
            QuickPanel(lastQuick, player, s.title) { quick = null; touched++ }
        }
        if (castList && caster != null) CastList(caster.targets, { castList = false }) { t -> castList = false; player.cast(caster, t, castAbout()) }
        Slides(panel) { tab, slide ->
            if (tab == Panel.Effects) VideoEffectsPanel(player, s.title.type, zoom) { panel = null }
            else PlayerPanel(
                tab, { panel = it; if (it != Panel.Effects) lastPanel = it }, s, player, looking || gathering != null, stage < 2, streams?.let(::seen), if (choosing) -1 else pick, attempt.software, delayMs, store.found(s.title) ?: details?.ids?.get("imdb")?.let { Match(it, "", null, isFilm) }, isFilm,
                PanelActions(
                    onSubtitle = { t -> pickSubtitle(t) },
                    onOnline = { add(it, "online") },
                    onTranslate = { translateShown() },
                    seconds = (listOfNotNull(secondSub) + secondFrom).distinctBy { it.url }, secondTracks = secondTracks,
                    second = secondSub?.lang ?: secondTrack?.let { id -> secondTracks.firstOrNull { it.id == id }?.label }, secondUrl = secondSub?.url, secondTrack = secondTrack,
                    // Picked here: its language is kept for the next videos, as Subtitle 1's is.
                    onSecond = { x -> putSecond(x); panel = null; store.setPrefs { it.copy(subtitleToo = x?.let { s -> spokenIn(s.lang) ?: it.subtitleToo }) } },
                    onSecondTrack = { t -> secondSub = null; secondTrack = t.id; secondPicked = true; panel = null; (spokenIn(t.label) ?: t.lang?.let(::spokenIn))?.let { l -> store.setPrefs { it.copy(subtitleToo = l) } } },
                    onSecondOnline = { o -> putSecond(o); panel = null; spokenIn(o.lang)?.let { l -> store.setPrefs { it.copy(subtitleToo = l) } } },
                    onSecondTranslate = ::translateSecond, secondProgress = secondProgress,
                    soundTiming = v.sound, secondDelayMs = secondDelayMs, onSecondDelay = { secondDelayMs = it.coerceIn(-60_000, 60_000) },
                    translatedInside = inside?.let { "${translateLanguages[it] ?: it} (${tr("Translated")})" },
                    translatingInside = inside != null && insideLines.isEmpty(),
                    onFile = { if (!store.platform.pickSubtitle { f -> add(f, "file") }) store.notice = tr("This device has nothing to choose a file with") },
                    onAudio = { t -> chosenAudio = true; player.selectAudio(t.id); store.setPrefs { soundPicked(it, t.label) } },
                    onDelay = timing::byHand,
                    onTime = timing::now, onUndoTime = timing::undo, onResetTime = timing.reset,
                    onStream = { i -> val at = if (choosing) lastAt else v.place(player, s); error = null; v.keepList((chooseHere || v.straightIn) && (choosing || !player.showing)); tried.clear(); getting?.cancel(); getting = null; trying = null; quietly = null; gathering?.cancel()
                        streams?.let { l ->
                            // From one that plays: it shows on under a word until the one picked does, and comes back should that not play.
                            val now = l.links.getOrNull(attempt.stream)
                            switched = if (i != attempt.stream && !choosing && player.showing && loaded == s.episodes[s.index].id && now != null) StreamTry(attempt, at, now.name, store.platform.now()) else null
                            if (switched != null) quietly = tr("Switching to {1}…", l.links[i].name)
                            start(l, Attempt(i, store.prefs.software), at, true)
                        } },
                    onSoftware = { val at = v.place(player, s); error = null; panel = null; tried.clear(); store.decodeInSoftware(!attempt.software, player, s.title.type); streams?.let { start(it, Attempt(pick, !attempt.software), at, true) } },
                    onEpisode = { if (mine()) go(it) },
                    onElsewhere = { streams?.links?.getOrNull(pick)?.let { l -> player.pause(); if (!store.platform.playElsewhere(l, streams?.subtitles.orEmpty(), s.title.name, player.positionMs, null) { at, of -> if (at > 0 && of > 0) player.seekTo(at) }) store.notice = tr("There is no other player here") } },
                    onMore = { scope.launch { if (!lookElsewhere()) store.notice = tr("Nothing else was found") } },
                    onFloat = { panel = null; controls = false; store.platform.float() },
                    onSkipSent = { x -> found = found.filter { it.kind != x.kind } + x },
                    onQuality = ::chooseQuality,
                    zoom = { zoom }, onZoom = { zoom = it },
                    onDub = switchDub,
                    // The buttons on no bar of this device's (Settings → Player → Controls), each a press away here; pressed, the panel goes.
                    hidden = run {
                        val kind = if (desk) BarsKind.Desk else if (store.platform.hasTouch) BarsKind.Touch else BarsKind.Tv
                        val off = hiddenOf(barsOf(store.prefs, kind, store.platform.canFloat), kind, store.platform.canFloat)
                        val acts = BarActs(prefs.step, player.going && !player.ended, { toggle() }, { step(it) }, { if (mine()) go(if (it == 1) nextAt() else s.index + it) }, s.index > 0, hasNext,
                            { nav.partyPlay = null; nav.party = it }, store.party.active,
                            minimise = if (store.platform.isTv) null else { { if (desk && store.platform.full && !store.prefs.fullScreen) store.platform.toggleFull(); nav.shrink(s) } },
                            mark = if (canMark) ::mark else null, marked = keptNear != null, cast = castButton, casting = player.casting, toPhone = store.platform.isTv,
                            rotate = if (desk) null else { { held = true; way = if (way == Way.Wide) Way.Tall else Way.Wide } }, lock = { locked = true },
                            full = { store.platform.toggleFull() }, isFull = store.platform.full)
                        off.filter { it in listOf(Ctl.Minimise, Ctl.Bookmark, Ctl.Cast, Ctl.Party, Ctl.Turn, Ctl.Lock, Ctl.Previous, Ctl.Next, Ctl.Full) }
                            .flatMap { keysOf(it, acts) }.map { k -> PKey(k.icon, k.label, { panel = null; k.go() }, k.tint) }
                    },
                ), panel(430.dp, .62f).then(slide),
                sourceOf = ::sourceOf, failed = tried.map { it.stream }.toSet() - pick, slow = slow - patient, want = want, dubs = dubs, timing = timing.state,
                onClose = { panel = null },
            )
        }
    } }
}

/**
 * The line of [cues] on as it plays ([lateMs] later), drawn by [draw]: one translated inside the video, Subtitle 2's. Of its own,
 * as the player's place moves five times a second and read in the player's screen it drew all of that again each time, the
 * video jerking: here it is drawn again only as the line changes.
 */
@Composable
private fun LinesOver(cues: List<Cue>, player: Player, lateMs: Long, draw: @Composable (String) -> Unit) {
    val text by remember(cues, player, lateMs) { derivedStateOf { saidAt(cues, player.positionMs - lateMs) } }
    val bare = LocalStore.current.prefs.subtitles.noSounds
    text?.let { if (bare) withoutSounds(it) else it }?.takeIf { it.isNotBlank() }?.let { draw(it) }
}

@Composable
private fun UpNext(e: Episode, player: Player, held: Boolean, onUnheld: () -> Unit, modifier: Modifier, onPlay: () -> Unit, skipped: Int, first: String?, onSkipped: () -> Unit, onHide: () -> Unit) {
    val type = LocalType.current
    // What is left of it as time passes for who watches: at twice the speed, half as long.
    val left by remember(player) { derivedStateOf { val ms = (player.durationMs - player.positionMs).coerceAtLeast(0) / player.speed.coerceAtLeast(.1f); kotlin.math.ceil(ms / 1000).toInt() } }
    // A television's remote ([held], out of the bar): the focus on Play now, Right to Hide (Discord: it couldn't be reached). Left of the
    // first goes back in the video and Down into the bar, as without it.
    val keys = remember { List(3) { FocusRequester() } }
    var on by remember { mutableIntStateOf(-1) }
    fun to(i: Int): Boolean { runCatching { keys[i].requestFocus() }; return true }
    fun Modifier.spot(i: Int) = focusRequester(keys[i]).onFocusChanged { if (it.isFocused) on = i else if (on == i) on = -1 }
    // After the player's own taking of the focus, as its bar or a panel closes.
    LaunchedEffect(held) { if (held) { delay(150); keys[0].take() } }
    val gone by rememberUpdatedState(onUnheld)
    DisposableEffect(Unit) { onDispose { gone() } }
    Column(modifier.width(300.dp).onKeyEvent { k -> if (!held || on < 0 || k.type != KeyEventType.KeyDown) false else when (k.key) {
        Key.DirectionRight -> if (on == 0) to(1) else true
        Key.DirectionLeft -> if (on == 1) to(0) else false
        Key.DirectionDown -> if (skipped > 0 && on < 2) to(2) else false
        Key.DirectionUp -> if (on == 2) to(0) else true
        else -> false
    } }.videoPane(RoundedCornerShape(18.dp)).padding(18.dp)) {
        Txt(tr("Next in {1} s", left), type.small.copy(color = Ink.pandan))
        Txt(e.full(), type.row, Modifier.padding(top = 4.dp, bottom = if (skipped > 0) 4.dp else 14.dp), 2)
        // Skip filler went past some: how many, and the first of them to play all the same.
        if (skipped > 0) Txt(if (skipped == 1) tr("A filler episode skipped") else tr("{1} filler episodes skipped", skipped), type.small.copy(color = Ink.mute), Modifier.padding(bottom = 14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button(tr("Play now"), Icons.play, Look.Primary, Modifier.spot(0), onClick = onPlay); Button(tr("Hide"), modifier = Modifier.spot(1), onClick = onHide) }
        if (skipped > 0) Button(first?.let { tr("Play episode {1}", it) } ?: tr("Play the filler too"), modifier = Modifier.padding(top = 10.dp).then(Modifier.spot(2)), onClick = onSkipped)
    }
}

/**
 * An episode over whose next doesn't play by itself (Settings, Player): the next offered, in Up next's place, and to play them by themselves
 * from now on. The player closed there without a word, and was taken for broken (wissem2410 and others, Discord). Back closes it.
 */
@Composable
private fun StoppedAtEnd(e: Episode, held: Boolean, onUnheld: () -> Unit, modifier: Modifier, onPlay: (always: Boolean) -> Unit) {
    val type = LocalType.current
    // A television's remote: the focus on Play now, Down to the other, and from there into the bar.
    val keys = remember { List(2) { FocusRequester() } }
    var on by remember { mutableIntStateOf(-1) }
    fun to(i: Int): Boolean { runCatching { keys[i].requestFocus() }; return true }
    fun Modifier.spot(i: Int) = focusRequester(keys[i]).onFocusChanged { if (it.isFocused) on = i else if (on == i) on = -1 }
    LaunchedEffect(held) { if (held) { delay(150); keys[0].take() } }
    val gone by rememberUpdatedState(onUnheld)
    DisposableEffect(Unit) { onDispose { gone() } }
    Column(modifier.width(300.dp).onKeyEvent { k -> if (!held || on < 0 || k.type != KeyEventType.KeyDown) false else when (k.key) {
        Key.DirectionDown -> if (on == 0) to(1) else false
        Key.DirectionUp -> if (on == 1) to(0) else true
        Key.DirectionRight -> true
        else -> false
    } }.videoPane(RoundedCornerShape(18.dp)).padding(18.dp)) {
        Txt(tr("Next episode"), type.small.copy(color = Ink.pandan))
        Txt(e.full(), type.row, Modifier.padding(top = 4.dp, bottom = 14.dp), 2)
        Button(tr("Play now"), Icons.play, Look.Primary, Modifier.spot(0)) { onPlay(false) }
        Button(tr("Always play the next one"), modifier = Modifier.padding(top = 10.dp).then(Modifier.spot(1))) { onPlay(true) }
    }
}

/**
 * Paused a while: what is playing, on a shade from the left. A show's logo where it has one, else its name; the episode and what happens in it;
 * a film's rating in a small box (what is in it is said as it starts, not here: too big a list over a paused picture, the owner); how much is left; and the key that carries on, where there is one ([hint]).
 */
@Composable
internal fun Resting(t: Title, e: Episode, d: Details?, rated: Pair<String?, String?>, look: EpisodeLook?, film: Boolean, atMs: Long, lengthMs: Long, hint: String?, /** How fast it plays; 0 for what has no end. */ speed: Float = 1f) {
    val type = LocalType.current; val wide = LocalWide.current
    val dark = remember { androidx.compose.ui.graphics.Shadow(Color(0xCC000000), Offset(0f, 1f), 8f) }
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xE6000000), .5f to Color(0x99000000), 1f to Color(0x26000000)))) {
        Column(Modifier.align(Alignment.CenterStart).windowInsetsPadding(screenEdges).padding(start = if (wide) 72.dp else 32.dp, end = 32.dp).widthIn(max = if (wide) 640.dp else 480.dp)) {
            Txt(tr("You're watching"), type.label.copy(color = Color.White.copy(alpha = .75f), shadow = dark))
            val logo = rated.second
            var noLogo by remember(logo) { mutableStateOf(logo == null) }
            if (!noLogo) coil3.compose.AsyncImage(logo, t.name, Modifier.padding(top = 16.dp).height(if (wide) 88.dp else 60.dp).widthIn(max = if (wide) 380.dp else 260.dp),
                alignment = Alignment.CenterStart, contentScale = androidx.compose.ui.layout.ContentScale.Fit, onError = { noLogo = true })
            else Txt(t.name, (if (wide) type.hero else type.title).copy(color = Color.White, shadow = dark), Modifier.padding(top = 12.dp), 2)
            // As the controls say it: its year, its length, what it is; its rating in a small box.
            if (film) Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                val f = d?.title ?: t
                rated.first?.let { Txt(it, type.small.copy(color = Color.White.copy(alpha = .86f)), Modifier.border(1.dp, Color.White.copy(alpha = .45f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp), maxLines = 1) }
                val words = listOfNotNull(f.year?.toString(), lengthSaid(d?.minutes, lengthMs)?.let(::runTime), f.type?.takeIf { it != OWN_PLAY }?.let { typeName(it) }).joinToString("  ·  ")
                if (words.isNotEmpty()) Txt(words, type.label.copy(color = Color.White.copy(alpha = .85f), shadow = dark), maxLines = 1)
            }
            else {
                val score = LocalStore.current.episodeScore(t, e)
                val kind = episodeKind(t, e)
                if (place(e.season, e.number) != null || score != null || kind != null) Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    place(e.season, e.number)?.let { Txt(it, type.label.copy(color = Color.White.copy(alpha = .85f), shadow = dark)) }
                    score?.let { EpisodeScoreTag(it, dark = true, size = 18.dp) }
                    kind?.let { EpisodeKindPill(it, dark = true) }
                }
                (ownTitle(e.name, e.number) ?: look?.name)?.takeIf { it != t.name }?.let { Txt(it, (if (wide) type.title else type.row).copy(color = Color.White, shadow = dark), Modifier.padding(top = 6.dp), 2) }
            }
            // An episode's own story, else TMDB's for it, else the show's: most Asian dramas' episodes have none of their own.
            listOfNotNull(if (film) null else e.plot, if (film) null else look?.plot, if (film) null else LocalStore.current.episodePlot(t, e), d?.plot).firstOrNull { it.isNotBlank() }?.let { Txt(remember(it) { story(it) }, type.body.copy(color = Color.White.copy(alpha = .85f), shadow = dark), Modifier.padding(top = 12.dp), if (wide) 4 else 3) }
            // Where it is of how long, as the controls say it, and how much is left, a line of the accent's as the seek bar has it; none for what has no end (live).
            if (lengthMs > 0) androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 22.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(200.dp).height(4.dp).background(Color.White.copy(alpha = .25f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth((atMs.toFloat() / lengthMs).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
                }
                Txt("${clock(atMs)}  /  ${clock(lengthMs)}", type.small.copy(color = Color.White, shadow = dark), maxLines = 1)
                // When it will be over, as the controls say it, or how much is left where that is turned off: the two and the length were one too many (the owner).
                (endsAt(lengthMs, speed) { atMs } ?: leftText(lengthMs - atMs))?.let { Txt(it, type.small.copy(color = Color.White.copy(alpha = .65f), shadow = dark), maxLines = 1) }
            }
            hint?.let { Txt(it, type.small.copy(color = Color.White.copy(alpha = .55f), shadow = dark), Modifier.padding(top = 16.dp), 2) }
        }
    }
}

/**
 * Its age rating and what is in it, a line for each, how much said in words (Violence · Severe), beside a line of the accent's: as it starts.
 * In words again since three dots for how much weren't read at a glance (Probably Lying, Discord; the owner too).
 * [shown], 0 to 1, brings it in: the accent's line down from its top, each line of words as it is come to; back to 0 takes it away the
 * same way. Read where it is drawn, so its coming doesn't compose it again. [small]: a phone's, which its usual size took too much of.
 */
@Composable
internal fun AdviceMark(rating: String?, advice: List<Pair<String, Int>>, modifier: Modifier = Modifier, small: Boolean = false, shown: () -> Float = { 1f }) {
    val type = LocalType.current
    val style = if (small) type.row.copy(fontSize = 13.sp) else type.row
    val lines = listOfNotNull(rating?.let { tr("Age rating") to it }) + advice.mapNotNull { (k, m) -> adviceKind(k)?.let { it to adviceMuch(m) } }
    if (lines.isEmpty()) return
    // Read over any picture, a bright one too: a dark edge close round the letters.
    val dark = remember { androidx.compose.ui.graphics.Shadow(Color(0xF2000000), Offset(0f, 1f), 10f) }
    val accent = Ink.pandan
    Row(modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(if (small) 2.dp else 3.dp).fillMaxHeight().graphicsLayer { scaleY = shown().coerceIn(0f, 1f); transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f) }.background(accent, RoundedCornerShape(2.dp)))
        Column(Modifier.padding(start = if (small) 9.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (small) 2.dp else 4.dp)) {
            val each = 1f / lines.size
            lines.forEachIndexed { n, (what, much) ->
                // One text a line, for a language read from the right to put the two in its own order.
                Txt(androidx.compose.ui.text.buildAnnotatedString {
                    append(what)
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = .88f), fontWeight = androidx.compose.ui.text.font.FontWeight.Normal)); append(" · $much"); pop()
                }, style.copy(color = Color.White, shadow = dark), Modifier.graphicsLayer {
                    val p = ((shown() - n * each * .8f) / (each * 1.8f).coerceAtMost(1f)).coerceIn(0f, 1f); alpha = p; translationX = (1f - p) * -14.dp.toPx()
                }, maxLines = 1)
            }
        }
    }
}

/**
 * The same on one line, for who would rather have it so ([AdviceLook.Pill]): a pill of the player's glass, the rating lit in the accent, then each
 * kind and how much by three dots (white for mild, amber for moderate, red for severe), the words said to a screen reader. [shown], 0 to 1, opens
 * it from the rating to the right, each kind coming in as the glass reaches it and then its dots filling; back to 0 closes it the same way.
 */
@Composable
internal fun RatingPill(rating: String?, advice: List<Pair<String, Int>>, modifier: Modifier = Modifier, shown: () -> Float = { 1f }) {
    val type = LocalType.current
    val kinds = advice.mapNotNull { (k, m) -> adviceKind(k)?.let { it to m.coerceIn(1, 3) } }
    if (rating == null && kinds.isEmpty()) return
    val shape = RoundedCornerShape(18.dp)
    val dens = androidx.compose.ui.platform.LocalDensity.current
    // How far the rating reaches, from the pill's start: where it opens from.
    var first by remember { mutableIntStateOf(0) }
    val start = if (rating != null) 6.dp else 12.dp
    androidx.compose.foundation.layout.FlowRow(modifier.glass(shape).clip(shape).layout { m, c ->
        val p = m.measure(c); val t = shown().coerceIn(0f, 1f)
        layout((first + (p.width - first) * t).roundToInt().coerceIn(0, p.width), p.height) { p.place(0, 0) }
    }.padding(start = start, end = 12.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        rating?.let { r ->
            Txt(r, type.small.copy(color = Ink.on, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), Modifier
                .onGloballyPositioned { first = with(dens) { (start + 8.dp).roundToPx() } + it.size.width }
                .semantics { contentDescription = "${tr("Age rating")} · $r" }
                .background(Ink.pandan, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 1.dp), maxLines = 1)
        }
        val each = 1f / (kinds.size + 1)
        kinds.forEachIndexed { n, (what, much) ->
            val hue = when (much) { 1 -> Color.White; 2 -> Color(0xFFF2B84B); else -> Ink.chili }
            // This one's own part of the whole coming in.
            fun part() = ((shown() - n * each * .8f) / (each * 1.8f)).coerceIn(0f, 1f)
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "$what · ${adviceMuch(much)}" }.graphicsLayer { val p = part(); alpha = p; translationX = (1f - p) * -14.dp.toPx() },
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Txt(what, type.small.copy(color = Color.White), maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { for (i in 1..3) Box(Modifier.size(5.dp).drawBehind {
                    drawCircle(if (i <= much && part() >= i / 3.5f) hue else Color.White.copy(alpha = .28f))
                }) }
            }
        }
    }
}

/** What the player's bar says under a title's name: its year, its length (else its first kind) and its age rating. */
data class BarFacts(val year: Int? = null, val genre: String? = null, val rating: String? = null,
    val minutes: Int? = null)

/** A kind of thing in a title, by IMDb's parents guide, in words; null for a kind not shown. */
private fun adviceKind(kind: String) = when (kind) { "NUDITY" -> tr("Nudity"); "VIOLENCE" -> tr("Violence"); "PROFANITY" -> tr("Profanity"); "ALCOHOL" -> tr("Alcohol and drugs"); "FRIGHTENING" -> tr("Frightening scenes"); else -> null }
private fun adviceMuch(much: Int) = when (much) { 1 -> tr("Mild"); 2 -> tr("Moderate"); else -> tr("Severe") }

/**
 * Under the title in the player's bar: a show's episode, a film's year and kind; then its age rating and the picture's quality, each in a box of its own
 * (as a film's page shows its rating).
 */
@Composable
private fun FactsLine(e: Episode, f: BarFacts, lengthMs: Long, quality: String?, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val words = if (e.number != null) e.full() else listOfNotNull(f.year?.toString(), lengthSaid(f.minutes, lengthMs)?.let(::runTime) ?: f.genre).joinToString("  ·  ")
    if (words.isEmpty() && f.rating == null && quality == null) return
    @Composable fun Boxed(it: String) = Txt(it, style.copy(fontSize = style.fontSize * .9f), Modifier.border(1.dp, Color.White.copy(alpha = .55f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp), maxLines = 1)
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (words.isNotEmpty()) Txt(words, style, Modifier.weight(1f, fill = false), maxLines = 1)
        f.rating?.let { Boxed(it) }
        quality?.let { Boxed(it) }
    }
}

/**
 * The player's title in its bar: its logo where it has one (as its page and the pause show it), else, or where the logo doesn't load, its name in words.
 * The logo kept to the bar's height, at most [widest] across.
 */
@Composable
private fun BarTitle(name: String, logo: String?, height: Dp, widest: Dp, style: androidx.compose.ui.text.TextStyle) {
    var noLogo by remember(logo) { mutableStateOf(false) }
    if (logo != null && !noLogo) coil3.compose.AsyncImage(logo, name, Modifier.padding(vertical = 2.dp).height(height).widthIn(max = widest),
        alignment = Alignment.CenterStart, contentScale = androidx.compose.ui.layout.ContentScale.Fit, onError = { noLogo = true })
    else Txt(name, style)
}

@Composable
private fun BoxScope.Controls(
    title: Title, e: Episode, player: Player, at: () -> Long, skips: List<Skip>, hasPrevious: Boolean, hasNext: Boolean, bar: FocusRequester, onBar: (Boolean) -> Unit,
    onSeek: (Long) -> Unit, onToggle: () -> Unit, onTurn: (Int) -> Unit, onParty: (PartyView) -> Unit, statsOn: Boolean = false, onStats: StatsPlace? = null, episodes: Boolean, onFit: () -> Unit, waiting: Boolean,
    marks: List<Long>, marked: Boolean, onMark: (() -> Unit)?, /** Its logo, drawn for its name where there is one. */ logo: String? = null, facts: BarFacts = BarFacts(), /** Where the remote is on its way to; -1 for nowhere. */ aim: Long = -1, /** To a phone, or another screen: null where there is none. */ onSend: (() -> Unit)? = null, onPanel: (Panel) -> Unit,
) = ControlsSized {
    val type = LocalType.current; val wide = LocalWide.current; val store = LocalStore.current; val p = store.prefs
    // Its bar's buttons where the person put them, or where the app has them (Settings → Player → Controls; PlayerLook.kt).
    val live = liveKindOf(player, title)
    val bars = barsOf(p, BarsKind.Tv, false).forLive(live)
    val early = LocalChoosing.current.early
    val acts = BarActs(p.step, early?.let { !it.paused } ?: (player.going && !player.ended), onToggle, { d -> onSeek((at() + d).coerceIn(0L, player.durationMs.coerceAtLeast(0L))) }, onTurn, hasPrevious, hasNext, onParty, store.party.active, mark = onMark, marked = marked, cast = onSend, toPhone = true,
        speed = { onPanel(Panel.More) }, speedNow = player.speed, mute = player.muting(), muted = player.silenced())
    val shade = remember(p.controlShade, p.shadeLevel) { shadeBand(p) }
    if (shade != null) Box(Modifier.fillMaxWidth().height(250.dp).align(Alignment.BottomCenter).background(shade))
    val shadow = keyShadowOf(p)
    fun androidx.compose.ui.text.TextStyle.shadowed() = if (shadow) copy(shadow = androidx.compose.ui.graphics.Shadow(Color(0x99000000), blurRadius = 8f)) else this
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = if (wide) 40.dp else 18.dp, vertical = 22.dp).clearOf(onStats)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                BarTitle(title.name, logo, 64.dp, 380.dp, type.title.shadowed())
                FactsLine(e, facts, player.durationMs, if (player.height > 0 && p.sizeMark) shownQuality(player.height, player.ratio) else null, type.label.copy(color = Ink.ivory.copy(alpha = .8f)).shadowed(), Modifier.padding(top = 6.dp))
                // A live channel's programme, and the next, where there is a guide.
                val (on, next) = programmeLines(title)
                if (on != null) Txt(on, type.label.copy(color = Ink.pandan).shadowed(), Modifier.padding(top = 4.dp), 1)
                if (next != null) Txt(next, type.small.copy(color = Ink.ivory.copy(alpha = .75f), fontWeight = androidx.compose.ui.text.font.FontWeight.Normal).shadowed(), Modifier.padding(top = 2.dp), 1)
            }
            if (live == LiveKind.None && early == null) EndsAt(player, { if (aim >= 0) aim else at() }, type.label.copy(color = Ink.ivory).shadowed(), Modifier.padding(start = 16.dp))
        }
        if (live != LiveKind.Edge) Timeline(player, at, skips, marks = marks, aim = aim, onSeek = onSeek)
        // Playing on the left, up to the time; the rest on the right, those before the first choice each on its own, the choices on one.
        val cut = bars.bottom.indexOf(Ctl.Time)
        val left = if (cut >= 0) bars.bottom.take(cut + 1) else emptyList()
        val right = bars.bottom.drop(cut + 1)
        val first = right.indexOfFirst { it.choice }.let { if (it < 0) right.size else it }
        // A remote comes down to the button that plays, wherever it is.
        @Composable fun Keys(c: Ctl) { val ks = keysOf(c, acts); if (ks.isNotEmpty() && early.dims(c)) Box(Modifier.faint(ks[0].label)) { Group { for (k in ks) Key(k.icon) {} } } else if (ks.isNotEmpty()) Group { for (k in ks) Key(k.icon, if (c == Ctl.Play) Modifier.focusRequester(bar) else Modifier, tint = k.tint.takeIf { it != Color.White }, onClick = k.go) } }
        // Seeking stays with left and right until a remote comes down here.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp, bottom = 4.dp).onFocusChanged { if (it.hasFocus) onBar(true) }.focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            // Previous and next together, as they always were; any others each in its own.
            var i = 0
            while (i < left.size) {
                val c = left[i]
                if (c == Ctl.Time) { if (live == LiveKind.None) PlayTime(player, at, type.small.copy(color = Ink.ivory), within = Modifier.padding(horizontal = 6.dp)) else LivePill(player, at, live, type.small.copy(color = Ink.ivory), onSeek = onSeek); i++; continue }
                if (c == Ctl.Previous && left.getOrNull(i + 1) == Ctl.Next && (hasPrevious || hasNext)) { Group { if (hasPrevious) Key(PlayerIcons.previous) { onTurn(-1) }; if (hasNext) Key(PlayerIcons.next) { onTurn(1) } }; i += 2; continue }
                // The choices put here are drawn as the bar's others are, those side by side on one ground.
                if (c.choice) { val run = left.drop(i).takeWhile { it.choice }; ChoiceBar(episodes, onFit, onPanel, own = run, acts = acts); i += run.size; continue }
                Keys(c); i++
            }
            Spacer(Modifier.weight(1f))
            for (c in right.take(first)) Keys(c)
            if (onStats != null) Group { val name = tr("Torrent details"); Key(PlayerIcons.info, Modifier.semantics { contentDescription = name }, tint = if (statsOn) Ink.pandan else Ink.ivory, onLong = onStats::next, onClick = onStats::toggle) }
            // Each thing to choose by its name, as the phone has them.
            if (first < right.size) ChoiceBar(episodes, onFit, onPanel, own = right.drop(first), acts = acts, playFocus = bar)
        }
    }
    if (early != null) EarlyPlay(early, null, Modifier.align(Alignment.Center))
    else if (!(player.going && !player.ended) && !waiting) Icon(PlayerIcons.pause, 60.dp, modifier = Modifier.align(Alignment.Center))
}

/**
 * A phone's controls come up from nothing, slowly at first ([rises]): begun as the tap lifts, there is no wait, and a second tap
 * that makes it a double one (the controls put away again) comes before there is much to see.
 */
@Composable
private fun BoxScope.RisingControls(rises: Boolean, content: @Composable () -> Unit) = ControlsSized {
    val up = remember { androidx.compose.animation.core.Animatable(if (rises) 0f else 1f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(220, easing = { it * it * it })) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = up.value }) { content() }
}

/** For fingers: the way out on top, playing in the middle, the line of time below. */
@Composable
private fun BoxScope.TouchControls(
    title: Title, e: Episode, player: Player, at: () -> Long, skips: List<Skip>, hasPrevious: Boolean, hasNext: Boolean, step: Int, onBack: () -> Unit, onSeek: (Long) -> Unit, onStep: (Long) -> Unit, onToggle: () -> Unit, onTurn: (Int) -> Unit, onHold: () -> Unit,
    onParty: (PartyView) -> Unit, onFloat: () -> Unit, /** Made small inside the app; null where it can't be (a TV). */ onMinimise: (() -> Unit)?, onRotate: () -> Unit, onLock: () -> Unit, desk: Boolean, statsOn: Boolean, onStats: StatsPlace?, onQuick: (Quick) -> Unit, onFit: () -> Unit, episodes: Boolean, onCast: (() -> Unit)?, casting: Boolean, waiting: Boolean,
    marks: List<Long>, marked: Boolean, onMark: (() -> Unit)?, /** Its logo, drawn for its name where there is one. */ logo: String? = null, facts: BarFacts = BarFacts(), /** Where its title at the top ends, in the window; 0 once gone. */ onTop: (Float) -> Unit = {}, /** Where its title starts across, in the window. */ onTitleAt: (Float) -> Unit = {}, onPanel: (Panel) -> Unit,
) = RisingControls(!desk && LocalStore.current.prefs.doubleTap) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val p = store.prefs
    // Each button on the bar the person put it on, in their order, or where the app has them (Settings → Player → Controls; PlayerLook.kt).
    val live = liveKindOf(player, title)
    val bars = barsOf(p, if (desk) BarsKind.Desk else BarsKind.Touch, store.platform.canFloat).forLive(live)
    val ground = p.buttonGround; val glassy = ground != ButtonGround.Picture; val shadow = keyShadowOf(p)
    val playing = LocalChoosing.current.early?.let { !it.paused } ?: (player.going && !player.ended)
    val acts = BarActs(step, playing, onToggle, onStep, onTurn, hasPrevious, hasNext, onParty, store.party.active, onMinimise, onMark, marked, onCast, casting,
        onFloat.takeIf { store.platform.canFloat && (wide || !store.party.active) }, onRotate.takeIf { !desk }, onLock,
        { onQuick(Quick.Volume) }, store.platform.sound > 0f && !player.silenced(), { store.platform.toggleFull() }, store.platform.full, { onQuick(Quick.Speed) }, player.speed,
        player.muting(), player.silenced())
    // How dark the picture goes behind them.
    val shade = remember(p.controlShade, p.shadeLevel) { shadeOver(p) }
    if (shade != null) Box(Modifier.matchParentSize().background(shade))
    // Words on the picture itself have a shadow of their own where little is behind them.
    fun androidx.compose.ui.text.TextStyle.shadowed() = if (shadow) copy(shadow = androidx.compose.ui.graphics.Shadow(Color(0x99000000), blurRadius = 8f)) else this
    @Composable fun Round(icon: androidx.compose.ui.graphics.vector.ImageVector, tip: String, size: Int = 42, onClick: () -> Unit) = PlayerKey(icon, tip, size, onClick = onClick)
    val early = LocalChoosing.current.early
    @Composable fun Keys(c: Ctl, size: Int) { for (k in keysOf(c, acts)) if (early.dims(c)) Box(Modifier.faint(k.label)) { PlayerKey(k.icon, k.label, size, k.tint) {} } else PlayerKey(k.icon, k.label, size, k.tint, onClick = k.go) }
    var held by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(held) { if (held != null) { delay(700); held = null } }
    // The time and the length, on glass of its own where the buttons have it.
    @Composable fun Time(modifier: Modifier) = if (live != LiveKind.None) LivePill(player, at, live, type.small.copy(color = Color.White).shadowed(), modifier, onSeek) else PlayTime(player, at, type.small.copy(color = Color.White).shadowed(), modifier, if (glassy) Modifier.glass(RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 5.dp) else Modifier)
    // A phone's time and how full the battery is, as the system's own bar is hidden: on whichever bar the person put it.
    // The battery as a phone's widgets show it (asked on Discord): how full, round a circle, the number in it; red when low.
    @Composable fun Clocked(modifier: Modifier) = Row(modifier.then(if (glassy) Modifier.glass(RoundedCornerShape(16.dp)).padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp) else Modifier.padding(horizontal = 6.dp)),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Txt(rememberClock(), type.small.copy(color = Color(0xE6FFFFFF)).shadowed())
        store.platform.battery?.let { full -> BatteryRing(full, shadow) }
    }
    CompositionLocalProvider(LocalGround provides ground, LocalKeyShadow provides shadow) {
    // The top bar's buttons at the right, Minimise among them, in the person's order (first, beside Bookmark, unless moved).
    val tops = bars.top
    // Any button may be on any bar: the choices (Episodes, Subtitles, the picture's fit…) are the choices' own bar wherever they are (KnightX,
    // Discord: they were drawn only in the middle and after the time, and were missing on the top bar and before it).
    @Composable fun Run(l: List<Ctl>, size: Int, time: Modifier = Modifier, clock: Modifier = Modifier) = GlassRun { for (r in runsOf(l)) when {
        r[0].choice -> ChoiceBar(episodes, onFit, onPanel, light = true, own = r, acts = acts, inRun = true)
        r[0] == Ctl.Time -> Time(time); r[0] == Ctl.Clock -> Clocked(clock); else -> Keys(r[0], size)
    } }
    @Composable fun TopKeys() = Run(tops, 42, Modifier.padding(horizontal = 4.dp), Modifier.padding(end = 4.dp))
    // A phone held upright has no room for them all beside the title: the buttons go on a line of their own under it, to the right.
    val apart = !wide && !desk && tops.isNotEmpty()
    DisposableEffect(Unit) { onDispose { onTop(0f) } }
    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = LocalStore.current.platform.topBar * 100 / p.turning.controlSize.coerceAtLeast(1)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 10.dp, vertical = 8.dp)
        .onGloballyPositioned { val foot = it.boundsInRoot().bottom; onTop(foot); onStats?.topFoot = foot }) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
        // Grouped: the way out and the title on one pill; Separate: the title on its own.
        Row(Modifier.then(if (ground == ButtonGround.Grouped) Modifier.glass(RoundedCornerShape(30.dp)).padding(end = 14.dp) else Modifier), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            // Larger than the others, and off the edge where the phone's own back swipe is: it was hard to press lying down.
            Box(Modifier.padding(start = if (ground == ButtonGround.Grouped) 0.dp else 4.dp)) { Round(PlayerIcons.back, tr("Back"), 50, onClick = onBack) }
            Column(Modifier.weight(1f, fill = false).padding(horizontal = 6.dp).onGloballyPositioned { onTitleAt(it.boundsInRoot().left) }.then(if (ground == ButtonGround.Separate) Modifier.glass(RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 5.dp) else Modifier)) {
                BarTitle(title.name, logo, if (wide) 64.dp else 46.dp, if (wide) 300.dp else 210.dp, type.row.copy(color = Color.White).shadowed())
                FactsLine(e, facts, player.durationMs, if (wide && player.height > 0 && p.sizeMark) shownQuality(player.height, player.ratio) else null, type.small.copy(color = Color(0xE6FFFFFF)).shadowed(), Modifier.padding(top = 3.dp))
                // A live channel's programme, and the next, where there is a guide.
                val (on, next) = programmeLines(title)
                if (on != null) Txt(on, type.small.copy(color = Ink.pandan).shadowed(), Modifier.padding(top = 1.dp), 1)
                if (next != null) Txt(next, type.small.copy(color = Color(0xCCFFFFFF), fontWeight = androidx.compose.ui.text.font.FontWeight.Normal).shadowed(), Modifier.padding(top = 1.dp), 1)
            }
        }
        }
        if (!apart) TopKeys()
    }
    // More than fit go along under the finger, rather than the last being squeezed away.
    if (apart) Box(Modifier.fillMaxWidth().padding(top = 2.dp), Alignment.CenterEnd) { Box(Modifier.horizontalScroll(rememberScrollState())) { TopKeys() } }
    }
    // In the middle: on a phone, play and ten seconds either side (another episode is in Episodes, or a swipe in a short drama); with a mouse
    // nothing but a paused one's sign, the buttons being in the bar below as players on a computer have them, unless the person put them in
    // the middle of the computer's own bars (Bars.computer: a phone's are its own).
    // The sign plays when clicked: where a click on the picture brings and hides the controls (Prefs.clickControls), a click on it would only hide them.
    val circle = androidx.compose.foundation.shape.CircleShape
    if (early != null && Ctl.Play !in bars.middle) EarlyPlay(early, onToggle, Modifier.align(Alignment.Center))
    else if (desk && Ctl.Play !in bars.middle) { if (!playing && !waiting) Box(Modifier.align(Alignment.Center).pressable(36.dp, inside = circle, onClick = onToggle).then(if (glassy) Modifier.glass() else Modifier.smokeGlass(circle, Color(0x66000000), BUTTON_VEIL)).size(72.dp), Alignment.Center) { Icon(PlayerIcons.play, 40.dp, Color.White) } }
    if (bars.middle.isNotEmpty()) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(if (wide) 30.dp else 10.dp), Alignment.CenterVertically) {
        // With glass, each in the middle is a round of its own.
        CompositionLocalProvider(LocalGround provides if (glassy) ButtonGround.Separate else ground) {
            for (c in bars.middle) when (c) {
                // While it loads, the dots are there.
                Ctl.Play -> if (early != null) EarlyPlay(early, onToggle) else Box(Modifier.size(76.dp), Alignment.Center) { if (!waiting) Box(Modifier.pressable(36.dp, onClick = onToggle).then(if (glassy) Modifier.glass() else Modifier.smokeGlass(circle, Color(0x66000000), BUTTON_VEIL)).size(72.dp), Alignment.Center) { Icon(if (playing) PlayerIcons.pause else PlayerIcons.play, 40.dp, Color.White) } }
                Ctl.Time -> Time(Modifier)
                Ctl.Clock -> Clocked(Modifier)
                else -> if (c.choice) ChoiceBar(episodes, onFit, onPanel, light = true, own = listOf(c), acts = acts) else Keys(c, 54)
            }
        }
    }
    held?.let { Txt(player.said(it), type.title.copy(color = Color.White), Modifier.align(Alignment.Center).offset(y = (-78).dp)) }
    // The phone's own bar (the home line) is room enough below them: their own room is the least, not added to it, so they sit as low as a phone's own player's.
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal).union(WindowInsets(bottom = if (wide) 10.dp else 24.dp))).padding(start = 16.dp, end = 12.dp).clearOf(onStats)) {
        // Over the end of the line, in the room a finger has above it: held, it says the end from there.
        if (live == LiveKind.None && early == null) EndsAt(player, { held ?: at() }, type.small.copy(color = Color.White).shadowed(), Modifier.align(Alignment.End).padding(end = 4.dp).offset(y = 8.dp),
            if (glassy) Modifier.glass(RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 3.dp) else Modifier)
        if (live != LiveKind.Edge) Box(Modifier.fillMaxWidth().padding(start = 4.dp)) { Timeline(player, at, skips, { held = it; onHold() }, marks, onSeek = onSeek) }
        // One line under the timeline: playing on the left up to the time, choosing on the right (the choices on the video's own shade, or glass);
        // a phone's volume is its keys, the speed in More. Those after the last choice (a computer's volume and full screen) come after the rest.
        val cut = bars.bottom.indexOf(Ctl.Time)
        val left = if (cut >= 0) bars.bottom.take(cut + 1) else emptyList()
        val right = bars.bottom.drop(cut + 1)
        val last = right.indexOfLast { it.choice }
        val chosen = if (last >= 0) right.take(last + 1) else right
        val after = if (last >= 0) right.drop(last + 1) else emptyList()
        // The time and battery put among the choices: just before them.
        val clockFirst = Ctl.Clock in chosen
        val size = if (desk) 40 else 36
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(if (desk) 2.dp else 8.dp), Alignment.CenterVertically) {
            // On a phone at most near half the line, going along under the finger past that: the time and the choices after it keep their room.
            if (left.size > 1) Box(if (desk) Modifier else Modifier.layout { m, c -> val b = m.measure(c.copy(minWidth = 0, maxWidth = c.maxWidth * 45 / 100)); layout(b.width, b.height) { b.place(0, 0) } }.horizontalScroll(rememberScrollState())) { Run(left - Ctl.Time, 40) }
            if (cut >= 0) Time(if (desk || left.size > 1) Modifier.padding(start = 10.dp, end = 8.dp) else Modifier.padding(start = 4.dp))
            Box(Modifier.weight(1f), Alignment.CenterEnd) { Row(verticalAlignment = Alignment.CenterVertically) {
                if (clockFirst) Clocked(Modifier.padding(end = 4.dp))
                if (chosen.any { it != Ctl.Clock }) ChoiceBar(episodes, onFit, onPanel, light = true, own = chosen - Ctl.Clock, acts = acts)
            } }
            if (onStats != null) PlayerKey(PlayerIcons.info, null, tr("Torrent details"), size, if (statsOn) Ink.pandan else Color.White, onLong = onStats::next, onClick = onStats::toggle)
            if (after.isNotEmpty()) Run(after, 40)
        }
    }
    }
}

/** [l] as it is drawn: choices side by side together (one [ChoiceBar]), any other button by itself. */
internal fun runsOf(l: List<Ctl>): List<List<Ctl>> = buildList<MutableList<Ctl>> { for (c in l) if (c.choice && lastOrNull()?.last()?.choice == true) last() += c else add(mutableListOf(c)) }

/** Episodes, subtitles, sound, streams, the rest and the picture's fit, each a picture, with its word where chosen.
 *  On one glass ground, or [light]: smaller, on the video's own shade, as a phone and a computer have them. The pictures alone unless names are chosen
 *  (Settings → Player, Names on the buttons), and where the words don't fit: each says its name under the mouse, or on a TV the one the remote is on. */
@Composable
private fun ChoiceBar(episodes: Boolean, onFit: () -> Unit, onPanel: (Panel) -> Unit, light: Boolean = false, /** The buttons in the person's order (Settings → Player → Controls), any of them; null: the app's choices. */ own: List<Ctl>? = null, acts: BarActs? = null, /** On the button that plays: a TV's bar is come to there. */ playFocus: FocusRequester? = null,
    /** Among other buttons, on their ground ([GlassRun]): none of its own, nor going along by itself. */ inRun: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val words = if (light) type.small.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, shadow = androidx.compose.ui.graphics.Shadow(Color(0x99000000), blurRadius = 6f)) else type.label.copy(color = Color.White)
    val playing = LocalChoosing.current; val wide = LocalWide.current; val openers = LocalOpeners.current
    // Each panel's button known by its requester, the named and the short bar's apart (both are composed where the names are measured and don't fit).
    fun opener(c: BarChoice, named: Boolean) = if (c.faint) Modifier.faint(c.label) else c.panel?.let { Modifier.focusRequester(openers.of(it, named)) } ?: c.focus?.let { Modifier.focusRequester(it) } ?: Modifier
    // Sub and Dub beside the quality where there is room; a phone held upright has them in Quality only.
    val dubsHere = playing.dubs.size > 1 && wide
    // The most used first; the picture's fit last, beside the volume and full screen on a computer.
    val order = own ?: listOf(Ctl.Episodes, Ctl.Subtitles, Ctl.Speech, Ctl.Audio, Ctl.Sources, Ctl.Quality, Ctl.More, Ctl.Speed, Ctl.Fit)
    val choices = buildList<BarChoice> { for (c in order) { val from = size; when (c) {
        Ctl.Episodes -> if (episodes) add(BarChoice(PlayerIcons.episodes, Panel.Episodes.label, panel = Panel.Episodes) { onPanel(Panel.Episodes) })
        Ctl.Subtitles -> add(BarChoice(PlayerIcons.captions, Panel.Subtitles.label, panel = Panel.Subtitles) { onPanel(Panel.Subtitles) })
        // Out of step: timed to the speech at once, what it did said over the video.
        Ctl.Speech -> if (playing.canTime) add(BarChoice(PlayerIcons.timed, tr("Time by speech"), accent = PlayerIcons.timedClock, go = playing.onTime))
        Ctl.Audio -> add(BarChoice(PlayerIcons.audio, Panel.Audio.label, panel = Panel.Audio) { onPanel(Panel.Audio) })
        // Where it is from, by its name; then its quality, the size playing in place of a picture.
        Ctl.Sources -> add(BarChoice(PlayerIcons.streams, playing.source ?: Panel.Sources.label, dot = if (playing.loading) Color(0xFFE9A93A) else Color(0xFF2FBF71), panel = Panel.Sources) { onPanel(Panel.Sources) })
        Ctl.Quality -> add(BarChoice(PlayerIcons.quality, Panel.Quality.label, playing.quality, panel = Panel.Quality) { onPanel(Panel.Quality) })
        Ctl.More -> add(BarChoice(PlayerIcons.more, Panel.More.label, panel = Panel.More) { onPanel(Panel.More) })
        Ctl.Fit -> add(BarChoice(PlayerIcons.fit, store.prefs.fit.label, go = onFit))
        // Any other the person put among them: as it is elsewhere.
        else -> if (acts != null) for (k in keysOf(c, acts)) add(BarChoice(k.icon, k.label, tint = k.tint, focus = playFocus.takeIf { c == Ctl.Play }, go = k.go))
    }; if (playing.early.dims(c)) for (i in from until size) this[i].faint = true } }
    val ground = store.prefs.buttonGround
    // Separate: each on a pill of its own glass; Grouped: all of them on one (a TV's bar always is, on dark glass where there is no other).
    val apart = ground == ButtonGround.Separate
    fun Modifier.own(shape: androidx.compose.ui.graphics.Shape) = if (apart) this.smokeGlass(shape, Color(if (store.prefs.solid) 0xF01A1C22 else 0x6B16181DL), BUTTON_VEIL, Color(0x2EFFFFFF)) else this
    // [all]: each says its name; else only the one a remote is on, the others their pictures (a TV where the names don't fit).
    @Composable fun Named(all: Boolean = true, named: Boolean = all) {
        val shape = RoundedCornerShape(26.dp)
        val pill = !inRun && (if (light) ground == ButtonGround.Grouped else !apart)
        Row(Modifier.then(if (!pill) Modifier else if (light || ground != ButtonGround.Picture) Modifier.glass(shape).padding(horizontal = 4.dp) else Modifier.smokeGlass(shape, Color(0x99101216), BUTTON_VEIL, Color(0x33FFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp)).focusGroup(), Arrangement.spacedBy(if (light && !apart) 0.dp else if (apart) 6.dp else 2.dp), Alignment.CenterVertically) {
            for (c in choices) {
                if (c.badge != null && dubsHere) DubSwitch(playing, light)
                var on by remember { mutableStateOf(false) }
                Row(Modifier.then(opener(c, named)).onFocusChanged { on = it.hasFocus }.pressable(20.dp, onClick = c.go).own(RoundedCornerShape(20.dp)).height(if (light) 40.dp else 44.dp).padding(horizontal = if (light) 9.dp else 12.dp), Arrangement.spacedBy(if (light) 6.dp else 8.dp), Alignment.CenterVertically) {
                    // Its quality says itself: its name beside it only where all are named.
                    if (all || (on && (store.prefs.focusNames || !store.platform.isTv)) || c.dot != null) { ChoiceMark(c, if (light) 18.dp else 20.dp); if (c.badge == null || all) Txt(c.label, words, if (c.dot != null) Modifier.widthIn(max = 150.dp) else Modifier) }
                    else Box(Modifier.semantics { contentDescription = c.label }) { ChoiceMark(c, if (light) 18.dp else 20.dp) }
                }
            }
        }
    }
    @Composable fun Bare() = Row(Modifier.focusGroup().then(if (!inRun && ground == ButtonGround.Grouped) Modifier.glass(RoundedCornerShape(26.dp)).padding(horizontal = 4.dp) else Modifier), Arrangement.spacedBy(if (apart) 6.dp else 0.dp), Alignment.CenterVertically) {
        for (c in choices) if (c.dot != null) Row(opener(c, false).pressable(20.dp, onClick = c.go).own(RoundedCornerShape(20.dp)).height(40.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            ChoiceMark(c, 18.dp); Txt(c.label, words, Modifier.widthIn(max = if (wide) 150.dp else 96.dp))
        }
        else if (c.badge == null) Box(opener(c, false)) { PlayerKey(c.icon, c.accent, c.label, 40, c.tint ?: Color.White, onClick = c.go) }
        else { if (dubsHere) DubSwitch(playing, light); Box(opener(c, false).semantics { contentDescription = c.label }.pressable(20.dp, onClick = c.go).own(RoundedCornerShape(20.dp)).height(40.dp).padding(horizontal = 6.dp), Alignment.Center) { ChoiceMark(c, 18.dp) } }
    }
    // Where the names don't fit (a TV in a long language, with Episodes), they give way rather than run off the edge.
    // A row that scrolls cuts what is drawn outside it: room within for the ring a button has under the mouse (6dp out).
    androidx.compose.ui.layout.SubcomposeLayout { c ->
        // On a line that goes along there is no end to fit in: the pictures alone.
        val named = if (store.prefs.buttonNames && c.hasBoundedWidth) subcompose("named") { Named() }.map { it.measure(androidx.compose.ui.unit.Constraints()) } else null
        val shown = if (named != null && named.maxOf { it.width } <= c.maxWidth) named
            else if (inRun) subcompose("short") { Bare() }.map { it.measure(c.copy(minWidth = 0)) }
            else subcompose("short") { Box(Modifier.horizontalScroll(rememberScrollState())) { Box(Modifier.padding(horizontal = 6.dp)) { if (light) Bare() else Named(all = false) } } }.map { it.measure(c.copy(minWidth = 0)) }
        for (b in choices) b.panel?.let { openers.shows(it, shown === named) }
        layout(shown.maxOf { it.width }, shown.maxOf { it.height }) { shown.forEach { it.place(0, 0) } }
    }
}

/** One of the player's choices: its picture, or [badge] in its place (the quality playing, "1080p"), or a [dot] (the source: green playing, amber loading) before its name. */
private class BarChoice(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val badge: String? = null, val dot: Color? = null, val accent: androidx.compose.ui.graphics.vector.ImageVector? = null, val panel: Panel? = null, val tint: Color? = null, val focus: FocusRequester? = null, val go: () -> Unit) {
    /** It needs a video, and there is none yet ([Early]). */ var faint = false
}

/** The bar's buttons that open a panel, to give the focus back to as it closes: the named bar's or the short one's, whichever is shown. */
private class Openers {
    private val named = mutableMapOf<Panel, FocusRequester>(); private val short = mutableMapOf<Panel, FocusRequester>()
    // Each panel's own: the choices may be on several bars, the names fitting on one and not another.
    private val namedShown = mutableSetOf<Panel>()
    fun shows(p: Panel, named: Boolean) { if (named) namedShown += p else namedShown -= p }
    fun of(p: Panel, named: Boolean): FocusRequester = (if (named) this.named else short).getOrPut(p) { FocusRequester() }
    fun at(p: Panel) = of(p, p in namedShown)
    /** To the streams' button, once the bar is there; false where it is on no bar. */
    suspend fun toSources(): Boolean { repeat(10) { delay(50); if (runCatching { at(Panel.Sources).requestFocus() }.getOrDefault(false) == true) return true }; return false }
}
private val LocalOpeners = androidx.compose.runtime.staticCompositionLocalOf { Openers() }

@Composable
private fun ChoiceMark(c: BarChoice, size: Dp) {
    c.dot?.let { return Box(Modifier.size(8.dp).background(it, androidx.compose.foundation.shape.CircleShape)) }
    val b = c.badge ?: return Box { Icon(c.icon, size, c.tint ?: Color.White); c.accent?.let { Icon(it, size, Ink.pandan) } }
    Box(Modifier.heightIn(min = size).background(Color.White, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp), Alignment.Center) {
        Txt(b, LocalType.current.small.copy(color = Color.Black, fontWeight = androidx.compose.ui.text.font.FontWeight.Black, fontSize = 11.sp), maxLines = 1)
    }
}

/** Sub | Dub on the bar: the one playing lit, the other a press away, the same moment of the same episode. */
@Composable
private fun DubSwitch(playing: Choosing, light: Boolean) {
    val shape = RoundedCornerShape(15.dp)
    Row(Modifier.then(if (playing.early != null) Modifier.faint(null) else Modifier).padding(horizontal = 4.dp).height(30.dp).border(1.dp, Color(0x66FFFFFF), shape).padding(2.dp).focusGroup(), verticalAlignment = Alignment.CenterVertically) {
        playing.dubs.forEachIndexed { i, d ->
            val on = i == playing.dub
            Box(Modifier.fillMaxHeight().then(if (on) Modifier.background(Color.White, RoundedCornerShape(13.dp)) else Modifier)
                .pressable(13.dp, inside = RoundedCornerShape(13.dp)) { playing.onDub(i) }.padding(horizontal = 10.dp), Alignment.Center) {
                Txt(d, LocalType.current.small.copy(color = if (on) Color.Black else Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = if (light) 12.sp else 13.sp))
            }
        }
    }
}

@Composable
private fun Group(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.then(if (LocalStore.current.prefs.buttonGround != ButtonGround.Picture) Modifier.glass(RoundedCornerShape(24.dp)) else Modifier.smokeGlass(RoundedCornerShape(24.dp), Color(0xB3101216), BUTTON_VEIL)).padding(3.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
private fun Key(icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, tint: Color? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    Box(modifier.pressable(21.dp, onLong = onLong, onClick = onClick).size(42.dp), Alignment.Center) { if (tint != null) Icon(icon, 19.dp, tint) else Icon(icon, 19.dp) }


@Composable
private fun Timeline(p: Player, now: () -> Long, skips: List<Skip>, onHold: ((Long) -> Unit)? = null, marks: List<Long> = emptyList(),
    /** Swipe's on a phone: a white hairline with a small dot, as short-drama apps have it, thicker while held ([onHeld] told where, -1 let go). */ slim: Boolean = false, onHeld: (Long) -> Unit = {},
    /** Pictures of it are made ready as it shows ([Previews.ready]): not Swipe's, each of whose videos would be opened twice. */ early: Boolean = true,
    /** Where the remote is on its way to, -1 for nowhere: its picture is shown as under a finger. */ aim: Long = -1, onSeek: (Long) -> Unit) {
    // Nothing to be anywhere in yet: the line alone, as high as it will be.
    if (LocalChoosing.current.early != null) return Box(Modifier.fillMaxWidth().height(if (onHold != null) 36.dp else 22.dp), Alignment.Center) { Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0x2EFFFFFF), RoundedCornerShape(3.dp))) }
    // Held, it follows the finger and the video moves as it lets go.
    var held by remember { mutableLongStateOf(-1L) }
    val heldNow by rememberUpdatedState(onHeld)
    LaunchedEffect(held) { heldNow(held) }
    val thick by animateFloatAsState(if (held >= 0) 1f else 0f, tween(160), label = "thick")
    val hold by rememberUpdatedState(onHold)
    // The mouse over it, where there is one: what is there is shown above, as it is while held.
    var over by remember { mutableLongStateOf(-1L) }
    val previews = previewsOf(p)
    val look = if (held >= 0) held else if (over >= 0) over else aim
    LaunchedEffect(look) { if (look >= 0) previews?.preview(look) }
    if (early && previews != null) LaunchedEffect(previews, p.durationMs) { while (!previews.ready()) delay(500) }
    Box(Modifier.fillMaxWidth()) {
    Box(Modifier.fillMaxWidth().height(if (onHold != null) 36.dp else 22.dp).pointerInput(Unit) { detectTapGestures { onSeek((p.durationMs * it.x / size.width).toLong()) } }.pointerInput(previews) {
        if (previews == null) return@pointerInput
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) {
            androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.input.pointer.PointerEventType.Move -> if (e.changes.firstOrNull()?.type == androidx.compose.ui.input.pointer.PointerType.Mouse && p.durationMs > 0) over = (p.durationMs * (e.changes.first().position.x / size.width).coerceIn(0f, 1f)).toLong()
            androidx.compose.ui.input.pointer.PointerEventType.Exit -> over = -1
        } } }
    }.pointerInput(Unit) {
        detectHorizontalDragGestures({ held = (p.durationMs * it.x / size.width).toLong() }, { if (held >= 0) onSeek(held.coerceIn(0, p.durationMs)); held = -1 }, { held = -1 }) { c, by -> c.consume(); held = (held + (p.durationMs * by / size.width).toLong()).coerceIn(0, p.durationMs); hold?.invoke(held) }
    }.drawBehind {
        if (slim) line(p, if (held >= 0) held else now(), skips, (2 + 3 * thick).dp.toPx(), (3 + 4 * thick).dp.toPx(), slim = true)
        else line(p, if (held >= 0) held else now(), skips, 6.dp.toPx(), 8.dp.toPx())
        // Its bookmarks, a short line across it at each.
        val tall = if (slim) 10.dp.toPx() else 14.dp.toPx()
        if (p.durationMs > 0) for (m in marks) { val x = size.width * (m.toFloat() / p.durationMs).coerceIn(0f, 1f); drawRoundRect(BOOKMARK_TICK, Offset(x - 1.5.dp.toPx(), (size.height - tall) / 2), Size(3.dp.toPx(), tall), CornerRadius(1.5.dp.toPx())) }
    })
    if (previews != null && look >= 0 && p.durationMs > 0) Preview(previews, p.said(look), look.toFloat() / p.durationMs, p.ratio)
    }
}

/** What shows other moments of [p]'s video. Each is read from the stream: null where the person turned them off, and over mobile data. */
@Composable
private fun previewsOf(p: Player): Previews? { val store = LocalStore.current; return p.previews?.takeIf { previewsHere && store.prefs.previews && !store.platform.metered } }

/** A finger swiping sideways over the video: from where, and where it is now ([to], kept once let go, for what says it to fade away). */
@androidx.compose.runtime.Stable
internal class SeekSlide {
    var on by mutableStateOf(false)
    var from by mutableLongStateOf(0L); private set
    var to by mutableLongStateOf(0L); private set
    fun go(from: Long, to: Long) { this.from = from; this.to = to; on = true }
}

/**
 * Seeking with the controls away: the line of time alone and its time, where the full one is, without its shade.
 * Swiped sideways ([slide]), what is there rides over the line's knob: its picture, where the player makes them, its time and how far
 * that is; the subtitles make room ([ownLines]: the player's own are hidden already, others drawn for them). A television's remote on its
 * way to [aim] (-1 for nowhere) has the picture there over the line too. Moved by double taps ([leapt], so many seconds in this run of
 * them), that is on the line's knob in place of the time, as YouTube has it.
 */
@Composable
private fun BoxScope.SeekGlance(p: Player, now: () -> Long, skips: List<Skip>, slide: SeekSlide, aim: Long = -1, leapt: Int = 0, ownLines: () -> Boolean) {
    val wide = LocalWide.current; val store = LocalStore.current; val small = LocalType.current.small.copy(color = Color.White)
    val on = slide.on
    // Swiped since it came up: the time at the left doesn't come in as the finger lifts.
    var swiped by remember { mutableStateOf(on) }
    val previews = previewsOf(p)
    LaunchedEffect(aim) { if (aim >= 0) previews?.preview(aim) }
    if (on) {
        LaunchedEffect(previews) { swiped = true; if (previews != null) snapshotFlow { slide.to }.collect { previews.preview(it) } }
        DisposableEffect(p) { p.hideSubtitles(true); onDispose { p.hideSubtitles(ownLines()) } }
    }
    val shown by animateFloatAsState(if (on) 1f else 0f, if (store.light) snap() else tween(if (on) 120 else 200), label = "ride")
    if (shown > 0f) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(170.dp).graphicsLayer { alpha = shown }.background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x9E000000)))))
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal).union(WindowInsets(bottom = if (wide) 10.dp else 24.dp))).padding(start = 20.dp, end = 16.dp)) {
        // The remote's picture has a time of its own, which would lie over this one near the start.
        val under = previews != null && aim >= 0 && aim < p.durationMs * .3f
        if (!swiped && leapt == 0) Txt(if (p.live) p.said(now()) else playTime(now(), p.durationMs, store.prefs.turning.timeLeft), small, Modifier.graphicsLayer { alpha = if (under) 0f else 1f }.padding(start = 4.dp, bottom = 2.dp))
        // Double taps': as high as the controls' own line, its buttons' room left under it.
        Box(Modifier.fillMaxWidth().padding(bottom = if (leapt == 0) 0.dp else 45.dp).height(22.dp).drawBehind { line(p, now(), skips, 4.dp.toPx(), 6.dp.toPx()) }) {
            if (shown > 0f && p.durationMs > 0) SeekRide(p, previews, slide) { shown }
            else if (previews != null && aim >= 0 && p.durationMs > 0) Preview(previews, p.said(aim), aim.toFloat() / p.durationMs, p.ratio)
            if (leapt != 0) LeapPill(leapt) { now() / p.durationMs.coerceAtLeast(1).toFloat() }
        }
    }
}

/** On the line's knob ([at], a part of the line): how many seconds double taps have moved. */
@Composable
private fun LeapPill(leapt: Int, at: () -> Float) = Txt(if (leapt < 0) "−${-leapt}" else "+$leapt", LocalType.current.label.copy(color = Ink.on), Modifier.layout { m, c ->
    val one = m.measure(androidx.compose.ui.unit.Constraints())
    layout(c.maxWidth, c.maxHeight) { one.place((c.maxWidth * at().coerceIn(0f, 1f) - one.width / 2f).roundToInt().coerceIn(0, maxOf(0, c.maxWidth - one.width)), (c.maxHeight - one.height) / 2) }
}.background(Ink.pandan, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp))

/** Over the line's knob as the video is swiped ([slide]): the picture there, its time and how far it is from where it was; how long all of it is at the line's end, unless the time has come to it. */
@Composable
private fun BoxScope.SeekRide(p: Player, previews: Previews?, slide: SeekSlide, shown: () -> Float) {
    val type = LocalType.current; val by = slide.to - slide.from
    val shade = androidx.compose.ui.graphics.Shadow(Color(0xB3000000), Offset(0f, 1f), 6f)
    androidx.compose.ui.layout.Layout({
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (previews != null) PreviewPicture(previews, p.ratio, 130.dp)
            Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
                // Figures all as wide as each other: the words stay still as they count.
                Txt(p.said(slide.to), type.title.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum", shadow = shade), Modifier.alignByBaseline(), 1)
                Txt("${if (by < 0) "−" else "+"}${clock(abs(by))}", type.label.copy(color = Ink.pandan, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum", shadow = shade), Modifier.alignByBaseline(), 1)
            }
        }
        Txt(if (p.live) tr("Live") else clock(p.durationMs), type.small.copy(color = Color.White.copy(alpha = .8f), shadow = shade), maxLines = 1)
    }, Modifier.matchParentSize().graphicsLayer { alpha = shown() }) { (ride, all), c ->
        val free = androidx.compose.ui.unit.Constraints(); val r = ride.measure(free); val a = all.measure(free); val w = c.maxWidth
        layout(w, c.maxHeight) {
            val x = (w * (slide.to / p.durationMs.toFloat()).coerceIn(0f, 1f) - r.width / 2f).roundToInt().coerceIn(0, maxOf(0, w - r.width))
            r.place(x, -r.height)
            if (x + r.width + 12.dp.roundToPx() < w - a.width) a.place(w - a.width, -a.height - 2.dp.roundToPx())
        }
    }
}

/** The line of time at [atMs], [h] thick, its knob [knob] round; [slim], white on a faint line (Swipe's). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.line(p: Player, atMs: Long, skips: List<Skip>, h: Float, knob: Float, slim: Boolean = false) {
        val d = p.durationMs.coerceAtLeast(1).toFloat(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val gap = 4.dp.toPx()
        fun x(ms: Long) = size.width * (ms / d).coerceIn(0f, 1f)
        val at = x(atMs); val loaded = x(p.bufferedMs)
        // Gold for what can be skipped, apart from the rest; each piece fills as it is loaded and played.
        val parts = pieces(p.durationMs, skips)
        parts.forEachIndexed { i, part ->
            val from = x(part.fromMs) + if (i > 0) gap / 2 else 0f
            val to = maxOf(from + h, x(part.toMs) - if (i < parts.lastIndex) gap / 2 else 0f)
            fun fill(end: Float, c: Color) { val e = minOf(end, to); if (e > from) drawRoundRect(c, Offset(from, y), Size(maxOf(e - from, minOf(h, to - from)), h), r) }
            fill(to, if (part.skip) Color(0x80D9A21B) else if (slim) Color(0x38FFFFFF) else Color(0x40FFFFFF))
            fill(loaded, if (part.skip) Color(0x59F2BE3E) else Color(0x40FFFFFF))
            fill(at, if (part.skip) Color(0xFFF2BE3E) else if (slim) Color(0xD9FFFFFF) else Ink.pandan)
        }
        drawCircle(if (slim) Color.White else Ink.ivory, knob, Offset(at, size.height / 2))
}

/** The picture [p] has made of the moment looked at, none until there is one; no higher than [most]. */
@Composable
private fun PreviewPicture(p: Previews, ratio: Float, most: Dp = Dp.Unspecified) {
    val pic = p.previewPicture ?: return
    val r = if (ratio > 0f) ratio.coerceIn(.5f, 2.4f) else 16f / 9f; val full = if (LocalWide.current) 208.dp else 160.dp
    val w = if (most == Dp.Unspecified) full else minOf(full, most * r)
    // The nearest made so far, a little faded (more, and it went dark and light again all along the way), while that moment's own is on its way.
    androidx.compose.foundation.Image(pic, null, Modifier.graphicsLayer { alpha = if (p.previewExact) 1f else .85f }.width(w).height(w / r).clip(RoundedCornerShape(10.dp)).background(Color.Black).border(1.5.dp, Color(0x59FFFFFF), RoundedCornerShape(10.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}

/** Above the line of time, over the moment [ms] at [part] of it: its picture, where one has been made, and its time. */
@Composable
private fun BoxScope.Preview(p: Previews, said: String, part: Float, ratio: Float) {
    val gap = 10.dp
    Column(Modifier.align(Alignment.TopStart).layout { m, c ->
        val one = m.measure(androidx.compose.ui.unit.Constraints())
        layout(0, 0) { one.place((c.maxWidth * part.coerceIn(0f, 1f) - one.width / 2f).roundToInt().coerceIn(0, maxOf(0, c.maxWidth - one.width)), -one.height - gap.roundToPx()) }
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        PreviewPicture(p, ratio)
        Txt(said, LocalType.current.small.copy(color = Color.White), Modifier.padding(top = 6.dp).smokeGlass(RoundedCornerShape(8.dp), Color(0xB3101216)).padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** A computer's small window over the others: its buttons while the mouse is over it. */
@Composable
private fun BoxScope.SmallControls(player: Player, onToggle: () -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    // The buttons are inside what hears the mouse: one that appears under it doesn't count as the mouse leaving (that flickered).
    var over by remember { mutableStateOf(false) }
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(left) { if (left > 0) { delay(250); over = false } }
    Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); when (e.type) {
        androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.input.pointer.PointerEventType.Move -> { if (!over) over = true; if (left > 0) left = 0 }
        androidx.compose.ui.input.pointer.PointerEventType.Exit -> left++
    } } } }) {
        // Where the system draws none (Windows): edges it is made larger or smaller by, whether the buttons show or not.
        LocalStore.current.platform.SmallWindowEdges(Modifier.matchParentSize())
        if (over) {
            Box(Modifier.matchParentSize().background(Color(0x66000000)))
            // Below a Mac's strip the window is moved by.
            Row(Modifier.align(Alignment.TopEnd).padding(top = LocalStore.current.platform.topBar + 6.dp, end = 6.dp)) {
                PlayerKey(PlayerIcons.full, tr("Back to the app"), 36, onClick = onBack)
                PlayerKey(Icons.close, tr("Close"), 36, onClick = onClose)
            }
            Box(Modifier.align(Alignment.Center).smokeGlass(androidx.compose.foundation.shape.CircleShape, Color(0x99000000), BUTTON_VEIL)) {
                PlayerKey(if (player.going && !player.ended) PlayerIcons.pause else PlayerIcons.play, if (player.going && !player.ended) tr("Pause") else tr("Play"), 52, onClick = onToggle)
            }
        }
    }
}

/** A stream of sound alone: its picture dark behind, and whole in the middle with its name, in place of a black screen. */
@Composable
private fun BoxScope.SoundShown(t: Title, art: String?, small: Boolean) {
    val type = LocalType.current
    Box(Modifier.matchParentSize().background(Color.Black)) {
        if (art != null) coil3.compose.AsyncImage(art, null, Modifier.matchParentSize().graphicsLayer { alpha = .25f }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        if (!small) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (art != null) coil3.compose.AsyncImage(art, null, Modifier.size(200.dp).clip(RoundedCornerShape(12.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Icon(BookIcons.headphones, 56.dp, Color.White)
            Txt(bookName(t.name), type.title.copy(color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 16.dp).widthIn(max = 420.dp), maxLines = 2)
        }
    }
}

/**
 * What the player's button for other devices does: one button for every one of them (the owner chose one, not two). It asks which where there are
 * screens, or phones, with Streamlah ([RemoteView.Pick]), casting among them; else it casts at once ([cast]). Null where there is nothing to do.
 * On its way already, it stays here after all. Kept out of [PlayerScreen] for its method limit.
 */
private fun playOn(store: Store, nav: Nav, s: Screen.Play, player: CastAware, cast: (() -> Unit)?, pressed: () -> Unit): (() -> Unit)? {
    val sends = store.sendsOn(s); if (cast == null && !sends) return null
    return {
        pressed()
        if (player.casting) player.letGo()
        else if (store.remoteHost.handing != null) store.remoteHost.keepHere() else if (store.remote.moving != null) store.remote.moveNot()
        else if (!sends) cast?.invoke()
        else store.sendAsk(s, player.liveMs)?.let { nav.remote = RemoteView.Pick(it, true, cast) }
    }
}

/**
 * What came of casting: the TV gone (switched off, another app took it), none chosen from AirPlay's list, or none of the streams given
 * would play there (AirPlay takes no MKV): playing comes back here, where it was; not on to the next source. Kept out of [PlayerScreen] for its method limit.
 */
@Composable
private fun CastOutcomes(player: CastAware) {
    val store = LocalStore.current
    // Out of sight (the phone locked, another app), it comes back paused: what isn't seen doesn't play here, nor float over the others.
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    fun seen() = life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    LaunchedEffect(player) { snapshotFlow { player.remote?.lost == true }.collect { if (it) { val asked = player.remote?.leaving == true; player.stopCasting(goOn = asked && seen())
        if (!asked) store.notice = tr("The TV is gone. Playing here again") } } }
    LaunchedEffect(player) { snapshotFlow { player.remote?.dismissed == true }.collect { if (it) player.stopCasting(goOn = seen()) } }
    LaunchedEffect(player) { snapshotFlow { player.remote?.takeIf { it.failure != null }?.target?.kind }.collect { k -> if (k != null) { player.stopCasting(goOn = seen())
        store.notice = if (k == CastKind.AirPlay) tr("AirPlay can't play this video. Playing here again") else tr("The TV can't play this video. Playing here again") } } }
}

/** While the video plays on a TV: its picture behind, dark, and where it plays. */
@Composable
private fun BoxScope.CastShown(r: CastPlayer, art: String?) {
    val type = LocalType.current
    Box(Modifier.matchParentSize().background(Color.Black)) {
        if (art != null) coil3.compose.AsyncImage(art, null, Modifier.matchParentSize().graphicsLayer { alpha = .35f }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(PlayerIcons.tv, 56.dp, Color.White)
            Txt(if (r.name.isNotBlank()) tr("Playing on {1}", r.name) else tr("Playing on your TV"), type.title.copy(color = Color.White), Modifier.padding(top = 14.dp))
        }
    }
}

/** The TVs on this Wi-Fi, to choose the one it plays on; the Cast button is always there, so this also says when none is found. */
@Composable
private fun BoxScope.CastList(targets: List<CastTarget>, onClose: () -> Unit, onPick: (CastTarget) -> Unit) {
    val type = LocalType.current
    Box(Modifier.matchParentSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).fillMaxWidth().padding(24.dp).videoPane(RoundedCornerShape(24.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(vertical = 18.dp)) {
            Txt(tr("Cast to a TV"), type.title, Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
            // Still none after a while: most likely there is none it can cast to (a TV of another kind, or another network), and it says so; it goes on looking.
            var long by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(8000); long = true }
            if (targets.isEmpty()) Row(Modifier.padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (long) Icon(PlayerIcons.tv, 22.dp, Ink.mute) else Busy()
                Txt(if (long) tr("No TV found on this Wi-Fi. Casting needs a Chromecast or Google TV on the same Wi-Fi.") else tr("Looking for TVs on this Wi-Fi"), type.body.copy(color = Ink.mute), maxLines = 4)
            }
            for (t in targets) Row(Modifier.fillMaxWidth().pressable(14.dp) { onPick(t) }.padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Icon(PlayerIcons.tv, 22.dp, Ink.ivory); Txt(t.name, type.row)
            }
            Txt(tr("The video goes from this device to the TV: keep it on this Wi-Fi meanwhile."), type.small.copy(color = Ink.mute), Modifier.padding(horizontal = 22.dp, vertical = 10.dp), maxLines = 3)
        }
    }
}

/** A stream's name as a note says it: its first line, cut short. Some are a paragraph of tags and would cover the screen. */
internal fun brief(name: String, max: Int = 48): String {
    val line = name.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return name.trim()
    return if (line.length <= max) line else line.take(max).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }.trimEnd(' ', '|', '-', '·') + "…"
}

/**
 * Swipe's feed (Shorts): only what such videos have over them, always there. At the top Back (or the way to make it small), beside it
 * the source it goes through (chosen there, the feed changing in place), the title kept in My list, cast and the rest (⋯: subtitles, sound, quality…); a title gone into has the watch party too, as one person
 * swiping alone doesn't. Below, the line of time and the title's bar: pressed, the title is gone into and its episodes swiped through;
 * its ‹ goes back to the feed. A computer has up and down beside it for its mouse.
 */
@Composable
private fun BoxScope.FeedControls(
    title: Title, e: Episode, count: Int, index: Int, feed: Feed, player: Player, at: () -> Long, /** A finger swiping sideways over it. */ slide: SeekSlide, desk: Boolean,
    /** Where the video ends, sitting at the top of the screen: the line of time along its edge and the bar in the black below. Null: over the video, as before. */ foot: Dp?,
    onSeek: (Long) -> Unit, onToggle: () -> Unit, onMinimise: (() -> Unit)?, onBack: () -> Unit,
    /** Its buttons hidden ([onHide] hides them and brings them back). On a phone or tablet ([keeps]) only those: Back, the line of time and the bar stay, ‹ faint, unless everything goes ([Orders.cleanShorts]): then by itself too, after a moment of playing. */ bare: Boolean, onHide: () -> Unit, onSource: () -> Unit,
    onCast: (() -> Unit)?, casting: Boolean, onMore: () -> Unit, onParty: () -> Unit, onInside: () -> Unit, onLeave: () -> Unit, onEpisodes: () -> Unit, onTurn: (Int) -> Unit,
    /** A remote's way in: [take] puts the focus on the first button at the top ([first]), then [taken]; [onFocus] says whether it is among them. */
    first: FocusRequester, onFocus: (Boolean) -> Unit, take: Boolean, taken: () -> Unit,
    /** The episode's bookmarks, on its line of time; whether one is here; and to keep or take away one here (a title gone into, issue 59: in the feed that place is My list's). */ marks: List<Long>, marked: Boolean, onMark: (() -> Unit)?,
) {
    val store = LocalStore.current; val type = LocalType.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(take) { if (take) { androidx.compose.runtime.withFrameNanos { }; runCatching { first.requestFocus() }; taken() } }
    // Gone into the title or come out (its buttons change, the one focused with them): the focus on the new first one, not lost.
    LaunchedEffect(feed.inside) { if (focused) { delay(if (store.light) 150 else 330); runCatching { first.requestFocus() } } }
    DisposableEffect(Unit) { onDispose { onFocus(false) } }
    val glass = RoundedCornerShape(16.dp)
    // A finger's: Hide takes the buttons alone away, as short-drama apps do (a tap still pauses); its key beside the bar.
    val keeps = store.platform.hasTouch && !desk
    val faint by animateFloatAsState(if (bare) .5f else 1f, if (store.light) snap() else tween(220), label = "faint")
    // Its line of time held: where, its time shown large over the video.
    var seeking by remember { mutableLongStateOf(-1L) }
    // Everything hides by itself, where the person has it so: faded out once it has played on untouched for a moment, not while a finger is on its time or it is watched on another screen.
    val shown = remember { androidx.compose.animation.core.Animatable(1f) }
    if (keeps && store.prefs.orders.cleanShorts) LaunchedEffect(player.going, player.ended, seeking >= 0, slide.on, feed.inside, casting, store.isSaved(title), marks.size) {
        shown.snapTo(1f); if (!player.going || player.ended || seeking >= 0 || slide.on || casting) return@LaunchedEffect
        delay(3200); if (!store.light) shown.animateTo(0f, tween(220)); onHide()
    }
    // Where the video begins, lower than the top on a tall phone ([feedTop]): its play mark in its middle.
    var highPx by remember { mutableIntStateOf(0) }; var widePx by remember { mutableIntStateOf(0) }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val lift = if (foot == null || widePx == 0) 0.dp else with(dens) { (foot.toPx() - widePx / player.ratio).coerceAtLeast(0f).toDp() }
    // A phone: Back alone at the top; the source a line over the video's foot and the buttons in a rail at the right above it, in reach of
    // a thumb, as Reels and TikTok have them (a Discord thread asked for them in a corner, the video in the middle). TVs, computers and tablets keep their row at the top.
    val rail = store.platform.hasTouch && !store.platform.hasWindow && widePx > 0 && with(dens) { widePx.toDp() } < 600.dp
    // Its foot shaded where the rail and the source lie over it.
    val footAt = if (foot != null && highPx > 0) with(dens) { foot.toPx() } / highPx else 0f
    Box(Modifier.matchParentSize().graphicsLayer { alpha = shown.value }.onSizeChanged { highPx = it.height; widePx = it.width }.background(remember(foot != null, rail, footAt) { if (foot != null && rail && footAt > .4f) Brush.verticalGradient(0f to Color(0x66000000), .16f to Color.Transparent, footAt - .3f to Color.Transparent, footAt to Color(0x99000000)) else if (foot != null) Brush.verticalGradient(0f to Color(0x66000000), .16f to Color.Transparent) else Brush.verticalGradient(0f to Color(0x66000000), .16f to Color.Transparent, .66f to Color.Transparent, 1f to Color(0xB3000000)) }))
    // Going into the title, its controls slide in from the right as the feed's go out to the left (and back the other way coming out); the video stays.
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val still = store.light
    androidx.compose.animation.AnimatedContent(feed.inside, Modifier.matchParentSize().graphicsLayer { alpha = shown.value }.onFocusChanged { focused = it.hasFocus; onFocus(it.hasFocus) }, transitionSpec = {
        val way = (if (targetState) 1 else -1) * (if (rtl) -1 else 1)
        if (still) androidx.compose.animation.fadeIn(tween(120)) togetherWith androidx.compose.animation.fadeOut(tween(120))
        else (androidx.compose.animation.slideInHorizontally(tween(300)) { it * way } + androidx.compose.animation.fadeIn(tween(300))) togetherWith
            (androidx.compose.animation.slideOutHorizontally(tween(300)) { -it * way } + androidx.compose.animation.fadeOut(tween(200)))
    }, label = "inside") { inside -> Box(Modifier.fillMaxSize()) {
    // Gone into a title, a little smaller: its episode's name has room beside them.
    val k = if (inside) 40 else 44
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().graphicsLayer { alpha = faint }.focusRequester(first).padding(top = store.platform.topBar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        // Swiping: back out of Swipe, the source it goes through beside it. Gone into a title: ‹ and the episode it is on, back to swiping.
        // Its light (a mouse over it, a remote's focus) around ‹ and the words alone, not the width of the top.
        if (inside) Box(Modifier.weight(1f), Alignment.CenterStart) { Row(Modifier.pressable(22.dp, onClick = onLeave).semantics { contentDescription = if (feed.solo) tr("Back") else tr("Back to swiping") }.padding(end = 14.dp).height(44.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Box(Modifier.size(40.dp), Alignment.Center) { Icon(PlayerIcons.back, 22.dp, Color.White) }
            Txt(tr("Episode {1}", index + 1), type.label.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1)
        } } else {
            PlayerKey(PlayerIcons.back, tr("Back"), k, onClick = onBack)
            if (rail) Spacer(Modifier.weight(1f)) else Box(Modifier.weight(1f).padding(start = 4.dp), Alignment.CenterStart) {
                Row(Modifier.pressable(18.dp, onClick = onSource).background(Color.White.copy(alpha = .14f), RoundedCornerShape(18.dp)).border(1.dp, Color.White.copy(alpha = .22f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Txt(if (feed.all) tr("All Shorts sources") else store.current?.name ?: "", type.label.copy(color = Color.White), Modifier.widthIn(max = 180.dp), 1)
                    Icon(Icons.down, 14.dp, Color.White)
                }
            }
        }
        // The title kept in My list, or taken out again: lit while it is in it.
        // (Gone into, its episodes have it, for its episode's name to have room here.)
        val kept = store.isSaved(title)
        if (!rail && !bare) {
        if (!inside) PlayerKey(Icons.bookmark, if (kept) tr("In my list") else tr("My list"), k, if (kept) Ink.pandan else Color.White) { store.toggleSaved(title) }
        if (onCast != null) PlayerKey(if (casting) PlayerIcons.casting else PlayerIcons.tv, if (casting) tr("Stop casting") else tr("Play on another device"), k, if (casting) Ink.pandan else Color.White, onClick = onCast)
        if (inside) PlayerKey(PlayerIcons.people, tr("Watch party"), k, onClick = onParty)
        // Gone into a title: made small, as other videos are.
        if (inside && onMinimise != null) PlayerKey(PlayerIcons.minimise, tr("Minimise"), k, onClick = onMinimise)
        if (inside && onMark != null) PlayerKey(Icons.bookmark, if (marked) tr("Remove bookmark") else tr("Bookmark"), k, if (marked) Ink.pandan else Color.White, onClick = onMark)
        if (!keeps) PlayerKey(eyeOff, tr("Hide controls"), k, onClick = onHide)
        PlayerKey(moreDots, tr("More"), k, onClick = onMore)
        }
    }
    // The rail, the source's line beside it at its foot (not gone into a title: its episodes are swiped there).
    val railRow: @Composable (Modifier) -> Unit = { m -> androidx.compose.animation.AnimatedVisibility(!bare, m, androidx.compose.animation.fadeIn(tween(if (still) 0 else 200)) + androidx.compose.animation.slideInHorizontally(tween(if (still) 0 else 260)) { it / 4 },
        androidx.compose.animation.fadeOut(tween(if (still) 0 else 160)) + androidx.compose.animation.slideOutHorizontally(tween(if (still) 0 else 220)) { it / 4 }) { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        Box(Modifier.weight(1f).padding(bottom = 2.dp)) { if (!inside) Row(Modifier.pressable(12.dp, onClick = onSource).padding(horizontal = 4.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Txt(if (feed.all) tr("All Shorts sources") else store.current?.name ?: "", type.small.copy(color = Color.White.copy(alpha = .9f), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.widthIn(max = 220.dp), 1)
            Icon(Icons.down, 12.dp, Color.White)
        } }
        Column(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            val kept = store.isSaved(title); var n = 0
            if (inside) RailKey(PlayerIcons.people, tr("Watch party"), tr("Watch party"), n++, title, onClick = onParty)
            if (inside && onMinimise != null) RailKey(PlayerIcons.minimise, tr("Minimise"), tr("Minimise"), n++, title, onClick = onMinimise)
            if (inside && onMark != null) RailKey(Icons.bookmark, tr("Bookmark"), if (marked) tr("Remove bookmark") else tr("Bookmark"), n++, title, if (marked) Ink.pandan else Color.White, lit = marked, onClick = onMark)
            if (!inside) RailKey(Icons.bookmark, tr("Save"), if (kept) tr("In my list") else tr("My list"), n++, title, if (kept) Ink.pandan else Color.White, lit = kept) { store.toggleSaved(title) }
            if (onCast != null) RailKey(if (casting) PlayerIcons.casting else PlayerIcons.tv, tr("TV"), if (casting) tr("Stop casting") else tr("Play on another device"), n++, title, if (casting) Ink.pandan else Color.White, onClick = onCast)
            RailKey(moreDots, tr("More"), tr("More"), n, title, onClick = onMore)
        }
    } } }
    // The video in the middle with the bar in the black below: the rail just above its foot's line of time.
    if (rail && foot != null) railRow(Modifier.align(Alignment.BottomCenter).padding(bottom = (with(dens) { highPx.toDp() } - foot + 14.dp).coerceAtLeast(0.dp)).padding(horizontal = 12.dp))
    // A mouse has no swipe: up and down beside the video.
    if (desk) Column(Modifier.align(Alignment.CenterEnd).padding(end = 18.dp), Arrangement.spacedBy(12.dp)) {
        for ((by, tip) in listOf(-1 to (if (inside) tr("Previous episode") else tr("Previous title")), 1 to (if (inside) tr("Next episode") else tr("Next title")))) Box(Modifier.pressable(24.dp, inside = androidx.compose.foundation.shape.CircleShape) { onTurn(by) }.background(Color.White.copy(alpha = .14f), androidx.compose.foundation.shape.CircleShape).size(48.dp).semantics { contentDescription = tip }, Alignment.Center) {
            Icon(Icons.down, 22.dp, Color.White, Modifier.graphicsLayer { rotationZ = if (by < 0) 180f else 0f })
        }
    }
    // Under the video at the top: the line of time along its edge, the bar in the black below. Else over the video's foot.
    val place = if (foot != null) Modifier.align(Alignment.TopCenter).padding(top = (foot - 11.dp).coerceAtLeast(0.dp))
        else Modifier.align(Alignment.BottomCenter).windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
    Column(place.widthIn(max = 560.dp).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        if (rail && foot == null) railRow(Modifier.padding(bottom = 6.dp))
        // A finger's: a hairline along the video's foot from edge to edge (out past the bar's margins); else the player's own line.
        if (keeps) Box(Modifier.fillMaxWidth().layout { m, c -> val out = 16.dp.roundToPx(); val w = c.maxWidth + 2 * out; val pl = m.measure(c.copy(minWidth = w, maxWidth = w)); layout(c.maxWidth, pl.height) { pl.place(-out, 0) } }) {
            Timeline(player, at, emptyList(), marks = marks, slim = true, onHeld = { seeking = it }, early = false, onSeek = onSeek) }
        else Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) { Timeline(player, at, emptyList(), marks = marks, early = false, onSeek = onSeek) }
        val total = if (inside) count else feed.lineOf(title)?.size ?: 0
        // By its place in the title's line: a source's own numbers can be off (WatchDrama's Episode 1 is its number 2).
        val ep = if (total > 1) tr("Ep {1} / {2}", if (inside) index + 1 else (feed.lineOf(title)?.indexOfFirst { it.data == e.data }?.takeIf { it >= 0 } ?: 0) + 1, total) else null
        // Gone into: the bar opens its episodes. In the feed: the bar goes into it, where it has more than one.
        val opens = inside || total > 1
        val face = if (foot != null) Ink.raised else Color.White.copy(alpha = .14f); val edge = if (foot != null) Ink.line else Color.White.copy(alpha = .22f)
        Row(Modifier.fillMaxWidth().padding(top = if (foot != null) 10.dp else 4.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).then(if (opens) Modifier.pressable(16.dp, inside = glass, onClick = if (inside) onEpisodes else onInside) else Modifier)
            .background(face, glass).border(1.dp, edge, glass).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Poster(title, 26.dp, 36.dp, radius = 5.dp)
            Column(Modifier.weight(1f)) {
                Txt(title.name, type.label.copy(color = Color.White), maxLines = 1)
                FeedUnder(player, at, inside, ep, if (inside) tr("Episodes") else if (opens) tr("Watch all") else null)
            }
            // Inside, it draws the episodes up from below.
            if (opens) Icon(if (inside) Icons.down else Icons.forward, 20.dp, Color.White, if (inside) Modifier.graphicsLayer { rotationZ = 180f } else Modifier)
        }
        // Hide beside the bar, in reach of a thumb: its eye lit (never its edge: the owner) while the buttons are hidden, pressed again it brings them back.
        if (keeps) Box(Modifier.width(52.dp).fillMaxHeight().pressable(16.dp, inside = glass, hoverRing = false, onClick = onHide).semantics { contentDescription = if (bare) tr("Show controls") else tr("Hide controls") }
            .background(face, glass).border(1.dp, edge, glass), Alignment.Center) { Icon(if (bare) eyeOn else eyeOff, 22.dp, if (bare) Ink.pandan else Color.White) }
        }
    }
    } }
    // Paused: its sign in the middle (a tap anywhere plays again).
    if (slide.on || seeking >= 0) Txt("${clock(if (slide.on) slide.to else seeking)}  /  ${clock(player.durationMs)}", LocalType.current.title.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, shadow = androidx.compose.ui.graphics.Shadow(Color(0x99000000), Offset(0f, 1f), 6f)),
        Modifier.align(if (foot != null) Alignment.TopCenter else Alignment.Center).then(if (foot != null) Modifier.padding(top = (foot + lift) / 2 - 16.dp) else Modifier), 1)
    else if (!(player.going && !player.ended)) Box(Modifier.align(if (foot != null) Alignment.TopCenter else Alignment.Center).then(if (foot != null) Modifier.padding(top = (foot + lift) / 2 - 36.dp) else Modifier).then(if (desk) Modifier.pressable(36.dp, inside = androidx.compose.foundation.shape.CircleShape, onClick = onToggle) else Modifier).smokeGlass(androidx.compose.foundation.shape.CircleShape, Color(0x66000000), BUTTON_VEIL).size(72.dp), Alignment.Center) { Icon(PlayerIcons.play, 40.dp, Color.White) }
}

/** From this long on, a video in Swipe's player says its time: a short's episodes joined into one (an hour and more), or a film from a Shorts source. */
private const val FEED_LONG_MS = 10 * 60_000L

/** Under the title in Swipe's bar: its episode and what the bar opens ([does]); in a long one gone into ([FEED_LONG_MS]) where it is and how long, in place of [does]. */
@Composable
private fun FeedUnder(p: Player, now: () -> Long, inside: Boolean, ep: String?, does: String?) {
    val left = LocalStore.current.prefs.turning.timeLeft; val at by rememberUpdatedState(now)
    val time by remember(p, left, inside) { derivedStateOf { if (inside && p.showing && !p.live && p.durationMs >= FEED_LONG_MS) playTime(at(), p.durationMs, left) else null } }
    val under = listOfNotNull(ep, time ?: does).joinToString("  ·  ")
    if (under.isNotEmpty()) Txt(under, LocalType.current.small.copy(color = Color.White.copy(alpha = .75f)), maxLines = 1)
}

/**
 * A button of Swipe's rail on a phone: round, its word under it. Coming to a title the rail's buttons slide in one after another
 * (at once where graphics are light); [lit] turning on (kept in My list), it pops.
 */
@Composable
private fun RailKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tip: String, order: Int, key: Any, tint: Color = Color.White, lit: Boolean = false, onClick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val still = store.light
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val come = remember(key) { androidx.compose.animation.core.Animatable(if (still) 0f else 1f) }
    LaunchedEffect(key) { if (!still) { delay(60L * order); come.animateTo(0f, tween(260, easing = FastOutSlowInEasing)) } }
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    var was by remember { mutableStateOf(lit) }
    LaunchedEffect(lit) { if (lit && !was && !still) { pop.animateTo(1.3f, tween(110)); pop.animateTo(1f, tween(170)) }; was = lit }
    Column(Modifier.graphicsLayer { translationX = come.value * 60.dp.toPx() * (if (rtl) -1 else 1); alpha = 1f - come.value }
        .pressable(14.dp, onClick = onClick).semantics { contentDescription = tip }.width(58.dp).padding(vertical = 2.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(42.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.smokeGlass(androidx.compose.foundation.shape.CircleShape, Color(0x66000000), BUTTON_VEIL), Alignment.Center) { Icon(icon, 22.dp, tint) }
        Txt(label, type.small.copy(color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.fillMaxWidth(), 2)
    }
}

/** In Swipe's feed, a title that shows nothing for this long gives way to the next. */
private const val FEED_GIVE_UP_MS = 10_000L
/** In Swipe's feed, how long a title swiped to waits before it is opened: a swipe on within it passes it by. */
private const val FEED_SETTLE_MS = 250L

/** How full the battery is, as a phone's widgets show it: a ring filled that far round, the number inside; red at 15 or less. */
@Composable
fun BatteryRing(full: Int, shadow: Boolean = false) {
    val pct = full.coerceIn(0, 100); val low = pct <= 15
    val fill = if (low) Color(0xFFFF5A52) else Color.White
    Box(Modifier.size(28.dp).semantics { contentDescription = tr("{1}%", pct) }.then(if (shadow) Modifier.background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0x66000000), Color.Transparent)), androidx.compose.foundation.shape.CircleShape) else Modifier)
        .drawBehind {
            val w = 2.5.dp.toPx(); val inset = w / 2
            val box = androidx.compose.ui.geometry.Size(size.width - w, size.height - w); val at = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(Color.White.copy(alpha = .28f), 0f, 360f, false, at, box, style = Stroke(w))
            drawArc(fill, -90f, 360f * pct / 100f, false, at, box, style = Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }, Alignment.Center) {
        Txt(pct.toString(), LocalType.current.small.copy(fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = fill, lineHeight = 9.sp))
    }
}

/**
 * The way a phone's player opens, where it is settled before the video says: Shorts and the feed stand, as their videos are tall;
 * else the way chosen in Settings (Player › Open the player), if one is. Null: as the video turns out.
 * [chosen]: only the way chosen in Settings, held whatever the video is (Shorts and the feed still turn with theirs).
 */
private fun openingWay(store: Store, title: Title, feed: Boolean, chosen: Boolean = false): Way? =
    if (feed || store.playsShort(title)) (if (chosen) null else Way.Tall) else store.prefs.turning.opens

/**
 * A short drama's episode stuck loading near its end, in its last 15 seconds (its last tenth, of a short one): a stream that says it
 * is a little longer than what it holds, so it never ends, or a seek there that waits for what isn't there (the owner, seeking near
 * the end in an iPhone's floating window, waited long for the next). Taken as ended once it has stood still there for 8 s, so the next
 * episode plays, as it does in the floating window with nobody there to swipe on. [short]: in Swipe's player. Any other episode the
 * next follows by itself ([next]): only in its last 5 seconds, so a slow connection never takes its end away.
 */
@Composable
internal fun EndsWhenStuck(player: CastAware, short: Boolean, next: Boolean) {
    LaunchedEffect(player, short, next) {
        if (!short && !next) return@LaunchedEffect
        var at = -1L; var still = 0
        while (true) {
            delay(1000)
            val near = player.remote == null && player.going && player.buffering && !player.ended && player.durationMs > 0 && player.durationMs - player.positionMs in 0..(if (short) (player.durationMs / 10).coerceIn(2_000, 15_000) else 5_000)
            still = if (near && player.positionMs == at) still + 1 else 0
            at = if (near) player.positionMs else -1L
            if (still >= 8) { still = 0; at = -1L; player.endHere() }
        }
    }
}

/** The rating and what is in it as a title starts: over the picture, else under the controls' title while they are up; gone once it has been. */
@Composable
private fun BoxScope.RatingMark(shown: Boolean, ratingUp: Boolean, rating: String?, a: List<Pair<String, Int>>, startAdvice: Boolean, barFoot: Float, titleAt: Float) {
    val store = LocalStore.current
    var markTop by remember { mutableFloatStateOf(0f) }
    var markAt by remember { mutableStateOf<Offset?>(null) }
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.toPx() }
    val whole = startAdvice && a.isNotEmpty()
    // Shown as it starts only, then gone (a user found it in the controls all the time ugly): the controls keep the rating alone, boxed under
    // their title. While they are up as it starts, it goes below their title, in line with it, out of its way.
    val at = markAt
    val aimX = if (at == null) 0f else if (barFoot > 0f && titleAt > 0f) titleAt - at.x else 0f
    val aimY = if (at == null) 0f else if (barFoot > 0f) (barFoot + gap - markTop).coerceAtLeast(0f) else 0f
    val markX = remember { Animatable(0f) }; val markY = remember { Animatable(0f) }
    // Where it first shows it is at once (under the title, the controls being up then: it opens there); it glides only when they come or go after.
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(ratingUp) { if (!ratingUp) placed = false }
    LaunchedEffect(aimX, aimY, at != null, ratingUp) {
        if (at == null || !ratingUp) return@LaunchedEffect
        // Unseen a frame or two while the controls' place for it settles; anything that moves meanwhile starts this again.
        if (!placed) { markX.snapTo(aimX); markY.snapTo(aimY); withFrameNanos { }; withFrameNanos { }; placed = true; return@LaunchedEffect }
        val t = tween<Float>(if (store.light) 0 else 320, easing = FastOutSlowInEasing)
        launch { markX.animateTo(aimX, t) }; markY.animateTo(aimY, t)
    }
    androidx.compose.animation.AnimatedVisibility(shown, Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(start = if (LocalWide.current) 48.dp else 24.dp, top = 32.dp)
        .onGloballyPositioned { val o = it.positionInRoot(); markTop = o.y; markAt = o }.offset { IntOffset(markX.value.roundToInt(), markY.value.roundToInt()) }
        .graphicsLayer { if (!placed) alpha = 0f },
        // A line at a time from its top; it goes the same way.
        enter = if (store.light) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.fadeIn(tween(200)),
        exit = if (store.light) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(tween(200, 320))) {
        val open by transition.animateFloat({ tween(if (store.light) 0 else if (targetState == androidx.compose.animation.EnterExitState.Visible) 260 + 110 * a.size else 380,
            if (targetState == androidx.compose.animation.EnterExitState.Visible && !store.light) 200 else 0, androidx.compose.animation.core.FastOutSlowInEasing) }, label = "open") {
            if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
        // A phone's screen, either way up; a TV's is as low in dp, but seen from across the room.
        val small = !store.platform.isTv && with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { minOf(it.width, it.height) }.toDp() } < 600.dp
        val said = if (whole) a else emptyList()
        when (store.prefs.orders.adviceLook) {
            AdviceLook.List -> AdviceMark(rating, said, Modifier.widthIn(max = 640.dp), small, shown = { open })
            // A little larger where there is room for it.
            AdviceLook.Pill -> RatingPill(rating, said, Modifier.graphicsLayer { val g = if (small) 1f else 1.15f; scaleX = g; scaleY = g; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }.widthIn(max = 640.dp), shown = { open })
        }
    }
}

/** The bar's Mute, where the person put it there: the sound off, or on again ([CastAware.silence]). */
private fun Player.muting(): (() -> Unit)? = (this as? CastAware)?.let { c -> { c.silence(!c.silenced) } }
private fun Player.silenced() = (this as? CastAware)?.silenced == true

/**
 * The player's controls drawn bigger, buttons, words and the room between them alike, as the person chose (Settings → Player → Controls,
 * Size of the controls; issue 36: too small on a tablet). What they measure in dp is the screen's less as much, so what doesn't fit goes as it would on a smaller one.
 */
@Composable
internal fun ControlsSized(content: @Composable () -> Unit) {
    val size = LocalStore.current.prefs.turning.controlSize
    if (size == 100) return content()
    val d = androidx.compose.ui.platform.LocalDensity.current
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * size / 100f, d.fontScale), content = content)
}

/** What is read here is read in a scope of its own: a change of it runs this again, not the page around it. */
@Composable
private fun Own(content: @Composable () -> Unit) { content() }

/**
 * [content] compiled as a function of its own, not inline in [PlayerScreen]'s: a method that size Android never compiles (over
 * 10,000 code units, it always ran in the interpreter, on a TV most of the player's time as it was composed).
 */
@Composable
private fun BoxScope.OwnIn(content: @Composable BoxScope.() -> Unit) { content() }

/** The volume's keys: the system's, never taken by the player for something else. */
private val Key.ofSound get() = this == Key.VolumeUp || this == Key.VolumeDown || this == Key.VolumeMute

/** The list of streams goes once the one picked in it shows ([PlayerVars.listStays]); and a video that waited to be played ([PlayerVars.waits]) has been. */
@Composable private fun WhileItOpens(v: PlayerVars, player: Player) {
    if (v.listStays) LaunchedEffect(v, player) {
        snapshotFlow { !v.choosing && v.givenOpen == v.opens && player.showing }.first { it }
        v.listStays = false; if (v.panel == Panel.Sources) v.panel = null
    }
    // Each stream's sound as it was timed, whichever player it opens in.
    LaunchedEffect(v, player) { snapshotFlow { Triple(v.soundKey(), v.opens, (player as? CastAware)?.local) }.collect { (key) -> if (key != null) v.sound.plays(player, key) } }
    // Played for a moment, not the blink between a stream given and its pause: from then on what follows plays as ever.
    LaunchedEffect(v, player, v.waits) { if (v.waits) snapshotFlow { player.going && player.showing && v.streams != null && !v.choosing && v.givenOpen == v.opens }.collectLatest { if (it) { delay(300); v.waits = false } } }
}

/** How long an episode that has ended waits for its title's others to be found, before the player closes. */
private const val END_WAITS_MS = 20_000L

/** [PlayerScreen]'s own state, kept in one remembered place: each remembered alone made its method too big for Android to compile. */
private class PlayerVars(private val s: Screen.Play, private val store: Store, feed: Feed?, private val nav: Nav, private val player: Player) : SurfGate {
    init { nav.gate = this }
    private val shorts = feed != null
    /** Whether the controls may come up by themselves: not in a small window, nor behind a channel's number. */
    val mayRise get() = !store.platform.floating && !nav.surfOver()
    override val busy get() = panel != null || quick != null || inBar || locked
    override val failed get() = error != null
    override val showing get() = player.showing
    override fun toBar() { touched++; controls = true; inBar = true }
    override val shown get() = controls
    override fun clear() { controls = false }
    var bare by mutableStateOf(false)
    /** The person has everything over Shorts hidden by itself ([Orders.cleanShorts]): a phone's or tablet's, as a TV's and computer's Hide takes everything already. */
    val clean get() = store.prefs.orders.cleanShorts && store.platform.hasTouch && !store.platform.hasWindow
    /** Swipe's controls hidden and nothing left over the video. */
    val alone get() = bare && (clean || !store.platform.hasTouch || store.platform.hasWindow)
    var feedFocus by mutableStateOf(false)
    var toFeedKeys by mutableStateOf(false)
    var streams by mutableStateOf<Streams?>(null)
    var pick by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var blocked by mutableStateOf<String?>(null)
    var refused by mutableStateOf<Refused?>(null)
    var controls by mutableStateOf(!nav.surfOver())
    /** It floated over other apps when its controls were last looked at. */
    var floated = false
    var touched by mutableIntStateOf(0)
    var panel by mutableStateOf<Panel?>(null)
    var quick by mutableStateOf<Quick?>(null)
    var lastPanel by mutableStateOf(Panel.Quality)
    var inBar by mutableStateOf(false)
    var openedFrom by mutableStateOf<Panel?>(null)
    var delayMs by mutableLongStateOf(0L)
    val sound = SoundTiming()
    /** The stream that plays, as [SoundTiming] knows it: by its name and size, which a server's are called in each episode, not its address. */
    fun soundKey() = streams?.links?.getOrNull(pick)?.let { "${s.title.key}|${it.from}|${it.name}|${it.quality}" }
    var details by mutableStateOf(store.known(s.title))
    /** The next episode plays by itself: where the person has it so, and always in the Shorts player, a minute or two each (its player closed after every one). */
    val goesOn get() = shorts || store.prefs.autoNext
    /** Which opening ended with the next left to the person ([StoppedAtEnd]); -1: none. */
    var stopped by mutableIntStateOf(-1)
    /** Ended with a next that doesn't play by itself: the player stays, and offers it. Not where that can't be seen (a small or floating window), nor in a watch party: it closes there. */
    fun staysAtEnd() = !goesOn && s.index + 1 < s.episodes.size && nav.mini == null && !store.platform.floating && !store.party.active
    /** Opened as one episode by itself ([Screen.Play.partial]), its others still being asked for. */
    private var placing by mutableStateOf(s.partial)
    /** It has ended, and waits for them: a source that failed is asked again at once. */
    private var hurried by mutableStateOf(false)
    /** Its title's details, and its place among their episodes. */
    suspend fun findPlace(s: Screen.Play) {
        try {
            var d: Details? = null
            for (wait in longArrayOf(0, 3_000, 10_000, 30_000, 60_000)) {
                if (wait > 0) { if (hurried) delay(1_000) else withTimeoutOrNull(wait) { snapshotFlow { hurried }.first { it } } }
                d = try { store.details(s.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (d != null) break
            }
            if (d == null) return
            details = d
            val at = placeOf(d.episodes, s.episodes[s.index]) ?: return
            val group = queue(d.episodes, at)
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { s.episodes = group; s.index = group.indexOf(at) }
        } finally { placing = false }
    }
    fun over(player: CastAware) = player.ended || brokeOff == opens
    /** Ended while its other episodes are asked for: true once they are found, or aren't within [END_WAITS_MS]; false where it was gone back into meanwhile. */
    suspend fun placedAtEnd(player: CastAware): Boolean {
        if (!placing || store.party.followsOnly) return true
        hurried = true
        try { withTimeoutOrNull(END_WAITS_MS) { snapshotFlow { !placing || !over(player) }.first { it } } } finally { hurried = false }
        return over(player)
    }
    var found by mutableStateOf<List<Skip>>(emptyList())
    var skipped by mutableStateOf<Skip?>(null)
    var noNext by mutableStateOf(false)
    var hint by mutableStateOf<String?>(null)
    var zoom by mutableStateOf(Zoom())
    var zoomedFit by mutableStateOf(store.prefs.fit)
    var chosenSubtitle by mutableStateOf(false)
    var chosenAudio by mutableStateOf(false)
    var want by mutableStateOf<Int?>(null)
    var trying by mutableStateOf<QualityTry?>(null)
    var proving by mutableStateOf<QualityTry?>(null)
    var quietly by mutableStateOf<String?>(null)
    var switched by mutableStateOf<StreamTry?>(null)
    var lent by mutableStateOf<String?>(null)
    var getting by mutableStateOf<Job?>(null)
    var carry by mutableLongStateOf(-1L)
    var away by mutableStateOf(false)
    var loaded by mutableStateOf<String?>(null)
    var looking by mutableStateOf(false)
    var gathering by mutableStateOf<Job?>(null)
    var waitingLate by mutableStateOf<Failure?>(null)
    var secondCues by mutableStateOf(emptyList<Cue>())
    var secondLine by mutableStateOf<Cue?>(null)
    var secondProgress by mutableStateOf<Float?>(null)
    var attempt by mutableStateOf(Attempt(0, false))
    var spare by mutableStateOf<Attempt?>(null)
    var spareAt by mutableLongStateOf(0L)
    var moved by mutableIntStateOf(0)
    /** Times a sooner stream took over in this episode ([race]), and whether what opens is what the title last played with. */
    var turns = 0; var keptOne = false
    var toldSoftware by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)
    /** Fresh links asked for a stream that had played and stopped ([Renewals]), and whether one is being waited for. */
    val renewals = Renewals()
    var renewing by mutableStateOf(false)
    /** The episode a fresh link was last had for, and where it had stopped ([brokeAgainNearEnd]). */
    var renewedAt: Pair<String, Long>? = null
    /** The address that plays, and the other source it came from. */
    var cameFrom: Pair<String, String>? = null
    var fromLast by mutableStateOf(false)
    var lastFailed by mutableStateOf(false)
    var resuming by mutableStateOf(false)
    var pack by mutableStateOf<Pair<Stream, Torrents.Listed>?>(null)
    var lastAt by mutableLongStateOf(s.startMs)
    var unopened by mutableIntStateOf(0)
    var opens by mutableIntStateOf(0)
    /** Which of [opens] stopped in its last seconds ([brokeAtEnd]), taken as its end. */
    var brokeOff by mutableIntStateOf(-1)
    var keptHere by mutableStateOf<List<Subtitle>>(emptyList())
    /** The episode whose stream the player was given last, and by which of [opens]: until the next one's is, it holds the one before, at its end. */
    private var givenData by mutableStateOf<String?>(null)
    var givenOpen by mutableIntStateOf(0); private set
    fun given(s: Screen.Play, opened: Player? = null) { givenData = s.episodes[s.index].data; givenOpen = opens; if (waits) opened?.pause() }
    /** What opens stays paused until the person has played it ([WhileItOpens]): Start videos paused ([Orders.startPaused]), or Pause pressed before the picture ([holdOrGo]). At first not Shorts' feed, a trailer, a live channel, nor a party, which plays together. */
    var waits by mutableStateOf(store.prefs.orders.startPaused && feed == null && !s.title.trailer && s.title.source != LIVE && s.title.type != "Live" && !store.party.active)
    /** While a video opens: Player ([Orders.openingArt] off). Not Shorts, which have a way of their own. */
    val straightIn by derivedStateOf { feed == null && !store.prefs.orders.openingArt }
    /** The player's bars are up with no picture yet ([Early]). Not while a quality is changed: what played shows on under a word. */
    fun isEarly(p: Player) = straightIn && error == null && quietly == null && (streams == null || !p.showing || choosing || renewing)
    fun early(p: Player, looking: Boolean, software: Boolean) = if (isEarly(p)) Early(waits, earlyWords(store, away, choosing && !streams?.links.isNullOrEmpty(), looking, software)) else null
    /** Pause, or Play, before the picture: kept for the stream that comes, and done to the one that is on its way. */
    fun holdOrGo(p: Player) { waits = !waits; if (givenOpen == opens && !choosing && streams != null) { if (waits) p.pause() else p.play() } }
    /** A button there but for the video: in its place, faint. */
    fun stub(on: Boolean): (() -> Unit)? = if (on) ({}) else null
    /** What [touched] was as the bars came up before a picture, until they first go after it; -1 for not so. */
    var barsUp = -1; private var wereEarly = false
    fun barsEarly(now: Boolean): Boolean { if (now && !wereEarly) barsUp = touched; wereEarly = now; return now }
    /** The streams' list stays up while the one picked in it opens (Choose the stream myself), so another is a press away. */
    var listStays by mutableStateOf(false)
    fun keepList(on: Boolean) { listStays = on; if (!on) panel = null }
    /** Where the episode shown is: the player's place once it was given that episode, else where it is to start, never the end of the one before. */
    fun place(player: Player, s: Screen.Play) = if (givenData == s.episodes[s.index].data) player.positionMs else lastAt
    var picked by mutableStateOf(false)
    var choosing by mutableStateOf(false)
    var playedLast by mutableStateOf<Stream?>(null)
    var awaited by mutableStateOf<Stream?>(null)
    var making by mutableStateOf<Job?>(null)
    var statsSmall by mutableStateOf(false)
    val stats = StatsPlace(store)
    var stage by mutableIntStateOf(0)
    /** Which of [opens] came to its last seconds with Up next over it. */
    var nearing by mutableIntStateOf(-1)
    /** Up next went, and the focus with it, on a television: counted. */
    var unheld by mutableIntStateOf(0)
    var fresh by mutableStateOf(true)
    var way by mutableStateOf(openingWay(store, s.title, feed != null) ?: if (s.title.key in nav.tall) Way.Tall else Way.Wide)
    var held by mutableStateOf(openingWay(store, s.title, feed != null, chosen = true) != null)
    var locked by mutableStateOf(false)
    var stirred by mutableIntStateOf(0)
    var stirring by mutableStateOf(false)
    var castList by mutableStateOf(false)
    var fast by mutableStateOf(false)
    var aim by mutableLongStateOf(-1L)
    var partyOn by mutableStateOf<String?>(null)
    var glance by mutableIntStateOf(0)
    var glancing by mutableStateOf(false)
    var leapt by mutableIntStateOf(0)
    var wasMini by mutableStateOf(false)
    var translating by mutableStateOf(false)
    var insideLines by mutableStateOf(emptyList<Cue>())
    var ratedFor by mutableStateOf<String?>(null)
    var ratingUp by mutableStateOf(false)
    var barFoot by mutableFloatStateOf(0f)
    var titleAt by mutableFloatStateOf(0f)
    var showingAt by mutableLongStateOf(0L)
    var resting by mutableStateOf(false)
    var flip by mutableFloatStateOf(0f)
}

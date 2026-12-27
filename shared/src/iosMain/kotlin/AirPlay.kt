@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortAirPlay
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.AVFoundation.*
import platform.AVKit.AVRoutePickerView
import platform.AVKit.AVRoutePickerViewDelegateProtocol
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL
import platform.Foundation.languageCode
import platform.UIKit.UIApplication
import platform.UIKit.UIButton
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** AirPlay: the system's own list of TVs (Apple TV, a TV with AirPlay) is shown; Apple's player sends the video there and the TV fetches it. */
internal class IosCaster : Caster {
    /** None in the simulator, where asking for one closed the player. */
    private val detector = try { AVRouteDetector() } catch (_: NullPointerException) { null }
    private var seen by mutableStateOf(false)
    private var watching: Job? = null
    override val targets: List<CastTarget> get() = if (seen) listOf(Caster.anywhere) else emptyList()
    override val picksItself get() = true
    override fun look(on: Boolean) {
        val d = detector ?: return
        d.routeDetectionEnabled = on
        watching?.cancel(); watching = null
        if (on) watching = MainScope().launch { while (true) { seen = d.multipleRoutesDetected; delay(1500) } }
    }
    override fun player(target: CastTarget): CastPlayer = AirPlayer(target)
}

/** Apple's player, set to play on the AirPlay TV the person chooses; nothing plays here meanwhile. */
/** How long the TV waits for a stream to show before the next is given it. */
private val STALLED = 25.seconds

internal class AirPlayer(override val target: CastTarget) : CastPlayer {
    private fun player() = AVPlayer().apply { allowsExternalPlayback = true; usesExternalPlaybackWhileExternalScreenIsActive = true }
    private var av = player()
    /** The TV was told the subtitle chosen once it played there (it takes it from this player then, not before). */
    private var toldSub = false
    /**
     * Where it is to start, once it can: a jump asked before the video has loaded isn't passed on to the TV (its player isn't told where to
     * begin), so the TV would start it again from 0:00 (another language chosen while it plays). Once it is ready, a jump the TV is told of.
     */
    private var startAt: Long? = null
    private val scope = MainScope()
    private var picker: AVRoutePickerView? = null
    /** The system's list of TVs is open: what can't play isn't said meanwhile ([spent]), the person still choosing. */
    private var picking = false
    /** None in line played while the list was open: said once it closes on a TV, quietly back here where it closed on none. */
    private var spent = false
    private var chosen = false
    private var away = 0
    override var about: CastAbout? = null
    override var lost by mutableStateOf(false); private set
    override var dismissed by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(true); private set
    override var ended by mutableStateOf(false); private set
    override var showing by mutableStateOf(false); private set
    override var name by mutableStateOf(""); private set
    private var wants = true
    /** The streams given to the TV in turn ([airplayOrder]), the one playing, and since when it has been waited for. */
    private var line = emptyList<Stream>()
    private var at = 0
    private var since = TimeSource.Monotonic.markNow()
    /** The sound heard here was looked for among the stream's ([CastAbout.sound]). */
    private var heard = false
    override val going get() = wants
    override val height get() = 0
    /** The subtitles Apple's player has: an HLS list's own, and those given it here ([AirRelay] adds them to the list). */
    override var subtitleTracks by mutableStateOf(emptyList<Track>()); private set
    private var subtitles = emptyList<Subtitle>()
    override val deadSubtitles get() = emptySet<String>()
    /** The stream's own sounds (an HLS list's languages), as Apple's player has them. */
    override var audioTracks by mutableStateOf(emptyList<Track>()); private set
    override val heights get() = emptyList<Int>()
    override val chosenHeight get() = 0
    override val speed get() = av.rate.takeIf { it > 0f } ?: 1f

    private val told = object : NSObject(), AVRoutePickerViewDelegateProtocol {
        override fun routePickerViewDidEndPresentingRoutes(routePickerView: AVRoutePickerView) {
            // Chosen or not: the system's route says soon whether a TV was picked (the player itself goes to the TV only once the
            // source has loaded, which can take long). A moment for it to change; none chosen, it was only closed: what played here plays on, quietly.
            // The TV kept after all, where the person had asked to let it go: casting goes on as before.
            picking = false
            if (leaving) { scope.launch { delay(500); lost = true }; return }
            scope.launch {
                repeat(6) { if (chosen || av.externalPlaybackActive || route() != null) { if (spent) failure = Failure.Other; return@launch }; delay(250) }
                if (!chosen && !av.externalPlaybackActive && route() == null) dismissed = true
            }
        }
    }

    init {
        scope.launch {
            while (true) {
                val item = av.currentItem
                if (item != null) {
                    val d = CMTimeGetSeconds(item.duration); if (d.isFinite() && d > 0) durationMs = (d * 1000).toLong()
                    val at = CMTimeGetSeconds(av.currentTime()); if (at.isFinite() && startAt == null) positionMs = (at * 1000).toLong()
                    startAt?.takeIf { item.status == AVPlayerItemStatusReadyToPlay }?.let { ms ->
                        startAt = null
                        if (!at.isFinite() || kotlin.math.abs(at * 1000 - ms) > 2000) { av.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000)) }
                    }
                    bufferedMs = positionMs
                    // Apple's player can't open it (a kind it doesn't read), or the TV has waited long for it: the next in line.
                    if (item.status == AVPlayerItemStatusFailed || (chosen && !showing && since.elapsedNow() > STALLED)) { next(); delay(400); continue }
                    val external = av.externalPlaybackActive
                    
                    // The TV is chosen when the system's route goes there, before the player does: while a source loads (or the next
                    // one is tried) the player isn't on the TV yet, which isn't the TV gone.
                    val tv = route()
                    val aired = external || tv != null
                    if (aired) { if (!chosen) since = TimeSource.Monotonic.markNow(); chosen = true; away = 0; name = tv ?: name; if (wants && av.rate == 0f && av.timeControlStatus != AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate) av.play() }
                    else if (chosen) { if (++away >= 5) lost = true }  // The TV was let go (from Control Centre, or it went off), for two seconds.
                    else if (av.rate != 0f) av.pause()  // Not on the TV yet: nothing plays on the phone.
                    playing = external && av.timeControlStatus == AVPlayerTimeControlStatusPlaying
                    buffering = !external || av.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                    if (external && item.status == AVPlayerItemStatusReadyToPlay) { showing = true; if (!toldSub) { toldSub = true; choices(item) } }
                    if (durationMs > 0 && positionMs >= durationMs - 500 && external && av.rate == 0f && wants) ended = true
                }
                delay(400)
            }
        }
    }

    private fun route(): String? = (AVAudioSession.sharedInstance().currentRoute.outputs).firstNotNullOfOrNull { (it as? AVAudioSessionPortDescription)?.takeIf { p -> p.portType == AVAudioSessionPortAirPlay }?.portName }

    /** The sound and subtitle chosen here, among the stream's own (its list's), once they are read. */
    private fun choices(item: AVPlayerItem) {
        hearAsHere(item)
        val legible = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicLegible)
        // Ours is the only one the list names ([AirRelay]): shown where one is chosen, none otherwise.
        if (legible != null) item.selectMediaOption(subtitleOption(legible), inMediaSelectionGroup = legible)
        
    }

    /** The language heard here, where the stream has it: Apple's player would take the stream's own first choice, often another. */
    private fun hearAsHere(item: AVPlayerItem) {
        sounds(item)
        val want = languageNamed(about?.sound?.language) ?: return
        val group = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicAudible) ?: return
        val pick = group.options.filterIsInstance<AVMediaSelectionOption>().firstOrNull { o ->
            languageNamed(o.extendedLanguageTag) == want || languageNamed(o.locale?.languageCode) == want || languageNamed(o.displayName) == want
        } ?: return
        item.selectMediaOption(pick, inMediaSelectionGroup = group); sounds(item)
    }

    /** The system's list of TVs, opened as its own button would. */
    private fun choose() {
        val window = UIApplication.sharedApplication.keyWindow ?: (UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow) ?: return
        val p = AVRoutePickerView(CGRectMake(0.0, 0.0, 1.0, 1.0)).apply { prioritizesVideoDevices = true; delegate = told; alpha = 0.01 }
        window.addSubview(p); picker = p
        // Its button is made as it is laid out, which may not be at once (Roni: "sometimes it just doesn't pop up"): laid out now, else looked for again a moment later.
        fun button() = p.also { it.layoutIfNeeded() }.subviews.firstNotNullOfOrNull { it as? UIButton }
        scope.launch {
            repeat(10) {
                if (picker !== p) return@launch
                button()?.let { picking = true; it.sendActionsForControlEvents(UIControlEventTouchUpInside); return@launch }
                delay(100)
            }
        }
    }

    /** The sound heard here, sent alone where the stream's are inside its pieces ([AirRelay]); [about]'s at first, then as chosen ([hear]). */
    private var sound: Sound? = null
    private fun isHls(s: Stream) = s.url.substringBefore('?').endsWith(".m3u8", true) || s.type.equals("M3U8", true)
    // Where Apple's player lists no sounds of its own, those heard here are offered, and the one chosen sent ([CastAware.audioTracks]).
    private var given: String? = null
    override val stream get() = line.getOrNull(at)?.takeIf { showing && it.url != given }
    override val hearsHere get() = line.getOrNull(at)?.let(::isHls) == true
    override var leaving by mutableStateOf(false); private set
    override fun letGo(): Boolean {
        if (route() == null) return false
        // The TV stopped first (it plays on by itself what it was given), then the list for the person to choose the phone; closed either way, back here.
        wants = false; av.pause(); av.allowsExternalPlayback = false; av.replaceCurrentItemWithPlayerItem(null)
        leaving = true; (picker as UIView?)?.removeFromSuperview(); picker = null; choose()
        return true
    }
    /**
     * Another language heard from here on. Where the pieces come through the relay, it keeps that one in those asked for next, under
     * the same PID ([TsSound]), at the same address: the TV, given it again where it is, goes on as with the sound it had.
     */
    override fun hear(sound: Sound) {
        this.sound = sound
        // The TV asks far ahead (minutes): the same address given it again, it asks again from where it is, the pieces now with this sound.
        // The same player given the same address again: the TV loads it in the same window, then goes to where it was ([startAt]).
        if (tuned) AirRelay.hear(sound)
        line.getOrNull(at)?.let { play(it, positionMs) }
    }
    /** The item playing has its pieces through the relay, its sound kept there. */
    private var tuned = false

    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        sound = about?.sound; this.subtitles = subtitles
        val said = languageNamed(about?.language)
        shownSub = about?.language?.let { w -> subtitles.indexOfFirst { it.lang.equals(w, true) }.takeIf { it >= 0 } ?: said?.let { n -> subtitles.indexOfFirst { languageNamed(it.lang) == n }.takeIf { it >= 0 } } }
        failure = null; spent = false; ended = false; wants = true
        // Apple's player has no ClearKey, nor Matroska: those can't go to the TV; one of the episode's others that can goes in its place.
        line = airplayOrder(stream, others); at = 0; given = stream.url
        if (line.isEmpty()) { av.replaceCurrentItemWithPlayerItem(null); failure = Failure.Other; return }
        play(line[0], startMs); captions()
        if (!chosen && picker == null) choose()
    }

    /** The next stream in line, where this one was; none left, the TV can't play it ([failure]) and it comes back here. */
    private fun next() {
        if (failure != null) return
        if (++at < line.size) { play(line[at], positionMs); captions() }
        else {
            av.replaceCurrentItemWithPlayerItem(null)
            // Not while the list is open (Roni: "by the time I connect it's reset"): the phone would go back to playing behind it, the TV not yet chosen.
            if (picking && !chosen) spent = true else failure = Failure.Other
        }
    }

    private fun play(stream: Stream, startMs: Long) {
        showing = false; heard = false; toldSub = false; audioTracks = emptyList(); since = TimeSource.Monotonic.markNow()
        // The TV asks for the video itself, without the site's headers (Apple's player doesn't pass them on): such a video goes through
        // this iPhone (AirRelay), which asks with them. One without goes to the TV straight.
        // An HLS stream's sounds may be inside its pieces, where Apple's player hears only the first: it goes through the relay too, which sends the one chosen alone.
        val hls = isHls(stream)
        val subs = if (hls) listOfNotNull(subtitles.getOrNull(shownSub ?: -1)) else emptyList()
        AirRelay.show(if (hls) subtitleNames().zip(subtitles) else emptyList(), shownSub)
        // An HLS stream always goes through the relay: its sound can be changed there while it plays ([hear]), the first one where none is said.
        val tune = if (hls && stream.url.startsWith("http")) sound ?: Sound(null, 0) else null
        val relayed = if (stream.url.startsWith("http") && (stream.headers.isNotEmpty() || tune != null)) AirRelay.video(stream.url, stream.headers, tune) else null
        tuned = relayed != null && tune != null; tune?.let(AirRelay::hear)
        val url = if (stream.url.startsWith("file://")) NSURL.fileURLWithPath(hereNow(NSURL.URLWithString(stream.url)?.path ?: stream.url.removePrefix("file://")))
            else NSURL.URLWithString(relayed ?: stream.url) ?: return next()
        val asset = AVURLAsset(uRL = url, options = if (stream.headers.isEmpty() || relayed != null) null else mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to stream.headers))
        val item = AVPlayerItem(asset = asset)
        av.replaceCurrentItemWithPlayerItem(item)
        // The TV shows the subtitle (and hears the sound) this player chooses: its choices read first, as they aren't at once.
        asset.loadValuesAsynchronouslyForKeys(listOf("availableMediaCharacteristicsWithMediaSelectionOptions")) {
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) { if (av.currentItem == item) choices(item) }
        }
        if (startMs > 0) av.seekToTime(CMTimeMakeWithSeconds(startMs / 1000.0, 1000))
        positionMs = startMs; startAt = startMs.takeIf { it > 0 }
    }

    /**
     * The subtitle shown on the TV, of those given: the one shown here at first. The TV's player reads the list itself, so the phone
     * can't choose among a list's subtitles: the one chosen goes in it alone ([AirRelay]), and another chosen starts it again with that.
     */
    private var shownSub: Int? = null
    /** The names the subtitles go by, here and in the list the TV reads ([AirRelay.show]): numbered where several share a language. */
    private var namesOf: List<Subtitle>? = null
    private var names = emptyList<String>()
    private fun subtitleNames(): List<String> { if (namesOf !== subtitles) { names = named(subtitles.map { it.lang }, tr("Other")); namesOf = subtitles }; return names }
    /** The list's option of the subtitle shown here, by its name; none where it is off. */
    private fun subtitleOption(group: AVMediaSelectionGroup): AVMediaSelectionOption? {
        val name = shownSub?.let { subtitleNames().getOrNull(it) } ?: return null
        // By the name the list gives it (its NAME): Apple's player may show it by its language alone ("English" for each).
        return group.options.filterIsInstance<AVMediaSelectionOption>().firstOrNull { o -> ((o.propertyList() as? Map<*, *>)?.get("MediaSelectionOptionsName") as? String ?: o.displayName) == name }
    }
    override fun selectSubtitle(id: String?) {
        shownSub = id?.toIntOrNull()?.takeIf { it in subtitles.indices }; captions()
        // Chosen among those the list names, as a sound is: the TV changes in place.
        val item = av.currentItem ?: return
        val group = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicLegible) ?: return
        item.selectMediaOption(subtitleOption(group), inMediaSelectionGroup = group)
    }
    /** [subtitleTracks]: those given, where the stream is HLS (only its list can carry them). */
    private fun captions() {
        subtitleTracks = if (line.getOrNull(at)?.let(::isHls) != true) emptyList() else subtitleNames().let { names -> subtitles.mapIndexed { i, t -> Track(i.toString(), names[i], t.lang, i == shownSub) } }
    }
    override fun selectAudio(id: String) {
        val item = av.currentItem ?: return
        val group = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicAudible) ?: return
        val o = group.options.filterIsInstance<AVMediaSelectionOption>().getOrNull(id.toIntOrNull() ?: return) ?: return
        item.selectMediaOption(o, inMediaSelectionGroup = group); sounds(item)
    }

    /** [audioTracks] as the item has them now. */
    private fun sounds(item: AVPlayerItem) {
        val group = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicAudible)
        val on = group?.let { item.currentMediaSelection.selectedMediaOptionInMediaSelectionGroup(it) }
        audioTracks = group?.options?.filterIsInstance<AVMediaSelectionOption>()?.mapIndexed { i, o -> Track(i.toString(), o.displayName, o.extendedLanguageTag, o == on) }.orEmpty().takeIf { it.size > 1 }.orEmpty()
    }
    override fun selectHeight(height: Int) {}
    override fun changeSpeed(to: Float) { if (av.rate != 0f) av.rate = to }
    override fun delaySubtitles(ms: Long) {}
    override fun look(prefs: Prefs) {}
    override fun toggle() { if (wants) pause() else { wants = true; av.play() } }
    override fun pause() { wants = false; av.pause(); playing = false }
    override fun seekTo(ms: Long) { ended = false; positionMs = ms; startAt = null; av.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000)) }
    override fun mute(on: Boolean) { av.muted = on }
    override fun release() {
        av.pause(); av.replaceCurrentItemWithPlayerItem(null)
        (picker as UIView?)?.removeFromSuperview(); picker = null
        AirRelay.close()
        scope.coroutineContext[Job]?.cancel()
    }
}

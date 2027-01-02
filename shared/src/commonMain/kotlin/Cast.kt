package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How a video is sent to a TV. */
enum class CastKind { Chromecast, AirPlay }

/** A TV on this Wi-Fi a video can be sent to. */
@Immutable data class CastTarget(val id: String, val name: String, val kind: CastKind)

/** Finds the TVs on this Wi-Fi and plays on them. */
interface Caster {
    /** Those found so far, while [look] is on. */
    val targets: List<CastTarget>
    /** Looks for TVs while on: only while a video's page is open. */
    fun look(on: Boolean)
    /** The system's own list of TVs is shown, not ours (AirPlay): [player] gets [anywhere]. */
    val picksItself: Boolean get() = false
    /** A player on [target]: it connects as it opens. */
    fun player(target: CastTarget): CastPlayer
    companion object { val anywhere = CastTarget("", "", CastKind.AirPlay) }
}

/** What is cast, as the TV shows it while it loads and when paused; [language]: the subtitles to show there; [sound]: the language heard here, to be heard there too; [others]: the episode's links now, for a TV that can't play the one chosen. */
@Immutable data class CastAbout(val title: String, val subtitle: String?, val image: String?, val language: String?, val sound: Sound? = null, val others: List<Stream> = emptyList())

/** The language a track's code or name says ("eng", "en-US", "English"), by its English name; null where none is known. */
fun languageNamed(said: String?): String? {
    val w = said?.let(::plainTongue)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return tongueWords.entries.firstOrNull { (_, codes) -> w in codes || w.substringBefore('-') in codes || w.substringBefore('_') in codes || codes.any { it.length > 3 && w.startsWith(it) } }?.key
}

/** A video on a TV, played from here. */
interface CastPlayer : Player {
    val target: CastTarget
    /** Told before [open]. */
    var about: CastAbout?
    /** The TV's own name, once it is known (AirPlay's, after the person chose it). */
    val name: String get() = target.name
    /** The TV is gone: playing comes back here. */
    val lost: Boolean
    /** The system's list of TVs was closed without one (AirPlay): nothing was cast, and what played here plays on. */
    val dismissed: Boolean get() = false
    /** Its sounds are this device's, inside one stream, the one chosen sent alone ([hear]): AirPlay's player can't choose among them itself. */
    val hearsHere: Boolean get() = false
    /** The stream it plays, where it is another than the one it was given (AirPlay can't open that one): kept as the one played. */
    val stream: Stream? get() = null
    /** [sound] heard on the TV from here on, where it was. */
    fun hear(sound: Sound) {}
    /**
     * Let go of the TV, as the person asked: false where it is done at once (the caller comes back here). AirPlay's TV is the whole
     * phone's, which an app can't take back: its list is opened for the person to choose the phone, and [lost] comes with [leaving].
     */
    fun letGo(): Boolean = false
    /** The person chose to let go of it ([letGo]): its going isn't the TV gone. */
    val leaving: Boolean get() = false
}

/**
 * This device's player, or a TV's while it is cast: the page asks it as it asks any, and what it asks goes to the one that plays.
 * The last stream opened is kept, so the TV takes it up where it is, and this device again where the TV left it.
 */
class CastAware(first: Player) : Player, TakesFrames {
    /** This device's player: another of them takes over where one waits with the next episode ([takeOver]). */
    var local by mutableStateOf(first); private set
    var remote by mutableStateOf<CastPlayer?>(null); private set
    private val on: Player get() = remote ?: local
    /** This device's player, stuck loading in its last seconds and taken for ended ([endHere]); none once another opens or it is moved. */
    private var stuck by mutableStateOf<Player?>(null)
    /** Taken as ended where it stopped, a breath short of its end ([EndsWhenStuck]). */
    fun endHere() { if (remote == null) { stuck = local; local.pause() } }
    private class Opened(val stream: Stream, val subtitles: List<Subtitle>, val software: Boolean, val maxHeight: Int, val others: List<Stream>)
    private var last: Opened? = null
    /** What this device has open isn't what plays: another was opened while the TV played. */
    private var stale = false
    /** This device was playing when the TV was chosen. */
    private var wasGoing = false
    /** The subtitle chosen, for the TV to show it too. */
    private var subtitle: String? = null
    val casting get() = remote != null
    /** Without sound as the person chose (the bar's Mute, issue 36: through Live TV's adverts): kept through the next episode, another player taking over, and casting. Not while another readies quietly. */
    var silenced by mutableStateOf(false); private set
    fun silence(on: Boolean) { silenced = on; this.on.hush(on) }
    /** What a stream opened while it is cast is, for the TV to say (the next episode's name). */
    var about: (() -> CastAbout)? = null
    /** What it plays has been opened (the TV can be offered). */
    val ready get() = last != null

    fun cast(caster: Caster, target: CastTarget, about: CastAbout) {
        val l = last ?: return
        val at = on.positionMs
        remote?.release()
        wasGoing = local.going
        local.pause()
        val r = caster.player(target)
        r.about = heard(about)
        remote = r
        // The episode's links as they are now: the player here may have opened before the source's came (the link it last played with).
        r.open(l.stream, l.subtitles, at, false, 0, (l.others + about.others).distinctBy { it.url })
        if (silenced) r.hush(true)
    }

    /** The person stops casting: back here at once, or once they have chosen this device in the system's list ([CastPlayer.letGo]). */
    fun letGo() { val r = remote ?: return; if (!r.letGo()) stopCasting() }

    /** Back to this device, where the TV was; [goOn]: playing again if it played before (no TV was chosen after all). */
    fun stopCasting(goOn: Boolean = false) {
        val r = remote ?: return
        val at = r.positionMs.takeIf { it > 0 } ?: local.positionMs
        remote = null
        r.release()
        local.hush(silenced)
        val l = last ?: return
        if (stale) { stale = false; local.open(l.stream, l.subtitles, at, l.software, l.maxHeight, l.others); local.pause() } else local.seekTo(at)
        if (goOn && wasGoing && !local.going) local.toggle()
    }

    /**
     * [next], another of this device's players, already holding [stream] ([Player.ready]), plays in place of the one before, at its speed:
     * that one is paused (and so silent, its sound ready should it come back) and handed back. Not while cast.
     */
    fun takeOver(next: Player, stream: Stream, subtitles: List<Subtitle>, software: Boolean, maxHeight: Int, others: List<Stream>): Player {
        val was = local
        was.pause(); stuck = null
        if (next.speed != was.speed) next.changeSpeed(was.speed)
        last = Opened(stream, subtitles, software, maxHeight, others); stale = false
        local = next; next.mute(false); next.hush(silenced); next.play()
        return was
    }
    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        last = Opened(stream, subtitles, software, maxHeight, others); stuck = null
        val r = remote
        if (r != null) { stale = true; r.about = (about?.invoke() ?: r.about)?.let(::heard); r.open(stream, subtitles, startMs, false, 0, others) } else local.open(stream, subtitles, startMs, software, maxHeight, others)
    }
    override val positionMs get() = on.positionMs
    override val durationMs get() = on.durationMs
    override val bufferedMs get() = on.bufferedMs
    override val playing get() = on.playing
    override val going get() = on.going
    override val liveMs get() = on.liveMs
    override val live get() = on.live
    override val liveEdgeMs get() = on.liveEdgeMs
    override val buffering get() = on.buffering
    override val ended get() = on.ended || remote == null && stuck === local
    /** The stream the TV plays, where it plays another than the one given it. */
    val castStream: Stream? get() = remote?.stream
    // A TV that can't play it isn't the stream failing: the page brings it back here ([CastPlayer.failure]), not on to the next source.
    override val failure get() = if (remote != null) null else local.failure
    override val height get() = on.height
    override val shape get() = local.shape
    override val ratio get() = local.ratio
    override val showing get() = on.showing
    override val subtitleTracks get() = on.subtitleTracks
    override val deadSubtitles get() = on.deadSubtitles
    // The TV's own sounds where it has them; where they are inside the one stream (AirPlay), this device's, and the one chosen is sent.
    override val audioTracks get() = remote?.let { r -> r.audioTracks.ifEmpty { if (r.hearsHere) local.audioTracks else emptyList() } } ?: local.audioTracks
    override val heights get() = on.heights
    override val chosenHeight get() = on.chosenHeight
    override val speed get() = on.speed
    override fun selectSubtitle(id: String?) { subtitle = id; on.selectSubtitle(id) }
    // Read and shown here only, not on a TV cast to.
    override suspend fun readsInside() = remote == null && local.readsInside()
    override suspend fun readAhead(fromMs: Long, toMs: Long) = if (remote == null) local.readAhead(fromMs, toMs) else null
    override fun hideSubtitles(hidden: Boolean) { local.hideSubtitles(hidden) }
    override suspend fun shownLine() = if (remote == null) local.shownLine() else null
    // Subtitle 2 is drawn here, over this device's picture.
    override fun canBeSecond(t: Track) = remote == null && local.canBeSecond(t)
    override fun selectSecond(id: String?) { local.selectSecond(id) }
    override suspend fun secondLine() = if (remote == null) local.secondLine() else null
    // Here only: a TV cast to is sent it again.
    override fun addSubtitle(s: Subtitle, on: Boolean): Boolean {
        if (remote != null || !local.addSubtitle(s, on)) return false
        last = last?.let { Opened(it.stream, it.subtitles + s, it.software, it.maxHeight, it.others) }
        return true
    }
    override fun selectAudio(id: String) {
        val r = remote
        if (r == null || r.audioTracks.isNotEmpty() || !r.hearsHere) return on.selectAudio(id)
        local.selectAudio(id)
        val i = local.audioTracks.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        local.audioTracks[i].let { r.hear(Sound(it.lang ?: it.label, i)) }
    }
    /** [a] with the sound heard here, for the TV to play the same. */
    private fun heard(a: CastAbout): CastAbout {
        val t = local.audioTracks
        val i = t.indexOfFirst { it.on }.takeIf { it >= 0 } ?: return a
        return a.copy(sound = Sound(t[i].lang ?: t[i].label, i))
    }
    override fun selectHeight(height: Int) = on.selectHeight(height)
    override fun changeSpeed(to: Float) = on.changeSpeed(to)
    override fun delaySubtitles(ms: Long) = on.delaySubtitles(ms)
    // This device's own: a TV's player takes none.
    override fun delaySound(ms: Long) = local.delaySound(ms)
    override val soundDelayMs get() = local.soundDelayMs
    override val delaysSound get() = on === local && local.delaysSound
    override fun look(prefs: Prefs) = local.look(prefs)
    override fun subFont(f: SubFont?) = local.subFont(f)
    override fun upscale(shaders: List<String>) = local.upscale(shaders)
    override fun upscaleBy(strength: Float) = local.upscaleBy(strength)
    override val drawsEffects get() = local.drawsEffects
    override val effectsNeedChip get() = local.effectsNeedChip
    override fun framesDrawn() = if (on === local) local.framesDrawn() else null
    override fun tune(e: VideoEffects) = local.tune(e)
    /** What a TV plays isn't upscaled. */
    override val canUpscale get() = on === local && local.canUpscale
    override fun compare(at: Compare?) = local.compare(at)
    override fun toggle() = on.toggle()
    override fun pause() = on.pause()
    override fun play() = on.play()
    override fun seekTo(ms: Long) { stuck = null; on.seekTo(ms) }
    override fun seekExactly(ms: Long) { stuck = null; on.seekExactly(ms) }
    override fun mute(on: Boolean) = this.on.mute(on)
    override fun hush(on: Boolean) = silence(on)
    override suspend fun facts() = on.facts()
    /** This device's frame; none while a TV plays it. */
    override suspend fun frame(path: String) = remote == null && (local as? TakesFrames)?.frame(path) == true
    // Timed by speech here, from this device's own sound; a TV's player takes no delay.
    override suspend fun glance() = if (remote == null) local.glance() else null
    override val ownBars get() = local.ownBars
    override fun startNote() = if (remote == null) local.startNote() else null
    override fun listen(ear: Ear?) = local.listen(ear)
    override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear) = local.hearAhead(fromMs, toMs, ear)
    override suspend fun subtitleFile() = on.subtitleFile()
    override fun release() { remote?.release(); remote = null; local.release() }
}

/** How sure it is that Apple's player (AirPlay's) opens a stream: it takes HLS, MP4 and QuickTime files, never Matroska (most torrents' files). */
private enum class Opens { Yes, Maybe, No }

private fun airOpens(s: Stream): Opens {
    val url = s.url.lowercase()
    // The file's own name first, where it is known (a debrid's bare address says nothing of it).
    val ext = s.file?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..4 } ?: url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "")
    val said = (s.name + " " + url).lowercase()
    return when {
        ext in setOf("mkv", "avi", "webm", "flv", "wmv", "mpd") || Regex("\\bmkv\\b").containsMatchIn(said) -> Opens.No
        ext in setOf("m3u8", "mp4", "m4v", "mov") || s.type.equals("M3U8", true) || s.type.contains("hls", true) -> Opens.Yes
        else -> Opens.Maybe
    }
}

/**
 * The streams AirPlay is given in turn, from [first] (the one chosen) and the episode's [others]: those Apple's player surely opens first,
 * then those that may be such (a debrid's bare address, most often an MKV), each the chosen one first, then those nearest its quality; never a Matroska file, a torrent (an iPhone
 * has no TorrServer) or a protected one. At most [most]; empty where none can go to the TV.
 */
fun airplayOrder(first: Stream, others: List<Stream>, most: Int = 5): List<Stream> {
    val all = (listOf(first) + others).filter { !it.torrent && !it.drm && (it.url.startsWith("http") || it.url.startsWith("file://")) && airOpens(it) != Opens.No }
        .distinctBy { it.url }
    val near = compareBy<Stream>({ it !== first && it.url != first.url }, { kotlin.math.abs(it.quality - first.quality) }, { -it.quality })
    return (all.filter { airOpens(it) == Opens.Yes }.sortedWith(near) + all.filter { airOpens(it) == Opens.Maybe }.sortedWith(near)).take(most)
}

/** The pictures of moments along the line of time: this device's, while it plays here. */
val Player.previews: Previews? get() = if (this is CastAware) (if (casting) null else local as? Previews) else this as? Previews

/** A subtitle file as WebVTT, which a TV's player reads: SubRip's commas become dots; WebVTT stays; others can't be shown there. */
fun asVtt(text: String): String? = when (subtitleKind(text)) {
    "vtt" -> text
    "srt" -> "WEBVTT\n\n" + text.replace("\r\n", "\n").replace(Regex("(\\d\\d:\\d\\d:\\d\\d),(\\d{1,3})"), "$1.$2")
        .lines().filterNot { it.trim().matches(Regex("\\d+")) }.joinToString("\n")
    null -> if (Regex("\\d\\d:\\d\\d\\.\\d{3}\\s*-->").containsMatchIn(text)) "WEBVTT\n\n$text" else null
    else -> null
}

package com.streamlah

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/**
 * Android's built-in player: ExoPlayer, or mpv where the person chose it and its pack is here ([MpvPack]). One for the other as a
 * video plays ([swap]): the same stream opened in the other from the moment it was at, its look, speed and sound as they were, and its
 * subtitle and sound track chosen again by name.
 */
internal class TwoPlayers(c: Context, private val exo: () -> Player, private val mpv: () -> MpvVideo?, second: Boolean) : Player, TakesFrames, Previews {
    var now by mutableStateOf(if (second) mpv() ?: exo() else exo()); private set
    val isMpv get() = now is MpvVideo

    private class Opened(val stream: Stream, val subtitles: List<Subtitle>, val software: Boolean, val maxHeight: Int, val others: List<Stream>, val held: Boolean)
    private var opened: Opened? = null
    private var looks: Prefs? = null
    private var font: SubFont? = null
    private var shaders: List<String> = emptyList()
    private var muted by mutableStateOf(false)
    private var delay = 0L
    private val scope = MainScope()

    // Android's sound as ExoPlayer takes it for itself: mpv's while it plays heard, paused by a call or another app's sound, and
    // played on after one that was short.
    private val sound = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var resume = false
    private val heard = AudioManager.OnAudioFocusChangeListener { change ->
        scope.launch {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { resume = false; if (isMpv) now.pause(); letGo() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isMpv && now.going) { resume = true; now.pause() }
                AudioManager.AUDIOFOCUS_GAIN -> { if (resume && isMpv && !now.going) now.play(); resume = false }
            }
        }
    }
    private val asked = if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener(heard).build() else null
    private var holds = false
    private fun take() {
        if (holds) return
        holds = true
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 26) sound.requestAudioFocus(asked!!) else sound.requestAudioFocus(heard, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
    }
    private fun letGo() {
        if (!holds) return
        holds = false
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 26) sound.abandonAudioFocusRequest(asked!!) else sound.abandonAudioFocus(heard)
    }
    init { scope.launch { snapshotFlow { isMpv && now.going && !muted }.collect { if (it) take() else if (!resume) letGo() } } }

    /** To the other player, at the same moment of what plays; false where it can't be (mpv isn't here, or it didn't start). */
    fun swap(): Boolean {
        val was = now
        val to = if (was is MpvVideo) exo() else mpv() ?: return false
        val at = was.liveMs; val going = was.going; val speed = was.speed; val height = was.chosenHeight
        val sub = was.subtitleTracks.firstOrNull { it.on }?.label; val sound = was.audioTracks.firstOrNull { it.on }?.label
        was.release()
        now = to
        looks?.let(to::look); font?.let(to::subFont); to.upscaleBy(upscaleStrength); if (shaders.isNotEmpty()) to.upscale(shaders); to.compare(compared); if (muted) to.mute(true); if (silent) to.hush(true)
        if (speed != 1f) to.changeSpeed(speed); if (delay != 0L) to.delaySubtitles(delay); if (soundDelayMs != 0L) to.delaySound(soundDelayMs)
        opened?.let { o ->
            if (o.held && !going) to.ready(o.stream, o.subtitles, o.software, o.maxHeight, o.others) else to.open(o.stream, o.subtitles, at, o.software, o.maxHeight, o.others)
            // Its tracks once the other has read them: by name, as their ids are each player's own.
            scope.launch {
                withTimeoutOrNull(20_000) { snapshotFlow { to.subtitleTracks.size + to.audioTracks.size }.first { it > 0 && now === to } } ?: return@launch
                if (height > 0) to.selectHeight(height)
                sound?.let { l -> to.audioTracks.firstOrNull { it.label == l && !it.on }?.let { to.selectAudio(it.id) } }
                if (sub != null) to.subtitleTracks.firstOrNull { it.label == sub }?.let { if (!it.on) to.selectSubtitle(it.id) } else to.subtitleTracks.firstOrNull { it.on }?.let { to.selectSubtitle(null) }
            }
        }
        return true
    }

    override val positionMs get() = now.positionMs
    override val durationMs get() = now.durationMs
    override val bufferedMs get() = now.bufferedMs
    override val playing get() = now.playing
    override val going get() = now.going
    override val liveMs get() = now.liveMs
    override val live get() = now.live
    override val liveEdgeMs get() = now.liveEdgeMs
    override val buffering get() = now.buffering
    override val ended get() = now.ended
    override val failure get() = now.failure
    override val height get() = now.height
    override val shape get() = now.shape
    override val ratio get() = now.ratio
    override val showing get() = now.showing
    override val subtitleTracks get() = now.subtitleTracks
    override val deadSubtitles get() = now.deadSubtitles
    override val audioTracks get() = now.audioTracks
    override val heights get() = now.heights
    override val chosenHeight get() = now.chosenHeight
    override val speed get() = now.speed
    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        opened = Opened(stream, subtitles, software, maxHeight, others, false); now.open(stream, subtitles, startMs, software, maxHeight, others)
    }
    override fun ready(stream: Stream, subtitles: List<Subtitle>, software: Boolean, maxHeight: Int, others: List<Stream>) {
        opened = Opened(stream, subtitles, software, maxHeight, others, true); now.ready(stream, subtitles, software, maxHeight, others)
    }
    override fun selectSubtitle(id: String?) = now.selectSubtitle(id)
    override fun addSubtitle(s: Subtitle, on: Boolean): Boolean { opened = opened?.let { Opened(it.stream, it.subtitles + s, it.software, it.maxHeight, it.others, it.held) }; return now.addSubtitle(s, on) }
    override fun selectAudio(id: String) = now.selectAudio(id)
    override fun selectHeight(height: Int) = now.selectHeight(height)
    override fun changeSpeed(to: Float) = now.changeSpeed(to)
    override fun delaySubtitles(ms: Long) { delay = ms; now.delaySubtitles(ms) }
    override var soundDelayMs = 0L; private set
    override fun delaySound(ms: Long) { soundDelayMs = ms; now.delaySound(ms) }
    override val delaysSound get() = now.delaysSound
    override fun look(prefs: Prefs) { looks = prefs; now.look(prefs) }
    override fun subFont(f: SubFont?) { font = f; now.subFont(f) }
    override fun upscale(shaders: List<String>) { this.shaders = shaders; now.upscale(shaders) }
    private var upscaleStrength = 1f; private var compared: Compare? = null
    override fun upscaleBy(strength: Float) { upscaleStrength = strength; now.upscaleBy(strength) }
    override fun tune(e: VideoEffects) { looks = looks?.copy(effects = e); now.tune(e) }
    override val canUpscale get() = now.canUpscale
    override val drawsEffects get() = now.drawsEffects
    override val effectsNeedChip get() = now.effectsNeedChip
    override fun framesDrawn() = now.framesDrawn()
    override fun compare(at: Compare?) { compared = at; now.compare(at) }
    override fun toggle() = now.toggle()
    override fun pause() = now.pause()
    override fun play() = now.play()
    override fun seekTo(ms: Long) = now.seekTo(ms)
    override fun seekExactly(ms: Long) = now.seekExactly(ms)
    override fun mute(on: Boolean) { muted = on; now.mute(on) }
    /** The person's Mute ([Player.hush]), kept as the other player takes over. */
    private var silent = false
    override fun hush(on: Boolean) { silent = on; now.hush(on) }
    override suspend fun facts() = now.facts()
    // ExoPlayer's; mpv makes none on Android yet.
    override val previewPicture get() = (now as? Previews)?.previewPicture
    override val previewMs get() = (now as? Previews)?.previewMs ?: -1L
    override val previewExact get() = (now as? Previews)?.previewExact == true
    override fun preview(ms: Long) { (now as? Previews)?.preview(ms) }
    override fun ready() = (now as? Previews)?.ready() ?: true
    override suspend fun frame(path: String) = (now as? TakesFrames)?.frame(path) ?: false
    override suspend fun glance() = now.glance()
    override fun startNote() = now.startNote()
    override val ownBars get() = now.ownBars
    override fun listen(ear: Ear?) = now.listen(ear)
    override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear) = now.hearAhead(fromMs, toMs, ear)
    override suspend fun subtitleFile() = now.subtitleFile()
    override suspend fun readsInside() = now.readsInside()
    override suspend fun readAhead(fromMs: Long, toMs: Long) = now.readAhead(fromMs, toMs)
    override fun hideSubtitles(hidden: Boolean) = now.hideSubtitles(hidden)
    override suspend fun shownLine() = now.shownLine()
    override fun canBeSecond(t: Track) = now.canBeSecond(t)
    override fun selectSecond(id: String?) = now.selectSecond(id)
    override suspend fun secondLine() = now.secondLine()
    override fun release() { letGo(); scope.cancel(); now.release() }
}

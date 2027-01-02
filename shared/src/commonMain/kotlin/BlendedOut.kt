package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How songs follow one another, as the person set it: the same on each of their devices. */
@Serializable @Immutable
data class MusicFlow(/** Quiet songs and loud ones come out about as loud. */ val even: Boolean = false, /** Seconds one fades into the next; 0 for one after the other. */ val blend: Int = 0, /** The silence a song ends in is passed over. */ val trim: Boolean = false, /** Songs like the last one follow where what was chosen ends ([MusicRadio.goOn]). */ val similar: Boolean = true) {
    fun tidy() = copy(blend = blend.coerceIn(0, MOST))
    companion object { const val MOST = 12 }
}

/** How good a song's sound is asked for, where its source has more than one. */
enum class SoundQuality(val word: String, val about: String) {
    Best("Best sound", "The best each source has"), Balanced("Balanced sound", "Good, with less data"), Saver("Saves data", "The least each source has");
    val label get() = tr(word); val note get() = tr(about)
    /** Of [all], best first, the one meant. */
    fun <T> of(all: List<T>): T? = when (this) { Best -> all.firstOrNull(); Balanced -> all.getOrNull((all.size - 1) / 2 + if (all.size % 2 == 0) 1 else 0); Saver -> all.lastOrNull() }
}

/**
 * Two players as one, so that a song can begin while the one before it ends: one leads and is all the app and the system hear of, the other is
 * made ready with the next a little before. With nothing to blend the first plays alone, and the second is never made.
 * Only on the app's main thread, as [MusicPlayer] is.
 */
class BlendedOut(private val scope: CoroutineScope, private val first: AudioOut, private val beside: () -> AudioOut?) : AudioOut {
    private var second: AudioOut? = null; private var made = false
    private var lead = first
    private val spare: AudioOut? get() = if (lead !== first) first else { if (!made) { made = true; second = beside()?.also { it.events = heard(it); it.lead(false) } }; second }
    override var events: AudioEvents? = null
    init { first.events = heard(first) }

    private var flow = MusicFlow()
    private var next: Pair<MusicStream, NowPlaying?>? = null
    private var fade: Job? = null; private var leaving: AudioOut? = null
    /** The spare has [next] in it, waiting. */
    private var ready = false; private var spoiled = false
    private var watch: Job? = null
    private var loud = 1f; private var rate = 1f; private var shaped: SongSound? = null; private var own = MusicFlow()

    private fun heard(d: AudioOut) = object : AudioEvents {
        // What the one leaving says of its end is nobody's business; the spare failing leaves the next to follow as it always did.
        override fun ended() { if (d !== lead) return; if (flow.blend > 0) scope.launch { if (d === lead) { if (ready) cross(0) else events?.ended() } } else events?.ended() }
        override fun followed() { if (d === lead) events?.followed() }
        override fun failed(why: String?) { if (d === lead) events?.failed(why) else scope.launch { if (ready && d !== lead) { ready = false; spoiled = true; next?.let { (s, n) -> lead.follow(s, n) } } } }
        override fun remote(r: Remote) { events?.remote(r) }
    }

    /** As the songs that come are to follow: said before [follow]. */
    fun flows(f: MusicFlow) { flow = f.tidy() }

    private fun settle() { fade?.cancel(); fade = null; leaving?.let { it.rest(); it.volume(loud) }; leaving = null; lead.volume(loud) }
    private fun drop() { if (ready) spare?.rest(); ready = false; spoiled = false }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { settle(); drop(); next = null; lead.open(s, startMs, live, about) }
    override fun follow(s: MusicStream?, about: NowPlaying?) {
        if (s != null && ready && next?.first == s && flow.blend > 0) { next = s to about; return }
        drop(); next = s?.let { it to about }
        // To be blended it waits beside; else it follows in the same player, without a gap.
        if (s != null && flow.blend > 0 && spare != null) lead.follow(null, null) else lead.follow(s, about)
        if (next != null && (flow.blend > 0 || flow.trim)) { if (watch?.isActive != true) watch = scope.launch { while (next != null) { look(); delay(100) } } }
    }

    private fun look() {
        if (!lead.playing || fade?.isActive == true) return
        val (s, about) = next ?: return
        val long = lead.durationMs; val at = lead.positionMs; if (long <= 0 || at <= 0) return
        val pace = (rate * (shaped?.tape ?: 1f) * (shaped?.quick ?: 1f)).coerceAtLeast(.1f); val left = ((long - at) / pace).toLong()
        // A short piece isn't all fades.
        val over = minOf(flow.blend * 1000L, long / 4)
        if (flow.blend > 0 && !ready && !spoiled && left < over + AHEAD) spare?.let { o -> o.volume(0f); o.speed(rate); o.shape(shaped); o.flow(own); o.ready(s, about); ready = true }
        val silent = flow.trim && left in 600..20_000 && at > long / 2 && lead.quiet
        if (ready) { val o = spare ?: return; if (o.durationMs > 0 && (left <= over || silent)) cross(if (silent) 300 else left.coerceIn(0, over)) }
        else if (silent && flow.blend == 0) { next = null; lead.hop() }
    }

    /** The next begins, and what plays fades away under it in [ms]. */
    private fun cross(ms: Long) {
        val o = spare ?: return; val old = lead
        settle(); ready = false; next = null; lead = o
        old.lead(false); o.lead(true)
        o.volume(if (ms <= 0) loud else 0f); o.play()
        if (ms <= 0) { old.rest(); old.volume(loud) }
        else { leaving = old
            fade = scope.launch {
                var t = 0L
                while (t < ms) { val k = t.toDouble() / ms * PI / 2; o.volume((loud * sin(k)).toFloat()); old.volume((loud * cos(k)).toFloat()); delay(STEP); t += STEP }
                leaving = null; old.rest(); old.volume(loud); o.volume(loud)
            } }
        events?.followed()
    }

    override fun play() = lead.play()
    override fun pause() { settle(); lead.pause() }
    override fun seek(ms: Long) { settle(); lead.seek(ms) }
    override fun stop() { settle(); drop(); next = null; lead.stop(); if (made || lead !== first) (if (lead === first) second else first)?.stop() }
    override val positionMs get() = lead.positionMs
    override val durationMs get() = lead.durationMs
    override val playing get() = lead.playing
    override val buffering get() = lead.buffering
    override val sound: SoundIs? get() = lead.sound
    override val quiet get() = lead.quiet
    override fun heard(into: FloatArray) = lead.heard(into)
    override val hears get() = first.hears
    override suspend fun hear(s: MusicStream, ear: Ear) = first.hear(s, ear)
    override fun show(n: NowPlaying?) = lead.show(n)
    override fun volume(v: Float) { loud = v; if (fade?.isActive != true) lead.volume(v) }
    private fun both(f: (AudioOut) -> Unit) { f(lead); if (ready) spare?.let(f); leaving?.let(f) }
    override fun speed(x: Float) { rate = x; both { it.speed(x) } }
    override fun shape(s: SongSound?) { shaped = s; both { it.shape(s) } }
    override fun flow(f: MusicFlow) { own = f.tidy(); both { it.flow(own) } }

    private companion object { /** How long before the next is needed it is fetched, ms. */ const val AHEAD = 15_000L; const val STEP = 40L }
}

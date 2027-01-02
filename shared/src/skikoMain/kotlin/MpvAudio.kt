package com.streamlah

import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The system's own controls for what plays (a Mac's or an iPhone's Now Playing, media keys): told what plays, and heard. */
interface SystemControls {
    fun show(n: NowPlaying?)
    /** Music is about to play: the sound taken back, where another app had it (an iPhone). */
    fun sounding() {}
    var onRemote: ((Remote) -> Unit)?
}

/**
 * Music through an mpv of its own, sound alone. The next song waits in mpv's playlist, fetched ahead, so one runs into
 * the next without a gap (gapless-audio). What happens is heard in a thread of its own from mpv's events; where it is
 * and how long, read a few times a second.
 */
class MpvAudio(private val make: () -> MpvCore?, private val agent: String, private val controls: SystemControls?, /** Told to the system, of two beside each other. */ @Volatile private var leads: Boolean = true, /** Where what is listened to is put for a moment ([hear]). */ private val host: MpvHost? = null) : AudioOut {
    /** One more, which the system hears nothing of until it leads. */
    fun beside() = MpvAudio(make, agent, controls, false, host)
    override var events: AudioEvents? = null
    private var core: MpvCore? = null
    private var tried = false
    @Volatile private var alive = true
    /** Loads of our own, whose start isn't a song following another. */
    @Volatile private var opening = 0
    @Volatile private var seekTo = -1L
    @Volatile private var endedAt = 0L
    @Volatile private var hasNext = false
    @Volatile private var started = false
    @Volatile private var live = false
    @Volatile private var paused = false
    @Volatile private var pos = 0L; @Volatile private var dur = 0L; @Volatile private var waiting = false
    @Volatile private var kind: SoundIs? = null

    init { if (leads) controls?.onRemote = { r -> events?.remote(r) } }
    override fun lead(on: Boolean) { leads = on; if (on) controls?.onRemote = { r -> events?.remote(r) } }
    /** Only paused, its sound kept: on an iPhone, let go, it would take the other's with it. */
    override fun rest() { hasNext = false; endedAt = 0; paused = true; core?.set("pause", "yes"); core?.command("playlist-clear") }

    private fun core(): MpvCore? {
        if (tried) return core
        tried = true
        core = make()?.also { m ->
            listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "keep-open" to "no", "ytdl" to "no",
                "gapless-audio" to "weak", "prefetch-playlist" to "yes", "user-agent" to agent, "cache" to "yes", "demuxer-max-bytes" to "48MiB", "network-timeout" to "25",
                "input-media-keys" to "no", "audio-client-name" to "StreamLah").forEach { (k, v) -> m.option(k, v) }
            m.startSound()
            // Said before its first song.
            paced = shaped.mpvPace(rate); if (shaped != null || rate != 1f) paced.forEach { (k, v) -> m.set(k, v) }; hear(m)
            inThread("music events") { listen(m) }
            inThread("music clock") { while (alive) { read(m); sleepMs(200) } }
        }
        return core
    }

    private fun listen(m: MpvCore) {
        while (alive) {
            val e = m.wait(1.0)
            when (e.id) {
                // A file began: ours, or the next one following on.
                6 -> { if (opening > 0) opening-- else if (hasNext) { hasNext = false; runCatching { m.command("playlist-remove", "0") }; started = false; events?.followed() } ; endedAt = 0 }
                8 -> { started = true; if (seekTo > 0) { m.command("seek", (seekTo / 1000.0).toString(), "absolute"); seekTo = -1 } }
                7 -> when (e.reason) {
                    0 -> endedAt = nowMs()
                    4 -> if (opening == 0) events?.failed(null)
                }
            }
        }
    }

    private fun read(m: MpvCore) {
        pos = ((m.get("time-pos")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        dur = ((m.get("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        kind = if (!started) null else m.get("audio-codec-name")?.takeIf { it.isNotEmpty() }?.let { SoundIs(it, m.get("audio-bitrate")?.toDoubleOrNull()?.toInt() ?: 0, m.get("audio-params/samplerate")?.toDoubleOrNull()?.toInt() ?: 0) }
        waiting = m.get("paused-for-cache") == "yes" || m.get("seeking") == "yes" || (!started && !paused)
        quiet = flow.trim && started && hushed(m)
        // Over, and nothing came after: the end.
        if (endedAt > 0 && nowMs() - endedAt > 400 && m.get("idle-active") == "yes") { endedAt = 0; started = false; events?.ended() }
    }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {
        val m = core() ?: return events?.failed(null) ?: Unit
        this.live = live; hasNext = false; started = false; endedAt = 0; paused = false
        seekTo = if (live) -1 else startMs
        m.set("http-header-fields", s.headers.filterKeys { !it.equals("User-Agent", true) }.entries.joinToString(",") { "${it.key}: ${it.value.replace(",", "\\,")}" })
        s.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { m.set("user-agent", it.value) } ?: m.set("user-agent", agent)
        opening++
        if (leads) controls?.sounding()
        m.set("pause", "no")
        m.command("loadfile", s.url, "replace")
        if (leads) controls?.show(about)
    }
    override fun ready(s: MusicStream, about: NowPlaying?) { open(s, 0, false, about ?: return); pause() }
    override fun hop() { if (hasNext) core?.command("playlist-next", "force") }

    override fun follow(s: MusicStream?, about: NowPlaying?) {
        val m = core ?: return
        m.command("playlist-clear")
        hasNext = s != null && !live
        if (s != null && !live) m.command("loadfile", s.url, "append")
    }

    override fun play() { if (leads) controls?.sounding(); paused = false; core?.set("pause", "no") }
    override fun pause() { paused = true; core?.set("pause", "yes") }
    override fun seek(ms: Long) { if (!live) core?.command("seek", (ms / 1000.0).toString(), "absolute") }
    override fun stop() { hasNext = false; endedAt = 0; started = false; core?.command("stop"); if (leads) controls?.show(null) }
    override val positionMs get() = pos
    override val durationMs get() = dur
    override val playing get() = started && !paused
    override val buffering get() = waiting
    override val hears get() = host != null
    override suspend fun hear(s: MusicStream, ear: Ear): Boolean {
        val h = host ?: return false; val quiet = withContext(Dispatchers.Default) { make() } ?: return false
        return hearWith(quiet, h, "song-${nowMs()}.pcm", s.url, if (s.headers.keys.any { it.equals("User-Agent", true) }) s.headers else s.headers + ("User-Agent" to agent), 0, 0, ear)
    }
    override fun show(n: NowPlaying?) { if (leads) controls?.show(n) }
    override fun volume(v: Float) { core?.set("volume", (v * 100).toInt().toString()) }
    override val sound: SoundIs? get() = kind
    /** mpv keeps the voice's pitch as it goes faster (audio-pitch-correction, on by itself); it stays for the files after. */
    override fun speed(x: Float) { rate = x; pace() }
    private var rate = 1f; private var paced = (null as SongSound?).mpvPace(); private var shaped: SongSound? = null; private var filters = ""
    private fun pace() { paced = shaped.mpvPace(rate); val m = core ?: return; paced.forEach { (k, v) -> m.set(k, v) } }
    private var flow = MusicFlow()
    override fun flow(f: MusicFlow) { flow = f; hear(core ?: return) }
    @Volatile override var quiet = false; private set
    /** The last silence hasn't ended, and has come to the ear: mpv listens ahead, by seconds where songs are evened out. */
    private fun hushed(m: MpvCore): Boolean { val from = m.get("af-metadata/quiet/by-key/lavfi.silence_start")?.toDoubleOrNull() ?: return false; return pos > from * 1000 + 300 && (m.get("af-metadata/quiet/by-key/lavfi.silence_end")?.toDoubleOrNull() ?: -1.0) < from }
    /** The path of the sound: the silence listened for, how loud it is evened out, then what the person set. */
    private fun hear(m: MpvCore) { val f = mpvPath(flow, shaped); if (f != filters) { filters = f; m.set("af", f) } }
    override fun shape(s: SongSound?) {
        shaped = s; hear(core ?: return); if (s.mpvPace(rate) != paced) pace()
    }
}

expect fun sleepMs(ms: Long)
expect fun nowMs(): Long

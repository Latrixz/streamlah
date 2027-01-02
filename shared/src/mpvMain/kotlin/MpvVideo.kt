package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.concurrent.Volatile

/** mpv itself. Its calls may come from any thread. */
interface MpvCore {
    fun option(name: String, value: String)
    fun get(name: String): String?
    fun set(name: String, value: String)
    fun command(vararg a: String): Int
    /** Once its options are set; [onPicture] is told that there may be one. False where no pictures can be had. */
    fun start(onPicture: () -> Unit): Boolean
    /** Started for sound alone (music, a voice reading aloud): no pictures to draw. */
    fun startSound()
    /** [value]: a property watched ([observe]) as it changed to (id 22), as text; null for none. */
    class Heard(val id: Int, val reason: Int = 0, val error: Int = 0, val hook: Long = 0, val name: String? = null, val value: String? = null)
    fun wait(seconds: Double): Heard
    /** Told of [name] each time it changes, as text (a [Heard] of id 22); where this core can't, never. */
    fun observe(name: String) {}
    fun wakeup()
    fun goOn(hook: Long)
    fun fresh(): Boolean
    /** Null where it shows them itself. */
    fun picture(w: Int, h: Int): MpvImage?
    /** The picture it shows itself, read small ([Player.glance]). */
    suspend fun glance(): IntArray? = null
    fun stopPictures()
    /** [f] is told where it played (mpv's time-pos) each time the picture was let go and asked back, to be drawn another way (an iPhone's, going out of sight and back). */
    fun pictureBack(f: (String?) -> Unit) {}
    fun end()
    /** The hardware decoding whose pictures it takes as they are. */
    val hwdec: String get() = "auto-copy"
    /**
     * Where mpv draws the pictures itself (an iPhone's graphics chip): these shader files of mpv's over them as they are drawn, in
     * order (Anime4K's, then the look's, [EffectShader.mpv]), or none; the person's own by their path ([ownShader]). Where Skia draws them, [MpvPicture] draws the look instead.
     */
    fun shaders(glsl: List<String>) {}
    /** Pictures are to be drawn on the graphics chip even with no shaders given: the person's mpv.conf ([OwnMpvReady]) may ask for what only it does (debanding, its scalers). Where they always are, nothing. */
    fun chipAlways() {}
    /**
     * Given the look's shader alone too. False on a computer: there mpv draws on the graphics chip only for Anime4K, and the look
     * alone is Skia's ([MpvPicture]); given Anime4K, mpv draws the look after it.
     */
    val looksAlone: Boolean get() = true
    /**
     * The numbers in Streamlah's own shaders ([LiveDials]) are given as each picture is drawn ([dial]), rather than written into them: a dial
     * moved then needs no new shader, which an iPhone took long enough to make that the picture came in jerks.
     */
    val dials: Boolean get() = false
    fun dial(now: FloatArray) {}
    /** Shaders can be drawn here. */
    val shades: Boolean get() = true
    /** It shows the pictures itself, and tells how many it left out as they came too late (`frame-drop-count`). */
    val tellsLate: Boolean get() = false
    /** The last picture ([picture]) has the shaders given drawn into it already: Skia draws no look over it. */
    val shaded: Boolean get() = false
}
/** What the player asks of where it runs. */
interface MpvHost {
    val agent: String
    val log: String? get() = null
    /** In MB, where the person set none. */
    val buffer: Int get() = 160
    /** In MB, what is kept of what was played to go back to at once, where the person set none ([MpvVideo.behindSecs]). */
    val behind: Int get() = 48
    val plain: String get() = "sans-serif"
    val options: Map<String, String> get() = emptyMap()
    /**
     * Silenced by taking its sound track away (no sound made at all). Not on an iPhone: there mpv's AudioUnit, let go, turns the app's sound
     * off, and the video playing stopped as a player aside was silenced to ready the next (Swipe); silenced there with mpv's mute instead.
     */
    val muteByTrack: Boolean get() = true
    /** Its pictures are drawn by the app, which can let what is beneath show in their black bars ([MpvPicture]): computers. */
    val drawn: Boolean get() = false
    /** Its sound in two channels unless the person chose surround ([Prefs.surround]): computers. Elsewhere as the system says. */
    val surroundChoice: Boolean get() = false
    fun now(): Long
    /** Where it led and what was there; null where it couldn't be had. */
    suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>?
    /** What the server answers to the first byte: its HTTP code, 0 where nothing came. */
    suspend fun status(url: String, headers: Map<String, String>): Int = 0
    /** The address [url] leads to in the end, asked for its first byte; null where that isn't known. */
    suspend fun leads(url: String, headers: Map<String, String>): String? = null
    /** Whether the server sends a file from a point in it, as a seek asks (206); null where that isn't known. */
    suspend fun ranges(url: String, headers: Map<String, String>): Boolean? = null
    fun resolve(base: String, url: String): String?
    /** A file beside the others of the player's; its path. */
    fun keep(name: String, text: String): String
    /** The same of bytes; null where it can't. */
    fun keep(name: String, bytes: ByteArray): String? = null
    /** A file:// address as a path, and what is there. */
    fun path(url: String): String
    fun local(url: String): ByteArray
    /** Up to [most] bytes of the file at [path] from [at]; none where there are none (yet). */
    fun piece(path: String, at: Long, most: Int): ByteArray = ByteArray(0)
    fun drop(path: String) {}
    fun text(bytes: ByteArray, encoding: String?): String
    fun language(code: String): String
}
/** A picture mpv made: Skia's where Skia draws (a computer, an iPhone); none on Android, where mpv draws on the screen itself. */
expect class MpvImage
expect fun dropImage(i: MpvImage)
expect fun MpvImage.bitmap(): androidx.compose.ui.graphics.ImageBitmap
/** Read as small as [Player.glance] is, without the black bars around a picture of [ratio]. */
expect fun MpvImage.glance(ratio: Float): IntArray?

/** Wakes whoever waits, once for any number of times. */
expect class Signal() { fun wake(); fun await() }
interface Running { fun join(ms: Long) }
expect fun inThread(name: String, f: () -> Unit): Running

/**
 * What FFmpeg is told when it reads a stream (the player's and its previews'). Servers name the pieces of a video anything: newer FFmpeg
 * (the iPhone's) also turns away a piece of HLS whose name isn't a video's (extension_picky; a live channel's "/api/ch8/5977315",
 * AniKoto's "seg-1….jpg"), even where the pieces are allowed any name; older ones lack it and pass it by. httpproxy is how FFmpeg reaches
 * an https address through a proxy (one set, or secure DNS's relay on a computer): without it HLS wasn't read as HLS behind one, and mpv
 * played the list's first piece as the whole video (11 seconds of a 24 minute episode).
 */
/**
 * Seconds before a point that an exact seek in HLS starts reading: FFmpeg's HLS begins at the first whole picture after the point asked,
 * and pieces hold one whole picture each (MovieBox's ten and a half seconds), so it began up to a piece late. 12 covers a piece of most.
 */
const val HLS_BACK = 12
/**
 * [HLS_BACK] for a seek to [at] seconds: no more than there is before it. FFmpeg's HLS refuses a point before the video's first piece; mpv
 * went on reading where it was and took that for the video's beginning, so every seek after, to anywhere before, came out there again (the
 * owner's sister: dragged to 0:02 at 27:16 of an episode, and back at 27:16 whatever she chose). At the very start none, and a point after it ([HLS_FIRST]).
 */
fun hlsBackAt(at: Double): Double = (at - HLS_FIRST).coerceIn(0.0, HLS_BACK.toDouble())
/**
 * Seconds in that HLS is read from at the earliest: where the sound begins before the picture, the video's own start is before its first
 * piece as FFmpeg counts it, and refused too. A seek to here, to whole pictures, reads and shows from the start of the piece it is in: the video's.
 */
const val HLS_FIRST = .5

const val LAVF_OPTIONS = "allowed_extensions=ALL,extension_picky=0,http_persistent=0,protocol_whitelist=[file,http,https,tcp,tls,crypto,data,httpproxy]"
/**
 * FFmpeg's options for [s]: with its ClearKey key where it has one, for DASH (cenc_decryption_key) and an MP4 (decryption_key).
 * With several (JioTV Plus: a channel's picture and sound each by its own), each by its KID as well (cenc_decryption_keys,
 * decryption_keys: FFmpeg 7.1 on, as every player's here is but Linux's), the first still the one used where a KID isn't among them or FFmpeg is older.
 */
fun lavfOptions(s: Stream): String {
    val first = s.keys.values.firstOrNull() ?: return LAVF_OPTIONS
    val byKid = s.keys.filterKeys { it.length == 32 }.takeIf { s.keys.size > 1 && it.isNotEmpty() }?.entries?.joinToString(":") { "${it.key}=${it.value}" }
    return "$LAVF_OPTIONS,cenc_decryption_key=$first,decryption_key=$first" + byKid?.let { ",cenc_decryption_keys=[$it],decryption_keys=[$it]" }.orEmpty()
}

/** What an HLS list ends with where nothing more is to come. */
private const val ENDS = "#EXT-X-ENDLIST"
/** From this many sounds beside the picture on, an HLS stream has them fetched at once before it opens ([MpvVideo.gather]); and how long each may take. */
private const val MANY_SOUNDS = 3
private const val GATHER_MS = 4_000L

/** What channels are sent as, by mpv's names: HLS, DASH, and one long file. */
private val LIVE_FORMATS = listOf("hls", "dash", "mpegts")

/** Between two makings of the shaders that mix, as a finger moves them. */
/** Seconds loaded before a file from a server slower than it plays goes on after it ran out. */
private const val SLOW_WAIT = "10"
private const val DRAW_EVERY_MS = 60L

/** A video in this app's own window: mpv decodes and lays subtitles in, the picture is handed over as it comes. */
class MpvVideo(private val host: MpvHost, private val mpv: MpvCore?, private val bufferMb: Int, private var software: Boolean, private val sound: () -> Float = { 1f }, /** The person's own mpv files, where this device uses them. */ private val ownFiles: OwnMpvReady? = null, /** Where a source changes its requests: the address, its headers and whose link it belongs to; the address to ask instead, or null; always, if it is to come that way regardless. */ private val relay: suspend (String, Map<String, String>, String, Boolean) -> String? = { _, _, _, _ -> null }) : Player, Previews, TakesFrames, OwnMpvNow.Plays {
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(false); private set
    override var ended by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var height by mutableIntStateOf(0); private set
    override var shape by mutableStateOf<Way?>(null); private set
    override var ratio by mutableFloatStateOf(16f / 9f); private set
    override var going by mutableStateOf(false); private set
    /** An HLS list with no end (FFmpeg gives it no length), playing. */
    override var live by mutableStateOf(false); private set
    /** As it was last told, and when: it goes on between two times it is asked. */
    @Volatile private var toldAt = 0L
    override val liveMs get() = if (playing && toldAt > 0 && seekTo < 0) positionMs + ((host.now() - toldAt).coerceIn(0, 400) * speed).toLong() else positionMs
    override var showing by mutableStateOf(false); private set
    override var subtitleTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var deadSubtitles by mutableStateOf<Set<String>>(emptySet()); private set
    override var audioTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var heights by mutableStateOf<List<Int>>(emptyList()); private set
    override var chosenHeight by mutableIntStateOf(0); private set
    override var speed by mutableFloatStateOf(1f); private set
    var looks by mutableStateOf(Prefs()); private set
    /** The picture to draw now. */
    var frame by mutableStateOf<MpvImage?>(null); private set
    /** [frame] has the look drawn into it already, with Anime4K, by mpv ([MpvCore.shaded]). */
    var frameShaded by mutableStateOf(false); private set

    val core get() = mpv
    /** A second mpv for pictures of other moments; null where there are none. */
    var previewCore: (() -> MpvCore?)? = null
    /** A page's quiet one ([Platform.rememberPreview]): no picture in picture. */
    var quiet = false
    /** Seconds of what was played kept to go back to at once ([Prefs.keepBehind]): 0 what suits it ([MpvHost.behind]), -1 none; mpv counts it in bytes, a megabyte a second. */
    var behindSecs = 0
        set(v) { field = v; set("demuxer-max-back-bytes", behindBytes(v, usualBehind)) }
    /** Little read ahead chosen (an old laptop, short of memory): no more than that is kept behind either, unless that is chosen too. */
    private val usualBehind get() = if (bufferMb in 1..24) minOf(bufferMb, host.behind) else host.behind
    /** Its sound is off: no sound track is played at all. */
    @Volatile private var muted = false
    /** Told as its sound comes on (an iPhone readies its own). */
    var onSound: () -> Unit = {}
    /** Told as it is to play (an iPhone takes its sound back, where another app had it). */
    var onPlay: () -> Unit = {}
    /** Readied ([ready]): its sound is there, only silent, so that it comes on without the pause that putting a track on again makes. */
    private var hushed = false
    /**
     * No sound track at all until it is heard ([Platform.rememberQuietPlayer]): an iPhone's AudioUnit, opened even silent, takes the
     * sound from another app (music playing while Home only shows). Its track is put on as it is heard, as it starts.
     */
    @Volatile var soundless = false
    /** The sound of the size chosen ([take]), for when a soundless one is heard. */
    @Volatile private var soundOf: String? = null
    override fun mute(on: Boolean) {
        if (!on) onSound()
        if (soundless) { muted = on; if (!on) { soundless = false; hushed = false; val a = soundOf ?: "auto"; go { set("mute", said(false)); set("aid", a) } }; return }
        // As it is already: a track put on again would stop it a moment.
        if (on == muted && !hushed) return
        muted = on
        if (hushed) { if (!on) { hushed = false; go { set("mute", said(false)) } }; return }
        if (!host.muteByTrack) { go { set("mute", said(on)) }; return }
        // The sound chosen comes back, not mpv's own pick (the stream's first language: French where English was chosen).
        go { if (on) { get("aid")?.takeIf { it != "no" }?.let { soundAsked = it }; set("aid", "no") } else set("aid", soundAsked ?: "auto") }
    }
    /** The person's Mute ([Player.hush]): mpv's sound switch, its track left as it is, so a live channel plays on and is heard again at once. */
    @Volatile private var silent = false
    override fun hush(on: Boolean) { silent = on; go { set("mute", said(muted && (hushed || holding || !host.muteByTrack))) } }
    /** mpv's sound switch: off where [mute] would have it so, or the person muted it. */
    private fun said(off: Boolean) = if (off || silent) "yes" else "no"
    /** Its sound off by its track ([mute]): a sound chosen meanwhile is kept for when it is heard again, not put on now. */
    private val offByTrack get() = muted && host.muteByTrack && !hushed && !soundless
    private var thumbs: MpvThumbs? = null
    /** What the pictures of other moments are made from: the stream as it is played, its smallest size where it has several. */
    @Volatile private var aside: MpvThumbs.Source? = null
    /** FFmpeg's options for what is open: with its key, where it has one, for the players that read beside it too. */
    @Volatile private var lavf = LAVF_OPTIONS
    override val previewPicture get() = thumbs?.picture
    override val previewMs get() = thumbs?.pictureMs ?: -1L
    override val previewExact get() = thumbs?.exact == true
    override fun preview(ms: Long) {
        if (over || !showing) return
        val s = aside ?: return
        val t = thumbsNow() ?: return
        if (t.source != s) t.open(s, ms)
        t.want(ms)
        if (!live && durationMs >= 180_000 && !fromPeers(s.url)) t.fill(durationMs) { spare }
    }
    private fun thumbsNow(): MpvThumbs? {
        val t = thumbs ?: previewCore?.invoke()?.let { MpvThumbs(it, ::leads) { url, s -> through(url, s.list, s.url, looked = true) } }?.also { thumbs = it } ?: run { previewCore = null; return null }
        t.shape(ratio)
        // Near enough: a pixel of the line of time on a long film, and the gap between whole pictures on most streams.
        t.near = maxOf(10_000L, durationMs / 200)
        return t
    }
    private suspend fun leads(s: MpvThumbs.Source) = host.leads(s.url, s.fields.associate { it.substringBefore(": ") to it.substringAfter(": ") } +
        ("User-Agent" to s.agent) + (if (s.referrer.isEmpty()) emptyMap() else mapOf("Referer" to s.referrer)))
    /** What plays has enough loaded for something else to be read beside it. */
    private val spare get() = showing && !buffering && (bufferedMs - positionMs >= 10_000 || bufferedMs >= durationMs - 1000)
    override fun ready(): Boolean {
        if (over || live || previewCore == null) return true
        // A trailer or a clip is over before it is worth it; one of no known length yet is asked again.
        if (durationMs in 1 until 180_000) return true
        val s = aside
        if (s != null && fromPeers(s.url)) return true
        if (s == null || durationMs <= 0 || !spare) return false
        val t = thumbsNow() ?: return true
        if (t.source != s) t.open(s, positionMs)
        t.ahead(previewsAheadMore(durationMs)) { spare }
        return true
    }
    private val scope = MainScope()
    @Volatile private var over = false
    private val wake = Signal()
    private var drawing: Running? = null
    private var listening: Running? = null
    @Volatile private var width = 1280
    @Volatile private var tall = 720
    @Volatile private var resized = false
    /** One command at a time, away from the window's own thread. */
    @OptIn(ExperimentalCoroutinesApi::class) private val work = Dispatchers.Default.limitedParallelism(1)

    init {
        if (mpv != null) {
            fun opt(k: String, v: String) { mpv.option(k, v) }
            opt("config", "no"); opt("terminal", "no"); host.log?.let { opt("log-file", it) }; opt("vo", "libmpv"); opt("osc", "no"); opt("input-default-bindings", "no"); opt("ytdl", "no"); opt("load-scripts", "no"); opt("osd-level", "0")
            opt("hwdec", if (software) "no" else mpv.hwdec)
            opt("keep-open", "no"); opt("idle", "yes"); opt("sub-auto", "no"); opt("audio-file-auto", "no"); opt("sid", "no"); opt("volume-max", "200")
            opt("cache", "yes"); opt("demuxer-max-bytes", "${if (bufferMb > 0) bufferMb else host.buffer}MiB"); opt("demuxer-max-back-bytes", behindBytes(0, usualBehind)); opt("demuxer-readahead-secs", if (bufferMb > 0) "600" else "60")
            opt("network-timeout", "20"); opt("user-agent", host.agent); opt("hls-bitrate", "max"); opt("force-seekable", "yes"); opt("hr-seek", "no")
            opt("demuxer-lavf-o", LAVF_OPTIONS)
            opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
            // An ASS file's lines take the person's style as any other's (force); libass leaves a sign it places itself (\pos, \move, \clip, a drawing) as the file drew it.
            opt("sub-ass-override", "force"); opt("sub-visibility", "yes"); opt("blend-subtitles", "no")
            host.options.forEach { (k, v) -> opt(k, v) }
            // Their folder in the place of mpv's own, read as it starts, over what is set above. Of keys only theirs: never mpv's own (q would end it).
            ownFiles?.let { o -> opt("config-dir", o.dir); opt("config", "yes"); opt("load-scripts", "yes"); opt("load-auto-profiles", "auto"); opt("input-builtin-bindings", "no"); opt("input-default-bindings", "yes"); opt("log-file", o.log) }
            // Between a stream being read and its tracks being chosen, a hook: one chosen later begins with its next piece.
            mpv.pictureBack { at -> go { pictureBack(at) } }
            if (mpv.start { wake.wake() }) drawing = inThread("video", ::draw)
            listening = inThread("mpv", ::listen)
        }
    }

    /** How large it is shown: pictures are made no larger than that, nor than the video needs. */
    fun size(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val most = if (height > 1200) 2560 else 1920
        val k = minOf(1f, most.toFloat() / w)
        val nw = (w * k).toInt() / 2 * 2; val nh = (h * k).toInt() / 2 * 2
        if (nw != width || nh != tall) { width = nw.coerceAtLeast(2); tall = nh.coerceAtLeast(2); resized = true; wake.wake(); go { fitted() } }
    }

    private fun draw() {
        val mpv = mpv!!
        while (!over) {
            wake.await()
            if (over) break
            val fresh = mpv.fresh()
            if (!fresh && !resized) continue
            resized = false
            val image = mpv.picture(width, tall) ?: continue
            val shaded = mpv.shaded
            scope.launch { val old = frame; frame = image; frameShaded = shaded; old?.let(::dropImage) }
        }
        mpv.stopPictures()
        listening?.join(3000)
        mpv.end()
    }

    /** The keys of the person's own files, read again now and then: a script may ask for one at any time. */
    @Volatile private var keys: Map<String, MpvBinding> = emptyMap()
    private var keysAt = 0L
    override fun ownKey(keys: List<String>): Boolean {
        val b = keys.firstNotNullOfOrNull { this.keys[it] }?.takeIf { !it.apps } ?: return false
        // A key a script only wished for isn't heard by mpv here (its priority is below none): what it does is asked for by name.
        go { b.script?.takeIf { b.weak }?.let { command("script-binding", it) } ?: command("keypress", b.key) }
        return true
    }
    private fun get(name: String): String? = mpv?.get(name)
    private fun set(name: String, value: String) { if (!over) mpv?.set(name, value) }
    private fun command(vararg a: String) = if (over || mpv == null) -1 else mpv.command(*a)
    private fun go(f: suspend () -> Unit) { going(f) }
    private fun going(f: suspend () -> Unit): Job = scope.launch(work) { if (!over) runCatching { f() } }

    // What was opened last: what mpv says of the one before is let go.
    @Volatile private var opened = 0
    @Volatile private var begun = -1
    private fun listen() {
        val mpv = mpv!!
        var told = 0L
        while (!over) {
            val e = mpv.wait(.2)
            val id = e.id
            if (over) break
            val mine = opened
            when (id) {
                1 -> break
                // Not while it waits for the relay: what mpv still tries meanwhile (the entries it made of a list it didn't read as HLS) is let go.
                6 -> if (!relaying) begun = mine
                25 -> { runCatching { pickSize() }; mpv.goOn(e.hook) }
                8 -> readTracks()
                7 -> {
                    val reason = e.reason; val error = e.error
                    val at = positionMs; val of = durationMs
                    scope.launch {
                        if (mine != opened || begun != mine) return@launch
                        when (reason) {
                            // A server that stops halfway also "ends" the video.
                            0 -> if (carryOn(mine, of)) Unit else if (showing && (of <= 0 || at > of - 60_000)) toEnd() else failed(mine)
                            // Broken off in its last seconds (a list of pieces whose last one fails): its end, not a stream to open again
                            // there, which played those seconds over before the next episode (the owner, in an iPhone's floating window).
                            4 -> { println("mpv: $error"); if (carryOn(mine, of)) Unit else if (showing && of > 0 && at > of - 6_000) toEnd() else failed(mine) }
                        }
                    }
                }
                21 -> { readTracks(judged = true); val at = host.now(); scope.launch { if (mine == opened && failure == null) { if (!showing) firstFrameMs = at - openedAt; showing = true; relayed?.let { relayHosts += it } } } }
                17, 9 -> readTracks()
            }
            val now = host.now()
            if (now - told > 200 || id == 21) {
                told = now
                fun ms(name: String) = ((get(name)?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val pos = ms("time-pos"); val ahead = ms("demuxer-cache-time"); val length = ms("duration")
                val endless = if (mine == opened && begun == mine) endless(mine, length, ahead, host.now()) else false
                val dur = if (endless == false) length else 0L
                val saidThen = said
                val paused = get("pause") == "yes"; val idle = get("core-idle") == "yes"; val starved = get("paused-for-cache") == "yes"; val waits = starved || get("seeking") == "yes"
                val tall = get("video-params/h")?.toIntOrNull() ?: 0; // Turned a quarter (filmed upright): as wide as it was tall.
                val aspect = get("video-params/aspect")?.toDoubleOrNull()?.let { a -> if (a > 0 && (get("video-params/rotate")?.toIntOrNull() ?: 0) % 180 != 0) 1 / a else a }
                if (mpv.tellsLate) { val out = get("frame-drop-count")?.toIntOrNull(); val at = get("estimated-frame-number")?.toIntOrNull(); if (out != null && at != null) counted = at - out to out }
                val asked = host.now()
                if (ownFiles != null && now - keysAt > 1500) { keysAt = now; keys = mpvBindings(get("input-bindings")) }
                if (mine == opened && begun == mine) redial(mine, pos, dur, ahead, paused, asked)
                scope.launch {
                    if (mine != opened) return@launch
                    if (!ended) { if (seekTo < 0) { positionMs = pos; toldAt = asked }; if (endless != false) durationMs = 0 else if (dur > 0) durationMs = dur }; live = showing && (endless == true || endless == false && liveKind && durationMs <= 0); if (showing && !live && finished(positionMs, durationMs)) owner?.let { keeps?.rules?.finish(it) }
                    bufferedMs = maxOf(ahead, pos)
                    if (bidden == said && said == saidThen) { playing = !paused && !idle; going = !paused && !ended }; if (aspect != null && aspect > 0 && ratio != aspect.toFloat()) { ratio = aspect.toFloat(); go { fitted() } }; if (aspect != null && aspect > 0) shape = if (aspect >= 1) Way.Wide else Way.Tall; buffering = waits && !paused
                    if (tall > 0) height = tall
                    if (starved && !wasStarved && showing) rebuffers++; wasStarved = starved
                    // Played on steadily for half a minute: a live channel's next hiccup is forgiven afresh.
                    if (!playing) steadySince = 0 else if (steadySince == 0L) steadySince = asked else if (asked - steadySince > 30_000) { reopened = 0; redials = 0 }
                }
            }
        }
    }

    private class Own(val id: String, val subtitle: Subtitle, val asks: List<Map<String, String>>, var sid: String? = null, /** Its file's text, once read. */ @Volatile var text: String? = null)
    private var own = emptyList<Own>()
    @Volatile private var from = ""
    private var wanted = 0
    private fun tracks(): List<JsonObject> = runCatching { Json.parseToJsonElement(get("track-list") ?: "[]").jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    /** Where a stream holds several sizes, the one to begin with. */
    private fun pickSize() {
        val videos = tracks().filter { it.str("type") == "video" && it.str("albumart") != "true" }
        val tall = videos.mapNotNull { v -> v.str("demux-h")?.toIntOrNull()?.let { it to v } }
        if (tall.map { it.first }.distinct().size < 2) return
        val want = if (chosenHeight > 0) chosenHeight else wanted
        val pick = (if (want > 0) tall.filter { it.first <= want }.maxByOrNull { it.first } ?: tall.minByOrNull { it.first } else tall.maxByOrNull { it.first }) ?: return
        take(pick.second)
    }
    /** With the sound that belongs to it, or both sizes would be downloaded. */
    private fun take(video: JsonObject) {
        set("vid", video.str("id") ?: return)
        val program = video.str("program-id") ?: return
        val sounds = tracks().filter { it.str("type") == "audio" }
        if (soundless) { soundOf = sounds.firstOrNull { it.str("program-id") == program }?.str("id"); return }
        if (offByTrack) { if (sounds.firstOrNull { it.str("id") == soundAsked }?.str("program-id") != program) sounds.firstOrNull { it.str("program-id") == program }?.str("id")?.let { soundAsked = it }; return }
        if (sounds.firstOrNull { it.str("selected") == "true" }?.str("program-id") != program) sounds.firstOrNull { it.str("program-id") == program }?.str("id")?.let { soundAsked = it; set("aid", it) }
    }
    private fun language(code: String?) = code?.takeIf { it.isNotBlank() && it != "und" }?.let { host.language(it).ifBlank { it } }
    /** The stream's sound in files of its own, named by it: mpv would call each by its address. */
    @Volatile private var sides: List<AudioFile> = emptyList()
    /** The stream's own sound files ([Stream.audio]), before those of a list of MP4 pieces ([pieces]). */
    @Volatile private var ownSounds: List<AudioFile> = emptyList()
    /** Opened as mpv's own list of pieces ([pieces]). */
    @Volatile private var pieced = false
    /** An HLS stream's media list, where its pieces are named: read for its sound tracks' languages ([heard]). */
    @Volatile private var listAt: String? = null
    /** Its sound tracks' languages as its first piece says them ([tsSoundLanguages]), for the stream opened then; asked once. */
    @Volatile private var heard: Pair<Int, List<String?>>? = null
    /**
     * This stream's sound tracks mpv couldn't decode (it lets go of one, the picture playing on in silence: Windows' TrueHD before
     * its mpv had every decoder), and the one asked for last, by the person, the language wanted or mpv itself.
     */
    @Volatile private var soundFailed = emptySet<String>()
    @Volatile private var soundAsked: String? = null
    @Volatile private var hearing = -1
    private fun hear(mine: Int) {
        val at = listAt ?: return
        if (hearing == mine) return
        hearing = mine; val headers = askedWith.filterKeys { !it.equals("Range", true) }
        scope.launch {
            val langs = runCatching {
                val (base, list) = listed(at, headers, 600_000) ?: return@runCatching null
                val piece = firstPiece(list.decodeToString())?.let { host.resolve(base, it) } ?: return@runCatching null
                tsSoundLanguages(host.load(piece, headers, 400_000)?.second ?: return@runCatching null)
            }.getOrNull()
            if (mine == opened && !langs.isNullOrEmpty() && langs.any { it != null }) { heard = mine to langs; go { if (mine == opened) readTracks() } }
        }
    }
    /** [judged]: played from here (a playback restart), where a sound chosen has its decoder or has none. */
    private fun readTracks(judged: Boolean = false) {
        val all = tracks(); val mine = opened
        val videos = all.filter { it.str("type") == "video" }
        val program = videos.firstOrNull { it.str("selected") == "true" }?.str("program-id")
        val sounds = all.filter { it.str("type") == "audio" }.let { a -> a.filter { program == null || it.str("program-id") == null || it.str("program-id") == program }.ifEmpty { a } }
        // No such sound after all: as mpv would have begun.
        soundKept?.let { k -> if (sounds.isNotEmpty()) { soundKept = null; if (sounds.none { it.str("id") == k }) set("aid", "auto") } }
        // An HLS stream's own sounds without their languages (mpv 0.36's FFmpeg drops them): as its first piece says them.
        heardOrNext(sounds, judged)
        val inner = sounds.filter { it.str("external") != "true" }
        if (inner.size > 1 && inner.all { it.str("lang") == null && it.str("title") == null }) hear(mine)
        val told = heard?.takeIf { it.first == mine }?.second?.takeIf { it.size == inner.size }
        fun JsonObject.lang() = str("lang") ?: told?.getOrNull(inner.indexOf(this))
        val inside = all.filter { it.str("type") == "sub" && it.str("external") != "true" }
        val mineNow = own
        val on = all.firstOrNull { it.str("type") == "sub" && it.str("selected") == "true" }?.str("id")
        val soundNames = named(sounds.map { s -> (sides.firstOrNull { it.url == s.str("external-filename") }.let { side -> if (side != null) side.lang.ifBlank { null } ?: language(s.str("lang")) /* its file's name is no track's */ else soundName(s.str("title"), language(s.lang())) })?.let { it + when (s.str("demux-channel-count")) { "6" -> "  5.1"; "8" -> "  7.1"; else -> "" } } }, "Audio")
        // The files made for this stream, then the stream's own tracks (timed for it), then the source's others, timed for other copies.
        val (near, far) = mineNow.partition { it.subtitle.near }
        val given = near.map { it.subtitle.lang }
        fun JsonObject.called() = forcedName(str("title") ?: language(str("lang")), str("forced") == "true")
        val real = inside.filter { it.called() !in given }
        val names = named(near.map { it.subtitle.lang } + real.map { it.called() } + far.map { it.subtitle.lang }, "Other")
        fun file(o: Own, i: Int) = Track(o.id, names[i], o.subtitle.lang, o.sid != null && o.sid == on)
        pictureSubs = inside.filter { it.str("codec") in PICTURES }.map { "m" + it.str("id") }.toSet()
        val subs = near.mapIndexed { i, o -> file(o, i) } + real.mapIndexed { i, t -> Track("m" + t.str("id"), names[near.size + i], t.str("lang"), t.str("id") == on, t.str("codec") == "eia_608", t.str("forced") == "true") } +
            far.mapIndexed { i, o -> file(o, near.size + real.size + i) }
        val off = offByTrack
        val audio = sounds.mapIndexed { i, t -> Track(t.str("id")!!, soundNames[i], t.lang(), t.str("selected") == "true" || off && t.str("id") == soundAsked) }
        val tall = videos.mapNotNull { it.str("demux-h")?.toIntOrNull() }.filter { it > 0 }.distinct().sortedDescending()
        scope.launch { if (mine == opened) { if (subtitleTracks != subs) subtitleTracks = subs; if (audioTracks != audio) audioTracks = audio; if (master == null) heights = if (tall.size > 1) tall else emptyList() } }
    }

    /**
     * Sound tracks, and as it plays none decoded (mpv lets go of the one it can't: "Audio: no audio", its "aid" then reading no), where
     * none was turned off (its setting, "options/aid", no: muted by its track, the quiet player): mpv couldn't decode the one chosen. The next
     * it hasn't failed on is taken, each tried once; none at all where every one fails (no sound out here).
     */
    private fun heardOrNext(sounds: List<JsonObject>, judged: Boolean) {
        val on = sounds.firstOrNull { it.str("selected") == "true" }
        if (on != null) soundAsked = on.str("id")
        if (!judged || sounds.isEmpty() || begun != opened || on?.str("decoder-desc") != null || get("options/aid") == "no") return
        val failed = soundAsked ?: (sounds.firstOrNull { it.str("default") == "true" } ?: sounds.first()).str("id")
        soundFailed = soundFailed + listOfNotNull(failed)
        val next = sounds.mapNotNull { it.str("id") }.firstOrNull { it !in soundFailed } ?: return
        println("mpv: sound $failed not decoded here, $next instead")
        soundAsked = next
        selectAudio(next)
    }

    /** Opened by [ready]: held paused on its first picture until it is played. */
    private var holding = false
    /** Plays and pauses asked for, and done: mpv's word of its pause counts only once they are the same and none was done since it was read. */
    @Volatile private var bidden = 0
    @Volatile private var said = 0
    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { holding = false; hushed = false; begin(stream, subtitles, startMs, software, maxHeight, others) }
    override fun ready(stream: Stream, subtitles: List<Subtitle>, software: Boolean, maxHeight: Int, others: List<Stream>) { holding = true; hushed = muted; begin(stream, subtitles, 0, software, maxHeight, others) }
    /** The video cache, where this device has one for mpv ([VideoKeep]). */
    var keeps: VideoKeep? = null
        set(v) { field = v; if (v != null) scope.launch { v.others.collect { if (it == owner && !ended) anew() } }; if (v != null) scope.launch { v.stale.collect { if (it == owner && !ended) { if (showing) anew() else byItself() } } } }
    /** Whose video this is in the cache ([VideoCache.ownerOf]), while it is to be kept. */
    @Volatile private var owner: String? = null
    /** Not through the cache this time: that way it didn't play, or not all of it could go that way. */
    @Volatile private var unkept = 0
    /** Another stream opens in this player ([to] its owner), or none: the one before is done with here, and deleted where it was finished. */
    private fun ownedBy(to: String?, url: String? = null) {
        val was = owner; owner = to; val c = keeps?.rules ?: return
        if (to != null) c.open(to, url)
        if (was != null) c.letGo(was, live || finished(positionMs, durationMs))
    }
    /** [url] as mpv is given it: through the cache where it is to be kept, else as it is. [list]: an HLS list. */
    private fun through(url: String, list: Boolean = false, called: String = url, looked: Boolean = false): String = through(url, list, called, owner, opened, looked)
    private fun through(url: String, list: Boolean, called: String, whose: String?, mine: Int, looked: Boolean): String =
        if (whose == null || unkept == mine || !url.startsWith("http", true)) url else (url in dashLists || called in dashLists).let { dash -> keeps?.through(url, whose, list && !dash, called, looked, dash) } ?: url
    /** The addresses of the DASH list that is open: by them its pieces come through the cache too. */
    @Volatile private var dashLists: Set<String> = emptySet()
    /** Once, where it was read through the cache and nothing showed: by its own address. */
    @Volatile private var straight: (suspend () -> Boolean)? = null
    /** Another file is at its address now than the one kept: opened again where it is. */
    private fun anew() { val at = positionMs; val mine = opened; val url = loadedUrl ?: return
        go { if (mine == opened) { set("start", if (at > 0) "${at / 1000.0}" else "none"); command("loadfile", through(url, liveKind && !url.startsWith("/"), from), "replace") } } }
    private fun begin(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        // A DASH one with its key given (ClearKey) is mpv's alone: mostly a channel.
        dashLists = emptySet(); ownedBy(if (stream.type == "DASH" && stream.keys.isNotEmpty()) null else keeps?.rules?.ownerOf(stream.url), stream.url); straight = null
        // What the log says of this start is of it alone ([startNote]).
        owner?.let { keeps?.told(it) }
        soundOf = null
        failure = null; ended = false; showing = false; height = 0; buffering = false; positionMs = startMs; durationMs = 0; bufferedMs = 0; seekTo = -1; live = false
        chosenHeight = 0; deadSubtitles = emptySet(); subtitleTracks = emptyList(); audioTracks = emptyList(); heights = emptyList()
        own = subtitles.mapIndexed { i, s -> Own("s$i", s, subtitleHeaders(s.headers, stream.headers, others.map { it.headers })) }
        liveKind = stream.type == "M3U8"; relaying = false; soundFailed = emptySet(); soundAsked = null; reopened = 0; redials = 0; steadySince = 0; loadedUrl = null
        openedAt = host.now(); firstFrameMs = 0; rebuffers = 0; wasStarved = false
        wanted = maxHeight; opened++; begun = -1; shape = null; going = !holding; if (going) onPlay(); master = null; veil = null; aside = null; thumbs?.forget()
        if (mpv == null || drawing == null) { failure = Failure.Other; return }
        this.software = software
        // Ours is a browser's name unless the stream gives one: a server that turned it away before is asked as a player.
        val browser = stream.headers.keys.none { it.equals("User-Agent", true) } && stream.url.startsWith("http")
        val site = hostOf(stream.url)
        val headers = requestHeaders(stream.headers, emptyMap(), if (browser && site in playerHosts) PLAYER_AGENT else host.agent); val mine = opened; from = stream.url; askedWith = headers
        refused = null; relayed = null
        asPlayer = if (!browser || headers.values.contains(PLAYER_AGENT)) null else suspend {
            val code = host.status(stream.url, headers)
            if (code == 403 || code == 428) { scope.launch { playerHosts += site; if (mine == opened) begin(stream, subtitles, startMs, software, maxHeight, others) }; true } else false
        }
        // What played before stays paused, its sound off, until the new one is given to mpv ([load]): finding its address (the relay,
        // a list of sizes) takes seconds, and the one before played on meanwhile, heard under the page a video opens with (one given up
        // on for its slowness, or in another language, an episode left). mpv's word of its pause counts again once the new one is in.
        bidden++; playing = false
        go {
            try {
            set("pause", "yes"); set("hwdec", if (software) "no" else mpv.hwdec); set("sid", "no"); set("secondary-sid", "no"); set("vid", "auto"); set("aid", if (soundless || muted && !holding && host.muteByTrack) "no" else "auto"); set("mute", said(muted && (holding || !host.muteByTrack)))
            set("user-agent", headers.entries.first { it.key.equals("User-Agent", true) }.value)
            set("referrer", headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: "")
            if (waitsLong) { waitsLong = false; set("cache-pause-wait", "1") }
            command("change-list", "http-header-fields", "clr", "")
            headers.forEach { (k, v) -> if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true)) command("change-list", "http-header-fields", "append", "$k: $v") }
            set("start", if (startMs > 0) "${startMs / 1000.0}" else "none")
            // Its sound in files of their own (Aniyomi's audio tracks): one by one, as an address holds the list's separator.
            sides = stream.audio; ownSounds = stream.audio
            command("change-list", "audio-files", "clr", "")
            stream.audio.forEach { command("change-list", "audio-files", "append", it.url) }
            // A site's pass through Cloudflare (cf_clearance) holds only for a client it takes for a browser, which mpv's own TLS isn't
            // (x6.sokuja.uk's files: 403 to mpv with the very cookie and agent the app's client was given 206 with): the app's client fetches it.
            // An extension gives its streams without that cookie: where a site's file was only had that way before, it goes so at once.
            val by = relay(stream.url, headers, stream.url, cloudflarePassed(headers) || site in relayHosts)
            if (by == null && stream.type != "M3U8" && stream.type != "DASH" && far(stream.url)) refused = suspend {
                // There for the app's client, or kept from it too by a check the relay's gets past: not where nothing answers or it is gone.
                val at = if (host.status(stream.url, headers) in setOf(0, 404, 410)) null else relay(stream.url, headers, stream.url, true)
                if (at != null && mine == opened) { println("mpv: refused, through the app's client"); relayed = site; load(stream, at, at, headers, mine) }
                at != null
            }
            if (by == null && stream.type == "M3U8" && stream.url.startsWith("http")) veil = { go { relay(stream.url, headers, stream.url, true)?.let { if (mine == opened) load(stream, it, it, headers, mine) else Unit } ?: scope.launch { relaying = false; if (mine == opened) failure = Failure.Other } } }
            load(stream, by, by ?: stream.url, headers, mine)
            } finally { said++ }
        }
    }
    /** It carries a site's pass through Cloudflare, which mpv's own requests can't use ([begin]). */
    internal fun cloudflarePassed(headers: Map<String, String>) = headers.any { (k, v) -> k.equals("Cookie", true) && "cf_clearance=" in v }
    /** Nothing was made of it: its pieces may be under a name that isn't theirs, which the relay sees through. Once. */
    @Volatile private var veil: (() -> Unit)? = null
    /** Waiting for the relay's address: mpv is stopped meanwhile, and what it says of what it was doing is let go. */
    @Volatile private var relaying = false
    private fun again(): Boolean {
        val v = veil ?: return false; veil = null; if (showing) return false
        // A list mpv didn't read as HLS it reads as a list of files, and goes on to each (failing each): stopped, or those failures
        // would use up the other ways before the relay's address has come.
        relaying = true; begun = -1; go { command("stop") }; v(); return true
    }
    /** Turned away as a browser: asked whether that was it, and then again as a player. Once, before anything showed. */
    @Volatile private var asPlayer: (suspend () -> Boolean)? = null
    /**
     * A file mpv couldn't open, asked for through the app's client ([relay]): a site behind Cloudflare turns mpv's own TLS away (403) and
     * lets the app's in (Sokuja's extension, whose streams say nothing of the site's pass). Once, before anything showed.
     */
    @Volatile private var refused: (suspend () -> Boolean)? = null
    /** The site whose file is opened that way now; kept in [relayHosts] once it shows. */
    @Volatile private var relayed: String? = null
    /** A DASH list's own address, where its server sends on to another ([led]); null where it doesn't. */
    @Volatile private var sentOn: String? = null
    /**
     * Where a DASH list is in the end; null where that is its own address. FFmpeg looks for its pieces beside the address it was
     * given, not beside the one it was sent on to (a JioTV list's channels, each sent on to Jio's server with a pass): none was found.
     */
    private suspend fun led(url: String, headers: Map<String, String>): String? = runCatching { host.load(url, headers, 1)?.first }.getOrNull()?.takeIf { it != url && it.startsWith("http") }
    /** The address last given to mpv, to open again. */
    @Volatile private var loadedUrl: String? = null
    /** The one whose list says it is all there ([load]; HLS's by its end, DASH's by its type): never taken for a channel. */
    @Volatile private var recording = 0
    private var endlessOf = 0; private var lengthFirst = 0L; private var lengthAt = 0L; private var grows: Boolean? = null
    /**
     * Whether what plays is sent as it happens, by what mpv says of it; null while that can't be told yet. mpv gives a live stream a
     * "duration" too: as far as it has loaded, growing as it plays (16 s, 40 s, 48 s…), which showed a line of time and a speed on every
     * channel (the owner's iPhone). A recording's is the same all along, and beyond what is loaded from the start. (Not by "seekable":
     * every stream is made that, "force-seekable".)
     */
    private fun endless(mine: Int, length: Long, ahead: Long, now: Long): Boolean? {
        if (endlessOf != mine) { endlessOf = mine; lengthFirst = 0; grows = null }
        // Read to its end at once (its last minute, a short one, from the cache) it had no length for 12 seconds, nor pictures on its line of time.
        if (recording == mine) return false
        if (grows == true) return true
        val format = get("file-format").orEmpty()
        if (length <= 0 || LIVE_FORMATS.none { it in format }) return false
        if (lengthFirst == 0L) { lengthFirst = length; lengthAt = now }
        val loaded = length - ahead <= 2_000; val more = length - lengthFirst
        // Taken for a recording (its pieces came slowly, or what is said to be loaded lags behind, as the owner's HBO channels), and it grew
        // all the same: from a short start, as a long recording can turn out some seconds longer at its end. Not one long file, whose
        // length is a guess in a recording too.
        if (grows == false) { if (more > 4_000 && lengthFirst < 120_000 && "mpegts" !in format) grows = true; return grows }
        if (!loaded) grows = false else if (more > 1_500) grows = true else if (now - lengthAt > 12_000) grows = false
        return grows
    }
    /** HLS, as live channels are: it has no length, as a recording always has. */
    private var liveKind = false
    /** Times a live channel was opened again; since when it has played on. */
    private var reopened = 0
    private var openedAt = 0L
    private var firstFrameMs = 0L
    private var rebuffers = 0
    private var wasStarved = false
    private var steadySince = 0L
    /**
     * A live channel that was playing, ended or broken off (its server dropped the connection, a piece cut short): opened again at its
     * edge, a little later, as a TV channel carries on, rather than the next stream or an end (a channel has only the one). Five times,
     * counted afresh once it has played on for half a minute. True when it is being opened again.
     */
    private fun carryOn(mine: Int, length: Long): Boolean {
        if (!showing || !liveKind || length > 0 || reopened >= 5) return false
        val url = loadedUrl ?: return false
        reopened++; buffering = true; steadySince = 0
        val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[reopened - 1]
        println("mpv: live, opened again ($reopened)")
        scope.launch { delay(wait); if (mine == opened) go {
            // One sent on from its own address is asked for there anew: the pass it was sent on with may be over.
            val at = sentOn?.let { led(it, askedWith) ?: it } ?: url
            if (mine == opened) { loadedUrl = at; set("start", "none"); command("loadfile", if (keeps?.asApp == true) through(at, true) else at, "replace") }
        } }
        return true
    }
    /**
     * A file whose server sends it more slowly than it plays: asked for again from where it is, on a connection of its own, as a seek
     * there asks. Google's downloads give each connection one of two speeds, about 15 MB/s or 0.4 MB/s, the slow one below a 4K film's
     * rate: a seek or a resume that drew it loaded for ever. Running short (under 10 seconds ahead) and slower than the file plays for
     * 5 seconds; 8 times, counted afresh once it has played on for half a minute. Not HLS (each piece is a connection of its own), nor
     * this device's own servers (TorrServer, the relay), whose speed is their peers' or their source's.
     */
    @Volatile private var redials = 0
    private var slowSince = 0L; private var slowOf = 0
    /** How fast it came when last found slow, and how many times in a row it was asked again and came about as fast ([redial]). */
    private var slowAt = 0L; private var sameAgain = 0
    /** Slower than it plays, asked again or not: once it has run out, it waits for [SLOW_WAIT] seconds, not mpv's one, or it stops every few seconds. */
    @Volatile private var waitsLong = false
    /** A file (not HLS) from a server elsewhere: the one mpv reads as it comes, from one connection. */
    private fun far(url: String? = loadedUrl): Boolean { val h = url?.let(::hostOf).orEmpty(); return !liveKind && url != null && url.startsWith("http") && !h.startsWith("127.") && !h.startsWith("localhost") && !h.startsWith("[::1]") }
    /**
     * Whether its server sends it from a point in it ([MpvHost.ranges]); null until known, or where it can't be. Google's downloads at
     * times send the whole file whatever is asked: mpv then reaches a later point only by reading up to it, and an earlier one not at all.
     */
    @Volatile private var jumps: Boolean? = null
    /**
     * The picture let go and asked back ([MpvCore.pictureBack]): mpv reads it again by itself, the sound playing on meanwhile, the picture
     * still until it has caught up; and FFmpeg's HLS goes on to a whole picture after that, up to a piece later, so the video jumped ahead
     * going to an iPhone's small window and again coming back (the owner). Both are sought exactly where it was instead ([HLS_BACK]). A list
     * of MP4 pieces is opened again there ([openedAgain]). Not a server that sends no parts, nor what has no length.
     */
    private fun pictureBack(at: String?) {
        if (loadedUrl == null) return
        if (pieced) { if (showing && !ended) openedAgain(at?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: positionMs); return }
        val t = at?.toDoubleOrNull() ?: return
        if (hlsBack) exactly(t) else if (jumps != false && (get("duration")?.toDoubleOrNull() ?: 0.0) > 0) command("seek", at, "absolute+exact")
    }
    /**
     * A list of MP4 pieces opened again at [ms], to the very moment. mpv (0.41) keeps each piece it has read open, at its end, and takes up
     * only the one sought back to from its start: the next one was over as it began, and the picture stood still from there with the sound
     * going on (the owner, an iPhone's small window). No seek mends that. The subtitle file put on is put on again.
     */
    private fun openedAgain(ms: Long) {
        val url = loadedUrl ?: return; val mine = opened
        positionMs = ms; seekTo = ms
        val on = wantedSub?.takeIf { w -> own.any { it.id == w && it.sid != null } }
        own.forEach { it.sid = null }
        command("loadfile", url, "replace", "-1", "start=${ms / 1000.0},hr-seek=yes")
        if (on != null) scope.launch { if (mine == opened) selectSubtitle(on) }
        // Where it was is said until mpv says where it is: 0 while it opens.
        scope.launch {
            for (n in 0 until 60) { delay(250); if (mine != opened || seekTo != ms) return@launch; if (withContext(work) { get("time-pos") } != null) break }
            if (mine == opened && seekTo == ms) seekTo = -1
        }
    }
    /**
     * Another sound, picture or subtitle track chosen while it plays: read again from [at]. A file mpv holds unseekable (a server that
     * doesn't say it sends parts, as Google's downloads) isn't read again for it by mpv itself, and the new track began only where it had
     * read up to, minutes on: the sound was gone. What it holds is let go, as it holds nothing of the new track. Not where its server
     * can't send it from there: the seek would land where it had read up to.
     */
    private fun reread(at: String?) {
        // HLS that has a length: mpv's own going back for the new track lost pieces of the picture, which showed in blocks until the
        // next whole picture (a sound changed on MovieBox's 10-second pieces). Sought exactly from there instead, from a piece before
        // ([HLS_BACK]): FFmpeg's HLS goes on to a whole picture after where it is asked, and that was up to a piece later.
        if (at != null && liveKind && loadedUrl != null && (get("duration")?.toDoubleOrNull() ?: 0.0) > 0) { exactly(at.toDoubleOrNull() ?: return); return }
        if (at == null || !far() || jumps == false || get("seeking") == "yes") return
        command("drop-buffers"); command("seek", at, "absolute+exact")
    }
    /**
     * A file that runs short is asked for again, on a new connection, where that may be faster: Google's downloads give each connection
     * one of two speeds, far apart. Asking again lets go of what is loaded, so not where it comes as fast as it plays (it was stopped every
     * 5 seconds by this itself), nor again where a new connection came as slowly: a server's limit for each person (PixelDrain's 1 MB/s
     * after 6 GB a day), which no asking changes. Near enough to what it needs, one try; far below, three.
     */
    private fun redial(mine: Int, pos: Long, dur: Long, ahead: Long, paused: Boolean, now: Long) {
        if (slowOf != mine) { slowOf = mine; slowSince = 0; slowAt = 0; sameAgain = 0 }
        // In bytes a second: what it plays at, what comes.
        val need = if (far() && jumps != false && dur > 0) (get("file-size")?.toLongOrNull() ?: 0L) * 1000 / dur else 0L
        val speed = if (need > 0) get("cache-speed")?.toLongOrNull() ?: 0L else 0L
        // Read to its end: nothing more comes, so none comes slowly. Its last 10 seconds were taken for a slow connection and asked for
        // again, the sound stopping a moment just before the end (the owner, a short drama on an iPhone).
        val all = dur > 0 && ahead >= dur - 2_000
        // A small read ahead (20 MB) holds under 10 seconds of a large film even when full, and then comes only as fast as it plays: short is
        // under half of what it holds.
        val short = if (need > 0) minOf(10_000L, (if (bufferMb > 0) bufferMb else host.buffer) * 1_048_576L * 1000 / need / 2) else 0L
        if (need <= 0 || all || paused || pos <= 0 || ahead - pos >= short || speed >= need || get("seeking") == "yes") { slowSince = 0; return }
        if (slowSince == 0L) { slowSince = now; return }
        if (now - slowSince < 5_000) return
        slowSince = 0
        if (!waitsLong) { waitsLong = true; go { if (mine == opened) set("cache-pause-wait", SLOW_WAIT) } }
        val same = slowAt > 0 && speed in slowAt * 3 / 4..slowAt * 4 / 3
        if (!same) { slowAt = speed; sameAgain = 0 }
        if (redials >= 8 || sameAgain >= (if (speed >= need * 3 / 5) 1 else 3)) return
        sameAgain++; redials++
        println("mpv: too slow (${speed / 1000} of ${need / 1000} kB/s), asked again at $pos ms ($redials)")
        go { if (mine == opened) { command("drop-buffers"); command("seek", "${pos / 1000.0}", "absolute+exact") } }
    }
    private fun toEnd() { playing = false; ended = true; if (!live) owner?.let { keeps?.rules?.ended(it) } }
    /** Nothing showed through the cache: once by its own address, its lists asked for anew. False where it was tried, or isn't kept. */
    private fun byItself(): Boolean {
        val way = straight ?: return false
        straight = null; begun = -1; println("mpv: not through the video cache"); owner?.let { o -> keeps?.forget(o) }; go { runCatching { way() } }
        return true
    }
    /** An HLS list: through the cache where the video is, which asks for it once ([VideoKeep.list]). */
    private suspend fun listed(url: String, headers: Map<String, String>, most: Int, called: String = url): Pair<String, ByteArray>? {
        val o = owner; val k = keeps
        return if (o != null && k != null && k.rules.on && unkept != opened && url.startsWith("http", true)) k.list(url, o, headers, called, most) else host.load(url, headers, most)
    }
    /**
     * What says which sounds a list of sizes' video has, in turn, where it has more than one of its own; null else. mpv begins with the first
     * and the page then picks the person's: two pieces of the first were had before that, one after another, at every start (2.5 s on an iPhone).
     * So a kept video begins with the sound it was last heard in ([VideoKeep.sound]), by its number, which is the same while its list is.
     */
    private fun soundsOf(m: Master?): String? {
        val v = m?.let { fit(it.all, if (chosenHeight > 0) chosenHeight else wanted) } ?: return null
        val its = m.others.filter { it.type == "AUDIO" && it.group == v.audio }.takeIf { it.size > 1 } ?: return null
        return "${sides.size} $pieced " + its.joinToString("|") { (attributes(it.line) - "URI").toString() }
    }
    @Volatile private var soundsHere: String? = null
    /** Begun with the sound kept: its number, until it is seen to be there. */
    @Volatile private var soundKept: String? = null
    override fun startNote(): String? = owner?.let { keeps?.told(it) }
    private fun failed(mine: Int) {
        if (!showing && byItself()) return
        if (again()) return
        val ways = listOfNotNull(asPlayer, refused); asPlayer = null; refused = null
        if (ways.isEmpty() || showing) { failure = Failure.Other; return }
        begun = -1
        go { if (ways.none { way -> runCatching { way() }.getOrDefault(false) }) scope.launch { if (mine == opened) failure = Failure.Other } }
    }
    private suspend fun load(stream: Stream, relayed: String?, address: String, headers: Map<String, String>, mine: Int) {
            single = null
            // Its sound in files of their own is asked for as it is, by the proxy set: all of it then.
            val proxied = Proxying.forUrl(address)?.url
            if (proxied != null && sides.any { it.url.startsWith("http") }) unkept = mine
            val whose = owner
            val kept = whose != null && unkept != mine && address.startsWith("http") && keeps?.rules?.on == true
            straight = if (kept) suspend { if (mine == opened) { unkept = mine; load(stream, relayed, address, headers, mine) }; true } else null
            // The cache asks as the relay would ([VideoKeep.asApp]): by the stream's own address, which it is kept under.
            val itself = kept && relayed != null && keeps?.asApp == true
            val by = if (itself) null else relayed; val at = if (itself) stream.url else address
            master = if (stream.type == "M3U8" && at.startsWith("http")) runCatching { master(at, if (by != null) emptyMap() else headers, stream.url) }.getOrNull() else null
            master?.let { m -> scope.launch { if (mine == opened) heights = m.heights.takeIf { it.size > 1 }.orEmpty() } }
            if (mine != opened) return
            val small = master?.let { m -> m.all.filter { it.height > 0 }.minByOrNull { it.height }?.let { host.resolve(m.base, it.url) } }
            val plain = if (at.startsWith("file:")) host.path(at) else at
            // Asked for as the stream itself is.
            val asked = headers
            if (stream.keys.isEmpty()) aside = MpvThumbs.Source(small ?: plain, asked.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: host.agent, asked.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: "",
                asked.filter { (k, _) -> !k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true) }.map { (k, v) -> "$k: $v" }, file = stream.type != "M3U8", list = master != null || single != null)
            val dash = stream.type == "DASH" && plain.startsWith("http")
            // Its beginning says whether it is sent as it happens: nothing of that is kept, and it goes as it is, as does what isn't a DASH list at all.
            val top = if (dash && (kept || by == null)) runCatching { host.load(plain, if (by != null) emptyMap() else headers, 64_000) }.getOrNull() else null
            if (mine != opened) return
            if (kept && top != null && top.second.decodeToString().let { "MPD" !in it || VideoRelay.dashLive(it) }) { unkept = mine; straight = null; load(stream, relayed, address, headers, mine); return }
            val led = if (!dash || by != null) null else top?.first?.takeIf { it != plain && it.startsWith("http") }
            if (top != null && top.second.decodeToString().let { "<MPD" in it && !VideoRelay.dashLive(it) }) recording = mine
            if (mine != opened) return
            dashLists = if (dash) setOfNotNull(plain, led) else emptySet()
            sentOn = plain.takeIf { led != null }
            // The proxy set, unless it is this device's or its network's (the relay, TorrServer, a server at home).
            set("http-proxy", if (kept) "" else Proxying.forUrl(plain)?.url ?: "")
            val split = master?.let { pieces(it, mine) } ?: if (master == null) piecesAlone(mine) else null
            if (mine != opened) return
            val url = split ?: (if (by == null && stream.wholeList) held(mine) else null) ?: master?.let { gather(it, mine); one(it) } ?: led ?: plain
            if (mine != opened) return
            // Its own list of pieces: a recording, not HLS as live channels are, and sought as a file is.
            pieced = split != null
            if (stream.type == "M3U8") {
                val picture = master?.let { m -> fit(m.all, if (chosenHeight > 0) chosenHeight else wanted)?.let { host.resolve(m.base, it.url) } }
                val list = if (master != null) picture?.let { master?.read?.get(it)?.second } else single?.second
                if (list != null) { if (ENDS in list) recording = mine }
                // Not read on the way here (its subtitles are in the list of sizes, [pieces]): beside what plays, which doesn't wait for it.
                else if (picture != null) scope.launch(Dispatchers.Default) { if (runCatching { listed(picture, headers.filterKeys { !it.equals("Range", true) }, 8_000_000) }.getOrNull()?.second?.decodeToString()?.contains(ENDS) == true && mine == opened) recording = mine }
            }
            if (split != null) liveKind = false
            loadedUrl = url; relaying = false; jumps = null
            listAt = if (stream.type == "M3U8" && stream.url.startsWith("http")) master?.let { m -> fit(m.all, if (chosenHeight > 0) chosenHeight else wanted)?.let { host.resolve(m.base, it.url) } } ?: stream.url else null
            hlsBack = stream.type == "M3U8" && split == null; set("hr-seek-demuxer-offset", if (hlsBack) "$HLS_BACK" else "0")
            if (far(url)) scope.launch { val r = host.ranges(url, headers); if (mine == opened) jumps = r }
            lavf = lavfOptions(stream); set("demuxer-lavf-o", lavf)
            soundsHere = if (kept) soundsOf(master) else null; soundKept = null
            if (get("aid") == "auto") soundsHere?.let { s -> whose?.let { keeps?.sound(it, s) } }?.let { soundKept = it; set("aid", it) }
            // Played or paused as asked by now, held ([ready]) or not.
            set("pause", if (going) "no" else "yes")
            // What is on the disk already (its pieces, a list put together here) has them through the cache in it.
            command("loadfile", if (kept) through(url, stream.type == "M3U8", if (url == at) stream.url else url) else url, "replace")
    }
    /** A list of sizes: mpv would read each of them before it plays one, so it is given the one. */
    private class Master(val base: String, val all: List<Variant>, val others: List<Rendition>) { val heights = all.map { it.height }.filter { it > 0 }.distinct().sortedDescending()
        /** Its lists of pieces read so far, by address: where each was had, and what it says. */
        @kotlin.concurrent.Volatile var read: Map<String, Pair<String, String>> = emptyMap()
        /** Its sounds' lists kept here ([gather]), by address: their files' names. */
        @kotlin.concurrent.Volatile var heard: Map<String, String> = emptyMap()
    }
    @Volatile private var master: Master? = null
    private suspend fun master(url: String, headers: Map<String, String>, called: String): Master? {
        val a = listed(url, headers.filterKeys { !it.equals("Range", true) }, 600_000, called) ?: return null
        val text = a.second.decodeToString()
        if (text.startsWith("#EXTM3U") && "#EXT-X-STREAM-INF" !in text) single = a.first to text
        return if (!text.startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" !in text) null else Master(a.first, variants(text), renditions(text))
    }
    /**
     * A recording's list as it was read here ([Stream.wholeList]), its key in it, for mpv to open from a file: by its address mpv reads
     * it twice more and then the key, each on a connection of its own, which from a far server took 5 to 9 s. Null where it can't be.
     */
    private suspend fun held(mine: Int): String? {
        val heads = askedWith.filterKeys { !it.equals("Range", true) }
        val (at, text) = master?.let { m ->
            val v = fit(m.all, if (chosenHeight > 0) chosenHeight else wanted) ?: return null
            if (m.others.any { it.group == v.audio || it.group == v.subs }) return null
            listed(host.resolve(m.base, v.url) ?: return null, heads, 8_000_000)?.let { (at, b) -> at to b.decodeToString() }
        } ?: single ?: return null
        val key = keyOf(text)?.let { host.resolve(at, it) }?.let { host.load(it, heads, 64)?.second }
        return heldList(text, key) { host.resolve(at, it)?.let { u -> through(u) } }?.let { host.keep("$mine-list.m3u8", it) }
    }
    /** A list of pieces with no list of sizes above it, where it was read, and where it was had from. */
    @Volatile private var single: Pair<String, String>? = null
    /**
     * A list of MP4 pieces alone (no list of sizes above it) as mpv's own list of pieces, as [pieces] does for one of a list of sizes.
     * Whole only: read in full, its end there.
     */
    private fun piecesAlone(mine: Int): String? {
        val (at, text) = single ?: return null
        if (ENDS !in text) return null
        return mp4Pieces(text) { host.resolve(at, it)?.let { u -> through(u) } }?.let { host.keep("$mine-pieces.edl", it) }
    }
    /**
     * Of a list of sizes of MP4 pieces, the one that fits as mpv's own list of pieces (one alone: [piecesAlone]) ([mp4Pieces]), each of its sounds a file of
     * its own beside it (named as the list names them, its first sound first): FFmpeg 6.0's HLS didn't come out of a seek in those
     * (cinezo.st's: Continue watching stayed on its circle, and so did a moment chosen). Not where its subtitles are only in the
     * list (none of the source's own given), as they would be lost. Null where it can't be, and it is opened as HLS.
     */
    private suspend fun pieces(m: Master, mine: Int): String? {
        val v = fit(m.all, if (chosenHeight > 0) chosenHeight else wanted) ?: return null
        if (own.isEmpty() && m.others.any { it.type == "SUBTITLES" && it.group == v.subs }) return null
        val picture = host.resolve(m.base, v.url) ?: return null
        val sounds = m.others.filter { it.type == "AUDIO" && it.group == v.audio }.sortedByDescending { it.default }.take(16)
        val heads = askedWith.filterKeys { !it.equals("Range", true) }
        val all = listOf(picture) + sounds.map { host.resolve(m.base, it.url) ?: return null }
        val lists = coroutineScope { all.map { u -> async { m.read[u] ?: runCatching { listed(u, heads, 8_000_000) }.getOrNull()?.let { (at, b) -> at to b.decodeToString() } } }.awaitAll() }
        m.read = m.read + all.zip(lists).mapNotNull { (u, l) -> l?.let { u to it } }
        val made = lists.map { l -> l?.let { (at, text) -> mp4Pieces(text) { host.resolve(at, it)?.let { u -> through(u) } } } }
        if (made.any { it == null } || mine != opened) return null
        val files = sounds.mapIndexed { i, r -> AudioFile(attributes(r.line)["NAME"]?.takeIf { it.isNotBlank() } ?: language(r.language).orEmpty(), host.keep("$mine-sound$i.edl", made[i + 1]!!)) }
        sides = ownSounds + files
        command("change-list", "audio-files", "clr", "")
        sides.forEach { command("change-list", "audio-files", "append", it.url) }
        return host.keep("$mine-${v.height}.edl", made[0]!!)
    }
    /**
     * The sounds beside [m]'s picture fetched all at once, each one's list and first piece, and kept here for the list mpv is given
     * ([one]). FFmpeg opens every sound before the first picture, one after another, each on two connections of its own: NetMirror's six
     * languages took 6 s where one takes 2. Only a recording's plain pieces; one that doesn't come in time is read by its address, as
     * all were. mpv has every sound to choose from either way.
     */
    private suspend fun gather(m: Master, mine: Int) {
        val v = fit(m.all, if (chosenHeight > 0) chosenHeight else wanted) ?: return
        val sounds = m.others.filter { it.type == "AUDIO" && it.group == v.audio }.mapNotNull { host.resolve(m.base, it.url) }.distinct()
        if (sounds.size < MANY_SOUNDS || sounds.all { it in m.heard }) return
        val heads = askedWith.filterKeys { !it.equals("Range", true) }
        // Beside this one, not within it: a request under way isn't stopped by a time limit, and would be waited for.
        val asked = sounds.mapIndexed { i, u -> scope.async(Dispatchers.Default) { if (u in m.heard) null else runCatching {
            val (at, text) = m.read[u] ?: listed(u, heads, 8_000_000)?.let { (at, b) -> at to b.decodeToString() } ?: return@runCatching null
            // A locked piece, or one that is part of a file or needs another before it, is left to FFmpeg.
            if (Regex("#EXT-X-KEY:(?!.*METHOD=NONE)").containsMatchIn(text) || "#EXT-X-BYTERANGE" in text || "#EXT-X-MAP" in text) return@runCatching null
            val list = heldList(text, null) { host.resolve(at, it)?.let { p -> through(p) } }?.lines() ?: return@runCatching null
            val first = list.indexOfFirst { it.isNotEmpty() && !it.startsWith("#") }.takeIf { it >= 0 } ?: return@runCatching null
            val most = 4_000_000
            val piece = host.load(list[first], heads, most)?.second?.takeIf { it.isNotEmpty() && it.size < most }?.let { host.keep("$mine-heard$i.ts", it) }
            // Named beside the list, not by its path: a path of Windows' isn't an address.
            val name = "$mine-heard$i.m3u8"
            host.keep(name, list.mapIndexed { n, l -> if (n == first && piece != null) "$mine-heard$i.ts" else l }.joinToString("\n"))
            u to name
        }.getOrNull() } }
        withTimeoutOrNull(GATHER_MS) { asked.joinAll() }
        m.heard = m.heard + asked.mapNotNull { a -> a.takeIf { it.isCompleted && !it.isCancelled }?.await() }
    }
    private fun one(m: Master): String? = one(m, fit(m.all, if (chosenHeight > 0) chosenHeight else wanted) ?: return null, "$opened-$chosenHeight.m3u8")
    private fun one(m: Master, v: Variant, name: String): String? {
        val url = host.resolve(m.base, v.url) ?: return null
        val with = m.others.filter { it.type == "AUDIO" && it.group == v.audio || it.type == "SUBTITLES" && it.group == v.subs }
        if (with.isEmpty()) return url
        val lines = with.mapNotNull { x -> host.resolve(m.base, x.url)?.let { m.heard[it] ?: through(it, true) }?.let { u -> x.line.replace(Regex("URI=\"[^\"]*\""), "URI=\"" + Regex.escapeReplacement(u) + "\"") } }
        return host.keep(name, "#EXTM3U\n" + lines.joinToString("") { "$it\n" } + v.line + "\n" + through(url, true) + "\n")
    }
    override fun addSubtitle(s: Subtitle, on: Boolean): Boolean {
        if (mpv == null || over) return false
        val o = Own("s${own.size}", s, subtitleHeaders(s.headers, askedWith, emptyList()))
        own = own + o
        // Not put on, it is only listed, and fetched should it be picked.
        if (on) selectSubtitle(o.id) else go { readTracks() }
        return true
    }
    /** The subtitle last picked: one fetched or added later than another picked after it is added, not put on. */
    @Volatile private var wantedSub: String? = null
    override fun selectSubtitle(id: String?) {
        wantedSub = id
        val mine = opened
        val o = own.firstOrNull { it.id == id }
        // The file's own (not one added): read again from here, or it would show only from where mpv had read up to.
        if (o == null || o.sid != null) { go { val at = if (o == null && id != null) get("time-pos") else null; set("sid", o?.sid ?: id?.removePrefix("m") ?: "no"); reread(at); readTracks() }; return }
        // Fetched only now, with whichever headers its server takes.
        scope.launch {
            val by = relay(o.subtitle.url, requestHeaders(o.asks.firstOrNull().orEmpty(), emptyMap(), host.agent), from, false)
            val file = withContext(Dispatchers.Default) { runCatching { read(o, by) }.getOrNull() }
            if (mine != opened) return@launch
            if (file == null) { deadSubtitles = deadSubtitles + o.id; return@launch }
            go {
                // Its track found by its file: the one shown can still be the one before ("no" for none) as mpv answers, and a
                // file taken for "no" was turned off each time it was picked.
                fun found() = tracks().lastOrNull { it.str("type") == "sub" && it.str("external") == "true" && it.str("external-filename").let { f -> f == file || f?.let(host::path) == file } }?.str("id")
                var sid = found()
                // While the video is still opening mpv has no tracks and takes none: added once it has (up to 15 s).
                for (n in 0 until 100) {
                    if (sid != null || mine != opened) break
                    if (tracks().isEmpty()) { kotlinx.coroutines.delay(150); continue }
                    command("sub-add", file, if (wantedSub == o.id) "select" else "auto", o.subtitle.lang)
                    for (k in 0 until 10) { sid = found(); if (sid != null) break; kotlinx.coroutines.delay(100) }
                    break
                }
                if (mine != opened) return@go
                o.sid = sid
                if (sid != null) { if (wantedSub == o.id && get("sid") != sid) set("sid", sid); scope.launch { if (mine == opened && o.id in deadSubtitles) deadSubtitles = deadSubtitles - o.id } }
                else scope.launch { if (mine == opened) deadSubtitles = deadSubtitles + o.id }
                readTracks()
            }
        }
    }
    private suspend fun read(o: Own, by: String?): String? {
        val bytes = if (o.subtitle.url.startsWith("file:")) host.local(o.subtitle.url) else o.asks.firstNotNullOfOrNull { way -> host.load(by ?: o.subtitle.url, requestHeaders(way, emptyMap(), host.agent), Int.MAX_VALUE)?.second }
        val text = host.text(bytes ?: return null, looks.encoding)
        val kind = subtitleKind(text) ?: o.subtitle.kind ?: o.subtitle.url.substringBefore('?').substringAfterLast('.', "srt").takeIf { it.length in 2..4 } ?: "srt"
        o.text = text
        return host.keep("$opened-${o.id}.${if (kind == "ssa") "ass" else kind}", text)
    }
    override fun selectAudio(id: String) = go {
        soundAsked = id; soundKept = null
        soundsHere?.let { s -> owner?.let { keeps?.sound(it, s, id) } }
        if (soundless) { soundOf = id; return@go }
        // Muted by its track: chosen, and heard once unmuted ([mute]); its sound isn't put on now.
        if (offByTrack) { readTracks(); return@go }
        val at = get("time-pos"); set("aid", id); reread(at); readTracks()
    }
    override fun selectHeight(height: Int) {
        chosenHeight = height
        val m = master
        if (m != null) {
            val at = positionMs; val on = own.firstOrNull { it.sid != null && it.sid == get("sid") }; val paused = !going
            own.forEach { it.sid = null }; opened++; begun = -1; val mine = opened
            go { set("start", "${at / 1000.0}"); if (mine == opened) command("loadfile", pieces(m, mine)?.also { loadedUrl = it } ?: run { gather(m, mine); one(m) }?.let { through(it, true) } ?: return@go, "replace"); if (paused) set("pause", "yes") }
            if (on != null) scope.launch { delay(1200); if (mine == opened) selectSubtitle(on.id) }
            return
        }
        go { val at = get("time-pos"); if (height == 0 && wanted == 0) tracks().filter { it.str("type") == "video" }.maxByOrNull { it.str("demux-h")?.toIntOrNull() ?: 0 }?.let(::take) else pickSize(); reread(at); readTracks() }
    }
    override fun changeSpeed(to: Float) { speed = to; go { set("speed", "$to") } }
    override fun delaySubtitles(ms: Long) = go { set("sub-delay", "${ms / 1000.0}") }
    override var soundDelayMs = 0L; private set
    /** A delay the person's own mpv.conf sets, which the dial's is added to. */
    private var ownDelay: Double? = null
    override fun delaySound(ms: Long) { soundDelayMs = ms; go { val own = ownDelay ?: (get("audio-delay")?.toDoubleOrNull() ?: 0.0).also { ownDelay = it }; set("audio-delay", "${own + ms / 1000.0}") } }
    override val delaysSound get() = true
    /** The font file subtitles are lettered in ([Player.subFont]): its folder is libass's, and its family the one asked for. */
    @Volatile private var font: SubFont? = null
    /** The folder libass was given: each time it is given one, it is set up again and reads every font there, so only when it changes. */
    private var fontsDir: String? = null
    override fun subFont(f: SubFont?) { font = f }
    /** Anime4K's shaders ([Player.upscale]), drawn before the look. */
    var upscaling by mutableStateOf<List<String>>(emptyList()); private set
    override fun upscale(shaders: List<String>) { if (shaders != upscaling) { upscaling = shaders; drawOver() } }
    @kotlin.concurrent.Volatile private var upscaleStrength = 1f
    override fun upscaleBy(strength: Float) { if (strength != upscaleStrength) { upscaleStrength = strength; if (upscaling.isNotEmpty()) drawSoon() } }
    /** Before and after side by side ([Player.compare]): read by [MpvPicture] as it draws a look alone, written into mpv's shaders otherwise. */
    var compared by mutableStateOf<Compare?>(null); private set
    override fun compare(at: Compare?) { if (at != compared) { compared = at; if (mpv?.looksAlone != false || upscaling.isNotEmpty()) drawSoon() } }
    /**
     * A line or a dial moved with a finger comes many times a second, each a shader mpv makes anew: the last is given, no more than
     * [DRAW_EVERY_MS] apart and never before mpv has taken the one before (they queued up, and the picture came seconds behind).
     */
    private var soon: Job? = null; private var stale = false
    private fun drawSoon() {
        stale = true
        if (soon?.isActive == true) return
        soon = scope.launch { while (stale && !over) { stale = false; delay(if (mpv?.dials == true) 16 else DRAW_EVERY_MS); drawOver().join() } }
    }
    /** The shaders mpv was last given, where only their dials change ([MpvCore.dials]). */
    private var given: List<String>? = null; private var nudge = false
    private fun drawOver(): Job {
        val e = looks.effects; val up = upscaling; val c = compared
        // The two shaders that mix are quick to make; Anime4K's own are kept by mpv, as they are the same words each time.
        return going { mpv?.let { m ->
            val video = c?.video ?: -1f; val shown = c?.shown ?: -1f; val live = m.dials
            if (live) m.dial(LiveDials.of(e, shown, upscaleStrength, video))
            val all = if (up.isEmpty() && !m.looksAlone && ownFiles == null) emptyList() else ownFiles?.shaders.orEmpty() + Anime4K.mixed(up, upscaleStrength, video, live) + listOfNotNull(if (e.none) null else EffectShader.mpv(e, shown, live))
            if (!live || all != given) { given = all; m.shaders(all) }
            // Held still, mpv keeps the picture it drew, whatever the dials are.
            else if (!playing) { nudge = !nudge; m.shaders(nudged(all, nudge)) }
        } }
    }
    /**
     * What [look] last gave mpv, so it is given only what changed: every setting saved (a speed chosen is saved, to start the next video at)
     * gave mpv all its subtitle and picture settings again, and on a computer the video stuttered a moment as the speed changed.
     */
    private val told = HashMap<String, String>()
    /** What the person's mpv.conf sets is theirs: Settings' own isn't put over it. */
    private fun tell(name: String, value: String): Boolean = if (ownFiles != null && mpvName(name) in ownFiles.names) false else (told.put(name, value) != value).also { if (it) set(name, value) }
    // Only here, where all it draws with is set.
    init { if (ownFiles != null && mpv != null) { OwnMpvNow.players += this; mpv.chipAlways(); drawOver() } }
    override fun tune(e: VideoEffects) { val changed = e.drawn != looks.effects.drawn; looks = looks.copy(effects = e); if (changed) drawSoon() }
    override val canUpscale get() = mpv?.shades ?: false
    /** Of [framesDrawn]: where mpv is in the video, in pictures, less those it left out. A jump along it isn't steady playing, and begins the count again ([Struggle]). */
    @kotlin.concurrent.Volatile private var counted = 0 to 0
    override val ownBars get() = !host.drawn
    override suspend fun glance(): IntArray? = if (!showing) null else frame?.glance(ratio) ?: mpv?.glance()
    override fun framesDrawn() = if (mpv?.tellsLate == true) counted else null
    override fun look(prefs: Prefs) {
        val effects = prefs.effects.drawn != looks.effects.drawn
        looks = prefs
        val font = font
        if (effects) drawSoon()
        fun colour(argb: Int) = "#" + argb.toUInt().toString(16).padStart(8, '0')
        go {
            loud()
            if (host.surroundChoice) tell("audio-channels", if (prefs.surround) "auto-safe" else "stereo")
            if (font != null && font.dir != fontsDir) { fontsDir = font.dir; set("sub-fonts-dir", font.dir) }
            tell("sub-font", font?.family ?: when (prefs.font) { Letters.Serif -> "Georgia"; Letters.Mono -> "Courier New"; else -> host.plain })
            tell("sub-font-size", "${40 * prefs.size / 100}"); tell("sub-bold", if (prefs.bold) "yes" else "no"); tell("sub-color", colour(prefs.textArgb)); tell("sub-pos", "${(103 - prefs.raise).coerceIn(0, 100)}"); tell("sub-scale", "1")
            tell("sub-filter-sdh", if (prefs.subtitles.noSounds) "yes" else "no")
            tell("sub-border-size", if (prefs.edge == Edge.Outline) "${2.6f * prefs.outline / 100}" else "0"); tell("sub-border-color", colour(prefs.edgeArgb))
            tell("sub-shadow-offset", if (prefs.edge == Edge.Shadow) "2" else "0")
            // mpv 0.36 (Linux) boxes when the back colour is seen; from 0.40 (Mac's, iPhone's, Windows') only by its border style, and its shadow colour is the back colour (set last there).
            val box = prefs.boxSolid > 0
            tell("sub-border-style", if (box) "background-box" else "outline-and-shadow")
            // On mpv 0.40 the two are one: the back colour given again, so is the shadow's.
            if (tell("sub-back-color", if (box) colour(prefs.boxArgb) else "#00000000")) told.remove("sub-shadow-color")
            if (!box) tell("sub-shadow-color", if (prefs.edgeRgb < 0 && prefs.edgeSolid == 100) "#E6000000" else colour(prefs.edgeArgb))
            fitted()
        }
    }
    /** The picture's fit ([fitHere]) and how wide the subtitles go: told again as the video's shape or the window's changes. */
    private fun fitted() {
        val fit = fitHere(looks.fit, ratio, width.toFloat() / tall)
        tell("keepaspect", if (fit.stretches) "no" else "yes"); tell("panscan", if (fit == Fit.Zoom) "1" else "0")
        tell("sub-margin-x", "${subtitleMargin(looks.subtitles.width, width, tall)}")
    }
    /** mpv's volume is by ear: its cube is the loudness asked for. */
    fun loud() = set("volume", "${100 * kotlin.math.cbrt(looks.volume / 100.0 * sound())}")
    /** What plays is HLS as FFmpeg reads it, an exact seek in it begun [HLS_BACK] before ([load]). */
    @Volatile private var hlsBack = false
    /** Sought to the very [at], in seconds: in HLS read from before it, but never from before the video's start ([hlsBackAt]). */
    private fun exactly(at: Double) {
        if (hlsBack && at < HLS_FIRST) { command("seek", "$HLS_FIRST", "absolute+keyframes"); return }
        if (hlsBack) set("hr-seek-demuxer-offset", "${hlsBackAt(at)}")
        command("seek", "$at", "absolute+exact")
    }
    @Volatile private var seekTo = -1L
    override fun seekExactly(ms: Long) { positionMs = ms; seekTo = ms; go { exactly(ms / 1000.0) }; scope.launch { delay(600); if (seekTo == ms) seekTo = -1 } }
    // Told to play or pause: what mpv said of it before that was done is let go ([said]), as it would undo it on the screen
    // (a title swiped away from, its pause then taken back by a word from before it, was swiped back to and stayed paused).
    override fun toggle() { if (going) pause() else play() }
    override fun pause() { going = false; bidden++; go { set("pause", "yes"); said++ } }
    /** Plays; one readied ([ready]) is readied no more: opened again (a server that wants a player's name), it plays. */
    override fun play() { onPlay(); going = true; holding = false; bidden++; go { set("pause", "no"); said++ } }
    override fun seekTo(ms: Long) {
        positionMs = ms; seekTo = ms
        // Its sound in files of its own beside a list of pieces ([pieces]): sought exactly, or the picture came back from the start of
        // its piece (up to 6 s before) and the sound only where it was asked for, the picture going on without it until then.
        go { if (pieced || hlsBack && ms < HLS_FIRST * 1000) exactly(ms / 1000.0) else command("seek", "${ms / 1000.0}", "absolute+keyframes") }
        scope.launch { delay(600); if (seekTo == ms) seekTo = -1 }
    }
    /** A bookmark's picture: the frame as decoded (no subtitles), mpv's own screenshot. */
    override suspend fun frame(path: String): Boolean {
        if (mpv == null || !showing) return false
        return kotlinx.coroutines.withContext(work) { set("screenshot-format", "jpg"); set("screenshot-jpeg-quality", "85"); command("screenshot-to-file", path, "video") >= 0 }
    }
    override suspend fun facts(): Facts? {
        if (mpv == null) return null
        val first = firstFrameMs; val waits = rebuffers
        return kotlinx.coroutines.withContext(work) {
            fun num(name: String) = get(name)?.toDoubleOrNull() ?: 0.0
            val hw = get("hwdec-current")?.takeIf { it.isNotBlank() && it != "no" }
            val video = runCatching { Json.parseToJsonElement(get("current-tracks/video") ?: "{}").jsonObject }.getOrNull()
            val dv = video?.str("dolby-vision-profile")?.toIntOrNull()
            val hdr = when {
                dv != null -> "Dolby Vision $dv"
                get("video-params/gamma") == "pq" -> "HDR10"
                get("video-params/gamma") == "hlg" -> "HLG"
                else -> null
            }
            fun codec(name: String?) = name?.substringBefore(' ')?.let { c -> when (c.lowercase()) { "h264" -> "H.264"; "hevc" -> "HEVC"; "av1" -> "AV1"; "vp9" -> "VP9"; "aac" -> "AAC"; "ac3" -> "AC-3"; "eac3" -> "E-AC-3"; "truehd" -> "TrueHD"; "dts" -> "DTS"; "opus" -> "Opus"; "mp3" -> "MP3"; "flac" -> "FLAC"; else -> c } }
            Facts(
                "mpv", hw ?: "software", hw == null,
                codec(get("video-format") ?: video?.str("codec")), num("video-params/w").toInt(), num("video-params/h").toInt(), num("video-bitrate").toLong(),
                (num("container-fps").takeIf { it > 0 } ?: num("estimated-vf-fps")).toFloat(), hdr,
                codec(get("audio-codec-name")), num("audio-params/channel-count").toInt(), num("audio-params/samplerate").toInt(),
                null, first, waits,
            )
        }
    }

    /** The headers the stream was asked for with. */
    @Volatile private var askedWith: Map<String, String> = emptyMap()
    override suspend fun subtitleFile(): String? {
        val sid = withContext(work) { get("sid") } ?: return null
        return own.firstOrNull { it.sid != null && it.sid == sid }?.text
    }
    /**
     * A second mpv, quiet, reads the sound alone from [fromMs] to [toMs] as fast as it comes (untimed), as raw samples into a file
     * (16 kHz, one channel), which is heard as it grows. Of a list of sizes, the smallest, with the same sound.
     */
    override suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear): Boolean {
        val make = previewCore ?: return false
        val mine = opened
        val m = master
        val url = ((m?.all?.filter { it.height > 0 }?.minByOrNull { it.height }?.let { one(m, it, "$mine-sound.m3u8") }) ?: loadedUrl)?.let { through(it, liveKind, if (it == from) from else it) } ?: return false
        val headers = askedWith; val audio = sides
        val aid = withContext(work) { get("aid") }?.takeIf { it != "no" } ?: "auto"
        val core = withContext(Dispatchers.Default) { make() } ?: return false
        return hearWith(core, host, "$mine-sound.pcm", url, headers, fromMs, toMs, ear, aid, audio.map { it.url }, lavf) { mine == opened && !over }
    }
    private class Flags { @Volatile var done = false; @Volatile var stop = false }
    private class Read { @Volatile var cues: List<Cue> = emptyList(); @Volatile var failed = false }
    private companion object {
        /** Subtitles that are pictures (Blu-ray's, DVD's, DVB's): no words to read. */
        val PICTURES = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub", "dvb_teletext")
    }

    override suspend fun readsInside(): Boolean = previewCore != null && withContext(work) {
        val sid = get("sid") ?: return@withContext false
        val t = tracks().firstOrNull { it.str("type") == "sub" && it.str("id") == sid } ?: return@withContext false
        t.str("external") != "true" && t.str("codec") !in PICTURES
    }

    override suspend fun readAhead(fromMs: Long, toMs: Long): List<Cue>? {
        val make = previewCore ?: return null
        val mine = opened
        val m = master
        // The smallest of a list of sizes, with the same subtitles.
        val url = ((m?.all?.filter { it.height > 0 }?.minByOrNull { it.height }?.let { one(m, it, "$mine-words.m3u8") }) ?: loadedUrl)?.let { through(it, liveKind, if (it == from) from else it) } ?: return null
        val headers = askedWith; val audio = sides
        val sid = withContext(work) { get("sid") }?.takeIf { it != "no" } ?: return null
        val core = withContext(Dispatchers.Default) { make() } ?: return null
        fun opt(k: String, v: String) = core.option(k, v)
        // No picture and a sound that isn't heard, sixteen times as fast: its subtitle's words as each comes. Faster, mpv shows
        // some lines for less than it looks (at 40 times, one in four went by unseen); as fast as it reads, none.
        listOf("config" to "no", "terminal" to "no", "msg-level" to "all=no", "vid" to "no", "video" to "no", "vo" to "null", "sub-auto" to "no", "audio-file-auto" to "no",
            "ytdl" to "no", "load-scripts" to "no", "input-default-bindings" to "no", "osc" to "no", "idle" to "yes", "keep-open" to "no", "audio-display" to "no",
            "ao" to "null", "speed" to "16", "demuxer-max-bytes" to "32MiB", "demuxer-readahead-secs" to "20",
            "hr-seek" to "yes", "cache" to "yes", "network-timeout" to "15", "force-seekable" to "yes", "demuxer-lavf-o" to lavf, "stream-lavf-o" to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5",
            "user-agent" to (headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: host.agent),
            "referrer" to (headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: ""),
            "http-proxy" to (Proxying.forUrl(url)?.url ?: "")).forEach { (k, v) -> opt(k, v) }
        core.startSound()
        val flags = Flags()
        // Given over once the reading ends: read here only after.
        val read = Read()
        val reading = inThread("subtitles") {
            runCatching {
                headers.forEach { (k, v) -> if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true)) core.command("change-list", "http-header-fields", "append", "$k: $v") }
                audio.forEach { core.command("change-list", "audio-files", "append", it.url) }
                core.observe("sub-text")
                core.set("sid", sid); core.set("start", "${fromMs / 1000.0}"); core.set("end", "${toMs / 1000.0 + 1}")
                core.command("loadfile", if (url.startsWith("file:")) host.path(url) else url, "replace")
                // A server that lets one connection play at a time gives this one nothing: given up on after eight seconds still.
                var moved = host.now(); var where: String? = null
                val got = ArrayList<Cue>()
                var last: Cue? = null
                while (!flags.stop) {
                    val e = core.wait(.25)
                    val now = core.get("time-pos")
                    if (now != where) { where = now; moved = host.now() } else if (host.now() - moved > (if (where == null) 15_000 else 8000)) { println("read ahead: no further than ${now} s"); read.failed = true; break }
                    if (e.id == 1) break
                    if (e.id == 7) { read.failed = e.reason == 4 && got.isEmpty(); break }
                    if (e.id != 22 || e.name != "sub-text") continue
                    val text = e.value?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val from = core.get("sub-start")?.toDoubleOrNull() ?: continue
                    val to = core.get("sub-end")?.toDoubleOrNull() ?: (from + 3)
                    val c = Cue((from * 1000).toLong(), (to * 1000).toLong(), text)
                    if (c != last && c.fromMs < toMs) { got += c; last = c }
                }
                read.cues = got
            }.onFailure { read.failed = true }
            flags.done = true
            core.end()
        }
        try {
            while (!flags.done && mine == opened && !over) delay(150)
        } finally {
            flags.stop = true
            withContext(NonCancellable + Dispatchers.Default) { reading.join(3000) }
        }
        return if (read.failed || mine != opened) null else read.cues
    }

    override fun hideSubtitles(hidden: Boolean) = go { set("sub-visibility", if (hidden) "no" else "yes") }

    /** Subtitles inside the stream that are pictures, by their tracks' ids: not Subtitle 2, which the app draws from their words. */
    @Volatile private var pictureSubs = emptySet<String>()
    // mpv keeps a second track on (secondary-sid), unshown: its words read and drawn by the app under the first.
    override fun canBeSecond(t: Track) = t.id.startsWith("m") && !t.maybe && t.id !in pictureSubs
    override fun selectSecond(id: String?) = go { set("secondary-sid", id?.removePrefix("m") ?: "no"); set("secondary-sub-visibility", "no") }
    override suspend fun secondLine(): Cue? = withContext(work) {
        val text = get("secondary-sub-text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext null
        val from = get("secondary-sub-start")?.toDoubleOrNull() ?: 0.0
        Cue((from * 1000).toLong(), ((get("secondary-sub-end")?.toDoubleOrNull() ?: (from + 3)) * 1000).toLong(), text)
    }

    // Hidden or not, mpv says the line on and its times.
    override suspend fun shownLine(): Cue? = withContext(work) {
        val text = get("sub-text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext null
        val from = get("sub-start")?.toDoubleOrNull() ?: return@withContext null
        Cue((from * 1000).toLong(), ((get("sub-end")?.toDoubleOrNull() ?: (from + 3)) * 1000).toLong(), text)
    }

    override fun release() {
        if (ownFiles != null) OwnMpvNow.players -= this
        if (over) return
        ownedBy(null)
        over = true
        mpv?.wakeup()
        wake.wake()
        if (drawing == null) mpv?.let { m -> inThread("mpv") { listening?.join(3000); m.end() } }
        frame?.let(::dropImage); frame = null
        thumbs?.end(); thumbs = null
        scope.cancel()
    }
}

/** mpv's room for what was played: about a megabyte a second ([MpvVideo.behindSecs]). */
internal fun behindBytes(secs: Int, usual: Int = 48) = when { secs < 0 -> "0"; secs == 0 -> "${usual}MiB"; else -> "${secs}MiB" }

/**
 * mpv's sub-margin-x for subtitles [width] hundredths of a window [w] by [h] pixels across ([SubtitleLook.width]): its margins are in a 720 high window's
 * pixels, so a wide window's whole width is more than 720. Its own 25 at least; lines longer than what is between wrap.
 */
internal fun subtitleMargin(width: Int, w: Int, h: Int): Int = (720.0 * w / h.coerceAtLeast(1) * (100 - width.coerceIn(40, 100)) / 200).toInt().coerceIn(25, 2000)

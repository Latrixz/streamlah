package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.*
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * Pictures of other moments, made as thumbfast makes them for mpv's own line of time: a second mpv, small, silent and
 * paused, that reads as little as it can, decodes roughly and goes to the nearest whole picture.
 */
class MpvThumbs(private val mpv: MpvCore) {
    /** What it is to open: the address and how it is asked for. */
    data class Source(val url: String, val agent: String, val referrer: String, val fields: List<String>)

    /**
     * Those made so far, by the moment each shows: one gone back to is there at once. Kept on the window's thread.
     * At most [MOST]; those furthest from where one looks go first.
     */
    private val made = mutableMapOf<Long, ImageBitmap>()
    private var count by mutableIntStateOf(0)
    /** Their moments, for the thread that seeks. */
    @Volatile private var have = emptyList<Long>()
    private var looking by mutableLongStateOf(-1L)
    /** How far a picture may be from the moment looked at and still be its picture. */
    var near = 10_000L
    private fun nearest(): Pair<Long, ImageBitmap>? {
        count; val m = looking
        if (m < 0) return null
        return made.minByOrNull { abs(it.key - m) }?.toPair()
    }
    /** The one made nearest to the moment looked at last; null before any. */
    val picture: ImageBitmap? get() = nearest()?.second
    val pictureMs: Long get() = nearest()?.first ?: -1L
    /** [picture] is of that moment, not only the nearest there is yet. */
    val exact: Boolean get() = nearest()?.let { abs(it.first - looking) <= near } == true
    var source: Source? = null; private set

    private val scope = MainScope()
    @Volatile private var over = false
    private val wake = Signal()
    @Volatile private var width = 320
    @Volatile private var tall = 180
    @Volatile private var wanted = -1L
    @Volatile private var asked = -1L
    @Volatile private var loaded = false
    @Volatile private var opened = 0
    @Volatile private var queued = false
    /** A seek not yet shown: the next waits for it, as one asked over it would stop it before anything is made. */
    @Volatile private var busy = false
    @Volatile private var seeks = 0
    /**
     * mpv has come to the moment asked (its playback-restart): what it draws from here is that moment's. Until then it says it is
     * there already while it still draws the picture before, or none: kept, that was another moment's picture, or a black one.
     */
    @Volatile private var there = false
    private var drawing: Running? = null
    private var listening: Running? = null
    @OptIn(ExperimentalCoroutinesApi::class) private val work = Dispatchers.Default.limitedParallelism(1)

    init {
        fun opt(k: String, v: String) { mpv.option(k, v) }
        opt("config", "no"); opt("terminal", "no"); opt("msg-level", "all=no"); opt("vo", "libmpv"); opt("ao", "null"); opt("osc", "no"); opt("input-default-bindings", "no"); opt("ytdl", "no"); opt("load-scripts", "no"); opt("osd-level", "0")
        opt("idle", "yes"); opt("pause", "yes"); opt("keep-open", "always"); opt("audio", "no"); opt("sid", "no"); opt("sub-auto", "no"); opt("audio-file-auto", "no")
        // As thumbfast has it: nothing read ahead, the nearest whole picture and no finer, decoded roughly.
        opt("hr-seek", "no"); opt("demuxer-readahead-secs", "0"); opt("demuxer-max-bytes", "128KiB"); opt("demuxer-max-back-bytes", "0"); opt("cache", "no")
        opt("hwdec", "no"); opt("vd-lavc-skiploopfilter", "all"); opt("vd-lavc-fast", "yes"); opt("vd-lavc-threads", "2"); opt("sws-scaler", "fast-bilinear")
        opt("network-timeout", "15"); opt("force-seekable", "yes")
        opt("demuxer-lavf-o", LAVF_OPTIONS)
        opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
        if (mpv.start { wake.wake() }) drawing = inThread("previews", ::draw)
        listening = inThread("previews-mpv", ::listen)
    }

    private fun go(f: () -> Unit) { scope.launch(work) { if (!over) runCatching { f() } } }

    /** The picture's shape: its width for each of its height. */
    fun shape(ratio: Float) {
        val r = if (ratio > 0f) ratio.coerceIn(.3f, 4f) else 16f / 9f
        val w = if (r >= 1f) 320 else (240 * r).toInt()
        val h = (w / r).toInt()
        width = w / 2 * 2; tall = h.coerceAtLeast(2) / 2 * 2
    }

    /** Another stream, begun at the moment [ms]: what was made of the one before is let go. No seek until its first picture is made. */
    fun open(s: Source, ms: Long) {
        wanted = ms
        source = s; loaded = false; opened++; asked = wanted; busy = true; there = false; missed = -1; ahead = emptyList()
        made.clear(); have = emptyList(); count++
        val at = wanted
        go {
            mpv.set("user-agent", s.agent); mpv.set("referrer", s.referrer)
            mpv.command("change-list", "http-header-fields", "clr", "")
            s.fields.forEach { mpv.command("change-list", "http-header-fields", "append", it) }
            mpv.set("start", if (at > 0) "${at / 1000.0}" else "none")
            mpv.set("http-proxy", Proxying.forUrl(s.url)?.url ?: "")
            mpv.command("loadfile", s.url, "replace")
        }
    }

    /** Nothing more is shown of what is open; it stays open for the next time. */
    fun forget() { looking = -1 }

    fun want(ms: Long) {
        wanted = ms; looking = ms
        if (queued) return
        queued = true
        go { queued = false; seek() }
    }
    /**
     * To the one wanted last, once there is something to go in and the seek before it has been shown. In turn with the
     * rest: one asked for as it opened isn't lost. Not where a picture near enough is made already.
     */
    private fun seek() {
        if (!loaded || busy) return
        val w = wanted
        // The one looked at first; with that made, one of those to have ready.
        val m = if (w >= 0 && w != asked && !made(w)) w else {
            val a = ahead.dropWhile { made(it) }; ahead = a
            val n = a.firstOrNull() ?: return
            if (!spare()) return
            ahead = a.drop(1); n
        }
        asked = m; busy = true; there = false; val mine = ++seeks
        mpv.command("seek", "${m / 1000.0}", "absolute+keyframes")
        // One that never comes back doesn't hold up the rest.
        scope.launch(work) { delay(8000); if (busy && seeks == mine) { busy = false; seek() } }
    }

    private fun made(ms: Long) = have.any { abs(it - ms) <= near }

    /** Moments to have pictures of before they are asked for, in turn, while there is [spare] to read them with. */
    @Volatile private var ahead = emptyList<Long>()
    @Volatile private var spare: () -> Boolean = { true }
    fun ahead(moments: List<Long>, spare: () -> Boolean) { this.spare = spare; ahead = moments; go(::seek) }

    private fun listen() {
        while (!over) {
            val e = mpv.wait(.25)
            if (over) break
            when (e.id) {
                1 -> break
                25 -> mpv.goOn(e.hook)
                // The next seek waits until this one's picture is made ([draw]).
                21 -> { loaded = true; there = true; wake.wake() }
            }
        }
    }

    private fun draw() {
        while (!over) {
            wake.await()
            if (over) break
            val fresh = mpv.fresh(); val keep = there
            if (!fresh && !keep) continue
            val mine = opened; val seek = seeks
            // Drawn even where it isn't kept: mpv waits for each of its pictures to be taken before it goes on.
            val image = mpv.picture(width, tall)
            if (!keep) { image?.let(::dropImage); continue }
            there = false
            // Past the last picture there is none, only black.
            if (image == null || mpv.get("eof-reached") == "yes") { image?.let(::dropImage); next(mine, seek, false); continue }
            // A picture of its own: the one mpv drew into is written over by the next.
            val bitmap = runCatching { image.bitmap() }.getOrNull()
            dropImage(image)
            val at = ((mpv.get("time-pos")?.toDoubleOrNull() ?: -1.0) * 1000).toLong()
            scope.launch {
                if (mine != opened || over) return@launch
                if (bitmap != null && at >= 0) {
                    made[at] = bitmap
                    while (made.size > MOST) made.remove(made.keys.maxBy { abs(it - looking) })
                    have = made.keys.toList(); count++
                }
                next(mine, seek, bitmap != null && at >= 0)
            }
        }
        mpv.stopPictures()
        listening?.join(3000)
        mpv.end()
    }

    /** The moment that gave no picture last: asked for once more, and no more than that. */
    @Volatile private var missed = -1L
    /**
     * The seek [seek] of the stream [mine] is done with: on to the moment wanted now. Where it gave no picture ([got]) the same is
     * asked once more: some files (MKV) opened at a moment begin at their very end, and go where they are told only after.
     */
    private fun next(mine: Int, seek: Int, got: Boolean) = go {
        if (mine != opened || seek != seeks) return@go
        busy = false
        if (!got && missed != asked) { missed = asked; asked = -1 }
        seek()
    }

    private companion object { const val MOST = 150 }

    fun end() {
        if (over) return
        over = true
        mpv.wakeup(); wake.wake()
        if (drawing == null) inThread("previews-mpv") { listening?.join(3000); mpv.end() }
        made.clear()
        scope.cancel()
    }
}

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
class MpvThumbs(private val mpv: MpvCore, /** Where a file's address leads in the end; null where that isn't known. */ private val leads: suspend (Source) -> String? = { null },
    /** An address of it as mpv is given it: through the video cache where it is kept. */ private val through: (String, Source) -> String = { url, _ -> url }) {
    /** What it is to open: the address and how it is asked for; [file]: one file, not a list of pieces; [list]: read already, and it is HLS. */
    data class Source(val url: String, val agent: String, val referrer: String, val fields: List<String>, val file: Boolean = false, val list: Boolean = false)

    /**
     * A picture made: the moment asked for it was [asked], and it is that moment's however far it is from it, as there is no whole
     * picture between (some files have one a minute). [dark]: all but black, as a film begins and ends: shown at its own moment
     * only, never in place of another's.
     */
    private class Made(val picture: ImageBitmap, val asked: Long, val dark: Boolean)
    private class Span(val at: Long, val asked: Long, val dark: Boolean)
    private fun of(at: Long, asked: Long, dark: Boolean, ms: Long) = abs(at - ms) <= (if (dark) 1000L else near) ||
        abs(at - asked) <= FAR && ms in minOf(at, asked)..maxOf(at, asked)

    /**
     * Those made so far, by the moment each shows: one gone back to is there at once. Kept on the window's thread.
     * At most [MOST]; those furthest from where one looks go first.
     */
    private val made = mutableMapOf<Long, Made>()
    private var count by mutableIntStateOf(0)
    /** Their moments, for the thread that seeks. */
    @Volatile private var have = emptyList<Span>()
    private var looking by mutableLongStateOf(-1L)
    /** How far a picture may be from the moment looked at and still be its picture. */
    @Volatile var near = 10_000L
    private fun nearest(): Pair<Long, ImageBitmap>? {
        count; val m = looking
        if (m < 0) return null
        val own = made.filter { (at, p) -> of(at, p.asked, p.dark, m) }
        return own.ifEmpty { made.filter { !it.value.dark } }.minByOrNull { abs(it.key - m) }?.let { it.key to it.value.picture }
    }
    /** The one made nearest to the moment looked at last; null before any. */
    val picture: ImageBitmap? get() = nearest()?.second
    val pictureMs: Long get() = nearest()?.first ?: -1L
    /** [picture] is of that moment, not only the nearest there is yet. */
    val exact: Boolean get() { count; val m = looking; return m >= 0 && made.any { (at, p) -> of(at, p.asked, p.dark, m) } }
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
        opt("stream-lavf-o", ASKS)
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
        wanted = ms; looked = false
        source = s; loaded = false; opened++; asked = wanted; busy = true; there = false; fails = 0; misses = 0; ahead = emptyList(); filled = false
        made.clear(); have = emptyList(); count++
        val at = wanted; val mine = opened
        scope.launch(work) { load(s, at, mine) }
    }

    /**
     * A file is opened where its address leads in the end: mpv follows the whole way there again at each seek, three connections for
     * each picture where a link leads on twice, which took twice as long and which file hosts turn away after a few (PixelDrain's 403).
     */
    private suspend fun load(s: Source, at: Long, mine: Int) {
        // Where that address fails, the one given.
        val url = (if (s.file && s.url.startsWith("http") && fails < 3) withTimeoutOrNull(8000) { runCatching { leads(s) }.getOrNull() } else null) ?: s.url
        if (over || mine != opened) return
        runCatching {
            mpv.set("user-agent", s.agent); mpv.set("referrer", s.referrer)
            mpv.command("change-list", "http-header-fields", "clr", "")
            s.fields.forEach { mpv.command("change-list", "http-header-fields", "append", it) }
            mpv.set("start", if (at > 0) "${at / 1000.0}" else "none")
            val given = through(url, s)
            mpv.set("http-proxy", Proxying.forUrl(given)?.url ?: "")
            mpv.set("stream-lavf-o", if (s.file && fails == 0) "$ASKS,$KEPT" else ASKS)
            // Said to be HLS where it is: some sites name their lists as pictures (playlist.jpg, sent as image/jpeg), and mpv opened a photo.
            mpv.set("demuxer-lavf-format", if (s.list) "hls" else "")
            mpv.command("loadfile", given, "replace")
        }
    }

    /** How often it was opened again with no picture since. */
    @Volatile private var fails = 0
    /** Pictures in a row that didn't come, of what is open. */
    private var misses = 0
    /**
     * Opened again at the moment wanted, what was made kept: once a server has turned a seek away (403), mpv has nothing more of the
     * stream, says at once of each moment that it is the end, and draws black. A little later each time, and not for ever.
     */
    private fun reopen() {
        val s = source ?: return
        fails++; misses = 0; loaded = false; busy = true; there = false; seeks++
        // What nobody has asked for isn't worth being turned away for.
        if (fails > 2) ahead = emptyList()
        if (fails > 6) return
        val mine = opened; val wait = 400L shl fails.coerceIn(0, 5)
        scope.launch(work) {
            delay(wait); if (over || mine != opened) return@launch
            asked = wanted; load(s, wanted, mine)
        }
    }

    /** Nothing more is shown of what is open; it stays open for the next time. */
    fun forget() { looking = -1; filled = false; go { ahead = emptyList() } }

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
            val a = ahead.filterNot(::made); ahead = a
            // Those by where one looks before the rest.
            val n = (if (looked) a.minByOrNull { abs(it - w) } else a.firstOrNull()) ?: return
            if (!spare()) { later(); return }
            ahead = a - n; n
        }
        asked = m; busy = true; there = false; val mine = ++seeks
        mpv.command("seek", "${m / 1000.0}", "absolute+keyframes")
        // One that never comes back doesn't hold up the rest.
        scope.launch(work) { delay(8000); if (busy && seeks == mine) { busy = false; seek() } }
    }

    private fun made(ms: Long) = have.any { of(it.at, it.asked, it.dark, ms) }

    @Volatile private var waiting = false
    /** The video has nothing to spare now: looked at again in a while. */
    private fun later() { if (waiting) return; waiting = true; scope.launch(work) { delay(1500); waiting = false; seek() } }

    /** Moments to have pictures of before they are asked for, in turn, while there is [spare] to read them with. */
    @Volatile private var ahead = emptyList<Long>()
    @Volatile private var spare: () -> Boolean = { true }
    fun ahead(moments: List<Long>, spare: () -> Boolean) { this.spare = spare; go { ahead = moments; seek() } }
    private var filled = false
    @Volatile private var looked = false
    /** The line of time is being looked along: all along it are made, once, so that the pictures change as one moves on it. */
    fun fill(durationMs: Long, spare: () -> Boolean) { looked = true; if (!filled) { filled = true; ahead(previewsAll(durationMs, near), spare) } }

    private fun listen() {
        while (!over) {
            val e = mpv.wait(.25)
            if (over) break
            when (e.id) {
                1 -> break
                25 -> mpv.goOn(e.hook)
                // It couldn't be opened.
                7 -> if (e.reason == 4) { val mine = opened; go { if (mine == opened) reopen() } }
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
            val m = asked; val end = ((mpv.get("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
            val at = ((mpv.get("time-pos")?.toDoubleOrNull() ?: -1.0) * 1000).toLong()
            // A picture of its own: the one mpv drew into is written over by the next.
            val bitmap = image?.let { i -> runCatching { i.bitmap() }.getOrNull().also { dropImage(i) } }
            val dark = bitmap?.let(::dark) ?: true
            // Past the last picture there is none, only black; mpv goes there too, whatever was asked, where the stream is lost.
            val atEnd = mpv.get("eof-reached") == "yes" || end > 0 && at >= end - 1500 && (dark || m < at - near)
            if (bitmap == null || at < 0 || atEnd) { next(mine, seek, false, lost = end <= 0 || m < end - near - 1500); continue }
            scope.launch {
                if (mine != opened || over) return@launch
                made[at] = Made(bitmap, m, dark)
                while (made.size > MOST) made.remove(made.keys.maxBy { abs(it - looking) })
                have = made.map { (k, v) -> Span(k, v.asked, v.dark) }; count++
                next(mine, seek, true)
            }
        }
        mpv.stopPictures()
        listening?.join(3000)
        mpv.end()
    }

    /**
     * The seek [seek] of the stream [mine] is done with: on to the moment wanted now. Where it gave no picture ([got]) though there is one
     * ([lost]), the same is asked again: some files (MKV) opened at a moment begin at their very end, and go where they are told only
     * at the second or third time. None then either: the stream is lost, and opened again.
     */
    private fun next(mine: Int, seek: Int, got: Boolean, lost: Boolean = false) = go {
        if (mine != opened || seek != seeks) return@go
        busy = false
        if (got) { fails = 0; misses = 0 }
        else if (lost) { if (++misses > 3) { reopen(); return@go }; asked = -1 }
        seek()
    }

    /** All but black: fewer than one in a hundred of its points are any brighter. */
    private fun dark(b: ImageBitmap): Boolean = runCatching {
        val px = IntArray(b.width * b.height); b.readPixels(px)
        var n = 0; var light = 0
        for (i in px.indices step 7) { val c = px[i]; n++; if (maxOf((c shr 16) and 255, (c shr 8) and 255, c and 255) > 40) light++ }
        light * 100 < n
    }.getOrDefault(false)

    private companion object {
        const val MOST = 150
        const val ASKS = "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5"
        /**
         * A file is asked for in small parts over one connection, kept: asked for to its end, as FFmpeg does, each seek breaks that off
         * and makes a new one, which took 2 s a picture of a far host's (DoodStream's; 0.3 s this way), and it turned them away (404)
         * after a few beside the video's own. Not once a stream was lost: a server may not go on over the same one.
         */
        const val KEPT = "multiple_requests=1,request_size=131072"
        /** Whole pictures are no further apart than this: one from further off isn't the moment's, but what a stream that can't be gone along in gives. */
        const val FAR = 120_000L
    }

    fun end() {
        if (over) return
        over = true
        mpv.wakeup(); wake.wake()
        if (drawing == null) inThread("previews-mpv") { listening?.join(3000); mpv.end() }
        made.clear()
        scope.cancel()
    }
}

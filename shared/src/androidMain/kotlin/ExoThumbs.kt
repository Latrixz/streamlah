package com.streamlah

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.inspector.frame.FrameExtractor
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs

/**
 * Pictures of other moments of what ExoPlayer plays, for the line of time ([Previews]), as [MpvThumbs] makes them of mpv's: Media3's
 * FrameExtractor, which opens the stream a second time and gives the whole picture nearest a moment. Asked one at a time, all of it
 * from the window's thread. Decoded by the processor, so the chip's decoder stays the video's; by the chip where that can't.
 * A stream that gives none is let be: only the time is shown.
 *
 * On a television ([tv]) the chip is never asked: many have one decoder for large videos, and a second beside it can break up the picture
 * of 1080p and 4K (likely GitHub issue 70, where 720p was fine). See [ExoVideo.aside] for what is small enough there.
 */
@OptIn(UnstableApi::class)
internal class ExoThumbs(private val context: Context, private val sources: MediaSource.Factory, private val tv: Boolean = false) {
    var item: MediaItem? = null; private set
    private val made = mutableStateMapOf<Long, ImageBitmap>()
    private var looking by mutableLongStateOf(-1L)
    /** How far a picture may be from the moment looked at and still be its picture. */
    var near = 10_000L
    private fun nearest() = looking.let { m -> if (m < 0) null else made.entries.minByOrNull { abs(it.key - m) } }
    val picture: ImageBitmap? get() = nearest()?.value
    val pictureMs: Long get() = nearest()?.key ?: -1L
    val exact: Boolean get() = nearest()?.let { abs(it.key - looking) <= near } == true

    private var tall = 180
    /** The picture's shape: small, whichever way it lies. */
    fun shape(ratio: Float) { tall = if (ratio in .01f..<1f) 240 else 180 }

    private val scope = MainScope()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var wanted = -1L
    /** To have ready before they are asked for, in turn, while there is [spare] to read them with. */
    private var ahead = emptyList<Long>()
    private var spare: () -> Boolean = { true }
    /** Asked for and not given: not asked again. */
    private val failed = mutableListOf<Long>()
    private var fails = 0
    private var chip = false
    private var over = false
    private var from: FrameExtractor? = null
    /** This stream gives none. */
    var broken = false; private set

    fun open(i: MediaItem) {
        close(); item = i; made.clear(); failed.clear(); fails = 0; chip = false; broken = false; ahead = emptyList(); wanted = -1; looking = -1
    }
    fun forget() { looking = -1; wanted = -1; ahead = emptyList(); item = null; close() }
    fun want(ms: Long, end: Long) {
        // Those next along the way it goes are likely wanted next.
        val on = if (looking < 0 || ms == looking) 0 else if (ms > looking) 1 else -1
        looking = ms; wanted = ms
        if (on != 0) { val next = (1..2).map { ms + on * it * 2 * near }.filter { it in 0..<end }; ahead = next + (ahead - next.toSet()).take(MOST_AHEAD) }
        wake.trySend(Unit)
    }
    fun ahead(moments: List<Long>, spare: () -> Boolean) { this.spare = spare; ahead = moments; wake.trySend(Unit) }

    private fun has(ms: Long) = made.keys.any { abs(it - ms) <= near } || failed.any { abs(it - ms) <= near / 2 }
    private fun next(): Long? {
        if (broken || item == null) return null
        if (wanted >= 0 && !has(wanted)) return wanted
        ahead = ahead.dropWhile { has(it) }
        return ahead.firstOrNull()?.takeIf { spare() }
    }

    init {
        scope.launch {
            while (true) {
                val m = next()
                if (m == null) {
                    // More to do once the video has enough loaded again; else, unasked a while, its decoder and memory are given back.
                    if (withTimeoutOrNull(if (ahead.isNotEmpty() && !broken) 1000L else 20_000L) { wake.receive() } == null && ahead.isEmpty()) { close(); wake.receive() }
                    continue
                }
                make(m)
            }
        }
    }

    private suspend fun make(ms: Long) {
        val i = item ?: return
        val got = runCatching {
            val x = from ?: FrameExtractor.Builder(context, i).setMediaSourceFactory(sources).setSeekParameters(SeekParameters.CLOSEST_SYNC)
                .setEffects(listOf(Presentation.createForHeight(tall)))
                .setMediaCodecSelector(if (tv) PROCESSOR else if (chip) MediaCodecSelector.DEFAULT else MediaCodecSelector.PREFER_SOFTWARE).build().also { from = it }
            withTimeout(15_000) { x.at(ms) }
        }
        currentCoroutineContext().ensureActive()
        if (i !== item) return
        got.onSuccess { (at, b) ->
            fails = 0
            made[at] = b.asImageBitmap()
            // One further than was asked for (pictures far apart in the file) is all there is there.
            if (abs(at - ms) > near) failed += ms
            while (made.size > MOST) made.remove(made.keys.maxBy { abs(it - looking.coerceAtLeast(0)) })
        }.onFailure {
            android.util.Log.w("StreamLah", "No preview at $ms (${if (chip) "chip" else "processor"}): ${generateSequence(it) { e -> e.cause }.last()}")
            close()
            if (made.isEmpty() && !chip && !tv) chip = true
            else { failed += ms; if (made.isEmpty() || ++fails >= 3) broken = true }
        }
    }
    private suspend fun FrameExtractor.at(ms: Long): Pair<Long, Bitmap> = suspendCancellableCoroutine { c ->
        val f = getFrame(ms)
        f.addListener({ if (c.isActive) c.resumeWith(runCatching { f.get().let { it.presentationTimeMs to it.bitmap } }) }, { it.run() })
    }
    private fun close() { from?.let { x -> runCatching { x.close() } }; from = null }

    fun end() { if (over) return; over = true; scope.cancel(); close(); made.clear() }

    private companion object { const val MOST = 100; const val MOST_AHEAD = 10
        /** The processor's decoders and no other: PREFER_SOFTWARE still gives the chip's where those say a video is too much for them. */
        val PROCESSOR = MediaCodecSelector { mime, secure, tunneling -> MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).filter { !it.hardwareAccelerated } }
    }
}

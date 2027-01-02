@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import androidx.media3.common.C
import androidx.media3.common.StreamKey
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * [from], what was played of it kept as [keptBehind] says: ExoPlayer itself keeps [behindSecs] whatever they weigh, out of the memory
 * ([behindSecs] and [aheadMb] megabytes) that holds what is to come as well.
 */
internal class SharedRoom(from: MediaSource, private val behindSecs: Int, private val aheadMb: Int) : WrappingMediaSource(from) {
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod = Period(mediaSource.createPeriod(id, allocator, startPositionUs), allocator)
    override fun releasePeriod(mediaPeriod: MediaPeriod) = mediaSource.releasePeriod((mediaPeriod as Period).real)

    private inner class Period(val real: MediaPeriod, private val memory: Allocator) : MediaPeriod by real {
        private val mostUs = behindSecs * 1_000_000L
        private val room = (behindSecs + aheadMb) * 1024L * 1024
        // Told of this one, not of the one inside, which the player doesn't know.
        override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) = real.prepare(object : MediaPeriod.Callback {
            override fun onPrepared(p: MediaPeriod) = callback.onPrepared(this@Period)
            override fun onContinueLoadingRequested(p: MediaPeriod) = callback.onContinueLoadingRequested(this@Period)
        }, positionUs)
        override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) {
            val end = real.bufferedPositionUs
            // Not to a keyframe: the player's own way out, with next to nothing left ahead; all of what was played goes. All loaded: nothing is to come.
            if (!toKeyframe || end == C.TIME_END_OF_SOURCE) return real.discardBuffer(positionUs, toKeyframe)
            val now = positionUs + mostUs
            // The player stops loading at [room]: a piece or two short of it is full.
            val full = memory.totalBytesAllocated >= room - 2L * memory.individualAllocationLength
            real.discardBuffer(now - keptBehind(mostUs, end - now, full, behindSecs, aheadMb), toKeyframe)
        }
        // Java's own defaults aren't passed on by "by".
        override fun getStreamKeys(trackSelections: List<ExoTrackSelection>): List<StreamKey> = real.getStreamKeys(trackSelections)
        override fun setUsesStreamPrerollFlags() = real.setUsesStreamPrerollFlags()
        override fun setEndPositionUs(endPositionUs: Long): Long = real.setEndPositionUs(endPositionUs)
    }
}

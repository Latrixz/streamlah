@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection

/** [its], but a video that ran out loads as much as [dry] says before it goes on, or all there is [room] for. A live one goes on as ever: waiting, it falls behind. */
internal class PatientLoad(private val its: DefaultLoadControl, private val dry: RunsDry, private val room: Int, private val live: () -> Boolean) : LoadControl {
    override fun shouldStartPlayback(p: LoadControl.Parameters): Boolean {
        if (!its.shouldStartPlayback(p)) return false
        if (!p.rebuffering || p.targetLiveOffsetUs != C.TIME_UNSET || live()) return true
        return Util.getPlayoutDurationForMediaDuration(p.bufferedDurationUs, p.playbackSpeed) >= dry.wait(p.lastRebufferRealtimeMs) * 1000 || its.getAllocator(p.playerId).totalBytesAllocated >= room
    }
    // The rest as it is: Java's own defaults aren't passed on by "by".
    override fun onPrepared(playerId: PlayerId) = its.onPrepared(playerId)
    override fun onTracksSelected(p: LoadControl.Parameters, groups: TrackGroupArray, chosen: Array<out ExoTrackSelection?>) = its.onTracksSelected(p, groups, chosen)
    override fun onStopped(playerId: PlayerId) = its.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = its.onReleased(playerId)
    override fun getAllocator(playerId: PlayerId) = its.getAllocator(playerId)
    override fun getBackBufferDurationUs(playerId: PlayerId) = its.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = its.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinueLoading(p: LoadControl.Parameters) = its.shouldContinueLoading(p)
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, id: MediaSource.MediaPeriodId, bufferedDurationUs: Long) = its.shouldContinuePreloading(playerId, timeline, id, bufferedDurationUs)
}

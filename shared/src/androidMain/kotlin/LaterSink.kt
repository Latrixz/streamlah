package com.streamlah

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/** ExoPlayer's sound, moved against the picture ([Player.delaySound]): it plays as it came, and the clock the picture follows is told otherwise ([SoundClock]). */
@OptIn(UnstableApi::class)
internal class LaterSink(inner: AudioSink, delayUs: () -> Long) : ForwardingAudioSink(inner) {
    private val clock = SoundClock(delayUs)
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        clock.begins(presentationTimeUs)
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }
    override fun getCurrentPositionUs(sourceEnded: Boolean) = super.getCurrentPositionUs(sourceEnded).let { if (it == AudioSink.CURRENT_POSITION_NOT_SET) it else clock.told(it) }
    override fun flush() { clock.anew(); super.flush() }
    override fun reset() { clock.anew(); super.reset() }
}

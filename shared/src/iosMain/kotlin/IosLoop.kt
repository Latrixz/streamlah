@file:OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AVFAudio.*
import platform.Foundation.*

/**
 * A sound behind a novel on an iPhone: the system's own player, over and over. Alone, it mixes with what other apps play; beside this
 * app's music the session is left as the music has it. After a call it goes on.
 */
internal suspend fun iosLoop(sound: ByteArray, besideMusic: Boolean): SoundLoop? = withContext(Dispatchers.Main) {
    if (!besideMusic) runCatching {
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionCategoryOptionMixWithOthers, null)
        AVAudioSession.sharedInstance().setActive(true, null)
    }
    val data = sound.usePinned { NSData.dataWithBytes(it.addressOf(0), sound.size.toULong()) }
    val p = AVAudioPlayer(data, null)
    p.numberOfLoops = -1; p.volume = 0f
    if (!p.prepareToPlay() || !p.play()) return@withContext null
    var stopped = false
    val told = NSNotificationCenter.defaultCenter.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { n ->
        val began = (n?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue == AVAudioSessionInterruptionTypeBegan
        if (!began && !stopped) p.play()
    }
    object : SoundLoop {
        override fun volume(v: Float) { p.volume = v }
        override fun stop() { stopped = true; NSNotificationCenter.defaultCenter.removeObserver(told); p.stop() }
    }
}

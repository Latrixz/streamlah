@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFAudio.*
import platform.Foundation.*

/**
 * Another app's sound (its video, a call) taking an iPhone's from this one: [taken] as it begins, [back] as it is over, told whether iOS
 * says to play on (a call ended; not where the other was only left). mpv's audiounit hears nothing of it: without this the video stood
 * as playing with no sound. One heard only as the app wakes from being put to sleep took nothing.
 */
internal fun onSoundTaken(taken: () -> Unit, back: (goOn: Boolean) -> Unit): Any =
    NSNotificationCenter.defaultCenter.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { n ->
        fun said(key: String?) = (n?.userInfo?.get(key) as? NSNumber)?.unsignedLongValue
        when (said(AVAudioSessionInterruptionTypeKey)) {
            AVAudioSessionInterruptionTypeBegan -> if (said(AVAudioSessionInterruptionWasSuspendedKey) != 1uL) taken()
            AVAudioSessionInterruptionTypeEnded -> back(((said(AVAudioSessionInterruptionOptionKey) ?: 0uL) and AVAudioSessionInterruptionOptionShouldResume) != 0uL)
        }
    }

/** This app's sound had again, for playing on after another's. */
internal fun takeSound() { runCatching { AVAudioSession.sharedInstance().setActive(true, null) } }

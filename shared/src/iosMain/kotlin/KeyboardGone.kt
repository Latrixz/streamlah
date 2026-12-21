package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSValue
import platform.UIKit.UIKeyboardAnimationDurationUserInfoKey
import platform.UIKit.UIKeyboardDidHideNotification
import platform.UIKit.UIKeyboardFrameEndUserInfoKey
import platform.UIKit.UIKeyboardWillChangeFrameNotification
import platform.UIKit.valueWithCGRect

/**
 * Compose on iPhone takes the keyboard's height from its frame changing alone, not from its going (it hears "will hide" and does
 * nothing). Turned sideways and back with the keyboard up, the keyboard went and Compose went on keeping its room: half of a page
 * empty under the keyboard that wasn't there, and the typing bar (TypingAbove) staying. Once the keyboard is gone, Compose is told
 * so the way it listens, a frame of nothing, at once.
 */
@OptIn(ExperimentalForeignApi::class)
object KeyboardGone {
    private var on = false
    fun watch() {
        if (on) return; on = true
        NSNotificationCenter.defaultCenter.addObserverForName(UIKeyboardDidHideNotification, null, NSOperationQueue.mainQueue) { _ ->
            NSNotificationCenter.defaultCenter.postNotificationName(UIKeyboardWillChangeFrameNotification, null,
                mapOf<Any?, Any?>(UIKeyboardFrameEndUserInfoKey to NSValue.valueWithCGRect(CGRectZero.readValue()), UIKeyboardAnimationDurationUserInfoKey to 0.0))
        }
    }
}

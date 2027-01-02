@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.*
import platform.AVFoundation.AVSampleBufferDisplayLayer
import platform.AVKit.*
import platform.CoreMedia.*
import platform.Foundation.NSError
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.darwin.NSObject

/** The small window over other apps, as the system has it. */
internal class Pip(private val layer: AVSampleBufferDisplayLayer, private val player: () -> Player?, private val onFloat: (Boolean) -> Unit) {
    private var floats: Floats? = null
    private val clock: CMTimebaseRef? = memScoped { val t = alloc<CMTimebaseRefVar>(); CMTimebaseCreateWithSourceClock(null, CMClockGetHostTimeClock(), t.ptr); t.value }
    private fun at(ms: Long) = CMTimeMake(ms, 1000)

    private val plays = object : NSObject(), AVPictureInPictureSampleBufferPlaybackDelegateProtocol {
        @ObjCSignatureOverride override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, setPlaying: Boolean) { val f = floats ?: return; if (f.mine && f.going != setPlaying) f.onToggle() }
        override fun pictureInPictureControllerTimeRangeForPlayback(pictureInPictureController: AVPictureInPictureController): CValue<CMTimeRange> = CMTimeRangeMake(at(0), at((player()?.durationMs ?: 0).coerceAtLeast(1000)))
        override fun pictureInPictureControllerIsPlaybackPaused(pictureInPictureController: AVPictureInPictureController) = floats?.going != true
        @ObjCSignatureOverride override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, didTransitionToRenderSize: CValue<CMVideoDimensions>) {}
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, skipByInterval: CValue<CMTime>, completionHandler: () -> Unit) { floats?.takeIf { it.mine }?.onStep(if (CMTimeGetSeconds(skipByInterval) < 0) -1 else 1); completionHandler() }
    }
    /**
     * The system lays a black sheet with its sign and "This video is playing in picture in picture" over the video here while it floats, and
     * fades it only once the video is back: coming back, its sign was seen over the picture (the owner). Hidden as the app is out of sight
     * or the video on its way back; in the app with the video floating over it, it stays, as it says where the video is.
     */
    private fun plain() {
        val sheets = layer.sublayers.orEmpty().filterIsInstance<platform.QuartzCore.CALayer>().filter { it.description?.contains("PictureInPictureIndicator") == true }
        if (sheets.isEmpty()) return
        platform.QuartzCore.CATransaction.begin(); platform.QuartzCore.CATransaction.setDisableActions(true)
        sheets.forEach { it.hidden = true }
        platform.QuartzCore.CATransaction.commit()
    }
    private val away get() = UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground
    private val told = object : NSObject(), AVPictureInPictureControllerDelegateProtocol {
        override fun pictureInPictureControllerWillStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) = onFloat(true)
        override fun pictureInPictureControllerDidStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) { if (away) plain() }
        override fun pictureInPictureControllerWillStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) = plain()
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, failedToStartPictureInPictureWithError: NSError) = onFloat(false)
        override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            onFloat(false)
            // Closed rather than opened again: nothing goes on unseen.
            if (away) player()?.pause()
        }
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, restoreUserInterfaceForPictureInPictureStopWithCompletionHandler: (Boolean) -> Unit) { plain(); restoreUserInterfaceForPictureInPictureStopWithCompletionHandler(true) }
    }
    private val window = AVPictureInPictureController(AVPictureInPictureControllerContentSource.create(sampleBufferDisplayLayer = layer, playbackDelegate = plays)).apply { delegate = told }

    // Back in the app, it goes back into it.
    private val back = platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationDidBecomeActiveNotification, null, null) { if (window.pictureInPictureActive) window.stopPictureInPicture() }
    private val hides = listOf(platform.UIKit.UIApplicationDidEnterBackgroundNotification, platform.UIKit.UIApplicationWillEnterForegroundNotification)
        .map { platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(it, null, null) { plain() } }
    init { layer.controlTimebase = clock }
    fun tell(f: Floats?) {
        floats = f
        window.canStartPictureInPictureAutomaticallyFromInline = f?.auto == true
        window.requiresLinearPlayback = f?.mine == false
        tick(); window.invalidatePlaybackState()
    }
    /** Its line of time goes by this clock. */
    fun tick() { clock?.let { CMTimebaseSetTime(it, at(player()?.liveMs ?: 0)); CMTimebaseSetRate(it, if (floats?.going == true) (player()?.speed ?: 1f).toDouble() else 0.0) } }
    fun start() = window.startPictureInPicture()
    fun end() { platform.Foundation.NSNotificationCenter.defaultCenter.removeObserver(back); hides.forEach { platform.Foundation.NSNotificationCenter.defaultCenter.removeObserver(it) }; floats = null; window.canStartPictureInPictureAutomaticallyFromInline = false; if (window.pictureInPictureActive) window.stopPictureInPicture() }
}

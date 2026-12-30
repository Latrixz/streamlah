package com.streamlah

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.*
import okio.Path.Companion.toPath
import platform.Foundation.*
import platform.UIKit.UIViewController

/** One for the app's life. */
object Shared {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
        @OptIn(coil3.annotation.ExperimentalCoilApi::class)
        coil3.SingletonImageLoader.setSafe { c ->
            coil3.ImageLoader.Builder(c).components { add(PlexPictureMapper); add(SmallerPictureMapper); add(coil3.network.NetworkFetcher.Factory({ PictureNet })); add(AvifDecoder.Factory()); add(SvgPictures); add(SpacePictures); add(OwnPictures); add(PassedPictures); add(PictureAgent) }
                .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(90L * 1024 * 1024).build() }
                .diskCache { coil3.disk.DiskCache.Builder().directory("$caches/pictures".toPath()).maxSizeBytes(150L * 1024 * 1024).build() }.build()
        }
        Store(IosPlatform(scope), scope).also { it.start() }
    }
    fun controller(): UIViewController = KeyboardGone.watch().also { Opening.arm() }.let { ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) { App(store) } }
    /** The clock at the top tapped (main.swift): the list in sight to its top. */
    fun clockTapped() = ClockTap.tapped()
    fun offer(link: String) {
        // An EPUB book opened with the app: iOS puts a copy of it in this one's Inbox.
        val book = platform.Foundation.NSURL.URLWithString(link)?.takeIf { it.fileURL && it.pathExtension?.lowercase() == "epub" }
        if (book != null) { book.path?.let { p -> scope.launch { store.ownBooks.bring(listOf(PickedFile(book.lastPathComponent.orEmpty(), p, copy = true))) } }; return }
        scope.launch { store.offer(link) }
    }
    /** A notification of something new, tapped (main.swift): its title's page. */
    fun openTitle(key: String) { store.openKey = key }
    private var looking: Job? = null
    /**
     * iOS's background refresh (main.swift): what is new looked for in the half minute it gives ([Store.lookForNew]), and the
     * next asked for; then [done].
     */
    fun lookForNew(done: () -> Unit) {
        IosNotes.refresh()
        looking = scope.launch {
            try { withTimeoutOrNull(25_000) { while (!store.ready) delay(200); store.lookForNew() } }
            finally { store.platform.checkClosed(if (store.prefs.notifyNew) CLOSED_EVERY_HOURS else 0); done() }
        }
    }
    /** Its time is up. */
    fun stopLooking() { looking?.cancel() }
}

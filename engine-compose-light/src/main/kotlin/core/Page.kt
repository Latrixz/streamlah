package com.streamlah.compose.light

import android.app.Dialog
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import dev.akash.cs3engine.stubs.MainThread
import dev.akash.cs3engine.stubs.Platform
import dev.akash.cs3engine.stubs.Ui
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** The page a screen is on, for the stand-ins inside it (BackHandler). */
internal val LocalPage = staticCompositionLocalOf<Page?> { null }

/**
 * A Compose screen of an extension's, run on Compose's runtime alone, and shown as the engine's stand-in views inside [host]
 * ([Reader]). It is made again only as something in it changes, and is let go once its window has gone. Main thread only.
 */
internal class Page(val host: ComposeView) {
    /** Back for the screen's own BackHandlers. */
    val backs = OnBackPressedDispatcher()
    private val root = Piece()
    private val clock = BroadcastFrameClock { MainThread.schedule({ beat() }, FRAME_MS) }
    private val scope = CoroutineScope(Job() + Dispatchers.Main + clock + CoroutineExceptionHandler { _, t -> failed(t) })
    private val recomposer = Recomposer(scope.coroutineContext)
    private val composition = Composition(Pieces(root) { show() }, recomposer)
    private val reader = Reader(host, ::show)
    private var proxy: OnBackPressedCallback? = null
    private val made = now()
    private var seen = false
    private var showing = false
    private var closed = false

    init {
        listen()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        watch()
    }

    fun setContent(content: @Composable () -> Unit) {
        composition.setContent { CompositionLocalProvider(LocalContext provides host.context, LocalView provides host, LocalPage provides this, content = content) }
        read()
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { composition.dispose() }
        recomposer.cancel(); scope.cancel()
        proxy?.remove()
        host.forget(this)
    }

    /** What failed in the screen (an effect, a change of it): heard as an extension's crash is, which ends its screen. */
    private fun failed(t: Throwable) { if (!closed) { close(); MainThread.post { Platform.host().uncaught(t) } } }
    private fun beat() { if (!closed) clock.sendFrame(System.nanoTime()) }

    /** Reads the screen soon: once, however much changes until then. */
    private fun show() { if (!showing && !closed) { showing = true; MainThread.post { if (showing) read() } } }
    private fun read() {
        showing = false
        if (closed) return
        if (Ui.isShowing(host.rootView)) seen = true
        reader.read(root)
        hookBack()
    }

    /** Back on the screen's dialog: what is over the screen goes first, then the screen's own BackHandlers. */
    fun hookBack() {
        if (closed) return
        val want = reader.over(root) != null || backs.hasEnabledCallbacks()
        proxy?.let { it.isEnabled = want; return }
        val dialog = Ui.windows().firstOrNull { it.root === host.rootView }?.owner as? Dialog ?: return
        val dispatcher = (dialog as? ComponentDialog)?.onBackPressedDispatcher ?: return
        proxy = object : OnBackPressedCallback(want) {
            override fun handleOnBackPressed() { reader.over(root)?.dismiss?.invoke() ?: backs.onBackPressed(); show() }
        }.also { dispatcher.addCallback(it) }
    }

    /** Looks now and then whether its window is still there (nothing tells a stand-in view that it went). */
    private fun watch() {
        MainThread.schedule({
            val here = Ui.isShowing(host.rootView)
            if (here) { if (!seen) { seen = true; hookBack() } } else if (seen || now() - made > NEVER_MS) close()
            if (!closed) watch()
        }, WATCH_MS)
    }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val FRAME_MS = 16L
        const val WATCH_MS = 500L
        const val NEVER_MS = 60_000L
        private val listening = AtomicBoolean()
        private val telling = AtomicBoolean()
        /** A state changed anywhere (an extension's click, its download done) reaches the pages that read it. */
        fun listen() {
            if (!listening.compareAndSet(false, true)) return
            Snapshot.registerGlobalWriteObserver { if (telling.compareAndSet(false, true)) MainThread.post { telling.set(false); Snapshot.sendApplyNotifications() } }
        }
    }
}

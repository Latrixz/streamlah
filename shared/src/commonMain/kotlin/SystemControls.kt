package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * The video that plays, as the system is told of it ([Platform.watching]): Android's media controls, and through them earbuds' and a
 * headset's buttons, a watch and a car (Zaidu Baidu and jeckson, Discord: a tap on the earbuds did nothing). [picture]: whose poster it is.
 * [mine]: it is theirs to change (not in a party its host leads). In a private space it is said by the app's name alone.
 * [shown]: with its name and its card; else ([Orders.videoCard] off) nothing of it is said, and only the buttons reach it.
 */
data class Watching(val title: String, val line: String?, val picture: Title?, val art: String?, val durationMs: Long, val speed: Float, val going: Boolean, val waiting: Boolean,
    val mine: Boolean, val seeks: Boolean, val hasNext: Boolean, val hasPrevious: Boolean, val shown: Boolean = true)

/** What the system's controls press: what the player's own buttons do. */
class WatchingKeys(private val store: Store) {
    private val p get() = store.remoteHost.player
    private val going get() = p?.its?.let { it.going && !it.ended } == true
    fun play() { if (!going) p?.turn() }
    fun pause() { if (going) p?.turn() }
    fun toggle() { p?.turn() }
    fun next() { val x = p ?: return; val s = x.shown; if (s.index + 1 < s.episodes.size) x.episode(store.nextPastFiller(s.title, s.episodes, s.index)) }
    fun previous() { val x = p ?: return; if (x.shown.index > 0) x.episode(x.shown.index - 1) }
    fun seek(ms: Long) { val x = p ?: return; if (x.its.seeks) x.moveTo(ms.coerceAtLeast(0)) }
    fun step(way: Int) { val x = p ?: return; seek(x.its.liveMs + way * store.prefs.step * 1000L) }
}

/** What there is to tell; null for nothing. [told]: what was told last: its next episode, still loading, is said as waiting; one that never showed here (it plays in another app) isn't said. */
internal fun Store.watchingNow(told: Screen.Play?): Watching? {
    val x = remoteHost.player ?: return null
    val s = x.shown; val v = x.its
    if (x.failed != null || !v.showing && told !== s) return null
    val e = s.episodes.getOrNull(s.index) ?: return null
    val hush = space != null || remoteHost.hushed; 
    // A channel that can be gone back in grows all the while: no line of time of it, or it would be told anew each second.
    val seeks = v.showing && v.seeks && !v.live && s.title.type != "Live"
    if (!prefs.orders.videoCard) return Watching("", null, null, null, 0, v.speed, v.going && !v.ended, x.loading, !party.followsOnly, seeks, s.episodes.size > s.index + 1, s.index > 0, shown = false)
    return Watching(if (hush) "Streamlah" else s.title.name, if (hush || e.number == null) null else e.full(), s.title.takeIf { !hush }, if (hush) null else s.art?.takeIf { s.feed == null } ?: s.title.poster,
        if (seeks) v.durationMs / 1000 * 1000 else 0, v.speed, v.going && !v.ended, x.loading, !party.followsOnly, seeks, s.episodes.size > s.index + 1, s.index > 0)
}

/** Tells the system what plays as it changes; where it is only as that jumps, for the system counts on by itself. */
internal suspend fun tellWatching(store: Store, tell: (Watching?, Long) -> Unit) {
    var told: Screen.Play? = null
    snapshotFlow { store.watchingNow(told) }.collectLatest { w ->
        val x = store.remoteHost.player
        told = x?.shown.takeIf { w != null }
        if (w == null || x == null) { tell(null, 0); return@collectLatest }
        fun here() = store.remoteHost.player?.its?.liveMs ?: 0
        while (true) {
            val at = here(); val then = store.platform.now()
            tell(w, at)
            do { delay(1000); val due = at + if (w.going && !w.waiting) ((store.platform.now() - then) * w.speed).toLong() else 0 } while (kotlin.math.abs(here() - due) < 1500)
        }
    }
}

/** Only while the app is on the screen, floating too: put away its video is paused, and the earbuds are another app's again. */
@Composable
internal fun WatchingTold(store: Store) {
    if (!store.platform.tellsWatching) return
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life) {
        val keys = WatchingKeys(store)
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try { tellWatching(store) { w, at -> store.platform.watching(w, at, keys) } } finally { store.platform.watching(null, 0, keys) }
        }
    }
}

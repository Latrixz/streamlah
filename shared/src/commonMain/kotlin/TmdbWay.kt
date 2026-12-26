package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlin.concurrent.Volatile

/*
 * TMDB where a network blocks it. Jio, in India, answers its name with an address of its own (49.44.79.236) that never
 * connects: Explore's rows and lists said "failed to connect to api.themoviedb.org", with nothing to do about it. TMDB
 * answers by a second name too, and, on Android and computers, its true address is looked up over https (TmdbDetour).
 */
const val TMDB_HOST = "api.themoviedb.org"
/** TMDB's own other name for the same thing, which such networks mostly leave alone. */
const val TMDB_OTHER = "api.tmdb.org"
const val TMDB_PICTURES = "image.tmdb.org"

/** Several ways to one server. The one that worked last is gone first, so a blocked one is waited for once. */
class Ways(internal val count: Int) {
    @Volatile internal var at = 0
    /** What [get] gives by the first way that works. The first failure is the one told; [stop] says one isn't to be tried again. */
    internal inline fun <T> go(stop: (Exception) -> Boolean = { false }, get: (Int) -> T): T {
        val from = at; var first: Exception? = null
        for (n in 0 until count) {
            val way = (from + n) % count
            try { return get(way).also { at = way } } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException || stop(e)) throw e
                if (first == null) first = e
            }
        }
        throw first!!
    }
}

/** TMDB couldn't be reached by any way. [blocked]: it exists, so this network blocks it, and Secure DNS, which is off, may get around that. */
class TmdbUnreached(message: String, val blocked: Boolean) : Exception(message)

/** Why a page shows nothing, with Try again; where the network blocks TMDB ([blocked]), Secure DNS too, and once that is on it asks again by itself. */
@Composable
fun NotReached(why: String, blocked: Boolean, nav: Nav, modifier: Modifier = Modifier, again: () -> Unit) {
    val store = LocalStore.current; val first = remember { FocusRequester() }
    val dns = store.netPrefs.dns
    LaunchedEffect(dns) { if (blocked && dns != Resolver.Off) again() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(modifier) {
        Txt(why, LocalType.current.body, maxLines = 5)
        Spacer(Modifier.height(16.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (blocked) Button(tr("Secure DNS"), null, Look.Primary, Modifier.focusRequester(first)) { nav.openSetting(Part.Network) }
            Button(tr("Try again"), null, if (blocked) Look.Quiet else Look.Primary, if (blocked) Modifier else Modifier.focusRequester(first)) { again() }
        }
    }
}

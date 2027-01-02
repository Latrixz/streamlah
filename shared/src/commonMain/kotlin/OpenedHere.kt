package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay

/** What another app opened with Streamlah that isn't a video: a song, played in Music; a link, in the Browser. Once a profile is in use. */
@Composable
internal fun OpenedHere(store: Store, nav: Nav) {
    if (!store.entered) return
    store.openingSong?.let { s -> LaunchedEffect(s) {
        if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(300) }
        if (nav.mini != null) { nav.mini = null; delay(300) }
        nav.sheet = null; nav.adding = null
        store.music.player.play(listOf(s)); store.music.openNow()
        store.openingSong = null
    } }
    store.openingPage?.let { url -> LaunchedEffect(url) {
        if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(300) }
        nav.sheet = null; nav.adding = null; store.music.player.open = false
        // A tab of its own, in front; a television's Browser has one site at a time.
        if (store.platform.isTv) nav.push(Screen.Site(url))
        else { BrowserSession.over = 0; store.openTab(url); if (nav.stack.lastOrNull() != Screen.Browse) { nav.stack.remove(Screen.Browse); nav.push(Screen.Browse) } }
        store.openingPage = null
    } }
}

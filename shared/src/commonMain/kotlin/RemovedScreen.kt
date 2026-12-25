package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * This device was removed from sync by another ([Sync.forget]): it says so before anything else, and asks what becomes of what
 * came here. A device lent or given (a user's cousin's, synced to give it his settings) starts fresh; one's own goes on.
 */
@Composable
fun RemovedScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val scope = rememberCoroutineScope()
    // Clearing is asked about once more, as it can't be undone here.
    var sure by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(sure) { first.take() }
    if (sure) store.platform.BackHandler(true) { sure = false }
    fun home() { nav.stack.clear(); nav.tab = Tab.Home }
    Box(Modifier.fillMaxSize().ground(), Alignment.Center) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(56.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(18.dp)), Alignment.Center) { Icon(Icons.phone, 28.dp, Ink.pandan) }
                Txt(if (sure) tr("Start fresh on this device?") else tr("This device was removed from sync"), type.hero, maxLines = 4)
                Txt(if (sure) tr("The profiles, history, lists, sign-ins and settings here go. Extensions stay, and the other devices keep everything.") else tr("Changes here no longer reach the other devices, and theirs don't come here."), type.body, maxLines = 6)
                Spacer(Modifier.height(6.dp))
                val full = if (wide) Modifier else Modifier.fillMaxWidth()
                if (sure) {
                    Button(tr("Go back"), null, Look.Plain, full.focusRequester(first)) { sure = false }
                    Button(tr("Start fresh"), null, Look.Danger, full) { home(); store.reset(true) }
                } else {
                    Pick(tr("Keep what's here"), false, note = tr("Go on with a copy of your own. Friends stay with the other devices."), modifier = Modifier.focusRequester(first)) { scope.launch { store.sync.keepHere(); home() } }
                    Pick(tr("Start fresh"), false, note = tr("Clears the profiles, history, sign-ins and settings here. Extensions stay.")) { sure = true }
                }
            }
        }
    }
}
